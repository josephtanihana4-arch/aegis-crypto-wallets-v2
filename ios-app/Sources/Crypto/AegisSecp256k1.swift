import Foundation

/// Pure-Swift 256-bit unsigned modular arithmetic & secp256k1 elliptic curve implementation
/// for real Bitcoin compressed public keys, BIP-32 child key derivation, RFC 6979 deterministic
/// ECDSA signing (with BIP-62 low-S normalization), DER encoding, and signature verification.
public enum AegisSecp256k1 {

    /// Fixed-width 256-bit unsigned integer stored as 4 little-endian 64-bit limbs.
    public struct UInt256: Equatable, Comparable, CustomStringConvertible {
        public var l0: UInt64
        public var l1: UInt64
        public var l2: UInt64
        public var l3: UInt64

        public static let zero = UInt256(0, 0, 0, 0)
        public static let one  = UInt256(1, 0, 0, 0)
        public static let two  = UInt256(2, 0, 0, 0)
        public static let three = UInt256(3, 0, 0, 0)
        public static let seven = UInt256(7, 0, 0, 0)

        public init(_ l0: UInt64, _ l1: UInt64, _ l2: UInt64, _ l3: UInt64) {
            self.l0 = l0; self.l1 = l1; self.l2 = l2; self.l3 = l3
        }

        public init(bigEndianData data: Data) {
            var padded = [UInt8](repeating: 0, count: 32)
            let slice = data.suffix(32)
            let offset = 32 - slice.count
            for (i, b) in slice.enumerated() {
                padded[offset + i] = b
            }
            func loadBE(_ start: Int) -> UInt64 {
                var v: UInt64 = 0
                for i in 0..<8 { v = (v << 8) | UInt64(padded[start + i]) }
                return v
            }
            self.l3 = loadBE(0)
            self.l2 = loadBE(8)
            self.l1 = loadBE(16)
            self.l0 = loadBE(24)
        }

        public init?(hex: String) {
            guard let d = AegisHashUtils.hexDecode(hex) else { return nil }
            self.init(bigEndianData: d)
        }

        public var bigEndianData: Data {
            var out = Data(capacity: 32)
            for limb in [l3, l2, l1, l0] {
                var be = limb.bigEndian
                withUnsafeBytes(of: &be) { out.append(contentsOf: $0) }
            }
            return out
        }

        public var isZero: Bool { (l0 | l1 | l2 | l3) == 0 }
        public var isOdd: Bool { (l0 & 1) == 1 }
        public var description: String { bigEndianData.aegisHex }

        public func bit(at index: Int) -> Bool {
            guard index >= 0 && index < 256 else { return false }
            let word = index >> 6
            let shift = index & 63
            switch word {
            case 0: return ((l0 >> shift) & 1) != 0
            case 1: return ((l1 >> shift) & 1) != 0
            case 2: return ((l2 >> shift) & 1) != 0
            default: return ((l3 >> shift) & 1) != 0
            }
        }

        public static func < (lhs: UInt256, rhs: UInt256) -> Bool {
            if lhs.l3 != rhs.l3 { return lhs.l3 < rhs.l3 }
            if lhs.l2 != rhs.l2 { return lhs.l2 < rhs.l2 }
            if lhs.l1 != rhs.l1 { return lhs.l1 < rhs.l1 }
            return lhs.l0 < rhs.l0
        }

        public static func addWithCarry(_ a: UInt256, _ b: UInt256) -> (UInt256, UInt64) {
            let (s0, c0) = a.l0.addingReportingOverflow(b.l0)
            let (s1a, c1a) = a.l1.addingReportingOverflow(b.l1)
            let (s1, c1b) = s1a.addingReportingOverflow(c0 ? 1 : 0)
            let c1 = c1a || c1b

            let (s2a, c2a) = a.l2.addingReportingOverflow(b.l2)
            let (s2, c2b) = s2a.addingReportingOverflow(c1 ? 1 : 0)
            let c2 = c2a || c2b

            let (s3a, c3a) = a.l3.addingReportingOverflow(b.l3)
            let (s3, c3b) = s3a.addingReportingOverflow(c2 ? 1 : 0)
            let c3: UInt64 = (c3a || c3b) ? 1 : 0
            return (UInt256(s0, s1, s2, s3), c3)
        }

