package crypto

import (
	"bytes"
	"crypto/hmac"
	"crypto/sha256"
	"crypto/sha512"
	"crypto/subtle"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"hash"
	"math/bits"
)

// Standard RIPEMD-160 constants (ISO/IEC 10118-3).
const (
	RIPEMD160Size      = 20
	RIPEMD160BlockSize = 64
	Keccak256Size      = 32
)

var (
	ripemdR1 = [80]uint8{
		0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
		7, 4, 13, 1, 10, 6, 15, 3, 12, 0, 9, 5, 2, 14, 11, 8,
		3, 10, 14, 4, 9, 15, 8, 1, 2, 7, 0, 6, 13, 11, 5, 12,
		1, 9, 11, 10, 0, 8, 12, 4, 13, 3, 7, 15, 14, 5, 6, 2,
		4, 0, 5, 9, 7, 12, 2, 10, 14, 1, 3, 8, 11, 6, 15, 13,
	}
	ripemdR2 = [80]uint8{
		5, 14, 7, 0, 9, 2, 11, 4, 13, 6, 15, 8, 1, 10, 3, 12,
		6, 11, 3, 7, 0, 13, 5, 10, 14, 15, 8, 12, 4, 9, 1, 2,
		15, 5, 1, 3, 7, 14, 6, 9, 11, 8, 12, 2, 10, 0, 4, 13,
		8, 6, 4, 1, 3, 11, 15, 0, 5, 12, 2, 13, 9, 7, 10, 14,
		12, 15, 10, 4, 1, 5, 8, 7, 6, 2, 13, 14, 0, 3, 9, 11,
	}
	ripemdS1 = [80]uint8{
		11, 14, 15, 12, 5, 8, 7, 9, 11, 13, 14, 15, 6, 7, 9, 8,
		7, 6, 8, 13, 11, 9, 7, 15, 7, 12, 15, 9, 11, 7, 13, 12,
		11, 13, 6, 7, 14, 9, 13, 15, 14, 8, 13, 6, 5, 12, 7, 5,
		11, 12, 14, 15, 14, 15, 9, 8, 9, 14, 5, 6, 8, 6, 5, 12,
		9, 15, 5, 11, 6, 8, 13, 12, 5, 12, 13, 14, 11, 8, 5, 6,
	}
	ripemdS2 = [80]uint8{
		8, 9, 9, 11, 13, 15, 15, 5, 7, 7, 8, 11, 14, 14, 12, 6,
		9, 13, 15, 7, 12, 8, 9, 11, 7, 7, 12, 7, 6, 15, 13, 11,
		9, 7, 15, 11, 8, 6, 6, 14, 12, 13, 5, 14, 13, 13, 7, 5,
		15, 5, 8, 11, 14, 14, 6, 14, 6, 9, 12, 9, 12, 5, 15, 8,
		8, 5, 12, 9, 12, 5, 14, 6, 8, 13, 6, 5, 15, 13, 11, 11,
	}
)

type ripemd160Digest struct {
	s   [5]uint32
	x   [RIPEMD160BlockSize]byte
	nx  int
	len uint64
}

// NewRIPEMD160 returns a new streaming hash.Hash computing the RIPEMD-160 checksum.
func NewRIPEMD160() hash.Hash {
	d := new(ripemd160Digest)
	d.Reset()
	return d
}

func (d *ripemd160Digest) Reset() {
	d.s[0] = 0x67452301
	d.s[1] = 0xefcdab89
	d.s[2] = 0x98badcfe
	d.s[3] = 0x10325476
	d.s[4] = 0xc3d2e1f0
	d.nx = 0
	d.len = 0
}

func (d *ripemd160Digest) Size() int      { return RIPEMD160Size }
func (d *ripemd160Digest) BlockSize() int { return RIPEMD160BlockSize }

