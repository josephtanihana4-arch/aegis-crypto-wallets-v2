package airgap

import (
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"hash/crc32"
	"math"
	"net/url"
	"strconv"
	"strings"

	"aegis-wallet-native/pkg/bitcoin"
	"aegis-wallet-native/pkg/crypto"
	"aegis-wallet-native/pkg/solana"
)

// Air-Gap QR protocol prefixes (Android Aegis + Desktop compact URI interoperability).
const (
	PrefixWatchPair       = "AEGIS-PAIR:"
	PrefixBTCPSBTUnsigned = "AEGIS-PSBT-U:"
	PrefixBTCPSBTSigned   = "AEGIS-PSBT-S:"
	PrefixSOLTxUnsigned   = "AEGIS-SOL-U:"
	PrefixSOLTxSigned     = "AEGIS-SOL-S:"
	PrefixColdOnRamp      = "AEGIS-ONRAMP:"
	PrefixColdOffRamp     = "AEGIS-OFFRAMP:"

	PrefixURIPSBT   = "aegis:psbt:"
	PrefixURISol    = "aegis:sol:"
	PrefixURISigned = "aegis:signed:"

	FramePrefix      = "AEGISF:"
	MaxSingleQRChars = 640
	DefaultChunkSize = 480
)

// PayloadKind classifies decoded Air-Gap QR or offline file payloads.
type PayloadKind string

const (
	KindWatchPairing        PayloadKind = "WATCH_PAIRING"
	KindUnsignedBitcoinPSBT PayloadKind = "UNSIGNED_BTC_PSBT"
	KindSignedBitcoinPSBT   PayloadKind = "SIGNED_BTC_PSBT"
	KindUnsignedSolanaTx    PayloadKind = "UNSIGNED_SOL_TX"
	KindSignedSolanaTx      PayloadKind = "SIGNED_SOL_TX"
	KindColdOnRamp          PayloadKind = "COLD_ONRAMP"
	KindColdOffRamp         PayloadKind = "COLD_OFFRAMP"
)

// SolanaPublicAccount describes a watch-only derived Solana account in pairing payloads.
type SolanaPublicAccount struct {
	AccountIndex uint32 `json:"accountIndex"`
	Address      string `json:"address"`
	Label        string `json:"label"`
}

// WatchOnlyPairingPayload pairs an offline Cold Vault with an online Hot Wallet.
type WatchOnlyPairingPayload struct {
	Version              int                   `json:"version"`
	Network              string                `json:"network"`
	Label                string                `json:"label"`
	BTCMasterFingerprint string                `json:"btcMasterFingerprint"`
	BTCAccountZpub       string                `json:"btcAccountZpub"`
	BTCReceiveAddress0   string                `json:"btcReceiveAddress0"`
	BTCReceivePubKeyHex0 string                `json:"btcReceivePubKeyHex0"`
	BTCChangeAddress0    string                `json:"btcChangeAddress0"`
	BTCChangePubKeyHex0  string                `json:"btcChangePubKeyHex0"`
	SolanaAddress        string                `json:"solanaAddress"`
	BTCReceiveCount      int                   `json:"btcReceiveCount"`
	SolanaAccounts       []SolanaPublicAccount `json:"solanaAccounts,omitempty"`
}

// SolanaAirGapPayload wraps an unsigned Solana message or signed Solana wire transaction.
type SolanaAirGapPayload struct {
	Version         int    `json:"version"`
	Network         string `json:"network"`
	Signed          bool   `json:"signed"`
	PayloadBase64   string `json:"payloadBase64"`
	FeePayerAddress string `json:"feePayerAddress,omitempty"`
	ServiceFeeNote  string `json:"serviceFeeNote,omitempty"`
}

// ColdOnRampRequestPayload carries an air-gapped Cold Vault Fiat/Crypto On-Ramp handoff request.
type ColdOnRampRequestPayload struct {
	Version                     int    `json:"version"`
	VaultLabel                  string `json:"vaultLabel"`
	BTCMasterFingerprint        string `json:"btcMasterFingerprint"`
	BTCAddress                  string `json:"btcAddress"`
	BTCDerivationPath           string `json:"btcDerivationPath"`
	SolanaAddress               string `json:"solanaAddress"`
	SolanaDerivationPath        string `json:"solanaDerivationPath"`
	TargetAsset                 string `json:"targetAsset"`
	PaymentMode                 string `json:"paymentMode"`
	PreferredProviderKey        string `json:"preferredProviderKey"`
	AmountDecimal               string `json:"amountDecimal"`
	Currency                    string `json:"currency"`
	PageTitle                   string `json:"pageTitle"`
	AllowCustomAmount           bool   `json:"allowCustomAmount"`
	Ed25519ProofSignatureBase58 string `json:"ed25519ProofSignatureBase58,omitempty"`
}

// ColdOffRampRequestPayload carries an air-gapped Cold Vault Off-Ramp (Sell) handoff request.
type ColdOffRampRequestPayload struct {
	Version                     int    `json:"version"`
	VaultLabel                  string `json:"vaultLabel"`
	BTCMasterFingerprint        string `json:"btcMasterFingerprint"`
	BTCAddress                  string `json:"btcAddress"`
	BTCDerivationPath           string `json:"btcDerivationPath"`
	SolanaAddress               string `json:"solanaAddress"`
	SolanaDerivationPath        string `json:"solanaDerivationPath"`
	SellAsset                   string `json:"sellAsset"`
	SellAmountCrypto            string `json:"sellAmountCrypto"`
	FiatCurrency                string `json:"fiatCurrency"`
	FiatAmountTarget            string `json:"fiatAmountTarget"`
	OffRampMode                 string `json:"offRampMode"`
	PreferredProviderKey        string `json:"preferredProviderKey"`
	Ed25519ProofSignatureBase58 string `json:"ed25519ProofSignatureBase58,omitempty"`
}

// DecodedPayload unifies all decoded Air-Gap payload variants.
type DecodedPayload struct {
	Kind           PayloadKind                `json:"kind"`
	WatchPairing   *WatchOnlyPairingPayload   `json:"watchPairing,omitempty"`
	PSBTBytes      []byte                     `json:"psbtBytes,omitempty"`
	SolanaRawBytes []byte                     `json:"solanaRawBytes,omitempty"`
	SolanaMeta     *SolanaAirGapPayload       `json:"solanaMeta,omitempty"`
	ColdOnRamp     *ColdOnRampRequestPayload  `json:"coldOnRamp,omitempty"`
	ColdOffRamp    *ColdOffRampRequestPayload `json:"coldOffRamp,omitempty"`
}

// EncodeWatchPairing encodes a watch-only pairing payload for QR transfer.
func EncodeWatchPairing(p WatchOnlyPairingPayload) (string, error) {
	if p.Version == 0 {
		p.Version = 2
	}
	if p.Network == "" {
		p.Network = "mainnet"
	}
	b, err := json.Marshal(p)
	if err != nil {
		return "", err
	}
	return PrefixWatchPair + string(b), nil
}

