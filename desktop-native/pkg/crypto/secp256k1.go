package crypto

import (
	"crypto/hmac"
	"crypto/sha256"
	"errors"
	"fmt"
	"math/big"
)

// secp256k1 domain parameters (SEC 2 v2.0).
var (
	Secp256k1P       = mustHexBigInt("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F")
	Secp256k1N       = mustHexBigInt("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141")
	Secp256k1Gx      = mustHexBigInt("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798")
	Secp256k1Gy      = mustHexBigInt("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8")
	Secp256k1HalfN   = new(big.Int).Rsh(Secp256k1N, 1)
	secp256k1SqrtExp = new(big.Int).Rsh(new(big.Int).Add(Secp256k1P, big.NewInt(1)), 2) // (P+1)/4 since P ≡ 3 (mod 4)
	secp256k1B       = big.NewInt(7)
	bigZero          = big.NewInt(0)
	bigOne           = big.NewInt(1)
	bigTwo           = big.NewInt(2)
	bigThree         = big.NewInt(3)
	bigFour          = big.NewInt(4)
	bigEight         = big.NewInt(8)
)

func mustHexBigInt(h string) *big.Int {
	v, ok := new(big.Int).SetString(h, 16)
	if !ok {
		panic("invalid hex big int: " + h)
	}
	return v
}

// Point represents an affine point on secp256k1. Infinity is represented by X == nil || Y == nil.
type Point struct {
	X *big.Int
	Y *big.Int
}

// IsInfinity reports whether p is the identity element (point at infinity).
func (p *Point) IsInfinity() bool {
	return p == nil || p.X == nil || p.Y == nil
}

// Clone returns a deep copy of p.
func (p *Point) Clone() *Point {
	if p.IsInfinity() {
		return &Point{}
	}
	return &Point{
		X: new(big.Int).Set(p.X),
		Y: new(big.Int).Set(p.Y),
	}
}

// IsOnCurve verifies y^2 ≡ x^3 + 7 (mod P) with 0 <= x,y < P.
func (p *Point) IsOnCurve() bool {
	if p.IsInfinity() {
		return false
	}
	if p.X.Sign() < 0 || p.X.Cmp(Secp256k1P) >= 0 || p.Y.Sign() < 0 || p.Y.Cmp(Secp256k1P) >= 0 {
		return false
	}
	y2 := new(big.Int).Mul(p.Y, p.Y)
	y2.Mod(y2, Secp256k1P)

	x3 := new(big.Int).Mul(p.X, p.X)
	x3.Mod(x3, Secp256k1P)
	x3.Mul(x3, p.X)
	x3.Add(x3, secp256k1B)
	x3.Mod(x3, Secp256k1P)

	return y2.Cmp(x3) == 0
}

// Generator returns the secp256k1 base point G.
func Generator() *Point {
	return &Point{
		X: new(big.Int).Set(Secp256k1Gx),
		Y: new(big.Int).Set(Secp256k1Gy),
	}
}

// Jacobian point (X, Y, Z) representing affine (X/Z^2, Y/Z^3).
type jacobianPoint struct {
	x, y, z *big.Int
}

func newJacInfinity() jacobianPoint {
	return jacobianPoint{
		x: new(big.Int),
		y: big.NewInt(1),
		z: new(big.Int),
	}
}

func toJacobian(p *Point) jacobianPoint {
	if p.IsInfinity() {
		return newJacInfinity()
	}
	return jacobianPoint{
		x: new(big.Int).Set(p.X),
		y: new(big.Int).Set(p.Y),
		z: big.NewInt(1),
	}
}

func fromJacobian(jp jacobianPoint) *Point {
	if jp.z.Sign() == 0 {
		return &Point{}
	}
	zInv := new(big.Int).ModInverse(jp.z, Secp256k1P)
	if zInv == nil {
		return &Point{}
	}
	zInv2 := modMul(zInv, zInv)
	zInv3 := modMul(zInv2, zInv)
	return &Point{
		X: modMul(jp.x, zInv2),
		Y: modMul(jp.y, zInv3),
	}
}