func (d *ripemd160Digest) Write(p []byte) (int, error) {
	nn := len(p)
	d.len += uint64(nn)
	if d.nx > 0 {
		n := copy(d.x[d.nx:], p)
		d.nx += n
		if d.nx == RIPEMD160BlockSize {
			d.block(d.x[:])
			d.nx = 0
		}
		p = p[n:]
	}
	for len(p) >= RIPEMD160BlockSize {
		d.block(p[:RIPEMD160BlockSize])
		p = p[RIPEMD160BlockSize:]
	}
	if len(p) > 0 {
		d.nx = copy(d.x[:], p)
	}
	return nn, nil
}

func (d *ripemd160Digest) Sum(in []byte) []byte {
	dc := *d
	var pad [RIPEMD160BlockSize]byte
	pad[0] = 0x80
	rem := dc.len % 64
	if rem < 56 {
		_, _ = dc.Write(pad[:56-rem])
	} else {
		_, _ = dc.Write(pad[:64+56-rem])
	}
	var lenBuf [8]byte
	binary.LittleEndian.PutUint64(lenBuf[:], d.len<<3)
	_, _ = dc.Write(lenBuf[:])

	var digest [RIPEMD160Size]byte
	for i := 0; i < 5; i++ {
		binary.LittleEndian.PutUint32(digest[i*4:], dc.s[i])
	}
	return append(in, digest[:]...)
}

func (d *ripemd160Digest) block(p []byte) {
	var x [16]uint32
	for i := 0; i < 16; i++ {
		x[i] = binary.LittleEndian.Uint32(p[i*4:])
	}
	a1, b1, c1, d1, e1 := d.s[0], d.s[1], d.s[2], d.s[3], d.s[4]
	a2, b2, c2, d2, e2 := a1, b1, c1, d1, e1

	for j := 0; j < 80; j++ {
		var f1, k1, f2, k2 uint32
		switch {
		case j < 16:
			f1 = b1 ^ c1 ^ d1
			k1 = 0x00000000
			f2 = b2 ^ (c2 | ^d2)
			k2 = 0x50a28be6
		case j < 32:
			f1 = (b1 & c1) | (^b1 & d1)
			k1 = 0x5a827999
			f2 = (b2 & d2) | (c2 & ^d2)
			k2 = 0x5c4dd124
		case j < 48:
			f1 = (b1 | ^c1) ^ d1
			k1 = 0x6ed9eba1
			f2 = (b2 | ^c2) ^ d2
			k2 = 0x6d703ef3
		case j < 64:
			f1 = (b1 & d1) | (c1 & ^d1)
			k1 = 0x8f1bbcdc
			f2 = (b2 & c2) | (^b2 & d2)
			k2 = 0x7a6d76e9
		default:
			f1 = b1 ^ (c1 | ^d1)
			k1 = 0xa953fd4e
			f2 = b2 ^ c2 ^ d2
			k2 = 0x00000000
		}

		t := bits.RotateLeft32(a1+f1+x[ripemdR1[j]]+k1, int(ripemdS1[j])) + e1
		a1, e1, d1, c1, b1 = e1, d1, bits.RotateLeft32(c1, 10), b1, t

		t = bits.RotateLeft32(a2+f2+x[ripemdR2[j]]+k2, int(ripemdS2[j])) + e2
		a2, e2, d2, c2, b2 = e2, d2, bits.RotateLeft32(c2, 10), b2, t
	}

	t := d.s[1] + c1 + d2
	d.s[1] = d.s[2] + d1 + e2
	d.s[2] = d.s[3] + e1 + a2
	d.s[3] = d.s[4] + a1 + b2
	d.s[4] = d.s[0] + b1 + c2
	d.s[0] = t
}

// RIPEMD160 computes the 20-byte RIPEMD-160 digest of data.
func RIPEMD160(data []byte) [RIPEMD160Size]byte {
	h := NewRIPEMD160()
	_, _ = h.Write(data)
	var out [RIPEMD160Size]byte
	copy(out[:], h.Sum(nil))
	return out
}

// SHA256 returns the 32-byte SHA-256 digest of data.
func SHA256(data []byte) []byte {
	sum := sha256.Sum256(data)
	return sum[:]
}

// DoubleSHA256 returns SHA-256(SHA-256(data)), used throughout Bitcoin.
func DoubleSHA256(data []byte) []byte {
	first := sha256.Sum256(data)
	second := sha256.Sum256(first[:])
	return second[:]
}

