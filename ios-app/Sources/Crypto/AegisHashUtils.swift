import Foundation
import CryptoKit
import CommonCrypto
import Security

/// Production cryptographic hashing, HMAC, PBKDF2, CRC32, Hex, and Base58Check utilities
/// for Aegis Crypto Wallets on iPhone (iOS 16+), iPad (iPadOS 16+), and Mac (macOS 13+).
/// Zero simulation: pure Swift ISO/IEC 10118-3 RIPEMD-160 + Apple CryptoKit & CommonCrypto.
public enum AegisHashUtils {

    public static let base58Alphabet: [Character] = Array("123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz")
    private static let base58DecodeMap: [UInt8: Int] = {
        var map: [UInt8: Int] = [:]
        for (idx, ch) in base58Alphabet.enumerated() {
            if let ascii = ch.asciiValue {
                map[ascii] = idx
            }
        }
        return map
    }()

    // MARK: - SHA-256 / Double-SHA256 / SHA-512 / Tagged Hash

    public static func sha256(_ data: Data) -> Data {
        Data(SHA256.hash(data: data))
    }

    public static func doubleSha256(_ data: Data) -> Data {
        sha256(sha256(data))
    }

    public static func sha512(_ data: Data) -> Data {
        Data(SHA512.hash(data: data))
    }

    /// BIP-340 tagged hash: SHA256(SHA256(tag) || SHA256(tag) || message)
    public static func taggedHash(tag: String, message: Data) -> Data {
        let tagDigest = sha256(Data(tag.utf8))
        var combined = Data(capacity: 64 + message.count)
        combined.append(tagDigest)
        combined.append(tagDigest)
        combined.append(message)
        return sha256(combined)
    }

    /// Bitcoin Hash160: RIPEMD160(SHA256(data))
    public static func hash160(_ data: Data) -> Data {
        ripemd160(sha256(data))
    }

    // MARK: - HMAC & PBKDF2

    public static func hmacSha256(key: Data, data: Data) -> Data {
        let symKey = SymmetricKey(data: key)
        let mac = HMAC<SHA256>.authenticationCode(for: data, using: symKey)
        return Data(mac)
    }

    public static func hmacSha512(key: Data, data: Data) -> Data {
        let symKey = SymmetricKey(data: key)
        let mac = HMAC<SHA512>.authenticationCode(for: data, using: symKey)
        return Data(mac)
    }

