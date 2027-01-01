import Foundation
import CryptoKit

/// Production Solana Mainnet-Beta Transaction Builder, Compact-u16 Wire Codec,
/// SystemProgram Transfer + Memo Instruction Compiler, and Ed25519 Signer across iPhone, iPad, and Mac.
public enum AegisSolanaTransaction {

    public static let systemProgramId = "11111111111111111111111111111111"
    public static let memoProgramId = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"
    public static let lamportsPerSol: UInt64 = 1_000_000_000
    public static let baseTransactionFeeLamports: UInt64 = 5_000

    public enum SolanaError: Error, LocalizedError, Equatable {
        case invalidPublicKey(String)
        case invalidBlockhash(String)
        case invalidPrivateKey
        case zeroTransferAmount
        case insufficientBalance(available: UInt64, required: UInt64)
        case malformedWireTransaction

        public var errorDescription: String? {
            switch self {
            case .invalidPublicKey(let k): return "Invalid 32-byte Base58 Solana public key '\(k)'."
            case .invalidBlockhash(let b): return "Invalid 32-byte Base58 Solana recent blockhash '\(b)'."
            case .invalidPrivateKey: return "Invalid 32-byte Ed25519 private key seed."
            case .zeroTransferAmount: return "Solana transfer amount must be greater than 0 lamports."
            case .insufficientBalance(let a, let r): return "Insufficient SOL balance: available \(a) lamports, required \(r) lamports."
            case .malformedWireTransaction: return "Malformed Solana wire transaction bytes."
            }
        }
    }

    public struct PublicKey: Equatable, Hashable {
        public let bytes: Data // exactly 32 bytes
        public let base58: String

        public init(base58: String) throws {
            let trimmed = base58.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let decoded = AegisHashUtils.base58Decode(trimmed), decoded.count == 32 else {
                throw SolanaError.invalidPublicKey(base58)
            }
            self.bytes = decoded
            self.base58 = trimmed
        }

        public init(bytes: Data) throws {
            guard bytes.count == 32 else {
                throw SolanaError.invalidPublicKey(bytes.aegisHex)
            }
            self.bytes = bytes
            self.base58 = AegisHashUtils.base58Encode(bytes)
        }

        public static func isValid(_ address: String) -> Bool {
            (try? PublicKey(base58: address)) != nil
        }
    }

    public struct AccountMeta: Equatable {
        public let pubkey: PublicKey
        public let isSigner: Bool
        public let isWritable: Bool

        public init(pubkey: PublicKey, isSigner: Bool, isWritable: Bool) {
            self.pubkey = pubkey
            self.isSigner = isSigner
            self.isWritable = isWritable
        }
    }

    public struct Instruction: Equatable {
        public let programId: PublicKey
        public let accounts: [AccountMeta]
        public let data: Data

        public init(programId: PublicKey, accounts: [AccountMeta], data: Data) {
            self.programId = programId
            self.accounts = accounts
            self.data = data
        }
    }

    public struct CompiledInstruction: Equatable {
        public let programIdIndex: UInt8
        public let accountIndices: [UInt8]
        public let data: Data
    }

    public struct MessageHeader: Equatable {
        public let numRequiredSignatures: UInt8
        public let numReadonlySignedAccounts: UInt8
        public let numReadonlyUnsignedAccounts: UInt8
    }

    public struct LegacyMessage: Equatable {
        public let header: MessageHeader
        public let accountKeys: [PublicKey]
        public let recentBlockhash: Data // 32 bytes
        public let instructions: [CompiledInstruction]

        public func serialize() -> Data {
            var out = Data()
            out.append(header.numRequiredSignatures)
            out.append(header.numReadonlySignedAccounts)
            out.append(header.numReadonlyUnsignedAccounts)
            out.append(encodeCompactU16(accountKeys.count))
            for key in accountKeys {
                out.append(key.bytes)
            }
            out.append(recentBlockhash)
            out.append(encodeCompactU16(instructions.count))
            for ix in instructions {
                out.append(ix.programIdIndex)
                out.append(encodeCompactU16(ix.accountIndices.count))
                out.append(contentsOf: ix.accountIndices)
                out.append(encodeCompactU16(ix.data.count))
                out.append(ix.data)
            }
            return out
        }
    }

    public struct SignedTransaction: Equatable {
        public let signatures: [Data] // 64-byte Ed25519 signatures
        public let message: LegacyMessage

        public var primarySignatureBase58: String {
            guard let first = signatures.first else { return "" }
            return AegisHashUtils.base58Encode(first)
        }

        public func serializeWire() -> Data {
            var out = Data()
            out.append(encodeCompactU16(signatures.count))
            for sig in signatures {
                out.append(sig)
            }
            out.append(message.serialize())
            return out
        }

        public var base64Wire: String {
            serializeWire().base64EncodedString()
        }
    }

    // MARK: - Compact-u16 Codec

    public static func encodeCompactU16(_ value: Int) -> Data {
        var rem = value
        var out = Data()
        while true {
            var elem = UInt8(rem & 0x7F)
            rem >>= 7
            if rem == 0 {
                out.append(elem)
                break
            } else {
                elem |= 0x80
                out.append(elem)
            }
        }
        return out
    }

    public static func decodeCompactU16(_ data: Data, offset: inout Int) throws -> Int {
        var value = 0
        var shift = 0
        for _ in 0..<3 {
            guard offset < data.count else { throw SolanaError.malformedWireTransaction }
            let byte = data[offset]
            offset += 1
            value |= Int(byte & 0x7F) << shift
            if (byte & 0x80) == 0 {
                return value
            }
            shift += 7
        }
        throw SolanaError.malformedWireTransaction
    }

    // MARK: - Standard Instructions (SystemProgram Transfer & Memo)