func modAdd(a, b *big.Int) *big.Int {
	r := new(big.Int).Add(a, b)
	if r.Cmp(Secp256k1P) >= 0 {
		r.Sub(r, Secp256k1P)
	}
	return r
}

func modSub(a, b *big.Int) *big.Int {
	r := new(big.Int).Sub(a, b)
	if r.Sign() < 0 {
		r.Add(r, Secp256k1P)
	}
	return r
}

func modMul(a, b *big.Int) *big.Int {
	r := new(big.Int).Mul(a, b)
	return r.Mod(r, Secp256k1P)
}

func jacobianDouble(p jacobianPoint) jacobianPoint {
	if p.z.Sign() == 0 || p.y.Sign() == 0 {
		return newJacInfinity()
	}
	y2 := modMul(p.y, p.y)
	s := modMul(bigFour, modMul(p.x, y2))
	m := modMul(bigThree, modMul(p.x, p.x))

	x3 := modSub(modMul(m, m), modMul(bigTwo, s))
	y4 := modMul(y2, y2)
	y3 := modSub(modMul(m, modSub(s, x3)), modMul(bigEight, y4))
	z3 := modMul(bigTwo, modMul(p.y, p.z))
	return jacobianPoint{x: x3, y: y3, z: z3}
}

func jacobianAdd(p, q jacobianPoint) jacobianPoint {
	if p.z.Sign() == 0 {
		return jacobianPoint{new(big.Int).Set(q.x), new(big.Int).Set(q.y), new(big.Int).Set(q.z)}
	}
	if q.z.Sign() == 0 {
		return jacobianPoint{new(big.Int).Set(p.x), new(big.Int).Set(p.y), new(big.Int).Set(p.z)}
	}

	z1z1 := modMul(p.z, p.z)
	z2z2 := modMul(q.z, q.z)
	u1 := modMul(p.x, z2z2)
	u2 := modMul(q.x, z1z1)
	s1 := modMul(p.y, modMul(q.z, z2z2))
	s2 := modMul(q.y, modMul(p.z, z1z1))

	if u1.Cmp(u2) == 0 {
		if s1.Cmp(s2) != 0 {
			return newJacInfinity()
		}
		return jacobianDouble(p)
	}

	h := modSub(u2, u1)
	r := modSub(s2, s1)
	hh := modMul(h, h)
	hhh := modMul(h, hh)
	v := modMul(u1, hh)

	x3 := modSub(modSub(modMul(r, r), hhh), modMul(bigTwo, v))
	y3 := modSub(modMul(r, modSub(v, x3)), modMul(s1, hhh))
	z3 := modMul(h, modMul(p.z, q.z))
	return jacobianPoint{x: x3, y: y3, z: z3}
}

// PointDouble returns 2*p on secp256k1.
func PointDouble(p *Point) *Point {
	if p.IsInfinity() {
		return &Point{}
	}
	return fromJacobian(jacobianDouble(toJacobian(p)))
}

// PointAdd returns p + q on secp256k1.
func PointAdd(p, q *Point) *Point {
	if p.IsInfinity() {
		return q.Clone()
	}
	if q.IsInfinity() {
		return p.Clone()
	}
	return fromJacobian(jacobianAdd(toJacobian(p), toJacobian(q)))
}

// ScalarMult computes k * p on secp256k1 using double-and-add in Jacobian coordinates.
func ScalarMult(p *Point, k *big.Int) *Point {
	if p.IsInfinity() || k == nil || k.Sign() == 0 {
		return &Point{}
	}
	scalar := new(big.Int).Mod(k, Secp256k1N)
	if scalar.Sign() == 0 {
		return &Point{}
	}

	res := newJacInfinity()
	addend := toJacobian(p)
	for i := scalar.BitLen() - 1; i >= 0; i-- {
		res = jacobianDouble(res)
		if scalar.Bit(i) == 1 {
			res = jacobianAdd(res, addend)
		}
	}
	return fromJacobian(res)
}

