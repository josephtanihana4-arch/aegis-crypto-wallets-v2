import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Advanced SwiftUI Views providing full 1:1 Android APK feature parity across iPhone, iPad, and Mac:
/// Portfolio Dashboard, Transaction History, Blockchain.com Explorer, 20-Method Ramp Payment Picker,
/// HD Multi-Address Book, and 1-Tap Hide Keyboard Bar on iOS/iPadOS.
public struct AegisPortfolioDashboardCard: View {
    @ObservedObject var viewModel: AegisWalletViewModel
    let walletMode: String
    let deviceShort: String

    public var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Total Portfolio Value")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Text(String(format: "$%.2f USD", viewModel.totalPortfolioUsd))
                        .font(.title).bold()
                }
                Spacer()
                Text(walletMode)
                    .font(.caption2).bold()
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(walletMode.contains("COLD") ? Color.blue.opacity(0.2) : Color.orange.opacity(0.2))
                    .cornerRadius(8)
            }

            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("BTC Live Spot").font(.caption2).foregroundStyle(.secondary)
                    Text(viewModel.marketQuotes.btcUsd > 0 ? String(format: "$%.2f", viewModel.marketQuotes.btcUsd) : "Syncing...")
                        .font(.caption).bold()
                }
                Divider().frame(height: 24)
                VStack(alignment: .leading, spacing: 2) {
                    Text("SOL Live Spot").font(.caption2).foregroundStyle(.secondary)
                    Text(viewModel.marketQuotes.solUsd > 0 ? String(format: "$%.2f", viewModel.marketQuotes.solUsd) : "Syncing...")
                        .font(.caption).bold()
                }
                Divider().frame(height: 24)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Apple Device").font(.caption2).foregroundStyle(.secondary)
                    Text(deviceShort).font(.caption).bold()
                }
            }

            Text(viewModel.syncStatus)
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 4)
    }
}

public struct AegisTransactionHistorySection: View {
    @ObservedObject var viewModel: AegisWalletViewModel