        public static func subWithBorrow(_ a: UInt256, _ b: UInt256) -> (UInt256, UInt64) {
            let (d0, b0) = a.l0.subtractingReportingOverflow(b.l0)
            let (d1a, b1a) = a.l1.subtractingReportingOverflow(b.l1)
            let (d1, b1b) = d1a.subtractingReportingOverflow(b0 ? 1 : 0)
            let b1 = b1a || b1b

            let (d2a, b2a) = a.l2.subtractingReportingOverflow(b.l2)
            let (d2, b2b) = d2a.subtractingReportingOverflow(b1 ? 1 : 0)
            let b2 = b2a || b2b

            let (d3a, b3a) = a.l3.subtractingReportingOverflow(b.l3)
            let (d3, b3b) = d3a.subtractingReportingOverflow(b2 ? 1 : 0)
            let b3: UInt64 = (b3a || b3b) ? 1 : 0
            return (UInt256(d0, d1, d2, d3), b3)
        }

        public func shiftRight1() -> UInt256 {
            UInt256(
                (l0 >> 1) | (l1 << 63),
                (l1 >> 1) | (l2 << 63),
                (l2 >> 1) | (l3 << 63),
                l3 >> 1
            )
        }
    }

    // MARK: - secp256k1 Domain Constants

    /// Prime field p = 2^256 - 2^32 - 977
    public static let P = UInt256(0xFFFFFFFEFFFFFC2F, 0xFFFFFFFFFFFFFFFF, 0xFFFFFFFFFFFFFFFF, 0xFFFFFFFFFFFFFFFF)
    /// Curve order n
    public static let N = UInt256(0xBFD25E8CD0364141, 0xBAAEDCE6AF48A03B, 0xFFFFFFFFFFFFFFFE, 0xFFFFFFFFFFFFFFFF)
    /// Half curve order floor(n / 2) for BIP-62 low-S normalization
    public static let HalfN = UInt256(0x5DFE92F46681B20A, 0x5D576E7357A4501D, 0xFFFFFFFFFFFFFFFF, 0x7FFFFFFFFFFFFFFF)
    /// Generator Gx
    public static let Gx = UInt256(0x59F2815B16F81798, 0x029BFCDB2DCE28D9, 0x55A06295CE870B07, 0x79BE667EF9DCBBAC)
    /// Generator Gy
    public static let Gy = UInt256(0x9C47D08FFB10D4B8, 0xFD17B448A6855419, 0x5DA4FBFC0E1108A8, 0x483ADA7726A3C465)

    /// (p + 1) / 4 for square root mod p (since p ≡ 3 mod 4)
    private static let PPlus1Div4 = UInt256(0xFFFFFFFFBFFFFF0C, 0xFFFFFFFFFFFFFFFF, 0xFFFFFFFFFFFFFFFF, 0x3FFFFFFFFFFFFFFF)

    // MARK: - Modular Arithmetic (mod m)

    public static func modReduce(_ a: UInt256, mod m: UInt256) -> UInt256 {
        var r = a
        while r >= m {
            r = UInt256.subWithBorrow(r, m).0
        }
        return r
    }

    public static func modAdd(_ a: UInt256, _ b: UInt256, mod m: UInt256) -> UInt256 {
        let (sum, carry) = UInt256.addWithCarry(a, b)
        if carry != 0 || sum >= m {
            return UInt256.subWithBorrow(sum, m).0
        }
        return sum
    }

    public static func modSub(_ a: UInt256, _ b: UInt256, mod m: UInt256) -> UInt256 {
        let (diff, borrow) = UInt256.subWithBorrow(a, b)
        if borrow != 0 {
            return UInt256.addWithCarry(diff, m).0
        }
        return diff
    }

