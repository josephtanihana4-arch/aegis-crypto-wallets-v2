package bitcoin

import (
	"errors"
	"fmt"
	"strings"

	"aegis-wallet-native/pkg/crypto"
)

// Network identifies Bitcoin Mainnet vs Testnet3/Signet.
type Network string

const (
	NetworkMainnet Network = "mainnet"
	NetworkTestnet Network = "testnet"
)

// Network parameter prefixes and dust limits.
const (
	MainnetHRP                = "bc"
	TestnetHRP                = "tb"
	MainnetP2PKHVersion       = byte(0x00)
	MainnetP2SHVersion        = byte(0x05)
	TestnetP2PKHVersion       = byte(0x6f)
	TestnetP2SHVersion        = byte(0xc4)
	DustP2WPKHSats      int64 = 294
	DustP2WSHSats       int64 = 330
	DustP2TRSats        int64 = 330
	DustP2PKHSats       int64 = 546
	DustP2SHSats        int64 = 540
)

// ScriptType classifies standard Bitcoin output script templates.
type ScriptType string

const (
	ScriptP2WPKH  ScriptType = "P2WPKH"
	ScriptP2WSH   ScriptType = "P2WSH"
	ScriptP2TR    ScriptType = "P2TR"
	ScriptP2PKH   ScriptType = "P2PKH"
	ScriptP2SH    ScriptType = "P2SH"
	ScriptUnknown ScriptType = "UNKNOWN"
)

// DustLimitSats returns Bitcoin Core's standard relay dust limit in satoshis for this script type.
func (s ScriptType) DustLimitSats() int64 {
	switch s {
	case ScriptP2WPKH:
		return DustP2WPKHSats
	case ScriptP2WSH:
		return DustP2WSHSats
	case ScriptP2TR:
		return DustP2TRSats
	case ScriptP2PKH:
		return DustP2PKHSats
	case ScriptP2SH:
		return DustP2SHSats
	default:
		return DustP2PKHSats
	}
}

// OutputVBytes returns the serialized virtual byte size of an output of this script type.
func (s ScriptType) OutputVBytes() int {
	switch s {
	case ScriptP2WPKH:
		return 31
	case ScriptP2WSH:
		return 43
	case ScriptP2TR:
		return 43
	case ScriptP2PKH:
		return 34
	case ScriptP2SH:
		return 32
	default:
		return 43
	}
}

// ParsedAddress holds a validated Bitcoin address, its network, output ScriptPubKey, and ScriptType.
type ParsedAddress struct {
	Address      string     `json:"address"`
	Network      Network    `json:"network"`
	ScriptPubKey []byte     `json:"scriptPubKey"`
	ScriptType   ScriptType `json:"scriptType"`
}

func hrpForNetwork(net Network) (string, error) {
	switch net {
	case NetworkMainnet, "":
		return MainnetHRP, nil
	case NetworkTestnet:
		return TestnetHRP, nil
	default:
		return "", fmt.Errorf("bitcoin: unsupported network %q", net)
	}
}

// P2WPKHFromCompressedPubKey encodes a BIP-84 Native SegWit v0 address (bc1q... / tb1q...).
func P2WPKHFromCompressedPubKey(compressedPubKey []byte, net Network) (string, error) {
	if len(compressedPubKey) != 33 {
		return "", fmt.Errorf("bitcoin: compressed pubkey must be 33 bytes, got %d", len(compressedPubKey))
	}
	hrp, err := hrpForNetwork(net)
	if err != nil {
		return "", err
	}
	return crypto.EncodeSegWitAddress(hrp, 0, crypto.Hash160(compressedPubKey))
}

// P2WSHFromWitnessScript encodes a Native SegWit v0 P2WSH address (bc1q... 62 chars).
func P2WSHFromWitnessScript(witnessScript []byte, net Network) (string, error) {
	if len(witnessScript) == 0 {
		return "", errors.New("bitcoin: witness script cannot be empty")
	}
	hrp, err := hrpForNetwork(net)
	if err != nil {
		return "", err
	}
	return crypto.EncodeSegWitAddress(hrp, 0, crypto.SHA256(witnessScript))
}

