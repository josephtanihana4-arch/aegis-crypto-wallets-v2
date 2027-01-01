import Foundation

/// Live Bitcoin Mainnet REST API client (Mempool.space + Blockstream Esplora + Blockchain.com failover)
/// for real balances, spendable UTXOs, transaction history, recommended fee rates, and raw TX broadcasting.
public final class AegisBitcoinMainnetApi {

    public static let shared = AegisBitcoinMainnetApi()

    private let esploraEndpoints = [
        "https://mempool.space/api",
        "https://blockstream.info/api"
    ]

    public struct AddressSummary: Equatable {
        public let address: String
        public let confirmedSatoshis: UInt64
        public let unconfirmedSatoshis: Int64
        public let transactionCount: Int

        public var totalSatoshis: UInt64 {
            let sum = Int64(confirmedSatoshis) + unconfirmedSatoshis
            return sum > 0 ? UInt64(sum) : 0
        }

        public var totalBtc: Double {
            Double(totalSatoshis) / 100_000_000.0
        }
    }

    public struct TransactionRecord: Equatable, Identifiable {
        public let txid: String
        public let confirmed: Bool
        public let blockHeight: Int?
        public let blockTime: Date?
        public let feeSatoshis: UInt64
        public let netSatoshis: Int64

        public var id: String { txid }
        public var explorerUrl: URL? {
            URL(string: "https://www.blockchain.com/explorer/transactions/btc/\(txid)")
        }
    }

    public enum ApiError: Error, LocalizedError {
        case invalidUrl
        case httpFailure(Int, String)
        case parseError
        case allEndpointsFailed

        public var errorDescription: String? {
            switch self {
            case .invalidUrl: return "Invalid Bitcoin API URL."
            case .httpFailure(let code, let body): return "Bitcoin API HTTP \(code): \(body)"
            case .parseError: return "Failed to parse Bitcoin Mainnet API JSON."
            case .allEndpointsFailed: return "All Bitcoin Mainnet API endpoints unreachable."
            }
        }
    }

    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    // MARK: - Explorer Deep Links (Blockchain.com)

    public static func explorerAddressUrl(_ address: String) -> URL? {
        URL(string: "https://www.blockchain.com/explorer/addresses/btc/\(address)")
    }

    public static func explorerTransactionUrl(_ txid: String) -> URL? {
        URL(string: "https://www.blockchain.com/explorer/transactions/btc/\(txid)")
    }

    // MARK: - Fetch Live Address Balance & TX Count

    public func fetchAddressSummary(address: String) async throws -> AddressSummary {
        for base in esploraEndpoints {
            guard let url = URL(string: "\(base)/address/\(address)") else { continue }
            do {
                let (data, resp) = try await session.data(from: url)
                guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { continue }
                guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                      let chainStats = json["chain_stats"] as? [String: Any],
                      let mempoolStats = json["mempool_stats"] as? [String: Any] else { continue }

                let funded = (chainStats["funded_txo_sum"] as? NSNumber)?.uint64Value ?? 0
                let spent = (chainStats["spent_txo_sum"] as? NSNumber)?.uint64Value ?? 0
                let confirmed = funded >= spent ? (funded - spent) : 0
                let memFunded = (mempoolStats["funded_txo_sum"] as? NSNumber)?.int64Value ?? 0
                let memSpent = (mempoolStats["spent_txo_sum"] as? NSNumber)?.int64Value ?? 0
                let txCount = (chainStats["tx_count"] as? Int ?? 0) + (mempoolStats["tx_count"] as? Int ?? 0)

                return AddressSummary(
                    address: address,
                    confirmedSatoshis: confirmed,
                    unconfirmedSatoshis: memFunded - memSpent,
                    transactionCount: txCount
                )
            } catch {
                continue
            }
        }

        // Secondary fallback: Blockchain.info simple satoshi endpoint
        if let url = URL(string: "https://blockchain.info/q/addressbalance/\(address)") {
            let (data, resp) = try await session.data(from: url)
            if let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
               let raw = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
               let sats = UInt64(raw) {
                return AddressSummary(address: address, confirmedSatoshis: sats, unconfirmedSatoshis: 0, transactionCount: 0)
            }
        }
        throw ApiError.allEndpointsFailed
    }

    // MARK: - Fetch Live Spendable UTXOs