// Hash160 returns RIPEMD-160(SHA-256(data)), used for Bitcoin P2PKH/P2WPKH/BIP-32 fingerprints.
func Hash160(data []byte) []byte {
	s := sha256.Sum256(data)
	r := RIPEMD160(s[:])
	return r[:]
}

// HMACSHA256 computes HMAC-SHA256(key, data).
func HMACSHA256(key, data []byte) []byte {
	mac := hmac.New(sha256.New, key)
	_, _ = mac.Write(data)
	return mac.Sum(nil)
}

// HMACSHA512 computes HMAC-SHA512(key, data), used in BIP-32 and SLIP-0010.
func HMACSHA512(key, data []byte) []byte {
	mac := hmac.New(sha512.New, key)
	_, _ = mac.Write(data)
	return mac.Sum(nil)
}

// TaggedHash computes BIP-340 tagged hash: SHA256(SHA256(tag) || SHA256(tag) || msg).
func TaggedHash(tag string, msg ...[]byte) [32]byte {
	tagHash := sha256.Sum256([]byte(tag))
	h := sha256.New()
	_, _ = h.Write(tagHash[:])
	_, _ = h.Write(tagHash[:])
	for _, m := range msg {
		_, _ = h.Write(m)
	}
	var out [32]byte
	copy(out[:], h.Sum(nil))
	return out
}

// PBKDF2HMACSHA512 derives a key using RFC 2898 PBKDF2 with HMAC-SHA512 (BIP-39).
func PBKDF2HMACSHA512(password, salt []byte, iter, keyLen int) []byte {
	return pbkdf2Derive(sha512.New, password, salt, iter, keyLen)
}

// PBKDF2HMACSHA256 derives a key using RFC 2898 PBKDF2 with HMAC-SHA256 (Keystore & Vault).
func PBKDF2HMACSHA256(password, salt []byte, iter, keyLen int) []byte {
	return pbkdf2Derive(sha256.New, password, salt, iter, keyLen)
}

func pbkdf2Derive(hashFn func() hash.Hash, password, salt []byte, iter, keyLen int) []byte {
	if iter <= 0 || keyLen <= 0 {
		return nil
	}
	prf := hmac.New(hashFn, password)
	hashLen := prf.Size()
	numBlocks := (keyLen + hashLen - 1) / hashLen

	var buf [4]byte
	dk := make([]byte, 0, numBlocks*hashLen)
	u := make([]byte, hashLen)
	for block := 1; block <= numBlocks; block++ {
		prf.Reset()
		_, _ = prf.Write(salt)
		binary.BigEndian.PutUint32(buf[:], uint32(block))
		_, _ = prf.Write(buf[:])
		dk = prf.Sum(dk)
		t := dk[len(dk)-hashLen:]
		copy(u, t)

		for n := 2; n <= iter; n++ {
			prf.Reset()
			_, _ = prf.Write(u)
			u = u[:0]
			u = prf.Sum(u)
			for x := range u {
				t[x] ^= u[x]
			}
		}
	}
	ZeroBytes(u)
	return dk[:keyLen]
}

// Keccak-256 (original Keccak sponge with 0x01 domain separator, used in Trust Wallet V3 MAC).
var keccakRC = [24]uint64{
	0x0000000000000001, 0x0000000000008082, 0x800000000000808a, 0x8000000080008000,
	0x000000000000808b, 0x0000000080000001, 0x8000000080008081, 0x8000000000008009,
	0x000000000000008a, 0x0000000000000088, 0x0000000080008009, 0x000000008000000a,
	0x000000008000808b, 0x800000000000008b, 0x8000000000008089, 0x8000000000008003,
	0x8000000000008002, 0x8000000000000080, 0x000000000000800a, 0x800000008000000a,
	0x8000000080008081, 0x8000000000008080, 0x0000000080000001, 0x8000000080008008,
}

var keccakRot = [24]int{
	1, 3, 6, 10, 15, 21, 28, 36, 45, 55, 2, 14,
	27, 41, 56, 8, 25, 43, 62, 18, 39, 61, 20, 44,
}

