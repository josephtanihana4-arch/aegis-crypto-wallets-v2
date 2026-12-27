package com.aegis.coldwallet.data

import android.content.Context
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.bitcoin.BitcoinAccountIdentity
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.crypto.HashUtils
import com.aegis.wallet.core.solana.SolanaKeypair
import com.aegis.wallet.ui.security.AndroidVaultStore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Strictly offline Cold Vault repository. Never touches any network API.
 * Persists only the dual-encrypted seed blob and non-sensitive public watch-only pairing info.
 */
class ColdWalletRepository(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs = context.getSharedPreferences("aegis_cold_vault_prefs", Context.MODE_PRIVATE)
    private val vaultStore = AndroidVaultStore(
        context = context,
        vaultFileName = "aegis_cold_vault.enc",
        keystoreAlias = "aegis_cold_vault_ks_key"
    )

    fun hasVault(): Boolean = vaultStore.hasVault() && getPublicPairing() != null

    fun getPublicPairing(): AirGapProtocol.WatchOnlyPairingPayload? {
        val raw = prefs.getString(KEY_PUBLIC_PAIRING, null) ?: return null
        return runCatching { json.decodeFromString<AirGapProtocol.WatchOnlyPairingPayload>(raw) }.getOrNull()
    }

    fun initializeVault(mnemonic: String, pin: String, label: String): AirGapProtocol.WatchOnlyPairingPayload {
        require(Bip39.validateMnemonic(mnemonic)) { "Invalid BIP-39 mnemonic phrase or checksum" }
        val normalized = Bip39.normalizeWords(mnemonic).joinToString(" ")
        val seed = Bip39.mnemonicToSeed(normalized)
        return try {
            val btc = BitcoinSigner.deriveAccountIdentity(seed)
            val solAddr = SolanaKeypair.deriveAddressFromSeed(seed, 0)
            vaultStore.saveMnemonic(normalized, pin)
            val pairing = AirGapProtocol.WatchOnlyPairingPayload(
                version = 1,
                network = "mainnet",
                label = label.trim().ifEmpty { "Aegis Cold Vault" },
                btcMasterFingerprint = btc.masterFingerprintHex,
                btcAccountZpub = btc.accountZpub,
                btcReceiveAddress0 = btc.receiveAddress0,
                btcReceivePubKeyHex0 = btc.receivePubKeyHex0,
                btcChangeAddress0 = btc.changeAddress0,
                btcChangePubKeyHex0 = btc.changePubKeyHex0,
                solanaAddress = solAddr
            )
            prefs.edit().putString(KEY_PUBLIC_PAIRING, json.encodeToString(pairing)).apply()
            pairing
        } finally {
            HashUtils.zeroOut(seed)
        }
    }

    fun getBitcoinIdentity(): BitcoinAccountIdentity? {
        val p = getPublicPairing() ?: return null
        return BitcoinAccountIdentity(
            masterFingerprintHex = p.btcMasterFingerprint,
            accountZpub = p.btcAccountZpub,
            receiveAddress0 = p.btcReceiveAddress0,
            receivePubKeyHex0 = p.btcReceivePubKeyHex0,
            changeAddress0 = p.btcChangeAddress0,
            changePubKeyHex0 = p.btcChangePubKeyHex0
        )
    }

    fun unlockMnemonic(pin: String): String = vaultStore.loadMnemonic(pin)

    fun <T> withUnlockedSeed(pin: String, block: (ByteArray) -> T): T {
        val mnemonic = vaultStore.loadMnemonic(pin)
        val seed = Bip39.mnemonicToSeed(mnemonic)
        return try {
            block(seed)
        } finally {
            HashUtils.zeroOut(seed)
        }
    }

    fun wipeVault() {
        vaultStore.deleteVault()
        prefs.edit().remove(KEY_PUBLIC_PAIRING).apply()
    }

    companion object {
        private const val KEY_PUBLIC_PAIRING = "cold_public_pairing_v1"
    }
}
