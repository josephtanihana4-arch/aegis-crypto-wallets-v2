package com.aegis.wallet.core.crypto

import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.math.ec.ECPoint
import java.io.ByteArrayOutputStream
import java.math.BigInteger

/**
 * BIP-32 secp256k1 HD derivation (private + watch-only public xpub/zpub)
 * and SLIP-0010 Ed25519 HD derivation for Solana.
 */
object Bip32 {
    const val HARDENED_OFFSET: Long = 0x80000000L
    const val MAINNET_XPUB_VERSION: Long = 0x0488B21EL
    const val MAINNET_ZPUB_VERSION: Long = 0x04B24746L

    private val secp256k1Params = SECNamedCurves.getByName("secp256k1")
    val curveDomain = ECDomainParameters(
        secp256k1Params.curve,
        secp256k1Params.g,
        secp256k1Params.n,
        secp256k1Params.h
    )
    val curveOrder: BigInteger = secp256k1Params.n
    val halfCurveOrder: BigInteger = secp256k1Params.n.shiftRight(1)

    data class ExtendedPrivateKey(
        val privateKey: ByteArray, // 32 bytes
        val chainCode: ByteArray,  // 32 bytes
        val depth: Int = 0,
        val parentFingerprint: ByteArray = ByteArray(4),
        val childNumber: Long = 0L
    ) {
        val publicKeyCompressed: ByteArray by lazy {
            privateKeyToCompressedPublicKey(privateKey)
        }

        fun fingerprint(): ByteArray = HashUtils.hash160(publicKeyCompressed).copyOfRange(0, 4)

        fun toExtendedPublicKey(): ExtendedPublicKey = ExtendedPublicKey(
            publicKey = publicKeyCompressed.copyOf(),
            chainCode = chainCode.copyOf(),
            depth = depth,
            parentFingerprint = parentFingerprint.copyOf(),
            childNumber = childNumber
        )

        fun wipe() {
            HashUtils.zeroOut(privateKey, chainCode)
        }
    }

    data class ExtendedPublicKey(
        val publicKey: ByteArray, // 33-byte compressed secp256k1 point
        val chainCode: ByteArray, // 32 bytes
        val depth: Int,
        val parentFingerprint: ByteArray,
        val childNumber: Long
    ) {
        fun fingerprint(): ByteArray = HashUtils.hash160(publicKey).copyOfRange(0, 4)

        fun serialize(version: Long = MAINNET_ZPUB_VERSION): String {
            val out = ByteArrayOutputStream(78)
            out.write(HashUtils.uint32BE(version))
            out.write(depth and 0xFF)
            out.write(parentFingerprint)
            out.write(HashUtils.uint32BE(childNumber))
            out.write(chainCode)
            out.write(publicKey)
            return Base58.encodeChecked(out.toByteArray())
        }

        companion object {
            fun deserialize(encoded: String): ExtendedPublicKey {
                val raw = Base58.decodeChecked(encoded)
                require(raw.size == 78) { "Extended public key must be 78 bytes, got ${raw.size}" }
                val version = HashUtils.readUint32BE(raw, 0)
                require(version == MAINNET_XPUB_VERSION || version == MAINNET_ZPUB_VERSION) {
                    "Unsupported mainnet extended public key version: 0x${version.toString(16)}"
                }
                val depth = raw[4].toInt() and 0xFF
                val parentFp = raw.copyOfRange(5, 9)
                val childNum = HashUtils.readUint32BE(raw, 9)
                val chainCode = raw.copyOfRange(13, 45)
                val pubKey = raw.copyOfRange(45, 78)
                require(pubKey[0] == 0x02.toByte() || pubKey[0] == 0x03.toByte()) {
                    "Invalid compressed public key prefix"
                }
                // Validate curve point
                curveDomain.curve.decodePoint(pubKey)
                return ExtendedPublicKey(pubKey, chainCode, depth, parentFp, childNum)
            }
        }
    }

    fun privateKeyToCompressedPublicKey(privateKey: ByteArray): ByteArray {
        val d = BigInteger(1, privateKey)
        require(d > BigInteger.ZERO && d < curveOrder) { "Private key out of secp256k1 scalar range" }
        val point: ECPoint = curveDomain.g.multiply(d).normalize()
        return point.getEncoded(true)
    }

    fun masterKeyFromSeed(seed: ByteArray): ExtendedPrivateKey {
        require(seed.size in 16..64) { "BIP-32 seed must be 16..64 bytes" }
        val i = HashUtils.hmacSha512("Bitcoin seed".toByteArray(Charsets.UTF_8), seed)
        val il = i.copyOfRange(0, 32)
        val ir = i.copyOfRange(32, 64)
        val keyInt = BigInteger(1, il)
        require(keyInt > BigInteger.ZERO && keyInt < curveOrder) { "Invalid master key scalar" }
        return ExtendedPrivateKey(il, ir, depth = 0, parentFingerprint = ByteArray(4), childNumber = 0L)
    }