    public var body: some View {
        Section(header: Text("Live Mainnet Transaction History")) {
            if viewModel.btcTransactions.isEmpty && viewModel.solSignatures.isEmpty {
                Text("No on-chain transactions yet for your derived BTC/SOL addresses.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(viewModel.btcTransactions.prefix(8)) { tx in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("BTC • \(tx.netSatoshis >= 0 ? "+" : "")\(String(format: "%.8f", Double(tx.netSatoshis) / 1e8)) BTC")
                                .font(.caption).bold()
                                .foregroundStyle(tx.netSatoshis >= 0 ? .green : .orange)
                            Text("TXID: \(tx.txid.prefix(18))… • \(tx.confirmed ? "Confirmed" : "Mempool")")
                                .font(.system(.caption2, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        if let url = tx.explorerUrl {
                            Link("View", destination: url).font(.caption2)
                        }
                    }
                }
                ForEach(viewModel.solSignatures.prefix(8)) { sig in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("SOL • \(sig.succeeded ? "Confirmed" : "Failed") (Slot \(sig.slot))")
                                .font(.caption).bold()
                                .foregroundStyle(sig.succeeded ? .green : .red)
                            Text("Sig: \(sig.signature.prefix(18))…")
                                .font(.system(.caption2, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        if let url = sig.explorerUrl {
                            Link("View", destination: url).font(.caption2)
                        }
                    }
                }
            }
        }
    }
}

public struct AegisBlockchainExplorerView: View {
    @ObservedObject var viewModel: AegisWalletViewModel

    public var body: some View {
        Section(header: Text("🔍 Blockchain.com Live Mainnet Explorer")) {
            TextField("Paste BTC / SOL Address or 64-char TXID", text: $viewModel.explorerQuery)
                .font(.system(.caption, design: .monospaced))
            HStack {
                Button("🔍 Inspect Live On-Chain") {
                    Task { await viewModel.runExplorerSearch() }
                }
                .buttonStyle(.borderedProminent)
                if let url = viewModel.explorerOpenUrl {
                    Link("Open Blockchain.com ↗", destination: url)
                        .font(.caption)
                }
            }
            Text(viewModel.explorerResultText)
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }
}

public struct AegisPaymentChoicePanel: View {
    @ObservedObject var viewModel: AegisWalletViewModel
    let onSelectRampUrl: (String) -> Void

    public var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Picker("Asset", selection: $viewModel.rampAsset) {
                    Text("BTC").tag("BTC")
                    Text("SOL").tag("SOL")
                }
                .pickerStyle(.segmented)

                Picker("Fiat", selection: $viewModel.rampFiatCurrency) {
                    ForEach(AegisPayMeGateAndRampApi.supportedFiatCurrencies, id: \.self) { cur in
                        Text(cur).tag(cur)
                    }
                }
                .frame(maxWidth: 105)
            }

            HStack {
                TextField("Amount (\(viewModel.rampFiatCurrency))", text: $viewModel.rampFiatAmountText)
                    .textFieldStyle(.roundedBorder)
                #if canImport(UIKit)
                Button("⌨️ Hide") {
                    UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
                }
                .buttonStyle(.bordered)
                #endif
            }

            HStack(spacing: 6) {
                Text(viewModel.applePayCapability.statusLabel)
                    .font(.caption2).bold()
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Color.green.opacity(0.2))
                    .cornerRadius(6)
                Text("PAYBOX • GOOGLE PAY")
                    .font(.caption2).bold()
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Color.purple.opacity(0.2))
                    .cornerRadius(6)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(AegisPayMeGateAndRampApi.RampProvider.allCases) { provider in
                        Button(provider.rawValue) {
                            Task {
                                await viewModel.launchRamp(provider: provider)
                                onSelectRampUrl(viewModel.activeRampUrl)
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .font(.caption)
                    }
                }
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(AegisPayMeGateAndRampApi.all20PaymentMethods) { method in
                        Button(method.title) {
                            viewModel.selectedPaymentMethodId = method.id
                            Task {
                                await viewModel.launchRamp(provider: method.provider)
                                onSelectRampUrl(viewModel.activeRampUrl)
                            }
                        }
                        .font(.caption2)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(viewModel.selectedPaymentMethodId == method.id ? Color.accentColor.opacity(0.28) : Color.secondary.opacity(0.14))
                        .cornerRadius(8)
                    }
                }
            }

            Text(viewModel.rampStatusMessage)
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
        .padding(.horizontal)
    }
}

public struct AegisHdAddressBookView: View {
    @ObservedObject var viewModel: AegisWalletViewModel
    let onCopy: (String) -> Void

    public var body: some View {
        Section(header: Text("BIP-84 Bitcoin & SLIP-0010 Solana HD Accounts")) {
            if !viewModel.accountZpub.isEmpty {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Account Watch-Only zpub (m/84'/0'/0')").font(.caption2).bold()
                    Text(viewModel.accountZpub)
                        .font(.system(.caption2, design: .monospaced))
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
            }
            ForEach(viewModel.derivedBtcAccounts, id: \.derivationPath) { acc in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("BTC #\(acc.index) • \(acc.derivationPath)").font(.caption2).bold()
                        Text(acc.segWitAddress).font(.system(.caption2, design: .monospaced))
                    }
                    Spacer()
                    Button("Copy") { onCopy(acc.segWitAddress) }
                        .font(.caption2)
                        .buttonStyle(.bordered)
                }
            }
            if let sol = viewModel.derivedSolAccount {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("SOL #0 • \(sol.derivationPath)").font(.caption2).bold()
                        Text(sol.addressBase58).font(.system(.caption2, design: .monospaced))
                    }
                    Spacer()
                    Button("Copy") { onCopy(sol.addressBase58) }
                        .font(.caption2)
                        .buttonStyle(.bordered)
                }
            }
        }
    }
}
