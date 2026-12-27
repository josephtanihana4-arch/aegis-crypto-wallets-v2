package com.aegis.wallet.core.crypto

import java.math.BigInteger

object Base58 {
    private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val INDEXES = IntArray(128) { -1 }.apply {
        ALPHABET.forEachIndexed { i, c -> this[c.code] = i }
    }
    private val BASE = BigInteger.valueOf(58)

    fun encode(input: ByteArray): String {
        if (input.isEmpty()) return ""
        var zeros = 0
        while (zeros < input.size && input[zeros].toInt() == 0) {
            zeros++
        }
        var value = BigInteger(1, input)
        val sb = StringBuilder()
        while (value > BigInteger.ZERO) {
            val divRem = value.divideAndRemainder(BASE)
            value = divRem[0]
            sb.append(ALPHABET[divRem[1].toInt()])
        }
        repeat(zeros) { sb.append('1') }
        return sb.reverse().toString()
    }

    fun decode(input: String): ByteArray {
        if (input.isEmpty()) return ByteArray(0)
        var zeros = 0
        while (zeros < input.length && input[zeros] == '1') {
            zeros++
        }
        var value = BigInteger.ZERO
        for (c in input) {
            val digit = if (c.code < 128) INDEXES[c.code] else -1
            require(digit >= 0) { "Invalid Base58 character: '$c'" }
            value = value.multiply(BASE).add(BigInteger.valueOf(digit.toLong()))
        }
        val raw = if (value == BigInteger.ZERO) ByteArray(0) else {
            val bytes = value.toByteArray()
            if (bytes.isNotEmpty() && bytes[0].toInt() == 0) bytes.copyOfRange(1, bytes.size) else bytes
        }
        return ByteArray(zeros) + raw
    }

    fun encodeChecked(payload: ByteArray): String {
        val checksum = HashUtils.doubleSha256(payload).copyOfRange(0, 4)
        return encode(payload + checksum)
    }

    fun decodeChecked(input: String): ByteArray {
        val decoded = decode(input)
        require(decoded.size >= 4) { "Base58Check payload too short" }
        val payload = decoded.copyOfRange(0, decoded.size - 4)
        val checksum = decoded.copyOfRange(decoded.size - 4, decoded.size)
        val expected = HashUtils.doubleSha256(payload).copyOfRange(0, 4)
        require(checksum.contentEquals(expected)) { "Invalid Base58Check checksum" }
        return payload
    }
}