    public func fetchUtxos(address: String) async throws -> [AegisBitcoinTxBuilder.Utxo] {
        let parsed = try AegisBitcoinAddress.parse(address)
        let spkHex = parsed.scriptPubKey.aegisHex

        for base in esploraEndpoints {
            guard let url = URL(string: "\(base)/address/\(address)/utxo") else { continue }
            do {
                let (data, resp) = try await session.data(from: url)
                guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { continue }
                guard let list = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { continue }

                return list.compactMap { item -> AegisBitcoinTxBuilder.Utxo? in
                    guard let txid = item["txid"] as? String,
                          let vout = (item["vout"] as? NSNumber)?.uint32Value,
                          let value = (item["value"] as? NSNumber)?.uint64Value else { return nil }
                    let status = item["status"] as? [String: Any]
                    let confirmed = (status?["confirmed"] as? Bool) ?? false
                    return AegisBitcoinTxBuilder.Utxo(
                        txid: txid,
                        vout: vout,
                        valueSatoshis: value,
                        scriptPubKeyHex: spkHex,
                        confirmed: confirmed
                    )
                }
            } catch {
                continue
            }
        }
        throw ApiError.allEndpointsFailed
    }

    // MARK: - Fetch Live Transaction History

    public func fetchTransactions(address: String, limit: Int = 20) async throws -> [TransactionRecord] {
        for base in esploraEndpoints {
            guard let url = URL(string: "\(base)/address/\(address)/txs") else { continue }
            do {
                let (data, resp) = try await session.data(from: url)
                guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { continue }
                guard let arr = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { continue }

                return arr.prefix(limit).compactMap { tx -> TransactionRecord? in
                    guard let txid = tx["txid"] as? String else { return nil }
                    let fee = (tx["fee"] as? NSNumber)?.uint64Value ?? 0
                    let status = tx["status"] as? [String: Any]
                    let confirmed = (status?["confirmed"] as? Bool) ?? false
                    let height = status?["block_height"] as? Int
                    let blockTime = (status?["block_time"] as? TimeInterval).map { Date(timeIntervalSince1970: $0) }

                    var received: Int64 = 0
                    if let vouts = tx["vout"] as? [[String: Any]] {
                        for vo in vouts {
                            if (vo["scriptpubkey_address"] as? String) == address {
                                received += (vo["value"] as? NSNumber)?.int64Value ?? 0
                            }
                        }
                    }
                    var spent: Int64 = 0
                    if let vins = tx["vin"] as? [[String: Any]] {
                        for vi in vins {
                            if let prev = vi["prevout"] as? [String: Any],
                               (prev["scriptpubkey_address"] as? String) == address {
                                spent += (prev["value"] as? NSNumber)?.int64Value ?? 0
                            }
                        }
                    }
                    return TransactionRecord(
                        txid: txid,
                        confirmed: confirmed,
                        blockHeight: height,
                        blockTime: blockTime,
                        feeSatoshis: fee,
                        netSatoshis: received - spent
                    )
                }
            } catch {
                continue
            }
        }
        throw ApiError.allEndpointsFailed
    }

    // MARK: - Fetch Live Recommended Fee Rates (sat/vB)

    public func fetchRecommendedFees() async -> AegisAirGapProtocol.BitcoinFeeRecommendations {
        guard let url = URL(string: "https://mempool.space/api/v1/fees/recommended") else {
            return .fallback
        }
        do {
            let (data, resp) = try await session.data(from: url)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
                  let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                return .fallback
            }
            return AegisAirGapProtocol.BitcoinFeeRecommendations(
                fastestSatPerVB: (json["fastestFee"] as? NSNumber)?.doubleValue ?? 18,
                halfHourSatPerVB: (json["halfHourFee"] as? NSNumber)?.doubleValue ?? 12,
                hourSatPerVB: (json["hourFee"] as? NSNumber)?.doubleValue ?? 8,
                economySatPerVB: (json["economyFee"] as? NSNumber)?.doubleValue ?? 5,
                minimumSatPerVB: (json["minimumFee"] as? NSNumber)?.doubleValue ?? 2
            )
        } catch {
            return .fallback
        }
    }

    // MARK: - Broadcast Signed Raw SegWit Transaction Hex

    public func broadcastTransaction(rawHex: String) async throws -> String {
        let trimmed = rawHex.trimmingCharacters(in: .whitespacesAndNewlines)
        var lastError: Error = ApiError.allEndpointsFailed
        for base in esploraEndpoints {
            guard let url = URL(string: "\(base)/tx") else { continue }
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.setValue("text/plain", forHTTPHeaderField: "Content-Type")
            req.httpBody = Data(trimmed.utf8)
            do {
                let (data, resp) = try await session.data(for: req)
                let body = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                if let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode), body.count == 64 {
                    return body
                }
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                lastError = ApiError.httpFailure(code, body)
            } catch {
                lastError = error
            }
        }
        throw lastError
    }
}
