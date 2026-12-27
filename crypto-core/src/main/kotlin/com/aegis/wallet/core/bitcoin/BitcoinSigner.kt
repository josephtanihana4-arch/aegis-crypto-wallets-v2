package com.aegis.wallet.core.bitcoin

import com.aegis.wallet.core.crypto.Bip32
import com.aegis.wallet.core.crypto.HashUtils
import com.aegis.wallet.core.crypto.HashUtils.hexToBytes
import com.aegis.wallet.core.crypto.HashUtils.toHex
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.HMacDSAKCalculator
import java.io.ByteArrayOutputStream
import java.math.BigInteger

/**
 * Production BIP-84 Native SegWit (P2WPKH) key derivation, BIP-143 SegWit v0 sighash,
 * RFC 6979 deterministic ECDSA signing with BIP-62 canonical low-S, and SegWit wire serialization.
 */
object BitcoinSigner {
    const val BIP84_ACCOUNT_PATH = "m/84'/0'/0'"
    const val SIGHASH_ALL = 0x01

    fun deriveAccountIdentity(seed: ByteArray): BitcoinAccountIdentity {
        val master = Bip32.masterKeyFromSeed(seed)
        val masterFp = master.fingerprint()
        master.wipe()

        val account = Bip32.derivePath(seed, BIP84_ACCOUNT_PATH)
        val zpub = account.toExtendedPublicKey().serialize(Bip32.MAINNET_ZPUB_VERSION)

        val extChain = Bip32.deriveChildPrivate(account, 0L)
        val receive0 = Bip32.deriveChildPrivate(extChain, 0L)
        val recvPub = receive0.publicKeyCompressed.copyOf()
        val recvAddr = BitcoinAddress.p2wpkhFromCompressedPubKey(recvPub)

        val intChain = Bip32.deriveChildPrivate(account, 1L)
        val change0 = Bip32.deriveChildPrivate(intChain, 0L)
        val chgPub = change0.publicKeyCompressed.copyOf()
        val chgAddr = BitcoinAddress.p2wpkhFromCompressedPubKey(chgPub)

        account.wipe()
        extChain.wipe()
        receive0.wipe()
        intChain.wipe()
        change0.wipe()

        return BitcoinAccountIdentity(
            masterFingerprintHex = masterFp.toHex(),
            accountZpub = zpub,
            receiveAddress0 = recvAddr,
            receivePubKeyHex0 = recvPub.toHex(),
            changeAddress0 = chgAddr,
            changePubKeyHex0 = chgPub.toHex()
        )
    }

    fun deriveBip84Key(seed: ByteArray, chain: Int, index: Int): Bip32.ExtendedPrivateKey {
        require(chain == 0 || chain == 1) { "BIP-84 chain must be 0 (receive) or 1 (change)" }
        require(index >= 0) { "Address index must be >= 0" }
        return Bip32.derivePath(seed, "m/84'/0'/0'/$chain/$index")
    }

    fun deriveWatchOnlyAddress(accountZpub: String, chain: Int, index: Int): Pair<String, ByteArray> {
        require(chain == 0 || chain == 1) { "BIP-84 chain must be 0 (receive) or 1 (change)" }
        val accountPub = Bip32.ExtendedPublicKey.deserialize(accountZpub)
        val chainPub = Bip32.deriveChildPublic(accountPub, chain.toLong())
        val addrPub = Bip32.deriveChildPublic(chainPub, index.toLong())
        return BitcoinAddress.p2wpkhFromCompressedPubKey(addrPub.publicKey) to addrPub.publicKey
    }

    fun bip84PathElements(chain: Int, index: Int): List<Long> = listOf(
        84L or Bip32.HARDENED_OFFSET,
        0L or Bip32.HARDENED_OFFSET,
        0L or Bip32.HARDENED_OFFSET,
        chain.toLong(),
        index.toLong()
    )