var keccakPi = [24]int{
	10, 7, 11, 17, 18, 3, 5, 16, 8, 21, 24, 4,
	15, 23, 19, 13, 12, 2, 20, 14, 22, 9, 6, 1,
}

func keccakF1600(a *[25]uint64) {
	var c [5]uint64
	for round := 0; round < 24; round++ {
		for x := 0; x < 5; x++ {
			c[x] = a[x] ^ a[x+5] ^ a[x+10] ^ a[x+15] ^ a[x+20]
		}
		for x := 0; x < 5; x++ {
			t := c[(x+4)%5] ^ bits.RotateLeft64(c[(x+1)%5], 1)
			for y := 0; y < 25; y += 5 {
				a[x+y] ^= t
			}
		}
		t := a[1]
		for i := 0; i < 24; i++ {
			j := keccakPi[i]
			c[0] = a[j]
			a[j] = bits.RotateLeft64(t, keccakRot[i])
			t = c[0]
		}
		for y := 0; y < 25; y += 5 {
			for x := 0; x < 5; x++ {
				c[x] = a[y+x]
			}
			for x := 0; x < 5; x++ {
				a[y+x] ^= (^c[(x+1)%5]) & c[(x+2)%5]
			}
		}
		a[0] ^= keccakRC[round]
	}
}

// Keccak256 computes the 32-byte Keccak-256 hash (pre-NIST padding 0x01) of concatenated inputs.
func Keccak256(parts ...[]byte) []byte {
	const rate = 136
	var st [25]uint64
	var buf [rate]byte
	bufLen := 0

	absorb := func(block []byte) {
		for i := 0; i < rate/8; i++ {
			st[i] ^= binary.LittleEndian.Uint64(block[i*8:])
		}
		keccakF1600(&st)
	}

	for _, p := range parts {
		for len(p) > 0 {
			n := copy(buf[bufLen:], p)
			bufLen += n
			p = p[n:]
			if bufLen == rate {
				absorb(buf[:])
				bufLen = 0
			}
		}
	}

	for i := bufLen; i < rate; i++ {
		buf[i] = 0
	}
	buf[bufLen] = 0x01
	buf[rate-1] |= 0x80
	absorb(buf[:])

	out := make([]byte, Keccak256Size)
	for i := 0; i < 4; i++ {
		binary.LittleEndian.PutUint64(out[i*8:], st[i])
	}
	return out
}

// Scrypt implements RFC 7914 scrypt key derivation in pure Go standard library.
func Scrypt(password, salt []byte, N, r, p, keyLen int) ([]byte, error) {
	if N <= 1 || N&(N-1) != 0 {
		return nil, errors.New("scrypt: N must be a power of 2 greater than 1")
	}
	if r <= 0 || p <= 0 || keyLen <= 0 {
		return nil, errors.New("scrypt: invalid r, p, or keyLen")
	}
	if uint64(r)*uint64(p) >= 1<<30 || r > (1<<20)/128 || N > 1<<20 {
		return nil, errors.New("scrypt: parameters exceed safe memory limits")
	}

	b := PBKDF2HMACSHA256(password, salt, 1, p*128*r)
	defer ZeroBytes(b)

	xy := make([]uint32, 64*r)
	v := make([]uint32, 32*N*r)
	defer func() {
		for i := range xy {
			xy[i] = 0
		}
		for i := range v {
			v[i] = 0
		}
	}()

	for i := 0; i < p; i++ {
		scryptROMix(b[i*128*r:(i+1)*128*r], v, xy, N, r)
	}
	return PBKDF2HMACSHA256(password, b, 1, keyLen), nil
}