// EncodeUnsignedPSBT encodes a binary PSBT with the AEGIS-PSBT-U: prefix.
func EncodeUnsignedPSBT(psbtBytes []byte) string {
	return PrefixBTCPSBTUnsigned + base64.StdEncoding.EncodeToString(psbtBytes)
}

// EncodeSignedPSBT encodes a signed binary PSBT with the AEGIS-PSBT-S: prefix.
func EncodeSignedPSBT(psbtBytes []byte) string {
	return PrefixBTCPSBTSigned + base64.StdEncoding.EncodeToString(psbtBytes)
}

// EncodeCompactPSBTURI encodes a binary PSBT with the compact aegis:psbt: URI prefix.
func EncodeCompactPSBTURI(psbtBytes []byte) string {
	return PrefixURIPSBT + base64.StdEncoding.EncodeToString(psbtBytes)
}

// EncodeCompactSignedURI encodes a signed BTC PSBT or SOL wire tx with aegis:signed:<chain>:<base64>.
func EncodeCompactSignedURI(chain string, rawBytes []byte) string {
	c := strings.ToLower(strings.TrimSpace(chain))
	if c == "" {
		c = "btc"
	}
	return PrefixURISigned + c + ":" + base64.StdEncoding.EncodeToString(rawBytes)
}

// EncodeUnsignedSolana encodes an unsigned Solana Legacy Message for Air-Gap signing.
func EncodeUnsignedSolana(messageBytes []byte, feePayerAddress, serviceFeeNote string) (string, error) {
	p := SolanaAirGapPayload{
		Version:         1,
		Network:         "mainnet-beta",
		Signed:          false,
		PayloadBase64:   base64.StdEncoding.EncodeToString(messageBytes),
		FeePayerAddress: feePayerAddress,
		ServiceFeeNote:  serviceFeeNote,
	}
	b, err := json.Marshal(p)
	if err != nil {
		return "", err
	}
	return PrefixSOLTxUnsigned + string(b), nil
}

// EncodeCompactSolURI encodes an unsigned Solana message with the compact aegis:sol: prefix.
func EncodeCompactSolURI(messageBytes []byte) string {
	return PrefixURISol + base64.StdEncoding.EncodeToString(messageBytes)
}

// EncodeSignedSolana encodes a signed Solana wire transaction for Hot Wallet broadcast.
func EncodeSignedSolana(wireBytes []byte, feePayerAddress string) (string, error) {
	p := SolanaAirGapPayload{
		Version:         1,
		Network:         "mainnet-beta",
		Signed:          true,
		PayloadBase64:   base64.StdEncoding.EncodeToString(wireBytes),
		FeePayerAddress: feePayerAddress,
	}
	b, err := json.Marshal(p)
	if err != nil {
		return "", err
	}
	return PrefixSOLTxSigned + string(b), nil
}

// CanonicalOnRampMessageBytes builds the deterministic signing preimage matching Android AirGapProtocol.
func CanonicalOnRampMessageBytes(p ColdOnRampRequestPayload) []byte {
	parts := []string{
		"AEGIS_COLD_ONRAMP_V1",
		strings.ToLower(p.BTCMasterFingerprint),
		strings.TrimSpace(p.BTCAddress),
		strings.TrimSpace(p.SolanaAddress),
		strings.ToUpper(p.TargetAsset),
		strings.ToUpper(p.PaymentMode),
		strings.ToLower(p.PreferredProviderKey),
		strings.TrimSpace(p.AmountDecimal),
		strings.ToUpper(p.Currency),
		strings.TrimSpace(p.PageTitle),
	}
	return []byte(strings.Join(parts, "|"))
}

// CanonicalOffRampMessageBytes builds the deterministic signing preimage for Cold Off-Ramp proofs.
func CanonicalOffRampMessageBytes(p ColdOffRampRequestPayload) []byte {
	parts := []string{
		"AEGIS_COLD_OFFRAMP_V1",
		strings.ToLower(p.BTCMasterFingerprint),
		strings.TrimSpace(p.BTCAddress),
		strings.TrimSpace(p.SolanaAddress),
		strings.ToUpper(p.SellAsset),
		strings.TrimSpace(p.SellAmountCrypto),
		strings.ToUpper(p.FiatCurrency),
		strings.TrimSpace(p.FiatAmountTarget),
		strings.ToUpper(p.OffRampMode),
		strings.ToLower(p.PreferredProviderKey),
	}
	return []byte(strings.Join(parts, "|"))
}

// SignColdOnRampProof attaches an offline Ed25519 Cold Vault ownership proof to p.
func SignColdOnRampProof(p *ColdOnRampRequestPayload, solPrivateSeed32 []byte) error {
	sig, err := solana.SignBytes(CanonicalOnRampMessageBytes(*p), solPrivateSeed32)
	if err != nil {
		return err
	}
	p.Ed25519ProofSignatureBase58 = crypto.Base58Encode(sig)
	return nil
}

// VerifyColdOnRampProof cryptographically verifies the Ed25519 Cold Vault ownership signature.
func VerifyColdOnRampProof(p ColdOnRampRequestPayload) bool {
	sigText := strings.TrimSpace(p.Ed25519ProofSignatureBase58)
	if sigText == "" {
		return false
	}
	pub32, err := solana.DecodePublicKey(p.SolanaAddress)
	if err != nil {
		return false
	}
	sig64, err := crypto.Base58Decode(sigText)
	if err != nil {
		return false
	}
	return solana.VerifySignature(CanonicalOnRampMessageBytes(p), sig64, pub32)
}

// SignColdOffRampProof attaches an offline Ed25519 ownership proof to a Cold Off-Ramp request.
func SignColdOffRampProof(p *ColdOffRampRequestPayload, solPrivateSeed32 []byte) error {
	sig, err := solana.SignBytes(CanonicalOffRampMessageBytes(*p), solPrivateSeed32)
	if err != nil {
		return err
	}
	p.Ed25519ProofSignatureBase58 = crypto.Base58Encode(sig)
	return nil
}

// VerifyColdOffRampProof verifies the Ed25519 ownership proof on a Cold Off-Ramp request.
func VerifyColdOffRampProof(p ColdOffRampRequestPayload) bool {
	sigText := strings.TrimSpace(p.Ed25519ProofSignatureBase58)
	if sigText == "" {
		return false
	}
	pub32, err := solana.DecodePublicKey(p.SolanaAddress)
	if err != nil {
		return false
	}
	sig64, err := crypto.Base58Decode(sigText)
	if err != nil {
		return false
	}
	return solana.VerifySignature(CanonicalOffRampMessageBytes(p), sig64, pub32)
}