// ScalarBaseMult computes k * G on secp256k1.
func ScalarBaseMult(k *big.Int) *Point {
	return ScalarMult(Generator(), k)
}

// ScalarBaseMultBytes computes k * G from a 32-byte big-endian scalar.
func ScalarBaseMultBytes(privKey []byte) (*Point, error) {
	if len(privKey) != 32 {
		return nil, fmt.Errorf("secp256k1: private key must be 32 bytes, got %d", len(privKey))
	}
	d := new(big.Int).SetBytes(privKey)
	if d.Sign() <= 0 || d.Cmp(Secp256k1N) >= 0 {
		return nil, errors.New("secp256k1: private key scalar out of range [1, N-1]")
	}
	return ScalarBaseMult(d), nil
}

// SerializeCompressed encodes p into a 33-byte SEC1 compressed public key (0x02 / 0x03 prefix).
func (p *Point) SerializeCompressed() ([]byte, error) {
	if p.IsInfinity() || !p.IsOnCurve() {
		return nil, errors.New("secp256k1: cannot serialize invalid or infinity point")
	}
	out := make([]byte, 33)
	if p.Y.Bit(0) == 0 {
		out[0] = 0x02
	} else {
		out[0] = 0x03
	}
	xBytes := p.X.Bytes()
	copy(out[33-len(xBytes):], xBytes)
	return out, nil
}

// SerializeUncompressed encodes p into a 65-byte SEC1 uncompressed public key (0x04 prefix).
func (p *Point) SerializeUncompressed() ([]byte, error) {
	if p.IsInfinity() || !p.IsOnCurve() {
		return nil, errors.New("secp256k1: cannot serialize invalid or infinity point")
	}
	out := make([]byte, 65)
	out[0] = 0x04
	xBytes := p.X.Bytes()
	yBytes := p.Y.Bytes()
	copy(out[33-len(xBytes):33], xBytes)
	copy(out[65-len(yBytes):65], yBytes)
	return out, nil
}

// SerializeXOnly encodes the 32-byte BIP-340 x-only public key.
func (p *Point) SerializeXOnly() ([]byte, error) {
	if p.IsInfinity() || !p.IsOnCurve() {
		return nil, errors.New("secp256k1: invalid point for x-only serialization")
	}
	out := make([]byte, 32)
	xBytes := p.X.Bytes()
	copy(out[32-len(xBytes):], xBytes)
	return out, nil
}

// ParsePubKey decodes a 33-byte compressed or 65-byte uncompressed SEC1 secp256k1 public key.
func ParsePubKey(raw []byte) (*Point, error) {
	switch len(raw) {
	case 33:
		prefix := raw[0]
		if prefix != 0x02 && prefix != 0x03 {
			return nil, fmt.Errorf("secp256k1: invalid compressed pubkey prefix 0x%02x", prefix)
		}
		x := new(big.Int).SetBytes(raw[1:33])
		if x.Cmp(Secp256k1P) >= 0 {
			return nil, errors.New("secp256k1: pubkey X coordinate >= P")
		}
		y, err := computeYFromX(x, prefix == 0x03)
		if err != nil {
			return nil, err
		}
		pt := &Point{X: x, Y: y}
		if !pt.IsOnCurve() {
			return nil, errors.New("secp256k1: decoded point not on curve")
		}
		return pt, nil

	case 65:
		if raw[0] != 0x04 {
			return nil, fmt.Errorf("secp256k1: invalid uncompressed pubkey prefix 0x%02x", raw[0])
		}
		x := new(big.Int).SetBytes(raw[1:33])
		y := new(big.Int).SetBytes(raw[33:65])
		pt := &Point{X: x, Y: y}
		if !pt.IsOnCurve() {
			return nil, errors.New("secp256k1: uncompressed point not on curve")
		}
		return pt, nil

	default:
		return nil, fmt.Errorf("secp256k1: invalid pubkey length %d (expected 33 or 65)", len(raw))
	}
}

