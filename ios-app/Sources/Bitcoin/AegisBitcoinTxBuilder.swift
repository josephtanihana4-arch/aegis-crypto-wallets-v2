import Foundation

/// Full Bitcoin SegWit v0 (P2WPKH) Transaction Builder, UTXO Coin Selector,
/// BIP-143 Sighash Calculator, RFC 6979 ECDSA Signer, and Wire Serializer across iPhone, iPad, and Mac.
public enum AegisBitcoinTxBuilder {

    public enum TxError: Error, LocalizedError {
        case invalidTxId(String)
        case noUtxosAvailable
        case dustAmount(UInt64, UInt64)
        case insufficientFunds(available: UInt64, required: UInt64)
        case invalidPrivateKey
        case signingFailed(Int)
        case malformedBinaryData

        public var errorDescription: String? {
            switch self {
            case .invalidTxId(let id): return "Invalid 32-byte Bitcoin TXID '\(id)'."
            case .noUtxosAvailable: return "No spendable confirmed UTXOs available."
            case .dustAmount(let amt, let minDust): return "Amount \(amt) sats is below dust limit (\(minDust) sats)."
            case .insufficientFunds(let avail, let req): return "Insufficient BTC balance: available \(avail) sats, required \(req) sats (including network fee)."
            case .invalidPrivateKey: return "Invalid 32-byte secp256k1 private key."
            case .signingFailed(let i): return "ECDSA signing failed for input #\(i)."
            case .malformedBinaryData: return "Malformed Bitcoin transaction binary bytes."
            }
        }
    }

    public struct Utxo: Codable, Equatable, Identifiable {
        public let txid: String
        public let vout: UInt32
        public let valueSatoshis: UInt64
        public let scriptPubKeyHex: String
        public let confirmed: Bool

        public var id: String { "\(txid):\(vout)" }

        public init(txid: String, vout: UInt32, valueSatoshis: UInt64, scriptPubKeyHex: String, confirmed: Bool = true) {
            self.txid = txid
            self.vout = vout
            self.valueSatoshis = valueSatoshis
            self.scriptPubKeyHex = scriptPubKeyHex
            self.confirmed = confirmed
        }
    }

    public struct TxInput: Equatable {
        public let txidLittleEndian: Data // 32 bytes internal byte order
        public let vout: UInt32
        public var scriptSig: Data
        public let sequence: UInt32
        public var witnessStack: [Data]

        public init(txidHex: String, vout: UInt32, scriptSig: Data = Data(), sequence: UInt32 = 0xFFFFFFFD, witnessStack: [Data] = []) throws {
            guard let raw = AegisHashUtils.hexDecode(txidHex), raw.count == 32 else {
                throw TxError.invalidTxId(txidHex)
            }
            self.txidLittleEndian = Data(raw.reversed())
            self.vout = vout
            self.scriptSig = scriptSig
            self.sequence = sequence
            self.witnessStack = witnessStack
        }

        public init(txidLittleEndian: Data, vout: UInt32, scriptSig: Data = Data(), sequence: UInt32 = 0xFFFFFFFD, witnessStack: [Data] = []) {
            self.txidLittleEndian = txidLittleEndian
            self.vout = vout
            self.scriptSig = scriptSig
            self.sequence = sequence
            self.witnessStack = witnessStack
        }

        public var txidHex: String {
            Data(txidLittleEndian.reversed()).aegisHex
        }
    }

    public struct TxOutput: Equatable {
        public let valueSatoshis: UInt64
        public let scriptPubKey: Data

        public init(valueSatoshis: UInt64, scriptPubKey: Data) {
            self.valueSatoshis = valueSatoshis
            self.scriptPubKey = scriptPubKey
        }
    }

    public struct Transaction: Equatable {
        public let version: UInt32
        public var inputs: [TxInput]
        public var outputs: [TxOutput]
        public let lockTime: UInt32

        public init(version: UInt32 = 2, inputs: [TxInput], outputs: [TxOutput], lockTime: UInt32 = 0) {
            self.version = version
            self.inputs = inputs
            self.outputs = outputs
            self.lockTime = lockTime
        }

