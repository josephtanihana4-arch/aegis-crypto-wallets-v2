import Foundation

/// Full BIP-174 Partially Signed Bitcoin Transaction (PSBT v0) codec for Hot ↔ Cold Vault air-gapped workflows.
/// Supports binary/base64 encoding & decoding, offline Cold Vault inspection, P2WPKH signing, and finalization.
public enum AegisPsbt {

    public static let magicBytes = Data([0x70, 0x73, 0x62, 0x74, 0xFF]) // "psbt" + 0xff

    public enum PsbtError: Error, LocalizedError {
        case invalidBase64
        case invalidMagicHeader
        case truncatedData
        case missingUnsignedTransaction
        case inputCountMismatch
        case missingWitnessUtxo(Int)
        case missingSignature(Int)
        case invalidKeyOrValue

        public var errorDescription: String? {
            switch self {
            case .invalidBase64: return "Invalid Base64 PSBT string."
            case .invalidMagicHeader: return "Invalid PSBT magic header (expected 70736274ff)."
            case .truncatedData: return "PSBT payload truncated or malformed."
            case .missingUnsignedTransaction: return "PSBT global map is missing unsigned transaction (0x00)."
            case .inputCountMismatch: return "PSBT input map count does not match unsigned transaction inputs."
            case .missingWitnessUtxo(let i): return "PSBT input #\(i) missing witness UTXO."
            case .missingSignature(let i): return "PSBT input #\(i) has no partial or final signature."
            case .invalidKeyOrValue: return "Invalid PSBT key/value structure."
            }
        }
    }

    public struct PsbtInput: Equatable {
        public var witnessUtxoAmount: UInt64?
        public var witnessUtxoScriptPubKey: Data?
        public var partialSignatures: [Data: Data] = [:] // pubkey33 -> derSig + sighashType
        public var sighashType: UInt32?
        public var finalScriptWitness: [Data]?
        public var unknownFields: [Data: Data] = [:]

        public init(witnessUtxoAmount: UInt64? = nil, witnessUtxoScriptPubKey: Data? = nil) {
            self.witnessUtxoAmount = witnessUtxoAmount
            self.witnessUtxoScriptPubKey = witnessUtxoScriptPubKey
        }
    }

    public struct PsbtOutput: Equatable {
        public var unknownFields: [Data: Data] = [:]
        public init() {}
    }

    public struct PsbtDocument: Equatable {
        public var unsignedTx: AegisBitcoinTxBuilder.Transaction
        public var inputs: [PsbtInput]
        public var outputs: [PsbtOutput]
        public var globalUnknown: [Data: Data] = [:]

        public var totalInputSatoshis: UInt64 {
            inputs.reduce(0) { $0 + ($1.witnessUtxoAmount ?? 0) }
        }

        public var totalOutputSatoshis: UInt64 {
            unsignedTx.outputs.reduce(0) { $0 + $1.valueSatoshis }
        }

        public var feeSatoshis: UInt64 {
            totalInputSatoshis >= totalOutputSatoshis ? (totalInputSatoshis - totalOutputSatoshis) : 0
        }

        public var isFullySigned: Bool {
            !inputs.isEmpty && inputs.allSatisfy { !$0.partialSignatures.isEmpty || ($0.finalScriptWitness != nil) }
        }
    }

    public struct RecipientOutput: Equatable {
        public let address: String
        public let satoshis: UInt64

        public init(address: String, satoshis: UInt64) {
            self.address = address
            self.satoshis = satoshis
        }
    }

    public struct InspectionSummary: Equatable {
        public let txidPreview: String
        public let inputCount: Int
        public let outputCount: Int
        public let totalInputSatoshis: UInt64
        public let totalOutputSatoshis: UInt64
        public let feeSatoshis: UInt64
        public let recipients: [RecipientOutput]
        public let signedInputCount: Int
    }

    // MARK: - Create PSBT from Built Plan

    public static func createFromPlan(_ plan: AegisBitcoinTxBuilder.BuiltTransactionPlan) throws -> PsbtDocument {
        var psbtInputs: [PsbtInput] = []
        for utxo in plan.selectedUtxos {
            let script = AegisHashUtils.hexDecode(utxo.scriptPubKeyHex) ?? Data()
            psbtInputs.append(PsbtInput(witnessUtxoAmount: utxo.valueSatoshis, witnessUtxoScriptPubKey: script))
        }
        let psbtOutputs = plan.transaction.outputs.map { _ in PsbtOutput() }
        return PsbtDocument(unsignedTx: plan.transaction, inputs: psbtInputs, outputs: psbtOutputs)
    }