    public static func systemTransferInstruction(from: PublicKey, to: PublicKey, lamports: UInt64) throws -> Instruction {
        guard lamports > 0 else { throw SolanaError.zeroTransferAmount }
        let sysProgram = try PublicKey(base58: systemProgramId)
        var data = Data(capacity: 12)
        data.appendLE(UInt32(2)) // SystemInstruction::Transfer = 2
        data.appendLE(lamports)
        return Instruction(
            programId: sysProgram,
            accounts: [
                AccountMeta(pubkey: from, isSigner: true, isWritable: true),
                AccountMeta(pubkey: to, isSigner: false, isWritable: true)
            ],
            data: data
        )
    }

    public static func memoInstruction(signer: PublicKey, memo: String) throws -> Instruction {
        let memoProg = try PublicKey(base58: memoProgramId)
        return Instruction(
            programId: memoProg,
            accounts: [AccountMeta(pubkey: signer, isSigner: true, isWritable: false)],
            data: Data(memo.utf8)
        )
    }

    // MARK: - Compile Message & Sign with Ed25519

    public static func compileMessage(
        feePayer: PublicKey,
        recentBlockhashBase58: String,
        instructions: [Instruction]
    ) throws -> LegacyMessage {
        guard let blockhashBytes = AegisHashUtils.base58Decode(recentBlockhashBase58.trimmingCharacters(in: .whitespacesAndNewlines)),
              blockhashBytes.count == 32 else {
            throw SolanaError.invalidBlockhash(recentBlockhashBase58)
        }

        // Merge account privileges across all instructions
        var metaMap: [PublicKey: (isSigner: Bool, isWritable: Bool)] = [
            feePayer: (true, true)
        ]
        for ix in instructions {
            if metaMap[ix.programId] == nil {
                metaMap[ix.programId] = (false, false)
            }
            for acc in ix.accounts {
                if let existing = metaMap[acc.pubkey] {
                    metaMap[acc.pubkey] = (existing.isSigner || acc.isSigner, existing.isWritable || acc.isWritable)
                } else {
                    metaMap[acc.pubkey] = (acc.isSigner, acc.isWritable)
                }
            }
        }

        // Solana canonical account ordering:
        // 1. feePayer first (writable signer)
        // 2. other writable signers
        // 3. readonly signers
        // 4. writable non-signers
        // 5. readonly non-signers
        let others = metaMap.filter { $0.key != feePayer }
        let writableSigners = others.filter { $0.value.isSigner && $0.value.isWritable }.map(\.key).sorted { $0.base58 < $1.base58 }
        let readonlySigners = others.filter { $0.value.isSigner && !$0.value.isWritable }.map(\.key).sorted { $0.base58 < $1.base58 }
        let writableNonSigners = others.filter { !$0.value.isSigner && $0.value.isWritable }.map(\.key).sorted { $0.base58 < $1.base58 }
        let readonlyNonSigners = others.filter { !$0.value.isSigner && !$0.value.isWritable }.map(\.key).sorted { $0.base58 < $1.base58 }

        let orderedKeys: [PublicKey] = [feePayer] + writableSigners + readonlySigners + writableNonSigners + readonlyNonSigners
        var indexLookup: [PublicKey: UInt8] = [:]
        for (i, k) in orderedKeys.enumerated() {
            indexLookup[k] = UInt8(i)
        }

        let compiledIxs: [CompiledInstruction] = instructions.map { ix in
            CompiledInstruction(
                programIdIndex: indexLookup[ix.programId] ?? 0,
                accountIndices: ix.accounts.compactMap { indexLookup[$0.pubkey] },
                data: ix.data
            )
        }

        let header = MessageHeader(
            numRequiredSignatures: UInt8(1 + writableSigners.count + readonlySigners.count),
            numReadonlySignedAccounts: UInt8(readonlySigners.count),
            numReadonlyUnsignedAccounts: UInt8(readonlyNonSigners.count)
        )
        return LegacyMessage(
            header: header,
            accountKeys: orderedKeys,
            recentBlockhash: blockhashBytes,
            instructions: compiledIxs
        )
    }

    public static func buildAndSignTransfer(
        privateKeySeed32: Data,
        toAddress: String,
        lamports: UInt64,
        recentBlockhashBase58: String,
        memo: String? = nil,
        availableBalanceLamports: UInt64? = nil
    ) throws -> SignedTransaction {
        guard privateKeySeed32.count == 32 else { throw SolanaError.invalidPrivateKey }
        if let avail = availableBalanceLamports {
            let needed = lamports + baseTransactionFeeLamports
            guard avail >= needed else {
                throw SolanaError.insufficientBalance(available: avail, required: needed)
            }
        }

        let signingKey = try Curve25519.Signing.PrivateKey(rawRepresentation: privateKeySeed32)
        let fromPub = try PublicKey(bytes: signingKey.publicKey.rawRepresentation)
        let toPub = try PublicKey(base58: toAddress)

        var ixs: [Instruction] = [try systemTransferInstruction(from: fromPub, to: toPub, lamports: lamports)]
        if let m = memo?.trimmingCharacters(in: .whitespacesAndNewlines), !m.isEmpty {
            ixs.append(try memoInstruction(signer: fromPub, memo: m))
        }

        let message = try compileMessage(
            feePayer: fromPub,
            recentBlockhashBase58: recentBlockhashBase58,
            instructions: ixs
        )
        let messageBytes = message.serialize()
        let signature = try signingKey.signature(for: messageBytes)
        return SignedTransaction(signatures: [signature], message: message)
    }

    public static func formatSol(lamports: UInt64) -> String {
        let sol = Double(lamports) / Double(lamportsPerSol)
        return String(format: "%.6f SOL", sol)
    }
}
