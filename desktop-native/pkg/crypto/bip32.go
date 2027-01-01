package crypto

import (
	"crypto/ed25519"
	"encoding/binary"
	"errors"
	"fmt"
	"math/big"
	"strconv"
	"strings"
)

// BIP-32 / BIP-49 / BIP-84 extended key version prefixes and hardened offset.
const (
	HardenedOffset uint32 = 0x80000000

	VersionMainnetXprv uint32 = 0x0488ADE4
	VersionMainnetXpub uint32 = 0x0488B21E
	VersionMainnetYprv uint32 = 0x049D7878
	VersionMainnetYpub uint32 = 0x049D7CB2
	VersionMainnetZprv uint32 = 0x04B2430C
	VersionMainnetZpub uint32 = 0x04B24746

	VersionTestnetTprv uint32 = 0x04358394
	VersionTestnetTpub uint32 = 0x043587CF
	VersionTestnetVprv uint32 = 0x045F18BC
	VersionTestnetVpub uint32 = 0x045F1CF6
)

// ExtendedPrivateKey represents a BIP-32 secp256k1 hierarchical deterministic private key.
type ExtendedPrivateKey struct {
	PrivateKey        []byte // 32 bytes
	ChainCode         []byte // 32 bytes
	Depth             uint8
	ParentFingerprint [4]byte
	ChildNumber       uint32
	pubCache          []byte // 33-byte compressed pubkey cache
}

// ExtendedPublicKey represents a BIP-32 secp256k1 hierarchical deterministic public key (watch-only).
type ExtendedPublicKey struct {
	PublicKey         []byte // 33 bytes compressed secp256k1
	ChainCode         []byte // 32 bytes
	Depth             uint8
	ParentFingerprint [4]byte
	ChildNumber       uint32
	Version           uint32
}

// PublicKeyCompressed computes (and caches) the 33-byte SEC1 compressed public key.
func (k *ExtendedPrivateKey) PublicKeyCompressed() ([]byte, error) {
	if len(k.pubCache) == 33 {
		cp := make([]byte, 33)
		copy(cp, k.pubCache)
		return cp, nil
	}
	pub, err := PrivateKeyToCompressedPubKey(k.PrivateKey)
	if err != nil {
		return nil, err
	}
	k.pubCache = make([]byte, 33)
	copy(k.pubCache, pub)
	return pub, nil
}

// Fingerprint returns the first 4 bytes of HASH160(compressedPubKey).
func (k *ExtendedPrivateKey) Fingerprint() ([4]byte, error) {
	var fp [4]byte
	pub, err := k.PublicKeyCompressed()
	if err != nil {
		return fp, err
	}
	h := Hash160(pub)
	copy(fp[:], h[:4])
	return fp, nil
}

// ToExtendedPublicKey converts a private extended key to its corresponding public extended key.
func (k *ExtendedPrivateKey) ToExtendedPublicKey(version uint32) (*ExtendedPublicKey, error) {
	pub, err := k.PublicKeyCompressed()
	if err != nil {
		return nil, err
	}
	if version == 0 {
		version = VersionMainnetXpub
	}
	cc := make([]byte, 32)
	copy(cc, k.ChainCode)
	return &ExtendedPublicKey{
		PublicKey:         pub,
		ChainCode:         cc,
		Depth:             k.Depth,
		ParentFingerprint: k.ParentFingerprint,
		ChildNumber:       k.ChildNumber,
		Version:           version,
	}, nil
}

// Serialize encodes the extended private key as Base58Check (e.g. xprv, zprv, tprv, vprv).
func (k *ExtendedPrivateKey) Serialize(version uint32) (string, error) {
	if len(k.PrivateKey) != 32 || len(k.ChainCode) != 32 {
		return "", errors.New("bip32: invalid private key or chain code length")
	}
	if version == 0 {
		version = VersionMainnetXprv
	}
	raw := make([]byte, 78)
	binary.BigEndian.PutUint32(raw[0:4], version)
	raw[4] = k.Depth
	copy(raw[5:9], k.ParentFingerprint[:])
	binary.BigEndian.PutUint32(raw[9:13], k.ChildNumber)
	copy(raw[13:45], k.ChainCode)
	raw[45] = 0x00
	copy(raw[46:78], k.PrivateKey)
	defer ZeroBytes(raw)
	return Base58CheckEncode(raw), nil
}