    public static func modMul(_ a: UInt256, _ b: UInt256, mod m: UInt256) -> UInt256 {
        let aa = [a.l0, a.l1, a.l2, a.l3]
        let bb = [b.l0, b.l1, b.l2, b.l3]
        var prod = [UInt64](repeating: 0, count: 8)
        for i in 0..<4 {
            var carry: UInt64 = 0
            for j in 0..<4 {
                let full = aa[i].multipliedFullWidth(by: bb[j])
                let (s1, c1) = prod[i + j].addingReportingOverflow(full.low)
                let (s2, c2) = s1.addingReportingOverflow(carry)
                prod[i + j] = s2
                carry = full.high &+ (c1 ? 1 : 0) &+ (c2 ? 1 : 0)
            }
            prod[i + 4] &+= carry
        }
        if m == P {
            return reduce512ModP(prod)
        }
        return reduce512ModGeneral(prod, mod: m)
    }

    /// Fast Solinas reduction mod p = 2^256 - 0x1000003D1
    private static func reduce512ModP(_ t: [UInt64]) -> UInt256 {
        // 2^256 ≡ 0x1000003D1 (mod p)
        let k: UInt64 = 0x1000003D1
        var acc = [UInt64](repeating: 0, count: 6)
        for i in 0..<4 { acc[i] = t[i] }
        var carry: UInt64 = 0
        for i in 0..<4 {
            let mul = t[i + 4].multipliedFullWidth(by: k)
            let (s1, c1) = acc[i].addingReportingOverflow(mul.low)
            let (s2, c2) = s1.addingReportingOverflow(carry)
            acc[i] = s2
            carry = mul.high &+ (c1 ? 1 : 0) &+ (c2 ? 1 : 0)
        }
        acc[4] = carry

        // Second fold for acc[4] * k
        if acc[4] != 0 {
            let mul = acc[4].multipliedFullWidth(by: k)
            let (s0, c0) = acc[0].addingReportingOverflow(mul.low)
            acc[0] = s0
            let (s1a, c1a) = acc[1].addingReportingOverflow(mul.high)
            let (s1, c1b) = s1a.addingReportingOverflow(c0 ? 1 : 0)
            acc[1] = s1
            let c1: UInt64 = (c1a || c1b) ? 1 : 0
            let (s2, c2) = acc[2].addingReportingOverflow(c1)
            acc[2] = s2
            let (s3, c3) = acc[3].addingReportingOverflow(c2 ? 1 : 0)
            acc[3] = s3
            if c3 {
                // One more fold of 2^256 ≡ k
                let r = UInt256(acc[0], acc[1], acc[2], acc[3])
                return modAdd(r, UInt256(k, 0, 0, 0), mod: P)
            }
        }
        var res = UInt256(acc[0], acc[1], acc[2], acc[3])
        while res >= P {
            res = UInt256.subWithBorrow(res, P).0
        }
        return res
    }

    private static func reduce512ModGeneral(_ prod: [UInt64], mod m: UInt256) -> UInt256 {
        var rem = UInt256.zero
        for wordIdx in (0..<8).reversed() {
            let word = prod[wordIdx]
            for bitIdx in (0..<64).reversed() {
                // rem = (rem * 2 + bit) mod m
                let (doubled, carry) = UInt256.addWithCarry(rem, rem)
                var next = doubled
                if ((word >> bitIdx) & 1) != 0 {
                    let (inc, c2) = UInt256.addWithCarry(next, UInt256.one)
                    next = inc
                    if carry != 0 || c2 != 0 || next >= m {
                        next = UInt256.subWithBorrow(next, m).0
                    }
                } else if carry != 0 || next >= m {
                    next = UInt256.subWithBorrow(next, m).0
                }
                rem = next
            }
        }
        return rem
    }

    public static func modPow(_ base: UInt256, _ exp: UInt256, mod m: UInt256) -> UInt256 {
        var result = UInt256.one
        var b = modReduce(base, mod: m)
        for bitIdx in 0..<256 {
            if exp.bit(at: bitIdx) {
                result = modMul(result, b, mod: m)
            }
            b = modMul(b, b, mod: m)
        }
        return result
    }