// EncodeColdOnRamp encodes a ColdOnRampRequestPayload with AEGIS-ONRAMP: prefix.
func EncodeColdOnRamp(p ColdOnRampRequestPayload) (string, error) {
	if p.Version == 0 {
		p.Version = 1
	}
	b, err := json.Marshal(p)
	if err != nil {
		return "", err
	}
	return PrefixColdOnRamp + string(b), nil
}

// EncodeColdOffRamp encodes a ColdOffRampRequestPayload with AEGIS-OFFRAMP: prefix.
func EncodeColdOffRamp(p ColdOffRampRequestPayload) (string, error) {
	if p.Version == 0 {
		p.Version = 1
	}
	b, err := json.Marshal(p)
	if err != nil {
		return "", err
	}
	return PrefixColdOffRamp + string(b), nil
}

// DecodePayload decodes any supported Aegis Air-Gap QR string or raw Base64 PSBT / JSON handoff.
func DecodePayload(rawInput string) (*DecodedPayload, error) {
	text := strings.TrimSpace(rawInput)
	if text == "" {
		return nil, errors.New("airgap: empty payload")
	}
	switch {
	case strings.HasPrefix(text, PrefixWatchPair):
		var p WatchOnlyPairingPayload
		if err := json.Unmarshal([]byte(strings.TrimPrefix(text, PrefixWatchPair)), &p); err != nil {
			return nil, fmt.Errorf("airgap: decode watch pairing: %w", err)
		}
		return &DecodedPayload{Kind: KindWatchPairing, WatchPairing: &p}, nil

	case strings.HasPrefix(text, PrefixColdOnRamp):
		var p ColdOnRampRequestPayload
		if err := json.Unmarshal([]byte(strings.TrimPrefix(text, PrefixColdOnRamp)), &p); err != nil {
			return nil, fmt.Errorf("airgap: decode cold on-ramp: %w", err)
		}
		return &DecodedPayload{Kind: KindColdOnRamp, ColdOnRamp: &p}, nil

	case strings.HasPrefix(text, PrefixColdOffRamp):
		var p ColdOffRampRequestPayload
		if err := json.Unmarshal([]byte(strings.TrimPrefix(text, PrefixColdOffRamp)), &p); err != nil {
			return nil, fmt.Errorf("airgap: decode cold off-ramp: %w", err)
		}
		return &DecodedPayload{Kind: KindColdOffRamp, ColdOffRamp: &p}, nil

	case strings.HasPrefix(text, PrefixBTCPSBTUnsigned):
		b, err := base64.StdEncoding.DecodeString(strings.TrimSpace(strings.TrimPrefix(text, PrefixBTCPSBTUnsigned)))
		if err != nil {
			return nil, fmt.Errorf("airgap: decode unsigned PSBT: %w", err)
		}
		return &DecodedPayload{Kind: KindUnsignedBitcoinPSBT, PSBTBytes: b}, nil

	case strings.HasPrefix(text, PrefixURIPSBT):
		b, err := base64.StdEncoding.DecodeString(strings.TrimSpace(strings.TrimPrefix(text, PrefixURIPSBT)))
		if err != nil {
			return nil, fmt.Errorf("airgap: decode aegis:psbt: %w", err)
		}
		return &DecodedPayload{Kind: KindUnsignedBitcoinPSBT, PSBTBytes: b}, nil

	case strings.HasPrefix(text, PrefixBTCPSBTSigned):
		b, err := base64.StdEncoding.DecodeString(strings.TrimSpace(strings.TrimPrefix(text, PrefixBTCPSBTSigned)))
		if err != nil {
			return nil, fmt.Errorf("airgap: decode signed PSBT: %w", err)
		}
		return &DecodedPayload{Kind: KindSignedBitcoinPSBT, PSBTBytes: b}, nil

	case strings.HasPrefix(text, PrefixURISol):
		rest := strings.TrimSpace(strings.TrimPrefix(text, PrefixURISol))
		if strings.HasPrefix(rest, "{") {
			var meta SolanaAirGapPayload
			if err := json.Unmarshal([]byte(rest), &meta); err != nil {
				return nil, err
			}
			b, err := base64.StdEncoding.DecodeString(meta.PayloadBase64)
			if err != nil {
				return nil, err
			}
			kind := KindUnsignedSolanaTx
			if meta.Signed {
				kind = KindSignedSolanaTx
			}
			return &DecodedPayload{Kind: kind, SolanaRawBytes: b, SolanaMeta: &meta}, nil
		}
		b, err := base64.StdEncoding.DecodeString(rest)
		if err != nil {
			return nil, fmt.Errorf("airgap: decode aegis:sol: %w", err)
		}
		return &DecodedPayload{
			Kind:           KindUnsignedSolanaTx,
			SolanaRawBytes: b,
			SolanaMeta:     &SolanaAirGapPayload{Version: 1, Network: "mainnet-beta", Signed: false, PayloadBase64: rest},
		}, nil

	case strings.HasPrefix(text, PrefixURISigned):
		rest := strings.TrimSpace(strings.TrimPrefix(text, PrefixURISigned))
		if strings.HasPrefix(rest, "sol:") {
			b64 := strings.TrimPrefix(rest, "sol:")
			b, err := base64.StdEncoding.DecodeString(b64)
			if err != nil {
				return nil, fmt.Errorf("airgap: decode aegis:signed:sol: %w", err)
			}
			return &DecodedPayload{
				Kind:           KindSignedSolanaTx,
				SolanaRawBytes: b,
				SolanaMeta:     &SolanaAirGapPayload{Version: 1, Network: "mainnet-beta", Signed: true, PayloadBase64: b64},
			}, nil
		}
		b64 := strings.TrimPrefix(rest, "btc:")
		b, err := base64.StdEncoding.DecodeString(b64)
		if err != nil {
			return nil, fmt.Errorf("airgap: decode aegis:signed:btc: %w", err)
		}
		return &DecodedPayload{Kind: KindSignedBitcoinPSBT, PSBTBytes: b}, nil

	case strings.HasPrefix(text, PrefixSOLTxUnsigned):
		var meta SolanaAirGapPayload
		if err := json.Unmarshal([]byte(strings.TrimPrefix(text, PrefixSOLTxUnsigned)), &meta); err != nil {
			return nil, fmt.Errorf("airgap: decode unsigned SOL: %w", err)
		}
		b, err := base64.StdEncoding.DecodeString(meta.PayloadBase64)
		if err != nil {
			return nil, err
		}
		return &DecodedPayload{Kind: KindUnsignedSolanaTx, SolanaRawBytes: b, SolanaMeta: &meta}, nil

	case strings.HasPrefix(text, PrefixSOLTxSigned):
		var meta SolanaAirGapPayload
		if err := json.Unmarshal([]byte(strings.TrimPrefix(text, PrefixSOLTxSigned)), &meta); err != nil {
			return nil, fmt.Errorf("airgap: decode signed SOL: %w", err)
		}
		b, err := base64.StdEncoding.DecodeString(meta.PayloadBase64)
		if err != nil {
			return nil, err
		}
		return &DecodedPayload{Kind: KindSignedSolanaTx, SolanaRawBytes: b, SolanaMeta: &meta}, nil

	case strings.HasPrefix(text, "{"):
		switch {
		case strings.Contains(text, "btcAccountZpub"):
			var p WatchOnlyPairingPayload
			if err := json.Unmarshal([]byte(text), &p); err != nil {
				return nil, err
			}
			return &DecodedPayload{Kind: KindWatchPairing, WatchPairing: &p}, nil
		case strings.Contains(text, "offRampMode") && strings.Contains(text, "sellAsset"):
			var p ColdOffRampRequestPayload
			if err := json.Unmarshal([]byte(text), &p); err != nil {
				return nil, err
			}
			return &DecodedPayload{Kind: KindColdOffRamp, ColdOffRamp: &p}, nil
		case strings.Contains(text, "paymentMode") && strings.Contains(text, "btcAddress"):
			var p ColdOnRampRequestPayload
			if err := json.Unmarshal([]byte(text), &p); err != nil {
				return nil, err
			}
			return &DecodedPayload{Kind: KindColdOnRamp, ColdOnRamp: &p}, nil
		default:
			var meta SolanaAirGapPayload
			if err := json.Unmarshal([]byte(text), &meta); err != nil || meta.PayloadBase64 == "" {
				return nil, errors.New("airgap: unrecognized JSON air-gap payload")
			}
			b, err := base64.StdEncoding.DecodeString(meta.PayloadBase64)
			if err != nil {
				return nil, err
			}
			kind := KindUnsignedSolanaTx
			if meta.Signed {
				kind = KindSignedSolanaTx
			}
			return &DecodedPayload{Kind: kind, SolanaRawBytes: b, SolanaMeta: &meta}, nil
		}

	case strings.HasPrefix(text, "cHNidP"):
		b, err := base64.StdEncoding.DecodeString(text)
		if err != nil {
			return nil, err
		}
		return &DecodedPayload{Kind: KindUnsignedBitcoinPSBT, PSBTBytes: b}, nil

	default:
		return nil, errors.New("airgap: unrecognized air-gap payload format")
	}
}