// P2TRFromInternalPubKey encodes a BIP-86 / BIP-341 Taproot v1 address (bc1p... / tb1p...).
func P2TRFromInternalPubKey(internalPubKey []byte, merkleRoot []byte, net Network) (string, error) {
	hrp, err := hrpForNetwork(net)
	if err != nil {
		return "", err
	}
	tweakedX, _, err := crypto.TaprootTweakPubKey(internalPubKey, merkleRoot)
	if err != nil {
		return "", err
	}
	return crypto.EncodeSegWitAddress(hrp, 1, tweakedX)
}

// P2PKHFromPubKey encodes a Legacy Base58Check P2PKH address (1... / m..., n...).
func P2PKHFromPubKey(pubKey []byte, net Network) (string, error) {
	if len(pubKey) != 33 && len(pubKey) != 65 {
		return "", fmt.Errorf("bitcoin: invalid pubkey length %d", len(pubKey))
	}
	ver := MainnetP2PKHVersion
	if net == NetworkTestnet {
		ver = TestnetP2PKHVersion
	} else if net != NetworkMainnet && net != "" {
		return "", fmt.Errorf("bitcoin: unsupported network %q", net)
	}
	payload := make([]byte, 21)
	payload[0] = ver
	copy(payload[1:], crypto.Hash160(pubKey))
	return crypto.Base58CheckEncode(payload), nil
}

// P2SHNestedSegWitFromPubKey encodes a BIP-49 P2SH-P2WPKH address (3... / 2...).
func P2SHNestedSegWitFromPubKey(compressedPubKey []byte, net Network) (string, error) {
	if len(compressedPubKey) != 33 {
		return "", fmt.Errorf("bitcoin: compressed pubkey must be 33 bytes, got %d", len(compressedPubKey))
	}
	ver := MainnetP2SHVersion
	if net == NetworkTestnet {
		ver = TestnetP2SHVersion
	} else if net != NetworkMainnet && net != "" {
		return "", fmt.Errorf("bitcoin: unsupported network %q", net)
	}
	redeemScript := P2WPKHScriptPubKey(crypto.Hash160(compressedPubKey))
	payload := make([]byte, 21)
	payload[0] = ver
	copy(payload[1:], crypto.Hash160(redeemScript))
	return crypto.Base58CheckEncode(payload), nil
}

// P2WPKHScriptPubKey builds OP_0 PUSH20 <pubKeyHash20>.
func P2WPKHScriptPubKey(pubKeyHash20 []byte) []byte {
	out := make([]byte, 22)
	out[0] = 0x00
	out[1] = 0x14
	copy(out[2:], pubKeyHash20)
	return out
}

// P2WPKHScriptPubKeyFromPubKey builds a P2WPKH scriptPubKey from a 33-byte compressed pubkey.
func P2WPKHScriptPubKeyFromPubKey(compressedPubKey []byte) []byte {
	return P2WPKHScriptPubKey(crypto.Hash160(compressedPubKey))
}

// P2WSHScriptPubKey builds OP_0 PUSH32 <scriptHash32>.
func P2WSHScriptPubKey(scriptHash32 []byte) []byte {
	out := make([]byte, 34)
	out[0] = 0x00
	out[1] = 0x20
	copy(out[2:], scriptHash32)
	return out
}

// P2TRScriptPubKey builds OP_1 PUSH32 <xOnlyTweakedKey32>.
func P2TRScriptPubKey(xOnlyKey32 []byte) []byte {
	out := make([]byte, 34)
	out[0] = 0x51
	out[1] = 0x20
	copy(out[2:], xOnlyKey32)
	return out
}

