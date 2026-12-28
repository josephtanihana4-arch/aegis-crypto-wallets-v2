package com.aegis.coldwallet.data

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

@Serializable
data class TrustedColdAddress(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val asset: String, // "BTC" or "SOL"
    val address: String,
    val note: String = ""
)

@Serializable
data class ColdPayMeGatePrefs(
    val apiKey: String = "",
    val receiptEmail: String = "",
    val relayUrl: String = ""
)

/**
 * Strictly offline Cold Vault repository. Never touches any network API.
 * Supports multi-address BIP-84 Bitcoin, multi-account SLIP-0010 Solana,
 * offline Trusted Recipient Whitelist verification, and local PayMeGate settings.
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

    fun getPayMeGatePrefs(): ColdPayMeGatePrefs {
        val raw = prefs.getString(KEY_PAYMEGATE_PREFS, null) ?: return ColdPayMeGatePrefs()
        return runCatching { json.decodeFromString<ColdPayMeGatePrefs>(raw) }.getOrDefault(ColdPayMeGatePrefs())
    }

    fun savePayMeGatePrefs(settings: ColdPayMeGatePrefs): ColdPayMeGatePrefs {
        val cleaned = ColdPayMeGatePrefs(
            apiKey = settings.apiKey.trim(),
            receiptEmail = settings.receiptEmail.trim(),
            relayUrl = settings.relayUrl.trim().trimEnd('/')
        )
        prefs.edit().putString(KEY_PAYMEGATE_PREFS, json.encodeToString(cleaned)).apply()
        return cleaned
    }

    fun getTrustedAddresses(): List<TrustedColdAddress> {
        val raw = prefs.getString(KEY_TRUSTED_ADDRESSES, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<TrustedColdAddress>>(raw) }.getOrDefault(emptyList())
    }

    fun addTrustedAddress(label: String, asset: String, rawAddress: String, note: String = ""): List<TrustedColdAddress> {
        val cleanLabel = label.trim()
        val cleanAddr = rawAddress.trim()
        val cleanAsset = asset.uppercase()
        require(cleanLabel.isNotEmpty()) { "Enter a label for this trusted address" }
        when (cleanAsset) {
            "BTC" -> require(BitcoinAddress.isValidMainnetAddress(cleanAddr)) {
                "Invalid Bitcoin Mainnet address (expected bc1q..., bc1p..., 1..., or 3...)"
            }
            "SOL" -> require(SolanaKeypair.isValidSolanaAddress(cleanAddr)) {
                "Invalid Solana Mainnet-Beta Base58 address"
            }
            else -> throw IllegalArgumentException("Unsupported asset: $asset")
        }
        val current = getTrustedAddresses().toMutableList()
        require(current.none { it.asset == cleanAsset && it.address.equals(cleanAddr, ignoreCase = cleanAsset == "BTC") }) {
            "This $cleanAsset address is already in your Trusted Whitelist"
        }
        current.add(0, TrustedColdAddress(label = cleanLabel, asset = cleanAsset, address = cleanAddr, note = note.trim()))
        prefs.edit().putString(KEY_TRUSTED_ADDRESSES, json.encodeToString(current)).apply()
        return current
    }

    fun deleteTrustedAddress(id: String): List<TrustedColdAddress> {
        val updated = getTrustedAddresses().filterNot { it.id == id }
        prefs.edit().putString(KEY_TRUSTED_ADDRESSES, json.encodeToString(updated)).apply()
        return updated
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
                version = 2,
                network = "mainnet",
                label = label.trim().ifEmpty { "Aegis Cold Vault" },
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
            prefs.edit().putString(KEY_PUBLIC_PAIRING, json.encodeToString(pairing)).apply()
            pairing
        } finally {
            HashUtils.zeroOut(seed)
        }
    }

    fun addNextBitcoinAddress(): AirGapProtocol.WatchOnlyPairingPayload {
        val current = getPublicPairing() ?: error("Cold Vault not initialized")
        val nextCount = (current.btcReceiveCount + 1).coerceAtMost(25)
        val updated = current.copy(version = 2, btcReceiveCount = nextCount)
        prefs.edit().putString(KEY_PUBLIC_PAIRING, json.encodeToString(updated)).apply()
        return updated
    }

    fun deriveAndAddSolanaAccount(pin: String, customLabel: String? = null): AirGapProtocol.WatchOnlyPairingPayload {
        val current = getPublicPairing() ?: error("Cold Vault not initialized")
        val existing = current.resolvedSolanaAccounts()
        val nextIndex = (existing.maxOfOrNull { it.accountIndex } ?: -1) + 1
        require(nextIndex < 25) { "Maximum 25 derived Solana accounts reached" }
        val newAddr = withUnlockedSeed(pin) { seed ->
            SolanaKeypair.deriveAddressFromSeed(seed, nextIndex)
        }
        val label = customLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "SOL Account #$nextIndex"
        val updated = current.copy(
            version = 2,
            solanaAccounts = existing + AirGapProtocol.SolanaPublicAccount(nextIndex, newAddr, label)
        )
        prefs.edit().putString(KEY_PUBLIC_PAIRING, json.encodeToString(updated)).apply()
        return updated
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
        prefs.edit()
            .remove(KEY_PUBLIC_PAIRING)
            .remove(KEY_TRUSTED_ADDRESSES)
            .remove(KEY_PAYMEGATE_PREFS)
            .apply()
    }

    companion object {
        private const val KEY_PUBLIC_PAIRING = "cold_public_pairing_v1"
        private const val KEY_TRUSTED_ADDRESSES = "cold_trusted_addresses_v1"
        private const val KEY_PAYMEGATE_PREFS = "cold_paymegate_prefs_v1"
    }
}
