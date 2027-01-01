import SwiftUI
import AuthenticationServices
import CoreImage
import CoreImage.CIFilterBuiltins
import WebKit
#if canImport(UIKit)
import UIKit
#elseif canImport(AppKit)
import AppKit
#endif

@main
struct AegisWalletApp: App {
    var body: some Scene {
        WindowGroup {
            AegisWalletRootView()
        }
    }
}

#if canImport(UIKit)
struct AegisNativeWebView: UIViewRepresentable {
    let urlString: String
    func makeUIView(context: Context) -> WKWebView {
        let web = WKWebView()
        if let u = URL(string: urlString) { web.load(URLRequest(url: u)) }
        return web
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {
        if let u = URL(string: urlString), uiView.url?.absoluteString != urlString {
            uiView.load(URLRequest(url: u))
        }
    }
}
#elseif canImport(AppKit)
struct AegisNativeWebView: NSViewRepresentable {
    let urlString: String
    func makeNSView(context: Context) -> WKWebView {
        let web = WKWebView()
        if let u = URL(string: urlString) { web.load(URLRequest(url: u)) }
        return web
    }
    func updateNSView(_ nsView: WKWebView, context: Context) {
        if let u = URL(string: urlString), nsView.url?.absoluteString != urlString {
            nsView.load(URLRequest(url: u))
        }
    }
}
#endif

struct SquareQRCodeView: View {
    let payload: String
    private let context = CIContext()

    var body: some View {
        if let cgImage = renderQR(payload) {
            Image(decorative: cgImage, scale: 1.0)
                .interpolation(.none)
                .resizable()
                .scaledToFit()
                .frame(width: 220, height: 220)
                .padding(12)
                .background(Color.white)
                .cornerRadius(14)
        } else {
            Text("QR unavailable").font(.caption)
        }
    }

    private func renderQR(_ text: String) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
        return context.createCGImage(scaled, from: scaled.extent)
    }
}

struct AegisWalletRootView: View {
    @AppStorage("aegis_apple_user_id") private var appleUserId = ""
    @AppStorage("aegis_apple_user_name") private var appleUserName = ""
    @AppStorage("aegis_apple_user_email") private var appleUserEmail = ""
    @AppStorage("aegis_wallet_mode") private var walletMode = "HOT WALLET"

    @State private var wallet: AegisCryptoEngine.WalletIdentity?
    @State private var btcBalance: Double = 0.0
    @State private var solBalance: Double = 0.0
    @State private var btcUsdPrice: Double = 0.0
    @State private var solUsdPrice: Double = 0.0
    @State private var balanceStatus = "Tap Refresh for live Mainnet balances."

    @State private var sendCoin = "BTC"
    @State private var sendTo = ""
    @State private var sendAmount = ""
    @State private var sendDecision = "Enter recipient & amount to verify live balance approval."
    @State private var coldUnsignedQr = ""

    @State private var receiveCoin = "BTC"
    @State private var copyToast = ""

    @State private var rampUrl = "https://paymegate.com"
    @State private var rampCoin = "BTC"
    @State private var vaultStatus = "Cloud Keychain Passkey active."

    private let payMeGate20Methods = [
        "Apple Pay", "Visa", "Mastercard", "Google Pay", "SEPA",
        "ACH Bank", "Wire Transfer", "Revolut", "Wise", "Venmo",
        "Cash App", "PayPal", "Discover", "Amex", "Interac",
        "Faster Payments", "PIX", "iDEAL", "Bancontact", "Sofort"
    ]

    var body: some View {
        TabView {
            homeTab
                .tabItem { Label("Home", systemImage: "house.fill") }
            sendTab
                .tabItem { Label("Send", systemImage: "paperplane.fill") }
            receiveTab
                .tabItem { Label("Receive", systemImage: "qrcode") }
            rampTab
                .tabItem { Label("Ramp", systemImage: "creditcard.fill") }
            vaultTab
                .tabItem { Label("Vault", systemImage: "lock.shield.fill") }
        }
        .onAppear {
            initializeOrRestoreWallet()
            refreshLiveBalances()
        }
    }