func computeYFromX(x *big.Int, odd bool) (*big.Int, error) {
	rhs := modMul(modMul(x, x), x)
	rhs = modAdd(rhs, secp256k1B)
	y := new(big.Int).Exp(rhs, secp256k1SqrtExp, Secp256k1P)
	if modMul(y, y).Cmp(rhs) != 0 {
		return nil, errors.New("secp256k1: x coordinate has no valid square root on curve")
	}
	isOdd := y.Bit(0) == 1
	if isOdd != odd {
		y = new(big.Int).Sub(Secp256k1P, y)
	}
	return y, nil
}

// LiftX implements BIP-340 lift_x: returns the point with coordinate x and even Y.
func LiftX(xOnly32 []byte) (*Point, error) {
	if len(xOnly32) != 32 {
		return nil, fmt.Errorf("bip340: x-only pubkey must be 32 bytes, got %d", len(xOnly32))
	}
	x := new(big.Int).SetBytes(xOnly32)
	if x.Cmp(Secp256k1P) >= 0 {
		return nil, errors.New("bip340: x coordinate >= field prime P")
	}
	y, err := computeYFromX(x, false)
	if err != nil {
		return nil, err
	}
	return &Point{X: x, Y: y}, nil
}

// PrivateKeyToCompressedPubKey derives the 33-byte compressed public key for a 32-byte private key.
func PrivateKeyToCompressedPubKey(privKey32 []byte) ([]byte, error) {
	pt, err := ScalarBaseMultBytes(privKey32)
	if err != nil {
		return nil, err
	}
	return pt.SerializeCompressed()
}

// ECDSASignature holds canonical (R, S) components of a secp256k1 ECDSA signature.
type ECDSASignature struct {
	R *big.Int
	S *big.Int
}

// SignECDSA computes a deterministic RFC 6979 (HMAC-SHA256) ECDSA signature with BIP-62 low-S normalization.
func SignECDSA(hash32, privKey32 []byte) (*ECDSASignature, error) {
	if len(hash32) != 32 {
		return nil, fmt.Errorf("ecdsa: message hash must be 32 bytes, got %d", len(hash32))
	}
	if len(privKey32) != 32 {
		return nil, fmt.Errorf("ecdsa: private key must be 32 bytes, got %d", len(privKey32))
	}
	d := new(big.Int).SetBytes(privKey32)
	if d.Sign() <= 0 || d.Cmp(Secp256k1N) >= 0 {
		return nil, errors.New("ecdsa: private key out of valid range")
	}

	z := new(big.Int).SetBytes(hash32)
	zReduced := new(big.Int).Mod(z, Secp256k1N)

	// RFC 6979 Section 3.2: HMAC-SHA256 DRBG
	bx := make([]byte, 64)
	dBytes := d.Bytes()
	copy(bx[32-len(dBytes):32], dBytes)
	zBytes := zReduced.Bytes()
	copy(bx[64-len(zBytes):64], zBytes)
	defer ZeroBytes(bx)

	v := make([]byte, 32)
	for i := range v {
		v[i] = 0x01
	}
	kKey := make([]byte, 32)
	defer ZeroBytes(v, kKey)

	hmacStep := func(key []byte, parts ...[]byte) []byte {
		m := hmac.New(sha256.New, key)
		for _, part := range parts {
			_, _ = m.Write(part)
		}
		return m.Sum(nil)
	}

	kKey = hmacStep(kKey, v, []byte{0x00}, bx)
	v = hmacStep(kKey, v)
	kKey = hmacStep(kKey, v, []byte{0x01}, bx)
	v = hmacStep(kKey, v)

	for attempt := 0; attempt < 1024; attempt++ {
		v = hmacStep(kKey, v)
		k := new(big.Int).SetBytes(v)
		if k.Sign() > 0 && k.Cmp(Secp256k1N) < 0 {
			rPt := ScalarBaseMult(k)
			r := new(big.Int).Mod(rPt.X, Secp256k1N)
			if r.Sign() != 0 {
				kInv := new(big.Int).ModInverse(k, Secp256k1N)
				if kInv != nil {
					s := new(big.Int).Mul(r, d)
					s.Add(s, z)
					s.Mul(s, kInv)
					s.Mod(s, Secp256k1N)
					if s.Sign() != 0 {
						// BIP-62 canonical low-S normalization
						if s.Cmp(Secp256k1HalfN) > 0 {
							s.Sub(Secp256k1N, s)
						}
						return &ECDSASignature{R: r, S: s}, nil
					}
				}
			}
		}
		kKey = hmacStep(kKey, v, []byte{0x00})
		v = hmacStep(kKey, v)
	}
	return nil, errors.New("ecdsa: failed to generate valid RFC 6979 nonce")
}

