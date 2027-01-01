import Foundation
import SwiftUI

/// Full Reactive ViewModel unifying Bitcoin (BIP-84 SegWit + PSBT), Solana (SLIP-0010 Ed25519),
/// Air-Gap Cold Vault QR signing, Trust Wallet V3 Keystore, Live Mainnet APIs, and 20-Method Ramp
/// across iPhone, iPad, and Mac.
@MainActor
public final class AegisWalletViewModel: ObservableObject {

    // MARK: - Wallet Identity & HD Derived Accounts
    @Published public var activeWallet: AegisCryptoEngine.WalletIdentity?
    @Published public var derivedBtcAccounts: [AegisBip32Bip39.BitcoinDerivedAccount] = []
    @Published public var derivedSolAccount: AegisBip32Bip39.SolanaDerivedKey?
    @Published public var accountZpub: String = ""

    // MARK: - Live Mainnet Balances, UTXOs, History & Market Quotes
    @Published public var btcSummary: AegisBitcoinMainnetApi.AddressSummary?
    @Published public var btcUtxos: [AegisBitcoinTxBuilder.Utxo] = []
    @Published public var btcTransactions: [AegisBitcoinMainnetApi.TransactionRecord] = []
    @Published public var btcFeeRecommendations: AegisAirGapProtocol.BitcoinFeeRecommendations = .fallback

    @Published public var solLamports: UInt64 = 0
    @Published public var solSignatures: [AegisSolanaMainnetRpc.SignatureRecord] = []
    @Published public var marketQuotes: AegisPayMeGateAndRampApi.MarketQuotes = .empty
    @Published public var syncStatus: String = "Ready for live Bitcoin & Solana Mainnet sync."
    @Published public var isRefreshing: Bool = false

    // MARK: - Outbound Send & Fee Policy State
    @Published public var sendAsset: String = "BTC"
    @Published public var sendRecipient: String = ""
    @Published public var sendAmountText: String = ""
    @Published public var sendMemoText: String = ""
    @Published public var selectedFeeTier: AegisAirGapProtocol.FeeTier = .normal
    @Published public var sendValidationMessage: String = "Enter recipient and amount to verify real on-chain balance."
    @Published public var preparedPsbtBase64: String = ""
    @Published public var preparedRawTxHex: String = ""
    @Published public var airGapQrFrames: [AegisAirGapProtocol.QRFrame] = []
    @Published public var activeQrFrameIndex: Int = 0
    @Published public var broadcastResultMessage: String = ""

    // MARK: - Cold Vault Offline Inspection & Signing
    @Published public var coldInputPayload: String = ""
    @Published public var coldInspectionSummary: AegisPsbt.InspectionSummary?
    @Published public var coldSignedOutputBase64: String = ""
    @Published public var coldStatusMessage: String = "Paste a BIP-174 PSBT (Base64) or AEGIS1 Air-Gap QR frame to inspect & sign offline."
    private let frameAssembler = AegisAirGapProtocol.FrameAssembler()

    // MARK: - Explorer Search State
    @Published public var explorerQuery: String = ""
    @Published public var explorerResultText: String = "Search any Bitcoin (bc1q / 1 / 3) or Solana address for live Mainnet balance & Blockchain.com link."
    @Published public var explorerOpenUrl: URL?

    // MARK: - On-Ramp / Off-Ramp State
    @Published public var rampAsset: String = "BTC"
    @Published public var rampFiatCurrency: String = "USD"
    @Published public var rampFiatAmountText: String = "100"
    @Published public var selectedPaymentMethodId: String = "apple_pay"
    @Published public var activeRampUrl: String = "https://paybox.sh"
    @Published public var rampStatusMessage: String = "Select Apple Pay, Google Pay, PayBox Plugin, or Buy/Sell terminal below."
    @Published public var applePayCapability: AegisPayBoxAndApplePayPlugin.ApplePayCapabilityStatus = AegisPayBoxAndApplePayPlugin.shared.detectApplePayCapability()