// P2PKHScriptPubKey builds OP_DUP OP_HASH160 PUSH20 <hash20> OP_EQUALVERIFY OP_CHECKSIG.
func P2PKHScriptPubKey(hash20 []byte) []byte {
	out := make([]byte, 25)
	out[0] = 0x76
	out[1] = 0xa9
	out[2] = 0x14
	copy(out[3:23], hash20)
	out[23] = 0x88
	out[24] = 0xac
	return out
}

// P2SHScriptPubKey builds OP_HASH160 PUSH20 <hash20> OP_EQUAL.
func P2SHScriptPubKey(hash20 []byte) []byte {
	out := make([]byte, 23)
	out[0] = 0xa9
	out[1] = 0x14
	copy(out[2:22], hash20)
	out[22] = 0x87
	return out
}

// ParseAddress decodes and strictly validates any Bitcoin Mainnet or Testnet address.
func ParseAddress(raw string) (*ParsedAddress, error) {
	addr := strings.TrimSpace(raw)
	if addr == "" {
		return nil, errors.New("bitcoin: address cannot be empty")
	}
	lower := strings.ToLower(addr)
	if strings.HasPrefix(lower, "bc1") || strings.HasPrefix(lower, "tb1") {
		dec, err := crypto.DecodeSegWitAddress(addr)
		if err != nil {
			return nil, fmt.Errorf("bitcoin: invalid SegWit address: %w", err)
		}
		var net Network
		switch dec.HRP {
		case MainnetHRP:
			net = NetworkMainnet
		case TestnetHRP:
			net = NetworkTestnet
		default:
			return nil, fmt.Errorf("bitcoin: unsupported Bech32 HRP %q", dec.HRP)
		}
		script := make([]byte, 2+len(dec.WitnessProgram))
		if dec.WitnessVersion == 0 {
			script[0] = 0x00
		} else {
			script[0] = 0x50 + dec.WitnessVersion
		}
		script[1] = byte(len(dec.WitnessProgram))
		copy(script[2:], dec.WitnessProgram)

		st := ScriptUnknown
		switch {
		case dec.WitnessVersion == 0 && len(dec.WitnessProgram) == 20:
			st = ScriptP2WPKH
		case dec.WitnessVersion == 0 && len(dec.WitnessProgram) == 32:
			st = ScriptP2WSH
		case dec.WitnessVersion == 1 && len(dec.WitnessProgram) == 32:
			st = ScriptP2TR
		}
		return &ParsedAddress{
			Address:      lower,
			Network:      net,
			ScriptPubKey: script,
			ScriptType:   st,
		}, nil
	}

	payload, err := crypto.Base58CheckDecode(addr)
	if err != nil {
		return nil, fmt.Errorf("bitcoin: invalid Base58Check address: %w", err)
	}
	if len(payload) != 21 {
		return nil, fmt.Errorf("bitcoin: invalid Base58Check payload length %d", len(payload))
	}
	ver := payload[0]
	hash20 := payload[1:21]
	switch ver {
	case MainnetP2PKHVersion:
		return &ParsedAddress{
			Address:      addr,
			Network:      NetworkMainnet,
			ScriptPubKey: P2PKHScriptPubKey(hash20),
			ScriptType:   ScriptP2PKH,
		}, nil
	case MainnetP2SHVersion:
		return &ParsedAddress{
			Address:      addr,
			Network:      NetworkMainnet,
			ScriptPubKey: P2SHScriptPubKey(hash20),
			ScriptType:   ScriptP2SH,
		}, nil
	case TestnetP2PKHVersion:
		return &ParsedAddress{
			Address:      addr,
			Network:      NetworkTestnet,
			ScriptPubKey: P2PKHScriptPubKey(hash20),
			ScriptType:   ScriptP2PKH,
		}, nil
	case TestnetP2SHVersion:
		return &ParsedAddress{
			Address:      addr,
			Network:      NetworkTestnet,
			ScriptPubKey: P2SHScriptPubKey(hash20),
			ScriptType:   ScriptP2SH,
		}, nil
	default:
		return nil, fmt.Errorf("bitcoin: unsupported Base58Check address version 0x%02x", ver)
	}
}

