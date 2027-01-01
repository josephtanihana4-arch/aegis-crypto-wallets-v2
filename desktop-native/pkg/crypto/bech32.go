package crypto

import (
	"errors"
	"fmt"
	"strings"
)

// Bech32 / Bech32m encoding constants (BIP-173 and BIP-350).
const (
	Bech32Charset = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

	Bech32Const  uint32 = 1
	Bech32mConst uint32 = 0x2bc830a3
)

// Bech32Encoding identifies whether a checksum follows BIP-173 or BIP-350.
type Bech32Encoding int

const (
	EncodingInvalid Bech32Encoding = iota
	EncodingBech32
	EncodingBech32m
)

func (e Bech32Encoding) String() string {
	switch e {
	case EncodingBech32:
		return "bech32"
	case EncodingBech32m:
		return "bech32m"
	default:
		return "invalid"
	}
}

var bech32RevTable = func() [128]int8 {
	var t [128]int8
	for i := range t {
		t[i] = -1
	}
	for i := 0; i < len(Bech32Charset); i++ {
		t[Bech32Charset[i]] = int8(i)
	}
	return t
}()

var bech32Gen = [5]uint32{0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3}

func bech32Polymod(values []byte) uint32 {
	chk := uint32(1)
	for _, v := range values {
		top := chk >> 25
		chk = ((chk & 0x1ffffff) << 5) ^ uint32(v)
		for i := 0; i < 5; i++ {
			if (top>>uint(i))&1 != 0 {
				chk ^= bech32Gen[i]
			}
		}
	}
	return chk
}

func bech32HRPExpand(hrp string) []byte {
	out := make([]byte, 0, len(hrp)*2+1)
	for i := 0; i < len(hrp); i++ {
		out = append(out, hrp[i]>>5)
	}
	out = append(out, 0)
	for i := 0; i < len(hrp); i++ {
		out = append(out, hrp[i]&31)
	}
	return out
}

func bech32CreateChecksum(hrp string, data []byte, enc Bech32Encoding) [6]byte {
	values := make([]byte, 0, len(hrp)*2+1+len(data)+6)
	values = append(values, bech32HRPExpand(hrp)...)
	values = append(values, data...)
	values = append(values, 0, 0, 0, 0, 0, 0)

	target := Bech32Const
	if enc == EncodingBech32m {
		target = Bech32mConst
	}
	mod := bech32Polymod(values) ^ target
	var chk [6]byte
	for i := 0; i < 6; i++ {
		chk[i] = byte((mod >> uint(5*(5-i))) & 31)
	}
	return chk
}

func bech32VerifyChecksum(hrp string, data []byte) Bech32Encoding {
	values := make([]byte, 0, len(hrp)*2+1+len(data))
	values = append(values, bech32HRPExpand(hrp)...)
	values = append(values, data...)
	switch bech32Polymod(values) {
	case Bech32Const:
		return EncodingBech32
	case Bech32mConst:
		return EncodingBech32m
	default:
		return EncodingInvalid
	}
}

// Bech32Encode encodes a human-readable part and 5-bit data slice using Bech32 or Bech32m.
func Bech32Encode(hrp string, data5 []byte, enc Bech32Encoding) (string, error) {
	if len(hrp) < 1 || len(hrp) > 83 {
		return "", errors.New("bech32: invalid HRP length")
	}
	if enc != EncodingBech32 && enc != EncodingBech32m {
		return "", errors.New("bech32: unsupported encoding variant")
	}
	lower := strings.ToLower(hrp)
	for i := 0; i < len(lower); i++ {
		if lower[i] < 33 || lower[i] > 126 {
			return "", fmt.Errorf("bech32: invalid HRP character 0x%02x", lower[i])
		}
	}
	for i, d := range data5 {
		if d > 31 {
			return "", fmt.Errorf("bech32: data value %d out of 5-bit range at %d", d, i)
		}
	}
	chk := bech32CreateChecksum(lower, data5, enc)
	var sb strings.Builder
	sb.Grow(len(lower) + 1 + len(data5) + 6)
	sb.WriteString(lower)
	sb.WriteByte('1')
	for _, d := range data5 {
		sb.WriteByte(Bech32Charset[d])
	}
	for _, c := range chk {
		sb.WriteByte(Bech32Charset[c])
	}
	if sb.Len() > 90 {
		return "", fmt.Errorf("bech32: encoded string exceeds 90 characters (%d)", sb.Len())
	}
	return sb.String(), nil
}

// Bech32Decode decodes and verifies a Bech32 or Bech32m string, returning HRP, 5-bit payload, and encoding type.
func Bech32Decode(str string) (string, []byte, Bech32Encoding, error) {
	if len(str) < 8 || len(str) > 90 {
		return "", nil, EncodingInvalid, fmt.Errorf("bech32: invalid length %d", len(str))
	}
	hasLower, hasUpper := false, false
	for i := 0; i < len(str); i++ {
		ch := str[i]
		if ch < 33 || ch > 126 {
			return "", nil, EncodingInvalid, fmt.Errorf("bech32: out-of-range character 0x%02x", ch)
		}
		if ch >= 'a' && ch <= 'z' {
			hasLower = true
		} else if ch >= 'A' && ch <= 'Z' {
			hasUpper = true
		}
	}
	if hasLower && hasUpper {
		return "", nil, EncodingInvalid, errors.New("bech32: mixed case is forbidden")
	}

	lower := strings.ToLower(str)
	pos := strings.LastIndexByte(lower, '1')
	if pos < 1 || pos+7 > len(lower) {
		return "", nil, EncodingInvalid, errors.New("bech32: invalid separator position")
	}
	hrp := lower[:pos]
	dataPart := lower[pos+1:]
	data := make([]byte, len(dataPart))
	for i := 0; i < len(dataPart); i++ {
		ch := dataPart[i]
		if ch >= 128 || bech32RevTable[ch] == -1 {
			return "", nil, EncodingInvalid, fmt.Errorf("bech32: invalid data character %q", ch)
		}
		data[i] = byte(bech32RevTable[ch])
	}

	enc := bech32VerifyChecksum(hrp, data)
	if enc == EncodingInvalid {
		return "", nil, EncodingInvalid, errors.New("bech32: invalid checksum")
	}
	return hrp, data[:len(data)-6], enc, nil
}