    // MARK: - Inspect PSBT Offline (Cold Vault Verification)

    public static func inspect(_ doc: PsbtDocument, network: AegisBitcoinAddress.Network = .mainnet) -> InspectionSummary {
        let recipients: [RecipientOutput] = doc.unsignedTx.outputs.map { out in
            let addr = AegisBitcoinAddress.decodeScriptPubKey(out.scriptPubKey, network: network) ?? "script:\(out.scriptPubKey.aegisHex)"
            return RecipientOutput(address: addr, satoshis: out.valueSatoshis)
        }
        let signedCount = doc.inputs.filter { !$0.partialSignatures.isEmpty || $0.finalScriptWitness != nil }.count
        return InspectionSummary(
            txidPreview: doc.unsignedTx.txidHex,
            inputCount: doc.inputs.count,
            outputCount: doc.outputs.count,
            totalInputSatoshis: doc.totalInputSatoshis,
            totalOutputSatoshis: doc.totalOutputSatoshis,
            feeSatoshis: doc.feeSatoshis,
            recipients: recipients,
            signedInputCount: signedCount
        )
    }

    // MARK: - Sign PSBT Offline with Private Key (Cold Vault)

    public static func signP2WPKH(_ doc: PsbtDocument, privateKey32: Data) throws -> PsbtDocument {
        guard let pubKey33 = AegisSecp256k1.deriveCompressedPublicKey(privateKey: privateKey32) else {
            throw AegisBitcoinTxBuilder.TxError.invalidPrivateKey
        }
        let pubKeyHash20 = AegisHashUtils.hash160(pubKey33)
        var updated = doc

        for idx in 0..<updated.inputs.count {
            guard let amount = updated.inputs[idx].witnessUtxoAmount else {
                throw PsbtError.missingWitnessUtxo(idx)
            }
            let sighashType = updated.inputs[idx].sighashType ?? 0x01
            let sighash = AegisBitcoinTxBuilder.bip143SighashP2WPKH(
                transaction: updated.unsignedTx,
                inputIndex: idx,
                pubKeyHash20: pubKeyHash20,
                inputValueSatoshis: amount,
                sighashType: sighashType
            )
            guard let sig = AegisSecp256k1.signECDSA(messageHash32: sighash, privateKey32: privateKey32) else {
                throw AegisBitcoinTxBuilder.TxError.signingFailed(idx)
            }
            var sigWithType = sig.derEncoded
            sigWithType.append(UInt8(sighashType & 0xFF))
            updated.inputs[idx].partialSignatures[pubKey33] = sigWithType
        }
        return updated
    }

    // MARK: - Finalize Signed PSBT -> Broadcast-Ready SegWit Transaction

    public static func finalizeAndExtract(_ doc: PsbtDocument) throws -> AegisBitcoinTxBuilder.Transaction {
        var tx = doc.unsignedTx
        guard tx.inputs.count == doc.inputs.count else { throw PsbtError.inputCountMismatch }

        for idx in 0..<doc.inputs.count {
            let pIn = doc.inputs[idx]
            if let finalWit = pIn.finalScriptWitness, !finalWit.isEmpty {
                tx.inputs[idx].witnessStack = finalWit
            } else if let (pubKey, sig) = pIn.partialSignatures.first {
                tx.inputs[idx].witnessStack = [sig, pubKey]
            } else {
                throw PsbtError.missingSignature(idx)
            }
        }
        return tx
    }

    // MARK: - BIP-174 Binary & Base64 Serialization

    private static func writeKeyValue(into out: inout Data, key: Data, value: Data) {
        out.append(AegisBitcoinTxBuilder.encodeVarInt(UInt64(key.count)))
        out.append(key)
        out.append(AegisBitcoinTxBuilder.encodeVarInt(UInt64(value.count)))
        out.append(value)
    }