    // MARK: - Trust Wallet V3 Keystore Export Verification
    @Published public var exportedKeystorePreview: String = ""

    public init() {}

    public var btcBalanceDouble: Double {
        btcSummary?.totalBtc ?? 0.0
    }

    public var solBalanceDouble: Double {
        Double(solLamports) / Double(AegisSolanaTransaction.lamportsPerSol)
    }

    public var totalPortfolioUsd: Double {
        (btcBalanceDouble * marketQuotes.btcUsd) + (solBalanceDouble * marketQuotes.solUsd)
    }

    public var primaryBtcAddress: String {
        derivedBtcAccounts.first?.segWitAddress ?? activeWallet?.btcAddress ?? ""
    }

    public var primarySolAddress: String {
        derivedSolAccount?.addressBase58 ?? activeWallet?.solAddress ?? ""
    }

    // MARK: - Derive Real BIP-84 (BTC) & SLIP-0010 (SOL) Accounts from Wallet Mnemonic

    public func bindWallet(_ identity: AegisCryptoEngine.WalletIdentity) {
        self.activeWallet = identity
        let seed = AegisBip32Bip39.mnemonicToSeed(identity.mnemonic)

        var btcList: [AegisBip32Bip39.BitcoinDerivedAccount] = []
        for idx in UInt32(0)..<UInt32(5) {
            if let acc = try? AegisBip32Bip39.deriveBitcoinSegWitAccount(seed: seed, account: 0, change: 0, index: idx) {
                btcList.append(acc)
            }
        }
        self.derivedBtcAccounts = btcList

        if let master = try? AegisBip32Bip39.ExtendedPrivateKey.master(seed: seed),
           let acctNode = try? master.derivePath("m/84'/0'/0'") {
            self.accountZpub = acctNode.serializePublic(versionBytes: 0x04B24746)
        }
        if let sol = try? AegisBip32Bip39.deriveSolanaKey(seed: seed, accountIndex: 0) {
            self.derivedSolAccount = sol
        }
    }

    // MARK: - Live Mainnet Refresh (BTC + SOL + Fees + Prices)

    public func refreshAllLiveMainnetData() async {
        let btcAddr = primaryBtcAddress
        let solAddr = primarySolAddress
        guard !btcAddr.isEmpty || !solAddr.isEmpty else { return }

        isRefreshing = true
        syncStatus = "Syncing live Bitcoin Mainnet (Mempool/Blockchain.com) & Solana RPC..."

        async let quotesTask = AegisPayMeGateAndRampApi.shared.fetchLiveMarketQuotes()
        async let feesTask = AegisBitcoinMainnetApi.shared.fetchRecommendedFees()

        if !btcAddr.isEmpty {
            if let summary = try? await AegisBitcoinMainnetApi.shared.fetchAddressSummary(address: btcAddr) {
                self.btcSummary = summary
            }
            if let utxos = try? await AegisBitcoinMainnetApi.shared.fetchUtxos(address: btcAddr) {
                self.btcUtxos = utxos
            }
            if let txs = try? await AegisBitcoinMainnetApi.shared.fetchTransactions(address: btcAddr) {
                self.btcTransactions = txs
            }
        }

        if !solAddr.isEmpty {
            if let lamports = try? await AegisSolanaMainnetRpc.shared.getBalanceLamports(address: solAddr) {
                self.solLamports = lamports
            }
            if let sigs = try? await AegisSolanaMainnetRpc.shared.getSignaturesForAddress(address: solAddr) {
                self.solSignatures = sigs
            }
        }

        self.marketQuotes = await quotesTask
        self.btcFeeRecommendations = await feesTask
        self.isRefreshing = false
        let fmt = DateFormatter()
        fmt.timeStyle = .medium
        self.syncStatus = "Live Mainnet synced at \(fmt.string(from: Date())) • BTC: \(String(format: "$%.2f", marketQuotes.btcUsd)) • SOL: \(String(format: "$%.2f", marketQuotes.solUsd))"
    }

    // MARK: - Apply Scanned or Pasted BIP-21 / Solana Pay URI

