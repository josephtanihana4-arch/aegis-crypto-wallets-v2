package com.aegis.wallet.core.bitcoin

import com.aegis.wallet.core.crypto.Bip32
import com.aegis.wallet.core.crypto.HashUtils
import com.aegis.wallet.core.crypto.HashUtils.toHex
import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * Real BIP-174 Binary PSBT (Partially Signed Bitcoin Transaction) serializer, parser,
 * offline Cold Wallet inspector & signer, and Hot Wallet finalizer.
 */
object Psbt {
    private val MAGIC = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) // "psbt\xff"

    private const val GLOBAL_UNSIGNED_TX = 0x00
    private const val IN_WITNESS_UTXO = 0x01
    private const val IN_PARTIAL_SIG = 0x02
    private const val IN_SIGHASH_TYPE = 0x03
    private const val IN_BIP32_DERIVATION = 0x06
    private const val IN_FINAL_SCRIPTWITNESS = 0x08
    private const val OUT_BIP32_DERIVATION = 0x02

    data class Bip32Origin(
        val masterFingerprint: ByteArray,
        val path: List<Long>
    )

    data class PsbtInputMap(
        val witnessUtxoValueSats: Long?,
        val witnessUtxoScript: ByteArray?,
        val sighashType: Int? = BitcoinSigner.SIGHASH_ALL,
        val bip32Derivations: Map<String, Bip32Origin> = emptyMap(), // pubkeyHex -> origin
        val partialSigs: Map<String, ByteArray> = emptyMap(),        // pubkeyHex -> DER+hashtype
        val finalScriptWitness: List<ByteArray>? = null
    )

    data class PsbtOutputMap(
        val bip32Derivations: Map<String, Bip32Origin> = emptyMap()
    )

    data class PsbtDocument(
        val unsignedTx: UnsignedBitcoinTx,
        val inputMaps: List<PsbtInputMap>,
        val outputMaps: List<PsbtOutputMap>
    )

    data class InspectedBitcoinOutput(
        val address: String,
        val valueSats: Long,
        val isChangeToSelf: Boolean,
        val scriptType: BitcoinAddress.ScriptType
    )

    data class PsbtInspection(
        val inputCount: Int,
        val totalInputSats: Long,
        val totalOutputSats: Long,
        val minerFeeSats: Long,
        val outputs: List<InspectedBitcoinOutput>,
        val signedInputsCount: Int,
        val allInputsBelongToVault: Boolean
    )

    fun createUnsignedPsbt(tx: UnsignedBitcoinTx): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(MAGIC)

        // Global map
        val legacyUnsigned = BitcoinSigner.serializeUnsignedLegacyTx(tx)
        writeKeyValue(out, byteArrayOf(GLOBAL_UNSIGNED_TX.toByte()), legacyUnsigned)
        out.write(0x00) // end global map

        // Input maps
        for (inp in tx.inputs) {
            val witnessUtxo = ByteArrayOutputStream()
            witnessUtxo.write(HashUtils.uint64LE(inp.valueSats))
            HashUtils.writeCompactSize(witnessUtxo, inp.scriptPubKey.size.toLong())
            witnessUtxo.write(inp.scriptPubKey)
            writeKeyValue(out, byteArrayOf(IN_WITNESS_UTXO.toByte()), witnessUtxo.toByteArray())
            writeKeyValue(out, byteArrayOf(IN_SIGHASH_TYPE.toByte()), HashUtils.uint32LE(BitcoinSigner.SIGHASH_ALL.toLong()))

            val pub = inp.compressedPubKey
            val fp = inp.masterFingerprint
            val path = inp.derivationPath
            if (pub != null && fp != null && path != null) {
                val key = byteArrayOf(IN_BIP32_DERIVATION.toByte()) + pub
                val value = encodeBip32Origin(fp, path)
                writeKeyValue(out, key, value)
            }
            out.write(0x00) // end input map
        }

        // Output maps
        for (outp in tx.outputs) {
            val pub = outp.changePubKey
            val fp = outp.changeMasterFingerprint
            val path = outp.changeDerivationPath
            if (pub != null && fp != null && path != null) {
                val key = byteArrayOf(OUT_BIP32_DERIVATION.toByte()) + pub
                val value = encodeBip32Origin(fp, path)
                writeKeyValue(out, key, value)
            }
            out.write(0x00) // end output map
        }
        return out.toByteArray()
    }

    fun serialize(doc: PsbtDocument): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(MAGIC)

        val legacyUnsigned = BitcoinSigner.serializeUnsignedLegacyTx(doc.unsignedTx)
        writeKeyValue(out, byteArrayOf(GLOBAL_UNSIGNED_TX.toByte()), legacyUnsigned)
        out.write(0x00)

        for (i in doc.inputMaps.indices) {
            val map = doc.inputMaps[i]
            if (map.witnessUtxoValueSats != null && map.witnessUtxoScript != null) {
                val wu = ByteArrayOutputStream()
                wu.write(HashUtils.uint64LE(map.witnessUtxoValueSats))
                HashUtils.writeCompactSize(wu, map.witnessUtxoScript.size.toLong())
                wu.write(map.witnessUtxoScript)
                writeKeyValue(out, byteArrayOf(IN_WITNESS_UTXO.toByte()), wu.toByteArray())
            }
            map.partialSigs.forEach { (pubHex, sig) ->
                val pub = pubHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                writeKeyValue(out, byteArrayOf(IN_PARTIAL_SIG.toByte()) + pub, sig)
            }
            map.sighashType?.let {
                writeKeyValue(out, byteArrayOf(IN_SIGHASH_TYPE.toByte()), HashUtils.uint32LE(it.toLong()))
            }
            map.bip32Derivations.forEach { (pubHex, origin) ->
                val pub = pubHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                writeKeyValue(out, byteArrayOf(IN_BIP32_DERIVATION.toByte()) + pub, encodeBip32Origin(origin.masterFingerprint, origin.path))
            }
            map.finalScriptWitness?.let { stack ->
                val ws = ByteArrayOutputStream()
                HashUtils.writeCompactSize(ws, stack.size.toLong())
                for (item in stack) {
                    HashUtils.writeCompactSize(ws, item.size.toLong())
                    ws.write(item)
                }
                writeKeyValue(out, byteArrayOf(IN_FINAL_SCRIPTWITNESS.toByte()), ws.toByteArray())
            }
            out.write(0x00)
        }

        for (map in doc.outputMaps) {
            map.bip32Derivations.forEach { (pubHex, origin) ->
                val pub = pubHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                writeKeyValue(out, byteArrayOf(OUT_BIP32_DERIVATION.toByte()) + pub, encodeBip32Origin(origin.masterFingerprint, origin.path))
            }
            out.write(0x00)
        }
        return out.toByteArray()
    }

    fun parse(psbtBytes: ByteArray): PsbtDocument {
        require(psbtBytes.size > 5 && psbtBytes.copyOfRange(0, 5).contentEquals(MAGIC)) {
            "Invalid PSBT magic header (expected BIP-174 psbt\\xff)"
        }
        var offset = 5
        var unsignedTxBytes: ByteArray? = null

        // Parse global map
        while (offset < psbtBytes.size) {
            val (keyLen, nextAfterKeyLen) = HashUtils.readCompactSize(psbtBytes, offset)
            offset = nextAfterKeyLen
            if (keyLen == 0L) break
            val key = psbtBytes.copyOfRange(offset, offset + keyLen.toInt())
            offset += keyLen.toInt()
            val (valLen, nextAfterValLen) = HashUtils.readCompactSize(psbtBytes, offset)
            offset = nextAfterValLen
            val value = psbtBytes.copyOfRange(offset, offset + valLen.toInt())
            offset += valLen.toInt()

            if ((key[0].toInt() and 0xFF) == GLOBAL_UNSIGNED_TX && key.size == 1) {
                unsignedTxBytes = value
            }
        }
        val rawTx = unsignedTxBytes ?: throw IllegalArgumentException("PSBT missing GLOBAL_UNSIGNED_TX")
        val parsedTx = parseLegacyUnsignedTx(rawTx)

        // Parse input maps
        val inputMaps = mutableListOf<PsbtInputMap>()
        val enrichedInputs = parsedTx.inputs.toMutableList()
        for (i in parsedTx.inputs.indices) {
            var wuVal: Long? = null
            var wuScript: ByteArray? = null
            var sighash: Int? = null
            val derivations = mutableMapOf<String, Bip32Origin>()
            val partialSigs = mutableMapOf<String, ByteArray>()
            var finalWitness: List<ByteArray>? = null

            while (offset < psbtBytes.size) {
                val (keyLen, nextAfterKeyLen) = HashUtils.readCompactSize(psbtBytes, offset)
                offset = nextAfterKeyLen
                if (keyLen == 0L) break
                val key = psbtBytes.copyOfRange(offset, offset + keyLen.toInt())
                offset += keyLen.toInt()
                val (valLen, nextAfterValLen) = HashUtils.readCompactSize(psbtBytes, offset)
                offset = nextAfterValLen
                val value = psbtBytes.copyOfRange(offset, offset + valLen.toInt())
                offset += valLen.toInt()

                val keyType = key[0].toInt() and 0xFF
                when (keyType) {
                    IN_WITNESS_UTXO -> {
                        wuVal = HashUtils.readUint64LE(value, 0)
                        val (sLen, sPos) = HashUtils.readCompactSize(value, 8)
                        wuScript = value.copyOfRange(sPos, sPos + sLen.toInt())
                    }
                    IN_PARTIAL_SIG -> {
                        val pubHex = key.copyOfRange(1, key.size).toHex()
                        partialSigs[pubHex] = value
                    }
                    IN_SIGHASH_TYPE -> {
                        sighash = HashUtils.readUint32LE(value, 0).toInt()
                    }
                    IN_BIP32_DERIVATION -> {
                        val pubHex = key.copyOfRange(1, key.size).toHex()
                        derivations[pubHex] = decodeBip32Origin(value)
                    }
                    IN_FINAL_SCRIPTWITNESS -> {
                        finalWitness = parseWitnessStack(value)
                    }
                }
            }
            inputMaps.add(PsbtInputMap(wuVal, wuScript, sighash, derivations, partialSigs, finalWitness))
            if (wuVal != null && wuScript != null) {
                val firstOrigin = derivations.entries.firstOrNull()
                enrichedInputs[i] = enrichedInputs[i].copy(
                    valueSats = wuVal,
                    scriptPubKey = wuScript,
                    compressedPubKey = firstOrigin?.key?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray(),
                    masterFingerprint = firstOrigin?.value?.masterFingerprint,
                    derivationPath = firstOrigin?.value?.path
                )
            }
        }

        // Parse output maps
        val outputMaps = mutableListOf<PsbtOutputMap>()
        for (i in parsedTx.outputs.indices) {
            val derivations = mutableMapOf<String, Bip32Origin>()
            while (offset < psbtBytes.size) {
                val (keyLen, nextAfterKeyLen) = HashUtils.readCompactSize(psbtBytes, offset)
                offset = nextAfterKeyLen
                if (keyLen == 0L) break
                val key = psbtBytes.copyOfRange(offset, offset + keyLen.toInt())
                offset += keyLen.toInt()
                val (valLen, nextAfterValLen) = HashUtils.readCompactSize(psbtBytes, offset)
                offset = nextAfterValLen
                val value = psbtBytes.copyOfRange(offset, offset + valLen.toInt())
                offset += valLen.toInt()

                if ((key[0].toInt() and 0xFF) == OUT_BIP32_DERIVATION) {
                    val pubHex = key.copyOfRange(1, key.size).toHex()
                    derivations[pubHex] = decodeBip32Origin(value)
                }
            }
            outputMaps.add(PsbtOutputMap(derivations))
        }

        return PsbtDocument(
            unsignedTx = parsedTx.copy(inputs = enrichedInputs),
            inputMaps = inputMaps,
            outputMaps = outputMaps
        )
    }

    /**
     * Offline Cold Wallet inspection: decodes every output address directly from scriptPubKey
     * and cryptographically verifies whether change outputs belong to this Cold Vault's seed.
     */
    fun inspectForColdVault(
        psbtBytes: ByteArray,
        vaultIdentity: BitcoinAccountIdentity,
        scanAddressLimit: Int = 50
    ): PsbtInspection {
        val doc = parse(psbtBytes)
        val totalIn = doc.inputMaps.sumOf {
            it.witnessUtxoValueSats ?: throw IllegalArgumentException("PSBT input missing WITNESS_UTXO")
        }
        val totalOut = doc.unsignedTx.outputs.sumOf { it.valueSats }
        require(totalIn >= totalOut) { "Invalid PSBT: outputs ($totalOut) exceed inputs ($totalIn)" }

        val knownSelfAddresses = mutableSetOf(vaultIdentity.receiveAddress0, vaultIdentity.changeAddress0)
        // Derive receive & change addresses from account zpub for self/change verification
        for (idx in 0 until scanAddressLimit) {
            knownSelfAddresses.add(BitcoinSigner.deriveWatchOnlyAddress(vaultIdentity.accountZpub, 0, idx).first)
            knownSelfAddresses.add(BitcoinSigner.deriveWatchOnlyAddress(vaultIdentity.accountZpub, 1, idx).first)
        }
        // Also verify any explicitly declared BIP32_DERIVATION path matching our fingerprint
        fun addIfDerivedFromVault(origin: Bip32Origin) {
            if (origin.masterFingerprint.toHex().equals(vaultIdentity.masterFingerprintHex, ignoreCase = true) &&
                origin.path.size == 5
            ) {
                val chain = origin.path[3].toInt()
                val idx = origin.path[4].toInt()
                if ((chain == 0 || chain == 1) && idx >= 0) {
                    knownSelfAddresses.add(BitcoinSigner.deriveWatchOnlyAddress(vaultIdentity.accountZpub, chain, idx).first)
                }
            }
        }
        doc.inputMaps.forEach { map -> map.bip32Derivations.values.forEach(::addIfDerivedFromVault) }
        doc.outputMaps.forEach { map -> map.bip32Derivations.values.forEach(::addIfDerivedFromVault) }

        val inspectedOutputs = doc.unsignedTx.outputs.map { outp ->
            val addr = BitcoinAddress.scriptPubKeyToAddress(outp.scriptPubKey)
                ?: "UnknownScript(${outp.scriptPubKey.toHex()})"
            InspectedBitcoinOutput(
                address = addr,
                valueSats = outp.valueSats,
                isChangeToSelf = addr in knownSelfAddresses,
                scriptType = BitcoinAddress.detectScriptType(outp.scriptPubKey)
            )
        }

        val allBelong = doc.inputMaps.all { map ->
            val script = map.witnessUtxoScript ?: return@all false
            val inputAddr = BitcoinAddress.scriptPubKeyToAddress(script)
            inputAddr != null && inputAddr in knownSelfAddresses
        }

        val signedCount = doc.inputMaps.count { it.partialSigs.isNotEmpty() || it.finalScriptWitness != null }

        return PsbtInspection(
            inputCount = doc.inputMaps.size,
            totalInputSats = totalIn,
            totalOutputSats = totalOut,
            minerFeeSats = totalIn - totalOut,
            outputs = inspectedOutputs,
            signedInputsCount = signedCount,
            allInputsBelongToVault = allBelong
        )
    }

    /**
     * Signs all inputs of a BIP-174 PSBT offline inside the Cold Wallet using the decrypted seed.
     */
    fun signPsbtOffline(psbtBytes: ByteArray, seed: ByteArray): ByteArray {
        val doc = parse(psbtBytes)
        val identity = BitcoinSigner.deriveAccountIdentity(seed)
        val updatedInputs = doc.inputMaps.mapIndexed { idx, inpMap ->
            val utxoVal = inpMap.witnessUtxoValueSats
                ?: throw IllegalArgumentException("Input #$idx missing WITNESS_UTXO")
            val utxoScript = inpMap.witnessUtxoScript
                ?: throw IllegalArgumentException("Input #$idx missing WITNESS_UTXO script")
            val sighashType = inpMap.sighashType ?: BitcoinSigner.SIGHASH_ALL
            require(sighashType == BitcoinSigner.SIGHASH_ALL) {
                "Unsupported sighash type $sighashType (only SIGHASH_ALL permitted)"
            }

            // Determine derivation path from BIP32 metadata, or match against first 50 receive/change indices
            var matchedChain: Int? = null
            var matchedIndex: Int? = null

            val matchingOrigin = inpMap.bip32Derivations.values.firstOrNull { origin ->
                origin.masterFingerprint.toHex().equals(identity.masterFingerprintHex, ignoreCase = true) &&
                    origin.path.size == 5
            }
            if (matchingOrigin != null) {
                matchedChain = matchingOrigin.path[3].toInt()
                matchedIndex = matchingOrigin.path[4].toInt()
            } else {
                outer@ for (chain in 0..1) {
                    for (addrIdx in 0 until 50) {
                        val (_, pub) = BitcoinSigner.deriveWatchOnlyAddress(identity.accountZpub, chain, addrIdx)
                        if (BitcoinAddress.p2wpkhScriptPubKeyFromPubKey(pub).contentEquals(utxoScript)) {
                            matchedChain = chain
                            matchedIndex = addrIdx
                            break@outer
                        }
                    }
                }
            }

            require(matchedChain != null && matchedIndex != null) {
                "Input #$idx does not belong to this Cold Vault's BIP-84 account"
            }

            val derivedKey = BitcoinSigner.deriveBip84Key(seed, matchedChain, matchedIndex)
            try {
                val pubKey = derivedKey.publicKeyCompressed.copyOf()
                val pubKeyHash = HashUtils.hash160(pubKey)
                require(BitcoinAddress.p2wpkhScriptPubKey(pubKeyHash).contentEquals(utxoScript)) {
                    "Input #$idx scriptPubKey mismatch for m/84'/0'/0'/$matchedChain/$matchedIndex"
                }

                // Make sure UnsignedBitcoinTx has UTXO values populated for BIP-143 sighash
                val txForHash = doc.unsignedTx.copy(
                    inputs = doc.unsignedTx.inputs.mapIndexed { i, txIn ->
                        txIn.copy(
                            valueSats = doc.inputMaps[i].witnessUtxoValueSats ?: utxoVal,
                            scriptPubKey = doc.inputMaps[i].witnessUtxoScript ?: utxoScript
                        )
                    }
                )
                val sighash = BitcoinSigner.bip143SighashP2WPKH(txForHash, idx, pubKeyHash, sighashType)
                val sig = BitcoinSigner.signEcdsaDerWithSighash(sighash, derivedKey.privateKey, sighashType)
                require(BitcoinSigner.verifyEcdsaDerWithSighash(sighash, sig, pubKey)) {
                    "Offline ECDSA signature self-check failed for input #$idx"
                }

                val newPartialSigs = inpMap.partialSigs.toMutableMap()
                newPartialSigs[pubKey.toHex()] = sig
                inpMap.copy(
                    partialSigs = newPartialSigs,
                    finalScriptWitness = listOf(sig, pubKey)
                )
            } finally {
                derivedKey.wipe()
            }
        }
        return serialize(doc.copy(inputMaps = updatedInputs))
    }

    /**
     * Finalizes a signed BIP-174 PSBT inside the Hot Wallet into a broadcast-ready raw SegWit tx hex.
     */
    fun finalizeToRawTx(signedPsbtBytes: ByteArray): SignedBitcoinTx {
        val doc = parse(signedPsbtBytes)
        val totalIn = doc.inputMaps.sumOf {
            it.witnessUtxoValueSats ?: throw IllegalArgumentException("Signed PSBT missing WITNESS_UTXO")
        }
        val totalOut = doc.unsignedTx.outputs.sumOf { it.valueSats }
        val witnesses = doc.inputMaps.mapIndexed { idx, map ->
            val stack = map.finalScriptWitness ?: run {
                val entry = map.partialSigs.entries.firstOrNull()
                    ?: throw IllegalArgumentException("Input #$idx is not signed in PSBT")
                val pubBytes = entry.key.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                listOf(entry.value, pubBytes)
            }
            require(stack.size == 2) { "Expected P2WPKH 2-element witness stack for input #$idx" }
            // Verify signature before broadcast!
            val pubKey = stack[1]
            val pubKeyHash = HashUtils.hash160(pubKey)
            val sighash = BitcoinSigner.bip143SighashP2WPKH(doc.unsignedTx, idx, pubKeyHash, BitcoinSigner.SIGHASH_ALL)
            require(BitcoinSigner.verifyEcdsaDerWithSighash(sighash, stack[0], pubKey)) {
                "Invalid ECDSA signature in signed PSBT for input #$idx"
            }
            stack
        }
        return BitcoinSigner.serializeSignedSegWitTx(doc.unsignedTx, witnesses, totalIn - totalOut)
    }

    fun toBase64(psbtBytes: ByteArray): String = Base64.getEncoder().encodeToString(psbtBytes)
    fun fromBase64(psbtB64: String): ByteArray = Base64.getDecoder().decode(psbtB64.trim())

    private fun writeKeyValue(out: ByteArrayOutputStream, key: ByteArray, value: ByteArray) {
        HashUtils.writeCompactSize(out, key.size.toLong())
        out.write(key)
        HashUtils.writeCompactSize(out, value.size.toLong())
        out.write(value)
    }

    private fun encodeBip32Origin(masterFingerprint: ByteArray, path: List<Long>): ByteArray {
        val out = ByteArrayOutputStream(4 + path.size * 4)
        out.write(masterFingerprint)
        for (elem in path) {
            out.write(HashUtils.uint32LE(elem))
        }
        return out.toByteArray()
    }

    private fun decodeBip32Origin(bytes: ByteArray): Bip32Origin {
        require(bytes.size >= 4 && (bytes.size - 4) % 4 == 0) { "Invalid BIP32 derivation origin bytes" }
        val fp = bytes.copyOfRange(0, 4)
        val count = (bytes.size - 4) / 4
        val path = List(count) { i -> HashUtils.readUint32LE(bytes, 4 + i * 4) }
        return Bip32Origin(fp, path)
    }

    private fun parseWitnessStack(bytes: ByteArray): List<ByteArray> {
        var pos = 0
        val (count, next) = HashUtils.readCompactSize(bytes, pos)
        pos = next
        val stack = mutableListOf<ByteArray>()
        repeat(count.toInt()) {
            val (itemLen, itemPos) = HashUtils.readCompactSize(bytes, pos)
            pos = itemPos
            stack.add(bytes.copyOfRange(pos, pos + itemLen.toInt()))
            pos += itemLen.toInt()
        }
        return stack
    }

    private fun parseLegacyUnsignedTx(raw: ByteArray): UnsignedBitcoinTx {
        var pos = 0
        val version = HashUtils.readUint32LE(raw, pos).toInt()
        pos += 4
        val (inCount, afterInCount) = HashUtils.readCompactSize(raw, pos)
        pos = afterInCount
        val inputs = mutableListOf<BitcoinTxInput>()
        repeat(inCount.toInt()) {
            val txidLE = raw.copyOfRange(pos, pos + 32)
            pos += 32
            val vout = HashUtils.readUint32LE(raw, pos).toInt()
            pos += 4
            val (scriptLen, afterScriptLen) = HashUtils.readCompactSize(raw, pos)
            pos = afterScriptLen + scriptLen.toInt()
            val seq = HashUtils.readUint32LE(raw, pos)
            pos += 4
            inputs.add(
                BitcoinTxInput(
                    txidHex = BitcoinSigner.littleEndianToTxid(txidLE),
                    vout = vout,
                    sequence = seq,
                    valueSats = 0L,
                    scriptPubKey = ByteArray(0)
                )
            )
        }
        val (outCount, afterOutCount) = HashUtils.readCompactSize(raw, pos)
        pos = afterOutCount
        val outputs = mutableListOf<BitcoinTxOutput>()
        repeat(outCount.toInt()) {
            val value = HashUtils.readUint64LE(raw, pos)
            pos += 8
            val (scriptLen, afterScriptLen) = HashUtils.readCompactSize(raw, pos)
            pos = afterScriptLen
            val script = raw.copyOfRange(pos, pos + scriptLen.toInt())
            pos += scriptLen.toInt()
            outputs.add(BitcoinTxOutput(valueSats = value, scriptPubKey = script))
        }
        val lockTime = HashUtils.readUint32LE(raw, pos)
        return UnsignedBitcoinTx(version = version, inputs = inputs, outputs = outputs, lockTime = lockTime)
    }
}