// ParseMainnetAddress strictly parses and validates a Bitcoin Mainnet address, rejecting Testnet.
func ParseMainnetAddress(raw string) (*ParsedAddress, error) {
	parsed, err := ParseAddress(raw)
	if err != nil {
		return nil, err
	}
	if parsed.Network != NetworkMainnet {
		return nil, fmt.Errorf("bitcoin: testnet address %q rejected (mainnet required)", parsed.Address)
	}
	return parsed, nil
}

// IsValidMainnetAddress reports whether addr is a valid Bitcoin Mainnet address.
func IsValidMainnetAddress(addr string) bool {
	_, err := ParseMainnetAddress(addr)
	return err == nil
}

// IsValidTestnetAddress reports whether addr is a valid Bitcoin Testnet address.
func IsValidTestnetAddress(addr string) bool {
	parsed, err := ParseAddress(addr)
	return err == nil && parsed.Network == NetworkTestnet
}

// IsValidAddress reports whether addr is a valid Bitcoin Mainnet or Testnet address.
func IsValidAddress(addr string) bool {
	_, err := ParseAddress(addr)
	return err == nil
}

// ScriptPubKeyToAddress decodes a standard output script into its canonical address string.
func ScriptPubKeyToAddress(script []byte, net Network) (string, bool) {
	hrp, err := hrpForNetwork(net)
	if err != nil {
		return "", false
	}
	p2pkhVer, p2shVer := MainnetP2PKHVersion, MainnetP2SHVersion
	if net == NetworkTestnet {
		p2pkhVer, p2shVer = TestnetP2PKHVersion, TestnetP2SHVersion
	}

	switch {
	case len(script) == 22 && script[0] == 0x00 && script[1] == 0x14:
		addr, err := crypto.EncodeSegWitAddress(hrp, 0, script[2:22])
		return addr, err == nil
	case len(script) == 34 && script[0] == 0x00 && script[1] == 0x20:
		addr, err := crypto.EncodeSegWitAddress(hrp, 0, script[2:34])
		return addr, err == nil
	case len(script) == 34 && script[0] == 0x51 && script[1] == 0x20:
		addr, err := crypto.EncodeSegWitAddress(hrp, 1, script[2:34])
		return addr, err == nil
	case len(script) == 25 && script[0] == 0x76 && script[1] == 0xa9 && script[2] == 0x14 && script[23] == 0x88 && script[24] == 0xac:
		payload := make([]byte, 21)
		payload[0] = p2pkhVer
		copy(payload[1:], script[3:23])
		return crypto.Base58CheckEncode(payload), true
	case len(script) == 23 && script[0] == 0xa9 && script[1] == 0x14 && script[22] == 0x87:
		payload := make([]byte, 21)
		payload[0] = p2shVer
		copy(payload[1:], script[2:22])
		return crypto.Base58CheckEncode(payload), true
	default:
		return "", false
	}
}

// DetectScriptType identifies the standard script template of a ScriptPubKey.
func DetectScriptType(script []byte) ScriptType {
	switch {
	case len(script) == 22 && script[0] == 0x00 && script[1] == 0x14:
		return ScriptP2WPKH
	case len(script) == 34 && script[0] == 0x00 && script[1] == 0x20:
		return ScriptP2WSH
	case len(script) == 34 && script[0] == 0x51 && script[1] == 0x20:
		return ScriptP2TR
	case len(script) == 25 && script[0] == 0x76 && script[1] == 0xa9 && script[2] == 0x14 && script[23] == 0x88 && script[24] == 0xac:
		return ScriptP2PKH
	case len(script) == 23 && script[0] == 0xa9 && script[1] == 0x14 && script[22] == 0x87:
		return ScriptP2SH
	default:
		return ScriptUnknown
	}
}
