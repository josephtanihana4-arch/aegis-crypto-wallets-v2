package com.aegis.coldwallet.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aegis.coldwallet.data.ColdPayMeGatePrefs
import com.aegis.coldwallet.data.ColdWalletRepository
import com.aegis.coldwallet.data.TrustedColdAddress
import com.aegis.coldwallet.network.ColdPayMeGateApi
import com.aegis.coldwallet.network.ColdPayMeGateMethod
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.bitcoin.Psbt
import com.aegis.wallet.core.crypto.Base58
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.solana.SolanaKeypair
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

data class GeneratedColdOnRamp(
    val payload: AirGapProtocol.ColdOnRampRequestPayload,
    val qrPayload: String,
    val suggestedFileName: String,
    val fileJsonBytes: ByteArray,
    val cryptographicallySigned: Boolean
)

data class GeneratedColdOffRamp(
    val payload: AirGapProtocol.ColdOffRampRequestPayload,
    val qrPayload: String,
    val suggestedFileName: String,
    val fileJsonBytes: ByteArray,
    val cryptographicallySigned: Boolean
)

data class OfflineMessageProof(
    val chainLabel: String,
    val address: String,
    val derivationPath: String,
    val publicKey: String,
    val message: String,
    val signature: String,
    val copyBlock: String
)

data class ColdWalletUiState(
    val hasVault: Boolean = false,
    val pairingPayload: AirGapProtocol.WatchOnlyPairingPayload? = null,
    val trustedAddresses: List<TrustedColdAddress> = emptyList(),
    val payMeGatePrefs: ColdPayMeGatePrefs = ColdPayMeGatePrefs(),
    val internetPermissionAbsentVerified: Boolean = true,
    val isBusy: Boolean = false,
    val isLoadingPayMeGate: Boolean = false,
    val payMeGateHealthy: Boolean? = null,
    val payMeGateMethods: List<ColdPayMeGateMethod> = emptyList(),
    val activeWebCheckout: ColdWebCheckoutState? = null,
    val pendingReview: PendingOfflineReview? = null,
    val signedOutput: SignedOfflineOutput? = null,
    val generatedOnRamp: GeneratedColdOnRamp? = null,
    val generatedOffRamp: GeneratedColdOffRamp? = null,
    val signedMessageProof: OfflineMessageProof? = null,
    val revealedMnemonic: List<String>? = null,
    val statusBanner: String? = null,
    val errorMessage: String? = null
) {
    val hasBuiltInPayMeGateKey: Boolean
        get() = com.aegis.coldwallet.BuildConfig.DEFAULT_PAYMEGATE_API_KEY.isNotBlank()
    val hasBuiltInPayMeGateRelay: Boolean
        get() = com.aegis.coldwallet.BuildConfig.DEFAULT_PAYMEGATE_RELAY_URL.isNotBlank()
    val hasBuiltInPayMeGate: Boolean
        get() = hasBuiltInPayMeGateKey || hasBuiltInPayMeGateRelay
    val effectivePayMeGateRelayUrl: String
        get() = com.aegis.coldwallet.BuildConfig.DEFAULT_PAYMEGATE_RELAY_URL.trim().trimEnd('/')
            .ifEmpty { payMeGatePrefs.relayUrl.trim().trimEnd('/') }
    val isUsingRelayMode: Boolean
        get() = !hasBuiltInPayMeGateKey && payMeGatePrefs.apiKey.isBlank() && effectivePayMeGateRelayUrl.isNotBlank()
    val isPayMeGateReady: Boolean
        get() = hasBuiltInPayMeGateKey || payMeGatePrefs.apiKey.isNotBlank() || effectivePayMeGateRelayUrl.isNotBlank()
}

class ColdWalletViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = ColdWalletRepository(application.applicationContext)
    private val payMeGateApi = ColdPayMeGateApi()

    private val _state = MutableStateFlow(ColdWalletUiState())
    val state: StateFlow<ColdWalletUiState> = _state.asStateFlow()

    private fun effectivePayMeGateApiKey(): String =
        com.aegis.coldwallet.BuildConfig.DEFAULT_PAYMEGATE_API_KEY.trim()
            .ifEmpty { _state.value.payMeGatePrefs.apiKey.trim() }

    private fun effectivePayMeGateRelayUrl(): String =
        com.aegis.coldwallet.BuildConfig.DEFAULT_PAYMEGATE_RELAY_URL.trim().trimEnd('/')
            .ifEmpty { _state.value.payMeGatePrefs.relayUrl.trim().trimEnd('/') }

    init {
        val internetDenied = ContextCompat.checkSelfPermission(
            application.applicationContext,
            Manifest.permission.INTERNET
        ) != PackageManager.PERMISSION_GRANTED
        _state.update {
            it.copy(
                hasVault = repo.hasVault(),
                pairingPayload = repo.getPublicPairing(),
                trustedAddresses = repo.getTrustedAddresses(),
                payMeGatePrefs = repo.getPayMeGatePrefs(),
                internetPermissionAbsentVerified = internetDenied
            )
        }
        if (effectivePayMeGateApiKey().isNotEmpty() || effectivePayMeGateRelayUrl().isNotEmpty()) {
            refreshColdPayMeGate(false)
        }
    }

    fun refreshColdPayMeGate(forceFetch: Boolean = false) {
        val apiKey = effectivePayMeGateApiKey()
        val relayUrl = effectivePayMeGateRelayUrl()
        if (apiKey.isEmpty() && relayUrl.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null) }
            val healthy = runCatching { payMeGateApi.checkHealth(relayUrl) }.getOrDefault(false)
            val methodsRes = runCatching { payMeGateApi.listPaymentMethods(apiKey, forceFetch, relayUrl) }
            _state.update { s ->
                s.copy(
                    isLoadingPayMeGate = false,
                    payMeGateHealthy = healthy,
                    payMeGateMethods = methodsRes.getOrNull() ?: s.payMeGateMethods,
                    errorMessage = methodsRes.exceptionOrNull()?.message
                )
            }
        }
    }

    fun launchColdPayMeGateWebView(
        isSellOffRamp: Boolean,
        asset: String,
        methodKeys: List<String>,
        amountDecimal: String,
        currency: String,
        email: String
    ) {
        val apiKey = effectivePayMeGateApiKey()
        val relayUrl = effectivePayMeGateRelayUrl()
        val pairing = _state.value.pairingPayload ?: return
        val btcAddr = pairing.btcReceiveAddress0
        val solAddr = pairing.solanaAddress
        val targetAddr = if (asset.equals("SOL", true)) solAddr else btcAddr
        val flowLabel = if (isSellOffRamp) "Sell / Off-Ramp" else "Buy / On-Ramp"

        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null, statusBanner = null) }
            runCatching {
                if (apiKey.isNotEmpty()) {
                    runCatching { payMeGateApi.syncBtcAndSolWallets(apiKey, btcAddr, solAddr) }
                }
                payMeGateApi.createOrder(
                    apiKey = apiKey,
                    amountDecimal = amountDecimal,
                    currency = currency,
                    paymentMethodsKeys = methodKeys,
                    customerEmail = email,
                    targetAsset = asset,
                    targetAddress = targetAddr,
                    description = "Aegis Cold Vault $asset $flowLabel ($amountDecimal $currency)",
                    relayUrl = relayUrl
                )
            }.onSuccess { order ->
                val badge = if (isSellOffRamp) "OFF-RAMP SELL" else "ON-RAMP"
                _state.update { s ->
                    s.copy(
                        isLoadingPayMeGate = false,
                        activeWebCheckout = ColdWebCheckoutState(
                            title = "Cold Vault • $flowLabel ($asset)",
                            subtitle = "${order.amount} ${order.currency} • Order ${order.orderUUID.take(8)}…",
                            url = order.checkoutUrl,
                            modeBadge = badge,
                            order = order
                        ),
                        statusBanner = "Live PayMeGate $flowLabel WebView ready (${order.amount} ${order.currency})"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isLoadingPayMeGate = false,
                        errorMessage = err.message ?: "Failed to create PayMeGate order"
                    )
                }
            }
        }
    }

    fun openChangeNowTerminal(isOffRamp: Boolean = false) {
        _state.update { s ->
            s.copy(
                activeWebCheckout = ColdWebCheckoutState(
                    title = if (isOffRamp) "ChangeNOW Off-Ramp (Sell Crypto)" else "ChangeNOW On-Ramp (Buy Crypto)",
                    subtitle = if (isOffRamp) "Live Crypto-to-Fiat Off-Ramp (BTC / SOL)" else "Live Fiat-to-Crypto On-Ramp (BTC / SOL)",
                    url = if (isOffRamp) com.aegis.coldwallet.BuildConfig.CHANGENOW_OFFRAMP_URL else com.aegis.coldwallet.BuildConfig.CHANGENOW_ONRAMP_URL,
                    modeBadge = if (isOffRamp) "CHANGENOW SELL" else "CHANGENOW BUY",
                    order = null
                )
            )
        }
    }

    fun openMoonPayTerminal(isOffRamp: Boolean = false) {
        val btcAddr = _state.value.pairingPayload?.btcReceiveAddress0.orEmpty()
        val url = if (isOffRamp) {
            com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.buildMoonPaySellUrl("btc", btcAddr)
        } else {
            com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.buildMoonPayBuyUrl("btc", btcAddr, paymentMethod = "google_pay")
        }
        _state.update { s ->
            s.copy(
                activeWebCheckout = ColdWebCheckoutState(
                    title = if (isOffRamp) "PayBox • MoonPay Off-Ramp (Sell)" else "PayBox • MoonPay Google Pay On-Ramp",
                    subtitle = if (isOffRamp) "Live MoonPay Crypto-to-Fiat Off-Ramp (BTC / SOL)" else "Live Google Pay & MoonPay Fiat-to-Crypto On-Ramp (BTC / SOL)",
                    url = url,
                    modeBadge = if (isOffRamp) "MOONPAY SELL" else "GOOGLE PAY",
                    order = null
                )
            )
        }
    }

    fun openPayBoxPluginTerminal(title: String, subtitle: String, url: String, modeBadge: String) {
        _state.update { s ->
            s.copy(
                activeWebCheckout = ColdWebCheckoutState(
                    title = title,
                    subtitle = subtitle,
                    url = url,
                    modeBadge = modeBadge,
                    order = null
                )
            )
        }
    }

    fun closeColdWebCheckout() {
        _state.update { it.copy(activeWebCheckout = null) }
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
                        trustedAddresses = repo.getTrustedAddresses(),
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

    // ---- Offline Trusted Recipient Whitelist ----

    fun addTrustedAddress(label: String, asset: String, address: String, note: String) {
        runCatching {
            repo.addTrustedAddress(label, asset, address, note)
        }.onSuccess { updated ->
            _state.update {
                it.copy(
                    trustedAddresses = updated,
                    errorMessage = null,
                    statusBanner = "Added trusted $asset recipient '$label' to Cold Vault Whitelist"
                )
            }
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "Could not save trusted address") }
        }
    }

    fun deleteTrustedAddress(id: String) {
        val updated = repo.deleteTrustedAddress(id)
        _state.update {
            it.copy(
                trustedAddresses = updated,
                statusBanner = "Removed address from Trusted Whitelist"
            )
        }
    }

    // ---- Air-Gapped Cold Vault On-Ramp & Payment Page Handoff Generator ----

    fun generateColdOnRampRequest(
        btcIndex: Int,
        solAccountIndex: Int,
        targetAsset: String,
        paymentMode: String,
        preferredProviderKey: String,
        amountDecimal: String,
        currency: String,
        pageTitle: String,
        allowCustomAmount: Boolean,
        pinToAuthenticateOptional: String?
    ) {
        val pairing = _state.value.pairingPayload ?: return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.Default) {
                    val cleanAmt = amountDecimal.trim()
                    require(Regex("^[0-9]{1,18}(\\.[0-9]{1,2})?$").matches(cleanAmt) && (cleanAmt.toDoubleOrNull() ?: 0.0) > 0.0) {
                        "Enter a valid positive amount (e.g. 25.00)"
                    }
                    val safeBtcIdx = btcIndex.coerceIn(0, (pairing.btcReceiveCount - 1).coerceAtLeast(0))
                    val btcAddr = if (safeBtcIdx == 0) {
                        pairing.btcReceiveAddress0
                    } else {
                        BitcoinSigner.deriveWatchOnlyAddress(pairing.btcAccountZpub, 0, safeBtcIdx).first
                    }
                    val solAccounts = pairing.resolvedSolanaAccounts()
                    val solAcct = solAccounts.firstOrNull { it.accountIndex == solAccountIndex } ?: solAccounts.first()

                    var req = AirGapProtocol.ColdOnRampRequestPayload(
                        version = 1,
                        vaultLabel = pairing.label,
                        btcMasterFingerprint = pairing.btcMasterFingerprint,
                        btcAddress = btcAddr,
                        btcDerivationPath = "m/84'/0'/0'/0/$safeBtcIdx",
                        solanaAddress = solAcct.address,
                        solanaDerivationPath = "m/44'/501'/${solAcct.accountIndex}'/0'",
                        targetAsset = targetAsset.uppercase(),
                        paymentMode = paymentMode.uppercase(),
                        preferredProviderKey = preferredProviderKey.trim().lowercase(),
                        amountDecimal = cleanAmt,
                        currency = currency.trim().uppercase(),
                        pageTitle = pageTitle.trim().take(120),
                        allowCustomAmount = allowCustomAmount
                    )

                    var signedProof = false
                    val pinClean = pinToAuthenticateOptional?.trim().orEmpty()
                    if (pinClean.isNotEmpty()) {
                        require(pinClean.length >= 6) { "Enter your 6+ digit Cold Vault PIN to sign the On-Ramp proof (or leave blank for unsigned QR)" }
                        val sigBase58 = repo.withUnlockedSeed(pinClean) { seed ->
                            val kp = SolanaKeypair.deriveFromSeed(seed, solAcct.accountIndex)
                            try {
                                val sig64 = SolanaKeypair.signMessage(
                                    AirGapProtocol.canonicalOnRampMessageBytes(req),
                                    kp.privateSeed32
                                )
                                Base58.encode(sig64)
                            } finally {
                                kp.wipe()
                            }
                        }
                        req = req.copy(ed25519ProofSignatureBase58 = sigBase58)
                        require(AirGapProtocol.verifyColdOnRampProof(req)) { "Cold Vault Ed25519 proof self-check failed" }
                        signedProof = true
                    }

                    val qrText = AirGapProtocol.encodeColdOnRamp(req)
                    val fileBytes = AirGapProtocol.json.encodeToString(
                        AirGapProtocol.ColdOnRampRequestPayload.serializer(),
                        req
                    ).toByteArray(Charsets.UTF_8)

                    GeneratedColdOnRamp(
                        payload = req,
                        qrPayload = qrText,
                        suggestedFileName = "aegis_cold_onramp_${System.currentTimeMillis() / 1000}.onramp.json",
                        fileJsonBytes = fileBytes,
                        cryptographicallySigned = signedProof
                    )
                }
            }.onSuccess { generated ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        generatedOnRamp = generated,
                        statusBanner = if (generated.cryptographicallySigned) {
                            "Signed Cold On-Ramp QR ready! Scan it in Aegis Hot Wallet to pay via PayMeGate directly into your Cold Vault."
                        } else {
                            "Cold On-Ramp QR ready! Scan it in Aegis Hot Wallet to launch PayMeGate On-Ramp directly into your Cold Vault."
                        }
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Failed to build Cold On-Ramp request")
                }
            }
        }
    }

    fun clearGeneratedOnRamp() {
        _state.update { it.copy(generatedOnRamp = null) }
    }

    fun savePayMeGatePrefs(apiKey: String, receiptEmail: String, relayUrl: String = "") {
        val cleanRelay = relayUrl.trim().trimEnd('/')
        if (cleanRelay.isNotEmpty() && !cleanRelay.startsWith("https://")) {
            _state.update { it.copy(errorMessage = "PayMeGate Relay URL must start with https://") }
            return
        }
        val saved = repo.savePayMeGatePrefs(
            ColdPayMeGatePrefs(apiKey = apiKey, receiptEmail = receiptEmail, relayUrl = cleanRelay)
        )
        _state.update {
            it.copy(
                payMeGatePrefs = saved,
                errorMessage = null,
                statusBanner = "Saved PayMeGate settings on this device."
            )
        }
        if (effectivePayMeGateApiKey().isNotEmpty() || effectivePayMeGateRelayUrl().isNotEmpty()) {
            refreshColdPayMeGate(true)
        }
    }

    // ---- Air-Gapped Cold Vault Off-Ramp (Sell Crypto) Handoff Generator ----

    fun generateColdOffRampRequest(
        btcIndex: Int,
        solAccountIndex: Int,
        sellAsset: String,
        sellAmountCrypto: String,
        fiatCurrency: String,
        fiatAmountTarget: String,
        offRampMode: String,
        preferredProviderKey: String,
        pinToAuthenticateOptional: String?
    ) {
        val pairing = _state.value.pairingPayload ?: return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.Default) {
                    val cleanCrypto = sellAmountCrypto.trim()
                    val cleanFiat = fiatAmountTarget.trim()
                    if (offRampMode.equals("PAYMEGATE_CRYPTO_ORDER", ignoreCase = true)) {
                        require(Regex("^[0-9]{1,18}(\\.[0-9]{1,2})?$").matches(cleanFiat) && (cleanFiat.toDoubleOrNull() ?: 0.0) > 0.0) {
                            "Enter a valid positive fiat amount (e.g. 50.00) for PayMeGate crypto sell order"
                        }
                    } else if (cleanCrypto.isNotEmpty()) {
                        require((cleanCrypto.toDoubleOrNull() ?: 0.0) > 0.0) {
                            "Enter a positive crypto amount (or leave blank to enter inside the Off-Ramp WebView)"
                        }
                    }
                    val safeBtcIdx = btcIndex.coerceIn(0, (pairing.btcReceiveCount - 1).coerceAtLeast(0))
                    val btcAddr = if (safeBtcIdx == 0) {
                        pairing.btcReceiveAddress0
                    } else {
                        BitcoinSigner.deriveWatchOnlyAddress(pairing.btcAccountZpub, 0, safeBtcIdx).first
                    }
                    val solAccounts = pairing.resolvedSolanaAccounts()
                    val solAcct = solAccounts.firstOrNull { it.accountIndex == solAccountIndex } ?: solAccounts.first()

                    var req = AirGapProtocol.ColdOffRampRequestPayload(
                        version = 1,
                        vaultLabel = pairing.label,
                        btcMasterFingerprint = pairing.btcMasterFingerprint,
                        btcAddress = btcAddr,
                        btcDerivationPath = "m/84'/0'/0'/0/$safeBtcIdx",
                        solanaAddress = solAcct.address,
                        solanaDerivationPath = "m/44'/501'/${solAcct.accountIndex}'/0'",
                        sellAsset = sellAsset.uppercase(),
                        sellAmountCrypto = cleanCrypto,
                        fiatCurrency = fiatCurrency.trim().uppercase(),
                        fiatAmountTarget = cleanFiat.ifBlank { "100.00" },
                        offRampMode = offRampMode.uppercase(),
                        preferredProviderKey = preferredProviderKey.trim().lowercase()
                    )

                    var signedProof = false
                    val pinClean = pinToAuthenticateOptional?.trim().orEmpty()
                    if (pinClean.isNotEmpty()) {
                        require(pinClean.length >= 6) { "Enter your 6+ digit Cold Vault PIN to sign the Off-Ramp proof (or leave blank)" }
                        val sigBase58 = repo.withUnlockedSeed(pinClean) { seed ->
                            val kp = SolanaKeypair.deriveFromSeed(seed, solAcct.accountIndex)
                            try {
                                val sig64 = SolanaKeypair.signMessage(
                                    AirGapProtocol.canonicalOffRampMessageBytes(req),
                                    kp.privateSeed32
                                )
                                Base58.encode(sig64)
                            } finally {
                                kp.wipe()
                            }
                        }
                        req = req.copy(ed25519ProofSignatureBase58 = sigBase58)
                        require(AirGapProtocol.verifyColdOffRampProof(req)) { "Cold Vault Ed25519 Off-Ramp proof self-check failed" }
                        signedProof = true
                    }

                    val qrText = AirGapProtocol.encodeColdOffRamp(req)
                    val fileBytes = AirGapProtocol.json.encodeToString(
                        AirGapProtocol.ColdOffRampRequestPayload.serializer(),
                        req
                    ).toByteArray(Charsets.UTF_8)

                    GeneratedColdOffRamp(
                        payload = req,
                        qrPayload = qrText,
                        suggestedFileName = "aegis_cold_offramp_${System.currentTimeMillis() / 1000}.offramp.json",
                        fileJsonBytes = fileBytes,
                        cryptographicallySigned = signedProof
                    )
                }
            }.onSuccess { generated ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        generatedOffRamp = generated,
                        statusBanner = "Cold Off-Ramp Sell QR ready! Scan it in Aegis Hot Wallet to open the live Off-Ramp Sell WebView."
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Failed to build Cold Off-Ramp request")
                }
            }
        }
    }

    fun clearGeneratedOffRamp() {
        _state.update { it.copy(generatedOffRamp = null) }
    }

    // ---- Offline Cryptographic Proof-of-Ownership Message Signer ----

    fun signProofOfOwnershipMessage(asset: String, accountIndex: Int, message: String, pin: String) {
        val cleanMsg = message.trim()
        if (cleanMsg.isEmpty()) {
            _state.update { it.copy(errorMessage = "Enter a challenge message to sign offline") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.Default) {
                    repo.withUnlockedSeed(pin) { seed ->
                        if (asset.equals("BTC", ignoreCase = true)) {
                            val proof = BitcoinSigner.signPersonalMessage(cleanMsg, seed, accountIndex)
                            val block = buildString {
                                appendLine("Network: Bitcoin Mainnet (BIP-84 P2WPKH)")
                                appendLine("Address: ${proof.address}")
                                appendLine("Path: ${proof.derivationPath}")
                                appendLine("PubKey (hex): ${proof.publicKeyHex}")
                                appendLine("Message: $cleanMsg")
                                appendLine("Signature (DER hex): ${proof.signatureDerHex}")
                            }.trim()
                            OfflineMessageProof(
                                chainLabel = "Bitcoin Mainnet (secp256k1 ECDSA)",
                                address = proof.address,
                                derivationPath = proof.derivationPath,
                                publicKey = proof.publicKeyHex,
                                message = cleanMsg,
                                signature = proof.signatureDerHex,
                                copyBlock = block
                            )
                        } else {
                            val kp = SolanaKeypair.deriveFromSeed(seed, accountIndex)
                            try {
                                val msgBytes = cleanMsg.toByteArray(Charsets.UTF_8)
                                val sig64 = SolanaKeypair.signMessage(msgBytes, kp.privateSeed32)
                                require(SolanaKeypair.verifySignature(msgBytes, sig64, kp.publicKey32)) {
                                    "Ed25519 self-verification failed"
                                }
                                val sigBase58 = Base58.encode(sig64)
                                val path = "m/44'/501'/$accountIndex'/0'"
                                val block = buildString {
                                    appendLine("Network: Solana Mainnet-Beta (Ed25519)")
                                    appendLine("Address: ${kp.addressBase58}")
                                    appendLine("Path: $path")
                                    appendLine("Message: $cleanMsg")
                                    appendLine("Signature (Base58): $sigBase58")
                                }.trim()
                                OfflineMessageProof(
                                    chainLabel = "Solana Mainnet-Beta (Ed25519)",
                                    address = kp.addressBase58,
                                    derivationPath = path,
                                    publicKey = kp.addressBase58,
                                    message = cleanMsg,
                                    signature = sigBase58,
                                    copyBlock = block
                                )
                            } finally {
                                kp.wipe()
                            }
                        }
                    }
                }
            }.onSuccess { proof ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        signedMessageProof = proof,
                        statusBanner = "Offline ${proof.chainLabel} ownership proof signed and verified!"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Offline message signing failed (check PIN)")
                }
            }
        }
    }

    fun clearSignedMessageProof() {
        _state.update { it.copy(signedMessageProof = null) }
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

    fun exportTrustWalletV3(pin: String): Result<String> = runCatching {
        val phrase = Bip39.normalizeWords(repo.unlockMnemonic(pin)).joinToString(" ")
        com.aegis.wallet.core.crypto.TrustWalletKeystore.encryptToTrustWalletJson(
            mnemonic = phrase,
            password = pin,
            walletName = "Main_Wallet_Cold_1",
            btcAddress = _state.value.pairingPayload?.btcReceiveAddress0.orEmpty(),
            solAddress = _state.value.pairingPayload?.solanaAddress.orEmpty()
        )
    }

    fun importTrustWalletV3(rawJson: String, password: String, onDone: (Result<String>) -> Unit) {
        viewModelScope.launch {
            val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching {
                    com.aegis.wallet.core.crypto.TrustWalletKeystore.decryptFromTrustWalletJson(rawJson, password)
                }
            }
            res.onSuccess { dec ->
                createOrImportVault(dec.mnemonic, password, dec.name)
                onDone(Result.success("Imported Trust Wallet (${dec.name})!"))
            }.onFailure { err ->
                onDone(Result.failure(err))
            }
        }
    }

    fun wipeColdVault() {
        repo.wipeVault()
        _state.update {
            it.copy(
                hasVault = false,
                pairingPayload = null,
                trustedAddresses = emptyList(),
                payMeGatePrefs = ColdPayMeGatePrefs(),
                pendingReview = null,
                signedOutput = null,
                generatedOnRamp = null,
                generatedOffRamp = null,
                signedMessageProof = null,
                revealedMnemonic = null,
                statusBanner = "Cold Vault permanently wiped."
            )
        }
    }

    fun dismissMessages() {
        _state.update { it.copy(errorMessage = null, statusBanner = null) }
    }
}