// VerifyECDSA verifies an ECDSA signature against a 32-byte digest and SEC1 public key.
func VerifyECDSA(hash32 []byte, sig *ECDSASignature, pubKeyBytes []byte) bool {
	if len(hash32) != 32 || sig == nil || sig.R == nil || sig.S == nil {
		return false
	}
	if sig.R.Sign() <= 0 || sig.R.Cmp(Secp256k1N) >= 0 {
		return false
	}
	if sig.S.Sign() <= 0 || sig.S.Cmp(Secp256k1N) >= 0 {
		return false
	}
	pub, err := ParsePubKey(pubKeyBytes)
	if err != nil {
		return false
	}
	z := new(big.Int).SetBytes(hash32)
	w := new(big.Int).ModInverse(sig.S, Secp256k1N)
	if w == nil {
		return false
	}
	u1 := new(big.Int).Mul(z, w)
	u1.Mod(u1, Secp256k1N)
	u2 := new(big.Int).Mul(sig.R, w)
	u2.Mod(u2, Secp256k1N)

	p1 := ScalarBaseMult(u1)
	p2 := ScalarMult(pub, u2)
	sum := PointAdd(p1, p2)
	if sum.IsInfinity() {
		return false
	}
	xModN := new(big.Int).Mod(sum.X, Secp256k1N)
	return xModN.Cmp(sig.R) == 0
}

// EncodeDER encodes (R, S) in strict BIP-66 DER format.
func (s *ECDSASignature) EncodeDER() []byte {
	rb := canonicalDERInt(s.R)
	sb := canonicalDERInt(s.S)
	seqLen := 4 + len(rb) + len(sb)
	out := make([]byte, 0, 2+seqLen)
	out = append(out, 0x30, byte(seqLen), 0x02, byte(len(rb)))
	out = append(out, rb...)
	out = append(out, 0x02, byte(len(sb)))
	out = append(out, sb...)
	return out
}

func canonicalDERInt(v *big.Int) []byte {
	b := v.Bytes()
	if len(b) == 0 {
		return []byte{0x00}
	}
	if b[0]&0x80 != 0 {
		out := make([]byte, len(b)+1)
		copy(out[1:], b)
		return out
	}
	return b
}

// DecodeDERSignature parses a strict BIP-66 DER-encoded ECDSA signature.
func DecodeDERSignature(der []byte) (*ECDSASignature, error) {
	if len(der) < 8 || len(der) > 73 {
		return nil, fmt.Errorf("der: invalid length %d", len(der))
	}
	if der[0] != 0x30 {
		return nil, errors.New("der: missing sequence tag 0x30")
	}
	if int(der[1]) != len(der)-2 {
		return nil, errors.New("der: sequence length mismatch")
	}
	if der[2] != 0x02 {
		return nil, errors.New("der: missing integer tag for R")
	}
	rLen := int(der[3])
	if rLen == 0 || 4+rLen+2 > len(der) {
		return nil, errors.New("der: invalid R length")
	}
	rBytes := der[4 : 4+rLen]
	if rBytes[0]&0x80 != 0 || (rLen > 1 && rBytes[0] == 0x00 && rBytes[1]&0x80 == 0) {
		return nil, errors.New("der: non-canonical R integer")
	}
	pos := 4 + rLen
	if der[pos] != 0x02 {
		return nil, errors.New("der: missing integer tag for S")
	}
	sLen := int(der[pos+1])
	if sLen == 0 || pos+2+sLen != len(der) {
		return nil, errors.New("der: invalid S length")
	}
	sBytes := der[pos+2 : pos+2+sLen]
	if sBytes[0]&0x80 != 0 || (sLen > 1 && sBytes[0] == 0x00 && sBytes[1]&0x80 == 0) {
		return nil, errors.New("der: non-canonical S integer")
	}
	r := new(big.Int).SetBytes(rBytes)
	s := new(big.Int).SetBytes(sBytes)
	if r.Sign() <= 0 || r.Cmp(Secp256k1N) >= 0 || s.Sign() <= 0 || s.Cmp(Secp256k1N) >= 0 {
		return nil, errors.New("der: R or S out of curve order range")
	}
	return &ECDSASignature{R: r, S: s}, nil
}

