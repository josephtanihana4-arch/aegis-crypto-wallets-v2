package com.aegis.wallet.core.crypto

import kotlinx.serialization.Serializable
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class EncryptedVaultBlob(
    val version: Int = 1,
    val iterations: Int = 120_000,
    val saltB64: String,
    val ivB64: String,
    val ciphertextB64: String
)

/**
 * PIN-derived AES-256-GCM vault encryption (PBKDF2-HMAC-SHA256 + 96-bit nonce + 128-bit GCM auth tag).
 * Used inside both Hot and Cold wallets so mnemonic phrases are never persisted in plaintext.
 */
object AesVaultCrypto {
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BYTES = 32
    private const val GCM_TAG_BITS = 128
    private const val DEFAULT_ITERATIONS = 120_000

    private val random = SecureRandom()

    fun encrypt(plaintext: ByteArray, pin: String, iterations: Int = DEFAULT_ITERATIONS): EncryptedVaultBlob {
        require(pin.length >= 6) { "Vault PIN must be at least 6 characters" }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val pinBytes = pin.toByteArray(Charsets.UTF_8)
        val keyBytes = HashUtils.pbkdf2HmacSha256(pinBytes, salt, iterations, KEY_BYTES)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            val ciphertext = cipher.doFinal(plaintext)
            EncryptedVaultBlob(
                version = 1,
                iterations = iterations,
                saltB64 = Base64.getEncoder().encodeToString(salt),
                ivB64 = Base64.getEncoder().encodeToString(iv),
                ciphertextB64 = Base64.getEncoder().encodeToString(ciphertext)
            )
        } finally {
            HashUtils.zeroOut(pinBytes, keyBytes)
        }
    }

    fun decrypt(blob: EncryptedVaultBlob, pin: String): ByteArray {
        val salt = Base64.getDecoder().decode(blob.saltB64)
        val iv = Base64.getDecoder().decode(blob.ivB64)
        val ciphertext = Base64.getDecoder().decode(blob.ciphertextB64)
        val pinBytes = pin.toByteArray(Charsets.UTF_8)
        val keyBytes = HashUtils.pbkdf2HmacSha256(pinBytes, salt, blob.iterations, KEY_BYTES)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw SecurityException("Incorrect PIN or corrupted vault data", e)
        } finally {
            HashUtils.zeroOut(pinBytes, keyBytes)
        }
    }
}
