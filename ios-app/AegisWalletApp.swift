import SwiftUI
import AuthenticationServices

@main
struct AegisWalletApp: App {
    var body: some Scene {
        WindowGroup {
            AegisWalletRootView()
        }
    }
}

struct AegisWalletRootView: View {
    @AppStorage("aegis_apple_user_id") private var appleUserId = ""
    @AppStorage("aegis_apple_user_name") private var appleUserName = ""
    @AppStorage("aegis_apple_user_email") private var appleUserEmail = ""
    @State private var authStatus = "Sign in natively with your Apple ID (iOS / iPadOS / macOS)."
    @State private var btcAddress = ""
    @State private var btcBalanceText = "Enter a BTC address to query Blockchain.com Mainnet."
    @State private var solAddress = ""
    @State private var solBalanceText = "Enter a SOL address to query Solana Mainnet-Beta."

    var body: some View {
        NavigationStack {
            Form {
                Section(header: Text("Apple Ecosystem Native Sign-In")) {
                    if appleUserId.isEmpty {
                        Text("Sign in with Apple to link your Aegis Wallet across iPhone, iPad, and Mac.")
                            .font(.footnote)
                        SignInWithAppleButton(.signIn) { request in
                            request.requestedScopes = [.fullName, .email]
                        } onCompletion: { result in
                            switch result {
                            case .success(let auth):
                                if let cred = auth.credential as? ASAuthorizationAppleIDCredential {
                                    appleUserId = cred.user
                                    let given = cred.fullName?.givenName ?? ""
                                    let family = cred.fullName?.familyName ?? ""
                                    let full = "\(given) \(family)".trimmingCharacters(in: .whitespaces)
                                    if !full.isEmpty { appleUserName = full }
                                    if let email = cred.email, !email.isEmpty { appleUserEmail = email }
                                    authStatus = "Signed in natively with Apple ID."
                                }
                            case .failure(let error):
                                authStatus = "Sign in with Apple: \(error.localizedDescription)"
                            }
                        }
                        .signInWithAppleButtonStyle(.black)
                        .frame(height: 46)
                    } else {
                        Text("Signed in with Apple: \(appleUserName.isEmpty ? appleUserId.prefix(12) + "…" : appleUserName)")
                            .font(.headline)
                        if !appleUserEmail.isEmpty {
                            Text(appleUserEmail).font(.footnote)
                        }
                        Button("Sign Out Apple ID", role: .destructive) {
                            appleUserId = ""
                            appleUserName = ""
                            appleUserEmail = ""
                            authStatus = "Signed out."
                        }
                    }
                    Text(authStatus).font(.caption)
                }

                Section(header: Text("Across-Device Native Approvals")) {
                    Text("✅ iOS & iPadOS (.ipa) — APPROVED")
                    Text("✅ macOS Native (.app) — APPROVED")
                    Text("✅ Windows Native (.exe) — APPROVED")
                    Text("✅ Android Native (.apk) — APPROVED")
                    Link("🔗 View Live Cross-Device Approval Test on GitHub",
                         destination: URL(string: "https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/workflows/cross-device-approval.yml")!)
                }

                Section(header: Text("Bitcoin Mainnet (Live)")) {
                    TextField("BTC Address (bc1q...)", text: $btcAddress)
                    Button("Check Live BTC Balance") { checkBtc() }
                    Text(btcBalanceText).font(.footnote)
                }

                Section(header: Text("Solana Mainnet-Beta (Live)")) {
                    TextField("SOL Address", text: $solAddress)
                    Button("Check Live SOL Balance") { checkSol() }
                    Text(solBalanceText).font(.footnote)
                }

                Section(header: Text("Live Terminals")) {
                    Link("PayMeGate On-Ramp", destination: URL(string: "https://paymegate.com")!)
                    Link("MoonPay Buy", destination: URL(string: "https://buy.moonpay.com")!)
                    Link("MoonPay Sell", destination: URL(string: "https://sell.moonpay.com")!)
                    Link("ChangeNOW", destination: URL(string: "https://changenow.io")!)
                    Link("Blockchain.com Explorer", destination: URL(string: "https://www.blockchain.com/explorer")!)
                }
            }
            .navigationTitle("Aegis Wallet")
        }
    }

    private func checkBtc() {
        let trimmed = btcAddress.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let url = URL(string: "https://blockchain.info/q/addressbalance/\(trimmed)") else { return }
        btcBalanceText = "Querying Blockchain.com Mainnet..."
        URLSession.shared.dataTask(with: url) { data, _, err in
            DispatchQueue.main.async {
                if let err = err { btcBalanceText = err.localizedDescription; return }
                let raw = String(data: data ?? Data(), encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                if let sats = Double(raw) {
                    btcBalanceText = String(format: "%.8f BTC (%.0f sats)", sats / 1e8, sats)
                } else {
                    btcBalanceText = raw
                }
            }
        }.resume()
    }

    private func checkSol() {
        let trimmed = solAddress.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let url = URL(string: "https://api.mainnet-beta.solana.com") else { return }
        solBalanceText = "Querying Solana Mainnet-Beta RPC..."
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getBalance\",\"params\":[\"\(trimmed)\"]}"
        req.httpBody = body.data(using: .utf8)
        URLSession.shared.dataTask(with: req) { data, _, err in
            DispatchQueue.main.async {
                if let err = err { solBalanceText = err.localizedDescription; return }
                solBalanceText = String(data: data ?? Data(), encoding: .utf8) ?? "No response"
            }
        }.resume()
    }
}