// FrameProgress reports the assembly status of a stateful MultiFrameCollector.
type FrameProgress struct {
	ReceivedCount    int    `json:"receivedCount"`
	TotalCount       int    `json:"totalCount"`
	CompletedPayload string `json:"completedPayload,omitempty"`
	SHA256Verified   bool   `json:"sha256Verified"`
}

// EncodeFrames splits large payloads into integrity-protected multi-frame QR chunks:
// AEGISF:<index>/<total>:<crc32hex>:<sha256_16hex>:<chunk>.
// Payloads <= MaxSingleQRChars return a single unwrapped frame for zero overhead.
func EncodeFrames(payload string, chunkSize int) []string {
	if chunkSize <= 0 {
		chunkSize = DefaultChunkSize
	}
	if len(payload) <= MaxSingleQRChars && len(payload) <= chunkSize {
		return []string{payload}
	}
	fullHash := hex.EncodeToString(crypto.SHA256([]byte(payload))[:8])
	total := (len(payload) + chunkSize - 1) / chunkSize
	frames := make([]string, 0, total)
	for i := 0; i < total; i++ {
		start := i * chunkSize
		end := start + chunkSize
		if end > len(payload) {
			end = len(payload)
		}
		chunk := payload[start:end]
		crc := crc32.ChecksumIEEE([]byte(chunk))
		frames = append(frames, fmt.Sprintf("%s%d/%d:%08x:%s:%s", FramePrefix, i+1, total, crc, fullHash, chunk))
	}
	return frames
}

// MultiFrameCollector reassembles single-frame or out-of-order multipart QR frames,
// strictly validating per-frame CRC32 and full-payload SHA-256 digests when present.
type MultiFrameCollector struct {
	totalFrames  int
	expectedHash string
	chunks       map[int]string
}

// NewMultiFrameCollector constructs an empty collector.
func NewMultiFrameCollector() *MultiFrameCollector {
	return &MultiFrameCollector{chunks: make(map[int]string)}
}

// Reset clears collector state.
func (c *MultiFrameCollector) Reset() {
	c.totalFrames = 0
	c.expectedHash = ""
	c.chunks = make(map[int]string)
}

// Feed ingests one scanned QR frame (integrity-checked v2 or legacy Android v1 format).
func (c *MultiFrameCollector) Feed(scanned string) (*FrameProgress, error) {
	trimmed := strings.TrimSpace(scanned)
	if trimmed == "" {
		return nil, errors.New("airgap: empty QR frame")
	}
	if !strings.HasPrefix(trimmed, FramePrefix) {
		c.Reset()
		return &FrameProgress{
			ReceivedCount:    1,
			TotalCount:       1,
			CompletedPayload: trimmed,
			SHA256Verified:   true,
		}, nil
	}

	rest := strings.TrimPrefix(trimmed, FramePrefix)
	firstColon := strings.IndexByte(rest, ':')
	if firstColon <= 0 {
		return nil, errors.New("airgap: malformed multi-frame QR header")
	}
	header := rest[:firstColon]
	afterHeader := rest[firstColon+1:]

	parts := strings.Split(header, "/")
	if len(parts) != 2 {
		return nil, errors.New("airgap: malformed multi-frame index")
	}
	idx, err1 := strconv.Atoi(parts[0])
	total, err2 := strconv.Atoi(parts[1])
	if err1 != nil || err2 != nil || idx < 1 || idx > total || total < 1 || total > 999 {
		return nil, fmt.Errorf("airgap: invalid multi-frame bounds %s", header)
	}

	body := afterHeader
	frameHash := ""
	// Detect integrity-checked frame: <8-hex crc32>:<16-hex sha256prefix>:<chunk>
	if len(afterHeader) > 26 && afterHeader[8] == ':' && afterHeader[25] == ':' {
		crcStr := afterHeader[:8]
		hashStr := afterHeader[9:25]
		if crcVal, err := strconv.ParseUint(crcStr, 16, 32); err == nil {
			if _, errH := hex.DecodeString(hashStr); errH == nil {
				body = afterHeader[26:]
				actualCRC := crc32.ChecksumIEEE([]byte(body))
				if uint32(crcVal) != actualCRC {
					return nil, fmt.Errorf("airgap: frame %d/%d CRC32 mismatch (got %08x, want %08x)", idx, total, actualCRC, crcVal)
				}
				frameHash = strings.ToLower(hashStr)
			}
		}
	}

	if c.totalFrames != total || (frameHash != "" && c.expectedHash != "" && c.expectedHash != frameHash) {
		c.Reset()
		c.totalFrames = total
		c.expectedHash = frameHash
	} else if c.expectedHash == "" && frameHash != "" {
		c.expectedHash = frameHash
	}
	if c.chunks == nil {
		c.chunks = make(map[int]string)
	}
	c.chunks[idx] = body

	if len(c.chunks) == c.totalFrames {
		var sb strings.Builder
		for i := 1; i <= c.totalFrames; i++ {
			sb.WriteString(c.chunks[i])
		}
		assembled := sb.String()
		verified := true
		if c.expectedHash != "" {
			actualHash := hex.EncodeToString(crypto.SHA256([]byte(assembled))[:8])
			if actualHash != c.expectedHash {
				return nil, fmt.Errorf("airgap: assembled payload SHA-256 mismatch (got %s, want %s)", actualHash, c.expectedHash)
			}
		}
		return &FrameProgress{
			ReceivedCount:    c.totalFrames,
			TotalCount:       c.totalFrames,
			CompletedPayload: assembled,
			SHA256Verified:   verified,
		}, nil
	}

	return &FrameProgress{
		ReceivedCount: len(c.chunks),
		TotalCount:    c.totalFrames,
	}, nil
}

