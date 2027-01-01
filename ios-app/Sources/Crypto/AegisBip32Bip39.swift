import Foundation
import CryptoKit

/// Full BIP-39 mnemonic/seed derivation (PBKDF2-HMAC-SHA512 2048 rounds),
/// BIP-32 HD key derivation (xprv/xpub/zprv/zpub, BIP-84 Bitcoin Native SegWit m/84'/0'/0'/0/i),
/// and SLIP-0010 Ed25519 derivation (m/44'/501'/0'/0') for Solana across iPhone, iPad, and Mac.
public enum AegisBip32Bip39 {

    public enum DerivationError: Error, LocalizedError {
        case wordlistUnavailable
        case invalidMnemonicWordCount(Int)
        case unknownMnemonicWord(String)
        case invalidMnemonicChecksum
        case invalidMasterKey
        case invalidChildKey
        case invalidDerivationPath(String)
        case cannotDeriveHardenedFromPublicKey

        public var errorDescription: String? {
            switch self {
            case .wordlistUnavailable: return "BIP-39 2048-word English list not found in bundle."
            case .invalidMnemonicWordCount(let c): return "Invalid BIP-39 mnemonic length (\(c) words)."
            case .unknownMnemonicWord(let w): return "Unknown BIP-39 word '\(w)'."
            case .invalidMnemonicChecksum: return "BIP-39 checksum mismatch."
            case .invalidMasterKey: return "Derived master key outside valid curve order."
            case .invalidChildKey: return "Derived child key outside valid curve order."
            case .invalidDerivationPath(let p): return "Invalid HD derivation path '\(p)'."
            case .cannotDeriveHardenedFromPublicKey: return "Cannot derive hardened child from extended public key."
            }
        }
    }

    public static let hardenedOffset: UInt32 = 0x80000000

    // MARK: - BIP-39

    public static func loadEnglishWordlist() -> [String] {
        AegisCryptoEngine.loadWordlist()
    }

    public static func generateMnemonic(wordCount: Int = 12) throws -> String {
        let entropyBytes: Int
        switch wordCount {
        case 12: entropyBytes = 16
        case 15: entropyBytes = 20
        case 18: entropyBytes = 24
        case 21: entropyBytes = 28
        case 24: entropyBytes = 32
        default: throw DerivationError.invalidMnemonicWordCount(wordCount)
        }
        let entropy = AegisHashUtils.secureRandomBytes(count: entropyBytes)
        return try entropyToMnemonic(entropy)
    }

    public static func entropyToMnemonic(_ entropy: Data) throws -> String {
        let wordlist = loadEnglishWordlist()
        guard wordlist.count == 2048 else { throw DerivationError.wordlistUnavailable }
        let entBits = entropy.count * 8
        let csBits = entBits / 32
        let hash = AegisHashUtils.sha256(entropy)

        var bits: [Int] = []
        bits.reserveCapacity(entBits + csBits)
        for b in entropy {
            for i in (0..<8).reversed() {
                bits.append(Int((b >> i) & 1))
            }
        }
        let firstHashByte = hash[0]
        for i in (8 - csBits..<8).reversed() {
            bits.append(Int((firstHashByte >> i) & 1))
        }

        let wordCount = bits.count / 11
        var words: [String] = []
        words.reserveCapacity(wordCount)
        for wIdx in 0..<wordCount {
            var val = 0
            for b in 0..<11 {
                val = (val << 1) | bits[wIdx * 11 + b]
            }
            words.append(wordlist[val])
        }
        return words.joined(separator: " ")
    }

