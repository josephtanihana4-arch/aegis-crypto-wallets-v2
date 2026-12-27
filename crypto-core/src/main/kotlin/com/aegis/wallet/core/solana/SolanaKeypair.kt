package com.aegis.wallet.core.solana

import com.aegis.wallet.core.crypto.Base58
import com.aegis.wallet.core.crypto.Bip32
import com.aegis.wallet.core.crypto.HashUtils
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/**
 * Standard Solana Mainnet-Beta Ed25519 HD Keypair derivation (SLIP-0010 m/44'/501'/0'/0',
 * identical to Phantom, Solflare, and Ledger Solana apps) and RFC 8032 Ed25519 signing.
 */
object SolanaKeypair {
    const val SOLANA_DERIVATION_PATH = "m/44'/501'/0'/0'"
    const val LAMPORTS_PER_SOL = 1_000_000_000L
    const val RENT_EXEMPT_MINIMUM_LAMPORTS = 890_880L
    const val BASE_NETWORK_FEE_LAMPORTS = 5_000L

    data class DerivedSolanaKeypair(
        val privateSeed32: ByteArray,
        val publicKey32: ByteArray,
        val addressBase58: String
    ) {
        fun wipe() {
            HashUtils.zeroOut(privateSeed32)
        }
    }

    fun deriveFromSeed(seed: ByteArray, accountIndex: Int = 0): DerivedSolanaKeypair {
        val path = "m/44'/501'/$accountIndex'/0'"
        val slip = Bip32.slip10Ed25519DerivePath(seed, path)
        return try {
            val privParams = Ed25519PrivateKeyParameters(slip.privateSeed, 0)
            val pubBytes = privParams.generatePublicKey().encoded
            DerivedSolanaKeypair(
                privateSeed32 = slip.privateSeed.copyOf(),
                publicKey32 = pubBytes,
                addressBase58 = Base58.encode(pubBytes)
            )
        } finally {
            slip.wipe()
        }
    }

    fun deriveAddressFromSeed(seed: ByteArray, accountIndex: Int = 0): String {
        val kp = deriveFromSeed(seed, accountIndex)
        return try {
            kp.addressBase58
        } finally {
            kp.wipe()
        }
    }

    fun signMessage(messageBytes: ByteArray, privateSeed32: ByteArray): ByteArray {
        require(privateSeed32.size == 32) { "Ed25519 private seed must be 32 bytes" }
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateSeed32, 0))
        signer.update(messageBytes, 0, messageBytes.size)
        return signer.generateSignature()
    }

    fun verifySignature(messageBytes: ByteArray, signature64: ByteArray, publicKey32: ByteArray): Boolean {
        if (signature64.size != 64 || publicKey32.size != 32) return false
        val verifier = Ed25519Signer()
        verifier.init(false, Ed25519PublicKeyParameters(publicKey32, 0))
        verifier.update(messageBytes, 0, messageBytes.size)
        return verifier.verifySignature(signature64)
    }

    fun isValidSolanaAddress(address: String): Boolean {
        val clean = address.trim()
        if (clean.length !in 32..44) return false
        return runCatching { Base58.decode(clean).size == 32 }.getOrDefault(false)
    }

    fun decodePublicKey(address: String): ByteArray {
        val decoded = Base58.decode(address.trim())
        require(decoded.size == 32) { "Invalid Solana public key (expected 32 bytes, got ${decoded.size})" }
        return decoded
    }
}
