package com.aegis.wallet.core.crypto

import java.io.ByteArrayOutputStream

/**
 * Complete BIP-173 (Bech32) and BIP-350 (Bech32m) implementation for Bitcoin SegWit v0 and Taproot v1.
 */
object Bech32 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val CHARSET_REV = IntArray(128) { -1 }.apply {
        CHARSET.forEachIndexed { idx, c -> this[c.code] = idx }
    }
    private val GENERATOR = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)

    enum class Encoding(val constant: Int) {
        BECH32(1),
        BECH32M(0x2bc830a3)
    }

    data class DecodedSegWit(
        val hrp: String,
        val witnessVersion: Int,
        val witnessProgram: ByteArray,
        val encoding: Encoding
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is DecodedSegWit) return false
            return hrp == other.hrp &&
                witnessVersion == other.witnessVersion &&
                witnessProgram.contentEquals(other.witnessProgram) &&
                encoding == other.encoding
        }

        override fun hashCode(): Int {
            var result = hrp.hashCode()
            result = 31 * result + witnessVersion
            result = 31 * result + witnessProgram.contentHashCode()
            result = 31 * result + encoding.hashCode()
            return result
        }
    }

    private fun polymod(values: IntArray): Int {
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) {
                if (((top ushr i) and 1) != 0) {
                    chk = chk xor GENERATOR[i]
                }
            }
        }
        return chk
    }

    private fun hrpExpand(hrp: String): IntArray {
        val out = IntArray(hrp.length * 2 + 1)
        for (i in hrp.indices) {
            out[i] = hrp[i].code ushr 5
        }
        out[hrp.length] = 0
        for (i in hrp.indices) {
            out[hrp.length + 1 + i] = hrp[i].code and 31
        }
        return out
    }

    private fun createChecksum(hrp: String, data: IntArray, encoding: Encoding): IntArray {
        val values = hrpExpand(hrp) + data + IntArray(6)
        val mod = polymod(values) xor encoding.constant
        return IntArray(6) { i -> (mod ushr (5 * (5 - i))) and 31 }
    }

    private fun verifyChecksum(hrp: String, data: IntArray): Encoding? {
        val check = polymod(hrpExpand(hrp) + data)
        return when (check) {
            Encoding.BECH32.constant -> Encoding.BECH32
            Encoding.BECH32M.constant -> Encoding.BECH32M
            else -> null
        }
    }

    fun convertBits(data: ByteArray, fromBits: Int, toBits: Int, pad: Boolean): ByteArray {
        var acc = 0
        var bits = 0
        val out = ByteArrayOutputStream()
        val maxv = (1 shl toBits) - 1
        val maxAcc = (1 shl (fromBits + toBits - 1)) - 1
        for (b in data) {
            val value = b.toInt() and 0xFF
            require((value ushr fromBits) == 0) { "Invalid data range for bit conversion" }
            acc = ((acc shl fromBits) or value) and maxAcc
            bits += fromBits
            while (bits >= toBits) {
                bits -= toBits
                out.write((acc ushr bits) and maxv)
            }
        }
        if (pad) {
            if (bits > 0) {
                out.write((acc shl (toBits - bits)) and maxv)
            }
        } else {
            require(bits < fromBits) { "Illegal zero padding in Bech32 data" }
            require(((acc shl (toBits - bits)) and maxv) == 0) { "Non-zero padding in Bech32 data" }
        }
        return out.toByteArray()
    }

    fun encodeSegWitAddress(hrp: String, witnessVersion: Int, witnessProgram: ByteArray): String {
        require(witnessVersion in 0..16) { "Invalid witness version: $witnessVersion" }
        require(witnessProgram.size in 2..40) { "Invalid witness program length: ${witnessProgram.size}" }
        if (witnessVersion == 0) {
            require(witnessProgram.size == 20 || witnessProgram.size == 32) {
                "SegWit v0 witness program must be 20 or 32 bytes"
            }
        }
        if (witnessVersion == 1) {
            require(witnessProgram.size == 32) {
                "Taproot v1 witness program must be 32 bytes"
            }
        }
        val encoding = if (witnessVersion == 0) Encoding.BECH32 else Encoding.BECH32M
        val converted = convertBits(witnessProgram, 8, 5, true)
        val data = IntArray(1 + converted.size)
        data[0] = witnessVersion
        for (i in converted.indices) {
            data[i + 1] = converted[i].toInt() and 0xFF
        }
        val checksum = createChecksum(hrp.lowercase(), data, encoding)
        val sb = StringBuilder(hrp.length + 1 + data.size + 6)
        sb.append(hrp.lowercase()).append('1')
        for (d in data) sb.append(CHARSET[d])
        for (c in checksum) sb.append(CHARSET[c])
        return sb.toString()
    }

    fun decodeSegWitAddress(address: String): DecodedSegWit {
        require(address.length in 8..90) { "Invalid Bech32 address length" }
        var hasLower = false
        var hasUpper = false
        for (c in address) {
            require(c.code in 33..126) { "Invalid ASCII character in Bech32 address" }
            if (c in 'a'..'z') hasLower = true
            if (c in 'A'..'Z') hasUpper = true
        }
        require(!(hasLower && hasUpper)) { "Mixed case not allowed in Bech32 address" }

        val lower = address.lowercase()
        val pos = lower.lastIndexOf('1')
        require(pos >= 1 && pos + 7 <= lower.length) { "Invalid Bech32 separator position" }

        val hrp = lower.substring(0, pos)
        val dataPart = lower.substring(pos + 1)
        val data = IntArray(dataPart.length) { i ->
            val ch = dataPart[i].code
            val v = if (ch < 128) CHARSET_REV[ch] else -1
            require(v >= 0) { "Invalid Bech32 character: ${dataPart[i]}" }
            v
        }
        val encoding = verifyChecksum(hrp, data) ?: throw IllegalArgumentException("Invalid Bech32/Bech32m checksum")
        val payload5 = data.copyOfRange(0, data.size - 6)
        require(payload5.isNotEmpty()) { "Empty witness payload" }

        val witnessVersion = payload5[0]
        require(witnessVersion in 0..16) { "Invalid witness version: $witnessVersion" }
        if (witnessVersion == 0) {
            require(encoding == Encoding.BECH32) { "SegWit v0 must use Bech32 encoding (BIP-173)" }
        } else {
            require(encoding == Encoding.BECH32M) { "SegWit v1+ must use Bech32m encoding (BIP-350)" }
        }

        val prog5 = ByteArray(payload5.size - 1) { i -> payload5[i + 1].toByte() }
        val witnessProgram = convertBits(prog5, 5, 8, false)
        require(witnessProgram.size in 2..40) { "Invalid witness program length: ${witnessProgram.size}" }
        if (witnessVersion == 0) {
            require(witnessProgram.size == 20 || witnessProgram.size == 32) {
                "SegWit v0 program must be 20 (P2WPKH) or 32 (P2WSH) bytes"
            }
        }
        return DecodedSegWit(hrp, witnessVersion, witnessProgram, encoding)
    }
}