// Wipe securely zeroes sensitive private key and chain code material in memory.
func (k *ExtendedPrivateKey) Wipe() {
	if k == nil {
		return
	}
	ZeroBytes(k.PrivateKey, k.ChainCode, k.pubCache)
}

// Fingerprint returns the 4-byte HASH160 prefix of the extended public key.
func (p *ExtendedPublicKey) Fingerprint() [4]byte {
	var fp [4]byte
	h := Hash160(p.PublicKey)
	copy(fp[:], h[:4])
	return fp
}

// Serialize encodes the extended public key as Base58Check (e.g. xpub, zpub, tpub, vpub).
func (p *ExtendedPublicKey) Serialize(version uint32) (string, error) {
	if len(p.PublicKey) != 33 || len(p.ChainCode) != 32 {
		return "", errors.New("bip32: invalid public key or chain code length")
	}
	if version == 0 {
		if p.Version != 0 {
			version = p.Version
		} else {
			version = VersionMainnetZpub
		}
	}
	raw := make([]byte, 78)
	binary.BigEndian.PutUint32(raw[0:4], version)
	raw[4] = p.Depth
	copy(raw[5:9], p.ParentFingerprint[:])
	binary.BigEndian.PutUint32(raw[9:13], p.ChildNumber)
	copy(raw[13:45], p.ChainCode)
	copy(raw[45:78], p.PublicKey)
	return Base58CheckEncode(raw), nil
}

// DeserializeExtendedPrivateKey parses a Base58Check xprv/yprv/zprv/tprv/vprv key.
func DeserializeExtendedPrivateKey(encoded string) (*ExtendedPrivateKey, uint32, error) {
	raw, err := Base58CheckDecode(strings.TrimSpace(encoded))
	if err != nil {
		return nil, 0, fmt.Errorf("bip32: decode private key: %w", err)
	}
	defer ZeroBytes(raw)
	if len(raw) != 78 {
		return nil, 0, fmt.Errorf("bip32: expected 78 bytes, got %d", len(raw))
	}
	version := binary.BigEndian.Uint32(raw[0:4])
	switch version {
	case VersionMainnetXprv, VersionMainnetYprv, VersionMainnetZprv, VersionTestnetTprv, VersionTestnetVprv:
	default:
		return nil, 0, fmt.Errorf("bip32: unsupported extended private key version 0x%08x", version)
	}
	if raw[45] != 0x00 {
		return nil, 0, errors.New("bip32: invalid private key padding byte")
	}
	priv := make([]byte, 32)
	copy(priv, raw[46:78])
	d := new(big.Int).SetBytes(priv)
	if d.Sign() <= 0 || d.Cmp(Secp256k1N) >= 0 {
		ZeroBytes(priv)
		return nil, 0, errors.New("bip32: private key scalar out of curve order")
	}
	cc := make([]byte, 32)
	copy(cc, raw[13:45])
	var fp [4]byte
	copy(fp[:], raw[5:9])
	return &ExtendedPrivateKey{
		PrivateKey:        priv,
		ChainCode:         cc,
		Depth:             raw[4],
		ParentFingerprint: fp,
		ChildNumber:       binary.BigEndian.Uint32(raw[9:13]),
	}, version, nil
}

