package com.aegis.wallet.core.solana

import com.aegis.wallet.core.crypto.Base58
import com.aegis.wallet.core.crypto.HashUtils
import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * Real Solana Mainnet-Beta binary Legacy Transaction encoder, offline parser, inspector, and Ed25519 signer.
 * Produces valid base64 wire transactions ready for Solana JSON-RPC `sendTransaction`.
 */
object SolanaTransaction {
    val SYSTEM_PROGRAM_ID_BYTES = ByteArray(32) // 11111111111111111111111111111111
    const val SYSTEM_PROGRAM_ID = "11111111111111111111111111111111"
    private const val SYSTEM_TRANSFER_INSTRUCTION_INDEX = 2L

    data class TransferSpec(
        val fromAddress: String,
        val toAddress: String,
        val lamports: Long,
        val label: String = "Transfer"
    )

    data class CompiledInstruction(
        val programIdIndex: Int,
        val accountIndices: List<Int>,
        val data: ByteArray
    )

    data class SolanaMessage(
        val numRequiredSignatures: Int,
        val numReadonlySignedAccounts: Int,
        val numReadonlyUnsignedAccounts: Int,
        val accountKeys: List<ByteArray>,
        val recentBlockhash: ByteArray,
        val instructions: List<CompiledInstruction>
    )

    data class InspectedSolanaTransfer(
        val fromAddress: String,
        val toAddress: String,
        val lamports: Long
    )

    data class SolanaInspection(
        val feePayerAddress: String,
        val recentBlockhashBase58: String,
        val transfers: List<InspectedSolanaTransfer>,
        val hasUnknownProgramInstructions: Boolean,
        val totalOutflowLamports: Long,
        val estimatedNetworkFeeLamports: Long,
        val feePayerMatchesVault: Boolean,
        val matchedAccountIndex: Int? = null
    )

    data class SignedSolanaTx(
        val signatureBase58: String,
        val wireBase64: String,
        val wireBytes: ByteArray
    )

    /**
     * Builds a real Solana binary Message containing one or more atomic SystemProgram.transfer instructions
     * (e.g., Instruction #1: sender -> recipient, Instruction #2: sender -> $0.0001 USD treasury).
     */
    fun buildTransferMessage(
        feePayerAddress: String,
        recentBlockhashBase58: String,
        transfers: List<TransferSpec>
    ): ByteArray {
        require(transfers.isNotEmpty()) { "At least one Solana transfer instruction is required" }
        val feePayerBytes = SolanaKeypair.decodePublicKey(feePayerAddress)
        val blockhashBytes = Base58.decode(recentBlockhashBase58.trim())
        require(blockhashBytes.size == 32) { "Solana recentBlockhash must decode to 32 bytes" }

        // Track accounts with privilege flags: (isSigner, isWritable)
        data class AccountMeta(val keyBase58: String, val keyBytes: ByteArray, var isSigner: Boolean, var isWritable: Boolean)

        val metaMap = linkedMapOf<String, AccountMeta>()
        fun upsert(addr: String, bytes: ByteArray, signer: Boolean, writable: Boolean) {
            val existing = metaMap[addr]
            if (existing == null) {
                metaMap[addr] = AccountMeta(addr, bytes, signer, writable)
            } else {
                existing.isSigner = existing.isSigner || signer
                existing.isWritable = existing.isWritable || writable
            }
        }

        // Fee payer is ALWAYS first writable signer
        upsert(feePayerAddress, feePayerBytes, signer = true, writable = true)

        for (t in transfers) {
            require(t.lamports > 0L) { "Transfer lamports must be > 0" }
            require(t.fromAddress == feePayerAddress) {
                "All transfer instructions in this single-signer tx must debit the fee payer"
            }
            val toBytes = SolanaKeypair.decodePublicKey(t.toAddress)
            upsert(t.fromAddress, feePayerBytes, signer = true, writable = true)
            upsert(t.toAddress, toBytes, signer = false, writable = true)
        }

        // System Program is readonly unsigned
        upsert(SYSTEM_PROGRAM_ID, SYSTEM_PROGRAM_ID_BYTES, signer = false, writable = false)

        // Solana strict canonical ordering:
        // 1. Writable signers (fee payer first)
        // 2. Readonly signers
        // 3. Writable non-signers
        // 4. Readonly non-signers
        val writableSigners = metaMap.values.filter { it.isSigner && it.isWritable }
            .sortedBy { if (it.keyBase58 == feePayerAddress) 0 else 1 }
        val readonlySigners = metaMap.values.filter { it.isSigner && !it.isWritable }
        val writableNonSigners = metaMap.values.filter { !it.isSigner && it.isWritable }
        val readonlyNonSigners = metaMap.values.filter { !it.isSigner && !it.isWritable }

        val orderedAccounts = writableSigners + readonlySigners + writableNonSigners + readonlyNonSigners
        val indexByAddr = orderedAccounts.withIndex().associate { (i, m) -> m.keyBase58 to i }
        val sysProgIdx = indexByAddr.getValue(SYSTEM_PROGRAM_ID)

        val compiled = transfers.map { t ->
            val fromIdx = indexByAddr.getValue(t.fromAddress)
            val toIdx = indexByAddr.getValue(t.toAddress)
            val data = HashUtils.uint32LE(SYSTEM_TRANSFER_INSTRUCTION_INDEX) + HashUtils.uint64LE(t.lamports)
            CompiledInstruction(
                programIdIndex = sysProgIdx,
                accountIndices = listOf(fromIdx, toIdx),
                data = data
            )
        }

        val message = SolanaMessage(
            numRequiredSignatures = writableSigners.size + readonlySigners.size,
            numReadonlySignedAccounts = readonlySigners.size,
            numReadonlyUnsignedAccounts = readonlyNonSigners.size,
            accountKeys = orderedAccounts.map { it.keyBytes },
            recentBlockhash = blockhashBytes,
            instructions = compiled
        )
        return serializeMessage(message)
    }

