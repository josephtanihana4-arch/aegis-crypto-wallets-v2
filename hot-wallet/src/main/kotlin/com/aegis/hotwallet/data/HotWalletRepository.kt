package com.aegis.hotwallet.data

import android.content.Context
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.bitcoin.BitcoinAccountIdentity
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.crypto.HashUtils
import com.aegis.wallet.core.solana.SolanaKeypair
import com.aegis.wallet.ui.security.AndroidVaultStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ActiveWalletMode {
    HOT_SIGNER,
    COLD_WATCH_ONLY
}

@Serializable
data class HotWalletSettings(
    val btcTreasuryAddress: String = "",
    val solTreasuryAddress: String = "",
    val customBtcApiUrl: String = "",
    val customSolRpcUrl: String = ""
)

@Serializable
data class PublicAccountCache(
    val btcMasterFingerprint: String,
    val btcAccountZpub: String,
    val btcReceiveAddress0: String,
    val btcReceivePubKeyHex0: String,
    val btcChangeAddress0: String,
    val btcChangePubKeyHex0: String,
    val solanaAddress: String
) {
    fun toBitcoinIdentity(): BitcoinAccountIdentity = BitcoinAccountIdentity(
        masterFingerprintHex = btcMasterFingerprint,
        accountZpub = btcAccountZpub,
        receiveAddress0 = btcReceiveAddress0,
        receivePubKeyHex0 = btcReceivePubKeyHex0,
        changeAddress0 = btcChangeAddress0,
        changePubKeyHex0 = btcChangePubKeyHex0
    )
}

class HotWalletRepository(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs = context.getSharedPreferences("aegis_hot_wallet_prefs", Context.MODE_PRIVATE)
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
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return HotWalletSettings()
        return runCatching { json.decodeFromString<HotWalletSettings>(raw) }.getOrDefault(HotWalletSettings())
    }

    fun saveSettings(settings: HotWalletSettings) {
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(settings)).apply()
    }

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
                solanaAddress = solAddr
            )
            prefs.edit().putString(KEY_HOT_PUBLIC, json.encodeToString(pub)).apply()
            pub
        } finally {
            HashUtils.zeroOut(seed)
        }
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
        // Validate addresses strictly as Mainnet before saving
        require(com.aegis.wallet.core.bitcoin.BitcoinAddress.isValidMainnetAddress(pairing.btcReceiveAddress0)) {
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
    }
}
