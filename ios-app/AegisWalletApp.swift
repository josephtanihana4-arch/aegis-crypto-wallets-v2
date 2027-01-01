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
                .frame(minWidth: 820, minHeight: 660)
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

public struct SquareQRCodeView: View {
    public let payload: String
    private let context = CIContext()

    public init(payload: String) {
        self.payload = payload
    }

    public var body: some View {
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
    @StateObject private var viewModel = AegisWalletViewModel()
    @StateObject private var security = AegisVaultSecurityEngine()
    @AppStorage("aegis_wallet_mode") private var walletMode = "HOT WALLET"

    @State private var receiveCoin = "BTC"
    @State private var copyToast = ""
    @State private var showQrScanner = false
    @State private var selfTestResults: [AegisCryptoSelfTest.TestCaseResult] = []
    @State private var vaultStatus = "Apple Ecosystem Passkey & iCloud Keychain ready across iPhone, iPad & Mac."

    var body: some View {
        Group {
            if !appleAuth.isUnlocked {
                appleSignInAndPasskeyGate
            } else {
                mainWalletTabs
            }
        }
        .sheet(isPresented: $showQrScanner) {
            AegisCameraQrScannerView(
                onScanned: { scanned in
                    showQrScanner = false
                    if scanned.hasPrefix("AEGIS1:") {
                        viewModel.coldInputPayload = scanned
                        viewModel.inspectAndSignColdPayload(performSign: false)
                    } else {
                        viewModel.applyPaymentUri(scanned)
                    }
                    security.recordEvent(category: "QR_SCAN", detail: "Scanned QR payload (\(scanned.prefix(18))…)")
                },
                onCancel: { showQrScanner = false }
            )
        }
        .onAppear {
            appleAuth.onIdentityUnlocked = { accountKey, ownerName in
                initializeOrRestoreWallet(for: accountKey, ownerName: ownerName)
                Task { await viewModel.refreshAllLiveMainnetData() }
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
                    Text("✅ iPhone (iOS 16+) — Native Passkey Create & Face ID Sign-In").font(.caption)
                    Text("✅ iPad (iPadOS 16+) — Native Passkey Create, Split View & Face ID/Touch ID").font(.caption)
                    Text("✅ Mac (macOS 13+ Apple Silicon & Intel) — Native Passkey Create & Touch ID").font(.caption)
                }
            }
            .navigationTitle("Apple Passkey (\(appleAuth.currentDeviceShort))")
        }
    }