        public var hasWitness: Bool {
            inputs.contains { !$0.witnessStack.isEmpty }
        }

        /// Legacy (non-witness) serialization used for computing canonical TXID.
        public func serializeLegacy() -> Data {
            var data = Data()
            data.appendLE(version)
            data.append(encodeVarInt(UInt64(inputs.count)))
            for inp in inputs {
                data.append(inp.txidLittleEndian)
                data.appendLE(inp.vout)
                data.append(encodeVarInt(UInt64(inp.scriptSig.count)))
                data.append(inp.scriptSig)
                data.appendLE(inp.sequence)
            }
            data.append(encodeVarInt(UInt64(outputs.count)))
            for out in outputs {
                data.appendLE(out.valueSatoshis)
                data.append(encodeVarInt(UInt64(out.scriptPubKey.count)))
                data.append(out.scriptPubKey)
            }
            data.appendLE(lockTime)
            return data
        }

        /// BIP-144 SegWit wire serialization ready for broadcast to Bitcoin Mainnet nodes.
        public func serializeSegWit() -> Data {
            guard hasWitness else { return serializeLegacy() }
            var data = Data()
            data.appendLE(version)
            data.append(0x00) // marker
            data.append(0x01) // flag
            data.append(encodeVarInt(UInt64(inputs.count)))
            for inp in inputs {
                data.append(inp.txidLittleEndian)
                data.appendLE(inp.vout)
                data.append(encodeVarInt(UInt64(inp.scriptSig.count)))
                data.append(inp.scriptSig)
                data.appendLE(inp.sequence)
            }
            data.append(encodeVarInt(UInt64(outputs.count)))
            for out in outputs {
                data.appendLE(out.valueSatoshis)
                data.append(encodeVarInt(UInt64(out.scriptPubKey.count)))
                data.append(out.scriptPubKey)
            }
            for inp in inputs {
                data.append(encodeVarInt(UInt64(inp.witnessStack.count)))
                for item in inp.witnessStack {
                    data.append(encodeVarInt(UInt64(item.count)))
                    data.append(item)
                }
            }
            data.appendLE(lockTime)
            return data
        }

        public var txidHex: String {
            Data(AegisHashUtils.doubleSha256(serializeLegacy()).reversed()).aegisHex
        }

        public var wtxidHex: String {
            Data(AegisHashUtils.doubleSha256(serializeSegWit()).reversed()).aegisHex
        }

        public var weightUnits: Int {
            let baseSize = serializeLegacy().count
            let totalSize = serializeSegWit().count
            return baseSize * 3 + totalSize
        }

        public var virtualSize: Int {
            (weightUnits + 3) / 4
        }
    }

    public struct BuiltTransactionPlan {
        public let transaction: Transaction
        public let selectedUtxos: [Utxo]
        public let recipientAmountSatoshis: UInt64
        public let changeSatoshis: UInt64
        public let feeSatoshis: UInt64
        public let estimatedVSize: Int
        public let feeRateSatPerVByte: Double
    }

    // MARK: - CompactSize VarInt Codec

    public static func encodeVarInt(_ value: UInt64) -> Data {
        var data = Data()
        if value < 0xFD {
            data.append(UInt8(value))
        } else if value <= 0xFFFF {
            data.append(0xFD)
            data.appendLE(UInt16(value))
        } else if value <= 0xFFFFFFFF {
            data.append(0xFE)
            data.appendLE(UInt32(value))
        } else {
            data.append(0xFF)
            data.appendLE(value)
        }
        return data
    }

    public static func decodeVarInt(_ data: Data, offset: inout Int) throws -> UInt64 {
        guard offset < data.count else { throw TxError.malformedBinaryData }
        let first = data[offset]
        offset += 1
        if first < 0xFD { return UInt64(first) }
        if first == 0xFD {
            guard offset + 2 <= data.count else { throw TxError.malformedBinaryData }
            let v = UInt64(data[offset]) | (UInt64(data[offset + 1]) << 8)
            offset += 2
            return v
        }
        if first == 0xFE {
            guard offset + 4 <= data.count else { throw TxError.malformedBinaryData }
            var v: UInt64 = 0
            for i in 0..<4 { v |= UInt64(data[offset + i]) << (i * 8) }
            offset += 4
            return v
        }
        guard offset + 8 <= data.count else { throw TxError.malformedBinaryData }
        var v: UInt64 = 0
        for i in 0..<8 { v |= UInt64(data[offset + i]) << (i * 8) }
        offset += 8
        return v
    }