    public func applyPaymentUri(_ rawText: String) {
        do {
            let parsed = try AegisAirGapProtocol.parsePaymentUri(rawText)
            sendAsset = parsed.asset
            sendRecipient = parsed.address
            if let amt = parsed.amount {
                sendAmountText = String(format: "%.8f", amt)
            }
            if let memo = parsed.memo ?? parsed.message {
                sendMemoText = memo
            }
            sendValidationMessage = "✅ Parsed valid \(parsed.asset) payment URI."
        } catch {
            sendValidationMessage = "❌ \(error.localizedDescription)"
        }
    }

    // MARK: - Verify Balance & Build Real SegWit PSBT / Solana Transaction

    public func prepareOutboundTransaction(isColdVaultAirGap: Bool) async {
        preparedPsbtBase64 = ""
        preparedRawTxHex = ""
        airGapQrFrames = []
        broadcastResultMessage = ""

        let recipient = sendRecipient.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let reqAmount = Double(sendAmountText.trimmingCharacters(in: .whitespacesAndNewlines)), reqAmount > 0 else {
            sendValidationMessage = "❌ DENIED: Enter a positive \(sendAsset) amount."
            return
        }

        if sendAsset == "BTC" {
            guard AegisBitcoinAddress.isValid(recipient) else {
                sendValidationMessage = "❌ DENIED: Invalid Bitcoin address (\(recipient))."
                return
            }
            let reqSats = UInt64(llround(reqAmount * 100_000_000.0))
            let availSats = btcSummary?.totalSatoshis ?? 0
            guard availSats > 0 && reqSats <= availSats && !btcUtxos.isEmpty else {
                sendValidationMessage = "❌ DENIED (0 / Insufficient Confirmed UTXOs): Available \(btcBalanceDouble) BTC (\(availSats) sats), Requested \(reqAmount) BTC."
                return
            }
            let feeRate = btcFeeRecommendations.rate(for: selectedFeeTier)
            do {
                let plan = try AegisBitcoinTxBuilder.buildUnsignedP2WPKHTransaction(
                    utxos: btcUtxos,
                    recipientAddress: recipient,
                    amountSatoshis: reqSats,
                    changeAddress: primaryBtcAddress,
                    feeRateSatPerVByte: feeRate
                )
                let psbt = try AegisPsbt.createFromPlan(plan)
                let psbtB64 = AegisPsbt.encodeBase64(psbt)
                preparedPsbtBase64 = psbtB64

                let envelope = AegisAirGapProtocol.AirGapEnvelope(
                    kind: .unsignedPsbt,
                    payloadData: AegisPsbt.serialize(psbt),
                    note: "Send \(reqSats) sats to \(recipient)"
                )
                airGapQrFrames = (try? AegisAirGapProtocol.encodeToQRFrames(envelope: envelope)) ?? []
                activeQrFrameIndex = 0

                if !isColdVaultAirGap, let privKey = derivedBtcAccounts.first?.privateKey32 {
                    let signedTx = try AegisBitcoinTxBuilder.signP2WPKHTransaction(plan: plan, privateKey32: privKey)
                    preparedRawTxHex = signedTx.serializeSegWit().aegisHex
                    sendValidationMessage = "✅ APPROVED & SIGNED SegWit TX (Fee: \(plan.feeSatoshis) sats • \(plan.estimatedVSize) vB • TXID: \(signedTx.txidHex.prefix(16))…)."
                } else {
                    sendValidationMessage = "✅ APPROVED PSBT Ready for Cold Vault Air-Gap Signing (Fee: \(plan.feeSatoshis) sats • \(airGapQrFrames.count) QR frame(s))."
                }
            } catch {
                sendValidationMessage = "❌ DENIED: \(error.localizedDescription)"
            }
        } else {
            guard AegisSolanaTransaction.PublicKey.isValid(recipient) else {
                sendValidationMessage = "❌ DENIED: Invalid Solana Base58 address."
                return
            }
            let reqLamports = UInt64(llround(reqAmount * Double(AegisSolanaTransaction.lamportsPerSol)))
            guard solLamports >= reqLamports + AegisSolanaTransaction.baseTransactionFeeLamports else {
                sendValidationMessage = "❌ DENIED (0 / Insufficient SOL): Available \(AegisSolanaTransaction.formatSol(lamports: solLamports)), Requested \(reqAmount) SOL + 0.000005 SOL fee."
                return
            }
            do {
                let bh = try await AegisSolanaMainnetRpc.shared.getLatestBlockhash()
                guard let solPriv = derivedSolAccount?.privateKeySeed32 else {
                    sendValidationMessage = "❌ Solana private key unavailable."
                    return
                }
                let signed = try AegisSolanaTransaction.buildAndSignTransfer(
                    privateKeySeed32: solPriv,
                    toAddress: recipient,
                    lamports: reqLamports,
                    recentBlockhashBase58: bh.blockhash,
                    memo: sendMemoText,
                    availableBalanceLamports: solLamports
                )
                preparedRawTxHex = signed.base64Wire
                let envelope = AegisAirGapProtocol.AirGapEnvelope(
                    kind: .signedSolana,
                    payloadData: signed.serializeWire(),
                    note: "SOL transfer \(reqAmount) SOL -> \(recipient)"
                )
                airGapQrFrames = (try? AegisAirGapProtocol.encodeToQRFrames(envelope: envelope)) ?? []
                activeQrFrameIndex = 0
                sendValidationMessage = "✅ APPROVED & SIGNED Solana Ed25519 TX (Sig: \(signed.primarySignatureBase58.prefix(18))…)."
            } catch {
                sendValidationMessage = "❌ Solana build failed: \(error.localizedDescription)"
            }
        }
    }