    public static func modInverse(_ a: UInt256, mod m: UInt256) -> UInt256 {
        // Binary extended Euclidean algorithm for modular inverse mod prime m
        guard !a.isZero else { return .zero }
        var u = modReduce(a, mod: m)
        var v = m
        var x1 = UInt256.one
        var x2 = UInt256.zero
        while u != .one && v != .one {
            while !u.isOdd {
                u = u.shiftRight1()
                if !x1.isOdd {
                    x1 = x1.shiftRight1()
                } else {
                    let (s, c) = UInt256.addWithCarry(x1, m)
                    x1 = UInt256(
                        (s.l0 >> 1) | (s.l1 << 63),
                        (s.l1 >> 1) | (s.l2 << 63),
                        (s.l2 >> 1) | (s.l3 << 63),
                        (s.l3 >> 1) | (c << 63)
                    )
                }
            }
            while !v.isOdd {
                v = v.shiftRight1()
                if !x2.isOdd {
                    x2 = x2.shiftRight1()
                } else {
                    let (s, c) = UInt256.addWithCarry(x2, m)
                    x2 = UInt256(
                        (s.l0 >> 1) | (s.l1 << 63),
                        (s.l1 >> 1) | (s.l2 << 63),
                        (s.l2 >> 1) | (s.l3 << 63),
                        (s.l3 >> 1) | (c << 63)
                    )
                }
            }
            if u >= v {
                u = UInt256.subWithBorrow(u, v).0
                x1 = modSub(x1, x2, mod: m)
            } else {
                v = UInt256.subWithBorrow(v, u).0
                x2 = modSub(x2, x1, mod: m)
            }
        }
        return u == .one ? modReduce(x1, mod: m) : modReduce(x2, mod: m)
    }

    // MARK: - Elliptic Curve Points (Affine & Jacobian)

    public struct AffinePoint: Equatable {
        public let x: UInt256
        public let y: UInt256
        public let isInfinity: Bool

        public static let infinity = AffinePoint(x: .zero, y: .zero, isInfinity: true)
        public static let generator = AffinePoint(x: Gx, y: Gy, isInfinity: false)

        public init(x: UInt256, y: UInt256, isInfinity: Bool = false) {
            self.x = x; self.y = y; self.isInfinity = isInfinity
        }

        public var compressedData: Data {
            guard !isInfinity else { return Data() }
            var out = Data(capacity: 33)
            out.append(y.isOdd ? 0x03 : 0x02)
            out.append(x.bigEndianData)
            return out
        }

        public var uncompressedData: Data {
            guard !isInfinity else { return Data() }
            var out = Data(capacity: 65)
            out.append(0x04)
            out.append(x.bigEndianData)
            out.append(y.bigEndianData)
            return out
        }
    }

    private struct JacobianPoint {
        var x: UInt256
        var y: UInt256
        var z: UInt256

        static let infinity = JacobianPoint(x: .zero, y: .one, z: .zero)
        var isInfinity: Bool { z.isZero }

        init(x: UInt256, y: UInt256, z: UInt256) {
            self.x = x; self.y = y; self.z = z
        }

        init(affine: AffinePoint) {
            if affine.isInfinity {
                self = .infinity
            } else {
                self.x = affine.x; self.y = affine.y; self.z = .one
            }
        }

        func toAffine() -> AffinePoint {
            if isInfinity { return .infinity }
            let zInv = modInverse(z, mod: P)
            let zInv2 = modMul(zInv, zInv, mod: P)
            let zInv3 = modMul(zInv2, zInv, mod: P)
            return AffinePoint(
                x: modMul(x, zInv2, mod: P),
                y: modMul(y, zInv3, mod: P),
                isInfinity: false
            )
        }
    }

    private static func pointDouble(_ p: JacobianPoint) -> JacobianPoint {
        if p.isInfinity || p.y.isZero { return .infinity }
        let x1 = p.x, y1 = p.y, z1 = p.z
        let a = modMul(x1, x1, mod: P)
        let b = modMul(y1, y1, mod: P)
        let c = modMul(b, b, mod: P)
        let x1PlusB = modAdd(x1, b, mod: P)
        let d = modMul(.two, modSub(modSub(modMul(x1PlusB, x1PlusB, mod: P), a, mod: P), c, mod: P), mod: P)
        let e = modMul(.three, a, mod: P)
        let f = modMul(e, e, mod: P)
        let x3 = modSub(f, modMul(.two, d, mod: P), mod: P)
        let eightC = modMul(UInt256(8, 0, 0, 0), c, mod: P)
        let y3 = modSub(modMul(e, modSub(d, x3, mod: P), mod: P), eightC, mod: P)
        let z3 = modMul(.two, modMul(y1, z1, mod: P), mod: P)
        return JacobianPoint(x: x3, y: y3, z: z3)
    }

