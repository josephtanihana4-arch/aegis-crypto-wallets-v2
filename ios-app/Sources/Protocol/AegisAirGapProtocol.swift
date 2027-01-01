import Foundation

/// Air-Gap Cold Vault Multipart QR Codec, BIP-21 / Solana Pay Payment URI Parser,
/// and Bitcoin/Solana Fee Policy Engine matching Android's AirGapProtocol.kt, PaymentUriParser.kt, and FeePolicy.kt.
public enum AegisAirGapProtocol {

    public enum PayloadKind: String, Codable, CaseIterable {
        case unsignedPsbt = "PSBT_UNSIGNED"
        case signedPsbt = "PSBT_SIGNED"
        case unsignedSolana = "SOL_UNSIGNED"
        case signedSolana = "SOL_SIGNED"
        case coldVaultXpub = "COLD_XPUB"
    }

    public struct AirGapEnvelope: Codable, Equatable {
        public let version: Int
        public let kind: PayloadKind
        public let payloadBase64: String
        public let sha256Hex: String
        public let createdAtIso: String
        public let note: String?

        public init(kind: PayloadKind, payloadData: Data, note: String? = nil) {
            self.version = 1
            self.kind = kind
            self.payloadBase64 = payloadData.base64EncodedString()
            self.sha256Hex = AegisHashUtils.sha256(payloadData).aegisHex
            self.createdAtIso = ISO8601DateFormatter().string(from: Date())
            self.note = note
        }

        public var decodedPayload: Data? {
            guard let raw = Data(base64Encoded: payloadBase64) else { return nil }
            let digest = AegisHashUtils.sha256(raw).aegisHex
            return digest.lowercased() == sha256Hex.lowercased() ? raw : nil
        }
    }

    public struct QRFrame: Equatable {
        public let sessionId: String
        public let index: Int       // 1-based
        public let total: Int
        public let crc32Hex: String
        public let chunk: String

        public var serialized: String {
            "AEGIS1:\(sessionId):\(index)/\(total):\(crc32Hex):\(chunk)"
        }
    }

    public enum ProtocolError: Error, LocalizedError {
        case invalidFrameFormat
        case invalidFrameChecksum
        case incompleteSession(received: Int, expected: Int)
        case envelopeDecodeFailed
        case integrityHashMismatch
        case invalidPaymentUri(String)

        public var errorDescription: String? {
            switch self {
            case .invalidFrameFormat: return "Invalid AEGIS1 Air-Gap QR frame format."
            case .invalidFrameChecksum: return "Air-Gap QR frame CRC32 checksum mismatch."
            case .incompleteSession(let r, let e): return "Air-Gap transfer incomplete (\(r)/\(e) QR frames scanned)."
            case .envelopeDecodeFailed: return "Failed to decode Air-Gap envelope JSON."
            case .integrityHashMismatch: return "Air-Gap payload SHA-256 integrity check failed."
            case .invalidPaymentUri(let u): return "Invalid BTC/SOL payment URI: \(u)."
            }
        }
    }

    // MARK: - Multipart QR Frame Encoding & Reassembly

    public static func encodeToQRFrames(envelope: AirGapEnvelope, maxChunkChars: Int = 220) throws -> [QRFrame] {
        let jsonData = try JSONEncoder().encode(envelope)
        let b64Url = jsonData.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")

        let sessionId = String(AegisHashUtils.sha256(jsonData).aegisHex.prefix(8)).uppercased()
        let step = max(64, maxChunkChars)
        var chunks: [String] = []
        var idx = b64Url.startIndex
        while idx < b64Url.endIndex {
            let next = b64Url.index(idx, offsetBy: step, limitedBy: b64Url.endIndex) ?? b64Url.endIndex
            chunks.append(String(b64Url[idx..<next]))
            idx = next
        }
        if chunks.isEmpty { chunks = [""] }

        return chunks.enumerated().map { (offset, piece) in
            let crc = String(format: "%08x", AegisHashUtils.crc32(Data(piece.utf8)))
            return QRFrame(sessionId: sessionId, index: offset + 1, total: chunks.count, crc32Hex: crc, chunk: piece)
        }
    }

    public static func parseQRFrame(_ text: String) throws -> QRFrame {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let parts = trimmed.split(separator: ":", maxSplits: 4, omittingEmptySubsequences: false).map(String.init)
        guard parts.count == 5, parts[0] == "AEGIS1" else {
            throw ProtocolError.invalidFrameFormat
        }
        let seqParts = parts[2].split(separator: "/").map(String.init)
        guard seqParts.count == 2,
              let idx = Int(seqParts[0]),
              let total = Int(seqParts[1]),
              idx >= 1, total >= 1, idx <= total else {
            throw ProtocolError.invalidFrameFormat
        }
        let chunk = parts[4]
        let expectedCrc = String(format: "%08x", AegisHashUtils.crc32(Data(chunk.utf8)))
        guard expectedCrc.lowercased() == parts[3].lowercased() else {
            throw ProtocolError.invalidFrameChecksum
        }
        return QRFrame(sessionId: parts[1], index: idx, total: total, crc32Hex: parts[3], chunk: chunk)
    }

    public final class FrameAssembler {
        public private(set) var sessionId: String?
        public private(set) var expectedTotal: Int = 0
        private var chunksByIndex: [Int: String] = [:]

        public init() {}

        public var receivedCount: Int { chunksByIndex.count }
        public var isComplete: Bool { expectedTotal > 0 && chunksByIndex.count == expectedTotal }

