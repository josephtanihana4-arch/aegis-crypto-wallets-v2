package com.aegis.hotwallet.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aegis.hotwallet.data.ActiveWalletMode
import com.aegis.hotwallet.data.HotWalletRepository
import com.aegis.hotwallet.data.HotWalletSettings
import com.aegis.hotwallet.data.PublicAccountCache
import com.aegis.hotwallet.data.SavedAddress
import com.aegis.hotwallet.service.PayMeGateBackgroundService
import com.aegis.hotwallet.network.BitcoinMainnetApi
import com.aegis.hotwallet.network.BitcoinMempoolScanResult
import com.aegis.hotwallet.network.BitcoinTxRecord
import com.aegis.hotwallet.network.LiveSpotPrices
import com.aegis.hotwallet.network.PayMeGateApi
import com.aegis.hotwallet.network.PayMeGateOrderRecord
import com.aegis.hotwallet.network.PayMeGatePaymentMethod
import com.aegis.hotwallet.network.PayMeGateProductPage
import com.aegis.hotwallet.network.PayMeGateWalletConfig
import com.aegis.hotwallet.network.PriceOracleApi
import com.aegis.hotwallet.network.SolanaAddressScanResult
import com.aegis.hotwallet.network.SolanaMainnetRpc
import com.aegis.hotwallet.network.SolanaSignatureRecord
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.airgap.PaymentUriParser
import com.aegis.wallet.core.bitcoin.BitcoinAccountIdentity
import com.aegis.wallet.core.bitcoin.BitcoinAddress
import com.aegis.wallet.core.bitcoin.BitcoinRecommendedFees
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.bitcoin.BitcoinTxBuilder
import com.aegis.wallet.core.bitcoin.BitcoinUtxo
import com.aegis.wallet.core.bitcoin.Psbt
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.fee.FeePolicy
import com.aegis.wallet.core.solana.SolanaKeypair
import com.aegis.wallet.core.solana.SolanaTransaction
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Base64
import java.util.Locale
import kotlin.math.roundToLong

enum class CryptoAsset { BTC, SOL }

data class DerivedBtcReceiveAddress(
    val index: Int,
    val path: String,
    val address: String
)

data class PendingColdTransfer(
    val asset: CryptoAsset,
    val unsignedQrPayload: String,
    val fileSuggestedName: String,
    val fileContentBytes: ByteArray,
    val summaryLines: List<Pair<String, String>>,
    val signedReadyTxId: String? = null,
    val signedRawBroadcastPayload: String? = null // BTC rawHex or SOL wireBase64
)

data class SendDraft(
    val asset: CryptoAsset = CryptoAsset.BTC,
    val recipient: String = "",
    val amountText: String = "",
    val contactLabel: String? = null
)

data class ActiveWebCheckout(
    val title: String,
    val subtitle: String,
    val url: String,
    val directProviderUrl: String? = null,
    val relatedOrder: PayMeGateOrderRecord? = null,
    val modeBadge: String = "ON-RAMP",
    val quickSendAsset: CryptoAsset? = null
)

data class IncomingColdOnRamp(
    val request: AirGapProtocol.ColdOnRampRequestPayload,
    val signatureVerified: Boolean
)

data class IncomingColdOffRamp(
    val request: AirGapProtocol.ColdOffRampRequestPayload,
    val signatureVerified: Boolean
)

data class HotWalletUiState(
    val hasHotWallet: Boolean = false,
    val hotAccount: PublicAccountCache? = null,
    val pairedColdVault: AirGapProtocol.WatchOnlyPairingPayload? = null,
    val activeMode: ActiveWalletMode = ActiveWalletMode.HOT_SIGNER,
    val settings: HotWalletSettings = HotWalletSettings(),

    // Multi-address HD selection
    val activeBtcReceiveIndex: Int = 0,
    val activeSolanaAccountIndex: Int = 0,
    val solanaBalancesByAddress: Map<String, Long> = emptyMap(),

    // Saved BTC & SOL Address Book (contacts / external watch addresses)
    val savedAddresses: List<SavedAddress> = emptyList(),
    val savedAddressLiveBalances: Map<String, String> = emptyMap(),
    val checkingBalanceId: String? = null,

    // Pre-filled send draft (from Address Book 1-tap Send or BIP-21 / Solana Pay QR)
    val sendDraft: SendDraft = SendDraft(),

    // Live BTC Mempool & Solana Mainnet Address Scanner
    val scannerQuery: String = "",
    val isScanningChain: Boolean = false,
    val btcMempoolScan: BitcoinMempoolScanResult? = null,
    val solanaScan: SolanaAddressScanResult? = null,

    // Live PayMeGate API, Fiat On-Ramp, Off-Ramp Sell & Hosted BTC/SOL Payment Pages
    val isLoadingPayMeGate: Boolean = false,
    val backgroundServiceRunning: Boolean = false,
    val payMeGateHealthy: Boolean? = null,
    val payMeGateWallet: PayMeGateWalletConfig? = null,
    val payMeGateMethods: List<PayMeGatePaymentMethod> = emptyList(),
    val payMeGatePages: List<PayMeGateProductPage> = emptyList(),
    val payMeGateOrders: List<PayMeGateOrderRecord> = emptyList(),
    val activeCheckoutOrder: PayMeGateOrderRecord? = null,
    val activeWebCheckout: ActiveWebCheckout? = null,
    val showPaymentChoiceModal: Boolean = false,
    val preselectedProviderKey: String? = null,
    val incomingColdOnRamp: IncomingColdOnRamp? = null,
    val showSellOffRampModal: Boolean = false,
    val preselectedOffRampProviderKey: String? = null,
    val incomingColdOffRamp: IncomingColdOffRamp? = null,

    // Live Mainnet market & chain state
    val isRefreshing: Boolean = false,
    val prices: LiveSpotPrices? = null,
    val btcConfirmedSats: Long = 0L,
    val btcUnconfirmedSats: Long = 0L,
    val btcUtxos: List<BitcoinUtxo> = emptyList(),
    val btcRecentTxs: List<BitcoinTxRecord> = emptyList(),
    val btcRecommendedFees: BitcoinRecommendedFees = BitcoinRecommendedFees(15, 10, 6, 3, 1),
    val solLamports: Long = 0L,
    val solRecentSigs: List<SolanaSignatureRecord> = emptyList(),
    val solRpcUsed: String = "https://api.mainnet-beta.solana.com",

    // Send & broadcast status
    val isSending: Boolean = false,
    val pendingColdTransfer: PendingColdTransfer? = null,
    val lastBroadcastAsset: CryptoAsset? = null,
    val lastBroadcastTxId: String? = null,
    val statusBanner: String? = null,
    val errorMessage: String? = null,

    // Revealed mnemonic (ephemeral, cleared immediately on close)
    val revealedMnemonic: List<String>? = null
) {
    val hasAnyWallet: Boolean get() = hotAccount != null || pairedColdVault != null

    val activeBtcIdentity: BitcoinAccountIdentity?
        get() = when (activeMode) {
            ActiveWalletMode.HOT_SIGNER -> hotAccount?.toBitcoinIdentity()
            ActiveWalletMode.COLD_WATCH_ONLY -> pairedColdVault?.let {
                BitcoinAccountIdentity(
                    masterFingerprintHex = it.btcMasterFingerprint,
                    accountZpub = it.btcAccountZpub,
                    receiveAddress0 = it.btcReceiveAddress0,
                    receivePubKeyHex0 = it.btcReceivePubKeyHex0,
                    changeAddress0 = it.btcChangeAddress0,
                    changePubKeyHex0 = it.btcChangePubKeyHex0
                )
            }
        }

    val activeBtcReceiveCount: Int
        get() = when (activeMode) {
            ActiveWalletMode.HOT_SIGNER -> (hotAccount?.btcReceiveCount ?: 1).coerceIn(1, 25)
            ActiveWalletMode.COLD_WATCH_ONLY -> (pairedColdVault?.btcReceiveCount ?: 1).coerceIn(1, 25)
        }

    val derivedBtcReceiveAddresses: List<DerivedBtcReceiveAddress>
        get() {
            val id = activeBtcIdentity ?: return emptyList()
            return List(activeBtcReceiveCount) { idx ->
                val addr = if (idx == 0) {
                    id.receiveAddress0
                } else {
                    BitcoinSigner.deriveWatchOnlyAddress(id.accountZpub, 0, idx).first
                }
                DerivedBtcReceiveAddress(idx, "m/84'/0'/0'/0/$idx", addr)
            }
        }

    val activeBtcReceiveAddress: String
        get() {
            val list = derivedBtcReceiveAddresses
            return list.getOrNull(activeBtcReceiveIndex)?.address ?: list.firstOrNull()?.address.orEmpty()
        }

    val activeSolanaAccounts: List<AirGapProtocol.SolanaPublicAccount>
        get() = when (activeMode) {
            ActiveWalletMode.HOT_SIGNER -> hotAccount?.resolvedSolanaAccounts().orEmpty()
            ActiveWalletMode.COLD_WATCH_ONLY -> pairedColdVault?.resolvedSolanaAccounts().orEmpty()
        }

    val activeSolAccount: AirGapProtocol.SolanaPublicAccount?
        get() = activeSolanaAccounts.firstOrNull { it.accountIndex == activeSolanaAccountIndex }
            ?: activeSolanaAccounts.firstOrNull()

    val activeSolAddress: String?
        get() = activeSolAccount?.address

    val btcTotalSats: Long get() = btcConfirmedSats + btcUnconfirmedSats
    val btcUsdValue: Double get() = (btcTotalSats / 100_000_000.0) * (prices?.btcUsd ?: 0.0)
    val solUsdValue: Double get() = (solLamports / 1_000_000_000.0) * (prices?.solUsd ?: 0.0)
    val totalUsdValue: Double get() = btcUsdValue + solUsdValue

    val fiatOnRampMethods: List<PayMeGatePaymentMethod> get() = payMeGateMethods.filterNot { it.isCrypto }
    val hasCryptoMethod: Boolean get() = payMeGateMethods.any { it.isCrypto }
    val hasBuiltInPayMeGateKey: Boolean
        get() = com.aegis.hotwallet.BuildConfig.DEFAULT_PAYMEGATE_API_KEY.isNotBlank()
    val hasBuiltInPayMeGateRelay: Boolean
        get() = com.aegis.hotwallet.BuildConfig.DEFAULT_PAYMEGATE_RELAY_URL.isNotBlank()
    val hasBuiltInPayMeGate: Boolean
        get() = hasBuiltInPayMeGateKey || hasBuiltInPayMeGateRelay
    val effectivePayMeGateRelayUrl: String
        get() = com.aegis.hotwallet.BuildConfig.DEFAULT_PAYMEGATE_RELAY_URL.trim().trimEnd('/')
            .ifEmpty { settings.payMeGateRelayUrl.trim().trimEnd('/') }
    val isUsingRelayMode: Boolean
        get() = !hasBuiltInPayMeGateKey && settings.payMeGateApiKey.isBlank() && effectivePayMeGateRelayUrl.isNotBlank()
    val isPaymentServiceReady: Boolean
        get() = hasBuiltInPayMeGateKey || settings.payMeGateApiKey.isNotBlank() || effectivePayMeGateRelayUrl.isNotBlank()

    val effectiveOnRampBtcAddress: String
        get() = incomingColdOnRamp?.request?.btcAddress?.takeIf { it.isNotBlank() } ?: activeBtcReceiveAddress

    val effectiveOnRampSolAddress: String
        get() = incomingColdOnRamp?.request?.solanaAddress?.takeIf { it.isNotBlank() } ?: activeSolAddress.orEmpty()

    val isColdVaultOnRampTarget: Boolean
        get() = incomingColdOnRamp != null || activeMode == ActiveWalletMode.COLD_WATCH_ONLY

    val isColdVaultOffRampSource: Boolean
        get() = incomingColdOffRamp != null || activeMode == ActiveWalletMode.COLD_WATCH_ONLY

    val effectiveOffRampBtcAddress: String
        get() = incomingColdOffRamp?.request?.btcAddress?.takeIf { it.isNotBlank() } ?: effectiveOnRampBtcAddress

    val effectiveOffRampSolAddress: String
        get() = incomingColdOffRamp?.request?.solanaAddress?.takeIf { it.isNotBlank() } ?: effectiveOnRampSolAddress

    val effectiveOnRampVaultLabel: String
        get() = incomingColdOnRamp?.request?.vaultLabel?.takeIf { it.isNotBlank() }
            ?: incomingColdOffRamp?.request?.vaultLabel?.takeIf { it.isNotBlank() }
            ?: if (activeMode == ActiveWalletMode.COLD_WATCH_ONLY) (pairedColdVault?.label ?: "Cold Vault") else "Hot Wallet"
}

class HotWalletViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = HotWalletRepository(application.applicationContext)
    private val btcApi = BitcoinMainnetApi()
    private val solRpc = SolanaMainnetRpc()
    private val priceApi = PriceOracleApi()
    private val payMeGateApi = PayMeGateApi()

    private val _state = MutableStateFlow(HotWalletUiState())
    val state: StateFlow<HotWalletUiState> = _state.asStateFlow()

    init {
        observeBackgroundPaymentService()
        loadLocalState()
    }

    private fun observeBackgroundPaymentService() {
        viewModelScope.launch {
            PayMeGateBackgroundService.snapshot.collect { snap ->
                _state.update { s ->
                    s.copy(
                        backgroundServiceRunning = snap.running,
                        payMeGateHealthy = snap.healthy ?: s.payMeGateHealthy,
                        payMeGateMethods = snap.methods.ifEmpty { s.payMeGateMethods },
                        payMeGateWallet = snap.wallet ?: s.payMeGateWallet,
                        payMeGatePages = snap.pages.ifEmpty { s.payMeGatePages },
                        payMeGateOrders = snap.orders.ifEmpty { s.payMeGateOrders }
                    )
                }
            }
        }
    }

    private fun loadLocalState() {
        val hotPub = repo.getHotPublicAccount()
        val cold = repo.getPairedColdVault()
        val settings = repo.getSettings()
        val saved = repo.getSavedAddresses()
        val pmgOrders = repo.getPayMeGateOrders()
        val mode = when {
            hotPub != null -> ActiveWalletMode.HOT_SIGNER
            cold != null -> ActiveWalletMode.COLD_WATCH_ONLY
            else -> ActiveWalletMode.HOT_SIGNER
        }
        _state.update {
            it.copy(
                hasHotWallet = repo.hasHotVault(),
                hotAccount = hotPub,
                pairedColdVault = cold,
                activeMode = mode,
                settings = settings,
                savedAddresses = saved,
                payMeGateOrders = pmgOrders
            )
        }
        if (hotPub != null || cold != null) {
            refreshPortfolio()
        }
        PayMeGateBackgroundService.startOrSync(getApplication(), forceSync = false)
        if (repo.getBackgroundPayMeGateApiKey().isNotEmpty() || repo.getBackgroundPayMeGateRelayUrl().isNotEmpty()) {
            refreshPayMeGate()
        }
    }

    fun generateFreshMnemonic(wordCount: Int = 12): List<String> = Bip39.generateMnemonic(wordCount)

    fun setupHotWallet(mnemonic: String, pin: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            runCatching {
                repo.createOrImportHotWallet(mnemonic, pin)
            }.onSuccess { pub ->
                _state.update {
                    it.copy(
                        hasHotWallet = true,
                        hotAccount = pub,
                        activeMode = ActiveWalletMode.HOT_SIGNER,
                        activeBtcReceiveIndex = 0,
                        activeSolanaAccountIndex = 0,
                        errorMessage = null,
                        statusBanner = "Hot Wallet initialized on Bitcoin & Solana Mainnet"
                    )
                }
                refreshPortfolio()
                onSuccess()
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message ?: "Failed to initialize Hot Wallet") }
            }
        }
    }

    fun importColdPairing(rawText: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching {
                val decoded = AirGapProtocol.decodeText(rawText)
                val pairing = (decoded as? AirGapProtocol.DecodedPayload.WatchPairing)?.data
                    ?: throw IllegalArgumentException("Expected a Cold Vault Watch-Only Pairing QR or JSON file")
                repo.savePairedColdVault(pairing)
                pairing
            }.onSuccess { pairing ->
                _state.update {
                    it.copy(
                        pairedColdVault = pairing,
                        activeMode = ActiveWalletMode.COLD_WATCH_ONLY,
                        activeBtcReceiveIndex = 0,
                        activeSolanaAccountIndex = pairing.resolvedSolanaAccounts().firstOrNull()?.accountIndex ?: 0,
                        errorMessage = null,
                        statusBanner = "Paired Cold Vault '${pairing.label}' (${pairing.btcReceiveCount} BTC & ${pairing.resolvedSolanaAccounts().size} SOL address(es))"
                    )
                }
                refreshPortfolio()
                onSuccess()
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message ?: "Invalid Cold Vault pairing data") }
            }
        }
    }

    fun switchMode(mode: ActiveWalletMode) {
        val current = _state.value
        if (mode == ActiveWalletMode.HOT_SIGNER && current.hotAccount == null) return
        if (mode == ActiveWalletMode.COLD_WATCH_ONLY && current.pairedColdVault == null) return
        _state.update {
            it.copy(
                activeMode = mode,
                activeBtcReceiveIndex = 0,
                activeSolanaAccountIndex = 0,
                pendingColdTransfer = null,
                btcConfirmedSats = 0L,
                btcUnconfirmedSats = 0L,
                btcUtxos = emptyList(),
                btcRecentTxs = emptyList(),
                solLamports = 0L,
                solRecentSigs = emptyList(),
                solanaBalancesByAddress = emptyMap()
            )
        }
        refreshPortfolio()
    }

    // ---- Saved BTC & SOL Address Book ----

    fun addSavedAddress(label: String, asset: CryptoAsset, address: String, note: String) {
        runCatching {
            repo.addSavedAddress(label, asset.name, address, note)
        }.onSuccess { updated ->
            _state.update {
                it.copy(
                    savedAddresses = updated,
                    errorMessage = null,
                    statusBanner = "Added ${asset.name} Mainnet address '$label' to Address Book"
                )
            }
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "Could not save address") }
        }
    }

    fun deleteSavedAddress(id: String) {
        val updated = repo.deleteSavedAddress(id)
        _state.update {
            it.copy(
                savedAddresses = updated,
                savedAddressLiveBalances = it.savedAddressLiveBalances - id,
                statusBanner = "Address removed"
            )
        }
    }

    fun checkSavedAddressLiveBalance(entry: SavedAddress) {
        val settings = _state.value.settings
        viewModelScope.launch {
            _state.update { it.copy(checkingBalanceId = entry.id, errorMessage = null) }
            runCatching {
                if (entry.asset == "BTC") {
                    val sats = btcApi.fetchSingleAddressBalanceSats(entry.address, settings.customBtcApiUrl)
                    String.format(Locale.US, "%.8f BTC (%d sats)", sats / 1e8, sats)
                } else {
                    val lamports = solRpc.getBalance(entry.address, settings.customSolRpcUrl)
                    String.format(Locale.US, "%.6f SOL (%d lamports)", lamports / 1e9, lamports)
                }
            }.onSuccess { formatted ->
                _state.update {
                    it.copy(
                        checkingBalanceId = null,
                        savedAddressLiveBalances = it.savedAddressLiveBalances + (entry.id to formatted)
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        checkingBalanceId = null,
                        errorMessage = "Live Mainnet lookup failed for ${entry.label}: ${err.message}"
                    )
                }
            }
        }
    }

    // ---- Multi-Address HD Wallet Expansion (Real BIP-84 & SLIP-0010) ----

    fun addNextBitcoinReceiveAddress() {
        runCatching {
            if (_state.value.activeMode == ActiveWalletMode.HOT_SIGNER) {
                val updated = repo.incrementHotBtcReceiveCount()
                _state.update {
                    it.copy(
                        hotAccount = updated,
                        activeBtcReceiveIndex = updated.btcReceiveCount - 1,
                        errorMessage = null,
                        statusBanner = "Derived real Bitcoin Mainnet address m/84'/0'/0'/0/${updated.btcReceiveCount - 1}"
                    )
                }
            } else {
                val updated = repo.incrementColdBtcReceiveCount()
                _state.update {
                    it.copy(
                        pairedColdVault = updated,
                        activeBtcReceiveIndex = updated.btcReceiveCount - 1,
                        errorMessage = null,
                        statusBanner = "Derived watch-only Cold BTC address m/84'/0'/0'/0/${updated.btcReceiveCount - 1} from zpub"
                    )
                }
            }
            refreshPortfolio()
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "Unable to derive new BTC address") }
        }
    }

    fun selectActiveBtcReceiveIndex(index: Int) {
        val max = _state.value.activeBtcReceiveCount - 1
        _state.update { it.copy(activeBtcReceiveIndex = index.coerceIn(0, max)) }
    }

    fun addNextHotSolanaAccount(pin: String, label: String) {
        viewModelScope.launch {
            runCatching {
                repo.deriveAndAddHotSolanaAccount(pin, label)
            }.onSuccess { updated ->
                val added = updated.resolvedSolanaAccounts().last()
                _state.update {
                    it.copy(
                        hotAccount = updated,
                        activeSolanaAccountIndex = added.accountIndex,
                        errorMessage = null,
                        statusBanner = "Derived real Solana account m/44'/501'/${added.accountIndex}'/0' (${added.address.take(8)}…)"
                    )
                }
                refreshPortfolio()
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message ?: "Failed to derive new Solana account (check PIN)") }
            }
        }
    }

    fun selectActiveSolanaAccount(accountIndex: Int) {
        _state.update { it.copy(activeSolanaAccountIndex = accountIndex) }
        refreshPortfolio()
    }

    // ---- Send Draft Helpers (Address Book -> Send & BIP-21 / Solana Pay QR) ----

    fun updateSendDraft(
        asset: CryptoAsset? = null,
        recipient: String? = null,
        amountText: String? = null,
        contactLabel: String? = null,
        clearContactLabel: Boolean = false
    ) {
        _state.update { s ->
            s.copy(
                sendDraft = s.sendDraft.copy(
                    asset = asset ?: s.sendDraft.asset,
                    recipient = recipient ?: s.sendDraft.recipient,
                    amountText = amountText ?: s.sendDraft.amountText,
                    contactLabel = if (clearContactLabel) null else (contactLabel ?: s.sendDraft.contactLabel)
                )
            )
        }
    }

    fun estimateMaxSendBtcSats(recipientAddress: String?, feeRateSatPerVByte: Long): Long {
        val s = _state.value
        val btcPrice = s.prices?.btcUsd ?: 90_000.0
        return BitcoinTxBuilder.estimateMaxSendableSats(
            utxos = s.btcUtxos,
            recipientAddress = recipientAddress,
            feeRateSatPerVByte = feeRateSatPerVByte,
            btcUsdPrice = btcPrice,
            treasuryAddress = s.settings.btcTreasuryAddress.takeIf { it.isNotBlank() }
        )
    }

    fun estimateMaxSendSolLamports(): Long {
        val s = _state.value
        val solPrice = s.prices?.solUsd ?: 180.0
        val svcQuote = FeePolicy.calculateSolanaServiceFee(
            solUsdPrice = solPrice,
            treasuryAddress = s.settings.solTreasuryAddress.takeIf { it.isNotBlank() }
        )
        val reserve = SolanaKeypair.BASE_NETWORK_FEE_LAMPORTS + svcQuote.onChainLamports
        return (s.solLamports - reserve).coerceAtLeast(0L)
    }

    fun refreshPortfolio() {
        val snapshot = _state.value
        val btcId = snapshot.activeBtcIdentity
        val solAddr = snapshot.activeSolAddress
        val allSolAccounts = snapshot.activeSolanaAccounts
        if (btcId == null && solAddr == null) return

        viewModelScope.launch {
            _state.update { it.copy(isRefreshing = true, errorMessage = null) }
            val errors = mutableListOf<String>()

            val priceJob = async { runCatching { priceApi.fetchSpotPrices() } }
            val btcJob = async {
                btcId?.let { id ->
                    runCatching {
                        btcApi.fetchPortfolio(
                            identity = id,
                            receiveCount = snapshot.activeBtcReceiveCount,
                            customBaseUrl = snapshot.settings.customBtcApiUrl
                        )
                    }
                }
            }
            val solJob = async {
                solAddr?.let { addr ->
                    runCatching { solRpc.fetchPortfolio(addr, snapshot.settings.customSolRpcUrl) }
                }
            }
            val extraSolJob = async {
                val map = mutableMapOf<String, Long>()
                for (acct in allSolAccounts) {
                    if (acct.address != solAddr) {
                        runCatching { solRpc.getBalance(acct.address, snapshot.settings.customSolRpcUrl) }
                            .onSuccess { map[acct.address] = it }
                    }
                }
                map
            }

            val priceRes = priceJob.await()
            val btcRes = btcJob.await()
            val solRes = solJob.await()
            val extraSolBalances = extraSolJob.await()

            priceRes.onFailure { errors.add("Prices: ${it.message}") }
            btcRes?.onFailure { errors.add("Bitcoin API: ${it.message}") }
            solRes?.onFailure { errors.add("Solana RPC: ${it.message}") }

            _state.update { s ->
                val btcData = btcRes?.getOrNull()
                val solData = solRes?.getOrNull()
                val updatedSolMap = s.solanaBalancesByAddress.toMutableMap().apply {
                    putAll(extraSolBalances)
                    if (solAddr != null && solData != null) {
                        this[solAddr] = solData.lamports
                    }
                }
                s.copy(
                    isRefreshing = false,
                    prices = priceRes.getOrNull() ?: s.prices,
                    btcConfirmedSats = btcData?.confirmedSats ?: s.btcConfirmedSats,
                    btcUnconfirmedSats = btcData?.unconfirmedSats ?: s.btcUnconfirmedSats,
                    btcUtxos = btcData?.utxos ?: s.btcUtxos,
                    btcRecentTxs = btcData?.recentTxs ?: s.btcRecentTxs,
                    btcRecommendedFees = btcData?.recommendedFees ?: s.btcRecommendedFees,
                    solLamports = solData?.lamports ?: s.solLamports,
                    solRecentSigs = solData?.recentSignatures ?: s.solRecentSigs,
                    solRpcUsed = solData?.rpcEndpointUsed ?: s.solRpcUsed,
                    solanaBalancesByAddress = updatedSolMap,
                    errorMessage = errors.takeIf { it.isNotEmpty() }?.joinToString(" | ")
                )
            }
        }
    }

    fun sendBitcoin(
        recipientAddress: String,
        amountBtcText: String,
        feeRateSatPerVByte: Long,
        pinForHotSign: String?
    ) {
        val current = _state.value
        val btcId = current.activeBtcIdentity ?: return
        viewModelScope.launch {
            _state.update { it.copy(isSending = true, errorMessage = null, statusBanner = null) }
            runCatching {
                val amountBtc = amountBtcText.trim().toDoubleOrNull()
                    ?: throw IllegalArgumentException("Enter a valid BTC amount")
                val amountSats = (amountBtc * 100_000_000.0).roundToLong()
                require(amountSats > 0L) { "Amount must be greater than 0" }

                val btcPrice = current.prices?.btcUsd
                    ?: runCatching { priceApi.fetchSpotPrices().btcUsd }.getOrDefault(90_000.0)

                // Always pull fresh UTXOs across ALL derived BIP-84 addresses before building a Mainnet tx
                val freshBtc = btcApi.fetchPortfolio(
                    identity = btcId,
                    receiveCount = current.activeBtcReceiveCount,
                    customBaseUrl = current.settings.customBtcApiUrl
                )
                val btcDecision = com.aegis.hotwallet.network.OutboundSendGuard.evaluateBtcSend(
                    availableSats = freshBtc.confirmedSats + freshBtc.unconfirmedSats,
                    requestedSats = amountSats,
                    estimatedFeeSats = (feeRateSatPerVByte * 141L).coerceAtLeast(141L)
                )
                if (!btcDecision.approved) {
                    throw IllegalStateException(btcDecision.message)
                }
                val plan = BitcoinTxBuilder.buildTransaction(
                    utxos = freshBtc.utxos,
                    accountIdentity = btcId,
                    recipientAddress = recipientAddress.trim(),
                    amountSats = amountSats,
                    feeRateSatPerVByte = feeRateSatPerVByte,
                    btcUsdPrice = btcPrice,
                    treasuryAddress = current.settings.btcTreasuryAddress.takeIf { it.isNotBlank() }
                )

                if (current.activeMode == ActiveWalletMode.HOT_SIGNER) {
                    val pin = pinForHotSign?.takeIf { it.length >= 6 }
                        ?: throw IllegalArgumentException("Enter your Hot Wallet PIN to sign")
                    val signed = repo.withUnlockedHotSeed(pin) { seed ->
                        BitcoinSigner.signTransactionDirect(plan.unsignedTx, seed)
                    }
                    val broadcastTxId = btcApi.broadcastTransaction(signed.rawHex, current.settings.customBtcApiUrl)
                    _state.update {
                        it.copy(
                            isSending = false,
                            sendDraft = SendDraft(asset = CryptoAsset.BTC),
                            lastBroadcastAsset = CryptoAsset.BTC,
                            lastBroadcastTxId = broadcastTxId,
                            statusBanner = "Broadcasted Bitcoin Mainnet TX: $broadcastTxId"
                        )
                    }
                    refreshPortfolio()
                } else {
                    val psbtBytes = Psbt.createUnsignedPsbt(plan.unsignedTx)
                    val qrPayload = AirGapProtocol.encodeUnsignedPsbt(psbtBytes)
                    val summary = listOf(
                        "Network" to "Bitcoin Mainnet (BIP-84 SegWit)",
                        "Recipient" to recipientAddress.trim(),
                        "Send Amount" to "${plan.recipientAmountSats} sats (${"%.8f".format(Locale.US, plan.recipientAmountSats / 1e8)} BTC)",
                        "Miner Fee" to "${plan.minerFeeSats} sats (${plan.feeRateSatPerVByte} sat/vB, ~${plan.estimatedVBytes} vB)",
                        "App Service Fee" to plan.serviceFeeQuote.explanation,
                        "Change Returning" to "${plan.changeAmountSats} sats"
                    )
                    _state.update {
                        it.copy(
                            isSending = false,
                            pendingColdTransfer = PendingColdTransfer(
                                asset = CryptoAsset.BTC,
                                unsignedQrPayload = qrPayload,
                                fileSuggestedName = "aegis_btc_unsigned_${System.currentTimeMillis() / 1000}.psbt",
                                fileContentBytes = psbtBytes,
                                summaryLines = summary
                            )
                        )
                    }
                }
            }.onFailure { err ->
                _state.update { it.copy(isSending = false, errorMessage = err.message ?: "Bitcoin send failed") }
            }
        }
    }

    fun sendSolana(
        recipientAddress: String,
        amountSolText: String,
        pinForHotSign: String?
    ) {
        val current = _state.value
        val activeSol = current.activeSolAccount ?: return
        val senderAddr = activeSol.address
        val senderAccountIdx = activeSol.accountIndex
        viewModelScope.launch {
            _state.update { it.copy(isSending = true, errorMessage = null, statusBanner = null) }
            runCatching {
                val cleanRecipient = recipientAddress.trim()
                require(SolanaKeypair.isValidSolanaAddress(cleanRecipient)) {
                    "Invalid Solana Mainnet recipient address"
                }
                val amountSol = amountSolText.trim().toDoubleOrNull()
                    ?: throw IllegalArgumentException("Enter a valid SOL amount")
                val amountLamports = (amountSol * SolanaKeypair.LAMPORTS_PER_SOL.toDouble()).roundToLong()
                require(amountLamports > 0L) { "SOL amount must be greater than 0" }

                val solPrice = current.prices?.solUsd
                    ?: runCatching { priceApi.fetchSpotPrices().solUsd }.getOrDefault(180.0)
                val customRpc = current.settings.customSolRpcUrl
                val treasuryAddr = current.settings.solTreasuryAddress.trim().takeIf { it.isNotEmpty() }

                val treasuryLamports = if (treasuryAddr != null && SolanaKeypair.isValidSolanaAddress(treasuryAddr)) {
                    runCatching { solRpc.getBalance(treasuryAddr, customRpc) }.getOrNull()
                } else null

                val serviceFeeQuote = FeePolicy.calculateSolanaServiceFee(
                    solUsdPrice = solPrice,
                    treasuryAddress = treasuryAddr,
                    treasuryCurrentLamports = treasuryLamports
                )

                val freshSolLamports = solRpc.getBalance(senderAddr, customRpc)
                val solDecision = com.aegis.hotwallet.network.OutboundSendGuard.evaluateSolSend(
                    availableLamports = freshSolLamports,
                    requestedLamports = amountLamports,
                    estimatedFeeLamports = 5_000L
                )
                if (!solDecision.approved) {
                    throw IllegalStateException(solDecision.message)
                }

                val transfers = mutableListOf(
                    SolanaTransaction.TransferSpec(senderAddr, cleanRecipient, amountLamports, "Recipient")
                )
                val feeTreasury = serviceFeeQuote.treasuryAddress
                if (serviceFeeQuote.appliedOnChain && feeTreasury != null) {
                    transfers.add(
                        SolanaTransaction.TransferSpec(
                            senderAddr,
                            feeTreasury,
                            serviceFeeQuote.onChainLamports,
                            "App Service Fee (\$0.0001 USD)"
                        )
                    )
                }

                val liveBalance = solRpc.getBalance(senderAddr, customRpc)
                val blockhashRes = solRpc.getLatestBlockhash(customRpc)
                val messageBytes = SolanaTransaction.buildTransferMessage(
                    feePayerAddress = senderAddr,
                    recentBlockhashBase58 = blockhashRes.blockhash,
                    transfers = transfers
                )
                val liveNetworkFee = solRpc.getFeeForMessage(
                    Base64.getEncoder().encodeToString(messageBytes),
                    customRpc
                )
                val totalNeeded = amountLamports + serviceFeeQuote.onChainLamports + liveNetworkFee
                require(liveBalance >= totalNeeded) {
                    "Insufficient SOL balance: available ${"%.6f".format(Locale.US, liveBalance / 1e9)} SOL, need ${"%.6f".format(Locale.US, totalNeeded / 1e9)} SOL (including $liveNetworkFee lamports network fee)"
                }

                if (current.activeMode == ActiveWalletMode.HOT_SIGNER) {
                    val pin = pinForHotSign?.takeIf { it.length >= 6 }
                        ?: throw IllegalArgumentException("Enter your Hot Wallet PIN to sign")
                    val signed = repo.withUnlockedHotSeed(pin) { seed ->
                        SolanaTransaction.signMessageToWireTx(messageBytes, seed, senderAccountIdx)
                    }
                    val sig = solRpc.sendTransaction(signed.wireBase64, customRpc)
                    _state.update {
                        it.copy(
                            isSending = false,
                            sendDraft = SendDraft(asset = CryptoAsset.SOL),
                            lastBroadcastAsset = CryptoAsset.SOL,
                            lastBroadcastTxId = sig,
                            statusBanner = "Broadcasted Solana Mainnet-Beta TX: $sig"
                        )
                    }
                    refreshPortfolio()
                } else {
                    val qrPayload = AirGapProtocol.encodeUnsignedSolana(
                        messageBytes = messageBytes,
                        feePayerAddress = senderAddr,
                        serviceFeeNote = serviceFeeQuote.explanation
                    )
                    val fileJson = AirGapProtocol.json.encodeToString(
                        AirGapProtocol.SolanaAirGapPayload.serializer(),
                        AirGapProtocol.SolanaAirGapPayload(
                            signed = false,
                            payloadBase64 = Base64.getEncoder().encodeToString(messageBytes),
                            feePayerAddress = senderAddr,
                            serviceFeeNote = serviceFeeQuote.explanation
                        )
                    ).toByteArray(Charsets.UTF_8)

                    val summary = listOf(
                        "Network" to "Solana Mainnet-Beta (Ed25519)",
                        "From Account" to "${activeSol.label} (m/44'/501'/$senderAccountIdx'/0')",
                        "Recipient" to cleanRecipient,
                        "Send Amount" to "${"%.6f".format(Locale.US, amountLamports / 1e9)} SOL ($amountLamports lamports)",
                        "Validator Network Fee" to "$liveNetworkFee lamports (${"%.6f".format(Locale.US, liveNetworkFee / 1e9)} SOL)",
                        "App Service Fee" to serviceFeeQuote.explanation,
                        "Recent Blockhash" to "${blockhashRes.blockhash.take(12)}… (sign within ~60 sec)"
                    )
                    _state.update {
                        it.copy(
                            isSending = false,
                            pendingColdTransfer = PendingColdTransfer(
                                asset = CryptoAsset.SOL,
                                unsignedQrPayload = qrPayload,
                                fileSuggestedName = "aegis_sol_unsigned_${System.currentTimeMillis() / 1000}.soltx.json",
                                fileContentBytes = fileJson,
                                summaryLines = summary
                            )
                        )
                    }
                }
            }.onFailure { err ->
                _state.update { it.copy(isSending = false, errorMessage = err.message ?: "Solana send failed") }
            }
        }
    }

    fun processSignedFromColdVault(rawTextOrNull: String?, rawBytesOrNull: ByteArray?) {
        viewModelScope.launch {
            runCatching {
                val decoded = when {
                    rawBytesOrNull != null && rawBytesOrNull.size > 5 &&
                        rawBytesOrNull.copyOfRange(0, 5).contentEquals(byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte())) -> {
                        AirGapProtocol.DecodedPayload.SignedBitcoinPsbt(rawBytesOrNull)
                    }
                    rawTextOrNull != null -> AirGapProtocol.decodeText(rawTextOrNull)
                    rawBytesOrNull != null -> AirGapProtocol.decodeText(String(rawBytesOrNull, Charsets.UTF_8))
                    else -> throw IllegalArgumentException("Empty signed payload")
                }

                when (decoded) {
                    is AirGapProtocol.DecodedPayload.SignedBitcoinPsbt,
                    is AirGapProtocol.DecodedPayload.UnsignedBitcoinPsbt -> {
                        val psbtBytes = when (decoded) {
                            is AirGapProtocol.DecodedPayload.SignedBitcoinPsbt -> decoded.psbtBytes
                            is AirGapProtocol.DecodedPayload.UnsignedBitcoinPsbt -> decoded.psbtBytes
                            else -> error("unreachable")
                        }
                        val finalized = Psbt.finalizeToRawTx(psbtBytes)
                        val existing = _state.value.pendingColdTransfer ?: PendingColdTransfer(
                            asset = CryptoAsset.BTC,
                            unsignedQrPayload = "",
                            fileSuggestedName = "",
                            fileContentBytes = ByteArray(0),
                            summaryLines = listOf(
                                "Verified Signed Bitcoin TXID" to finalized.txid,
                                "Virtual Size" to "${finalized.vsize} vB",
                                "Miner Fee" to "${finalized.feeSats} sats"
                            )
                        )
                        _state.update {
                            it.copy(
                                pendingColdTransfer = existing.copy(
                                    asset = CryptoAsset.BTC,
                                    signedReadyTxId = finalized.txid,
                                    signedRawBroadcastPayload = finalized.rawHex
                                ),
                                errorMessage = null,
                                statusBanner = "Verified Cold Vault ECDSA signature! Ready to broadcast Bitcoin TX."
                            )
                        }
                    }
                    is AirGapProtocol.DecodedPayload.SignedSolanaTx -> {
                        val (sigBase58, _) = SolanaTransaction.verifySignedWireTx(decoded.wireBytes)
                        val wireB64 = Base64.getEncoder().encodeToString(decoded.wireBytes)
                        val existing = _state.value.pendingColdTransfer ?: PendingColdTransfer(
                            asset = CryptoAsset.SOL,
                            unsignedQrPayload = "",
                            fileSuggestedName = "",
                            fileContentBytes = ByteArray(0),
                            summaryLines = listOf("Verified Solana Signature" to sigBase58)
                        )
                        _state.update {
                            it.copy(
                                pendingColdTransfer = existing.copy(
                                    asset = CryptoAsset.SOL,
                                    signedReadyTxId = sigBase58,
                                    signedRawBroadcastPayload = wireB64
                                ),
                                errorMessage = null,
                                statusBanner = "Verified Cold Vault Ed25519 signature! Ready to broadcast Solana TX."
                            )
                        }
                    }
                    else -> throw IllegalArgumentException("Expected a signed BTC PSBT or signed Solana transaction from Cold Vault")
                }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message ?: "Failed to verify Cold Vault signed transaction") }
            }
        }
    }

    fun broadcastVerifiedColdTx() {
        val pending = _state.value.pendingColdTransfer ?: return
        val rawPayload = pending.signedRawBroadcastPayload ?: return
        val settings = _state.value.settings
        viewModelScope.launch {
            _state.update { it.copy(isSending = true, errorMessage = null) }
            runCatching {
                when (pending.asset) {
                    CryptoAsset.BTC -> btcApi.broadcastTransaction(rawPayload, settings.customBtcApiUrl)
                    CryptoAsset.SOL -> solRpc.sendTransaction(rawPayload, settings.customSolRpcUrl)
                }
            }.onSuccess { txId ->
                _state.update {
                    it.copy(
                        isSending = false,
                        pendingColdTransfer = null,
                        lastBroadcastAsset = pending.asset,
                        lastBroadcastTxId = txId,
                        statusBanner = "Broadcasted ${pending.asset.name} Mainnet TX: $txId"
                    )
                }
                refreshPortfolio()
            }.onFailure { err ->
                _state.update { it.copy(isSending = false, errorMessage = err.message ?: "Mainnet broadcast failed") }
            }
        }
    }

    fun clearPendingColdTransfer() {
        _state.update { it.copy(pendingColdTransfer = null) }
    }

    // ---- Live BTC Mempool & Solana Mainnet Address Scanner ----

    fun updateScannerQuery(query: String) {
        _state.update { it.copy(scannerQuery = query) }
    }

    fun scanAnyAddressInExplorer(rawInput: String) {
        val text = rawInput.trim()
        if (text.isEmpty()) return
        val settings = _state.value.settings
        viewModelScope.launch {
            _state.update { it.copy(scannerQuery = text, isScanningChain = true, errorMessage = null) }
            runCatching {
                val parsed = PaymentUriParser.parse(text)
                if (parsed.asset == PaymentUriParser.DetectedAsset.BTC) {
                    val btcRes = btcApi.scanAddressMempool(parsed.address, settings.customBtcApiUrl)
                    _state.update {
                        it.copy(
                            scannerQuery = parsed.address,
                            isScanningChain = false,
                            btcMempoolScan = btcRes,
                            solanaScan = null
                        )
                    }
                } else {
                    val solRes = solRpc.scanAddress(parsed.address, settings.customSolRpcUrl)
                    _state.update {
                        it.copy(
                            scannerQuery = parsed.address,
                            isScanningChain = false,
                            solanaScan = solRes,
                            btcMempoolScan = null
                        )
                    }
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isScanningChain = false,
                        errorMessage = err.message ?: "Unable to scan address on Bitcoin Mempool or Solana Mainnet"
                    )
                }
            }
        }
    }

    // ---- Live PayMeGate API, Fiat On-Ramp Services & Hosted BTC/SOL Payment Pages ----

    fun openPaymentChoicePopup(preselectedProviderKey: String? = null) {
        val current = _state.value
        _state.update {
            it.copy(
                showPaymentChoiceModal = true,
                preselectedProviderKey = preselectedProviderKey,
                errorMessage = null
            )
        }
        if (current.isPaymentServiceReady && current.payMeGateMethods.isEmpty() && !current.isLoadingPayMeGate) {
            refreshPayMeGate(false)
        }
    }

    fun dismissPaymentChoicePopup() {
        _state.update { it.copy(showPaymentChoiceModal = false, preselectedProviderKey = null) }
    }

    /**
     * Imports an air-gapped Cold Vault On-Ramp QR (`AEGIS-ONRAMP:...`) or `.onramp.json` file,
     * validates the Bitcoin & Solana Mainnet destination addresses, verifies any Ed25519 Cold Vault
     * proof signature (rejecting tampered requests), and opens the Payment Choice Popup or Page Creator.
     */
    fun importColdOnRampRequest(rawText: String, onOpenPaymentPagesTab: () -> Unit = {}) {
        runCatching {
            val decoded = AirGapProtocol.decodeText(rawText)
            val req = (decoded as? AirGapProtocol.DecodedPayload.ColdOnRampRequest)?.data
                ?: throw IllegalArgumentException("Expected a Cold Vault On-Ramp QR (AEGIS-ONRAMP:) or .onramp.json file")
            require(BitcoinAddress.isValidMainnetAddress(req.btcAddress)) {
                "Invalid Bitcoin Mainnet address in Cold On-Ramp QR"
            }
            require(SolanaKeypair.isValidSolanaAddress(req.solanaAddress)) {
                "Invalid Solana Mainnet address in Cold On-Ramp QR"
            }
            val hasSig = req.ed25519ProofSignatureBase58.isNotBlank()
            val sigVerified = AirGapProtocol.verifyColdOnRampProof(req)
            if (hasSig && !sigVerified) {
                throw SecurityException("Cold Vault Ed25519 ownership proof FAILED verification — payload may have been tampered with!")
            }
            IncomingColdOnRamp(request = req, signatureVerified = sigVerified)
        }.onSuccess { incoming ->
            val req = incoming.request
            val providerHint = when (req.paymentMode.uppercase()) {
                "CRYPTO_BTC_SOL" -> "crypto"
                "BOTH" -> "*"
                else -> req.preferredProviderKey.takeIf { it.isNotBlank() }
            }
            val openPages = req.paymentMode.equals("CREATE_PAGE", ignoreCase = true)
            _state.update {
                it.copy(
                    incomingColdOnRamp = incoming,
                    showPaymentChoiceModal = !openPages,
                    preselectedProviderKey = if (openPages) null else providerHint,
                    errorMessage = null,
                    statusBanner = if (incoming.signatureVerified) {
                        "Verified Ed25519-signed Cold Vault On-Ramp request from '${req.vaultLabel}'!"
                    } else {
                        "Loaded Cold Vault On-Ramp request from '${req.vaultLabel}' (BTC & SOL destinations ready)."
                    }
                )
            }
            if (_state.value.isPaymentServiceReady && _state.value.payMeGateMethods.isEmpty()) {
                refreshPayMeGate(false)
            }
            if (openPages) {
                onOpenPaymentPagesTab()
            }
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "Failed to import Cold Vault On-Ramp request") }
        }
    }

    fun clearIncomingColdOnRamp() {
        _state.update { it.copy(incomingColdOnRamp = null) }
    }

    fun openSellOffRampPopup(preselectedProviderKey: String? = null) {
        val current = _state.value
        _state.update {
            it.copy(
                showSellOffRampModal = true,
                preselectedOffRampProviderKey = preselectedProviderKey,
                errorMessage = null
            )
        }
        if (current.isPaymentServiceReady && current.payMeGateMethods.isEmpty() && !current.isLoadingPayMeGate) {
            refreshPayMeGate(false)
        }
    }

    fun dismissSellOffRampPopup() {
        _state.update { it.copy(showSellOffRampModal = false, preselectedOffRampProviderKey = null) }
    }

    fun importColdOffRampRequest(rawText: String, onOpenOffRampTab: () -> Unit = {}) {
        runCatching {
            val decoded = AirGapProtocol.decodeText(rawText)
            val req = (decoded as? AirGapProtocol.DecodedPayload.ColdOffRampRequest)?.data
                ?: throw IllegalArgumentException("Expected a Cold Vault Off-Ramp QR (AEGIS-OFFRAMP:) or .offramp.json file")
            require(BitcoinAddress.isValidMainnetAddress(req.btcAddress)) {
                "Invalid Bitcoin Mainnet address in Cold Off-Ramp QR"
            }
            require(SolanaKeypair.isValidSolanaAddress(req.solanaAddress)) {
                "Invalid Solana Mainnet address in Cold Off-Ramp QR"
            }
            val hasSig = req.ed25519ProofSignatureBase58.isNotBlank()
            val sigVerified = AirGapProtocol.verifyColdOffRampProof(req)
            if (hasSig && !sigVerified) {
                throw SecurityException("Cold Vault Ed25519 Off-Ramp proof FAILED verification — payload may have been tampered with!")
            }
            IncomingColdOffRamp(request = req, signatureVerified = sigVerified)
        }.onSuccess { incoming ->
            val req = incoming.request
            _state.update {
                it.copy(
                    incomingColdOffRamp = incoming,
                    showSellOffRampModal = true,
                    preselectedOffRampProviderKey = req.preferredProviderKey.takeIf { k -> k.isNotBlank() },
                    errorMessage = null,
                    statusBanner = if (incoming.signatureVerified) {
                        "Verified Ed25519-signed Cold Vault Sell request from '${req.vaultLabel}'!"
                    } else {
                        "Loaded Cold Vault Off-Ramp Sell request from '${req.vaultLabel}'."
                    }
                )
            }
            onOpenOffRampTab()
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "Failed to import Cold Vault Off-Ramp request") }
        }
    }

    fun clearIncomingColdOffRamp() {
        _state.update { it.copy(incomingColdOffRamp = null) }
    }

    fun openInAppCheckout(
        title: String,
        subtitle: String,
        url: String,
        directProviderUrl: String? = null,
        relatedOrder: PayMeGateOrderRecord? = null,
        modeBadge: String = "ON-RAMP",
        quickSendAsset: CryptoAsset? = null
    ) {
        if (url.isBlank()) return
        _state.update {
            it.copy(
                activeWebCheckout = ActiveWebCheckout(
                    title = title,
                    subtitle = subtitle,
                    url = url,
                    directProviderUrl = directProviderUrl?.takeIf { link -> link.isNotBlank() },
                    relatedOrder = relatedOrder,
                    modeBadge = modeBadge,
                    quickSendAsset = quickSendAsset
                )
            )
        }
    }

    fun closeInAppCheckout() {
        _state.update { it.copy(activeWebCheckout = null) }
    }

    fun refreshPayMeGate(forceFetchMethods: Boolean = false) {
        val apiKey = repo.getBackgroundPayMeGateApiKey()
        val relayUrl = repo.getBackgroundPayMeGateRelayUrl()
        if (apiKey.isEmpty() && relayUrl.isEmpty()) {
            _state.update {
                it.copy(
                    payMeGateHealthy = null,
                    payMeGateWallet = null,
                    payMeGateMethods = emptyList(),
                    payMeGatePages = emptyList()
                )
            }
            return
        }
        PayMeGateBackgroundService.startOrSync(getApplication(), forceSync = forceFetchMethods)
        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null) }
            val healthJob = async { runCatching { payMeGateApi.checkHealth(relayUrl) }.getOrDefault(false) }
            val walletJob = async { runCatching { payMeGateApi.getWalletConfig(apiKey, relayUrl) } }
            val methodsJob = async { runCatching { payMeGateApi.listPaymentMethods(apiKey, forceFetchMethods, relayUrl) } }
            val pagesJob = async { runCatching { payMeGateApi.listProductPages(apiKey, relayUrl) } }

            val healthy = healthJob.await()
            val walletRes = walletJob.await()
            val methodsRes = methodsJob.await()
            val pagesRes = pagesJob.await()
            val err = methodsRes.exceptionOrNull()?.message
                ?: walletRes.exceptionOrNull()?.message
                ?: pagesRes.exceptionOrNull()?.message

            _state.update { s ->
                s.copy(
                    isLoadingPayMeGate = false,
                    payMeGateHealthy = healthy,
                    payMeGateWallet = walletRes.getOrNull() ?: s.payMeGateWallet,
                    payMeGateMethods = methodsRes.getOrNull() ?: s.payMeGateMethods,
                    payMeGatePages = pagesRes.getOrNull() ?: s.payMeGatePages,
                    errorMessage = err
                )
            }
        }
    }

    fun syncMyAddressesToPayMeGate() {
        val s = _state.value
        val apiKey = repo.getBackgroundPayMeGateApiKey()
        val relayUrl = repo.getBackgroundPayMeGateRelayUrl()
        if (apiKey.isEmpty() && relayUrl.isNotEmpty()) {
            _state.update {
                it.copy(statusBanner = "Payout wallet sync is merchant-only and protected by your Cloudflare Relay.")
            }
            return
        }
        val btcAddr = s.effectiveOnRampBtcAddress.takeIf { it.isNotBlank() }
        val solAddr = s.effectiveOnRampSolAddress.takeIf { it.isNotBlank() }
        if (btcAddr == null && solAddr == null) return

        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null) }
            runCatching {
                payMeGateApi.syncBtcAndSolWallets(apiKey, btcAddr, solAddr, relayUrl)
            }.onSuccess { updated ->
                val targetLabel = if (s.isColdVaultOnRampTarget) "Cold Vault (${s.effectiveOnRampVaultLabel})" else "Aegis Hot Wallet"
                _state.update {
                    it.copy(
                        isLoadingPayMeGate = false,
                        payMeGateWallet = updated,
                        statusBanner = "Synced $targetLabel BTC & SOL Mainnet payout addresses to PayMeGate!"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isLoadingPayMeGate = false,
                        errorMessage = err.message ?: "Failed to sync payout wallets with PayMeGate"
                    )
                }
            }
        }
    }

    fun createPayMeGateOnRampOrder(
        amountDecimal: String,
        currency: String,
        paymentMethodsKeys: List<String>,
        customerEmail: String,
        customerFullName: String,
        targetAsset: CryptoAsset,
        autoSyncBtcAndSol: Boolean = false,
        customDescription: String? = null,
        openWebViewImmediately: Boolean = true,
        flowType: String = "ONRAMP"
    ) {
        val s = _state.value
        val apiKey = repo.getBackgroundPayMeGateApiKey()
        val relayUrl = repo.getBackgroundPayMeGateRelayUrl()
        val btcAddr = s.effectiveOnRampBtcAddress.takeIf { it.isNotBlank() }
        val solAddr = s.effectiveOnRampSolAddress.takeIf { it.isNotBlank() }
        val targetAddr = if (targetAsset == CryptoAsset.BTC) btcAddr.orEmpty() else solAddr.orEmpty()
        val isOffRamp = flowType.equals("OFFRAMP", ignoreCase = true) ||
            customDescription?.contains("Sell", ignoreCase = true) == true

        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null, statusBanner = null) }
            runCatching {
                var latestWallet = s.payMeGateWallet
                if (autoSyncBtcAndSol && apiKey.isNotEmpty() && (btcAddr != null || solAddr != null)) {
                    latestWallet = payMeGateApi.syncBtcAndSolWallets(apiKey, btcAddr, solAddr)
                }
                val cleanEmail = customerEmail.trim()
                if (cleanEmail.isNotEmpty() && cleanEmail != s.settings.payMeGateCustomerEmail) {
                    val updatedSettings = s.settings.copy(payMeGateCustomerEmail = cleanEmail)
                    repo.saveSettings(updatedSettings)
                    _state.update { it.copy(settings = updatedSettings) }
                }
                val order = payMeGateApi.createOnRampOrder(
                    apiKey = apiKey,
                    amountDecimal = amountDecimal,
                    currency = currency,
                    paymentMethodsKeys = paymentMethodsKeys,
                    customerEmail = cleanEmail,
                    customerFullName = customerFullName.takeIf { it.isNotBlank() },
                    targetAsset = targetAsset.name,
                    targetAddress = targetAddr,
                    description = customDescription,
                    relayUrl = relayUrl
                )
                order to latestWallet
            }.onSuccess { (order, latestWallet) ->
                val updatedOrders = repo.upsertPayMeGateOrder(order)
                val singleConcreteProvider = order.paymentMethodsKeys.size == 1 && order.paymentMethodsKeys.first() != "*"
                val directUrl = if (singleConcreteProvider && order.directPaymentLink.isNotBlank()) {
                    order.directPaymentLink
                } else {
                    null
                }
                val destPrefix = if (s.isColdVaultOnRampTarget) "Cold Vault • " else ""
                val flowPrefix = if (isOffRamp) "Sell • " else "On-Ramp • "
                val checkoutTitle = if (order.paymentMethodsKeys == listOf("crypto")) {
                    "${destPrefix}Pay with Crypto (BTC / SOL)"
                } else if (singleConcreteProvider) {
                    val key = order.paymentMethodsKeys.first()
                    val label = _state.value.payMeGateMethods.firstOrNull { it.key == key }?.displayName ?: key
                    "${destPrefix}${flowPrefix}$label"
                } else {
                    "${destPrefix}PayMeGate Live Checkout"
                }
                val isCryptoPay = order.paymentMethodsKeys == listOf("crypto") || order.paymentMethodsKeys == listOf("*")
                val badge = when {
                    isOffRamp -> "OFF-RAMP SELL"
                    order.paymentMethodsKeys == listOf("crypto") -> "CRYPTO PAY"
                    else -> "ON-RAMP"
                }
                _state.update { st ->
                    st.copy(
                        isLoadingPayMeGate = false,
                        payMeGateWallet = latestWallet ?: st.payMeGateWallet,
                        payMeGateOrders = updatedOrders,
                        activeCheckoutOrder = order,
                        showPaymentChoiceModal = false,
                        preselectedProviderKey = null,
                        showSellOffRampModal = false,
                        preselectedOffRampProviderKey = null,
                        activeWebCheckout = if (openWebViewImmediately && order.checkoutUrl.isNotBlank()) {
                            ActiveWebCheckout(
                                title = checkoutTitle,
                                subtitle = "${order.amount} ${order.currency} • Order ${order.orderUUID.take(8)}…",
                                url = order.checkoutUrl,
                                directProviderUrl = directUrl,
                                relatedOrder = order,
                                modeBadge = badge,
                                quickSendAsset = if (isCryptoPay || isOffRamp) targetAsset else null
                            )
                        } else {
                            st.activeWebCheckout
                        },
                        statusBanner = "Live PayMeGate order ${order.orderUUID.take(8)}… ready (${order.amount} ${order.currency})"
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

    fun createPayMeGatePaymentPage(
        name: String,
        description: String,
        amountDecimal: String,
        currency: String,
        paymentMethodsKeys: List<String>,
        allowPriceOverride: Boolean,
        acceptedNetworksLabel: String,
        autoSyncBtcAndSol: Boolean,
        openAfterCreate: Boolean = true
    ) {
        val s = _state.value
        val apiKey = repo.getBackgroundPayMeGateApiKey()
        val relayUrl = repo.getBackgroundPayMeGateRelayUrl()
        val btcAddr = s.effectiveOnRampBtcAddress.takeIf { it.isNotBlank() }
        val solAddr = s.effectiveOnRampSolAddress.takeIf { it.isNotBlank() }

        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null, statusBanner = null) }
            runCatching {
                var latestWallet = s.payMeGateWallet
                if (autoSyncBtcAndSol && apiKey.isNotEmpty() && (btcAddr != null || solAddr != null)) {
                    latestWallet = payMeGateApi.syncBtcAndSolWallets(apiKey, btcAddr, solAddr)
                }
                val page = payMeGateApi.createProductPage(
                    apiKey = apiKey,
                    name = name,
                    description = description,
                    amountDecimal = amountDecimal,
                    currency = currency,
                    paymentMethodsKeys = paymentMethodsKeys,
                    allowPriceOverride = allowPriceOverride,
                    btcAddress = btcAddr,
                    solAddress = solAddr,
                    acceptedNetworksLabel = acceptedNetworksLabel,
                    relayUrl = relayUrl
                )
                page to latestWallet
            }.onSuccess { (page, latestWallet) ->
                val mergedPages = listOf(page) + _state.value.payMeGatePages.filterNot { it.productUUID == page.productUUID }
                _state.update { st ->
                    st.copy(
                        isLoadingPayMeGate = false,
                        payMeGateWallet = latestWallet ?: st.payMeGateWallet,
                        payMeGatePages = mergedPages,
                        activeWebCheckout = if (openAfterCreate && page.checkoutUrl.isNotBlank()) {
                            ActiveWebCheckout(
                                title = page.name,
                                subtitle = "Hosted PayMeGate Page (${page.amount} ${page.currency}) • $acceptedNetworksLabel",
                                url = page.checkoutUrl,
                                modeBadge = "HOSTED PAGE",
                                quickSendAsset = CryptoAsset.SOL
                            )
                        } else {
                            st.activeWebCheckout
                        },
                        statusBanner = "Created live PayMeGate Payment Page '${page.name}'!"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isLoadingPayMeGate = false,
                        errorMessage = err.message ?: "Failed to create PayMeGate Payment Page"
                    )
                }
            }
        }
    }

    fun togglePayMeGatePageActive(page: PayMeGateProductPage) {
        val apiKey = repo.getBackgroundPayMeGateApiKey()
        val relayUrl = repo.getBackgroundPayMeGateRelayUrl()
        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null) }
            runCatching {
                payMeGateApi.setProductPageActive(apiKey, page.productUUID, !page.active, relayUrl)
            }.onSuccess { updatedPage ->
                val updatedPages = _state.value.payMeGatePages.map {
                    if (it.productUUID == updatedPage.productUUID) updatedPage else it
                }
                _state.update { st ->
                    st.copy(
                        isLoadingPayMeGate = false,
                        payMeGatePages = updatedPages,
                        statusBanner = "Payment Page '${updatedPage.name}' is now ${if (updatedPage.active) "ACTIVE" else "PAUSED"}"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isLoadingPayMeGate = false,
                        errorMessage = err.message ?: "Failed to update payment page status"
                    )
                }
            }
        }
    }

    fun refreshPayMeGateOrder(order: PayMeGateOrderRecord) {
        val apiKey = repo.getBackgroundPayMeGateApiKey()
        val relayUrl = repo.getBackgroundPayMeGateRelayUrl()
        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null) }
            runCatching {
                payMeGateApi.getOrder(apiKey, order.orderUUID, order.targetAsset, order.targetAddress, relayUrl)
            }.onSuccess { fresh ->
                val updated = repo.upsertPayMeGateOrder(fresh)
                _state.update { s ->
                    val updatedWeb = s.activeWebCheckout?.let { web ->
                        if (web.relatedOrder?.orderUUID == fresh.orderUUID) web.copy(relatedOrder = fresh) else web
                    }
                    s.copy(
                        isLoadingPayMeGate = false,
                        payMeGateOrders = updated,
                        activeCheckoutOrder = if (s.activeCheckoutOrder?.orderUUID == fresh.orderUUID) fresh else s.activeCheckoutOrder,
                        activeWebCheckout = updatedWeb,
                        statusBanner = "Order ${fresh.orderUUID.take(8)}… status: ${fresh.status}${fresh.provisioningStatus.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""}"
                    )
                }
                if (fresh.status.equals("PAID", ignoreCase = true)) {
                    refreshPortfolio()
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoadingPayMeGate = false, errorMessage = err.message ?: "Order lookup failed") }
            }
        }
    }

    fun cancelPayMeGateOrder(order: PayMeGateOrderRecord) {
        val apiKey = repo.getBackgroundPayMeGateApiKey()
        val relayUrl = repo.getBackgroundPayMeGateRelayUrl()
        viewModelScope.launch {
            _state.update { it.copy(isLoadingPayMeGate = true, errorMessage = null) }
            runCatching {
                payMeGateApi.cancelOrder(apiKey, order.orderUUID, relayUrl = relayUrl)
            }.onSuccess { cancelled ->
                val merged = cancelled.copy(
                    orderUUID = cancelled.orderUUID.ifBlank { order.orderUUID },
                    amount = cancelled.amount.ifBlank { order.amount },
                    currency = cancelled.currency.ifBlank { order.currency },
                    status = cancelled.status.ifBlank { "CANCELLED" },
                    targetAsset = cancelled.targetAsset.ifBlank { order.targetAsset },
                    targetAddress = cancelled.targetAddress.ifBlank { order.targetAddress }
                )
                val updated = repo.upsertPayMeGateOrder(merged)
                _state.update { s ->
                    s.copy(
                        isLoadingPayMeGate = false,
                        payMeGateOrders = updated,
                        activeCheckoutOrder = if (s.activeCheckoutOrder?.orderUUID == merged.orderUUID) null else s.activeCheckoutOrder,
                        activeWebCheckout = if (s.activeWebCheckout?.relatedOrder?.orderUUID == merged.orderUUID) null else s.activeWebCheckout,
                        statusBanner = "Order ${merged.orderUUID.take(8)}… cancelled"
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoadingPayMeGate = false, errorMessage = err.message ?: "Cancel failed") }
            }
        }
    }

    fun dismissActiveCheckoutOrder() {
        _state.update { it.copy(activeCheckoutOrder = null) }
    }

    fun saveSettings(newSettings: HotWalletSettings) {
        val btcTreasury = newSettings.btcTreasuryAddress.trim()
        val solTreasury = newSettings.solTreasuryAddress.trim()
        val cleanRelay = newSettings.payMeGateRelayUrl.trim().trimEnd('/')
        if (btcTreasury.isNotEmpty() && !BitcoinAddress.isValidMainnetAddress(btcTreasury)) {
            _state.update { it.copy(errorMessage = "Invalid Bitcoin Mainnet treasury address") }
            return
        }
        if (solTreasury.isNotEmpty() && !SolanaKeypair.isValidSolanaAddress(solTreasury)) {
            _state.update { it.copy(errorMessage = "Invalid Solana Mainnet treasury address") }
            return
        }
        if (cleanRelay.isNotEmpty() && !cleanRelay.startsWith("https://")) {
            _state.update { it.copy(errorMessage = "PayMeGate Relay URL must start with https://") }
            return
        }
        val cleaned = newSettings.copy(
            btcTreasuryAddress = btcTreasury,
            solTreasuryAddress = solTreasury,
            customBtcApiUrl = newSettings.customBtcApiUrl.trim(),
            customSolRpcUrl = newSettings.customSolRpcUrl.trim(),
            payMeGateCustomerEmail = newSettings.payMeGateCustomerEmail.trim(),
            payMeGateApiKey = newSettings.payMeGateApiKey.trim(),
            payMeGateRelayUrl = cleanRelay
        )
        repo.saveSettings(cleaned)
        _state.update {
            it.copy(
                settings = cleaned,
                errorMessage = null,
                statusBanner = "Settings saved"
            )
        }
        refreshPortfolio()
        PayMeGateBackgroundService.startOrSync(getApplication(), forceSync = true)
        if (repo.getBackgroundPayMeGateApiKey().isNotEmpty() || repo.getBackgroundPayMeGateRelayUrl().isNotEmpty()) {
            refreshPayMeGate()
        }
    }

    fun revealHotMnemonic(pin: String) {
        runCatching {
            val phrase = repo.unlockHotMnemonic(pin)
            Bip39.normalizeWords(phrase)
        }.onSuccess { words ->
            _state.update { it.copy(revealedMnemonic = words, errorMessage = null) }
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.message ?: "Incorrect PIN") }
        }
    }

    fun hideHotMnemonic() {
        _state.update { it.copy(revealedMnemonic = null) }
    }

    fun exportTrustWalletV3(pin: String): Result<String> = runCatching {
        val phrase = Bip39.normalizeWords(repo.unlockHotMnemonic(pin)).joinToString(" ")
        com.aegis.wallet.core.crypto.TrustWalletKeystore.encryptToTrustWalletJson(
            mnemonic = phrase,
            password = pin,
            walletName = "Main_Wallet_1",
            btcAddress = _state.value.effectiveOnRampBtcAddress,
            solAddress = _state.value.effectiveOnRampSolAddress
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
                setupHotWallet(dec.mnemonic, password) {
                    onDone(Result.success("Imported Trust Wallet (${dec.name})!"))
                }
            }.onFailure { err ->
                onDone(Result.failure(err))
            }
        }
    }

    fun unpairColdVault() {
        repo.unpairColdVault()
        _state.update { s ->
            s.copy(
                pairedColdVault = null,
                activeMode = ActiveWalletMode.HOT_SIGNER,
                activeBtcReceiveIndex = 0,
                activeSolanaAccountIndex = 0,
                pendingColdTransfer = null,
                statusBanner = "Cold Vault unpaired"
            )
        }
        if (_state.value.hotAccount != null) refreshPortfolio()
    }

    fun wipeHotWallet() {
        repo.wipeHotWallet()
        _state.update { s ->
            s.copy(
                hasHotWallet = false,
                hotAccount = null,
                revealedMnemonic = null,
                activeBtcReceiveIndex = 0,
                activeSolanaAccountIndex = 0,
                activeMode = if (s.pairedColdVault != null) ActiveWalletMode.COLD_WATCH_ONLY else ActiveWalletMode.HOT_SIGNER,
                statusBanner = "Local Hot Wallet securely wiped"
            )
        }
    }

    fun dismissMessages() {
        _state.update { it.copy(errorMessage = null, statusBanner = null) }
    }
}
