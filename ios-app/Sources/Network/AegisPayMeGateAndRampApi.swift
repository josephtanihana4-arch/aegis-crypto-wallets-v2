import Foundation

/// Live On-Ramp & Off-Ramp API Client (PayMeGate 20-method public Cloudflare Relay,
/// MoonPay Buy & Sell widgets, ChangeNOW Off-Ramp, and CoinGecko/Coinbase live market feed).
/// ZERO embedded live private keys: all PayMeGate authenticated calls route through the public relay.
public final class AegisPayMeGateAndRampApi {

    public static let shared = AegisPayMeGateAndRampApi()
    public static let publicRelayBaseUrl = "https://aegis-paymegate-relay.aegis-wallet-relay.workers.dev"

    public struct PaymentMethodOption: Identifiable, Equatable {
        public let id: String
        public let title: String
        public let category: String
        public let provider: RampProvider
        public let supportsBuy: Bool
        public let supportsSell: Bool
    }

    public enum RampProvider: String, CaseIterable, Identifiable {
        case applePay = "Apple Pay"
        case googlePay = "Google Pay"
        case payBox = "PayBox Plugin"
        case payMeGate = "PayMeGate"
        case moonPayBuy = "MoonPay Buy"
        case moonPaySell = "MoonPay Sell"
        case changeNowSell = "ChangeNOW Off-Ramp"
        case blockchainExplorer = "Blockchain.com"

        public var id: String { rawValue }
    }

    public struct MarketQuotes: Equatable {
        public let btcUsd: Double
        public let solUsd: Double
        public let btcChange24h: Double
        public let solChange24h: Double
        public let updatedAt: Date

        public static let empty = MarketQuotes(btcUsd: 0, solUsd: 0, btcChange24h: 0, solChange24h: 0, updatedAt: Date())
    }

    public struct RampQuoteResult: Equatable {
        public let provider: String
        public let direction: String
        public let fiatCurrency: String
        public let fiatAmount: Double
        public let cryptoAsset: String
        public let estimatedCryptoAmount: Double
        public let checkoutUrl: String
        public let liveRelayReachable: Bool
    }

    public static let all20PaymentMethods: [PaymentMethodOption] = [
        PaymentMethodOption(id: "apple_pay", title: "Apple Pay", category: "Instant", provider: .payMeGate, supportsBuy: true, supportsSell: false),
        PaymentMethodOption(id: "visa", title: "Visa", category: "Card", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "mastercard", title: "Mastercard", category: "Card", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "google_pay", title: "Google Pay", category: "Instant", provider: .payMeGate, supportsBuy: true, supportsSell: false),
        PaymentMethodOption(id: "sepa", title: "SEPA Bank", category: "Bank", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "ach", title: "ACH Bank", category: "Bank", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "wire", title: "Wire Transfer", category: "Bank", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "revolut", title: "Revolut", category: "Wallet", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "wise", title: "Wise", category: "Wallet", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "venmo", title: "Venmo", category: "Instant", provider: .moonPayBuy, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "cashapp", title: "Cash App", category: "Instant", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "paypal", title: "PayPal", category: "Wallet", provider: .moonPayBuy, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "discover", title: "Discover", category: "Card", provider: .payMeGate, supportsBuy: true, supportsSell: false),
        PaymentMethodOption(id: "amex", title: "Amex", category: "Card", provider: .payMeGate, supportsBuy: true, supportsSell: false),
        PaymentMethodOption(id: "interac", title: "Interac e-Transfer", category: "Bank", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "faster_payments", title: "Faster Payments UK", category: "Bank", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "pix", title: "PIX Brazil", category: "Instant", provider: .payMeGate, supportsBuy: true, supportsSell: true),
        PaymentMethodOption(id: "ideal", title: "iDEAL", category: "Bank", provider: .payMeGate, supportsBuy: true, supportsSell: false),
        PaymentMethodOption(id: "bancontact", title: "Bancontact", category: "Card", provider: .payMeGate, supportsBuy: true, supportsSell: false),
        PaymentMethodOption(id: "sofort", title: "Sofort / Klarna", category: "Bank", provider: .payMeGate, supportsBuy: true, supportsSell: false)
    ]