// DeserializeExtendedPublicKey parses a Base58Check xpub/ypub/zpub/tpub/vpub key and validates the curve point.
func DeserializeExtendedPublicKey(encoded string) (*ExtendedPublicKey, error) {
	raw, err := Base58CheckDecode(strings.TrimSpace(encoded))
	if err != nil {
		return nil, fmt.Errorf("bip32: decode public key: %w", err)
	}
	if len(raw) != 78 {
		return nil, fmt.Errorf("bip32: expected 78 bytes, got %d", len(raw))
	}
	version := binary.BigEndian.Uint32(raw[0:4])
	switch version {
	case VersionMainnetXpub, VersionMainnetYpub, VersionMainnetZpub, VersionTestnetTpub, VersionTestnetVpub:
	default:
		return nil, fmt.Errorf("bip32: unsupported extended public key version 0x%08x", version)
	}
	pub := make([]byte, 33)
	copy(pub, raw[45:78])
	if _, err := ParsePubKey(pub); err != nil {
		return nil, fmt.Errorf("bip32: invalid public key curve point: %w", err)
	}
	cc := make([]byte, 32)
	copy(cc, raw[13:45])
	var fp [4]byte
	copy(fp[:], raw[5:9])
	return &ExtendedPublicKey{
		PublicKey:         pub,
		ChainCode:         cc,
		Depth:             raw[4],
		ParentFingerprint: fp,
		ChildNumber:       binary.BigEndian.Uint32(raw[9:13]),
		Version:           version,
	}, nil
}

// MasterKeyFromSeed generates the BIP-32 master extended private key using HMAC-SHA512("Bitcoin seed", seed).
func MasterKeyFromSeed(seed []byte) (*ExtendedPrivateKey, error) {
	if len(seed) < 16 || len(seed) > 64 {
		return nil, fmt.Errorf("bip32: seed length must be 16..64 bytes, got %d", len(seed))
	}
	I := HMACSHA512([]byte("Bitcoin seed"), seed)
	defer ZeroBytes(I)

	il := make([]byte, 32)
	ir := make([]byte, 32)
	copy(il, I[:32])
	copy(ir, I[32:64])

	keyInt := new(big.Int).SetBytes(il)
	if keyInt.Sign() <= 0 || keyInt.Cmp(Secp256k1N) >= 0 {
		ZeroBytes(il, ir)
		return nil, errors.New("bip32: derived master key scalar is invalid")
	}
	return &ExtendedPrivateKey{
		PrivateKey: il,
		ChainCode:  ir,
		Depth:      0,
	}, nil
}

// DeriveChildPrivate derives a hardened (index >= 0x80000000) or normal child private key (BIP-32 CKDpriv).
func (k *ExtendedPrivateKey) DeriveChildPrivate(index uint32) (*ExtendedPrivateKey, error) {
	if k.Depth == 255 {
		return nil, errors.New("bip32: maximum derivation depth exceeded")
	}
	var data [37]byte
	defer ZeroBytes(data[:])

	if index&HardenedOffset != 0 {
		data[0] = 0x00
		copy(data[1:33], k.PrivateKey)
	} else {
		pub, err := k.PublicKeyCompressed()
		if err != nil {
			return nil, err
		}
		copy(data[0:33], pub)
	}
	binary.BigEndian.PutUint32(data[33:37], index)

	I := HMACSHA512(k.ChainCode, data[:])
	defer ZeroBytes(I)

	ilInt := new(big.Int).SetBytes(I[:32])
	if ilInt.Cmp(Secp256k1N) >= 0 {
		return nil, errors.New("bip32: derived child IL >= curve order")
	}
	parentInt := new(big.Int).SetBytes(k.PrivateKey)
	childInt := new(big.Int).Add(ilInt, parentInt)
	childInt.Mod(childInt, Secp256k1N)
	if childInt.Sign() == 0 {
		return nil, errors.New("bip32: derived child private key is zero")
	}

	fp, err := k.Fingerprint()
	if err != nil {
		return nil, err
	}
	cc := make([]byte, 32)
	copy(cc, I[32:64])
	return &ExtendedPrivateKey{
		PrivateKey:        bigIntTo32Bytes(childInt),
		ChainCode:         cc,
		Depth:             k.Depth + 1,
		ParentFingerprint: fp,
		ChildNumber:       index,
	}, nil
}

