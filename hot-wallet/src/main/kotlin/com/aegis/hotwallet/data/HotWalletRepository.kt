package com.aegis.hotwallet.data

import android.content.Context
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.bitcoin.BitcoinAccountIdentity
import com.aegis.wallet.core.bitcoin.BitcoinAddress
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.crypto.HashUtils
import com.aegis.wallet.core.solana.SolanaKeypair
import com.aegis.wallet.ui.security.AndroidVaultStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

enum class ActiveWalletMode {
    HOT_SIGNER,
    COLD_WATCH_ONLY
}

@Serializable
data class SavedAddress(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val asset: String, // "BTC" or "SOL"
    val address: String,
    val note: String = "",
    val addedAtEpochSec: Long = System.currentTimeMillis() / 1000L
)

@Serializable
data class HotWalletSettings(
    val btcTreasuryAddress: String = "",
    val solTreasuryAddress: String = "",
    val customBtcApiUrl: String = "",
    val customSolRpcUrl: String = "",
    val paymentServiceUrl: String = "",
    val paymentServiceToken: String = "",
    val payMeGateApiKey: String = "",
    val payMeGateCustomerEmail: String = ""
)

@Serializable
data class PublicAccountCache(
    val btcMasterFingerprint: String,
    val btcAccountZpub: String,
    val btcReceiveAddress0: String,
    val btcReceivePubKeyHex0: String,
    val btcChangeAddress0: String,
    val btcChangePubKeyHex0: String,
    val solanaAddress: String,
    val btcReceiveCount: Int = 1,
    val solanaAccounts: List<AirGapProtocol.SolanaPublicAccount> = emptyList()
) {
    fun toBitcoinIdentity(): BitcoinAccountIdentity = BitcoinAccountIdentity(
        masterFingerprintHex = btcMasterFingerprint,
        accountZpub = btcAccountZpub,
        receiveAddress0 = btcReceiveAddress0,
        receivePubKeyHex0 = btcReceivePubKeyHex0,
        changeAddress0 = btcChangeAddress0,
        changePubKeyHex0 = btcChangePubKeyHex0
    )

    fun resolvedSolanaAccounts(): List<AirGapProtocol.SolanaPublicAccount> {
        return if (solanaAccounts.isNotEmpty()) {
            solanaAccounts
        } else {
            listOf(AirGapProtocol.SolanaPublicAccount(0, solanaAddress, "SOL Account #0"))
        }
    }
}

