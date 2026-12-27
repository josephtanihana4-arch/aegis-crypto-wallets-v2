package com.aegis.wallet.core.bitcoin

import com.aegis.wallet.core.crypto.Base58
import com.aegis.wallet.core.crypto.Bech32
import com.aegis.wallet.core.crypto.HashUtils

/**
 * Bitcoin Mainnet address encoding, strict validation, and ScriptPubKey conversion.
 * Supports receiving on BIP-84 Native SegWit (bc1q...) and sending to all Bitcoin Mainnet address types:
 * P2WPKH (bc1q...), P2WSH (bc1q...), Taproot P2TR (bc1p...), P2PKH (1...), and P2SH (3...).
 */
object BitcoinAddress {
    const val MAINNET_HRP = "bc"
    const val DUST_P2WPKH_SATS = 294L
    const val DUST_P2WSH_SATS = 330L
    const val DUST_P2TR_SATS = 330L
    const val DUST_P2PKH_SATS = 546L
    const val DUST_P2SH_SATS = 540L

    enum class ScriptType(val dustLimitSats: Long, val outputVBytes: Int) {
        P2WPKH(DUST_P2WPKH_SATS, 31),
        P2WSH(DUST_P2WSH_SATS, 43),
        P2TR(DUST_P2TR_SATS, 43),
        P2PKH(DUST_P2PKH_SATS, 34),
        P2SH(DUST_P2SH_SATS, 32),
        UNKNOWN(546L, 43)
    }

    data class ParsedAddress(
        val address: String,
        val scriptPubKey: ByteArray,
        val scriptType: ScriptType
    )

    fun p2wpkhFromCompressedPubKey(compressedPubKey: ByteArray): String {
        require(compressedPubKey.size == 33) { "Compressed secp256k1 pubkey must be 33 bytes" }
        val pubKeyHash = HashUtils.hash160(compressedPubKey)
        return Bech32.encodeSegWitAddress(MAINNET_HRP, 0, pubKeyHash)
    }

    fun p2wpkhScriptPubKey(pubKeyHash20: ByteArray): ByteArray {
        require(pubKeyHash20.size == 20) { "PubKey hash must be 20 bytes" }
        return byteArrayOf(0x00, 0x14) + pubKeyHash20
    }

    fun p2wpkhScriptPubKeyFromPubKey(compressedPubKey: ByteArray): ByteArray {
        return p2wpkhScriptPubKey(HashUtils.hash160(compressedPubKey))
    }

    fun isValidMainnetAddress(address: String): Boolean {
        return runCatching { parseMainnetAddress(address) }.isSuccess
    }

    fun parseMainnetAddress(rawAddress: String): ParsedAddress {
        val address = rawAddress.trim()
        require(address.isNotEmpty()) { "Bitcoin address cannot be empty" }

        // SegWit (Bech32 / Bech32m) — Mainnet HRP "bc" only
        if (address.lowercase().startsWith("bc1")) {
            val decoded = Bech32.decodeSegWitAddress(address)
            require(decoded.hrp == MAINNET_HRP) { "Only Bitcoin Mainnet (bc1...) addresses are supported" }
            val script = ByteArray(2 + decoded.witnessProgram.size)
            script[0] = if (decoded.witnessVersion == 0) 0x00 else (0x50 + decoded.witnessVersion).toByte()
            script[1] = decoded.witnessProgram.size.toByte()
            System.arraycopy(decoded.witnessProgram, 0, script, 2, decoded.witnessProgram.size)

            val type = when {
                decoded.witnessVersion == 0 && decoded.witnessProgram.size == 20 -> ScriptType.P2WPKH
                decoded.witnessVersion == 0 && decoded.witnessProgram.size == 32 -> ScriptType.P2WSH
                decoded.witnessVersion == 1 && decoded.witnessProgram.size == 32 -> ScriptType.P2TR
                else -> ScriptType.UNKNOWN
            }
            return ParsedAddress(address.lowercase(), script, type)
        }

        // Legacy Base58Check — Mainnet P2PKH (0x00, "1...") or P2SH (0x05, "3...") only
        val payload = Base58.decodeChecked(address)
        require(payload.size == 21) { "Invalid Base58Check Bitcoin address payload length: ${payload.size}" }
        val version = payload[0].toInt() and 0xFF
        val hash20 = payload.copyOfRange(1, 21)
        return when (version) {
            0x00 -> {
                // OP_DUP OP_HASH160 PUSH20 <hash> OP_EQUALVERIFY OP_CHECKSIG
                val script = byteArrayOf(0x76, 0xa9.toByte(), 0x14) + hash20 + byteArrayOf(0x88.toByte(), 0xac.toByte())
                ParsedAddress(address, script, ScriptType.P2PKH)
            }
            0x05 -> {
                // OP_HASH160 PUSH20 <hash> OP_EQUAL
                val script = byteArrayOf(0xa9.toByte(), 0x14) + hash20 + byteArrayOf(0x87.toByte())
                ParsedAddress(address, script, ScriptType.P2SH)
            }
            else -> throw IllegalArgumentException("Unsupported or non-mainnet Bitcoin address version: 0x${version.toString(16)}")
        }
    }

    fun scriptPubKeyToAddress(script: ByteArray): String? {
        return when {
            // P2WPKH: 00 14 <20 bytes>
            script.size == 22 && script[0] == 0x00.toByte() && script[1] == 0x14.toByte() -> {
                Bech32.encodeSegWitAddress(MAINNET_HRP, 0, script.copyOfRange(2, 22))
            }
            // P2WSH: 00 20 <32 bytes>
            script.size == 34 && script[0] == 0x00.toByte() && script[1] == 0x20.toByte() -> {
                Bech32.encodeSegWitAddress(MAINNET_HRP, 0, script.copyOfRange(2, 34))
            }
            // P2TR (Taproot): 51 20 <32 bytes>
            script.size == 34 && script[0] == 0x51.toByte() && script[1] == 0x20.toByte() -> {
                Bech32.encodeSegWitAddress(MAINNET_HRP, 1, script.copyOfRange(2, 34))
            }
            // P2PKH: 76 a9 14 <20 bytes> 88 ac
            script.size == 25 &&
                script[0] == 0x76.toByte() &&
                script[1] == 0xa9.toByte() &&
                script[2] == 0x14.toByte() &&
                script[23] == 0x88.toByte() &&
                script[24] == 0xac.toByte() -> {
                Base58.encodeChecked(byteArrayOf(0x00) + script.copyOfRange(3, 23))
            }
            // P2SH: a9 14 <20 bytes> 87
            script.size == 23 &&
                script[0] == 0xa9.toByte() &&
                script[1] == 0x14.toByte() &&
                script[22] == 0x87.toByte() -> {
                Base58.encodeChecked(byteArrayOf(0x05) + script.copyOfRange(2, 22))
            }
            else -> null
        }
    }

    fun detectScriptType(script: ByteArray): ScriptType = when {
        script.size == 22 && script[0] == 0x00.toByte() && script[1] == 0x14.toByte() -> ScriptType.P2WPKH
        script.size == 34 && script[0] == 0x00.toByte() && script[1] == 0x20.toByte() -> ScriptType.P2WSH
        script.size == 34 && script[0] == 0x51.toByte() && script[1] == 0x20.toByte() -> ScriptType.P2TR
        script.size == 25 && script[0] == 0x76.toByte() && script[1] == 0xa9.toByte() -> ScriptType.P2PKH
        script.size == 23 && script[0] == 0xa9.toByte() && script[1] == 0x14.toByte() -> ScriptType.P2SH
        else -> ScriptType.UNKNOWN
    }
}