// DeriveChildPublic derives a non-hardened watch-only child public key (BIP-32 CKDpub).
func (p *ExtendedPublicKey) DeriveChildPublic(index uint32) (*ExtendedPublicKey, error) {
	if index&HardenedOffset != 0 {
		return nil, errors.New("bip32: cannot derive hardened child from extended public key")
	}
	if p.Depth == 255 {
		return nil, errors.New("bip32: maximum derivation depth exceeded")
	}
	var data [37]byte
	copy(data[0:33], p.PublicKey)
	binary.BigEndian.PutUint32(data[33:37], index)

	I := HMACSHA512(p.ChainCode, data[:])
	ilInt := new(big.Int).SetBytes(I[:32])
	if ilInt.Cmp(Secp256k1N) >= 0 {
		return nil, errors.New("bip32: derived public child IL >= curve order")
	}
	parentPt, err := ParsePubKey(p.PublicKey)
	if err != nil {
		return nil, err
	}
	childPt := PointAdd(ScalarBaseMult(ilInt), parentPt)
	if childPt.IsInfinity() {
		return nil, errors.New("bip32: derived child public key is at infinity")
	}
	pubBytes, err := childPt.SerializeCompressed()
	if err != nil {
		return nil, err
	}
	cc := make([]byte, 32)
	copy(cc, I[32:64])
	return &ExtendedPublicKey{
		PublicKey:         pubBytes,
		ChainCode:         cc,
		Depth:             p.Depth + 1,
		ParentFingerprint: p.Fingerprint(),
		ChildNumber:       index,
		Version:           p.Version,
	}, nil
}

// ParseDerivationPath parses a BIP-32 path like "m/84'/0'/0'/0/0" or "m/44h/501h/0h/0h".
func ParseDerivationPath(path string) ([]uint32, error) {
	clean := strings.TrimSpace(path)
	if clean == "m" || clean == "M" {
		return nil, nil
	}
	if !strings.HasPrefix(clean, "m/") && !strings.HasPrefix(clean, "M/") {
		return nil, fmt.Errorf("bip32: derivation path must start with 'm/': %q", path)
	}
	segments := strings.Split(clean[2:], "/")
	out := make([]uint32, 0, len(segments))
	for _, seg := range segments {
		if seg == "" {
			return nil, fmt.Errorf("bip32: empty path segment in %q", path)
		}
		hardened := false
		numPart := seg
		last := seg[len(seg)-1]
		if last == '\'' || last == 'h' || last == 'H' {
			hardened = true
			numPart = seg[:len(seg)-1]
		}
		val, err := strconv.ParseUint(numPart, 10, 32)
		if err != nil || val >= uint64(HardenedOffset) {
			return nil, fmt.Errorf("bip32: invalid path index %q", seg)
		}
		idx := uint32(val)
		if hardened {
			idx |= HardenedOffset
		}
		out = append(out, idx)
	}
	return out, nil
}

// FormatDerivationPath formats uint32 path components into canonical "m/84'/0'/0'/0/0" notation.
func FormatDerivationPath(path []uint32) string {
	if len(path) == 0 {
		return "m"
	}
	var sb strings.Builder
	sb.WriteByte('m')
	for _, idx := range path {
		sb.WriteByte('/')
		if idx&HardenedOffset != 0 {
			sb.WriteString(strconv.FormatUint(uint64(idx&^HardenedOffset), 10))
			sb.WriteByte('\'')
		} else {
			sb.WriteString(strconv.FormatUint(uint64(idx), 10))
		}
	}
	return sb.String()
}

// DerivePath derives an ExtendedPrivateKey from a BIP-39 seed along a BIP-32 path, wiping intermediates.
func DerivePath(seed []byte, path string) (*ExtendedPrivateKey, error) {
	indices, err := ParseDerivationPath(path)
	if err != nil {
		return nil, err
	}
	cur, err := MasterKeyFromSeed(seed)
	if err != nil {
		return nil, err
	}
	for _, idx := range indices {
		next, err := cur.DeriveChildPrivate(idx)
		cur.Wipe()
		if err != nil {
			return nil, err
		}
		cur = next
	}
	return cur, nil
}

// DeriveBIP84Key derives a Native SegWit Bitcoin key at m/84'/0'/account'/chain/index (mainnet) or coinType=1 (testnet).
func DeriveBIP84Key(seed []byte, testnet bool, account, chain, index uint32) (*ExtendedPrivateKey, error) {
	coin := uint32(0)
	if testnet {
		coin = 1
	}
	return DerivePath(seed, fmt.Sprintf("m/84'/%d'/%d'/%d/%d", coin, account, chain, index))
}