    fun serializeMessage(msg: SolanaMessage): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(msg.numRequiredSignatures and 0xFF)
        out.write(msg.numReadonlySignedAccounts and 0xFF)
        out.write(msg.numReadonlyUnsignedAccounts and 0xFF)

        writeShortVec(out, msg.accountKeys.size)
        for (key in msg.accountKeys) {
            require(key.size == 32) { "Solana account key must be 32 bytes" }
            out.write(key)
        }
        require(msg.recentBlockhash.size == 32) { "Solana blockhash must be 32 bytes" }
        out.write(msg.recentBlockhash)

        writeShortVec(out, msg.instructions.size)
        for (ix in msg.instructions) {
            out.write(ix.programIdIndex and 0xFF)
            writeShortVec(out, ix.accountIndices.size)
            for (accIdx in ix.accountIndices) {
                out.write(accIdx and 0xFF)
            }
            writeShortVec(out, ix.data.size)
            out.write(ix.data)
        }
        return out.toByteArray()
    }

    fun parseMessage(messageBytes: ByteArray): SolanaMessage {
        require(messageBytes.size >= 38) { "Solana message too short" }
        var pos = 0
        val numReqSigs = messageBytes[pos++].toInt() and 0xFF
        val numRoSigned = messageBytes[pos++].toInt() and 0xFF
        val numRoUnsigned = messageBytes[pos++].toInt() and 0xFF

        val (numAccounts, afterAccountsLen) = readShortVec(messageBytes, pos)
        pos = afterAccountsLen
        val keys = mutableListOf<ByteArray>()
        repeat(numAccounts) {
            require(pos + 32 <= messageBytes.size) { "Truncated Solana account keys" }
            keys.add(messageBytes.copyOfRange(pos, pos + 32))
            pos += 32
        }

        require(pos + 32 <= messageBytes.size) { "Truncated Solana blockhash" }
        val blockhash = messageBytes.copyOfRange(pos, pos + 32)
        pos += 32

        val (numIx, afterIxLen) = readShortVec(messageBytes, pos)
        pos = afterIxLen
        val instructions = mutableListOf<CompiledInstruction>()
        repeat(numIx) {
            val progIdx = messageBytes[pos++].toInt() and 0xFF
            val (accCount, afterAccCount) = readShortVec(messageBytes, pos)
            pos = afterAccCount
            val accIndices = List(accCount) { messageBytes[pos++].toInt() and 0xFF }
            val (dataLen, afterDataLen) = readShortVec(messageBytes, pos)
            pos = afterDataLen
            require(pos + dataLen <= messageBytes.size) { "Truncated Solana instruction data" }
            val data = messageBytes.copyOfRange(pos, pos + dataLen)
            pos += dataLen
            instructions.add(CompiledInstruction(progIdx, accIndices, data))
        }
        require(pos == messageBytes.size) { "Trailing bytes after Solana message (${messageBytes.size - pos} extra bytes)" }

        return SolanaMessage(numReqSigs, numRoSigned, numRoUnsigned, keys, blockhash, instructions)
    }

    /**
     * Cold Wallet offline binary Solana transaction inspector: decodes raw message bytes directly
     * without trusting external labels.
     */
    fun inspectMessageForColdVault(messageBytes: ByteArray, vaultSolanaAddress: String): SolanaInspection {
        return inspectMessageForColdVault(messageBytes, mapOf(0 to vaultSolanaAddress))
    }

    /**
     * Cold Wallet offline binary Solana transaction inspector supporting multiple derived SLIP-0010 accounts.
     */
    fun inspectMessageForColdVault(
        messageBytes: ByteArray,
        vaultAccountsByIndex: Map<Int, String>
    ): SolanaInspection {
        val msg = parseMessage(messageBytes)
        require(msg.accountKeys.isNotEmpty()) { "Solana message has no account keys" }
        val feePayer = Base58.encode(msg.accountKeys[0])
        val blockhash = Base58.encode(msg.recentBlockhash)
        val transfers = mutableListOf<InspectedSolanaTransfer>()
        var hasUnknown = false

        for (ix in msg.instructions) {
            val programKey = msg.accountKeys.getOrNull(ix.programIdIndex)
            val isSystemProg = programKey != null && programKey.contentEquals(SYSTEM_PROGRAM_ID_BYTES)
            val isTransfer = isSystemProg &&
                ix.accountIndices.size == 2 &&
                ix.data.size == 12 &&
                HashUtils.readUint32LE(ix.data, 0) == SYSTEM_TRANSFER_INSTRUCTION_INDEX

            if (isTransfer) {
                val fromAddr = Base58.encode(msg.accountKeys[ix.accountIndices[0]])
                val toAddr = Base58.encode(msg.accountKeys[ix.accountIndices[1]])
                val lamports = HashUtils.readUint64LE(ix.data, 4)
                transfers.add(InspectedSolanaTransfer(fromAddr, toAddr, lamports))
            } else {
                hasUnknown = true
            }
        }

        val totalOut = transfers.filter { it.fromAddress == feePayer }.sumOf { it.lamports }
        val netFee = msg.numRequiredSignatures.toLong() * SolanaKeypair.BASE_NETWORK_FEE_LAMPORTS
        val matchedIndex = vaultAccountsByIndex.entries.firstOrNull { it.value == feePayer }?.key

        return SolanaInspection(
            feePayerAddress = feePayer,
            recentBlockhashBase58 = blockhash,
            transfers = transfers,
            hasUnknownProgramInstructions = hasUnknown,
            totalOutflowLamports = totalOut,
            estimatedNetworkFeeLamports = netFee,
            feePayerMatchesVault = matchedIndex != null,
            matchedAccountIndex = matchedIndex
        )
    }

    /**
     * Signs a serialized Solana Message by locating the matching SLIP-0010 account index from seed.
     */
    fun signMessageAutoMatchAccount(
        messageBytes: ByteArray,
        seed: ByteArray,
        preferredIndex: Int? = null,
        maxAccountScan: Int = 25
    ): SignedSolanaTx {
        val msg = parseMessage(messageBytes)
        require(msg.numRequiredSignatures == 1) { "Only single-signer Solana transactions are supported" }
        val targetPubKey = msg.accountKeys[0]
        if (preferredIndex != null) {
            val kp = SolanaKeypair.deriveFromSeed(seed, preferredIndex)
            val matches = kp.publicKey32.contentEquals(targetPubKey)
            kp.wipe()
            if (matches) return signMessageToWireTx(messageBytes, seed, preferredIndex)
        }
        for (idx in 0 until maxAccountScan) {
            val kp = SolanaKeypair.deriveFromSeed(seed, idx)
            val matches = kp.publicKey32.contentEquals(targetPubKey)
            kp.wipe()
            if (matches) return signMessageToWireTx(messageBytes, seed, idx)
        }
        throw IllegalArgumentException("Solana fee payer ${Base58.encode(targetPubKey)} does not match any derived account (0..${maxAccountScan - 1}) in this vault")
    }

    /**
     * Signs a serialized Solana Message with the derived Ed25519 keypair and returns the
     * broadcast-ready wire transaction (base64) + transaction signature ID (base58).
     */
    fun signMessageToWireTx(messageBytes: ByteArray, seed: ByteArray, accountIndex: Int = 0): SignedSolanaTx {
        val msg = parseMessage(messageBytes)
        require(msg.numRequiredSignatures == 1) { "Only single-signer Solana transactions are supported" }
        val keypair = SolanaKeypair.deriveFromSeed(seed, accountIndex)
        return try {
            require(msg.accountKeys[0].contentEquals(keypair.publicKey32)) {
                "Solana message fee payer does not match this wallet's public key (${keypair.addressBase58})"
            }
            val signature = SolanaKeypair.signMessage(messageBytes, keypair.privateSeed32)
            require(SolanaKeypair.verifySignature(messageBytes, signature, keypair.publicKey32)) {
                "Ed25519 signature self-verification failed"
            }
            val wire = assembleSignedWireTx(listOf(signature), messageBytes)
            SignedSolanaTx(
                signatureBase58 = Base58.encode(signature),
                wireBase64 = Base64.getEncoder().encodeToString(wire),
                wireBytes = wire
            )
        } finally {
            keypair.wipe()
        }
    }

    fun assembleSignedWireTx(signatures: List<ByteArray>, messageBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeShortVec(out, signatures.size)
        for (sig in signatures) {
            require(sig.size == 64) { "Solana Ed25519 signature must be 64 bytes" }
            out.write(sig)
        }
        out.write(messageBytes)
        return out.toByteArray()
    }

    /**
     * Parses and cryptographically verifies a complete signed Solana wire transaction before broadcasting.
     */
    fun verifySignedWireTx(wireBytes: ByteArray): Pair<String, SolanaMessage> {
        var pos = 0
        val (sigCount, afterSigCount) = readShortVec(wireBytes, pos)
        pos = afterSigCount
        require(sigCount >= 1) { "Signed Solana tx must contain at least 1 signature" }
        val sigs = List(sigCount) {
            require(pos + 64 <= wireBytes.size) { "Truncated Solana signature bytes" }
            val s = wireBytes.copyOfRange(pos, pos + 64)
            pos += 64
            s
        }
        val msgBytes = wireBytes.copyOfRange(pos, wireBytes.size)
        val msg = parseMessage(msgBytes)
        require(sigs.size == msg.numRequiredSignatures) { "Signature count mismatch with message header" }
        for (i in sigs.indices) {
            require(SolanaKeypair.verifySignature(msgBytes, sigs[i], msg.accountKeys[i])) {
                "Invalid Ed25519 signature at index $i"
            }
        }
        return Base58.encode(sigs[0]) to msg
    }

    // Solana compact-u16 (shortvec) encoding
    fun writeShortVec(out: ByteArrayOutputStream, value: Int) {
        require(value in 0..65535) { "shortvec value out of u16 range: $value" }
        var rem = value
        while (true) {
            var elem = rem and 0x7F
            rem = rem ushr 7
            if (rem == 0) {
                out.write(elem)
                break
            } else {
                elem = elem or 0x80
                out.write(elem)
            }
        }
    }

    fun readShortVec(bytes: ByteArray, startOffset: Int): Pair<Int, Int> {
        var value = 0
        var shift = 0
        var offset = startOffset
        while (true) {
            require(offset < bytes.size) { "Unexpected EOF reading Solana shortvec" }
            val b = bytes[offset++].toInt() and 0xFF
            value = value or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
            require(shift <= 14) { "Invalid Solana shortvec encoding (> 3 bytes)" }
        }
        return value to offset
    }
}