// ---- BIP-21 & Solana Pay Payment URI Codec ----

// PaymentAsset identifies BTC or SOL in a parsed payment URI.
type PaymentAsset string

const (
	AssetBTC PaymentAsset = "BTC"
	AssetSOL PaymentAsset = "SOL"
)

// ParsedPaymentURI represents a validated BIP-21, Solana Pay, or plain address payment request.
type ParsedPaymentURI struct {
	Asset         PaymentAsset `json:"asset"`
	Address       string       `json:"address"`
	AmountDecimal string       `json:"amountDecimal,omitempty"`
	Label         string       `json:"label,omitempty"`
	Memo          string       `json:"memo,omitempty"`
}

// BuildBitcoinPaymentURI constructs a BIP-21 URI (bitcoin:<addr>?amount=...&label=...&message=...).
func BuildBitcoinPaymentURI(address, amountBTC, label, message string) (string, error) {
	cleanAddr := strings.TrimSpace(address)
	if !bitcoin.IsValidMainnetAddress(cleanAddr) {
		return "", errors.New("uri: invalid Bitcoin Mainnet address for BIP-21")
	}
	q := url.Values{}
	if amt := strings.TrimSpace(amountBTC); amt != "" {
		v, err := strconv.ParseFloat(amt, 64)
		if err != nil || v <= 0 {
			return "", errors.New("uri: invalid positive BTC amount")
		}
		q.Set("amount", amt)
	}
	if l := strings.TrimSpace(label); l != "" {
		q.Set("label", l)
	}
	if m := strings.TrimSpace(message); m != "" {
		q.Set("message", m)
	}
	if encoded := q.Encode(); encoded != "" {
		return "bitcoin:" + cleanAddr + "?" + encoded, nil
	}
	return "bitcoin:" + cleanAddr, nil
}

// BuildSolanaPayURI constructs a Solana Pay URI (solana:<pubkey>?amount=...&label=...&memo=...).
func BuildSolanaPayURI(address, amountSOL, label, memo string) (string, error) {
	cleanAddr := strings.TrimSpace(address)
	if !solana.IsValidSolanaAddress(cleanAddr) {
		return "", errors.New("uri: invalid Solana Mainnet-Beta address for Solana Pay")
	}
	q := url.Values{}
	if amt := strings.TrimSpace(amountSOL); amt != "" {
		v, err := strconv.ParseFloat(amt, 64)
		if err != nil || v <= 0 {
			return "", errors.New("uri: invalid positive SOL amount")
		}
		q.Set("amount", amt)
	}
	if l := strings.TrimSpace(label); l != "" {
		q.Set("label", l)
	}
	if m := strings.TrimSpace(memo); m != "" {
		q.Set("memo", m)
	}
	if encoded := q.Encode(); encoded != "" {
		return "solana:" + cleanAddr + "?" + encoded, nil
	}
	return "solana:" + cleanAddr, nil
}

// ParsePaymentURI parses BIP-21, Solana Pay, or raw Mainnet BTC/SOL addresses.
func ParsePaymentURI(raw string) (*ParsedPaymentURI, error) {
	text := strings.TrimSpace(raw)
	if text == "" {
		return nil, errors.New("uri: empty input")
	}
	lower := strings.ToLower(text)
	if strings.HasPrefix(lower, "bitcoin:") {
		body := text[8:]
		addr, query, _ := strings.Cut(body, "?")
		addr = strings.TrimSpace(addr)
		if !bitcoin.IsValidMainnetAddress(addr) {
			return nil, errors.New("uri: invalid Bitcoin Mainnet address in BIP-21 URI")
		}
		params, _ := url.ParseQuery(query)
		amt := validPositiveDecimal(params.Get("amount"))
		return &ParsedPaymentURI{
			Asset:         AssetBTC,
			Address:       addr,
			AmountDecimal: amt,
			Label:         params.Get("label"),
			Memo:          params.Get("message"),
		}, nil
	}
	if strings.HasPrefix(lower, "solana:") {
		body := text[7:]
		addr, query, _ := strings.Cut(body, "?")
		addr = strings.TrimSpace(addr)
		if !solana.IsValidSolanaAddress(addr) {
			return nil, errors.New("uri: invalid Solana Mainnet-Beta address in Solana Pay URI")
		}
		params, _ := url.ParseQuery(query)
		amt := validPositiveDecimal(params.Get("amount"))
		memo := params.Get("memo")
		if memo == "" {
			memo = params.Get("message")
		}
		return &ParsedPaymentURI{
			Asset:         AssetSOL,
			Address:       addr,
			AmountDecimal: amt,
			Label:         params.Get("label"),
			Memo:          memo,
		}, nil
	}

	if bitcoin.IsValidMainnetAddress(text) {
		return &ParsedPaymentURI{Asset: AssetBTC, Address: text}, nil
	}
	if solana.IsValidSolanaAddress(text) {
		return &ParsedPaymentURI{Asset: AssetSOL, Address: text}, nil
	}
	return nil, errors.New("uri: unrecognized Bitcoin Mainnet or Solana Mainnet-Beta address")
}

func validPositiveDecimal(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return ""
	}
	v, err := strconv.ParseFloat(s, 64)
	if err != nil || v <= 0 {
		return ""
	}
	return s
}

// ---- Fee Policy Calculator (Slow / Normal / Fast / Custom sat/vB + $0.0001 USD Service Fee) ----