// DeriveBIP44Key derives a Legacy P2PKH Bitcoin key at m/44'/0'/account'/chain/index.
func DeriveBIP44Key(seed []byte, testnet bool, account, chain, index uint32) (*ExtendedPrivateKey, error) {
	coin := uint32(0)
	if testnet {
		coin = 1
	}
	return DerivePath(seed, fmt.Sprintf("m/44'/%d'/%d'/%d/%d", coin, account, chain, index))
}

// DeriveBIP86Key derives a Taproot P2TR Bitcoin key at m/86'/0'/account'/chain/index.
func DeriveBIP86Key(seed []byte, testnet bool, account, chain, index uint32) (*ExtendedPrivateKey, error) {
	coin := uint32(0)
	if testnet {
		coin = 1
	}
	return DerivePath(seed, fmt.Sprintf("m/86'/%d'/%d'/%d/%d", coin, account, chain, index))
}

// Slip10Ed25519Key represents a SLIP-0010 Ed25519 derived seed and chain code (Solana m/44'/501'/i'/0').
type Slip10Ed25519Key struct {
	PrivateSeed []byte // 32-byte Ed25519 seed
	ChainCode   []byte // 32-byte chain code
}

// Wipe zeroes the SLIP-0010 key material.
func (s *Slip10Ed25519Key) Wipe() {
	if s == nil {
		return
	}
	ZeroBytes(s.PrivateSeed, s.ChainCode)
}

// Ed25519PrivateKey constructs a Go standard library ed25519.PrivateKey (64 bytes) from the 32-byte seed.
func (s *Slip10Ed25519Key) Ed25519PrivateKey() ed25519.PrivateKey {
	return ed25519.NewKeyFromSeed(s.PrivateSeed)
}

// Ed25519PublicKey derives the 32-byte Ed25519 public key.
func (s *Slip10Ed25519Key) Ed25519PublicKey() ed25519.PublicKey {
	priv := ed25519.NewKeyFromSeed(s.PrivateSeed)
	defer ZeroBytes(priv)
	pub := make(ed25519.PublicKey, ed25519.PublicKeySize)
	copy(pub, priv[32:])
	return pub
}

// Slip10Ed25519Master derives the master Ed25519 key via HMAC-SHA512("ed25519 seed", seed).
func Slip10Ed25519Master(seed []byte) (*Slip10Ed25519Key, error) {
	if len(seed) < 16 || len(seed) > 64 {
		return nil, fmt.Errorf("slip10: seed length must be 16..64 bytes, got %d", len(seed))
	}
	I := HMACSHA512([]byte("ed25519 seed"), seed)
	defer ZeroBytes(I)
	priv := make([]byte, 32)
	cc := make([]byte, 32)
	copy(priv, I[:32])
	copy(cc, I[32:64])
	return &Slip10Ed25519Key{PrivateSeed: priv, ChainCode: cc}, nil
}

// Slip10Ed25519DerivePath derives an Ed25519 key along a strictly hardened path (e.g. "m/44'/501'/0'/0'").
func Slip10Ed25519DerivePath(seed []byte, path string) (*Slip10Ed25519Key, error) {
	indices, err := ParseDerivationPath(path)
	if err != nil {
		return nil, err
	}
	cur, err := Slip10Ed25519Master(seed)
	if err != nil {
		return nil, err
	}
	var data [37]byte
	defer ZeroBytes(data[:])

	for _, idx := range indices {
		if idx&HardenedOffset == 0 {
			cur.Wipe()
			return nil, fmt.Errorf("slip10: Ed25519 only allows hardened steps (path %q)", path)
		}
		data[0] = 0x00
		copy(data[1:33], cur.PrivateSeed)
		binary.BigEndian.PutUint32(data[33:37], idx)

		I := HMACSHA512(cur.ChainCode, data[:])
		cur.Wipe()
		priv := make([]byte, 32)
		cc := make([]byte, 32)
		copy(priv, I[:32])
		copy(cc, I[32:64])
		ZeroBytes(I)
		cur = &Slip10Ed25519Key{PrivateSeed: priv, ChainCode: cc}
	}
	return cur, nil
}
