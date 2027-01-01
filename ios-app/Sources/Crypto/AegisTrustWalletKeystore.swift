import Foundation
import CryptoKit
import CommonCrypto

/// Production Trust Wallet V3 Keystore (Main_Wallet_1) & Apple Passkey Cloud Vault Envelope
/// supporting AES-256-GCM (cipherparams.nonce) and AES-128-CTR (cipherparams.iv) with PBKDF2-HMAC-SHA256 / SHA-256 KDF.
/// Compatible with Android's TrustWalletKeystore.kt across iPhone, iPad, and Mac.
public enum AegisTrustWalletKeystore {

    public enum KeystoreError: Error, LocalizedError {
        case invalidJSON
        case unsupportedCipher(String)
        case unsupportedKdf(String)
        case missingCipherParams(String)
        case invalidHexField(String)
        case authenticationFailed
        case decryptionFailed(String)

        public var errorDescription: String? {
            switch self {
            case .invalidJSON: return "Invalid Trust Wallet V3 keystore JSON."
            case .unsupportedCipher(let c): return "Unsupported keystore cipher '\(c)'."
            case .unsupportedKdf(let k): return "Unsupported keystore KDF '\(k)'."
            case .missingCipherParams(let f): return "Missing cipherparams.\(f) in keystore."
            case .invalidHexField(let f): return "Invalid hex encoding in field '\(f)'."
            case .authenticationFailed: return "Passkey/MAC verification failed — wrong key or corrupted file."
            case .decryptionFailed(let r): return "Keystore decryption failed: \(r)."
            }
        }
    }

    public struct ActiveAccount: Codable, Equatable {
        public let address: String
        public let derivationPath: String
        public let coin: Int
        public let publicKey: String

        public init(address: String, derivationPath: String, coin: Int, publicKey: String) {
            self.address = address
            self.derivationPath = derivationPath
            self.coin = coin
            self.publicKey = publicKey
        }
    }

    public struct CipherParams: Codable, Equatable {
        public let iv: String?
        public let nonce: String?

        public init(iv: String? = nil, nonce: String? = nil) {
            self.iv = iv
            self.nonce = nonce
        }
    }

    public struct KdfParams: Codable, Equatable {
        public let dklen: Int
        public let salt: String
        public let c: Int?
        public let prf: String?

        public init(dklen: Int = 32, salt: String, c: Int? = 262144, prf: String? = "hmac-sha256") {
            self.dklen = dklen
            self.salt = salt
            self.c = c
            self.prf = prf
        }
    }

    public struct CryptoSection: Codable, Equatable {
        public let cipher: String
        public let cipherparams: CipherParams
        public let ciphertext: String
        public let tag: String?
        public let kdf: String
        public let kdfparams: KdfParams?
        public let mac: String?
    }

    public struct KeystoreV3: Codable, Equatable {
        public let version: Int
        public let id: String
        public let name: String
        public let type: String?
        public let crypto: CryptoSection
        public let activeAccounts: [ActiveAccount]?
    }