    public static func validateMnemonic(_ mnemonic: String) throws -> Data {
        let wordlist = loadEnglishWordlist()
        guard wordlist.count == 2048 else { throw DerivationError.wordlistUnavailable }
        var indexMap: [String: Int] = [:]
        indexMap.reserveCapacity(2048)
        for (i, w) in wordlist.enumerated() { indexMap[w] = i }

        let words = mnemonic
            .lowercased()
            .split(whereSeparator: { $0.isWhitespace })
            .map(String.init)
        guard [12, 15, 18, 21, 24].contains(words.count) else {
            throw DerivationError.invalidMnemonicWordCount(words.count)
        }

        var bits: [Int] = []
        bits.reserveCapacity(words.count * 11)
        for w in words {
            guard let idx = indexMap[w] else { throw DerivationError.unknownMnemonicWord(w) }
            for b in (0..<11).reversed() {
                bits.append((idx >> b) & 1)
            }
        }

        let csBits = words.count / 3
        let entBits = bits.count - csBits
        var entropy = Data(count: entBits / 8)
        for byteIdx in 0..<(entBits / 8) {
            var val: UInt8 = 0
            for b in 0..<8 {
                val = (val << 1) | UInt8(bits[byteIdx * 8 + b])
            }
            entropy[byteIdx] = val
        }

        let hashByte = AegisHashUtils.sha256(entropy)[0]
        for i in 0..<csBits {
            let expected = Int((hashByte >> (7 - i)) & 1)
            if bits[entBits + i] != expected {
                throw DerivationError.invalidMnemonicChecksum
            }
        }
        return entropy
    }

    /// Standard BIP-39 64-byte seed via PBKDF2-HMAC-SHA512 (2048 iterations).
    public static func mnemonicToSeed(_ mnemonic: String, passphrase: String = "") -> Data {
        let normalizedMnemonic = mnemonic
            .decomposedStringWithCompatibilityMapping
            .split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")
        let salt = ("mnemonic" + passphrase).decomposedStringWithCompatibilityMapping
        return AegisHashUtils.pbkdf2HmacSha512(
            password: Data(normalizedMnemonic.utf8),
            salt: Data(salt.utf8),
            iterations: 2048,
            keyLength: 64
        )
    }

    // MARK: - BIP-32 secp256k1 Extended Keys

    public struct ExtendedPrivateKey: Equatable {
        public let privateKey: Data
        public let chainCode: Data
        public let depth: UInt8
        public let parentFingerprint: Data
        public let childNumber: UInt32

        public var compressedPublicKey: Data {
            AegisSecp256k1.deriveCompressedPublicKey(privateKey: privateKey) ?? Data()
        }

        public var fingerprint: Data {
            Data(AegisHashUtils.hash160(compressedPublicKey).prefix(4))
        }

        public static func master(seed: Data) throws -> ExtendedPrivateKey {
            let i = AegisHashUtils.hmacSha512(key: Data("Bitcoin seed".utf8), data: seed)
            let key = Data(i.prefix(32))
            let chain = Data(i.suffix(32))
            let scalar = AegisSecp256k1.UInt256(bigEndianData: key)
            guard !scalar.isZero && scalar < AegisSecp256k1.N else {
                throw DerivationError.invalidMasterKey
            }
            return ExtendedPrivateKey(
                privateKey: key,
                chainCode: chain,
                depth: 0,
                parentFingerprint: Data(repeating: 0, count: 4),
                childNumber: 0
            )
        }

        public func deriveChild(index: UInt32) throws -> ExtendedPrivateKey {
            var data = Data(capacity: 37)
            if index >= hardenedOffset {
                data.append(0x00)
                data.append(privateKey)
            } else {
                data.append(compressedPublicKey)
            }
            data.appendBE(index)

            let i = AegisHashUtils.hmacSha512(key: chainCode, data: data)
            let il = AegisSecp256k1.UInt256(bigEndianData: Data(i.prefix(32)))
            let kPar = AegisSecp256k1.UInt256(bigEndianData: privateKey)
            guard !il.isZero && il < AegisSecp256k1.N else { throw DerivationError.invalidChildKey }

            let childScalar = AegisSecp256k1.modAdd(il, kPar, mod: AegisSecp256k1.N)
            guard !childScalar.isZero else { throw DerivationError.invalidChildKey }

            return ExtendedPrivateKey(
                privateKey: childScalar.bigEndianData,
                chainCode: Data(i.suffix(32)),
                depth: depth &+ 1,
                parentFingerprint: fingerprint,
                childNumber: index
            )
        }

        public func derivePath(_ path: String) throws -> ExtendedPrivateKey {
            let trimmed = path.trimmingCharacters(in: .whitespacesAndNewlines)
            let components = trimmed.split(separator: "/").map(String.init)
            guard !components.isEmpty else { throw DerivationError.invalidDerivationPath(path) }
            let startIdx = (components[0] == "m" || components[0] == "M") ? 1 : 0
            var current = self
            for part in components[startIdx...] {
                let hardened = part.hasSuffix("'") || part.hasSuffix("h") || part.hasSuffix("H")
                let numStr = hardened ? String(part.dropLast()) : part
                guard let rawIdx = UInt32(numStr) else {
                    throw DerivationError.invalidDerivationPath(path)
                }
                let idx = hardened ? (rawIdx | hardenedOffset) : rawIdx
                current = try current.deriveChild(index: idx)
            }
            return current
        }

