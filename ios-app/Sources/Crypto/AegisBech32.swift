import Foundation

/// Full BIP-173 (Bech32) and BIP-350 (Bech32m) encoder, decoder, and SegWit validator
/// for Bitcoin Native SegWit v0 (bc1q / tb1q) and Taproot v1 (bc1p / tb1p) across iPhone, iPad, and Mac.
public enum AegisBech32 {

    public enum Encoding: Equatable {
        case bech32
        case bech32m

        var checksumConstant: UInt32 {
            switch self {
            case .bech32: return 1
            case .bech32m: return 0x2bc830a3
            }
        }
    }

    public enum Bech32Error: Error, LocalizedError, Equatable {
        case invalidCharacter
        case mixedCase
        case invalidLength
        case missingSeparator
        case invalidChecksum
        case invalidBitConversion
        case invalidWitnessVersion(UInt8)
        case invalidWitnessProgramLength(Int)
        case mismatchedEncodingForVersion

        public var errorDescription: String? {
            switch self {
            case .invalidCharacter: return "Invalid Bech32 character."
            case .mixedCase: return "Bech32 string cannot mix upper and lower case."
            case .invalidLength: return "Bech32 string length out of bounds."
            case .missingSeparator: return "Missing Bech32 separator '1'."
            case .invalidChecksum: return "Invalid Bech32/Bech32m checksum."
            case .invalidBitConversion: return "Invalid 5-bit/8-bit group conversion."
            case .invalidWitnessVersion(let v): return "Invalid SegWit witness version \(v)."
            case .invalidWitnessProgramLength(let n): return "Invalid SegWit witness program length \(n)."
            case .mismatchedEncodingForVersion: return "Witness version requires Bech32 (v0) or Bech32m (v1+)."
            }
        }
    }

    public struct DecodedAddress: Equatable {
        public let hrp: String
        public let witnessVersion: UInt8
        public let witnessProgram: Data
        public let encoding: Encoding
    }

    private static let charset: [Character] = Array("qpzry9x8gf2tvdw0s3jn54khce6mua7l")
    private static let charsetRev: [Int8] = [
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        15, -1, 10, 17, 21, 20, 26, 30,  7,  5, -1, -1, -1, -1, -1, -1,
        -1, 29, -1, 24, 13, 25,  9,  8, 23, -1, 18, 22, 31, 27, 19, -1,
         1,  0,  3, 16, 11, 28, 12, 14,  6,  4,  2, -1, -1, -1, -1, -1,
        -1, 29, -1, 24, 13, 25,  9,  8, 23, -1, 18, 22, 31, 27, 19, -1,
         1,  0,  3, 16, 11, 28, 12, 14,  6,  4,  2, -1, -1, -1, -1, -1
    ]

    private static func polymod(_ values: [UInt8]) -> UInt32 {
        let gen: [UInt32] = [0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3]
        var chk: UInt32 = 1
        for v in values {
            let top = chk >> 25
            chk = ((chk & 0x1ffffff) << 5) ^ UInt32(v)
            for i in 0..<5 {
                if ((top >> i) & 1) != 0 {
                    chk ^= gen[i]
                }
            }
        }
        return chk
    }

    private static func hrpExpand(_ hrp: String) -> [UInt8] {
        var ret: [UInt8] = []
        ret.reserveCapacity(hrp.utf8.count * 2 + 1)
        for c in hrp.utf8 { ret.append(c >> 5) }
        ret.append(0)
        for c in hrp.utf8 { ret.append(c & 31) }
        return ret
    }

    private static func createChecksum(hrp: String, data: [UInt8], encoding: Encoding) -> [UInt8] {
        let values = hrpExpand(hrp) + data + [0, 0, 0, 0, 0, 0]
        let mod = polymod(values) ^ encoding.checksumConstant
        return (0..<6).map { i in UInt8((mod >> (5 * (5 - i))) & 31) }
    }

    private static func verifyChecksum(hrp: String, data: [UInt8]) -> Encoding? {
        let res = polymod(hrpExpand(hrp) + data)
        if res == Encoding.bech32.checksumConstant { return .bech32 }
        if res == Encoding.bech32m.checksumConstant { return .bech32m }
        return nil
    }

