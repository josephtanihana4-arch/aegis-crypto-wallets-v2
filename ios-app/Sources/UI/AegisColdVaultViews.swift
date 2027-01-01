import SwiftUI

/// Offline Cold Vault Air-Gap PSBT Inspector, ECDSA Signer, Multipart QR Pager,
/// and Trust Wallet V3 Encrypted Keystore Verifier for iPhone, iPad, and Mac.
public struct AegisColdVaultSignerSection: View {
    @ObservedObject var viewModel: AegisWalletViewModel
    let passkeySecret: String
    let onCopy: (String) -> Void

    public var body: some View {
        Group {
            Section(header: Text("❄️ Cold Vault Air-Gapped PSBT Inspector & Offline Signer")) {
                TextField("Paste Unsigned PSBT (Base64) or AEGIS1 QR Frame", text: $viewModel.coldInputPayload)
                    .font(.system(.caption, design: .monospaced))

                HStack {
                    Button("🔍 Inspect Offline") {
                        viewModel.inspectAndSignColdPayload(performSign: false)
                    }
                    .buttonStyle(.bordered)

                    Button("✍️ Sign Offline (ECDSA)") {
                        viewModel.inspectAndSignColdPayload(performSign: true)
                    }
                    .buttonStyle(.borderedProminent)
                }

                if let summary = viewModel.coldInspectionSummary {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("TXID Preview: \(summary.txidPreview.prefix(20))…")
                            .font(.system(.caption2, design: .monospaced))
                        Text("Inputs: \(summary.inputCount) (\(summary.totalInputSatoshis) sats) • Outputs: \(summary.outputCount) (\(summary.totalOutputSatoshis) sats)")
                            .font(.caption2)
                        Text("Network Fee: \(summary.feeSatoshis) sats • Signed Inputs: \(summary.signedInputCount)/\(summary.inputCount)")
                            .font(.caption2).bold()
                            .foregroundStyle(.orange)
                        ForEach(Array(summary.recipients.enumerated()), id: \.offset) { idx, rec in
                            Text("Out #\(idx): \(rec.address.prefix(22))… → \(rec.satoshis) sats")
                                .font(.system(.caption2, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)
                }

                if !viewModel.coldSignedOutputBase64.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Signed BIP-174 PSBT (Transfer to Hot Wallet to Broadcast):")
                            .font(.caption2).bold().foregroundStyle(.green)
                        Text(String(viewModel.coldSignedOutputBase64.prefix(120)) + "…")
                            .font(.system(.caption2, design: .monospaced))
                        Button("📋 Copy Signed PSBT Base64") {
                            onCopy(viewModel.coldSignedOutputBase64)
                        }
                        .buttonStyle(.bordered)
                    }
                }

                Text(viewModel.coldStatusMessage)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }

            Section(header: Text("🔐 Trust Wallet V3 Keystore (AES-256-GCM Encrypted Export)")) {
                Button("Generate Encrypted Main_Wallet_1 JSON") {
                    viewModel.generateEncryptedKeystorePreview(passkeySecret: passkeySecret)
                }
                .buttonStyle(.bordered)

                if !viewModel.exportedKeystorePreview.isEmpty {
                    Text(String(viewModel.exportedKeystorePreview.prefix(260)) + "…")
                        .font(.system(.caption2, design: .monospaced))
                        .foregroundStyle(.secondary)
                    Button("📋 Copy Encrypted Trust Wallet V3 JSON") {
                        onCopy(viewModel.exportedKeystorePreview)
                    }
                    .buttonStyle(.bordered)
                }
            }
        }
    }
}

public struct AegisAirGapQrPagerView: View {
    @ObservedObject var viewModel: AegisWalletViewModel

    public var body: some View {
        if !viewModel.airGapQrFrames.isEmpty {
            let safeIndex = min(viewModel.activeQrFrameIndex, viewModel.airGapQrFrames.count - 1)
            let frame = viewModel.airGapQrFrames[safeIndex]
            VStack(spacing: 8) {
                Text("Air-Gap QR Frame \(frame.index) of \(frame.total) • Session \(frame.sessionId)")
                    .font(.caption).bold()
                SquareQRCodeView(payload: frame.serialized)
                if viewModel.airGapQrFrames.count > 1 {
                    HStack {
                        Button("◀ Previous") {
                            viewModel.activeQrFrameIndex = max(0, safeIndex - 1)
                        }
                        .disabled(safeIndex == 0)
                        Spacer()
                        Button("Next ▶") {
                            viewModel.activeQrFrameIndex = min(viewModel.airGapQrFrames.count - 1, safeIndex + 1)
                        }
                        .disabled(safeIndex >= viewModel.airGapQrFrames.count - 1)
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding(.vertical, 6)
        }
    }
}
