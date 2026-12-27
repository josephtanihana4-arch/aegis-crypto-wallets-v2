package com.aegis.wallet.core.crypto

import java.security.SecureRandom
import java.text.Normalizer

/**
 * Full BIP-39 Mnemonic Generation, Validation, and Seed Derivation using the official 2048-word English list.
 */
object Bip39 {
    private val secureRandom = SecureRandom()

    val wordlist: List<String> by lazy {
        val stream = Bip39::class.java.getResourceAsStream("/bip39/english.txt")
            ?: error("Missing official BIP-39 English wordlist resource at /bip39/english.txt")
        val words = stream.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        }
        require(words.size == 2048) { "BIP-39 wordlist must contain exactly 2048 words, got ${words.size}" }
        words
    }

    private val wordToIndex: Map<String, Int> by lazy {
        wordlist.withIndex().associate { (idx, word) -> word to idx }
    }

    /**
     * Generates a cryptographically secure 12-word (128-bit) or 24-word (256-bit) BIP-39 mnemonic.
     */
    fun generateMnemonic(wordCount: Int = 12): List<String> {
        val entropyBits = when (wordCount) {
            12 -> 128
            15 -> 160
            18 -> 192
            21 -> 224
            24 -> 256
            else -> throw IllegalArgumentException("Unsupported BIP-39 word count: $wordCount (use 12 or 24)")
        }
        val entropy = ByteArray(entropyBits / 8)
        secureRandom.nextBytes(entropy)
        return try {
            entropyToMnemonic(entropy)
        } finally {
            HashUtils.zeroOut(entropy)
        }
    }

    fun entropyToMnemonic(entropy: ByteArray): List<String> {
        val entBits = entropy.size * 8
        require(entBits in listOf(128, 160, 192, 224, 256)) { "Invalid entropy length: $entBits bits" }
        val checksumBits = entBits / 32
        val hash = HashUtils.sha256(entropy)

        val totalBits = entBits + checksumBits
        val bits = BooleanArray(totalBits)
        for (i in 0 until entBits) {
            bits[i] = ((entropy[i / 8].toInt() ushr (7 - (i % 8))) and 1) == 1
        }
        for (i in 0 until checksumBits) {
            bits[entBits + i] = ((hash[i / 8].toInt() ushr (7 - (i % 8))) and 1) == 1
        }

        val wordCount = totalBits / 11
        return List(wordCount) { w ->
            var index = 0
            for (b in 0 until 11) {
                index = (index shl 1) or if (bits[w * 11 + b]) 1 else 0
            }
            wordlist[index]
        }
    }

    fun normalizeWords(mnemonic: String): List<String> {
        return Normalizer.normalize(mnemonic.trim(), Normalizer.Form.NFKD)
            .lowercase()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
    }

    fun validateMnemonic(mnemonic: String): Boolean {
        return validateMnemonic(normalizeWords(mnemonic))
    }

    fun validateMnemonic(words: List<String>): Boolean {
        if (words.size !in listOf(12, 15, 18, 21, 24)) return false
        val totalBits = words.size * 11
        val checksumBits = totalBits / 33
        val entBits = totalBits - checksumBits

        val bits = BooleanArray(totalBits)
        for (w in words.indices) {
            val idx = wordToIndex[words[w].lowercase()] ?: return false
            for (b in 0 until 11) {
                bits[w * 11 + b] = ((idx ushr (10 - b)) and 1) == 1
            }
        }

        val entropy = ByteArray(entBits / 8)
        for (i in 0 until entBits) {
            if (bits[i]) {
                entropy[i / 8] = (entropy[i / 8].toInt() or (1 shl (7 - (i % 8)))).toByte()
            }
        }

        val hash = HashUtils.sha256(entropy)
        HashUtils.zeroOut(entropy)
        for (i in 0 until checksumBits) {
            val expectedBit = ((hash[i / 8].toInt() ushr (7 - (i % 8))) and 1) == 1
            if (bits[entBits + i] != expectedBit) return false
        }
        return true
    }

    /**
     * Derives the 64-byte BIP-39 binary seed via PBKDF2-HMAC-SHA512 (2048 rounds).
     */
    fun mnemonicToSeed(mnemonic: String, passphrase: String = ""): ByteArray {
        val words = normalizeWords(mnemonic)
        require(validateMnemonic(words)) { "Invalid BIP-39 mnemonic phrase or checksum" }
        val normalizedMnemonic = Normalizer.normalize(words.joinToString(" "), Normalizer.Form.NFKD)
        val normalizedSalt = Normalizer.normalize("mnemonic$passphrase", Normalizer.Form.NFKD)
        val pwdBytes = normalizedMnemonic.toByteArray(Charsets.UTF_8)
        val saltBytes = normalizedSalt.toByteArray(Charsets.UTF_8)
        return try {
            HashUtils.pbkdf2HmacSha512(pwdBytes, saltBytes, 2048, 64)
        } finally {
            HashUtils.zeroOut(pwdBytes, saltBytes)
        }
    }
}