    private static func pointAdd(_ p: JacobianPoint, _ q: JacobianPoint) -> JacobianPoint {
        if p.isInfinity { return q }
        if q.isInfinity { return p }
        let z1z1 = modMul(p.z, p.z, mod: P)
        let z2z2 = modMul(q.z, q.z, mod: P)
        let u1 = modMul(p.x, z2z2, mod: P)
        let u2 = modMul(q.x, z1z1, mod: P)
        let s1 = modMul(p.y, modMul(q.z, z2z2, mod: P), mod: P)
        let s2 = modMul(q.y, modMul(p.z, z1z1, mod: P), mod: P)
        if u1 == u2 {
            return s1 == s2 ? pointDouble(p) : .infinity
        }
        let h = modSub(u2, u1, mod: P)
        let twoH = modAdd(h, h, mod: P)
        let i = modMul(twoH, twoH, mod: P)
        let j = modMul(h, i, mod: P)
        let r = modMul(.two, modSub(s2, s1, mod: P), mod: P)
        let v = modMul(u1, i, mod: P)
        let x3 = modSub(modSub(modMul(r, r, mod: P), j, mod: P), modAdd(v, v, mod: P), mod: P)
        let y3 = modSub(modMul(r, modSub(v, x3, mod: P), mod: P), modMul(.two, modMul(s1, j, mod: P), mod: P), mod: P)
        let z1PlusZ2 = modAdd(p.z, q.z, mod: P)
        let z3 = modMul(modSub(modSub(modMul(z1PlusZ2, z1PlusZ2, mod: P), z1z1, mod: P), z2z2, mod: P), h, mod: P)
        return JacobianPoint(x: x3, y: y3, z: z3)
    }

    public static func scalarMultiply(scalar: UInt256, point: AffinePoint = .generator) -> AffinePoint {
        if scalar.isZero || point.isInfinity { return .infinity }
        var result = JacobianPoint.infinity
        let addend = JacobianPoint(affine: point)
        for bitIdx in (0..<256).reversed() {
            result = pointDouble(result)
            if scalar.bit(at: bitIdx) {
                result = pointAdd(result, addend)
            }
        }
        return result.toAffine()
    }

    public static func addPoints(_ a: AffinePoint, _ b: AffinePoint) -> AffinePoint {
        pointAdd(JacobianPoint(affine: a), JacobianPoint(affine: b)).toAffine()
    }

    // MARK: - Public Key Parsing & Derivation

    public static func deriveCompressedPublicKey(privateKey: Data) -> Data? {
        guard privateKey.count == 32 else { return nil }
        let k = UInt256(bigEndianData: privateKey)
        guard !k.isZero && k < N else { return nil }
        return scalarMultiply(scalar: k).compressedData
    }

    public static func parsePublicKey(_ data: Data) -> AffinePoint? {
        if data.count == 65 && data[0] == 0x04 {
            let x = UInt256(bigEndianData: Data(data[1..<33]))
            let y = UInt256(bigEndianData: Data(data[33..<65]))
            guard x < P && y < P else { return nil }
            let lhs = modMul(y, y, mod: P)
            let rhs = modAdd(modMul(modMul(x, x, mod: P), x, mod: P), .seven, mod: P)
            return lhs == rhs ? AffinePoint(x: x, y: y) : nil
        }
        if data.count == 33 && (data[0] == 0x02 || data[0] == 0x03) {
            let x = UInt256(bigEndianData: Data(data[1..<33]))
            guard x < P else { return nil }
            let rhs = modAdd(modMul(modMul(x, x, mod: P), x, mod: P), .seven, mod: P)
            var y = modPow(rhs, PPlus1Div4, mod: P)
            guard modMul(y, y, mod: P) == rhs else { return nil }
            let wantOdd = (data[0] == 0x03)
            if y.isOdd != wantOdd {
                y = modSub(P, y, mod: P)
            }
            return AffinePoint(x: x, y: y)
        }
        return nil
    }