    // MARK: - SegWit v0 VSize Estimator & UTXO Coin Selector

    /// Estimates virtual bytes for a P2WPKH transaction (10.5 header + 68/input + outputs).
    public static func estimateP2WPKHVSize(inputCount: Int, outputTypes: [AegisBitcoinAddress.ScriptType]) -> Int {
        let outputsBytes = outputTypes.reduce(0) { $0 + $1.outputVBytes }
        return 11 + (inputCount * 68) + outputsBytes
    }

    public static func buildUnsignedP2WPKHTransaction(
        utxos: [Utxo],
        recipientAddress: String,
        amountSatoshis: UInt64,
        changeAddress: String,
        feeRateSatPerVByte: Double,
        enableRBF: Bool = true
    ) throws -> BuiltTransactionPlan {
        guard !utxos.isEmpty else { throw TxError.noUtxosAvailable }
        let recipientParsed = try AegisBitcoinAddress.parse(recipientAddress)
        let changeParsed = try AegisBitcoinAddress.parse(changeAddress)
        guard amountSatoshis >= recipientParsed.scriptType.dustLimitSatoshis else {
            throw TxError.dustAmount(amountSatoshis, recipientParsed.scriptType.dustLimitSatoshis)
        }

        let sorted = utxos.sorted { $0.valueSatoshis > $1.valueSatoshis }
        let effectiveRate = max(1.0, feeRateSatPerVByte)

        var selected: [Utxo] = []
        var totalIn: UInt64 = 0
        var finalFee: UInt64 = 0
        var changeAmt: UInt64 = 0
        var estVSize = 0

        for u in sorted {
            selected.append(u)
            totalIn += u.valueSatoshis

            let vsizeWithChange = estimateP2WPKHVSize(
                inputCount: selected.count,
                outputTypes: [recipientParsed.scriptType, changeParsed.scriptType]
            )
            let feeWithChange = UInt64(ceil(Double(vsizeWithChange) * effectiveRate))
            if totalIn >= amountSatoshis + feeWithChange {
                let rem = totalIn - amountSatoshis - feeWithChange
                if rem >= changeParsed.scriptType.dustLimitSatoshis {
                    changeAmt = rem
                    finalFee = feeWithChange
                    estVSize = vsizeWithChange
                    break
                } else {
                    // Absorb sub-dust remainder into miner fee (no change output)
                    let vsizeNoChange = estimateP2WPKHVSize(inputCount: selected.count, outputTypes: [recipientParsed.scriptType])
                    finalFee = totalIn - amountSatoshis
                    changeAmt = 0
                    estVSize = vsizeNoChange
                    break
                }
            }

            let vsizeNoChange = estimateP2WPKHVSize(inputCount: selected.count, outputTypes: [recipientParsed.scriptType])
            let feeNoChange = UInt64(ceil(Double(vsizeNoChange) * effectiveRate))
            if totalIn >= amountSatoshis + feeNoChange {
                finalFee = totalIn - amountSatoshis
                changeAmt = 0
                estVSize = vsizeNoChange
                break
            }
        }

        let neededAtLeast = amountSatoshis + UInt64(ceil(Double(estimateP2WPKHVSize(inputCount: max(1, selected.count), outputTypes: [recipientParsed.scriptType])) * effectiveRate))
        guard finalFee > 0 && totalIn >= amountSatoshis + finalFee else {
            throw TxError.insufficientFunds(available: totalIn, required: neededAtLeast)
        }

        let seq: UInt32 = enableRBF ? 0xFFFFFFFD : 0xFFFFFFFF
        let inputs = try selected.map { try TxInput(txidHex: $0.txid, vout: $0.vout, sequence: seq) }
        var outputs = [TxOutput(valueSatoshis: amountSatoshis, scriptPubKey: recipientParsed.scriptPubKey)]
        if changeAmt > 0 {
            outputs.append(TxOutput(valueSatoshis: changeAmt, scriptPubKey: changeParsed.scriptPubKey))
        }

        let tx = Transaction(version: 2, inputs: inputs, outputs: outputs, lockTime: 0)
        return BuiltTransactionPlan(
            transaction: tx,
            selectedUtxos: selected,
            recipientAmountSatoshis: amountSatoshis,
            changeSatoshis: changeAmt,
            feeSatoshis: finalFee,
            estimatedVSize: estVSize,
            feeRateSatPerVByte: Double(finalFee) / Double(max(1, estVSize))
        )
    }

