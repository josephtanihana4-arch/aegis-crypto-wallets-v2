package com.aegis.coldwallet.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aegis.coldwallet.data.ColdWalletRepository
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.bitcoin.Psbt
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.solana.SolanaTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Base64

sealed class PendingOfflineReview {
    data class BitcoinReview(
        val rawPsbtBytes: ByteArray,
        val inspection: Psbt.PsbtInspection
    ) : PendingOfflineReview()

    data class SolanaReview(
        val rawMessageBytes: ByteArray,
        val inspection: SolanaTransaction.SolanaInspection,
        val serviceFeeNote: String
    ) : PendingOfflineReview()
}

data class SignedOfflineOutput(
    val chainLabel: String,
    val txIdOrSignature: String,
    val qrPayload: String,
    val suggestedFileName: String,
    val fileBytes: ByteArray
)

data class ColdWalletUiState(
    val hasVault: Boolean = false,
    val pairingPayload: AirGapProtocol.WatchOnlyPairingPayload? = null,
    val internetPermissionAbsentVerified: Boolean = true,
    val isBusy: Boolean = false,
    val pendingReview: PendingOfflineReview? = null,
    val signedOutput: SignedOfflineOutput? = null,
    val revealedMnemonic: List<String>? = null,
    val statusBanner: String? = null,
    val errorMessage: String? = null
)

class ColdWalletViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = ColdWalletRepository(application.applicationContext)

    private val _state = MutableStateFlow(ColdWalletUiState())
    val state: StateFlow<ColdWalletUiState> = _state.asStateFlow()

    init {
        val internetDenied = ContextCompat.checkSelfPermission(
            application.applicationContext,
            Manifest.permission.INTERNET
        ) != PackageManager.PERMISSION_GRANTED
        _state.update {
            it.copy(
                hasVault = repo.hasVault(),
                pairingPayload = repo.getPublicPairing(),
                internetPermissionAbsentVerified = internetDenied
            )
        }
    }

    fun generateOfflineMnemonic(wordCount: Int = 12): List<String> = Bip39.generateMnemonic(wordCount)

    fun createOrImportVault(mnemonic: String, pin: String, label: String) {
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.Default) {
                    repo.initializeVault(mnemonic, pin, label)
                }
            }.onSuccess { pairing ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        hasVault = true,
                        pairingPayload = pairing,
                        statusBanner = "Air-gapped Cold Vault initialized offline for BTC & SOL Mainnet."
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Failed to create Cold Vault")
                }
            }
        }
    }

    fun addNextBitcoinAddress() {
        runCatching {
            repo.addNextBitcoinAddress()
        }.onSuccess { updated ->
            _state.update {
                it.copy(
                    pairingPayload = updated,
                    errorMessage = null,
                    statusBanner = "Derived offline BTC Mainnet address m/84'/0'/0'/0/${updated.btcReceiveCount - 1}"
                )
            }
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "Unable to derive BTC address") }
        }
    }

    fun addNextSolanaAccount(pin: String, label: String) {
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.Default) {
                    repo.deriveAndAddSolanaAccount(pin, label)
                }
            }.onSuccess { updated ->
                val added = updated.resolvedSolanaAccounts().last()
                _state.update {
                    it.copy(
                        isBusy = false,
                        pairingPayload = updated,
                        statusBanner = "Derived offline SOL account m/44'/501'/${added.accountIndex}'/0'. Re-scan Pairing QR in Hot Wallet to sync."
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Failed to derive SOL account (check PIN)")
                }
            }
        }
    }

    fun inspectIncomingUnsigned(rawText: String?, rawBytes: ByteArray?) {
        val pairing = _state.value.pairingPayload ?: return
        val btcIdentity = repo.getBitcoinIdentity() ?: return

        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, errorMessage = null, signedOutput = null) }
            runCatching {
                withContext(Dispatchers.Default) {
                    val decoded = when {
                        rawBytes != null && rawBytes.size > 5 &&
                            rawBytes.copyOfRange(0, 5).contentEquals(byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte())) -> {
                            AirGapProtocol.DecodedPayload.UnsignedBitcoinPsbt(rawBytes)
                        }
                        rawText != null -> AirGapProtocol.decodeText(rawText)
                        rawBytes != null -> AirGapProtocol.decodeText(String(rawBytes, Charsets.UTF_8))
                        else -> throw IllegalArgumentException("Empty input")
                    }

                    when (decoded) {
                        is AirGapProtocol.DecodedPayload.UnsignedBitcoinPsbt,
                        is AirGapProtocol.DecodedPayload.SignedBitcoinPsbt -> {
                            val psbtBytes = when (decoded) {
                                is AirGapProtocol.DecodedPayload.UnsignedBitcoinPsbt -> decoded.psbtBytes
                                is AirGapProtocol.DecodedPayload.SignedBitcoinPsbt -> decoded.psbtBytes
                                else -> error("unreachable")
                            }
                            val inspection = Psbt.inspectForColdVault(psbtBytes, btcIdentity)
                            PendingOfflineReview.BitcoinReview(psbtBytes, inspection)
                        }
                        is AirGapProtocol.DecodedPayload.UnsignedSolanaTx -> {
                            val solMap = pairing.resolvedSolanaAccounts().associate { it.accountIndex to it.address }
                            val inspection = SolanaTransaction.inspectMessageForColdVault(
                                decoded.messageBytes,
                                solMap
                            )
                            PendingOfflineReview.SolanaReview(
                                rawMessageBytes = decoded.messageBytes,
                                inspection = inspection,
                                serviceFeeNote = decoded.meta.serviceFeeNote
                            )
                        }
                        else -> throw IllegalArgumentException(
                            "Expected an unsigned Bitcoin BIP-174 PSBT or unsigned Solana transaction from Aegis Hot Wallet"
                        )
                    }
                }
            }.onSuccess { review ->
                _state.update { it.copy(isBusy = false, pendingReview = review, errorMessage = null) }
            }.onFailure { err ->
                _state.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Failed to parse unsigned transaction")
                }
            }
        }
    }

    fun approveAndSignOffline(pin: String) {
        val review = _state.value.pendingReview ?: return

        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.Default) {
                    repo.withUnlockedSeed(pin) { seed ->
                        when (review) {
                            is PendingOfflineReview.BitcoinReview -> {
                                val signedPsbt = Psbt.signPsbtOffline(review.rawPsbtBytes, seed)
                                val finalizedPreview = Psbt.finalizeToRawTx(signedPsbt)
                                SignedOfflineOutput(
                                    chainLabel = "Bitcoin Mainnet (Signed BIP-174 PSBT)",
                                    txIdOrSignature = finalizedPreview.txid,
                                    qrPayload = AirGapProtocol.encodeSignedPsbt(signedPsbt),
                                    suggestedFileName = "aegis_btc_signed_${System.currentTimeMillis() / 1000}.psbt",
                                    fileBytes = signedPsbt
                                )
                            }
                            is PendingOfflineReview.SolanaReview -> {
                                val signed = SolanaTransaction.signMessageAutoMatchAccount(
                                    messageBytes = review.rawMessageBytes,
                                    seed = seed,
                                    preferredIndex = review.inspection.matchedAccountIndex
                                )
                                val feePayer = review.inspection.feePayerAddress
                                val qr = AirGapProtocol.encodeSignedSolana(signed.wireBytes, feePayer)
                                val fileJson = AirGapProtocol.json.encodeToString(
                                    AirGapProtocol.SolanaAirGapPayload.serializer(),
                                    AirGapProtocol.SolanaAirGapPayload(
                                        signed = true,
                                        payloadBase64 = Base64.getEncoder().encodeToString(signed.wireBytes),
                                        feePayerAddress = feePayer
                                    )
                                ).toByteArray(Charsets.UTF_8)
                                SignedOfflineOutput(
                                    chainLabel = "Solana Mainnet-Beta (Signed Ed25519 TX)",
                                    txIdOrSignature = signed.signatureBase58,
                                    qrPayload = qr,
                                    suggestedFileName = "aegis_sol_signed_${System.currentTimeMillis() / 1000}.soltx.json",
                                    fileBytes = fileJson
                                )
                            }
                        }
                    }
                }
            }.onSuccess { signed ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        pendingReview = null,
                        signedOutput = signed,
                        statusBanner = "Transaction cryptographically signed offline. Scan QR or import file in Hot Wallet to broadcast."
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Offline signing failed (check Vault PIN)")
                }
            }
        }
    }

    fun clearReviewAndSignedOutput() {
        _state.update { it.copy(pendingReview = null, signedOutput = null, errorMessage = null) }
    }

    fun revealMnemonic(pin: String) {
        runCatching {
            Bip39.normalizeWords(repo.unlockMnemonic(pin))
        }.onSuccess { words ->
            _state.update { it.copy(revealedMnemonic = words, errorMessage = null) }
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "Incorrect Cold Vault PIN") }
        }
    }

    fun hideMnemonic() {
        _state.update { it.copy(revealedMnemonic = null) }
    }

    fun wipeColdVault() {
        repo.wipeVault()
        _state.update {
            it.copy(
                hasVault = false,
                pairingPayload = null,
                pendingReview = null,
                signedOutput = null,
                revealedMnemonic = null,
                statusBanner = "Cold Vault permanently wiped."
            )
        }
    }

    fun dismissMessages() {
        _state.update { it.copy(errorMessage = null, statusBanner = null) }
    }
}