    // MARK: - RFC 6979 Deterministic ECDSA Signing (Low-S) & Verification

    public struct ECDSASignature: Equatable {
        public let r: UInt256
        public let s: UInt256

        /// Strict BIP-66 DER encoding for Bitcoin SegWit/Legacy scripts.
        public var derEncoded: Data {
            func encodeInt(_ v: UInt256) -> Data {
                var bytes = [UInt8](v.bigEndianData)
                while bytes.count > 1 && bytes[0] == 0x00 && (bytes[1] & 0x80) == 0 {
                    bytes.removeFirst()
                }
                if let first = bytes.first, (first & 0x80) != 0 {
                    bytes.insert(0x00, at: 0)
                }
                var out = Data([0x02, UInt8(bytes.count)])
                out.append(contentsOf: bytes)
                return out
            }
            let rDer = encodeInt(r)
            let sDer = encodeInt(s)
            var seq = Data([0x30, UInt8(rDer.count + sDer.count)])
            seq.append(rDer)
            seq.append(sDer)
            return seq
        }
    }

    public static func signECDSA(messageHash32: Data, privateKey32: Data) -> ECDSASignature? {
        guard messageHash32.count == 32 && privateKey32.count == 32 else { return nil }
        let d = UInt256(bigEndianData: privateKey32)
        guard !d.isZero && d < N else { return nil }
        let z = modReduce(UInt256(bigEndianData: messageHash32), mod: N)

        // RFC 6979 deterministic nonce generation with HMAC-SHA256
        var v = Data(repeating: 0x01, count: 32)
        var k = Data(repeating: 0x00, count: 32)
        let xBytes = d.bigEndianData
        let h1Bytes = z.bigEndianData

        k = AegisHashUtils.hmacSha256(key: k, data: v + Data([0x00]) + xBytes + h1Bytes)
        v = AegisHashUtils.hmacSha256(key: k, data: v)
        k = AegisHashUtils.hmacSha256(key: k, data: v + Data([0x01]) + xBytes + h1Bytes)
        v = AegisHashUtils.hmacSha256(key: k, data: v)

        for _ in 0..<64 {
            v = AegisHashUtils.hmacSha256(key: k, data: v)
            let candidate = UInt256(bigEndianData: v)
            if !candidate.isZero && candidate < N {
                let point = scalarMultiply(scalar: candidate)
                let r = modReduce(point.x, mod: N)
                if !r.isZero {
                    let kInv = modInverse(candidate, mod: N)
                    var s = modMul(kInv, modAdd(z, modMul(r, d, mod: N), mod: N), mod: N)
                    if !s.isZero {
                        // BIP-62 Low-S canonicalization
                        if s > HalfN {
                            s = modSub(N, s, mod: N)
                        }
                        return ECDSASignature(r: r, s: s)
                    }
                }
            }
            k = AegisHashUtils.hmacSha256(key: k, data: v + Data([0x00]))
            v = AegisHashUtils.hmacSha256(key: k, data: v)
        }
        return nil
    }

    public static func verifyECDSA(signature: ECDSASignature, messageHash32: Data, publicKey: Data) -> Bool {
        guard messageHash32.count == 32 else { return false }
        guard !signature.r.isZero && signature.r < N && !signature.s.isZero && signature.s < N else { return false }
        guard let q = parsePublicKey(publicKey), !q.isInfinity else { return false }

        let z = modReduce(UInt256(bigEndianData: messageHash32), mod: N)
        let w = modInverse(signature.s, mod: N)
        let u1 = modMul(z, w, mod: N)
        let u2 = modMul(signature.r, w, mod: N)
        let p1 = scalarMultiply(scalar: u1, point: .generator)
        let p2 = scalarMultiply(scalar: u2, point: q)
        let rPoint = addPoints(p1, p2)
        guard !rPoint.isInfinity else { return false }
        return modReduce(rPoint.x, mod: N) == signature.r
    }
}