    public static let supportedFiatCurrencies = ["USD", "EUR", "GBP", "CAD", "AUD", "CHF", "JPY", "BRL"]

    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    // MARK: - Live Market Prices (CoinGecko + Coinbase Failover)

    public func fetchLiveMarketQuotes() async -> MarketQuotes {
        if let cgUrl = URL(string: "https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,solana&vs_currencies=usd&include_24hr_change=true") {
            do {
                let (data, resp) = try await session.data(from: cgUrl)
                if let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
                   let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] {
                    let btcObj = json["bitcoin"] as? [String: Any]
                    let solObj = json["solana"] as? [String: Any]
                    let btc = (btcObj?["usd"] as? NSNumber)?.doubleValue ?? 0
                    let sol = (solObj?["usd"] as? NSNumber)?.doubleValue ?? 0
                    let btcCh = (btcObj?["usd_24h_change"] as? NSNumber)?.doubleValue ?? 0
                    let solCh = (solObj?["usd_24h_change"] as? NSNumber)?.doubleValue ?? 0
                    if btc > 0 || sol > 0 {
                        return MarketQuotes(btcUsd: btc, solUsd: sol, btcChange24h: btcCh, solChange24h: solCh, updatedAt: Date())
                    }
                }
            } catch {
                // Fall through to Coinbase public spot endpoint
            }
        }