// TaprootTweakPubKey applies BIP-341 TapTweak to an internal public key (key-path only when merkleRoot is nil/empty).
// Returns the 32-byte x-only output key Q and whether Q had odd parity prior to x-only drop.
func TaprootTweakPubKey(internalPubKey []byte, merkleRoot []byte) ([]byte, bool, error) {
	var internalPt *Point
	var err error
	if len(internalPubKey) == 32 {
		internalPt, err = LiftX(internalPubKey)
	} else {
		internalPt, err = ParsePubKey(internalPubKey)
		if err == nil && internalPt.Y.Bit(0) == 1 {
			internalPt.Y = new(big.Int).Sub(Secp256k1P, internalPt.Y)
		}
	}
	if err != nil {
		return nil, false, err
	}
	xBytes, err := internalPt.SerializeXOnly()
	if err != nil {
		return nil, false, err
	}
	var tweakHash [32]byte
	if len(merkleRoot) == 0 {
		tweakHash = TaggedHash("TapTweak", xBytes)
	} else {
		tweakHash = TaggedHash("TapTweak", xBytes, merkleRoot)
	}
	t := new(big.Int).SetBytes(tweakHash[:])
	if t.Cmp(Secp256k1N) >= 0 {
		return nil, false, errors.New("taproot: tweak scalar >= N")
	}
	q := PointAdd(internalPt, ScalarBaseMult(t))
	if q.IsInfinity() {
		return nil, false, errors.New("taproot: tweaked point is at infinity")
	}
	outX, err := q.SerializeXOnly()
	if err != nil {
		return nil, false, err
	}
	return outX, q.Y.Bit(0) == 1, nil
}

// TaprootTweakPrivKey applies BIP-341 TapTweak to a 32-byte internal private key.
func TaprootTweakPrivKey(privKey32, merkleRoot []byte) ([]byte, error) {
	if len(privKey32) != 32 {
		return nil, errors.New("taproot: private key must be 32 bytes")
	}
	d := new(big.Int).SetBytes(privKey32)
	if d.Sign() <= 0 || d.Cmp(Secp256k1N) >= 0 {
		return nil, errors.New("taproot: private key out of range")
	}
	pt := ScalarBaseMult(d)
	if pt.Y.Bit(0) == 1 {
		d = new(big.Int).Sub(Secp256k1N, d)
	}
	xBytes, err := pt.SerializeXOnly()
	if err != nil {
		return nil, err
	}
	var tweakHash [32]byte
	if len(merkleRoot) == 0 {
		tweakHash = TaggedHash("TapTweak", xBytes)
	} else {
		tweakHash = TaggedHash("TapTweak", xBytes, merkleRoot)
	}
	t := new(big.Int).SetBytes(tweakHash[:])
	if t.Cmp(Secp256k1N) >= 0 {
		return nil, errors.New("taproot: tweak scalar >= N")
	}
	tweaked := new(big.Int).Add(d, t)
	tweaked.Mod(tweaked, Secp256k1N)
	if tweaked.Sign() == 0 {
		return nil, errors.New("taproot: tweaked private key is zero")
	}
	return bigIntTo32Bytes(tweaked), nil
}