// BitcoinFeeBreakdown provides complete sat/vB, total sats, and USD estimates for a selected tier.
type BitcoinFeeBreakdown struct {
	Tier            bitcoin.FeeTier         `json:"tier"`
	RateSatPerVByte int64                   `json:"rateSatPerVByte"`
	EstimatedVBytes int                     `json:"estimatedVBytes"`
	MinerFeeSats    int64                   `json:"minerFeeSats"`
	MinerFeeUSD     float64                 `json:"minerFeeUsd"`
	ServiceFeeQuote bitcoin.ServiceFeeQuote `json:"serviceFeeQuote"`
	SlowSatPerVB    int64                   `json:"slowSatPerVb"`
	NormalSatPerVB  int64                   `json:"normalSatPerVb"`
	FastSatPerVB    int64                   `json:"fastSatPerVb"`
}

// CalculateBitcoinFeePolicy computes full Slow/Normal/Fast/Custom fee policy estimates.
func CalculateBitcoinFeePolicy(
	tier bitcoin.FeeTier,
	recommended bitcoin.RecommendedFees,
	customSatPerVB int64,
	inputCount int,
	outputTypes []bitcoin.ScriptType,
	btcUSDPrice float64,
	treasuryAddress string,
) BitcoinFeeBreakdown {
	if inputCount < 1 {
		inputCount = 1
	}
	if len(outputTypes) == 0 {
		outputTypes = []bitcoin.ScriptType{bitcoin.ScriptP2WPKH, bitcoin.ScriptP2WPKH}
	}
	rate := bitcoin.SelectFeeRate(tier, recommended, customSatPerVB)
	vb := bitcoin.EstimateVBytes(inputCount, outputTypes)
	minerFee := int64(vb) * rate
	safePrice := btcUSDPrice
	if safePrice <= 0 {
		safePrice = 90000.0
	}
	return BitcoinFeeBreakdown{
		Tier:            tier,
		RateSatPerVByte: rate,
		EstimatedVBytes: vb,
		MinerFeeSats:    minerFee,
		MinerFeeUSD:     (float64(minerFee) / float64(bitcoin.SatsPerBTC)) * safePrice,
		ServiceFeeQuote: bitcoin.CalculateServiceFee(safePrice, treasuryAddress),
		SlowSatPerVB:    bitcoin.SelectFeeRate(bitcoin.FeeTierSlow, recommended, 0),
		NormalSatPerVB:  bitcoin.SelectFeeRate(bitcoin.FeeTierNormal, recommended, 0),
		FastSatPerVB:    bitcoin.SelectFeeRate(bitcoin.FeeTierFast, recommended, 0),
	}
}

// SolanaServiceFeeQuote captures the transparent $0.0001 USD Solana app service fee policy.
type SolanaServiceFeeQuote struct {
	TargetUSD          float64 `json:"targetUsd"`
	SOLUSDPrice        float64 `json:"solUsdPrice"`
	CalculatedLamports int64   `json:"calculatedLamports"`
	OnChainLamports    int64   `json:"onChainLamports"`
	AppliedOnChain     bool    `json:"appliedOnChain"`
	TreasuryAddress    string  `json:"treasuryAddress,omitempty"`
	Explanation        string  `json:"explanation"`
}

// CalculateSolanaServiceFee enforces Solana's 890,880-lamport rent-exemption rule for the $0.0001 USD fee.
func CalculateSolanaServiceFee(solUSDPrice float64, treasuryAddress string, treasuryCurrentLamports *int64) SolanaServiceFeeQuote {
	safePrice := solUSDPrice
	if safePrice <= 0 {
		safePrice = 180.0
	}
	exact := (bitcoin.AppServiceFeeUSD / safePrice) * float64(solana.LamportsPerSOL)
	calc := int64(math.Ceil(exact))
	if calc < 1 {
		calc = 1
	}

	cleanTreasury := strings.TrimSpace(treasuryAddress)
	if cleanTreasury == "" || !solana.IsValidSolanaAddress(cleanTreasury) {
		return SolanaServiceFeeQuote{
			TargetUSD:          bitcoin.AppServiceFeeUSD,
			SOLUSDPrice:        safePrice,
			CalculatedLamports: calc,
			OnChainLamports:    0,
			AppliedOnChain:     false,
			Explanation:        fmt.Sprintf("$0.0001 USD (%d lamports) — configure a valid SOL treasury address to collect on-chain", calc),
		}
	}
	if treasuryCurrentLamports != nil && *treasuryCurrentLamports == 0 && calc < solana.RentExemptMinimumLamports {
		return SolanaServiceFeeQuote{
			TargetUSD:          bitcoin.AppServiceFeeUSD,
			SOLUSDPrice:        safePrice,
			CalculatedLamports: calc,
			OnChainLamports:    0,
			AppliedOnChain:     false,
			TreasuryAddress:    cleanTreasury,
			Explanation:        fmt.Sprintf("$0.0001 USD (%d lamports) skipped — fund treasury with >= 0.000891 SOL once for Solana rent-exemption", calc),
		}
	}
	return SolanaServiceFeeQuote{
		TargetUSD:          bitcoin.AppServiceFeeUSD,
		SOLUSDPrice:        safePrice,
		CalculatedLamports: calc,
		OnChainLamports:    calc,
		AppliedOnChain:     true,
		TreasuryAddress:    cleanTreasury,
		Explanation:        fmt.Sprintf("$0.0001 USD (%d lamports) included atomically in Solana transaction", calc),
	}
}

// ---- Pure-Go ISO/IEC 18004 QR Code Generator (Byte Mode, ECC Level L, Versions 1..18) ----

type qrVersionSpec struct {
	ver         int
	dataBytes   int
	eccPerBlock int
	g1Blocks    int
	g1Data      int
	g2Blocks    int
	g2Data      int
	align       []int
}

var qrVersionsL = []qrVersionSpec{
	{1, 19, 7, 1, 19, 0, 0, nil},
	{2, 34, 10, 1, 34, 0, 0, []int{6, 18}},
	{3, 55, 15, 1, 55, 0, 0, []int{6, 22}},
	{4, 80, 20, 1, 80, 0, 0, []int{6, 26}},
	{5, 108, 26, 1, 108, 0, 0, []int{6, 30}},
	{6, 136, 18, 2, 68, 0, 0, []int{6, 34}},
	{7, 156, 20, 2, 78, 0, 0, []int{6, 22, 38}},
	{8, 194, 24, 2, 97, 0, 0, []int{6, 24, 42}},
	{9, 232, 30, 2, 116, 0, 0, []int{6, 26, 46}},
	{10, 274, 18, 2, 68, 2, 69, []int{6, 28, 50}},
	{11, 324, 20, 4, 81, 0, 0, []int{6, 30, 54}},
	{12, 370, 24, 2, 92, 2, 93, []int{6, 32, 58}},
	{13, 428, 26, 4, 107, 0, 0, []int{6, 34, 62}},
	{14, 461, 30, 3, 115, 1, 116, []int{6, 26, 46, 66}},
	{15, 523, 22, 5, 87, 1, 88, []int{6, 26, 48, 70}},
	{16, 589, 24, 5, 98, 1, 99, []int{6, 26, 50, 74}},
	{17, 647, 28, 1, 107, 5, 108, []int{6, 30, 54, 78}},
	{18, 721, 30, 5, 120, 1, 121, []int{6, 30, 56, 82}},
}