    // MARK: - Main 5-Tab Wallet (Full 1:1 Android APK Feature Parity)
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
            if viewModel.activeWallet == nil {
                initializeOrRestoreWallet(for: appleAuth.activeAccountKey, ownerName: appleAuth.personPasskeyName)
            }
            Task { await viewModel.refreshAllLiveMainnetData() }
        }
    }

    private var homeTab: some View {
        NavigationStack {
            List {
                Section(header: Text("Aegis Wallet • \(walletMode) • \(appleAuth.currentDeviceShort) (v1.55.0)")) {
                    AegisPortfolioDashboardCard(
                        viewModel: viewModel,
                        walletMode: walletMode,
                        deviceShort: appleAuth.currentDeviceShort
                    )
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
                            Text("Bitcoin (BTC) Mainnet • BIP-84").font(.headline)
                            Text(String(format: "%.8f BTC", viewModel.btcBalanceDouble)).font(.title3).bold()
                            if viewModel.marketQuotes.btcUsd > 0 {
                                Text(String(format: "$%.2f USD", viewModel.btcBalanceDouble * viewModel.marketQuotes.btcUsd))
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        if let u = AegisBitcoinMainnetApi.explorerAddressUrl(viewModel.primaryBtcAddress) {
                            Link("Explorer", destination: u).font(.caption)
                        }
                    }
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Solana (SOL) Mainnet-Beta • SLIP-0010").font(.headline)
                            Text(String(format: "%.6f SOL", viewModel.solBalanceDouble)).font(.title3).bold()
                            if viewModel.marketQuotes.solUsd > 0 {
                                Text(String(format: "$%.2f USD", viewModel.solBalanceDouble * viewModel.marketQuotes.solUsd))
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        if let u = AegisSolanaMainnetRpc.explorerAddressUrl(viewModel.primarySolAddress) {
                            Link("Explorer", destination: u).font(.caption)
                        }
                    }
                    Button(viewModel.isRefreshing ? "Syncing Live Mainnet..." : "🔄 Refresh Live Mainnet Balances & Fees") {
                        Task { await viewModel.refreshAllLiveMainnetData() }
                    }
                    .disabled(viewModel.isRefreshing)
                }

                AegisBlockchainExplorerView(viewModel: viewModel)
                AegisTransactionHistorySection(viewModel: viewModel)
            }
            .navigationTitle("Aegis Wallet")
        }
    }

    private var sendTab: some View {
        NavigationStack {
            Form {
                Section(header: Text("Live Outbound Verification • SegWit PSBT & Solana Ed25519")) {
                    Picker("Asset", selection: $viewModel.sendAsset) {
                        Text("Bitcoin (BTC)").tag("BTC")
                        Text("Solana (SOL)").tag("SOL")
                    }.pickerStyle(.segmented)

                    HStack {
                        TextField("Destination Address or URI", text: $viewModel.sendRecipient)
                        Button("📷 QR") { showQrScanner = true }
                            .buttonStyle(.bordered)
                    }
                    TextField("Amount (\(viewModel.sendAsset))", text: $viewModel.sendAmountText)
                    if viewModel.sendAsset == "BTC" {
                        Picker("Network Fee Tier", selection: $viewModel.selectedFeeTier) {
                            ForEach(AegisAirGapProtocol.FeeTier.allCases) { tier in
                                Text("\(tier.rawValue) (\(Int(viewModel.btcFeeRecommendations.rate(for: tier))) sat/vB)").tag(tier)
                            }
                        }
                    } else {
                        TextField("Optional Solana Memo", text: $viewModel.sendMemoText)
                    }

                    Button("⚖️ Verify Balance & Build Real Transaction") {
                        Task {
                            await viewModel.prepareOutboundTransaction(isColdVaultAirGap: walletMode.contains("COLD"))
                        }
                    }
                    .buttonStyle(.borderedProminent)

                    if !viewModel.preparedRawTxHex.isEmpty {
                        Button("🚀 Broadcast Signed TX to Live Mainnet") {
                            Task { await viewModel.broadcastPreparedTransaction() }
                        }
                        .buttonStyle(.bordered)
                    }

                    Text(viewModel.sendValidationMessage).font(.footnote)
                    if !viewModel.broadcastResultMessage.isEmpty {
                        Text(viewModel.broadcastResultMessage).font(.footnote).foregroundStyle(.green)
                    }
                }

                if !viewModel.airGapQrFrames.isEmpty {
                    Section(header: Text("Cold Vault Air-Gap Multipart QR")) {
                        HStack {
                            Spacer()
                            AegisAirGapQrPagerView(viewModel: viewModel)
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

                    let activeAddr = receiveCoin == "BTC" ? viewModel.primaryBtcAddress : viewModel.primarySolAddress
                    let uri = AegisAirGapProtocol.buildPaymentUri(asset: receiveCoin, address: activeAddr)
                    HStack {
                        Spacer()
                        SquareQRCodeView(payload: activeAddr.isEmpty ? "aegis" : uri)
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

                AegisHdAddressBookView(viewModel: viewModel, onCopy: { addr in
                    copyToClipboard(addr)
                    copyToast = "Copied \(addr.prefix(16))…"
                })
            }
            .navigationTitle("Receive & QR")
        }
    }

    private var rampTab: some View {
        NavigationStack {
            VStack(spacing: 8) {
                AegisPaymentChoicePanel(viewModel: viewModel) { _ in }
                AegisNativeWebView(urlString: viewModel.activeRampUrl)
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
                    Text("Hardware Secure Enclave: \(security.secureEnclaveAvailable ? "✅ Available" : "Standard Keychain")")
                        .font(.caption2).foregroundStyle(.secondary)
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
                        if let w = viewModel.activeWallet {
                            let ok = AegisCryptoEngine.saveToAppleCloudKeychain(w, account: appleAuth.activeAccountKey)
                            vaultStatus = ok
                                ? "✅ Encrypted wallet synced via iCloud Keychain across iPhone, iPad & Mac (survives delete & reinstall)."
                                : "⚠️ Apple Keychain save failed."
                        }
                    }

                    if !appleAuth.passkeyCreatedOnDevice.isEmpty {
                        Text("Created On: \(appleAuth.passkeyCreatedOnDevice)").font(.caption2).foregroundStyle(.secondary)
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

                AegisColdVaultSignerSection(
                    viewModel: viewModel,
                    passkeySecret: appleAuth.activeAccountKey,
                    onCopy: { copyToClipboard($0) }
                )

                Section(header: Text("🧪 Live On-Device Cryptographic Self-Tests (Zero Simulation)")) {
                    Button("Run BIP-84 / secp256k1 / PSBT / Solana / AES-GCM Self-Tests") {
                        selfTestResults = AegisCryptoSelfTest.runAll()
                    }
                    ForEach(selfTestResults) { res in
                        HStack {
                            Text(res.passed ? "✅" : "❌")
                            VStack(alignment: .leading, spacing: 2) {
                                Text(res.name).font(.caption).bold()
                                Text(res.detail).font(.system(.caption2, design: .monospaced)).foregroundStyle(.secondary)
                            }
                        }
                    }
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
            viewModel.bindWallet(restored)
            vaultStatus = "✅ Restored unique wallet for '\(ownerName.isEmpty ? accountKey : ownerName)' on \(appleAuth.currentDeviceShort) from Apple iCloud Keychain."
            security.recordEvent(category: "UNLOCK", detail: "Restored wallet via Apple iCloud Keychain")
        } else {
            let fresh = AegisCryptoEngine.createUniqueWallet()
            viewModel.bindWallet(fresh)
            _ = AegisCryptoEngine.saveToAppleCloudKeychain(fresh, account: accountKey)
            vaultStatus = "✅ Created unique BIP-84/SLIP-0010 wallet on \(appleAuth.currentDeviceShort) & synced to Apple iCloud Keychain."
            security.recordEvent(category: "CREATE", detail: "Created new unique BIP-39/BIP-84/SLIP-0010 wallet")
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