// SignSchnorrBIP340 creates a 64-byte BIP-340 Schnorr signature over msg32 using auxRand32 (may be zeroed for deterministic).
func SignSchnorrBIP340(msg32, privKey32, auxRand32 []byte) ([]byte, error) {
	if len(msg32) != 32 || len(privKey32) != 32 {
		return nil, errors.New("bip340: msg and privKey must be 32 bytes")
	}
	aux := make([]byte, 32)
	if len(auxRand32) == 32 {
		copy(aux, auxRand32)
	}
	d0 := new(big.Int).SetBytes(privKey32)
	if d0.Sign() <= 0 || d0.Cmp(Secp256k1N) >= 0 {
		return nil, errors.New("bip340: private key out of range")
	}
	pPt := ScalarBaseMult(d0)
	d := new(big.Int).Set(d0)
	if pPt.Y.Bit(0) == 1 {
		d.Sub(Secp256k1N, d)
	}
	px, err := pPt.SerializeXOnly()
	if err != nil {
		return nil, err
	}
	dBytes := bigIntTo32Bytes(d)
	defer ZeroBytes(dBytes)

	auxHash := TaggedHash("BIP0340/aux", aux)
	t := make([]byte, 32)
	for i := 0; i < 32; i++ {
		t[i] = dBytes[i] ^ auxHash[i]
	}
	nonceHash := TaggedHash("BIP0340/nonce", t, px, msg32)
	k0 := new(big.Int).Mod(new(big.Int).SetBytes(nonceHash[:]), Secp256k1N)
	if k0.Sign() == 0 {
		return nil, errors.New("bip340: nonce derived to zero")
	}
	rPt := ScalarBaseMult(k0)
	k := new(big.Int).Set(k0)
	if rPt.Y.Bit(0) == 1 {
		k.Sub(Secp256k1N, k)
	}
	rx, err := rPt.SerializeXOnly()
	if err != nil {
		return nil, err
	}
	eHash := TaggedHash("BIP0340/challenge", rx, px, msg32)
	e := new(big.Int).Mod(new(big.Int).SetBytes(eHash[:]), Secp256k1N)

	s := new(big.Int).Mul(e, d)
	s.Add(s, k)
	s.Mod(s, Secp256k1N)

	sig := make([]byte, 64)
	copy(sig[0:32], rx)
	copy(sig[32:64], bigIntTo32Bytes(s))
	return sig, nil
}

// VerifySchnorrBIP340 verifies a 64-byte BIP-340 Schnorr signature against a 32-byte x-only pubkey.
func VerifySchnorrBIP340(msg32, sig64, xOnlyPub32 []byte) bool {
	if len(msg32) != 32 || len(sig64) != 64 || len(xOnlyPub32) != 32 {
		return false
	}
	pub, err := LiftX(xOnlyPub32)
	if err != nil {
		return false
	}
	r := new(big.Int).SetBytes(sig64[0:32])
	s := new(big.Int).SetBytes(sig64[32:64])
	if r.Cmp(Secp256k1P) >= 0 || s.Cmp(Secp256k1N) >= 0 {
		return false
	}
	eHash := TaggedHash("BIP0340/challenge", sig64[0:32], xOnlyPub32, msg32)
	e := new(big.Int).Mod(new(big.Int).SetBytes(eHash[:]), Secp256k1N)

	sG := ScalarBaseMult(s)
	negE := new(big.Int).Sub(Secp256k1N, e)
	negEP := ScalarMult(pub, negE)
	rPt := PointAdd(sG, negEP)
	if rPt.IsInfinity() || rPt.Y.Bit(0) != 0 {
		return false
	}
	return rPt.X.Cmp(r) == 0
}

func bigIntTo32Bytes(v *big.Int) []byte {
	out := make([]byte, 32)
	b := v.Bytes()
	if len(b) > 32 {
		copy(out, b[len(b)-32:])
	} else {
		copy(out[32-len(b):], b)
	}
	return out
}