        /// Serializes to xprv (0x0488ADE4) or zprv (0x04B2430C for BIP-84 Native SegWit).
        public func serialize(versionBytes: UInt32 = 0x0488ADE4) -> String {
            var raw = Data(capacity: 78)
            raw.appendBE(versionBytes)
            raw.append(depth)
            raw.append(parentFingerprint)
            raw.appendBE(childNumber)
            raw.append(chainCode)
            raw.append(0x00)
            raw.append(privateKey)
            return AegisHashUtils.base58CheckEncodeRaw(raw)
        }

        /// Serializes matching extended public key to xpub (0x0488B21E) or zpub (0x04B24746).
        public func serializePublic(versionBytes: UInt32 = 0x0488B21E) -> String {
            var raw = Data(capacity: 78)
            raw.appendBE(versionBytes)
            raw.append(depth)
            raw.append(parentFingerprint)
            raw.appendBE(childNumber)
            raw.append(chainCode)
            raw.append(compressedPublicKey)
            return AegisHashUtils.base58CheckEncodeRaw(raw)
        }
    }

    // MARK: - SLIP-0010 Ed25519 Derivation for Solana (m/44'/501'/account'/0')

    public struct SolanaDerivedKey {
        public let privateKeySeed32: Data
        public let publicKey32: Data
        public let addressBase58: String
        public let derivationPath: String
    }

    public static func deriveSolanaKey(seed: Data, accountIndex: UInt32 = 0) throws -> SolanaDerivedKey {
        var i = AegisHashUtils.hmacSha512(key: Data("ed25519 seed".utf8), data: seed)
        var key = Data(i.prefix(32))
        var chain = Data(i.suffix(32))

        let pathIndices: [UInt32] = [44, 501, accountIndex, 0]
        for idx in pathIndices {
            var data = Data(capacity: 37)
            data.append(0x00)
            data.append(key)
            data.appendBE(idx | hardenedOffset)
            i = AegisHashUtils.hmacSha512(key: chain, data: data)
            key = Data(i.prefix(32))
            chain = Data(i.suffix(32))
        }

        let signingKey = try Curve25519.Signing.PrivateKey(rawRepresentation: key)
        let pubData = signingKey.publicKey.rawRepresentation
        let addr = AegisHashUtils.base58Encode(pubData)
        return SolanaDerivedKey(
            privateKeySeed32: key,
            publicKey32: pubData,
            addressBase58: addr,
            derivationPath: "m/44'/501'/\(accountIndex)'/0'"
        )
    }

    // MARK: - High-Level BIP-84 Bitcoin Address Derivation

    public struct BitcoinDerivedAccount {
        public let index: UInt32
        public let change: UInt32
        public let derivationPath: String
        public let privateKey32: Data
        public let compressedPublicKey33: Data
        public let hash160: Data
        public let segWitAddress: String
    }

    public static func deriveBitcoinSegWitAccount(seed: Data, account: UInt32 = 0, change: UInt32 = 0, index: UInt32 = 0, testnet: Bool = false) throws -> BitcoinDerivedAccount {
        let coinType: UInt32 = testnet ? 1 : 0
        let path = "m/84'/\(coinType)'/\(account)'/\(change)/\(index)"
        let master = try ExtendedPrivateKey.master(seed: seed)
        let child = try master.derivePath(path)
        let pub = child.compressedPublicKey
        let h160 = AegisHashUtils.hash160(pub)
        let hrp = testnet ? "tb" : "bc"
        let addr = try AegisBech32.encodeSegWit(hrp: hrp, witnessVersion: 0, witnessProgram: h160)
        return BitcoinDerivedAccount(
            index: index,
            change: change,
            derivationPath: path,
            privateKey32: child.privateKey,
            compressedPublicKey33: pub,
            hash160: h160,
            segWitAddress: addr
        )
    }
}