    // MARK: - BIP-143 SegWit v0 Sighash & Signing

    public static func bip143SighashP2WPKH(
        transaction: Transaction,
        inputIndex: Int,
        pubKeyHash20: Data,
        inputValueSatoshis: UInt64,
        sighashType: UInt32 = 0x01
    ) -> Data {
        var prevouts = Data()
        var sequences = Data()
        for inp in transaction.inputs {
            prevouts.append(inp.txidLittleEndian)
            prevouts.appendLE(inp.vout)
            sequences.appendLE(inp.sequence)
        }
        let hashPrevouts = AegisHashUtils.doubleSha256(prevouts)
        let hashSequence = AegisHashUtils.doubleSha256(sequences)

        var outs = Data()
        for out in transaction.outputs {
            outs.appendLE(out.valueSatoshis)
            outs.append(encodeVarInt(UInt64(out.scriptPubKey.count)))
            outs.append(out.scriptPubKey)
        }
        let hashOutputs = AegisHashUtils.doubleSha256(outs)

        let target = transaction.inputs[inputIndex]
        // P2WPKH scriptCode: 0x19 76 a9 14 <20-byte-hash160> 88 ac
        var scriptCode = Data([0x19, 0x76, 0xA9, 0x14])
        scriptCode.append(pubKeyHash20)
        scriptCode.append(contentsOf: [0x88, 0xAC])

        var preimage = Data()
        preimage.appendLE(transaction.version)
        preimage.append(hashPrevouts)
        preimage.append(hashSequence)
        preimage.append(target.txidLittleEndian)
        preimage.appendLE(target.vout)
        preimage.append(scriptCode)
        preimage.appendLE(inputValueSatoshis)
        preimage.appendLE(target.sequence)
        preimage.append(hashOutputs)
        preimage.appendLE(transaction.lockTime)
        preimage.appendLE(sighashType)
        return AegisHashUtils.doubleSha256(preimage)
    }

    /// Signs every P2WPKH input in-place with RFC 6979 low-S ECDSA and attaches BIP-144 witness stacks.
    public static func signP2WPKHTransaction(
        plan: BuiltTransactionPlan,
        privateKey32: Data
    ) throws -> Transaction {
        guard let pubKey33 = AegisSecp256k1.deriveCompressedPublicKey(privateKey: privateKey32) else {
            throw TxError.invalidPrivateKey
        }
        let pubKeyHash20 = AegisHashUtils.hash160(pubKey33)
        var signedTx = plan.transaction

        for idx in 0..<signedTx.inputs.count {
            let utxoValue = plan.selectedUtxos[idx].valueSatoshis
            let sighash = bip143SighashP2WPKH(
                transaction: signedTx,
                inputIndex: idx,
                pubKeyHash20: pubKeyHash20,
                inputValueSatoshis: utxoValue,
                sighashType: 0x01
            )
            guard let sig = AegisSecp256k1.signECDSA(messageHash32: sighash, privateKey32: privateKey32) else {
                throw TxError.signingFailed(idx)
            }
            var derPlusHashType = sig.derEncoded
            derPlusHashType.append(0x01) // SIGHASH_ALL
            signedTx.inputs[idx].witnessStack = [derPlusHashType, pubKey33]
        }
        return signedTx
    }
}