class HotWalletRepository(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs = context.getSharedPreferences("aegis_hot_wallet_prefs", Context.MODE_PRIVATE)
    val paymentSqlDb = PaymentSqlDatabase(context.applicationContext)
    private val vaultStore = AndroidVaultStore(
        context = context,
        vaultFileName = "aegis_hot_vault.enc",
        keystoreAlias = "aegis_hot_vault_ks_key"
    )

    fun hasHotVault(): Boolean = vaultStore.hasVault()

    fun getHotPublicAccount(): PublicAccountCache? {
        val raw = prefs.getString(KEY_HOT_PUBLIC, null) ?: return null
        return runCatching { json.decodeFromString<PublicAccountCache>(raw) }.getOrNull()
    }

    fun getPairedColdVault(): AirGapProtocol.WatchOnlyPairingPayload? {
        val raw = prefs.getString(KEY_COLD_PAIRED, null) ?: return null
        return runCatching { json.decodeFromString<AirGapProtocol.WatchOnlyPairingPayload>(raw) }.getOrNull()
    }

    fun getSettings(): HotWalletSettings {
        val raw = prefs.getString(KEY_SETTINGS, null)
        val parsed = if (raw != null) {
            runCatching { json.decodeFromString<HotWalletSettings>(raw) }.getOrDefault(HotWalletSettings())
        } else {
            HotWalletSettings()
        }
        val effectiveServiceUrl = parsed.paymentServiceUrl.ifBlank { com.aegis.hotwallet.BuildConfig.PAYMENT_SERVICE_URL }
        val effectiveServiceToken = parsed.paymentServiceToken.ifBlank { com.aegis.hotwallet.BuildConfig.PAYMENT_SERVICE_TOKEN }
        val effectiveKey = com.aegis.hotwallet.BuildConfig.DEFAULT_PAYMEGATE_API_KEY.ifBlank { parsed.payMeGateApiKey }
        return parsed.copy(
            paymentServiceUrl = effectiveServiceUrl,
            paymentServiceToken = effectiveServiceToken,
            payMeGateApiKey = effectiveKey
        )
    }

    fun resolvePaymentAuth(settings: HotWalletSettings = getSettings()): com.aegis.hotwallet.network.PayMeGateTransportConfig {
        return com.aegis.hotwallet.network.PayMeGateTransportConfig(
            serviceBaseUrl = settings.paymentServiceUrl,
            serviceToken = settings.paymentServiceToken,
            apiKey = settings.payMeGateApiKey
        )
    }

    fun saveSettings(settings: HotWalletSettings) {
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(settings)).apply()
    }

    fun getPayMeGateOrders(): List<com.aegis.hotwallet.network.PayMeGateOrderRecord> {
        val sqlOrders = paymentSqlDb.listOrders(40)
        if (sqlOrders.isNotEmpty()) return sqlOrders
        val raw = prefs.getString(KEY_PAYMEGATE_ORDERS, null) ?: return emptyList()
        val legacy = runCatching {
            json.decodeFromString<List<com.aegis.hotwallet.network.PayMeGateOrderRecord>>(raw)
        }.getOrDefault(emptyList())
        legacy.forEach { paymentSqlDb.upsertOrder(it) }
        return legacy
    }

    fun upsertPayMeGateOrder(
        order: com.aegis.hotwallet.network.PayMeGateOrderRecord,
        explicitFlowType: String? = null
    ): List<com.aegis.hotwallet.network.PayMeGateOrderRecord> {
        val updated = paymentSqlDb.upsertOrder(order, explicitFlowType)
        prefs.edit().putString(KEY_PAYMEGATE_ORDERS, json.encodeToString(updated.take(30))).apply()
        return updated
    }

    // ---- Saved BTC & SOL Address Book ----

    fun getSavedAddresses(): List<SavedAddress> {
        val raw = prefs.getString(KEY_ADDRESS_BOOK, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<SavedAddress>>(raw) }.getOrDefault(emptyList())
    }

    fun addSavedAddress(label: String, asset: String, rawAddress: String, note: String = ""): List<SavedAddress> {
        val cleanLabel = label.trim()
        val cleanAddr = rawAddress.trim()
        val cleanAsset = asset.uppercase()
        require(cleanLabel.isNotEmpty()) { "Enter a name or label for this address" }
        when (cleanAsset) {
            "BTC" -> require(BitcoinAddress.isValidMainnetAddress(cleanAddr)) {
                "Invalid Bitcoin Mainnet address (expected bc1q..., bc1p..., 1..., or 3...)"
            }
            "SOL" -> require(SolanaKeypair.isValidSolanaAddress(cleanAddr)) {
                "Invalid Solana Mainnet-Beta Base58 public key"
            }
            else -> throw IllegalArgumentException("Unsupported asset: $asset")
        }
        val current = getSavedAddresses().toMutableList()
        require(current.none { it.asset == cleanAsset && it.address.equals(cleanAddr, ignoreCase = cleanAsset == "BTC") }) {
            "This $cleanAsset address is already saved in your Address Book"
        }
        val entry = SavedAddress(
            label = cleanLabel,
            asset = cleanAsset,
            address = cleanAddr,
            note = note.trim()
        )
        current.add(0, entry)
        prefs.edit().putString(KEY_ADDRESS_BOOK, json.encodeToString(current)).apply()
        return current
    }

    fun deleteSavedAddress(id: String): List<SavedAddress> {
        val updated = getSavedAddresses().filterNot { it.id == id }
        prefs.edit().putString(KEY_ADDRESS_BOOK, json.encodeToString(updated)).apply()
        return updated
    }

    // ---- Hot & Cold Multi-Address HD Derivation ----

    fun createOrImportHotWallet(mnemonic: String, pin: String): PublicAccountCache {
        require(Bip39.validateMnemonic(mnemonic)) { "Invalid BIP-39 mnemonic phrase or checksum" }
        val normalized = Bip39.normalizeWords(mnemonic).joinToString(" ")
        val seed = Bip39.mnemonicToSeed(normalized)
        return try {
            val btc = BitcoinSigner.deriveAccountIdentity(seed)
            val solAddr = SolanaKeypair.deriveAddressFromSeed(seed, 0)
            vaultStore.saveMnemonic(normalized, pin)
            val pub = PublicAccountCache(
                btcMasterFingerprint = btc.masterFingerprintHex,
                btcAccountZpub = btc.accountZpub,
                btcReceiveAddress0 = btc.receiveAddress0,
                btcReceivePubKeyHex0 = btc.receivePubKeyHex0,
                btcChangeAddress0 = btc.changeAddress0,
                btcChangePubKeyHex0 = btc.changePubKeyHex0,
                solanaAddress = solAddr,
                btcReceiveCount = 1,
                solanaAccounts = listOf(AirGapProtocol.SolanaPublicAccount(0, solAddr, "SOL Account #0"))
            )
            prefs.edit().putString(KEY_HOT_PUBLIC, json.encodeToString(pub)).apply()
            pub
        } finally {
            HashUtils.zeroOut(seed)
        }
    }

    fun incrementHotBtcReceiveCount(): PublicAccountCache {
        val current = getHotPublicAccount() ?: error("No Hot Wallet configured")
        val nextCount = (current.btcReceiveCount + 1).coerceAtMost(25)
        val updated = current.copy(btcReceiveCount = nextCount)
        prefs.edit().putString(KEY_HOT_PUBLIC, json.encodeToString(updated)).apply()
        return updated
    }

    fun incrementColdBtcReceiveCount(): AirGapProtocol.WatchOnlyPairingPayload {
        val current = getPairedColdVault() ?: error("No Cold Vault paired")
        val nextCount = (current.btcReceiveCount + 1).coerceAtMost(25)
        val updated = current.copy(btcReceiveCount = nextCount)
        prefs.edit().putString(KEY_COLD_PAIRED, json.encodeToString(updated)).apply()
        return updated
    }

    fun deriveAndAddHotSolanaAccount(pin: String, customLabel: String? = null): PublicAccountCache {
        val current = getHotPublicAccount() ?: error("No Hot Wallet configured")
        val existing = current.resolvedSolanaAccounts()
        val nextIndex = (existing.maxOfOrNull { it.accountIndex } ?: -1) + 1
        require(nextIndex < 25) { "Maximum 25 derived Solana accounts reached" }
        val newAddress = withUnlockedHotSeed(pin) { seed ->
            SolanaKeypair.deriveAddressFromSeed(seed, nextIndex)
        }
        val label = customLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "SOL Account #$nextIndex"
        val updated = current.copy(
            solanaAccounts = existing + AirGapProtocol.SolanaPublicAccount(nextIndex, newAddress, label)
        )
        prefs.edit().putString(KEY_HOT_PUBLIC, json.encodeToString(updated)).apply()
        return updated
    }

    fun unlockHotMnemonic(pin: String): String = vaultStore.loadMnemonic(pin)

    fun <T> withUnlockedHotSeed(pin: String, block: (ByteArray) -> T): T {
        val mnemonic = vaultStore.loadMnemonic(pin)
        val seed = Bip39.mnemonicToSeed(mnemonic)
        return try {
            block(seed)
        } finally {
            HashUtils.zeroOut(seed)
        }
    }

    fun savePairedColdVault(pairing: AirGapProtocol.WatchOnlyPairingPayload) {
        require(BitcoinAddress.isValidMainnetAddress(pairing.btcReceiveAddress0)) {
            "Invalid Bitcoin Mainnet receive address in pairing QR"
        }
        require(SolanaKeypair.isValidSolanaAddress(pairing.solanaAddress)) {
            "Invalid Solana Mainnet address in pairing QR"
        }
        prefs.edit().putString(KEY_COLD_PAIRED, json.encodeToString(pairing)).apply()
    }

    fun unpairColdVault() {
        prefs.edit().remove(KEY_COLD_PAIRED).apply()
    }

    fun wipeHotWallet() {
        vaultStore.deleteVault()
        prefs.edit().remove(KEY_HOT_PUBLIC).apply()
    }

    companion object {
        private const val KEY_HOT_PUBLIC = "hot_public_cache_v1"
        private const val KEY_COLD_PAIRED = "cold_paired_watch_v1"
        private const val KEY_SETTINGS = "hot_settings_v1"
        private const val KEY_ADDRESS_BOOK = "saved_address_book_v1"
        private const val KEY_PAYMEGATE_ORDERS = "paymegate_orders_v1"
    }
}
