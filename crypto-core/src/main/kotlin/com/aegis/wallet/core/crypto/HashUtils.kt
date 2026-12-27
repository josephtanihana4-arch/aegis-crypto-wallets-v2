package com.aegis.wallet.core.crypto

import org.bouncycastle.crypto.digests.RIPEMD160Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.params.KeyParameter
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

object HashUtils {

    fun sha256(input: ByteArray): ByteArray {
        return MessageDigest.getInstance("SHA-256").digest(input)
    }

    fun doubleSha256(input: ByteArray): ByteArray {
        return sha256(sha256(input))
    }

    fun sha512(input: ByteArray): ByteArray {
        return MessageDigest.getInstance("SHA-512").digest(input)
    }

    fun ripemd160(input: ByteArray): ByteArray {
        val digest = RIPEMD160Digest()
        digest.update(input, 0, input.size)
        val out = ByteArray(digest.digestSize)
        digest.doFinal(out, 0)
        return out
    }

    fun hash160(input: ByteArray): ByteArray {
        return ripemd160(sha256(input))
    }

    fun hmacSha512(key: ByteArray, data: ByteArray): ByteArray {
        val hmac = HMac(SHA512Digest())
        hmac.init(KeyParameter(key))
        hmac.update(data, 0, data.size)
        val out = ByteArray(64)
        hmac.doFinal(out, 0)
        return out
    }

    fun pbkdf2HmacSha512(password: ByteArray, salt: ByteArray, iterations: Int, keyLengthBytes: Int): ByteArray {
        val gen = PKCS5S2ParametersGenerator(SHA512Digest())
        gen.init(password, salt, iterations)
        return (gen.generateDerivedMacParameters(keyLengthBytes * 8) as KeyParameter).key
    }

    fun pbkdf2HmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, keyLengthBytes: Int): ByteArray {
        val gen = PKCS5S2ParametersGenerator(SHA256Digest())
        gen.init(password, salt, iterations)
        return (gen.generateDerivedMacParameters(keyLengthBytes * 8) as KeyParameter).key
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    fun String.hexToBytes(): ByteArray {
        val clean = this.trim().removePrefix("0x").removePrefix("0X")
        require(clean.length % 2 == 0) { "Hex string must have even length: ${clean.length}" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun zeroOut(vararg arrays: ByteArray?) {
        arrays.forEach { it?.fill(0) }
    }

    fun uint32LE(value: Long): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte()
    )

    fun uint32BE(value: Long): ByteArray = byteArrayOf(
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte()
    )

    fun uint64LE(value: Long): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 32) and 0xFF).toByte(),
        ((value ushr 40) and 0xFF).toByte(),
        ((value ushr 48) and 0xFF).toByte(),
        ((value ushr 56) and 0xFF).toByte()
    )

    fun readUint32LE(bytes: ByteArray, offset: Int): Long {
        return (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
    }

    fun readUint32BE(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    fun readUint64LE(bytes: ByteArray, offset: Int): Long {
        return (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 4].toLong() and 0xFF) shl 32) or
            ((bytes[offset + 5].toLong() and 0xFF) shl 40) or
            ((bytes[offset + 6].toLong() and 0xFF) shl 48) or
            ((bytes[offset + 7].toLong() and 0xFF) shl 56)
    }

    fun writeCompactSize(out: ByteArrayOutputStream, value: Long) {
        require(value >= 0) { "CompactSize must be non-negative" }
        when {
            value < 0xFD -> out.write(value.toInt())
            value <= 0xFFFF -> {
                out.write(0xFD)
                out.write((value and 0xFF).toInt())
                out.write(((value ushr 8) and 0xFF).toInt())
            }
            value <= 0xFFFFFFFFL -> {
                out.write(0xFE)
                out.write(uint32LE(value))
            }
            else -> {
                out.write(0xFF)
                out.write(uint64LE(value))
            }
        }
    }

    fun encodeCompactSize(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        writeCompactSize(out, value)
        return out.toByteArray()
    }

    fun readCompactSize(bytes: ByteArray, offset: Int): Pair<Long, Int> {
        require(offset < bytes.size) { "Unexpected EOF reading CompactSize" }
        val first = bytes[offset].toInt() and 0xFF
        return when {
            first < 0xFD -> first.toLong() to (offset + 1)
            first == 0xFD -> {
                require(offset + 3 <= bytes.size) { "Truncated 2-byte CompactSize" }
                val v = (bytes[offset + 1].toLong() and 0xFF) or
                    ((bytes[offset + 2].toLong() and 0xFF) shl 8)
                v to (offset + 3)
            }
            first == 0xFE -> {
                require(offset + 5 <= bytes.size) { "Truncated 4-byte CompactSize" }
                readUint32LE(bytes, offset + 1) to (offset + 5)
            }
            else -> {
                require(offset + 9 <= bytes.size) { "Truncated 8-byte CompactSize" }
                readUint64LE(bytes, offset + 1) to (offset + 9)
            }
        }
    }
}