    public static func serialize(_ doc: PsbtDocument) -> Data {
        var out = Data()
        out.append(magicBytes)

        // Global map: 0x00 = unsigned legacy tx
        writeKeyValue(into: &out, key: Data([0x00]), value: doc.unsignedTx.serializeLegacy())
        for (k, v) in doc.globalUnknown.sorted(by: { $0.key.aegisHex < $1.key.aegisHex }) {
            writeKeyValue(into: &out, key: k, value: v)
        }
        out.append(0x00) // global separator

        // Input maps
        for inp in doc.inputs {
            if let amt = inp.witnessUtxoAmount, let script = inp.witnessUtxoScriptPubKey {
                var val = Data()
                val.appendLE(amt)
                val.append(AegisBitcoinTxBuilder.encodeVarInt(UInt64(script.count)))
                val.append(script)
                writeKeyValue(into: &out, key: Data([0x01]), value: val) // PSBT_IN_WITNESS_UTXO
            }
            for (pub, sig) in inp.partialSignatures.sorted(by: { $0.key.aegisHex < $1.key.aegisHex }) {
                var key = Data([0x02]) // PSBT_IN_PARTIAL_SIG
                key.append(pub)
                writeKeyValue(into: &out, key: key, value: sig)
            }
            if let st = inp.sighashType {
                var val = Data()
                val.appendLE(st)
                writeKeyValue(into: &out, key: Data([0x03]), value: val) // PSBT_IN_SIGHASH_TYPE
            }
            if let wit = inp.finalScriptWitness {
                var val = Data()
                val.append(AegisBitcoinTxBuilder.encodeVarInt(UInt64(wit.count)))
                for item in wit {
                    val.append(AegisBitcoinTxBuilder.encodeVarInt(UInt64(item.count)))
                    val.append(item)
                }
                writeKeyValue(into: &out, key: Data([0x08]), value: val) // PSBT_IN_FINAL_SCRIPTWITNESS
            }
            for (k, v) in inp.unknownFields.sorted(by: { $0.key.aegisHex < $1.key.aegisHex }) {
                writeKeyValue(into: &out, key: k, value: v)
            }
            out.append(0x00)
        }

        // Output maps
        for o in doc.outputs {
            for (k, v) in o.unknownFields.sorted(by: { $0.key.aegisHex < $1.key.aegisHex }) {
                writeKeyValue(into: &out, key: k, value: v)
            }
            out.append(0x00)
        }
        return out
    }

    public static func encodeBase64(_ doc: PsbtDocument) -> String {
        serialize(doc).base64EncodedString()
    }

    public static func decodeBase64(_ base64: String) throws -> PsbtDocument {
        let cleaned = base64.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let data = Data(base64Encoded: cleaned) else {
            throw PsbtError.invalidBase64
        }
        return try deserialize(data)
    }

    public static func deserialize(_ data: Data) throws -> PsbtDocument {
        guard data.count >= 5 && data.prefix(5) == magicBytes else {
            throw PsbtError.invalidMagicHeader
        }
        var offset = 5

        func readMap() throws -> [(Data, Data)] {
            var entries: [(Data, Data)] = []
            while offset < data.count {
                let keyLen = Int(try AegisBitcoinTxBuilder.decodeVarInt(data, offset: &offset))
                if keyLen == 0 { break }
                guard offset + keyLen <= data.count else { throw PsbtError.truncatedData }
                let key = Data(data[offset..<(offset + keyLen)])
                offset += keyLen

                let valLen = Int(try AegisBitcoinTxBuilder.decodeVarInt(data, offset: &offset))
                guard offset + valLen <= data.count else { throw PsbtError.truncatedData }
                let val = Data(data[offset..<(offset + valLen)])
                offset += valLen
                entries.append((key, val))
            }
            return entries
        }

        let globalEntries = try readMap()
        var unsignedTxData: Data?
        var globalUnknown: [Data: Data] = [:]
        for (k, v) in globalEntries {
            if k == Data([0x00]) {
                unsignedTxData = v
            } else {
                globalUnknown[k] = v
            }
        }
        guard let txBytes = unsignedTxData else {
            throw PsbtError.missingUnsignedTransaction
        }
        let unsignedTx = try parseLegacyTransaction(txBytes)

        var psbtInputs: [PsbtInput] = []
        for _ in 0..<unsignedTx.inputs.count {
            let entries = try readMap()
            var pIn = PsbtInput()
            for (k, v) in entries {
                guard let keyType = k.first else { continue }
                switch keyType {
                case 0x01: // WITNESS_UTXO
                    guard v.count >= 9 else { throw PsbtError.truncatedData }
                    var amt: UInt64 = 0
                    for i in 0..<8 { amt |= UInt64(v[i]) << (i * 8) }
                    var vOff = 8
                    let sLen = Int(try AegisBitcoinTxBuilder.decodeVarInt(v, offset: &vOff))
                    guard vOff + sLen <= v.count else { throw PsbtError.truncatedData }
                    pIn.witnessUtxoAmount = amt
                    pIn.witnessUtxoScriptPubKey = Data(v[vOff..<(vOff + sLen)])
                case 0x02: // PARTIAL_SIG
                    if k.count > 1 {
                        pIn.partialSignatures[Data(k.dropFirst())] = v
                    }
                case 0x03: // SIGHASH_TYPE
                    if v.count == 4 {
                        let st = UInt32(v[0]) | (UInt32(v[1]) << 8) | (UInt32(v[2]) << 16) | (UInt32(v[3]) << 24)
                        pIn.sighashType = st
                    }
                case 0x08: // FINAL_SCRIPTWITNESS
                    var wOff = 0
                    let itemCount = Int(try AegisBitcoinTxBuilder.decodeVarInt(v, offset: &wOff))
                    var stack: [Data] = []
                    for _ in 0..<itemCount {
                        let iLen = Int(try AegisBitcoinTxBuilder.decodeVarInt(v, offset: &wOff))
                        guard wOff + iLen <= v.count else { throw PsbtError.truncatedData }
                        stack.append(Data(v[wOff..<(wOff + iLen)]))
                        wOff += iLen
                    }
                    pIn.finalScriptWitness = stack
                default:
                    pIn.unknownFields[k] = v
                }
            }
            psbtInputs.append(pIn)
        }

        var psbtOutputs: [PsbtOutput] = []
        for _ in 0..<unsignedTx.outputs.count {
            let entries = try readMap()
            var pOut = PsbtOutput()
            for (k, v) in entries { pOut.unknownFields[k] = v }
            psbtOutputs.append(pOut)
        }

        return PsbtDocument(unsignedTx: unsignedTx, inputs: psbtInputs, outputs: psbtOutputs, globalUnknown: globalUnknown)
    }