    /**
     * Exact BIP-143 SegWit v0 sighash computation for P2WPKH inputs.
     */
    fun bip143SighashP2WPKH(
        tx: UnsignedBitcoinTx,
        inputIndex: Int,
        pubKeyHash20: ByteArray,
        sighashType: Int = SIGHASH_ALL
    ): ByteArray {
        require(inputIndex in tx.inputs.indices) { "Invalid input index $inputIndex" }
        require(pubKeyHash20.size == 20) { "pubKeyHash must be 20 bytes" }

        val prevoutsStream = ByteArrayOutputStream()
        val sequenceStream = ByteArrayOutputStream()
        for (inp in tx.inputs) {
            prevoutsStream.write(txidToLittleEndian(inp.txidHex))
            prevoutsStream.write(HashUtils.uint32LE(inp.vout.toLong()))
            sequenceStream.write(HashUtils.uint32LE(inp.sequence))
        }
        val hashPrevouts = HashUtils.doubleSha256(prevoutsStream.toByteArray())
        val hashSequence = HashUtils.doubleSha256(sequenceStream.toByteArray())

        val outputsStream = ByteArrayOutputStream()
        for (outp in tx.outputs) {
            outputsStream.write(HashUtils.uint64LE(outp.valueSats))
            HashUtils.writeCompactSize(outputsStream, outp.scriptPubKey.size.toLong())
            outputsStream.write(outp.scriptPubKey)
        }
        val hashOutputs = HashUtils.doubleSha256(outputsStream.toByteArray())

        val targetInput = tx.inputs[inputIndex]
        val scriptCode = byteArrayOf(0x19, 0x76, 0xa9.toByte(), 0x14) +
            pubKeyHash20 +
            byteArrayOf(0x88.toByte(), 0xac.toByte())

        val preimage = ByteArrayOutputStream()
        preimage.write(HashUtils.uint32LE(tx.version.toLong()))
        preimage.write(hashPrevouts)
        preimage.write(hashSequence)
        preimage.write(txidToLittleEndian(targetInput.txidHex))
        preimage.write(HashUtils.uint32LE(targetInput.vout.toLong()))
        preimage.write(scriptCode)
        preimage.write(HashUtils.uint64LE(targetInput.valueSats))
        preimage.write(HashUtils.uint32LE(targetInput.sequence))
        preimage.write(hashOutputs)
        preimage.write(HashUtils.uint32LE(tx.lockTime))
        preimage.write(HashUtils.uint32LE(sighashType.toLong()))

        return HashUtils.doubleSha256(preimage.toByteArray())
    }

    /**
     * Signs a 32-byte sighash using RFC 6979 deterministic ECDSA on secp256k1,
     * normalizes S to canonical low-S (BIP-62), and returns strict DER + SIGHASH_ALL byte.
     */
    fun signEcdsaDerWithSighash(
        sighash32: ByteArray,
        privateKey32: ByteArray,
        sighashType: Int = SIGHASH_ALL
    ): ByteArray {
        require(sighash32.size == 32) { "Sighash must be 32 bytes" }
        val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
        signer.init(true, ECPrivateKeyParameters(BigInteger(1, privateKey32), Bip32.curveDomain))
        val components = signer.generateSignature(sighash32)
        val r = components[0]
        var s = components[1]
        if (s > Bip32.halfCurveOrder) {
            s = Bip32.curveOrder.subtract(s)
        }
        return encodeDerSignature(r, s) + byteArrayOf(sighashType.toByte())
    }

    fun verifyEcdsaDerWithSighash(
        sighash32: ByteArray,
        derWithHashType: ByteArray,
        compressedPubKey33: ByteArray
    ): Boolean {
        if (derWithHashType.size < 9) return false
        val der = derWithHashType.copyOfRange(0, derWithHashType.size - 1)
        val (r, s) = decodeDerSignature(der)
        if (s > Bip32.halfCurveOrder) return false
        val signer = ECDSASigner()
        val pubPoint = Bip32.curveDomain.curve.decodePoint(compressedPubKey33)
        signer.init(false, ECPublicKeyParameters(pubPoint, Bip32.curveDomain))
        return signer.verifySignature(sighash32, r, s)
    }

    data class BitcoinMessageProof(
        val address: String,
        val derivationPath: String,
        val publicKeyHex: String,
        val signatureDerHex: String,
        val messageHashHex: String
    )

    /**
     * Standard Bitcoin Signed Message double-SHA256 digest ("\x18Bitcoin Signed Message:\n" + varint + msg).
     */
    fun bitcoinPersonalMessageHash(message: String): ByteArray {
        val prefix = "Bitcoin Signed Message:\n".toByteArray(Charsets.UTF_8)
        val msgBytes = message.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        HashUtils.writeCompactSize(out, prefix.size.toLong())
        out.write(prefix)
        HashUtils.writeCompactSize(out, msgBytes.size.toLong())
        out.write(msgBytes)
        return HashUtils.doubleSha256(out.toByteArray())
    }