// GenerateQRMatrix encodes text into an ISO/IEC 18004 boolean QR matrix (true = dark module).
func GenerateQRMatrix(text string) ([][]bool, int, error) {
	payload := []byte(text)
	if len(payload) == 0 {
		return nil, 0, errors.New("qr: cannot encode empty string")
	}

	var spec *qrVersionSpec
	for i := range qrVersionsL {
		v := &qrVersionsL[i]
		headerBits := 4 + 8
		if v.ver >= 10 {
			headerBits = 4 + 16
		}
		if headerBits+len(payload)*8 <= v.dataBytes*8 {
			spec = v
			break
		}
	}
	if spec == nil {
		return nil, 0, fmt.Errorf("qr: payload length %d exceeds Version 18 Level L capacity (718 bytes); split into multi-frame QR", len(payload))
	}

	// Build bit stream: Mode 0100 (Byte) + char count + payload + terminator + padding
	bits := make([]byte, 0, spec.dataBytes*8)
	appendBits := func(val, count int) {
		for i := count - 1; i >= 0; i-- {
			bits = append(bits, byte((val>>uint(i))&1))
		}
	}
	appendBits(0x4, 4)
	if spec.ver < 10 {
		appendBits(len(payload), 8)
	} else {
		appendBits(len(payload), 16)
	}
	for _, b := range payload {
		appendBits(int(b), 8)
	}
	rem := spec.dataBytes*8 - len(bits)
	term := 4
	if rem < term {
		term = rem
	}
	appendBits(0, term)
	for len(bits)%8 != 0 {
		bits = append(bits, 0)
	}
	padBytes := [2]byte{0xec, 0x11}
	padIdx := 0
	for len(bits) < spec.dataBytes*8 {
		appendBits(int(padBytes[padIdx%2]), 8)
		padIdx++
	}

	dataCW := make([]byte, spec.dataBytes)
	for i := 0; i < spec.dataBytes; i++ {
		var b byte
		for k := 0; k < 8; k++ {
			b = (b << 1) | bits[i*8+k]
		}
		dataCW[i] = b
	}

	// Split blocks, compute Reed-Solomon ECC over GF(256) (poly 0x11d), and interleave.
	rsGen := qrRSGenerator(spec.eccPerBlock)
	var dataBlocks, eccBlocks [][]byte
	pos := 0
	for i := 0; i < spec.g1Blocks; i++ {
		blk := dataCW[pos : pos+spec.g1Data]
		pos += spec.g1Data
		dataBlocks = append(dataBlocks, blk)
		eccBlocks = append(eccBlocks, qrRSRemainder(blk, rsGen))
	}
	for i := 0; i < spec.g2Blocks; i++ {
		blk := dataCW[pos : pos+spec.g2Data]
		pos += spec.g2Data
		dataBlocks = append(dataBlocks, blk)
		eccBlocks = append(eccBlocks, qrRSRemainder(blk, rsGen))
	}

	maxDataLen := spec.g1Data
	if spec.g2Data > maxDataLen {
		maxDataLen = spec.g2Data
	}
	interleaved := make([]byte, 0, spec.dataBytes+(spec.g1Blocks+spec.g2Blocks)*spec.eccPerBlock)
	for col := 0; col < maxDataLen; col++ {
		for _, blk := range dataBlocks {
			if col < len(blk) {
				interleaved = append(interleaved, blk[col])
			}
		}
	}
	for col := 0; col < spec.eccPerBlock; col++ {
		for _, blk := range eccBlocks {
			interleaved = append(interleaved, blk[col])
		}
	}

	size := spec.ver*4 + 17
	modules := make([][]bool, size)
	isFunc := make([][]bool, size)
	for y := 0; y < size; y++ {
		modules[y] = make([]bool, size)
		isFunc[y] = make([]bool, size)
	}
	setFunc := func(x, y int, dark bool) {
		if x >= 0 && x < size && y >= 0 && y < size {
			modules[y][x] = dark
			isFunc[y][x] = true
		}
	}

	// Timing patterns
	for i := 0; i < size; i++ {
		setFunc(6, i, i%2 == 0)
		setFunc(i, 6, i%2 == 0)
	}
	// Finder patterns + separators
	drawFinder := func(cx, cy int) {
		for dy := -4; dy <= 4; dy++ {
			for dx := -4; dx <= 4; dx++ {
				dist := maxInt(absInt(dx), absInt(dy))
				setFunc(cx+dx, cy+dy, dist != 2 && dist != 4)
			}
		}
	}
	drawFinder(3, 3)
	drawFinder(size-4, 3)
	drawFinder(3, size-4)

	// Alignment patterns
	for i, cy := range spec.align {
		for j, cx := range spec.align {
			if (i == 0 && j == 0) || (i == 0 && j == len(spec.align)-1) || (i == len(spec.align)-1 && j == 0) {
				continue
			}
			for dy := -2; dy <= 2; dy++ {
				for dx := -2; dx <= 2; dx++ {
					dist := maxInt(absInt(dx), absInt(dy))
					setFunc(cx+dx, cy+dy, dist != 1)
				}
			}
		}
	}

	// Reserve format info strips & dark module
	for i := 0; i <= 8; i++ {
		if i != 6 {
			setFunc(8, i, false)
			setFunc(i, 8, false)
		}
	}
	for i := 0; i < 8; i++ {
		setFunc(size-1-i, 8, false)
		setFunc(8, size-1-i, false)
	}
	setFunc(8, size-8, true)

	// Version info for Version >= 7 (BCH 18,6)
	if spec.ver >= 7 {
		vBits := qrVersionBits(spec.ver)
		for i := 0; i < 18; i++ {
			bit := ((vBits >> uint(i)) & 1) != 0
			a := size - 11 + i%3
			b := i / 3
			setFunc(a, b, bit)
			setFunc(b, a, bit)
		}
	}

	// Zig-zag data codeword placement
	bitIdx := 0
	totalBits := len(interleaved) * 8
	upward := true
	for right := size - 1; right >= 1; right -= 2 {
		if right == 6 {
			right = 5
		}
		for vert := 0; vert < size; vert++ {
			y := vert
			if upward {
				y = size - 1 - vert
			}
			for j := 0; j < 2; j++ {
				x := right - j
				if !isFunc[y][x] {
					dark := false
					if bitIdx < totalBits {
						dark = ((interleaved[bitIdx/8] >> uint(7-(bitIdx%8))) & 1) != 0
					}
					modules[y][x] = dark
					bitIdx++
				}
			}
		}
		upward = !upward
	}

	// Evaluate all 8 ISO/IEC 18004 masks and pick the lowest penalty score
	bestMask := 0
	bestPenalty := math.MaxInt32
	for m := 0; m < 8; m++ {
		cand := cloneMatrix(modules)
		qrApplyMask(cand, isFunc, m)
		qrDrawFormatBits(cand, m)
		pen := qrPenaltyScore(cand)
		if pen < bestPenalty {
			bestPenalty = pen
			bestMask = m
		}
	}
	qrApplyMask(modules, isFunc, bestMask)
	qrDrawFormatBits(modules, bestMask)
	return modules, spec.ver, nil
}

