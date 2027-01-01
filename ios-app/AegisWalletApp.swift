import SwiftUI

@main
struct AegisWalletApp: App {
    var body: some Scene {
        WindowGroup {
            AegisWalletRootView()
        }
    }
}

struct AegisWalletRootView: View {
    @State private var btcAddress = ""
    @State private var btcBalanceText = "Enter a BTC address to query Blockchain.com Mainnet."
    @State private var solAddress = ""
    @State private var solBalanceText = "Enter a SOL address to query Solana Mainnet-Beta."

    var body: some View {
        NavigationView {
            Form {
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
            .navigationTitle("Aegis Wallet iOS")
        }
    }

    private func checkBtc() {
        guard let url = URL(string: "https://blockchain.info/q/addressbalance/\(btcAddress.trimmingCharacters(in: .whitespaces))") else { return }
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
        guard let url = URL(string: "https://api.mainnet-beta.solana.com") else { return }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"getBalance\",\"params\":[\"\(solAddress.trimmingCharacters(in: .whitespaces))\"]}"
        req.httpBody = body.data(using: .utf8)
        URLSession.shared.dataTask(with: req) { data, _, err in
            DispatchQueue.main.async {
                if let err = err { solBalanceText = err.localizedDescription; return }
                solBalanceText = String(data: data ?? Data(), encoding: .utf8) ?? "No response"
            }
        }.resume()
    }
}