    private static func parseLegacyTransaction(_ data: Data) throws -> AegisBitcoinTxBuilder.Transaction {
        var off = 0
        func readU32() throws -> UInt32 {
            guard off + 4 <= data.count else { throw PsbtError.truncatedData }
            let v = UInt32(data[off]) | (UInt32(data[off + 1]) << 8) | (UInt32(data[off + 2]) << 16) | (UInt32(data[off + 3]) << 24)
            off += 4
            return v
        }
        func readU64() throws -> UInt64 {
            guard off + 8 <= data.count else { throw PsbtError.truncatedData }
            var v: UInt64 = 0
            for i in 0..<8 { v |= UInt64(data[off + i]) << (i * 8) }
            off += 8
            return v
        }

        let version = try readU32()
        let inCount = Int(try AegisBitcoinTxBuilder.decodeVarInt(data, offset: &off))
        var inputs: [AegisBitcoinTxBuilder.TxInput] = []
        for _ in 0..<inCount {
            guard off + 32 <= data.count else { throw PsbtError.truncatedData }
            let txidLE = Data(data[off..<(off + 32)])
            off += 32
            let vout = try readU32()
            let sLen = Int(try AegisBitcoinTxBuilder.decodeVarInt(data, offset: &off))
            guard off + sLen <= data.count else { throw PsbtError.truncatedData }
            let scriptSig = Data(data[off..<(off + sLen)])
            off += sLen
            let seq = try readU32()
            inputs.append(AegisBitcoinTxBuilder.TxInput(txidLittleEndian: txidLE, vout: vout, scriptSig: scriptSig, sequence: seq))
        }

        let outCount = Int(try AegisBitcoinTxBuilder.decodeVarInt(data, offset: &off))
        var outputs: [AegisBitcoinTxBuilder.TxOutput] = []
        for _ in 0..<outCount {
            let value = try readU64()
            let sLen = Int(try AegisBitcoinTxBuilder.decodeVarInt(data, offset: &off))
            guard off + sLen <= data.count else { throw PsbtError.truncatedData }
            let spk = Data(data[off..<(off + sLen)])
            off += sLen
            outputs.append(AegisBitcoinTxBuilder.TxOutput(valueSatoshis: value, scriptPubKey: spk))
        }
        let lockTime = try readU32()
        return AegisBitcoinTxBuilder.Transaction(version: version, inputs: inputs, outputs: outputs, lockTime: lockTime)
    }
}