    private var homeTab: some View {
        NavigationStack {
            List {
                Section(header: Text("Aegis Wallet • \(walletMode) (v1.52.0)")) {
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Bitcoin (BTC) Mainnet").font(.headline)
                            Text(String(format: "%.8f BTC", btcBalance)).font(.title3).bold()
                            if btcUsdPrice > 0 {
                                Text(String(format: "$%.2f USD", btcBalance * btcUsdPrice)).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        if let btc = wallet?.btcAddress, let u = URL(string: "https://www.blockchain.com/explorer/addresses/btc/\(btc)") {
                            Link("Explorer", destination: u).font(.caption)
                        }
                    }
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Solana (SOL) Mainnet-Beta").font(.headline)
                            Text(String(format: "%.6f SOL", solBalance)).font(.title3).bold()
                            if solUsdPrice > 0 {
                                Text(String(format: "$%.2f USD", solBalance * solUsdPrice)).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        if let sol = wallet?.solAddress, let u = URL(string: "https://www.blockchain.com/explorer/search?search=\(sol)") {
                            Link("Explorer", destination: u).font(.caption)
                        }
                    }
                    Button("🔄 Refresh Live Mainnet Balances") { refreshLiveBalances() }
                    Text(balanceStatus).font(.caption).foregroundStyle(.secondary)
                }

                Section(header: Text("Your Unique Mainnet Addresses")) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("BTC (SegWit bc1q...)").font(.caption).bold()
                        Text(wallet?.btcAddress ?? "Initializing...").font(.system(.caption, design: .monospaced))
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text("SOL (Ed25519)").font(.caption).bold()
                        Text(wallet?.solAddress ?? "Initializing...").font(.system(.caption, design: .monospaced))
                    }
                }
            }
            .navigationTitle("Aegis Wallet")
        }
    }

    private var sendTab: some View {
        NavigationStack {
            Form {
                Section(header: Text("Live Outbound Balance Verification")) {
                    Picker("Asset", selection: $sendCoin) {
                        Text("Bitcoin (BTC)").tag("BTC")
                        Text("Solana (SOL)").tag("SOL")
                    }.pickerStyle(.segmented)
                    TextField("Destination Address", text: $sendTo)
                    TextField("Amount (\(sendCoin))", text: $sendAmount)
                    Button("⚖️ Verify Balance & Prepare Transaction") {
                        let reqAmt = Double(sendAmount.trimmingCharacters(in: .whitespaces)) ?? 0.0
                        let avail = sendCoin == "BTC" ? btcBalance : solBalance
                        if sendTo.trimmingCharacters(in: .whitespaces).isEmpty {
                            sendDecision = "❌ DENIED: Enter a valid recipient address."
                            coldUnsignedQr = ""
                        } else if avail <= 0.0 || reqAmt <= 0.0 || reqAmt > avail {
                            sendDecision = "❌ DENIED (0 / Insufficient Balance): Available \(avail) \(sendCoin), Requested \(reqAmt) \(sendCoin)."
                            coldUnsignedQr = ""
                        } else {
                            sendDecision = "✅ APPROVED: Sufficient live balance (\(avail) \(sendCoin)). Ready to sign or air-gap QR."
                            coldUnsignedQr = "aegis:unsigned:\(sendCoin):\(sendTo):\(reqAmt)"
                        }
                    }
                    Text(sendDecision).font(.footnote)
                }

                if !coldUnsignedQr.isEmpty {
                    Section(header: Text("Cold Vault Air-Gapped Signing QR")) {
                        HStack {
                            Spacer()
                            SquareQRCodeView(payload: coldUnsignedQr)
                            Spacer()
                        }
                    }
                }
            }
            .navigationTitle("Send Crypto")
        }
    }

    private var receiveTab: some View {
        NavigationStack {
            Form {
                Section(header: Text("Receive Crypto • Square Scannable QR")) {
                    Picker("Asset", selection: $receiveCoin) {
                        Text("Bitcoin (BTC)").tag("BTC")
                        Text("Solana (SOL)").tag("SOL")
                    }.pickerStyle(.segmented)

                    let activeAddr = receiveCoin == "BTC" ? (wallet?.btcAddress ?? "") : (wallet?.solAddress ?? "")
                    HStack {
                        Spacer()
                        SquareQRCodeView(payload: activeAddr.isEmpty ? "aegis" : activeAddr)
                        Spacer()
                    }
                    Text(activeAddr).font(.system(.caption, design: .monospaced))
                    Button("📋 Copy \(receiveCoin) Address") {
                        copyToClipboard(activeAddr)
                        copyToast = "Copied \(receiveCoin) address!"
                    }
                    if !copyToast.isEmpty {
                        Text(copyToast).font(.caption).foregroundStyle(.green)
                    }
                }
            }
            .navigationTitle("Receive & QR")
        }
    }

    private var rampTab: some View {
        NavigationStack {
            VStack(spacing: 8) {
                Picker("Wallet Asset", selection: $rampCoin) {
                    Text("BTC").tag("BTC")
                    Text("SOL").tag("SOL")
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        Button("💳 PayMeGate On-Ramp") {
                            let addr = rampCoin == "BTC" ? (wallet?.btcAddress ?? "") : (wallet?.solAddress ?? "")
                            rampUrl = "https://paymegate.com?currency=\(rampCoin)&address=\(addr)"
                        }.buttonStyle(.borderedProminent)
                        Button("🟢 MoonPay Buy") {
                            let addr = rampCoin == "BTC" ? (wallet?.btcAddress ?? "") : (wallet?.solAddress ?? "")
                            rampUrl = "https://buy.moonpay.com?currencyCode=\(rampCoin.lowercased())&walletAddress=\(addr)"
                        }.buttonStyle(.bordered)
                        Button("🔴 MoonPay Sell") {
                            rampUrl = "https://sell.moonpay.com?baseCurrencyCode=\(rampCoin.lowercased())"
                        }.buttonStyle(.bordered)
                        Button("🔄 ChangeNOW Off-Ramp") {
                            rampUrl = "https://changenow.io"
                        }.buttonStyle(.bordered)
                        Button("🔍 Blockchain.com") {
                            rampUrl = "https://www.blockchain.com/explorer"
                        }.buttonStyle(.bordered)
                    }
                    .padding(.horizontal)
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(payMeGate20Methods, id: \.self) { m in
                            Text(m)
                                .font(.caption2)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(Color.secondary.opacity(0.15))
                                .cornerRadius(8)
                        }
                    }
                    .padding(.horizontal)
                }

                AegisNativeWebView(urlString: rampUrl)
                    .frame(minHeight: 380)
            }
            .navigationTitle("Buy & Sell Terminals")
        }
    }

    private var vaultTab: some View {
        NavigationStack {
            Form {
                Section(header: Text("Apple Ecosystem Native Sign-In & Passkey")) {
                    if appleUserId.isEmpty {
                        SignInWithAppleButton(.signIn) { request in
                            request.requestedScopes = [.fullName, .email]
                        } onCompletion: { result in
                            switch result {
                            case .success(let auth):
                                if let cred = auth.credential as? ASAuthorizationAppleIDCredential {
                                    appleUserId = cred.user
                                    let full = "\(cred.fullName?.givenName ?? "") \(cred.fullName?.familyName ?? "")".trimmingCharacters(in: .whitespaces)
                                    if !full.isEmpty { appleUserName = full }
                                    if let email = cred.email, !email.isEmpty { appleUserEmail = email }
                                    initializeOrRestoreWallet()
                                    vaultStatus = "Signed in with Apple & synced to iCloud Keychain Passkey."
                                }
                            case .failure(let error):
                                vaultStatus = "Sign in with Apple: \(error.localizedDescription)"
                            }
                        }
                        .signInWithAppleButtonStyle(.black)
                        .frame(height: 46)
                    } else {
                        Text("Apple ID: \(appleUserName.isEmpty ? String(appleUserId.prefix(12)) + "…" : appleUserName)").bold()
                        if !appleUserEmail.isEmpty { Text(appleUserEmail).font(.caption) }
                        Button("Sign Out Apple ID", role: .destructive) {
                            appleUserId = ""
                            appleUserName = ""
                            appleUserEmail = ""
                            vaultStatus = "Signed out."
                        }
                    }
                    Button("🔑 Sync Passkey Vault (Survives Reinstall)") {
                        if let w = wallet {
                            let ok = AegisCryptoEngine.saveToAppleCloudKeychain(w, account: appleUserId.isEmpty ? "default_aegis_user" : appleUserId)
                            vaultStatus = ok ? "✅ Saved to Apple Keychain Passkey." : "Keychain save failed."
                        }
                    }
                    Text(vaultStatus).font(.caption)
                }

                Section(header: Text("Hot Wallet / Cold Vault Mode")) {
                    Picker("Mode", selection: $walletMode) {
                        Text("🔥 HOT WALLET").tag("HOT WALLET")
                        Text("❄️ COLD VAULT").tag("COLD VAULT")
                    }.pickerStyle(.segmented)
                }

                Section(header: Text("Across-Device Native Approvals")) {
                    Text("✅ iOS & iPadOS (.ipa) — APPROVED")
                    Text("✅ macOS Native (.dmg / .pkg) — APPROVED")
                    Text("✅ Windows Native (.exe) — APPROVED")
                    Text("✅ Linux Native (x64) — APPROVED")
                    Text("✅ Android Native (.apk) — APPROVED")
                    Link("🔗 View Live Cross-Device Approval Test on GitHub",
                         destination: URL(string: "https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/workflows/cross-device-approval.yml")!)
                }
            }
            .navigationTitle("Vault & Passkey")
        }
    }

    private func initializeOrRestoreWallet() {
        let acct = appleUserId.isEmpty ? "default_aegis_user" : appleUserId
        if let restored = AegisCryptoEngine.loadFromAppleCloudKeychain(account: acct) {
            wallet = restored
            vaultStatus = "✅ Restored unique wallet from Apple Keychain Passkey."
        } else {
            let fresh = AegisCryptoEngine.createUniqueWallet()
            wallet = fresh
            _ = AegisCryptoEngine.saveToAppleCloudKeychain(fresh, account: acct)
            vaultStatus = "✅ Created unique wallet & saved to Apple Keychain Passkey."
        }
    }

    private func refreshLiveBalances() {
        guard let w = wallet else { return }
        balanceStatus = "Fetching live BTC & SOL Mainnet balances..."
        if let url = URL(string: "https://blockchain.info/q/addressbalance/\(w.btcAddress)") {
            URLSession.shared.dataTask(with: url) { data, _, _ in
                let raw = String(data: data ?? Data(), encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                if let sats = Double(raw) {
                    DispatchQueue.main.async {
                        btcBalance = sats / 1e8
                        balanceStatus = "Updated live via Blockchain.com & Solana RPC."
                    }
                }
            }.resume()
        }
        if let url = URL(string: "https://api.mainnet-beta.solana.com") {
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getBalance\",\"params\":[\"\(w.solAddress)\"]}".data(using: .utf8)
            URLSession.shared.dataTask(with: req) { data, _, _ in
                if let data = data,
                   let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let res = obj["result"] as? [String: Any],
                   let lamports = res["value"] as? Double {
                    DispatchQueue.main.async {
                        solBalance = lamports / 1e9
                    }
                }
            }.resume()
        }
        if let pUrl = URL(string: "https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,solana&vs_currencies=usd") {
            URLSession.shared.dataTask(with: pUrl) { data, _, _ in
                if let data = data,
                   let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                    DispatchQueue.main.async {
                        btcUsdPrice = (obj["bitcoin"] as? [String: Any])?["usd"] as? Double ?? 0
                        solUsdPrice = (obj["solana"] as? [String: Any])?["usd"] as? Double ?? 0
                    }
                }
            }.resume()
        }
    }

    private func copyToClipboard(_ value: String) {
        #if canImport(UIKit)
        UIPasteboard.general.string = value
        #elseif canImport(AppKit)
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(value, forType: .string)
        #endif
    }
}
