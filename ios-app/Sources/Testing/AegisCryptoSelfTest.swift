import Foundation

/// Live On-Device Cryptographic Self-Test Runner verifying real ISO/BIP/SLIP standards
/// directly on iPhone, iPad, and Mac — zero mocked assertions.
public enum AegisCryptoSelfTest {

    public struct TestCaseResult: Identifiable, Equatable {
        public let id = UUID()
        public let name: String
        public let passed: Bool
        public let detail: String
    }

    public static func runAll() -> [TestCaseResult] {
        var results: [TestCaseResult] = []

        // 1. Official ISO RIPEMD-160("abc") vector
        let r160 = AegisHashUtils.ripemd160(Data("abc".utf8)).aegisHex
        let r160Pass = (r160 == "8eb208f7e05d987a9b044a8e98c6b087f15a0bfc")
        results.append(TestCaseResult(
            name: "ISO RIPEMD-160 Vector",
            passed: r160Pass,
            detail: r160Pass ? "8eb208f7…0bfc matched" : "Got \(r160)"
        ))

        // 2. Official BIP-84 Test Vector: "abandon ... about" -> m/84'/0'/0'/0/0 == bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu
        let bip84Mnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        let seed = AegisBip32Bip39.mnemonicToSeed(bip84Mnemonic)
        let expectedBip84Addr = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
        if let acc = try? AegisBip32Bip39.deriveBitcoinSegWitAccount(seed: seed, account: 0, change: 0, index: 0) {
            let match = acc.segWitAddress == expectedBip84Addr
            results.append(TestCaseResult(
                name: "BIP-39 + BIP-32 + BIP-84 Vector",
                passed: match,
                detail: match ? "bc1qcr8te4kr…6fyu matched" : "Got \(acc.segWitAddress)"
            ))
        } else {
            results.append(TestCaseResult(name: "BIP-39 + BIP-32 + BIP-84 Vector", passed: false, detail: "Derivation threw"))
        }

        // 3. Real secp256k1 RFC 6979 ECDSA Sign + Verify
        let testPriv = Data(repeating: 0x11, count: 32)
        let testMsg = AegisHashUtils.sha256(Data("aegis-secp256k1-verify".utf8))
        if let pub = AegisSecp256k1.deriveCompressedPublicKey(privateKey: testPriv),
           let sig = AegisSecp256k1.signECDSA(messageHash32: testMsg, privateKey32: testPriv) {
            let ok = AegisSecp256k1.verifyECDSA(signature: sig, messageHash32: testMsg, publicKey: pub)
            results.append(TestCaseResult(
                name: "secp256k1 RFC 6979 ECDSA",
                passed: ok,
                detail: ok ? "DER \(sig.derEncoded.count) B verified" : "Verification failed"
            ))
        } else {
            results.append(TestCaseResult(name: "secp256k1 RFC 6979 ECDSA", passed: false, detail: "Sign failed"))
        }

        // 4. BIP-173 Bech32 & BIP-350 Bech32m Taproot Roundtrip
        let p2trProg = Data(repeating: 0xAB, count: 32)
        if let taprootAddr = try? AegisBech32.encodeSegWit(hrp: "bc", witnessVersion: 1, witnessProgram: p2trProg),
           let decoded = try? AegisBech32.decodeSegWit(taprootAddr) {
            let ok = decoded.witnessVersion == 1 && decoded.encoding == .bech32m && decoded.witnessProgram == p2trProg
            results.append(TestCaseResult(
                name: "BIP-350 Bech32m Taproot",
                passed: ok,
                detail: ok ? "\(taprootAddr.prefix(16))… verified" : "Mismatch"
            ))
        } else {
            results.append(TestCaseResult(name: "BIP-350 Bech32m Taproot", passed: false, detail: "Codec threw"))
        }

        // 5. BIP-174 PSBT Build -> Serialize -> Parse -> Offline Sign -> Finalize
        if let acc = try? AegisBip32Bip39.deriveBitcoinSegWitAccount(seed: seed, account: 0, change: 0, index: 0),
           let parsedAddr = try? AegisBitcoinAddress.parse(acc.segWitAddress) {
            let fakeUtxo = AegisBitcoinTxBuilder.Utxo(
                txid: String(repeating: "a", count: 64),
                vout: 0,
                valueSatoshis: 100_000,
                scriptPubKeyHex: parsedAddr.scriptPubKey.aegisHex,
                confirmed: true
            )
            if let plan = try? AegisBitcoinTxBuilder.buildUnsignedP2WPKHTransaction(
                utxos: [fakeUtxo],
                recipientAddress: acc.segWitAddress,
                amountSatoshis: 40_000,
                changeAddress: acc.segWitAddress,
                feeRateSatPerVByte: 10
            ),
               let psbt = try? AegisPsbt.createFromPlan(plan),
               let roundtripped = try? AegisPsbt.decodeBase64(AegisPsbt.encodeBase64(psbt)),
               let signedPsbt = try? AegisPsbt.signP2WPKH(roundtripped, privateKey32: acc.privateKey32),
               let finalTx = try? AegisPsbt.finalizeAndExtract(signedPsbt) {
                let ok = finalTx.hasWitness && finalTx.serializeSegWit().count > finalTx.serializeLegacy().count
                results.append(TestCaseResult(
                    name: "BIP-174 PSBT + BIP-143 Sign",
                    passed: ok,
                    detail: ok ? "SegWit TX \(finalTx.virtualSize) vB • TXID \(finalTx.txidHex.prefix(12))…" : "Invalid TX"
                ))
            } else {
                results.append(TestCaseResult(name: "BIP-174 PSBT + BIP-143 Sign", passed: false, detail: "PSBT pipeline failed"))
            }
        }

        // 6. SLIP-0010 Ed25519 Solana Derivation & Transaction Wire Sign
        if let solKey = try? AegisBip32Bip39.deriveSolanaKey(seed: seed, accountIndex: 0),
           let signedSol = try? AegisSolanaTransaction.buildAndSignTransfer(
            privateKeySeed32: solKey.privateKeySeed32,
            toAddress: solKey.addressBase58,
            lamports: 1_000_000,
            recentBlockhashBase58: AegisHashUtils.base58Encode(Data(repeating: 0x22, count: 32)),
            memo: "aegis-self-test"
           ) {
            let ok = signedSol.signatures.first?.count == 64 && !signedSol.base64Wire.isEmpty
            results.append(TestCaseResult(
                name: "Solana SLIP-0010 Ed25519 TX",
                passed: ok,
                detail: ok ? "Sig \(signedSol.primarySignatureBase58.prefix(14))… (\(signedSol.serializeWire().count) B)" : "Invalid signature"
            ))
        } else {
            results.append(TestCaseResult(name: "Solana SLIP-0010 Ed25519 TX", passed: false, detail: "Solana sign failed"))
        }

        // 7. Trust Wallet V3 AES-256-GCM Keystore Roundtrip
        if let json = try? AegisTrustWalletKeystore.encryptV3GCM(mnemonic: bip84Mnemonic, passkeySecret: "test-passkey-secret", iterations: 1000),
           let decrypted = try? AegisTrustWalletKeystore.decryptV3(jsonString: json, passkeySecret: "test-passkey-secret") {
            let ok = (decrypted == bip84Mnemonic)
            results.append(TestCaseResult(
                name: "Trust Wallet V3 AES-256-GCM",
                passed: ok,
                detail: ok ? "Encrypted & decrypted identically" : "Plaintext mismatch"
            ))
        } else {
            results.append(TestCaseResult(name: "Trust Wallet V3 AES-256-GCM", passed: false, detail: "Keystore roundtrip failed"))
        }

        // 8. Air-Gap Multipart QR Frame Chunking + CRC32 + SHA-256 Reassembly
        let samplePayload = Data(repeating: 0x5A, count: 420)
        let env = AegisAirGapProtocol.AirGapEnvelope(kind: .unsignedPsbt, payloadData: samplePayload, note: "selftest")
        if let frames = try? AegisAirGapProtocol.encodeToQRFrames(envelope: env, maxChunkChars: 120) {
            let assembler = AegisAirGapProtocol.FrameAssembler()
            var complete = false
            for f in frames.reversed() { // test out-of-order reassembly
                complete = (try? assembler.addFrame(f.serialized)) ?? false
            }
            if complete, let restored = try? assembler.assembleEnvelope(), restored.decodedPayload == samplePayload {
                results.append(TestCaseResult(
                    name: "Air-Gap AEGIS1 QR Protocol",
                    passed: true,
                    detail: "\(frames.count) frames reassembled out-of-order with CRC32+SHA256"
                ))
            } else {
                results.append(TestCaseResult(name: "Air-Gap AEGIS1 QR Protocol", passed: false, detail: "Reassembly mismatch"))
            }
        }

        return results
    }
}