    /**
     * Offline cryptographic Proof-of-Ownership signature for any derived BIP-84 Bitcoin address.
     */
    fun signPersonalMessage(message: String, seed: ByteArray, receiveIndex: Int = 0): BitcoinMessageProof {
        require(message.isNotEmpty()) { "Message to sign cannot be empty" }
        val key = deriveBip84Key(seed, 0, receiveIndex)
        return try {
            val pubKey = key.publicKeyCompressed.copyOf()
            val address = BitcoinAddress.p2wpkhFromCompressedPubKey(pubKey)
            val digest = bitcoinPersonalMessageHash(message)
            val sigWithType = signEcdsaDerWithSighash(digest, key.privateKey, SIGHASH_ALL)
            val derOnly = sigWithType.copyOfRange(0, sigWithType.size - 1)
            require(verifyPersonalMessage(message, derOnly.toHex(), pubKey.toHex())) {
                "Self-verification of Bitcoin personal message signature failed"
            }
            BitcoinMessageProof(
                address = address,
                derivationPath = "m/84'/0'/0'/0/$receiveIndex",
                publicKeyHex = pubKey.toHex(),
                signatureDerHex = derOnly.toHex(),
                messageHashHex = digest.toHex()
            )
        } finally {
            key.wipe()
        }
    }

    fun verifyPersonalMessage(message: String, derSignatureHex: String, compressedPubKeyHex: String): Boolean {
        return runCatching {
            val digest = bitcoinPersonalMessageHash(message)
            val der = derSignatureHex.trim().hexToBytes()
            val pubKey = compressedPubKeyHex.trim().hexToBytes()
            verifyEcdsaDerWithSighash(digest, der + byteArrayOf(SIGHASH_ALL.toByte()), pubKey)
        }.getOrDefault(false)
    }

    /**
     * Signs all P2WPKH inputs of a transaction directly using the master BIP-39 seed (Hot Wallet direct sign).
     */
    fun signTransactionDirect(tx: UnsignedBitcoinTx, seed: ByteArray): SignedBitcoinTx {
        val witnesses = mutableListOf<List<ByteArray>>()
        var totalIn = 0L
        for (i in tx.inputs.indices) {
            val inp = tx.inputs[i]
            totalIn += inp.valueSats
            val path = inp.derivationPath ?: bip84PathElements(0, 0)
            val chain = path[path.size - 2].toInt()
            val index = path[path.size - 1].toInt()
            val key = deriveBip84Key(seed, chain, index)
            try {
                val pubKey = key.publicKeyCompressed.copyOf()
                val pubKeyHash = HashUtils.hash160(pubKey)
                val expectedScript = BitcoinAddress.p2wpkhScriptPubKey(pubKeyHash)
                require(inp.scriptPubKey.contentEquals(expectedScript)) {
                    "Input #$i scriptPubKey does not match derived key m/84'/0'/0'/$chain/$index"
                }
                val sighash = bip143SighashP2WPKH(tx, i, pubKeyHash, SIGHASH_ALL)
                val sig = signEcdsaDerWithSighash(sighash, key.privateKey, SIGHASH_ALL)
                require(verifyEcdsaDerWithSighash(sighash, sig, pubKey)) {
                    "Self-verification of ECDSA signature failed for input #$i"
                }
                witnesses.add(listOf(sig, pubKey))
            } finally {
                key.wipe()
            }
        }
        val totalOut = tx.outputs.sumOf { it.valueSats }
        return serializeSignedSegWitTx(tx, witnesses, totalIn - totalOut)
    }