    public static func convertBits(data: [UInt8], fromBits: Int, toBits: Int, pad: Bool) throws -> [UInt8] {
        var acc = 0
        var bits = 0
        var ret: [UInt8] = []
        let maxv = (1 << toBits) - 1
        let maxAcc = (1 << (fromBits + toBits - 1)) - 1
        for value in data {
            if Int(value) >> fromBits != 0 {
                throw Bech32Error.invalidBitConversion
            }
            acc = ((acc << fromBits) | Int(value)) & maxAcc
            bits += fromBits
            while bits >= toBits {
                bits -= toBits
                ret.append(UInt8((acc >> bits) & maxv))
            }
        }
        if pad {
            if bits > 0 {
                ret.append(UInt8((acc << (toBits - bits)) & maxv))
            }
        } else if bits >= fromBits || ((acc << (toBits - bits)) & maxv) != 0 {
            throw Bech32Error.invalidBitConversion
        }
        return ret
    }

    public static func encode(hrp: String, values: [UInt8], encoding: Encoding) -> String {
        let lowerHrp = hrp.lowercased()
        let combined = values + createChecksum(hrp: lowerHrp, data: values, encoding: encoding)
        return lowerHrp + "1" + String(combined.map { charset[Int($0)] })
    }

    public static func decode(_ bechString: String) throws -> (hrp: String, data: [UInt8], encoding: Encoding) {
        guard bechString.count >= 8 && bechString.count <= 90 else {
            throw Bech32Error.invalidLength
        }
        var hasLower = false
        var hasUpper = false
        for scalar in bechString.unicodeScalars {
            let v = scalar.value
            if v < 33 || v > 126 { throw Bech32Error.invalidCharacter }
            if v >= 97 && v <= 122 { hasLower = true }
            if v >= 65 && v <= 90 { hasUpper = true }
        }
        if hasLower && hasUpper { throw Bech32Error.mixedCase }

        let lowered = bechString.lowercased()
        guard let pos = lowered.lastIndex(of: "1") else { throw Bech32Error.missingSeparator }
        let hrp = String(lowered[..<pos])
        let dataPart = lowered[lowered.index(after: pos)...]
        guard !hrp.isEmpty && dataPart.count >= 6 else { throw Bech32Error.invalidLength }

        var data: [UInt8] = []
        data.reserveCapacity(dataPart.count)
        for byte in dataPart.utf8 {
            guard byte < 128 else { throw Bech32Error.invalidCharacter }
            let val = charsetRev[Int(byte)]
            guard val >= 0 else { throw Bech32Error.invalidCharacter }
            data.append(UInt8(val))
        }

        guard let encoding = verifyChecksum(hrp: hrp, data: data) else {
            throw Bech32Error.invalidChecksum
        }
        return (hrp, Array(data.dropLast(6)), encoding)
    }

    public static func encodeSegWit(hrp: String, witnessVersion: UInt8, witnessProgram: Data) throws -> String {
        guard witnessVersion <= 16 else { throw Bech32Error.invalidWitnessVersion(witnessVersion) }
        guard witnessProgram.count >= 2 && witnessProgram.count <= 40 else {
            throw Bech32Error.invalidWitnessProgramLength(witnessProgram.count)
        }
        if witnessVersion == 0 && witnessProgram.count != 20 && witnessProgram.count != 32 {
            throw Bech32Error.invalidWitnessProgramLength(witnessProgram.count)
        }
        let converted = try convertBits(data: [UInt8](witnessProgram), fromBits: 8, toBits: 5, pad: true)
        let encoding: Encoding = (witnessVersion == 0) ? .bech32 : .bech32m
        return encode(hrp: hrp, values: [witnessVersion] + converted, encoding: encoding)
    }

    public static func decodeSegWit(_ address: String) throws -> DecodedAddress {
        let (hrp, data, encoding) = try decode(address)
        guard let version = data.first else { throw Bech32Error.invalidLength }
        guard version <= 16 else { throw Bech32Error.invalidWitnessVersion(version) }
        if version == 0 && encoding != .bech32 { throw Bech32Error.mismatchedEncodingForVersion }
        if version != 0 && encoding != .bech32m { throw Bech32Error.mismatchedEncodingForVersion }

        let programBytes = try convertBits(data: Array(data.dropFirst()), fromBits: 5, toBits: 8, pad: false)
        guard programBytes.count >= 2 && programBytes.count <= 40 else {
            throw Bech32Error.invalidWitnessProgramLength(programBytes.count)
        }
        if version == 0 && programBytes.count != 20 && programBytes.count != 32 {
            throw Bech32Error.invalidWitnessProgramLength(programBytes.count)
        }
        return DecodedAddress(hrp: hrp, witnessVersion: version, witnessProgram: Data(programBytes), encoding: encoding)
    }
}