    /// Encrypts a BIP-39 mnemonic into a Trust Wallet V3 AES-256-GCM JSON keystore using PBKDF2-HMAC-SHA256.
    public static func encryptV3GCM(
        mnemonic: String,
        passkeySecret: String,
        walletName: String = "Main_Wallet_1",
        accounts: [ActiveAccount] = [],
        iterations: Int = 100_000
    ) throws -> String {
        let salt = AegisHashUtils.secureRandomBytes(count: 32)
        let derivedKey = AegisHashUtils.pbkdf2HmacSha256(
            password: Data(passkeySecret.utf8),
            salt: salt,
            iterations: iterations,
            keyLength: 32
        )
        let symKey = SymmetricKey(data: derivedKey)
        let nonce = AES.GCM.Nonce()
        let sealed = try AES.GCM.seal(Data(mnemonic.utf8), using: symKey, nonce: nonce)

        let nonceData = Data(nonce)
        let macInput = Data(derivedKey.suffix(16)) + sealed.ciphertext + sealed.tag
        let mac = AegisHashUtils.sha256(macInput)

        let ks = KeystoreV3(
            version: 3,
            id: UUID().uuidString.lowercased(),
            name: walletName,
            type: "mnemonic",
            crypto: CryptoSection(
                cipher: "aes-256-gcm",
                cipherparams: CipherParams(iv: nonceData.aegisHex, nonce: nonceData.aegisHex),
                ciphertext: sealed.ciphertext.aegisHex,
                tag: sealed.tag.aegisHex,
                kdf: "pbkdf2",
                kdfparams: KdfParams(dklen: 32, salt: salt.aegisHex, c: iterations, prf: "hmac-sha256"),
                mac: mac.aegisHex
            ),
            activeAccounts: accounts
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        let encoded = try encoder.encode(ks)
        return String(data: encoded, encoding: .utf8) ?? "{}"
    }

    /// Decrypts a Trust Wallet V3 JSON keystore (supports both aes-256-gcm and aes-128-ctr).
    public static func decryptV3(jsonString: String, passkeySecret: String) throws -> String {
        guard let jsonData = jsonString.data(using: .utf8) else {
            throw KeystoreError.invalidJSON
        }
        let ks: KeystoreV3
        do {
            ks = try JSONDecoder().decode(KeystoreV3.self, from: jsonData)
        } catch {
            throw KeystoreError.invalidJSON
        }

        let kdfLower = ks.crypto.kdf.lowercased()
        let derivedKey: Data
        switch kdfLower {
        case "pbkdf2":
            guard let params = ks.crypto.kdfparams,
                  let salt = AegisHashUtils.hexDecode(params.salt) else {
                throw KeystoreError.invalidHexField("kdfparams.salt")
            }
            let iters = max(1, params.c ?? 262144)
            let dkLen = max(16, params.dklen)
            derivedKey = AegisHashUtils.pbkdf2HmacSha256(
                password: Data(passkeySecret.utf8),
                salt: salt,
                iterations: iters,
                keyLength: dkLen
            )
        case "sha256":
            derivedKey = AegisHashUtils.sha256(Data(passkeySecret.utf8))
        default:
            throw KeystoreError.unsupportedKdf(ks.crypto.kdf)
        }

        guard let ct = AegisHashUtils.hexDecode(ks.crypto.ciphertext) else {
            throw KeystoreError.invalidHexField("ciphertext")
        }

        let cipherLower = ks.crypto.cipher.lowercased()
        switch cipherLower {
        case "aes-256-gcm":
            let nonceHex = ks.crypto.cipherparams.nonce ?? ks.crypto.cipherparams.iv
            guard let nh = nonceHex, let nonceData = AegisHashUtils.hexDecode(nh) else {
                throw KeystoreError.missingCipherParams("nonce")
            }
            guard let tagHex = ks.crypto.tag, let tagData = AegisHashUtils.hexDecode(tagHex) else {
                throw KeystoreError.missingCipherParams("tag")
            }
            let gcmNonce = try AES.GCM.Nonce(data: nonceData)
            let box = try AES.GCM.SealedBox(nonce: gcmNonce, ciphertext: ct, tag: tagData)
            let key32 = derivedKey.count >= 32 ? Data(derivedKey.prefix(32)) : AegisHashUtils.sha256(derivedKey)
            do {
                let plain = try AES.GCM.open(box, using: SymmetricKey(data: key32))
                guard let text = String(data: plain, encoding: .utf8) else {
                    throw KeystoreError.decryptionFailed("Non-UTF8 plaintext")
                }
                return text
            } catch {
                throw KeystoreError.authenticationFailed
            }

        case "aes-128-ctr":
            guard let ivHex = ks.crypto.cipherparams.iv ?? ks.crypto.cipherparams.nonce,
                  let ivData = AegisHashUtils.hexDecode(ivHex), ivData.count == 16 else {
                throw KeystoreError.missingCipherParams("iv")
            }
            if let macHex = ks.crypto.mac, let expectedMac = AegisHashUtils.hexDecode(macHex) {
                let macKey = Data(derivedKey.suffix(16))
                let computed = AegisHashUtils.sha256(macKey + ct)
                if !AegisHashUtils.constantTimeEquals(computed, expectedMac) {
                    // Check keccak-free sha256 match only if sha256 MAC was written by Aegis
                    throw KeystoreError.authenticationFailed
                }
            }
            let encKey = Data(derivedKey.prefix(16))
            let plain = try aes128CtrCrypt(data: ct, key16: encKey, iv16: ivData)
            guard let text = String(data: plain, encoding: .utf8) else {
                throw KeystoreError.decryptionFailed("Non-UTF8 plaintext")
            }
            return text

        default:
            throw KeystoreError.unsupportedCipher(ks.crypto.cipher)
        }
    }

    private static func aes128CtrCrypt(data: Data, key16: Data, iv16: Data) throws -> Data {
        var cryptor: CCCryptorRef?
        let createStatus = key16.withUnsafeBytes { keyPtr in
            iv16.withUnsafeBytes { ivPtr in
                CCCryptorCreateWithMode(
                    CCOperation(kCCEncrypt),
                    CCMode(kCCModeCTR),
                    CCAlgorithm(kCCAlgorithmAES),
                    CCPadding(ccNoPadding),
                    ivPtr.baseAddress,
                    keyPtr.baseAddress,
                    key16.count,
                    nil, 0, 0,
                    CCModeOptions(kCCModeOptionCTR_BE),
                    &cryptor
                )
            }
        }
        guard createStatus == kCCSuccess, let ref = cryptor else {
            throw KeystoreError.decryptionFailed("CCCryptorCreateWithMode failed (\(createStatus))")
        }
        defer { CCCryptorRelease(ref) }

        let outCapacity = data.count
        var out = Data(count: outCapacity)
        var moved = 0
        let updateStatus = out.withUnsafeMutableBytes { outPtr in
            data.withUnsafeBytes { inPtr in
                CCCryptorUpdate(ref, inPtr.baseAddress, data.count, outPtr.baseAddress, outCapacity, &moved)
            }
        }
        guard updateStatus == kCCSuccess else {
            throw KeystoreError.decryptionFailed("CCCryptorUpdate failed (\(updateStatus))")
        }
        return Data(out.prefix(moved))
    }
}