    fun serializeUnsignedLegacyTx(tx: UnsignedBitcoinTx): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(HashUtils.uint32LE(tx.version.toLong()))
        HashUtils.writeCompactSize(out, tx.inputs.size.toLong())
        for (inp in tx.inputs) {
            out.write(txidToLittleEndian(inp.txidHex))
            out.write(HashUtils.uint32LE(inp.vout.toLong()))
            out.write(0x00) // empty scriptSig for SegWit unsigned tx
            out.write(HashUtils.uint32LE(inp.sequence))
        }
        HashUtils.writeCompactSize(out, tx.outputs.size.toLong())
        for (outp in tx.outputs) {
            out.write(HashUtils.uint64LE(outp.valueSats))
            HashUtils.writeCompactSize(out, outp.scriptPubKey.size.toLong())
            out.write(outp.scriptPubKey)
        }
        out.write(HashUtils.uint32LE(tx.lockTime))
        return out.toByteArray()
    }

    fun serializeSignedSegWitTx(
        tx: UnsignedBitcoinTx,
        witnessStacks: List<List<ByteArray>>,
        feeSats: Long
    ): SignedBitcoinTx {
        require(witnessStacks.size == tx.inputs.size) { "Witness count must match input count" }
        val legacyBytes = serializeUnsignedLegacyTx(tx)
        val txid = HashUtils.doubleSha256(legacyBytes).reversedArray().toHex()

        val segwit = ByteArrayOutputStream()
        segwit.write(HashUtils.uint32LE(tx.version.toLong()))
        segwit.write(0x00) // SegWit marker
        segwit.write(0x01) // SegWit flag
        HashUtils.writeCompactSize(segwit, tx.inputs.size.toLong())
        for (inp in tx.inputs) {
            segwit.write(txidToLittleEndian(inp.txidHex))
            segwit.write(HashUtils.uint32LE(inp.vout.toLong()))
            segwit.write(0x00) // empty scriptSig for native P2WPKH
            segwit.write(HashUtils.uint32LE(inp.sequence))
        }
        HashUtils.writeCompactSize(segwit, tx.outputs.size.toLong())
        for (outp in tx.outputs) {
            segwit.write(HashUtils.uint64LE(outp.valueSats))
            HashUtils.writeCompactSize(segwit, outp.scriptPubKey.size.toLong())
            segwit.write(outp.scriptPubKey)
        }
        for (stack in witnessStacks) {
            HashUtils.writeCompactSize(segwit, stack.size.toLong())
            for (item in stack) {
                HashUtils.writeCompactSize(segwit, item.size.toLong())
                segwit.write(item)
            }
        }
        segwit.write(HashUtils.uint32LE(tx.lockTime))

        val fullBytes = segwit.toByteArray()
        val weight = legacyBytes.size * 3 + fullBytes.size
        val vsize = (weight + 3) / 4

        return SignedBitcoinTx(
            txid = txid,
            rawHex = fullBytes.toHex(),
            vsize = vsize,
            weight = weight,
            feeSats = feeSats
        )
    }

    fun txidToLittleEndian(txidHex: String): ByteArray {
        val bytes = txidHex.hexToBytes()
        require(bytes.size == 32) { "Bitcoin txid must be 32 bytes, got ${bytes.size}" }
        return bytes.reversedArray()
    }

    fun littleEndianToTxid(bytes32: ByteArray): String {
        require(bytes32.size == 32) { "Bitcoin txid must be 32 bytes" }
        return bytes32.reversedArray().toHex()
    }

    private fun encodeDerSignature(r: BigInteger, s: BigInteger): ByteArray {
        val rBytes = canonicalDerInt(r)
        val sBytes = canonicalDerInt(s)
        val out = ByteArrayOutputStream(6 + rBytes.size + sBytes.size)
        out.write(0x30)
        out.write(4 + rBytes.size + sBytes.size)
        out.write(0x02)
        out.write(rBytes.size)
        out.write(rBytes)
        out.write(0x02)
        out.write(sBytes.size)
        out.write(sBytes)
        return out.toByteArray()
    }

    private fun canonicalDerInt(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        // BigInteger.toByteArray() is already minimal two's complement signed big-endian (with leading 0x00 if MSB >= 0x80)
        return raw
    }

    private fun decodeDerSignature(der: ByteArray): Pair<BigInteger, BigInteger> {
        require(der[0] == 0x30.toByte()) { "Invalid DER sequence tag" }
        var pos = 2
        require(der[pos] == 0x02.toByte()) { "Invalid DER integer tag for R" }
        val rLen = der[pos + 1].toInt() and 0xFF
        val r = BigInteger(1, der.copyOfRange(pos + 2, pos + 2 + rLen))
        pos += 2 + rLen
        require(der[pos] == 0x02.toByte()) { "Invalid DER integer tag for S" }
        val sLen = der[pos + 1].toInt() and 0xFF
        val s = BigInteger(1, der.copyOfRange(pos + 2, pos + 2 + sLen))
        return r to s
    }
}