    fun deriveChildPrivate(parent: ExtendedPrivateKey, index: Long): ExtendedPrivateKey {
        val hardened = (index and HARDENED_OFFSET) != 0L
        val data = ByteArrayOutputStream(37)
        if (hardened) {
            data.write(0x00)
            data.write(parent.privateKey)
        } else {
            data.write(parent.publicKeyCompressed)
        }
        data.write(HashUtils.uint32BE(index))

        val i = HashUtils.hmacSha512(parent.chainCode, data.toByteArray())
        val il = BigInteger(1, i.copyOfRange(0, 32))
        val ir = i.copyOfRange(32, 64)
        require(il < curveOrder) { "Derived child IL >= curve order" }

        val parentInt = BigInteger(1, parent.privateKey)
        val childInt = il.add(parentInt).mod(curveOrder)
        require(childInt != BigInteger.ZERO) { "Derived child private key is zero" }

        return ExtendedPrivateKey(
            privateKey = bigIntTo32Bytes(childInt),
            chainCode = ir,
            depth = parent.depth + 1,
            parentFingerprint = parent.fingerprint(),
            childNumber = index
        )
    }

    /**
     * Watch-only non-hardened child public key derivation (used by Hot Wallet paired with Cold Vault zpub/xpub).
     */
    fun deriveChildPublic(parent: ExtendedPublicKey, index: Long): ExtendedPublicKey {
        require((index and HARDENED_OFFSET) == 0L) { "Cannot derive hardened child from extended public key" }
        val data = ByteArrayOutputStream(37)
        data.write(parent.publicKey)
        data.write(HashUtils.uint32BE(index))

        val i = HashUtils.hmacSha512(parent.chainCode, data.toByteArray())
        val il = BigInteger(1, i.copyOfRange(0, 32))
        val ir = i.copyOfRange(32, 64)
        require(il < curveOrder) { "Derived public child IL >= curve order" }

        val parentPoint = curveDomain.curve.decodePoint(parent.publicKey)
        val childPoint = curveDomain.g.multiply(il).add(parentPoint).normalize()
        require(!childPoint.isInfinity) { "Derived child public key is point at infinity" }

        return ExtendedPublicKey(
            publicKey = childPoint.getEncoded(true),
            chainCode = ir,
            depth = parent.depth + 1,
            parentFingerprint = parent.fingerprint(),
            childNumber = index
        )
    }

    fun derivePath(seed: ByteArray, path: String): ExtendedPrivateKey {
        val indices = parsePath(path)
        var current = masterKeyFromSeed(seed)
        for (idx in indices) {
            val next = deriveChildPrivate(current, idx)
            current.wipe()
            current = next
        }
        return current
    }

    fun parsePath(path: String): List<Long> {
        val cleaned = path.trim()
        require(cleaned == "m" || cleaned.startsWith("m/")) { "Derivation path must start with 'm/': $path" }
        if (cleaned == "m") return emptyList()
        return cleaned.removePrefix("m/").split("/").map { segment ->
            val hardened = segment.endsWith("'") || segment.endsWith("h") || segment.endsWith("H")
            val numStr = if (hardened) segment.dropLast(1) else segment
            val raw = numStr.toLongOrNull() ?: throw IllegalArgumentException("Invalid path segment: $segment")
            require(raw in 0 until HARDENED_OFFSET) { "Path index out of range: $raw" }
            if (hardened) raw or HARDENED_OFFSET else raw
        }
    }

    // ---- SLIP-0010 Ed25519 HD Derivation (Solana standard: m/44'/501'/0'/0') ----

    data class Slip10Ed25519Key(
        val privateSeed: ByteArray, // 32-byte Ed25519 private seed
        val chainCode: ByteArray    // 32 bytes
    ) {
        fun wipe() {
            HashUtils.zeroOut(privateSeed, chainCode)
        }
    }

    fun slip10Ed25519Master(seed: ByteArray): Slip10Ed25519Key {
        val i = HashUtils.hmacSha512("ed25519 seed".toByteArray(Charsets.UTF_8), seed)
        return Slip10Ed25519Key(i.copyOfRange(0, 32), i.copyOfRange(32, 64))
    }

    fun slip10Ed25519DerivePath(seed: ByteArray, path: String): Slip10Ed25519Key {
        val indices = parsePath(path)
        var current = slip10Ed25519Master(seed)
        for (idx in indices) {
            require((idx and HARDENED_OFFSET) != 0L) {
                "SLIP-0010 Ed25519 only supports hardened derivation steps (path: $path)"
            }
            val data = ByteArrayOutputStream(37)
            data.write(0x00)
            data.write(current.privateSeed)
            data.write(HashUtils.uint32BE(idx))
            val i = HashUtils.hmacSha512(current.chainCode, data.toByteArray())
            val next = Slip10Ed25519Key(i.copyOfRange(0, 32), i.copyOfRange(32, 64))
            current.wipe()
            current = next
        }
        return current
    }

    private fun bigIntTo32Bytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
            else -> ByteArray(32 - raw.size) + raw
        }
    }
}