    public func broadcastPreparedTransaction() async {
        guard !preparedRawTxHex.isEmpty else {
            broadcastResultMessage = "No signed transaction ready to broadcast."
            return
        }
        if sendAsset == "BTC" {
            do {
                let txid = try await AegisBitcoinMainnetApi.shared.broadcastTransaction(rawHex: preparedRawTxHex)
                broadcastResultMessage = "✅ Broadcast LIVE on Bitcoin Mainnet! TXID: \(txid)"
            } catch {
                broadcastResultMessage = "❌ Broadcast rejected: \(error.localizedDescription)"
            }
        } else {
            do {
                let sig = try await AegisSolanaMainnetRpc.shared.sendTransaction(base64WireTx: preparedRawTxHex)
                broadcastResultMessage = "✅ Broadcast LIVE on Solana Mainnet-Beta! Signature: \(sig)"
            } catch {
                broadcastResultMessage = "❌ Broadcast rejected: \(error.localizedDescription)"
            }
        }
    }

    // MARK: - Cold Vault Offline PSBT Inspection & Signing

    public func inspectAndSignColdPayload(performSign: Bool) {
        let input = coldInputPayload.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !input.isEmpty else {
            coldStatusMessage = "Paste an unsigned BIP-174 PSBT (Base64) or AEGIS1 Air-Gap QR frame."
            return
        }

        var rawPsbtData: Data?
        if input.hasPrefix("AEGIS1:") {
            do {
                let done = try frameAssembler.addFrame(input)
                if !done {
                    coldStatusMessage = "Captured Air-Gap QR frame \(frameAssembler.receivedCount)/\(frameAssembler.expectedTotal). Scan next frame."
                    return
                }
                let env = try frameAssembler.assembleEnvelope()
                rawPsbtData = env.decodedPayload
                frameAssembler.reset()
            } catch {
                coldStatusMessage = "❌ Air-Gap QR error: \(error.localizedDescription)"
                return
            }
        } else {
            rawPsbtData = Data(base64Encoded: input)
        }

        guard let psbtBytes = rawPsbtData else {
            coldStatusMessage = "❌ Payload is neither valid AEGIS1 QR frame nor Base64 PSBT."
            return
        }

        do {
            let doc = try AegisPsbt.deserialize(psbtBytes)
            let summary = AegisPsbt.inspect(doc)
            self.coldInspectionSummary = summary
            if performSign {
                guard let priv = derivedBtcAccounts.first?.privateKey32 else {
                    coldStatusMessage = "❌ Cold Vault key not loaded."
                    return
                }
                let signedDoc = try AegisPsbt.signP2WPKH(doc, privateKey32: priv)
                self.coldSignedOutputBase64 = AegisPsbt.encodeBase64(signedDoc)
                self.coldInspectionSummary = AegisPsbt.inspect(signedDoc)
                self.coldStatusMessage = "✅ Signed offline inside Cold Vault! Transfer signed PSBT back to Hot Wallet to broadcast."
            } else {
                self.coldStatusMessage = "✅ Verified offline PSBT: \(summary.inputCount) input(s), \(summary.outputCount) output(s), Fee: \(summary.feeSatoshis) sats."
            }
        } catch {
            coldStatusMessage = "❌ PSBT parse/sign failed: \(error.localizedDescription)"
        }
    }