// ConvertBits converts a byte slice from fromBits-per-element to toBits-per-element.
func ConvertBits(data []byte, fromBits, toBits uint, pad bool) ([]byte, error) {
	if fromBits == 0 || toBits == 0 || fromBits > 8 || toBits > 8 {
		return nil, errors.New("bech32: invalid bit group size")
	}
	acc := uint32(0)
	bitsCount := uint(0)
	maxv := uint32((1 << toBits) - 1)
	maxAcc := uint32((1 << (fromBits + toBits - 1)) - 1)
	out := make([]byte, 0, (len(data)*int(fromBits)+int(toBits)-1)/int(toBits))

	for _, value := range data {
		if uint32(value)>>fromBits != 0 {
			return nil, fmt.Errorf("bech32: input value %d exceeds %d bits", value, fromBits)
		}
		acc = ((acc << fromBits) | uint32(value)) & maxAcc
		bitsCount += fromBits
		for bitsCount >= toBits {
			bitsCount -= toBits
			out = append(out, byte((acc>>bitsCount)&maxv))
		}
	}
	if pad {
		if bitsCount > 0 {
			out = append(out, byte((acc<<(toBits-bitsCount))&maxv))
		}
	} else {
		if bitsCount >= fromBits {
			return nil, errors.New("bech32: excess padding bits")
		}
		if (acc<<(toBits-bitsCount))&maxv != 0 {
			return nil, errors.New("bech32: non-zero padding bits")
		}
	}
	return out, nil
}

// SegWitAddress represents a decoded BIP-173/BIP-350 witness address.
type SegWitAddress struct {
	HRP            string
	WitnessVersion byte
	WitnessProgram []byte
	Encoding       Bech32Encoding
}

// EncodeSegWitAddress encodes a SegWit v0 (Bech32) or v1..v16 (Bech32m) witness program.
func EncodeSegWitAddress(hrp string, witnessVersion byte, program []byte) (string, error) {
	if witnessVersion > 16 {
		return "", fmt.Errorf("segwit: witness version %d out of range [0..16]", witnessVersion)
	}
	if len(program) < 2 || len(program) > 40 {
		return "", fmt.Errorf("segwit: witness program length %d out of range [2..40]", len(program))
	}
	if witnessVersion == 0 && len(program) != 20 && len(program) != 32 {
		return "", fmt.Errorf("segwit: v0 program must be 20 or 32 bytes, got %d", len(program))
	}
	if witnessVersion == 1 && len(program) != 32 {
		return "", fmt.Errorf("segwit: v1 Taproot program must be 32 bytes, got %d", len(program))
	}

	converted, err := ConvertBits(program, 8, 5, true)
	if err != nil {
		return "", err
	}
	data5 := make([]byte, 1+len(converted))
	data5[0] = witnessVersion
	copy(data5[1:], converted)

	enc := EncodingBech32
	if witnessVersion > 0 {
		enc = EncodingBech32m
	}
	return Bech32Encode(hrp, data5, enc)
}

// DecodeSegWitAddress decodes and strictly validates a BIP-173/BIP-350 SegWit address.
func DecodeSegWitAddress(addr string) (*SegWitAddress, error) {
	hrp, data5, enc, err := Bech32Decode(addr)
	if err != nil {
		return nil, err
	}
	if len(data5) < 1 {
		return nil, errors.New("segwit: missing witness version")
	}
	ver := data5[0]
	if ver > 16 {
		return nil, fmt.Errorf("segwit: invalid witness version %d", ver)
	}
	if ver == 0 && enc != EncodingBech32 {
		return nil, errors.New("segwit: v0 address must use Bech32 (BIP-173), not Bech32m")
	}
	if ver > 0 && enc != EncodingBech32m {
		return nil, errors.New("segwit: v1+ address must use Bech32m (BIP-350), not Bech32")
	}
	program, err := ConvertBits(data5[1:], 5, 8, false)
	if err != nil {
		return nil, err
	}
	if len(program) < 2 || len(program) > 40 {
		return nil, fmt.Errorf("segwit: invalid witness program length %d", len(program))
	}
	if ver == 0 && len(program) != 20 && len(program) != 32 {
		return nil, fmt.Errorf("segwit: invalid v0 witness program length %d", len(program))
	}
	if ver == 1 && len(program) != 32 {
		return nil, fmt.Errorf("segwit: invalid v1 Taproot program length %d", len(program))
	}
	return &SegWitAddress{
		HRP:            hrp,
		WitnessVersion: ver,
		WitnessProgram: program,
		Encoding:       enc,
	}, nil
}

// ValidateSegWitAddress validates a SegWit address against expected HRP (e.g. "bc" or "tb").
func ValidateSegWitAddress(addr, expectedHRP string) bool {
	decoded, err := DecodeSegWitAddress(addr)
	if err != nil {
		return false
	}
	return expectedHRP == "" || decoded.HRP == strings.ToLower(expectedHRP)
}
