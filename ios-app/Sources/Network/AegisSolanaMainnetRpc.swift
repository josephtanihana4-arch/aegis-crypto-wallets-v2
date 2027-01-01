import Foundation

/// Live Solana Mainnet-Beta JSON-RPC 2.0 Client with multi-endpoint failover
/// for real balances, latest blockhashes, signature history, rent exemption, and transaction broadcasting.
public final class AegisSolanaMainnetRpc {

    public static let shared = AegisSolanaMainnetRpc()

    private let rpcEndpoints = [
        "https://api.mainnet-beta.solana.com",
        "https://solana-rpc.publicnode.com"
    ]

    public struct BlockhashInfo: Equatable {
        public let blockhash: String
        public let lastValidBlockHeight: UInt64
    }

    public struct SignatureRecord: Equatable, Identifiable {
        public let signature: String
        public let slot: UInt64
        public let blockTime: Date?
        public let confirmationStatus: String
        public let succeeded: Bool

        public var id: String { signature }
        public var explorerUrl: URL? {
            URL(string: "https://www.blockchain.com/explorer/search?search=\(signature)")
        }
    }

    public enum RpcError: Error, LocalizedError {
        case invalidEndpoint
        case rpcFailure(Int, String)
        case malformedResponse
        case allEndpointsFailed

        public var errorDescription: String? {
            switch self {
            case .invalidEndpoint: return "Invalid Solana RPC URL."
            case .rpcFailure(let code, let msg): return "Solana RPC Error \(code): \(msg)"
            case .malformedResponse: return "Unexpected Solana JSON-RPC response format."
            case .allEndpointsFailed: return "All Solana Mainnet-Beta RPC endpoints failed."
            }
        }
    }

    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    public static func explorerAddressUrl(_ address: String) -> URL? {
        URL(string: "https://www.blockchain.com/explorer/search?search=\(address)")
    }

    // MARK: - Core JSON-RPC 2.0 Transport

    private func callRpc(method: String, params: [Any]) async throws -> Any {
        var lastError: Error = RpcError.allEndpointsFailed
        let bodyDict: [String: Any] = [
            "jsonrpc": "2.0",
            "id": Int.random(in: 1...999_999),
            "method": method,
            "params": params
        ]
        let payload = try JSONSerialization.data(withJSONObject: bodyDict)

        for endpoint in rpcEndpoints {
            guard let url = URL(string: endpoint) else { continue }
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.timeoutInterval = 15
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = payload
            do {
                let (data, resp) = try await session.data(for: req)
                guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { continue }
                guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { continue }
                if let err = json["error"] as? [String: Any] {
                    let code = err["code"] as? Int ?? -1
                    let msg = err["message"] as? String ?? "Unknown RPC error"
                    lastError = RpcError.rpcFailure(code, msg)
                    continue
                }
                if let result = json["result"] {
                    return result
                }
            } catch {
                lastError = error
            }
        }
        throw lastError
    }

    // MARK: - RPC Methods

    public func getBalanceLamports(address: String) async throws -> UInt64 {
        let res = try await callRpc(method: "getBalance", params: [address, ["commitment": "confirmed"]])
        guard let dict = res as? [String: Any],
              let val = (dict["value"] as? NSNumber)?.uint64Value else {
            throw RpcError.malformedResponse
        }
        return val
    }

    public func getLatestBlockhash() async throws -> BlockhashInfo {
        let res = try await callRpc(method: "getLatestBlockhash", params: [["commitment": "finalized"]])
        guard let dict = res as? [String: Any],
              let val = dict["value"] as? [String: Any],
              let bh = val["blockhash"] as? String else {
            throw RpcError.malformedResponse
        }
        let height = (val["lastValidBlockHeight"] as? NSNumber)?.uint64Value ?? 0
        return BlockhashInfo(blockhash: bh, lastValidBlockHeight: height)
    }

    public func getSignaturesForAddress(address: String, limit: Int = 15) async throws -> [SignatureRecord] {
        let res = try await callRpc(method: "getSignaturesForAddress", params: [address, ["limit": limit]])
        guard let list = res as? [[String: Any]] else {
            throw RpcError.malformedResponse
        }
        return list.compactMap { item -> SignatureRecord? in
            guard let sig = item["signature"] as? String else { return nil }
            let slot = (item["slot"] as? NSNumber)?.uint64Value ?? 0
            let bt = (item["blockTime"] as? TimeInterval).map { Date(timeIntervalSince1970: $0) }
            let status = (item["confirmationStatus"] as? String) ?? "confirmed"
            let succeeded = item["err"] == nil || (item["err"] is NSNull)
            return SignatureRecord(signature: sig, slot: slot, blockTime: bt, confirmationStatus: status, succeeded: succeeded)
        }
    }

    public func getMinimumBalanceForRentExemption(dataLength: Int = 0) async throws -> UInt64 {
        let res = try await callRpc(method: "getMinimumBalanceForRentExemption", params: [dataLength])
        guard let val = (res as? NSNumber)?.uint64Value else {
            throw RpcError.malformedResponse
        }
        return val
    }

    public func sendTransaction(base64WireTx: String, skipPreflight: Bool = false) async throws -> String {
        let opts: [String: Any] = [
            "encoding": "base64",
            "skipPreflight": skipPreflight,
            "preflightCommitment": "confirmed"
        ]
        let res = try await callRpc(method: "sendTransaction", params: [base64WireTx, opts])
        guard let sig = res as? String, !sig.isEmpty else {
            throw RpcError.malformedResponse
        }
        return sig
    }
}