    // MARK: - Live Blockchain.com Explorer Lookup

    public func runExplorerSearch() async {
        let q = explorerQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }

        if AegisBitcoinAddress.isValid(q) {
            explorerOpenUrl = AegisBitcoinMainnetApi.explorerAddressUrl(q)
            explorerResultText = "Querying live Bitcoin Mainnet balance for \(q)..."
            if let summary = try? await AegisBitcoinMainnetApi.shared.fetchAddressSummary(address: q) {
                explorerResultText = "✅ BTC Address Verified • Balance: \(String(format: "%.8f BTC", summary.totalBtc)) (\(summary.confirmedSatoshis) sats confirmed) • \(summary.transactionCount) TXs"
            } else {
                explorerResultText = "Valid Bitcoin address. Tap Open on Blockchain.com Explorer."
            }
        } else if AegisSolanaTransaction.PublicKey.isValid(q) {
            explorerOpenUrl = AegisSolanaMainnetRpc.explorerAddressUrl(q)
            explorerResultText = "Querying live Solana Mainnet-Beta balance for \(q)..."
            if let lamports = try? await AegisSolanaMainnetRpc.shared.getBalanceLamports(address: q) {
                explorerResultText = "✅ SOL Address Verified • Balance: \(AegisSolanaTransaction.formatSol(lamports: lamports)) (\(lamports) lamports)"
            } else {
                explorerResultText = "Valid Solana address. Tap Open on Blockchain.com Explorer."
            }
        } else if q.count == 64 && AegisHashUtils.hexDecode(q) != nil {
            explorerOpenUrl = AegisBitcoinMainnetApi.explorerTransactionUrl(q)
            explorerResultText = "✅ 64-char Bitcoin TXID detected. Tap Open on Blockchain.com Explorer."
        } else {
            explorerOpenUrl = URL(string: "https://www.blockchain.com/explorer/search?search=\(q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q)")
            explorerResultText = "Ready to search '\(q)' on Blockchain.com Explorer."
        }
    }

    // MARK: - Live Ramp Launcher

    public func launchRamp(provider: AegisPayMeGateAndRampApi.RampProvider) async {
        let addr = rampAsset == "BTC" ? primaryBtcAddress : primarySolAddress
        let amt = Double(rampFiatAmountText) ?? 100.0

        switch provider {
        case .applePay:
            applePayCapability = AegisPayBoxAndApplePayPlugin.shared.detectApplePayCapability()
            _ = AegisPayBoxAndApplePayPlugin.shared.buildApplePayRequest(asset: rampAsset, fiatCurrency: rampFiatCurrency, fiatAmount: amt)
            activeRampUrl = AegisPayBoxAndApplePayPlugin.buildMoonPayApplePayUrl(asset: rampAsset, walletAddress: addr, fiatCurrency: rampFiatCurrency, fiatAmount: amt)
            rampStatusMessage = "✅ Apple Pay (\(applePayCapability.statusLabel)) • MoonPay \(rampAsset) On-Ramp ready."

        case .googlePay:
            activeRampUrl = AegisPayBoxAndApplePayPlugin.buildMoonPayGooglePayUrl(asset: rampAsset, walletAddress: addr, fiatCurrency: rampFiatCurrency, fiatAmount: amt)
            rampStatusMessage = "✅ Google Pay • MoonPay \(rampAsset) On-Ramp opened."

        case .payBox:
            let pbStatus = await AegisPayBoxAndApplePayPlugin.shared.checkPayBoxPluginStatus()
            activeRampUrl = AegisPayBoxAndApplePayPlugin.payBoxAppUrl
            rampStatusMessage = pbStatus.portalReachable
                ? "✅ PayBox Plugin connected (paybox.sh • \(pbStatus.mcpEndpoint))."
                : "PayBox Plugin opened (paybox.sh)."

        case .payMeGate:
            rampStatusMessage = "Fetching live PayMeGate checkout via public relay..."
            let res = await AegisPayMeGateAndRampApi.shared.requestLivePayMeGateCheckout(
                asset: rampAsset,
                walletAddress: addr,
                fiatCurrency: rampFiatCurrency,
                fiatAmount: amt,
                paymentMethodId: selectedPaymentMethodId,
                marketQuotes: marketQuotes
            )
            activeRampUrl = res.checkoutUrl
            rampStatusMessage = "✅ \(res.provider): ~\(String(format: "%.6f", res.estimatedCryptoAmount)) \(rampAsset) for \(String(format: "%.2f", amt)) \(rampFiatCurrency)."

        case .moonPayBuy:
            activeRampUrl = AegisPayMeGateAndRampApi.buildMoonPayBuyUrl(asset: rampAsset, walletAddress: addr, fiatCurrency: rampFiatCurrency, fiatAmount: amt)
            rampStatusMessage = "✅ Opened live MoonPay Buy terminal for \(rampAsset)."

        case .moonPaySell:
            activeRampUrl = AegisPayMeGateAndRampApi.buildMoonPaySellUrl(asset: rampAsset, refundAddress: addr, fiatCurrency: rampFiatCurrency)
            rampStatusMessage = "✅ Opened live MoonPay Sell (Off-Ramp) terminal for \(rampAsset)."

        case .changeNowSell:
            activeRampUrl = AegisPayMeGateAndRampApi.buildChangeNowSellUrl(asset: rampAsset, fiatCurrency: rampFiatCurrency)
            rampStatusMessage = "✅ Opened live ChangeNOW Off-Ramp terminal (\(rampAsset) → \(rampFiatCurrency))."

        case .blockchainExplorer:
            activeRampUrl = "https://www.blockchain.com/explorer"
            rampStatusMessage = "✅ Opened live Blockchain.com Explorer."
        }
    }

    // MARK: - Trust Wallet V3 Keystore Export Preview (Encrypted)

    public func generateEncryptedKeystorePreview(passkeySecret: String) {
        guard let w = activeWallet else { return }
        let accounts: [AegisTrustWalletKeystore.ActiveAccount] = [
            AegisTrustWalletKeystore.ActiveAccount(
                address: primaryBtcAddress,
                derivationPath: "m/84'/0'/0'/0/0",
                coin: 0,
                publicKey: derivedBtcAccounts.first?.compressedPublicKey33.aegisHex ?? ""
            ),
            AegisTrustWalletKeystore.ActiveAccount(
                address: primarySolAddress,
                derivationPath: "m/44'/501'/0'/0'",
                coin: 501,
                publicKey: derivedSolAccount?.publicKey32.aegisHex ?? ""
            )
        ]
        if let json = try? AegisTrustWalletKeystore.encryptV3GCM(
            mnemonic: w.mnemonic,
            passkeySecret: passkeySecret.isEmpty ? "aegis_apple_passkey" : passkeySecret,
            walletName: "Main_Wallet_1",
            accounts: accounts,
            iterations: 50_000
        ) {
            exportedKeystorePreview = json
        }
    }
}