    /// RFC 2898 PBKDF2-HMAC-SHA512 using Apple CommonCrypto (BIP-39 2048-round standard).
    public static func pbkdf2HmacSha512(password: Data, salt: Data, iterations: Int, keyLength: Int) -> Data {
        var derived = Data(count: keyLength)
        let status = derived.withUnsafeMutableBytes { outPtr in
            password.withUnsafeBytes { passPtr in
                salt.withUnsafeBytes { saltPtr in
                    CCKeyDerivationPBKDF(
                        CCPBKDFAlgorithm(kCCPBKDF2),
                        passPtr.bindMemory(to: Int8.self).baseAddress,
                        password.count,
                        saltPtr.bindMemory(to: UInt8.self).baseAddress,
                        salt.count,
                        CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA512),
                        UInt32(iterations),
                        outPtr.bindMemory(to: UInt8.self).baseAddress,
                        keyLength
                    )
                }
            }
        }
        if status == kCCSuccess {
            return derived
        }
        return pbkdf2Fallback(password: password, salt: salt, iterations: iterations, keyLength: keyLength, useSha512: true)
    }

    /// RFC 2898 PBKDF2-HMAC-SHA256 using Apple CommonCrypto (Trust Wallet V3 Keystore).
    public static func pbkdf2HmacSha256(password: Data, salt: Data, iterations: Int, keyLength: Int) -> Data {
        var derived = Data(count: keyLength)
        let status = derived.withUnsafeMutableBytes { outPtr in
            password.withUnsafeBytes { passPtr in
                salt.withUnsafeBytes { saltPtr in
                    CCKeyDerivationPBKDF(
                        CCPBKDFAlgorithm(kCCPBKDF2),
                        passPtr.bindMemory(to: Int8.self).baseAddress,
                        password.count,
                        saltPtr.bindMemory(to: UInt8.self).baseAddress,
                        salt.count,
                        CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                        UInt32(iterations),
                        outPtr.bindMemory(to: UInt8.self).baseAddress,
                        keyLength
                    )
                }
            }
        }
        if status == kCCSuccess {
            return derived
        }
        return pbkdf2Fallback(password: password, salt: salt, iterations: iterations, keyLength: keyLength, useSha512: false)
    }

    private static func pbkdf2Fallback(password: Data, salt: Data, iterations: Int, keyLength: Int, useSha512: Bool) -> Data {
        let hLen = useSha512 ? 64 : 32
        let blocks = (keyLength + hLen - 1) / hLen
        var result = Data(capacity: blocks * hLen)
        for blockIdx in 1...max(1, blocks) {
            var blockInput = salt
            var be = UInt32(blockIdx).bigEndian
            withUnsafeBytes(of: &be) { blockInput.append(contentsOf: $0) }
            var u = useSha512 ? hmacSha512(key: password, data: blockInput) : hmacSha256(key: password, data: blockInput)
            var t = [UInt8](u)
            if iterations > 1 {
                for _ in 2...iterations {
                    u = useSha512 ? hmacSha512(key: password, data: u) : hmacSha256(key: password, data: u)
                    let uBytes = [UInt8](u)
                    for i in 0..<t.count { t[i] ^= uBytes[i] }
                }
            }
            result.append(contentsOf: t)
        }
        return Data(result.prefix(keyLength))
    }

    // MARK: - Pure Swift RIPEMD-160 (ISO/IEC 10118-3)

    private static let rl: [Int] = [
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
        7, 4, 13, 1, 10, 6, 15, 3, 12, 0, 9, 5, 2, 14, 11, 8,
        3, 10, 14, 4, 9, 15, 8, 1, 2, 7, 0, 6, 13, 11, 5, 12,
        1, 9, 11, 10, 0, 8, 12, 4, 13, 3, 7, 15, 14, 5, 6, 2,
        4, 0, 5, 9, 7, 12, 2, 10, 14, 1, 3, 8, 11, 6, 15, 13
    ]

    private static let rr: [Int] = [
        5, 14, 7, 0, 9, 2, 11, 4, 13, 6, 15, 8, 1, 10, 3, 12,
        6, 11, 3, 7, 0, 13, 5, 10, 14, 15, 8, 12, 4, 9, 1, 2,
        15, 5, 1, 3, 7, 14, 6, 9, 11, 8, 12, 2, 10, 0, 4, 13,
        8, 6, 4, 1, 3, 11, 15, 0, 5, 12, 2, 13, 9, 7, 10, 14,
        12, 15, 10, 4, 1, 5, 8, 7, 6, 2, 13, 14, 0, 3, 9, 11
    ]

    private static let sl: [UInt32] = [
        11, 14, 15, 12, 5, 8, 7, 9, 11, 13, 14, 15, 6, 7, 9, 8,
        7, 6, 8, 13, 11, 9, 7, 15, 7, 12, 15, 9, 11, 7, 13, 12,
        11, 13, 6, 7, 14, 9, 13, 15, 14, 8, 13, 6, 5, 12, 7, 5,
        11, 12, 14, 15, 14, 15, 9, 8, 9, 14, 5, 6, 8, 6, 5, 12,
        9, 15, 5, 11, 6, 8, 13, 12, 5, 12, 13, 14, 11, 8, 5, 6
    ]

    private static let sr: [UInt32] = [
        8, 9, 9, 11, 13, 15, 15, 5, 7, 7, 8, 11, 14, 14, 12, 6,
        9, 13, 15, 7, 12, 8, 9, 11, 7, 7, 12, 7, 6, 15, 13, 11,
        9, 7, 15, 11, 8, 6, 6, 14, 12, 13, 5, 14, 13, 13, 7, 5,
        15, 5, 8, 11, 14, 14, 6, 14, 6, 9, 12, 9, 12, 5, 15, 8,
        8, 5, 12, 9, 12, 5, 14, 6, 8, 13, 6, 5, 15, 13, 11, 11
    ]

    private static func rol32(_ x: UInt32, _ n: UInt32) -> UInt32 {
        (x << n) | (x >> (32 - n))
    }

    private static func ripemdF(_ j: Int, _ x: UInt32, _ y: UInt32, _ z: UInt32) -> UInt32 {
        switch j {
        case 0..<16: return x ^ y ^ z
        case 16..<32: return (x & y) | (~x & z)
        case 32..<48: return (x | ~y) ^ z
        case 48..<64: return (x & z) | (y & ~z)
        default: return x ^ (y | ~z)
        }
    }

    private static func ripemdKL(_ j: Int) -> UInt32 {
        switch j {
        case 0..<16: return 0x00000000
        case 16..<32: return 0x5A827999
        case 32..<48: return 0x6ED9EBA1
        case 48..<64: return 0x8F1BBCDC
        default: return 0xA953FD4E
        }
    }

    private static func ripemdKR(_ j: Int) -> UInt32 {
        switch j {
        case 0..<16: return 0x50A28BE6
        case 16..<32: return 0x5C4DD124
        case 32..<48: return 0x6D703EF3
        case 48..<64: return 0x7A6D76E9
        default: return 0x00000000
        }
    }

    public static func ripemd160(_ input: Data) -> Data {
        var bytes = [UInt8](input)
        let bitLen = UInt64(bytes.count) &* 8
        bytes.append(0x80)
        while (bytes.count % 64) != 56 {
            bytes.append(0x00)
        }
        var leBitLen = bitLen.littleEndian
        withUnsafeBytes(of: &leBitLen) { bytes.append(contentsOf: $0) }

        var h0: UInt32 = 0x67452301
        var h1: UInt32 = 0xEFCDAB89
        var h2: UInt32 = 0x98BADCFE
        var h3: UInt32 = 0x10325476
        var h4: UInt32 = 0xC3D2E1F0

        var x = [UInt32](repeating: 0, count: 16)
        var offset = 0
        while offset < bytes.count {
            for i in 0..<16 {
                let b = offset + i * 4
                x[i] = UInt32(bytes[b])
                    | (UInt32(bytes[b + 1]) << 8)
                    | (UInt32(bytes[b + 2]) << 16)
                    | (UInt32(bytes[b + 3]) << 24)
            }

            var al = h0, bl = h1, cl = h2, dl = h3, el = h4
            var ar = h0, br = h1, cr = h2, dr = h3, er = h4

            for j in 0..<80 {
                var tl = al &+ ripemdF(j, bl, cl, dl) &+ x[rl[j]] &+ ripemdKL(j)
                tl = rol32(tl, sl[j]) &+ el
                al = el
                el = dl
                dl = rol32(cl, 10)
                cl = bl
                bl = tl

                var tr = ar &+ ripemdF(79 - j, br, cr, dr) &+ x[rr[j]] &+ ripemdKR(j)
                tr = rol32(tr, sr[j]) &+ er
                ar = er
                er = dr
                dr = rol32(cr, 10)
                cr = br
                br = tr
            }

            let t = h1 &+ cl &+ dr
            h1 = h2 &+ dl &+ er
            h2 = h3 &+ el &+ ar
            h3 = h4 &+ al &+ br
            h4 = h0 &+ bl &+ cr
            h0 = t
            offset += 64
        }

        var out = Data(capacity: 20)
        for word in [h0, h1, h2, h3, h4] {
            var le = word.littleEndian
            withUnsafeBytes(of: &le) { out.append(contentsOf: $0) }
        }
        return out
    }

    // MARK: - Base58 & Base58Check

    public static func base58Encode(_ data: Data) -> String {
        var bytes = [UInt8](data)
        var leadingZeros = 0
        while leadingZeros < bytes.count && bytes[leadingZeros] == 0 {
            leadingZeros += 1
        }
        var digits: [Character] = []
        var start = leadingZeros
        while start < bytes.count {
            var carry = 0
            for i in start..<bytes.count {
                let value = Int(bytes[i]) + carry * 256
                bytes[i] = UInt8(value / 58)
                carry = value % 58
            }
            digits.append(base58Alphabet[carry])
            while start < bytes.count && bytes[start] == 0 {
                start += 1
            }
        }
        for _ in 0..<leadingZeros {
            digits.append("1")
        }
        return String(digits.reversed())
    }

    public static func base58Decode(_ string: String) -> Data? {
        let ascii = Array(string.utf8)
        guard !ascii.isEmpty else { return Data() }
        var leadingOnes = 0
        while leadingOnes < ascii.count && ascii[leadingOnes] == 49 { // '1'
            leadingOnes += 1
        }
        var decoded: [UInt8] = [0]
        for byte in ascii[leadingOnes...] {
            guard let digit = base58DecodeMap[byte] else { return nil }
            var carry = digit
            for i in (0..<decoded.count).reversed() {
                let val = Int(decoded[i]) * 58 + carry
                decoded[i] = UInt8(val & 0xFF)
                carry = val >> 8
            }
            while carry > 0 {
                decoded.insert(UInt8(carry & 0xFF), at: 0)
                carry >>= 8
            }
        }
        while decoded.first == 0 && decoded.count > 0 {
            decoded.removeFirst()
        }
        var out = Data(repeating: 0, count: leadingOnes)
        out.append(contentsOf: decoded)
        return out
    }

    public static func base58CheckEncode(version: UInt8, payload: Data) -> String {
        var raw = Data(capacity: 1 + payload.count + 4)
        raw.append(version)
        raw.append(payload)
        let checksum = doubleSha256(raw).prefix(4)
        raw.append(checksum)
        return base58Encode(raw)
    }

    public static func base58CheckEncodeRaw(_ payload: Data) -> String {
        var raw = payload
        raw.append(doubleSha256(payload).prefix(4))
        return base58Encode(raw)
    }

    public static func base58CheckDecode(_ string: String) -> Data? {
        guard let decoded = base58Decode(string), decoded.count >= 5 else { return nil }
        let payload = decoded.prefix(decoded.count - 4)
        let provided = decoded.suffix(4)
        let expected = doubleSha256(Data(payload)).prefix(4)
        guard provided == expected else { return nil }
        return Data(payload)
    }

    // MARK: - CRC32 (IEEE 802.3 for Air-Gap QR frame integrity)

    private static let crc32Table: [UInt32] = {
        (0..<256).map { i -> UInt32 in
            var c = UInt32(i)
            for _ in 0..<8 {
                c = (c & 1) != 0 ? (0xEDB88320 ^ (c >> 1)) : (c >> 1)
            }
            return c
        }
    }()

    public static func crc32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFFFFFF
        for b in data {
            let idx = Int((crc ^ UInt32(b)) & 0xFF)
            crc = crc32Table[idx] ^ (crc >> 8)
        }
        return crc ^ 0xFFFFFFFF
    }

    // MARK: - Hex & Constant-Time Helpers

    public static func hexEncode(_ data: Data) -> String {
        data.map { String(format: "%02x", $0) }.joined()
    }

    public static func hexDecode(_ hex: String) -> Data? {
        let cleaned = hex.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "0x", with: "")
            .replacingOccurrences(of: "0X", with: "")
        guard cleaned.count % 2 == 0 else { return nil }
        var out = Data(capacity: cleaned.count / 2)
        var idx = cleaned.startIndex
        while idx < cleaned.endIndex {
            let next = cleaned.index(idx, offsetBy: 2)
            guard let b = UInt8(cleaned[idx..<next], radix: 16) else { return nil }
            out.append(b)
            idx = next
        }
        return out
    }

    public static func constantTimeEquals(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else { return false }
        var diff: UInt8 = 0
        for i in 0..<a.count {
            diff |= a[i] ^ b[i]
        }
        return diff == 0
    }

    public static func secureRandomBytes(count: Int) -> Data {
        var out = Data(count: count)
        out.withUnsafeMutableBytes { ptr in
            if let base = ptr.baseAddress {
                _ = SecRandomCopyBytes(kSecRandomDefault, count, base)
            }
        }
        return out
    }
}

public extension Data {
    var aegisHex: String { AegisHashUtils.hexEncode(self) }

    init?(aegisHex: String) {
        guard let decoded = AegisHashUtils.hexDecode(aegisHex) else { return nil }
        self = decoded
    }

    mutating func appendLE(_ value: UInt16) {
        var le = value.littleEndian
        Swift.withUnsafeBytes(of: &le) { append(contentsOf: $0) }
    }

    mutating func appendLE(_ value: UInt32) {
        var le = value.littleEndian
        Swift.withUnsafeBytes(of: &le) { append(contentsOf: $0) }
    }

    mutating func appendLE(_ value: UInt64) {
        var le = value.littleEndian
        Swift.withUnsafeBytes(of: &le) { append(contentsOf: $0) }
    }

    mutating func appendBE(_ value: UInt32) {
        var be = value.bigEndian
        Swift.withUnsafeBytes(of: &be) { append(contentsOf: $0) }
    }
}
