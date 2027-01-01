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
                #if os(macOS)
                .frame(minWidth: 780, minHeight: 640)
                #endif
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
    @StateObject private var appleAuth = AegisAppleAccountPasskeyManager()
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
    @State private var vaultStatus = "Apple Ecosystem Passkey & iCloud Keychain ready across iPhone, iPad & Mac."

    private let payMeGate20Methods = [
        "Apple Pay", "Visa", "Mastercard", "Google Pay", "SEPA",
        "ACH Bank", "Wire Transfer", "Revolut", "Wise", "Venmo",
        "Cash App", "PayPal", "Discover", "Amex", "Interac",
        "Faster Payments", "PIX", "iDEAL", "Bancontact", "Sofort"
    ]

    var body: some View {
        Group {
            if !appleAuth.isUnlocked {
                appleSignInAndPasskeyGate
            } else {
                mainWalletTabs
            }
        }
        .onAppear {
            appleAuth.onIdentityUnlocked = { accountKey, ownerName in
                initializeOrRestoreWallet(for: accountKey, ownerName: ownerName)
                refreshLiveBalances()
            }
            appleAuth.verifyExistingAppleCredentialState()
        }
    }

    // MARK: - Full-Screen Native Apple Ecosystem Sign-In & Passkey Manager Gate (iPhone • iPad • Mac)
    private var appleSignInAndPasskeyGate: some View {
        NavigationStack {
            Form {
                Section {
                    VStack(spacing: 8) {
                        Text("🛡️⚡ Aegis Crypto Wallet")
                            .font(.title2).bold()
                        Text("Active Device: \(appleAuth.currentDeviceLabel)")
                            .font(.caption).bold()
                            .foregroundStyle(.primary)
                        Text("Unified Apple Ecosystem Passkey Manager: Create & Sync Passkeys on iPhone, iPad & Mac (Apple Silicon + Intel)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        Text(appleAuth.hasReturningApplePasskey
                             ? "🔓 Returning Apple User Detected — Unlock on this \(appleAuth.currentDeviceShort) with your Apple Passkey"
                             : "🆕 First Time on \(appleAuth.currentDeviceShort)? Create your Apple Account Passkey in Apple Passwords")
                            .font(.footnote).bold()
                            .foregroundStyle(appleAuth.hasReturningApplePasskey ? .green : .blue)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
                }

                Section(header: Text("1. Create or Sign In with Passkey on \(appleAuth.currentDeviceShort) (iPhone • iPad • Mac)")) {
                    TextField("Your Name for Apple Passkey", text: $appleAuth.personPasskeyName)
                    Button {
                        appleAuth.createAppleAccountPasskey(name: appleAuth.personPasskeyName)
                    } label: {
                        Label("➕ Create Passkey on \(appleAuth.currentDeviceShort) (Apple Passwords)", systemImage: "key.icloud.fill")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(appleAuth.isBusy)

                    Button {
                        appleAuth.signInWithAppleAccountPasskey(preferImmediatelyAvailable: false)
                    } label: {
                        Label("🔑 Sign in with Apple Passkey (iPhone • iPad • Mac)", systemImage: "person.badge.key.fill")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .disabled(appleAuth.isBusy)

                    Button {
                        appleAuth.signInWithAppleEcosystemUnified()
                    } label: {
                        Label("⚡ Unified Apple Passkey / Apple ID Sign-In", systemImage: "iphone.and.ipad")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .disabled(appleAuth.isBusy)

                    Button {
                        appleAuth.unlockWithAppleBiometricsAndCloudKeychain()
                    } label: {
                        Label("🔐 Unlock on \(appleAuth.currentDeviceShort) via Face ID / Touch ID", systemImage: "faceid")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .disabled(appleAuth.isBusy)

                    if !appleAuth.passkeyCreatedOnDevice.isEmpty {
                        Text("Passkey Origin Device: \(appleAuth.passkeyCreatedOnDevice)")
                            .font(.caption2).foregroundStyle(.green)
                    }
                    Text(appleAuth.passkeyStatus)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                Section(header: Text("2. Sign in with Apple + Google API Key (\(appleAuth.config.projectId))")) {
                    Button {
                        appleAuth.signInWithAppleAccount()
                    } label: {
                        Label(" Sign in with Apple (Google API Key Verified)", systemImage: "apple.logo")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(.black)
                    .disabled(appleAuth.isBusy)

                    Text("Shared Apple Bundle ID: \(appleAuth.config.unifiedBundleId)")
                        .font(.system(.caption2, design: .monospaced))
                        .foregroundStyle(.secondary)
                    Text("Google API Key: \(String(appleAuth.activeGoogleApiKey.prefix(12)))… (\(appleAuth.config.projectId))")
                        .font(.system(.caption2, design: .monospaced))
                        .foregroundStyle(.secondary)
                    Text("Apple Passkey Relying Party: \(appleAuth.relyingPartyId)")
                        .font(.system(.caption2, design: .monospaced))
                        .foregroundStyle(.secondary)

                    Button("🔌 Test Live Google API Key Connection") {
                        appleAuth.testGoogleApiKeyConnection()
                    }
                    .disabled(appleAuth.isBusy)

                    Text(appleAuth.googleApiStatus)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                Section(header: Text("Apple Ecosystem Passkey Support Matrix")) {
                    Text("✅ iPhone (iOS 16+) — Native Passkey Create & Face ID Sign-In")
                        .font(.caption)
                    Text("✅ iPad (iPadOS 16+) — Native Passkey Create, Split View & Face ID/Touch ID")
                        .font(.caption)
                    Text("✅ Mac (macOS 13+ Apple Silicon & Intel) — Native Passkey Create & Touch ID")
                        .font(.caption)
                }
            }
            .navigationTitle("Apple Passkey (\(appleAuth.currentDeviceShort))")
        }
    }

    // MARK: - Main 5-Tab Wallet (Full APK Feature Parity)
    private var mainWalletTabs: some View {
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
            if wallet == nil {
                initializeOrRestoreWallet(for: appleAuth.activeAccountKey, ownerName: appleAuth.personPasskeyName)
            }
            refreshLiveBalances()
        }
    }

    private var homeTab: some View {
        NavigationStack {
            List {
                Section(header: Text("Aegis Wallet • \(walletMode) • \(appleAuth.currentDeviceShort) (v1.54.0)")) {
                    if !appleAuth.passkeyOwnerName.isEmpty || !appleAuth.appleDisplayName.isEmpty {
                        Text("👤 Account: \(appleAuth.passkeyOwnerName.isEmpty ? appleAuth.appleDisplayName : appleAuth.passkeyOwnerName)")
                            .font(.caption).bold()
                    }
                    if appleAuth.googleVerifiedWithApiKey {
                        Text("✅ Verified Apple Account + Google API Key (\(appleAuth.config.projectId))")
                            .font(.caption2).foregroundStyle(.green)
                    }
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
                Section(header: Text("Apple Account Sign-In + Google API Key (\(appleAuth.config.projectId))")) {
                    Text("Current Apple Device: \(appleAuth.currentDeviceLabel)")
                        .font(.caption).bold()
                    if appleAuth.appleUserId.isEmpty {
                        Button {
                            appleAuth.signInWithAppleAccount()
                        } label: {
                            Label(" Sign in with Apple (Verify via Google API Key)", systemImage: "apple.logo")
                        }
                        .disabled(appleAuth.isBusy)
                    } else {
                        Text("Apple Account: \(appleAuth.appleDisplayName.isEmpty ? String(appleAuth.appleUserId.prefix(14)) + "…" : appleAuth.appleDisplayName)")
                            .bold()
                        if !appleAuth.appleEmail.isEmpty {
                            Text(appleAuth.appleEmail).font(.caption)
                        }
                        if !appleAuth.googleFirebaseUid.isEmpty {
                            Text("Google / Firebase UID: \(appleAuth.googleFirebaseUid)")
                                .font(.system(.caption2, design: .monospaced))
                                .foregroundStyle(.green)
                        }
                        Text(appleAuth.appleCredentialStateText).font(.caption2).foregroundStyle(.secondary)
                        Button("🔄 Re-verify Apple Account + Google API Key") {
                            appleAuth.signInWithAppleAccount()
                        }
                        Button("Sign Out & Lock Wallet", role: .destructive) {
                            appleAuth.signOutAppleAccount()
                        }
                    }

                    TextField("Google API Key Override (blank = bundled \(appleAuth.config.projectId))", text: $appleAuth.googleApiKeyOverride)
                        .font(.system(.caption, design: .monospaced))
                    Button("🔌 Test Live Google API Key") {
                        appleAuth.testGoogleApiKeyConnection()
                    }
                    Text(appleAuth.googleApiStatus).font(.caption)
                }

                Section(header: Text("Apple Ecosystem Passkey Manager (iPhone • iPad • Mac)")) {
                    TextField("Your Name for Apple Passkey", text: $appleAuth.personPasskeyName)
                    TextField("Relying Party Domain (AASA)", text: $appleAuth.relyingPartyId)
                        .font(.system(.caption, design: .monospaced))

                    Button("➕ Create Passkey on \(appleAuth.currentDeviceShort) (Apple Passwords)") {
                        appleAuth.createAppleAccountPasskey(name: appleAuth.personPasskeyName)
                    }
                    .disabled(appleAuth.isBusy)

                    Button("🔑 Verify / Sign In with Apple Passkey (iPhone • iPad • Mac)") {
                        appleAuth.signInWithAppleAccountPasskey(preferImmediatelyAvailable: false)
                    }
                    .disabled(appleAuth.isBusy)

                    Button("☁️ Sync Encrypted Wallet to Apple iCloud Keychain") {
                        if let w = wallet {
                            let ok = AegisCryptoEngine.saveToAppleCloudKeychain(w, account: appleAuth.activeAccountKey)
                            vaultStatus = ok
                                ? "✅ Encrypted wallet synced via iCloud Keychain across iPhone, iPad & Mac (survives delete & reinstall)."
                                : "⚠️ Apple Keychain save failed."
                        }
                    }

                    if !appleAuth.passkeyCreatedOnDevice.isEmpty {
                        Text("Created On: \(appleAuth.passkeyCreatedOnDevice)")
                            .font(.caption2).foregroundStyle(.secondary)
                    }
                    if !appleAuth.passkeyAttestationInfo.isEmpty {
                        Text(appleAuth.passkeyAttestationInfo)
                            .font(.system(.caption2, design: .monospaced))
                            .foregroundStyle(.green)
                    }
                    Text(appleAuth.passkeyStatus).font(.caption)
                    Text(vaultStatus).font(.caption2).foregroundStyle(.secondary)
                }

                Section(header: Text("Hot Wallet / Cold Vault Mode")) {
                    Picker("Mode", selection: $walletMode) {
                        Text("🔥 HOT WALLET").tag("HOT WALLET")
                        Text("❄️ COLD VAULT").tag("COLD VAULT")
                    }.pickerStyle(.segmented)
                }

                Section(header: Text("Across-Device Native Approvals")) {
                    Text("✅ iPhone (iOS 16+ .ipa) — Passkey & Apple Sign-In APPROVED")
                    Text("✅ iPad (iPadOS 16+ .ipa) — Passkey & Apple Sign-In APPROVED")
                    Text("✅ Mac (macOS 13+ Apple Silicon & Intel .dmg/.pkg) — APPROVED")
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

    private func initializeOrRestoreWallet(for accountKey: String, ownerName: String) {
        if let restored = AegisCryptoEngine.loadFromAppleCloudKeychain(account: accountKey) {
            wallet = restored
            vaultStatus = "✅ Restored unique wallet for '\(ownerName.isEmpty ? accountKey : ownerName)' on \(appleAuth.currentDeviceShort) from Apple iCloud Keychain."
        } else {
            let fresh = AegisCryptoEngine.createUniqueWallet()
            wallet = fresh
            _ = AegisCryptoEngine.saveToAppleCloudKeychain(fresh, account: accountKey)
            vaultStatus = "✅ Created unique wallet on \(appleAuth.currentDeviceShort) & synced to Apple iCloud Keychain."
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