func salsaXOR(tmp *[16]uint32, inp, out []uint32) {
	w0 := tmp[0] ^ inp[0]
	w1 := tmp[1] ^ inp[1]
	w2 := tmp[2] ^ inp[2]
	w3 := tmp[3] ^ inp[3]
	w4 := tmp[4] ^ inp[4]
	w5 := tmp[5] ^ inp[5]
	w6 := tmp[6] ^ inp[6]
	w7 := tmp[7] ^ inp[7]
	w8 := tmp[8] ^ inp[8]
	w9 := tmp[9] ^ inp[9]
	w10 := tmp[10] ^ inp[10]
	w11 := tmp[11] ^ inp[11]
	w12 := tmp[12] ^ inp[12]
	w13 := tmp[13] ^ inp[13]
	w14 := tmp[14] ^ inp[14]
	w15 := tmp[15] ^ inp[15]

	x0, x1, x2, x3 := w0, w1, w2, w3
	x4, x5, x6, x7 := w4, w5, w6, w7
	x8, x9, x10, x11 := w8, w9, w10, w11
	x12, x13, x14, x15 := w12, w13, w14, w15

	for i := 0; i < 8; i += 2 {
		x4 ^= bits.RotateLeft32(x0+x12, 7)
		x8 ^= bits.RotateLeft32(x4+x0, 9)
		x12 ^= bits.RotateLeft32(x8+x4, 13)
		x0 ^= bits.RotateLeft32(x12+x8, 18)

		x9 ^= bits.RotateLeft32(x5+x1, 7)
		x13 ^= bits.RotateLeft32(x9+x5, 9)
		x1 ^= bits.RotateLeft32(x13+x9, 13)
		x5 ^= bits.RotateLeft32(x1+x13, 18)

		x14 ^= bits.RotateLeft32(x10+x6, 7)
		x2 ^= bits.RotateLeft32(x14+x10, 9)
		x6 ^= bits.RotateLeft32(x2+x14, 13)
		x10 ^= bits.RotateLeft32(x6+x2, 18)

		x3 ^= bits.RotateLeft32(x15+x11, 7)
		x7 ^= bits.RotateLeft32(x3+x15, 9)
		x11 ^= bits.RotateLeft32(x7+x3, 13)
		x15 ^= bits.RotateLeft32(x11+x7, 18)

		x1 ^= bits.RotateLeft32(x0+x3, 7)
		x2 ^= bits.RotateLeft32(x1+x0, 9)
		x3 ^= bits.RotateLeft32(x2+x1, 13)
		x0 ^= bits.RotateLeft32(x3+x2, 18)

		x6 ^= bits.RotateLeft32(x5+x4, 7)
		x7 ^= bits.RotateLeft32(x6+x5, 9)
		x4 ^= bits.RotateLeft32(x7+x6, 13)
		x5 ^= bits.RotateLeft32(x4+x7, 18)

		x11 ^= bits.RotateLeft32(x10+x9, 7)
		x8 ^= bits.RotateLeft32(x11+x10, 9)
		x9 ^= bits.RotateLeft32(x8+x11, 13)
		x10 ^= bits.RotateLeft32(x9+x8, 18)

		x12 ^= bits.RotateLeft32(x15+x14, 7)
		x13 ^= bits.RotateLeft32(x12+x15, 9)
		x14 ^= bits.RotateLeft32(x13+x12, 13)
		x15 ^= bits.RotateLeft32(x14+x13, 18)
	}

	x0 += w0
	x1 += w1
	x2 += w2
	x3 += w3
	x4 += w4
	x5 += w5
	x6 += w6
	x7 += w7
	x8 += w8
	x9 += w9
	x10 += w10
	x11 += w11
	x12 += w12
	x13 += w13
	x14 += w14
	x15 += w15

	out[0], tmp[0] = x0, x0
	out[1], tmp[1] = x1, x1
	out[2], tmp[2] = x2, x2
	out[3], tmp[3] = x3, x3
	out[4], tmp[4] = x4, x4
	out[5], tmp[5] = x5, x5
	out[6], tmp[6] = x6, x6
	out[7], tmp[7] = x7, x7
	out[8], tmp[8] = x8, x8
	out[9], tmp[9] = x9, x9
	out[10], tmp[10] = x10, x10
	out[11], tmp[11] = x11, x11
	out[12], tmp[12] = x12, x12
	out[13], tmp[13] = x13, x13
	out[14], tmp[14] = x14, x14
	out[15], tmp[15] = x15, x15
}