        public func addFrame(_ rawText: String) throws -> Bool {
            let frame = try AegisAirGapProtocol.parseQRFrame(rawText)
            if let existing = sessionId, existing != frame.sessionId {
                // Start fresh session when a new Air-Gap transfer begins
                chunksByIndex.removeAll()
            }
            sessionId = frame.sessionId
            expectedTotal = frame.total
            chunksByIndex[frame.index] = frame.chunk
            return isComplete
        }

        public func assembleEnvelope() throws -> AirGapEnvelope {
            guard isComplete else {
                throw ProtocolError.incompleteSession(received: receivedCount, expected: expectedTotal)
            }
            var joined = ""
            for i in 1...expectedTotal {
                guard let piece = chunksByIndex[i] else {
                    throw ProtocolError.incompleteSession(received: receivedCount, expected: expectedTotal)
                }
                joined.append(piece)
            }
            var stdBase64 = joined
                .replacingOccurrences(of: "-", with: "+")
                .replacingOccurrences(of: "_", with: "/")
            let rem = stdBase64.count % 4
            if rem != 0 {
                stdBase64.append(String(repeating: "=", count: 4 - rem))
            }
            guard let jsonData = Data(base64Encoded: stdBase64),
                  let envelope = try? JSONDecoder().decode(AirGapEnvelope.self, from: jsonData) else {
                throw ProtocolError.envelopeDecodeFailed
            }
            guard envelope.decodedPayload != nil else {
                throw ProtocolError.integrityHashMismatch
            }
            return envelope
        }

        public func reset() {
            sessionId = nil
            expectedTotal = 0
            chunksByIndex.removeAll()
        }
    }

    // MARK: - BIP-21 (bitcoin:) & Solana Pay (solana:) Payment URI Parser

    public struct PaymentRequest: Equatable {
        public let asset: String // "BTC" or "SOL"
        public let address: String
        public let amount: Double?
        public let label: String?
        public let message: String?
        public let memo: String?
    }

    public static func parsePaymentUri(_ input: String) throws -> PaymentRequest {
        let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw ProtocolError.invalidPaymentUri(input) }

        // Bare Bitcoin address
        if AegisBitcoinAddress.isValid(trimmed) {
            return PaymentRequest(asset: "BTC", address: trimmed, amount: nil, label: nil, message: nil, memo: nil)
        }
        // Bare Solana address
        if AegisSolanaTransaction.PublicKey.isValid(trimmed) {
            return PaymentRequest(asset: "SOL", address: trimmed, amount: nil, label: nil, message: nil, memo: nil)
        }

        guard let comps = URLComponents(string: trimmed), let scheme = comps.scheme?.lowercased() else {
            throw ProtocolError.invalidPaymentUri(trimmed)
        }
        let targetAddr = comps.path.trimmingCharacters(in: .whitespacesAndNewlines)
        var params: [String: String] = [:]
        for item in comps.queryItems ?? [] {
            params[item.name.lowercased()] = item.value
        }
        let amt = params["amount"].flatMap { Double($0) }

        if scheme == "bitcoin" {
            guard AegisBitcoinAddress.isValid(targetAddr) else {
                throw ProtocolError.invalidPaymentUri(trimmed)
            }
            return PaymentRequest(
                asset: "BTC",
                address: targetAddr,
                amount: amt,
                label: params["label"],
                message: params["message"],
                memo: nil
            )
        }
        if scheme == "solana" {
            guard AegisSolanaTransaction.PublicKey.isValid(targetAddr) else {
                throw ProtocolError.invalidPaymentUri(trimmed)
            }
            return PaymentRequest(
                asset: "SOL",
                address: targetAddr,
                amount: amt,
                label: params["label"],
                message: params["message"],
                memo: params["memo"]
            )
        }
        throw ProtocolError.invalidPaymentUri(trimmed)
    }

    public static func buildPaymentUri(asset: String, address: String, amount: Double? = nil, label: String? = nil, memo: String? = nil) -> String {
        let scheme = asset.uppercased() == "SOL" ? "solana" : "bitcoin"
        var query: [String] = []
        if let a = amount, a > 0 {
            query.append(String(format: "amount=%.8f", a))
        }
        if let l = label?.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed), !l.isEmpty {
            query.append("label=\(l)")
        }
        if let m = memo?.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed), !m.isEmpty {
            query.append("\(scheme == "solana" ? "memo" : "message")=\(m)")
        }
        return query.isEmpty ? "\(scheme):\(address)" : "\(scheme):\(address)?\(query.joined(separator: "&"))"
    }

    // MARK: - Fee Policy Engine

    public enum FeeTier: String, CaseIterable, Identifiable {
        case economy = "Economy (~1 hr)"
        case normal  = "Standard (~30 min)"
        case fast    = "Priority (~10 min)"

        public var id: String { rawValue }
    }

    public struct BitcoinFeeRecommendations: Equatable {
        public let fastestSatPerVB: Double
        public let halfHourSatPerVB: Double
        public let hourSatPerVB: Double
        public let economySatPerVB: Double
        public let minimumSatPerVB: Double

        public static let fallback = BitcoinFeeRecommendations(
            fastestSatPerVB: 18,
            halfHourSatPerVB: 12,
            hourSatPerVB: 8,
            economySatPerVB: 5,
            minimumSatPerVB: 2
        )

        public func rate(for tier: FeeTier) -> Double {
            switch tier {
            case .economy: return max(minimumSatPerVB, economySatPerVB)
            case .normal:  return max(minimumSatPerVB, halfHourSatPerVB)
            case .fast:    return max(minimumSatPerVB, fastestSatPerVB)
            }
        }
    }
}