// RenderQRCodeSVG renders text into a clean, square, scannable offline SVG QR code.
func RenderQRCodeSVG(text string, sizePx int) (string, error) {
	matrix, _, err := GenerateQRMatrix(text)
	if err != nil {
		return "", err
	}
	if sizePx <= 0 {
		sizePx = 260
	}
	const quiet = 4
	n := len(matrix)
	vb := n + quiet*2

	var sb strings.Builder
	sb.Grow(n * n * 8)
	fmt.Fprintf(&sb, `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 %d %d" width="%d" height="%d" shape-rendering="crispEdges">`, vb, vb, sizePx, sizePx)
	fmt.Fprintf(&sb, `<rect width="%d" height="%d" fill="#FFFFFF"/>`, vb, vb)
	sb.WriteString(`<path fill="#0B0F17" d="`)
	for y := 0; y < n; y++ {
		for x := 0; x < n; x++ {
			if matrix[y][x] {
				fmt.Fprintf(&sb, "M%d,%dh1v1h-1z", x+quiet, y+quiet)
			}
		}
	}
	sb.WriteString(`"/></svg>`)
	return sb.String(), nil
}

func qrGFMul(a, b byte) byte {
	var res byte
	for i := 0; i < 8; i++ {
		if b&1 != 0 {
			res ^= a
		}
		hi := a & 0x80
		a <<= 1
		if hi != 0 {
			a ^= 0x1d // x^8 + x^4 + x^3 + x^2 + 1 (0x11d)
		}
		b >>= 1
	}
	return res
}

func qrRSGenerator(degree int) []byte {
	poly := make([]byte, degree)
	poly[degree-1] = 1
	root := byte(1)
	for i := 0; i < degree; i++ {
		for j := 0; j < degree; j++ {
			poly[j] = qrGFMul(poly[j], root)
			if j+1 < degree {
				poly[j] ^= poly[j+1]
			}
		}
		root = qrGFMul(root, 0x02)
	}
	return poly
}

func qrRSRemainder(data, gen []byte) []byte {
	rem := make([]byte, len(gen))
	for _, b := range data {
		factor := b ^ rem[0]
		copy(rem, rem[1:])
		rem[len(rem)-1] = 0
		for i, g := range gen {
			rem[i] ^= qrGFMul(g, factor)
		}
	}
	return rem
}

func qrFormatBits(mask int) int {
	// ECC Level L = 01 (bits 01 << 3 | mask)
	data := (0x01 << 3) | (mask & 7)
	rem := data
	for i := 0; i < 10; i++ {
		rem = (rem << 1) ^ ((rem >> 9) * 0x537)
	}
	return ((data << 10) | rem) ^ 0x5412
}

func qrVersionBits(ver int) int {
	rem := ver
	for i := 0; i < 12; i++ {
		rem = (rem << 1) ^ ((rem >> 11) * 0x1f25)
	}
	return (ver << 12) | rem
}

func qrDrawFormatBits(m [][]bool, mask int) {
	bits := qrFormatBits(mask)
	n := len(m)
	for i := 0; i <= 5; i++ {
		m[i][8] = ((bits >> uint(i)) & 1) != 0
	}
	m[7][8] = ((bits >> 6) & 1) != 0
	m[8][8] = ((bits >> 7) & 1) != 0
	m[8][7] = ((bits >> 8) & 1) != 0
	for i := 9; i < 15; i++ {
		m[8][14-i] = ((bits >> uint(i)) & 1) != 0
	}
	for i := 0; i < 8; i++ {
		m[8][n-1-i] = ((bits >> uint(i)) & 1) != 0
	}
	for i := 8; i < 15; i++ {
		m[n-15+i][8] = ((bits >> uint(i)) & 1) != 0
	}
	m[n-8][8] = true
}

func qrApplyMask(m, isFunc [][]bool, mask int) {
	n := len(m)
	for y := 0; y < n; y++ {
		for x := 0; x < n; x++ {
			if isFunc[y][x] {
				continue
			}
			var invert bool
			switch mask {
			case 0:
				invert = (x+y)%2 == 0
			case 1:
				invert = y%2 == 0
			case 2:
				invert = x%3 == 0
			case 3:
				invert = (x+y)%3 == 0
			case 4:
				invert = (y/2+x/3)%2 == 0
			case 5:
				invert = (x*y)%2+(x*y)%3 == 0
			case 6:
				invert = ((x*y)%2+(x*y)%3)%2 == 0
			case 7:
				invert = ((x+y)%2+(x*y)%3)%2 == 0
			}
			if invert {
				m[y][x] = !m[y][x]
			}
		}
	}
}

func qrPenaltyScore(m [][]bool) int {
	n := len(m)
	score := 0
	// Rule 1: 5+ same-color consecutive modules in rows and columns
	for y := 0; y < n; y++ {
		run := 1
		for x := 1; x < n; x++ {
			if m[y][x] == m[y][x-1] {
				run++
				if run == 5 {
					score += 3
				} else if run > 5 {
					score++
				}
			} else {
				run = 1
			}
		}
	}
	for x := 0; x < n; x++ {
		run := 1
		for y := 1; y < n; y++ {
			if m[y][x] == m[y-1][x] {
				run++
				if run == 5 {
					score += 3
				} else if run > 5 {
					score++
				}
			} else {
				run = 1
			}
		}
	}
	// Rule 2: 2x2 same-color blocks
	for y := 0; y < n-1; y++ {
		for x := 0; x < n-1; x++ {
			c := m[y][x]
			if c == m[y][x+1] && c == m[y+1][x] && c == m[y+1][x+1] {
				score += 3
			}
		}
	}
	// Rule 4: dark module balance
	dark := 0
	for y := 0; y < n; y++ {
		for x := 0; x < n; x++ {
			if m[y][x] {
				dark++
			}
		}
	}
	pct := (dark * 100) / (n * n)
	score += (absInt(pct-50) / 5) * 10
	return score
}

func cloneMatrix(src [][]bool) [][]bool {
	dst := make([][]bool, len(src))
	for i := range src {
		dst[i] = make([]bool, len(src[i]))
		copy(dst[i], src[i])
	}
	return dst
}

func absInt(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}