func scryptBlockMix(tmp *[16]uint32, in, out []uint32, r int) {
	copy(tmp[:], in[(2*r-1)*16:])
	for i := 0; i < 2*r; i += 2 {
		salsaXOR(tmp, in[i*16:], out[i*8:])
		salsaXOR(tmp, in[i*16+16:], out[i*8+r*16:])
	}
}

func scryptROMix(b []byte, v, xy []uint32, N, r int) {
	x := xy
	y := xy[32*r:]
	var tmp [16]uint32

	j := 0
	for i := 0; i < 32*r; i++ {
		x[i] = binary.LittleEndian.Uint32(b[j:])
		j += 4
	}
	for i := 0; i < N; i += 2 {
		copy(v[i*32*r:], x[:32*r])
		scryptBlockMix(&tmp, x, y, r)
		copy(v[(i+1)*32*r:], y[:32*r])
		scryptBlockMix(&tmp, y, x, r)
	}
	mask := uint32(N - 1)
	for i := 0; i < N; i += 2 {
		k := int(x[(2*r-1)*16] & mask)
		for q := 0; q < 32*r; q++ {
			x[q] ^= v[k*32*r+q]
		}
		scryptBlockMix(&tmp, x, y, r)

		k = int(y[(2*r-1)*16] & mask)
		for q := 0; q < 32*r; q++ {
			y[q] ^= v[k*32*r+q]
		}
		scryptBlockMix(&tmp, y, x, r)
	}
	j = 0
	for i := 0; i < 32*r; i++ {
		binary.LittleEndian.PutUint32(b[j:], x[i])
		j += 4
	}
}

// Base58 alphabet used by Bitcoin and Solana.
const Base58Alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"

var base58Index = func() [256]int8 {
	var t [256]int8
	for i := range t {
		t[i] = -1
	}
	for i := 0; i < len(Base58Alphabet); i++ {
		t[Base58Alphabet[i]] = int8(i)
	}
	return t
}()

// Base58Encode encodes raw bytes into standard Bitcoin/Solana Base58 string.
func Base58Encode(input []byte) string {
	if len(input) == 0 {
		return ""
	}
	zeros := 0
	for zeros < len(input) && input[zeros] == 0 {
		zeros++
	}
	size := (len(input)-zeros)*138/100 + 1
	buf := make([]byte, size)
	high := size - 1
	for _, b := range input[zeros:] {
		carry := int(b)
		i := size - 1
		for ; i > high || carry != 0; i-- {
			carry += 256 * int(buf[i])
			buf[i] = byte(carry % 58)
			carry /= 58
		}
		high = i
	}
	idx := 0
	for idx < size && buf[idx] == 0 {
		idx++
	}
	out := make([]byte, zeros+(size-idx))
	for i := 0; i < zeros; i++ {
		out[i] = '1'
	}
	for i := idx; i < size; i++ {
		out[zeros+i-idx] = Base58Alphabet[buf[i]]
	}
	return string(out)
}

// Base58Decode decodes a Base58 string into raw bytes.
func Base58Decode(encoded string) ([]byte, error) {
	if len(encoded) == 0 {
		return nil, errors.New("base58: empty input")
	}
	zeros := 0
	for zeros < len(encoded) && encoded[zeros] == '1' {
		zeros++
	}
	size := (len(encoded)-zeros)*733/1000 + 1
	buf := make([]byte, size)
	high := size - 1
	for i := zeros; i < len(encoded); i++ {
		ch := encoded[i]
		val := base58Index[ch]
		if val < 0 {
			return nil, fmt.Errorf("base58: invalid character %q at index %d", ch, i)
		}
		carry := int(val)
		j := size - 1
		for ; j > high || carry != 0; j-- {
			carry += 58 * int(buf[j])
			buf[j] = byte(carry & 0xff)
			carry >>= 8
		}
		high = j
	}
	idx := 0
	for idx < size && buf[idx] == 0 {
		idx++
	}
	out := make([]byte, zeros+(size-idx))
	copy(out[zeros:], buf[idx:])
	return out, nil
}

