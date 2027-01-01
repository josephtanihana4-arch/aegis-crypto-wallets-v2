import SwiftUI
import AVFoundation

#if canImport(UIKit)
import UIKit

/// Real AVFoundation Square QR Code Camera Scanner for iPhone and iPad
/// supporting BIP-21 (`bitcoin:`), Solana Pay (`solana:`), raw BTC/SOL addresses, and `AEGIS1:` Air-Gap QR frames.
public struct AegisCameraQrScannerView: UIViewControllerRepresentable {
    public let onScanned: (String) -> Void
    public let onCancel: () -> Void

    public init(onScanned: @escaping (String) -> Void, onCancel: @escaping () -> Void) {
        self.onScanned = onScanned
        self.onCancel = onCancel
    }

    public func makeUIViewController(context: Context) -> ScannerViewController {
        let vc = ScannerViewController()
        vc.onScanned = onScanned
        vc.onCancel = onCancel
        return vc
    }

    public func updateUIViewController(_ uiViewController: ScannerViewController, context: Context) {}

    public final class ScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
        var onScanned: ((String) -> Void)?
        var onCancel: (() -> Void)?

        private let captureSession = AVCaptureSession()
        private var previewLayer: AVCaptureVideoPreviewLayer?
        private let guideBox = UIView()
        private let statusLabel = UILabel()
        private var didEmitResult = false

        public override func viewDidLoad() {
            super.viewDidLoad()
            view.backgroundColor = .black
            configureCamera()
            configureOverlay()
        }

        public override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            previewLayer?.frame = view.bounds
            let side = min(view.bounds.width, view.bounds.height) * 0.68
            guideBox.frame = CGRect(
                x: (view.bounds.width - side) / 2,
                y: (view.bounds.height - side) / 2,
                width: side,
                height: side
            )
            statusLabel.frame = CGRect(x: 20, y: guideBox.frame.maxY + 18, width: view.bounds.width - 40, height: 44)
        }

        public override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            if captureSession.isRunning {
                captureSession.stopRunning()
            }
        }

        private func configureCamera() {
            guard let device = AVCaptureDevice.default(for: .video),
                  let input = try? AVCaptureDeviceInput(device: device),
                  captureSession.canAddInput(input) else {
                statusLabel.text = "Camera unavailable — paste QR address/URI manually."
                return
            }
            captureSession.addInput(input)

            let output = AVCaptureMetadataOutput()
            guard captureSession.canAddOutput(output) else { return }
            captureSession.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)
            output.metadataObjectTypes = [.qr]

            let preview = AVCaptureVideoPreviewLayer(session: captureSession)
            preview.videoGravity = .resizeAspectFill
            view.layer.addSublayer(preview)
            previewLayer = preview

            DispatchQueue.global(qos: .userInitiated).async { [weak self] in
                self?.captureSession.startRunning()
            }
        }

        private func configureOverlay() {
            guideBox.layer.borderColor = UIColor.systemGreen.cgColor
            guideBox.layer.borderWidth = 3
            guideBox.layer.cornerRadius = 14
            guideBox.backgroundColor = .clear
            view.addSubview(guideBox)

            statusLabel.text = "Align square QR code inside the green frame"
            statusLabel.textColor = .white
            statusLabel.textAlignment = .center
            statusLabel.font = .systemFont(ofSize: 14, weight: .semibold)
            statusLabel.numberOfLines = 2
            view.addSubview(statusLabel)

            let closeBtn = UIButton(type: .system)
            closeBtn.setTitle("Close", for: .normal)
            closeBtn.setTitleColor(.white, for: .normal)
            closeBtn.backgroundColor = UIColor.black.withAlphaComponent(0.65)
            closeBtn.layer.cornerRadius = 10
            closeBtn.frame = CGRect(x: 20, y: 54, width: 84, height: 38)
            closeBtn.addTarget(self, action: #selector(handleClose), for: .touchUpInside)
            view.addSubview(closeBtn)
        }

        @objc private func handleClose() {
            captureSession.stopRunning()
            onCancel?()
        }

        public func metadataOutput(
            _ output: AVCaptureMetadataOutput,
            didOutput metadataObjects: [AVMetadataObject],
            from connection: AVCaptureConnection
        ) {
            guard !didEmitResult,
                  let readable = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
                  let val = readable.stringValue, !val.isEmpty else { return }
            didEmitResult = true
            captureSession.stopRunning()
            onScanned?(val)
        }
    }
}
#else
/// macOS Paste / QR Payload Input Fallback Sheet (since Macs scan or paste QR URIs directly).
public struct AegisCameraQrScannerView: View {
    public let onScanned: (String) -> Void
    public let onCancel: () -> Void
    @State private var pastedPayload = ""

    public init(onScanned: @escaping (String) -> Void, onCancel: @escaping () -> Void) {
        self.onScanned = onScanned
        self.onCancel = onCancel
    }

    public var body: some View {
        VStack(spacing: 14) {
            Text("Scan / Paste BTC, SOL, or Air-Gap QR Payload")
                .font(.headline)
            TextField("bitcoin:bc1q... / solana:... / AEGIS1:...", text: $pastedPayload)
                .textFieldStyle(.roundedBorder)
            HStack {
                Button("Cancel") { onCancel() }
                Spacer()
                Button("Apply Payload") {
                    if !pastedPayload.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        onScanned(pastedPayload)
                    }
                }
                .buttonStyle(.borderedProminent)
            }
        }
        .padding(20)
        .frame(minWidth: 420)
    }
}
#endif