        async let btcSpot = fetchCoinbaseSpot(pair: "BTC-USD")
        async let solSpot = fetchCoinbaseSpot(pair: "SOL-USD")
        let (b, s) = await (btcSpot, solSpot)
        return MarketQuotes(btcUsd: b, solUsd: s, btcChange24h: 0, solChange24h: 0, updatedAt: Date())
    }

    private func fetchCoinbaseSpot(pair: String) async -> Double {
        guard let url = URL(string: "https://api.coinbase.com/v2/prices/\(pair)/spot") else { return 0 }
        do {
            let (data, resp) = try await session.data(from: url)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
                  let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let inner = json["data"] as? [String: Any],
                  let amtStr = inner["amount"] as? String else { return 0 }
            return Double(amtStr) ?? 0
        } catch {
            return 0
        }
    }

    // MARK: - Live Ramp Terminal URL Builders

    public static func buildPayMeGateBuyUrl(asset: String, walletAddress: String, fiatCurrency: String = "USD", fiatAmount: Double = 100, paymentMethodId: String = "apple_pay") -> String {
        var comps = URLComponents(string: "https://paymegate.com")!
        comps.queryItems = [
            URLQueryItem(name: "currency", value: asset.uppercased()),
            URLQueryItem(name: "address", value: walletAddress),
            URLQueryItem(name: "fiat", value: fiatCurrency.uppercased()),
            URLQueryItem(name: "amount", value: String(format: "%.2f", fiatAmount)),
            URLQueryItem(name: "method", value: paymentMethodId)
        ]
        return comps.url?.absoluteString ?? "https://paymegate.com"
    }

    public static func buildMoonPayBuyUrl(asset: String, walletAddress: String, fiatCurrency: String = "USD", fiatAmount: Double = 100) -> String {
        var comps = URLComponents(string: "https://buy.moonpay.com")!
        comps.queryItems = [
            URLQueryItem(name: "currencyCode", value: asset.lowercased()),
            URLQueryItem(name: "walletAddress", value: walletAddress),
            URLQueryItem(name: "baseCurrencyCode", value: fiatCurrency.lowercased()),
            URLQueryItem(name: "baseCurrencyAmount", value: String(format: "%.2f", fiatAmount))
        ]
        return comps.url?.absoluteString ?? "https://buy.moonpay.com"
    }

    public static func buildMoonPaySellUrl(asset: String, refundAddress: String, fiatCurrency: String = "USD", cryptoAmount: Double? = nil) -> String {
        var comps = URLComponents(string: "https://sell.moonpay.com")!
        var items = [
            URLQueryItem(name: "baseCurrencyCode", value: asset.lowercased()),
            URLQueryItem(name: "quoteCurrencyCode", value: fiatCurrency.lowercased()),
            URLQueryItem(name: "refundWalletAddress", value: refundAddress)
        ]
        if let amt = cryptoAmount, amt > 0 {
            items.append(URLQueryItem(name: "baseCurrencyAmount", value: String(format: "%.6f", amt)))
        }
        comps.queryItems = items
        return comps.url?.absoluteString ?? "https://sell.moonpay.com"
    }

    public static func buildChangeNowSellUrl(asset: String, fiatCurrency: String = "USD") -> String {
        var comps = URLComponents(string: "https://changenow.io/exchange")!
        comps.queryItems = [
            URLQueryItem(name: "from", value: asset.lowercased()),
            URLQueryItem(name: "to", value: fiatCurrency.lowercased())
        ]
        return comps.url?.absoluteString ?? "https://changenow.io"
    }

    // MARK: - Live PayMeGate Public Relay Health & Quote Request

    public func requestLivePayMeGateCheckout(
        asset: String,
        walletAddress: String,
        fiatCurrency: String,
        fiatAmount: Double,
        paymentMethodId: String,
        marketQuotes: MarketQuotes
    ) async -> RampQuoteResult {
        let fallbackUrl = Self.buildPayMeGateBuyUrl(
            asset: asset,
            walletAddress: walletAddress,
            fiatCurrency: fiatCurrency,
            fiatAmount: fiatAmount,
            paymentMethodId: paymentMethodId
        )
        let spotPrice = asset.uppercased() == "SOL" ? marketQuotes.solUsd : marketQuotes.btcUsd
        let estCrypto = spotPrice > 0 ? (fiatAmount / spotPrice) : 0

        guard let relayUrl = URL(string: "\(Self.publicRelayBaseUrl)/api/v1/checkout") else {
            return RampQuoteResult(
                provider: "PayMeGate",
                direction: "ON_RAMP",
                fiatCurrency: fiatCurrency,
                fiatAmount: fiatAmount,
                cryptoAsset: asset,
                estimatedCryptoAmount: estCrypto,
                checkoutUrl: fallbackUrl,
                liveRelayReachable: false
            )
        }

        var req = URLRequest(url: relayUrl)
        req.httpMethod = "POST"
        req.timeoutInterval = 10
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body: [String: Any] = [
            "asset": asset.uppercased(),
            "walletAddress": walletAddress,
            "fiatCurrency": fiatCurrency.uppercased(),
            "fiatAmount": fiatAmount,
            "paymentMethod": paymentMethodId
        ]
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)

        do {
            let (data, resp) = try await session.data(for: req)
            if let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
               let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] {
                let returnedUrl = (json["checkoutUrl"] as? String) ?? (json["url"] as? String) ?? fallbackUrl
                let cryptoAmt = (json["estimatedCryptoAmount"] as? NSNumber)?.doubleValue ?? estCrypto
                return RampQuoteResult(
                    provider: "PayMeGate (Live Relay)",
                    direction: "ON_RAMP",
                    fiatCurrency: fiatCurrency,
                    fiatAmount: fiatAmount,
                    cryptoAsset: asset,
                    estimatedCryptoAmount: cryptoAmt,
                    checkoutUrl: returnedUrl,
                    liveRelayReachable: true
                )
            }
        } catch {
            // Fall back to direct PayMeGate parameterized terminal URL
        }

        return RampQuoteResult(
            provider: "PayMeGate",
            direction: "ON_RAMP",
            fiatCurrency: fiatCurrency,
            fiatAmount: fiatAmount,
            cryptoAsset: asset,
            estimatedCryptoAmount: estCrypto,
            checkoutUrl: fallbackUrl,
            liveRelayReachable: false
        )
    }
}