// Base58CheckEncode appends a 4-byte DoubleSHA256 checksum and Base58-encodes payload.
func Base58CheckEncode(payload []byte) string {
	chk := DoubleSHA256(payload)
	full := make([]byte, len(payload)+4)
	copy(full, payload)
	copy(full[len(payload):], chk[:4])
	return Base58Encode(full)
}

// Base58CheckDecode decodes a Base58Check string and verifies its 4-byte DoubleSHA256 checksum.
func Base58CheckDecode(encoded string) ([]byte, error) {
	raw, err := Base58Decode(encoded)
	if err != nil {
		return nil, err
	}
	if len(raw) < 5 {
		return nil, errors.New("base58check: decoded length too short")
	}
	payload := raw[:len(raw)-4]
	checksum := raw[len(raw)-4:]
	expected := DoubleSHA256(payload)[:4]
	if !ConstantTimeEqual(checksum, expected) {
		return nil, errors.New("base58check: checksum mismatch")
	}
	return payload, nil
}

// ConstantTimeEqual returns true iff a and b have identical length and contents.
func ConstantTimeEqual(a, b []byte) bool {
	if len(a) != len(b) {
		return false
	}
	return subtle.ConstantTimeCompare(a, b) == 1
}

// ZeroBytes overwrites sensitive byte slices with zeros.
func ZeroBytes(slices ...[]byte) {
	for _, s := range slices {
		for i := range s {
			s[i] = 0
		}
	}
}

// WriteCompactSize writes a Bitcoin CompactSize unsigned integer to buf.
func WriteCompactSize(buf *bytes.Buffer, n uint64) {
	switch {
	case n < 0xfd:
		buf.WriteByte(byte(n))
	case n <= 0xffff:
		buf.WriteByte(0xfd)
		var b [2]byte
		binary.LittleEndian.PutUint16(b[:], uint16(n))
		buf.Write(b[:])
	case n <= 0xffffffff:
		buf.WriteByte(0xfe)
		var b [4]byte
		binary.LittleEndian.PutUint32(b[:], uint32(n))
		buf.Write(b[:])
	default:
		buf.WriteByte(0xff)
		var b [8]byte
		binary.LittleEndian.PutUint64(b[:], n)
		buf.Write(b[:])
	}
}

// ReadCompactSize reads a Bitcoin CompactSize integer starting at offset.
func ReadCompactSize(data []byte, offset int) (uint64, int, error) {
	if offset >= len(data) {
		return 0, offset, errors.New("compactsize: unexpected EOF")
	}
	prefix := data[offset]
	offset++
	switch prefix {
	case 0xfd:
		if offset+2 > len(data) {
			return 0, offset, errors.New("compactsize: truncated uint16")
		}
		v := uint64(binary.LittleEndian.Uint16(data[offset : offset+2]))
		if v < 0xfd {
			return 0, offset, errors.New("compactsize: non-canonical uint16")
		}
		return v, offset + 2, nil
	case 0xfe:
		if offset+4 > len(data) {
			return 0, offset, errors.New("compactsize: truncated uint32")
		}
		v := uint64(binary.LittleEndian.Uint32(data[offset : offset+4]))
		if v <= 0xffff {
			return 0, offset, errors.New("compactsize: non-canonical uint32")
		}
		return v, offset + 4, nil
	case 0xff:
		if offset+8 > len(data) {
			return 0, offset, errors.New("compactsize: truncated uint64")
		}
		v := binary.LittleEndian.Uint64(data[offset : offset+8])
		if v <= 0xffffffff {
			return 0, offset, errors.New("compactsize: non-canonical uint64")
		}
		return v, offset + 8, nil
	default:
		return uint64(prefix), offset, nil
	}
}

// DecodeHexStrict decodes an even-length hex string (with optional 0x prefix).
func DecodeHexStrict(s string) ([]byte, error) {
	if len(s) >= 2 && (s[:2] == "0x" || s[:2] == "0X") {
		s = s[2:]
	}
	return hex.DecodeString(s)
}

// ReverseBytes returns a new reversed copy of b (e.g. Bitcoin txid wire <-> display order).
func ReverseBytes(b []byte) []byte {
	out := make([]byte, len(b))
	for i := range b {
		out[len(b)-1-i] = b[i]
	}
	return out
}
