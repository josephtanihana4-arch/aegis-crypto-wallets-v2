package airgap

import (
	"bytes"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"aegis-wallet-native/pkg/bitcoin"
	"aegis-wallet-native/pkg/crypto"
	"aegis-wallet-native/pkg/solana"
)

const airgapTestMnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

func initAirGapSeed(t *testing.T) []byte {
	t.Helper()
	if !crypto.IsBIP39Loaded() {
		raw, err := os.ReadFile(filepath.Join("..", "..", "assets", "bip39_english.txt"))
		if err != nil {
			t.Fatalf("read bip39: %v", err)
		}
		if err := crypto.LoadBIP39Wordlist(string(raw)); err != nil {
			t.Fatalf("load bip39: %v", err)
		}
	}
	seed, err := crypto.MnemonicToSeed(airgapTestMnemonic, "")
	if err != nil {
		t.Fatalf("MnemonicToSeed: %v", err)
	}
	return seed
}

func TestMultipartQRFramesOutOfOrderAndIntegrityChecks(t *testing.T) {
	largePayload := PrefixBTCPSBTUnsigned + strings.Repeat("cHNidP8BAHECAAAA", 110)
	frames := EncodeFrames(largePayload, 420)
	if len(frames) < 4 {
		t.Fatalf("expected >= 4 frames, got %d", len(frames))
	}

	collector := NewMultiFrameCollector()
	// Feed in reverse order to simulate scanning animated QR mid-loop
	for i := len(frames) - 1; i >= 1; i-- {
		prog, err := collector.Feed(frames[i])
		if err != nil {
			t.Fatalf("Feed frame %d error: %v", i, err)
		}
		if prog.CompletedPayload != "" {
			t.Fatalf("unexpected early completion at frame %d", i)
		}
		if prog.TotalCount != len(frames) {
			t.Errorf("totalCount = %d, want %d", prog.TotalCount, len(frames))
		}
	}
	done, err := collector.Feed(frames[0])
	if err != nil {
		t.Fatalf("final Feed error: %v", err)
	}
	if done.CompletedPayload != largePayload || !done.SHA256Verified {
		t.Fatalf("reassembled payload mismatch or SHA256 unverified")
	}

	// Corrupted chunk body must trigger CRC32 mismatch error
	badFrame := frames[0][:len(frames[0])-1] + "Z"
	c2 := NewMultiFrameCollector()
	if _, err := c2.Feed(badFrame); err == nil {
		t.Error("expected corrupted multi-frame chunk to fail CRC32 integrity check")
	}

	// Legacy Android v1 AEGISF:1/2:chunk format must also reassemble cleanly
	c3 := NewMultiFrameCollector()
	p1, err := c3.Feed("AEGISF:2/2:WORLD")
	if err != nil || p1.CompletedPayload != "" {
		t.Fatalf("legacy frame 2/2 failed: %v", err)
	}
	p2, err := c3.Feed("AEGISF:1/2:HELLO-")
	if err != nil || p2.CompletedPayload != "HELLO-WORLD" {
		t.Fatalf("legacy frame 1/2 failed: %+v err=%v", p2, err)
	}
}

func TestAirGapPayloadsAndColdOnOffRampEd25519Proofs(t *testing.T) {
	seed := initAirGapSeed(t)
	btcId, err := bitcoin.DeriveAccountIdentity(seed)
	if err != nil {
		t.Fatalf("DeriveAccountIdentity: %v", err)
	}
	solKp, err := solana.DeriveKeypairFromSeed(seed, 0)
	if err != nil {
		t.Fatalf("DeriveKeypairFromSeed: %v", err)
	}
	defer solKp.Wipe()

	// 1. Watch-Only Pairing payload
	pair := WatchOnlyPairingPayload{
		Version:              2,
		Network:              "mainnet",
		Label:                "Desktop Cold Vault",
		BTCMasterFingerprint: btcId.MasterFingerprintHex,
		BTCAccountZpub:       btcId.AccountZpub,
		BTCReceiveAddress0:   btcId.ReceiveAddress0,
		BTCReceivePubKeyHex0: btcId.ReceivePubKeyHex0,
		BTCChangeAddress0:    btcId.ChangeAddress0,
		BTCChangePubKeyHex0:  btcId.ChangePubKeyHex0,
		SolanaAddress:        solKp.AddressBase58,
		BTCReceiveCount:      3,
	}
	pairEncoded, err := EncodeWatchPairing(pair)
	if err != nil {
		t.Fatalf("EncodeWatchPairing: %v", err)
	}
	pairDec, err := DecodePayload(pairEncoded)
	if err != nil || pairDec.Kind != KindWatchPairing || pairDec.WatchPairing.BTCAccountZpub != btcId.AccountZpub {
		t.Fatalf("WatchPairing roundtrip failed: %+v err=%v", pairDec, err)
	}

	// 2. Compact URIs: aegis:psbt:, aegis:sol:, aegis:signed:
	samplePSBT := []byte{0x70, 0x73, 0x62, 0x74, 0xff, 0x00}
	psbtDec, err := DecodePayload(EncodeCompactPSBTURI(samplePSBT))
	if err != nil || psbtDec.Kind != KindUnsignedBitcoinPSBT || !bytes.Equal(psbtDec.PSBTBytes, samplePSBT) {
		t.Fatalf("aegis:psbt: decode failed: %+v err=%v", psbtDec, err)
	}
	signedBTCDec, err := DecodePayload(EncodeCompactSignedURI("btc", samplePSBT))
	if err != nil || signedBTCDec.Kind != KindSignedBitcoinPSBT || !bytes.Equal(signedBTCDec.PSBTBytes, samplePSBT) {
		t.Fatalf("aegis:signed:btc: decode failed: %+v err=%v", signedBTCDec, err)
	}
	solMsg := []byte{1, 0, 1, 2, 3, 4}
	solDec, err := DecodePayload(EncodeCompactSolURI(solMsg))
	if err != nil || solDec.Kind != KindUnsignedSolanaTx || !bytes.Equal(solDec.SolanaRawBytes, solMsg) {
		t.Fatalf("aegis:sol: decode failed: %+v err=%v", solDec, err)
	}
	signedSolDec, err := DecodePayload(EncodeCompactSignedURI("sol", solMsg))
	if err != nil || signedSolDec.Kind != KindSignedSolanaTx || !bytes.Equal(signedSolDec.SolanaRawBytes, solMsg) {
		t.Fatalf("aegis:signed:sol: decode failed: %+v err=%v", signedSolDec, err)
	}

	// 3. Cold On-Ramp & Off-Ramp Ed25519 Ownership Proof
	onRamp := ColdOnRampRequestPayload{
		Version:              1,
		VaultLabel:           "Aegis Cold Vault",
		BTCMasterFingerprint: btcId.MasterFingerprintHex,
		BTCAddress:           btcId.ReceiveAddress0,
		SolanaAddress:        solKp.AddressBase58,
		TargetAsset:          "BTC",
		PaymentMode:          "FIAT_ON_RAMP",
		PreferredProviderKey: "applepay",
		AmountDecimal:        "100.00",
		Currency:             "USD",
	}
	if err := SignColdOnRampProof(&onRamp, solKp.PrivateSeed32); err != nil {
		t.Fatalf("SignColdOnRampProof: %v", err)
	}
	if !VerifyColdOnRampProof(onRamp) {
		t.Fatal("VerifyColdOnRampProof returned false for valid proof")
	}
	onRampEnc, _ := EncodeColdOnRamp(onRamp)
	onRampDec, err := DecodePayload(onRampEnc)
	if err != nil || onRampDec.Kind != KindColdOnRamp || !VerifyColdOnRampProof(*onRampDec.ColdOnRamp) {
		t.Fatalf("ColdOnRamp decode/verify failed: err=%v", err)
	}
	onRampTampered := *onRampDec.ColdOnRamp
	onRampTampered.AmountDecimal = "9999.00"
	if VerifyColdOnRampProof(onRampTampered) {
		t.Fatal("VerifyColdOnRampProof accepted tampered amount")
	}

	offRamp := ColdOffRampRequestPayload{
		Version:              1,
		BTCMasterFingerprint: btcId.MasterFingerprintHex,
		BTCAddress:           btcId.ReceiveAddress0,
		SolanaAddress:        solKp.AddressBase58,
		SellAsset:            "SOL",
		FiatCurrency:         "USD",
		FiatAmountTarget:     "250.00",
		OffRampMode:          "FIAT_OFFRAMP_PROVIDER",
		PreferredProviderKey: "moonpay",
	}
	if err := SignColdOffRampProof(&offRamp, solKp.PrivateSeed32); err != nil {
		t.Fatalf("SignColdOffRampProof: %v", err)
	}
	if !VerifyColdOffRampProof(offRamp) {
		t.Fatal("VerifyColdOffRampProof failed")
	}
}

func TestPaymentURIsFeePolicyAndOfflineQRGenerator(t *testing.T) {
	btcAddr := "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
	solAddr := "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"

	btcURI, err := BuildBitcoinPaymentURI(btcAddr, "0.025", "Aegis Vault", "Invoice #7")
	if err != nil {
		t.Fatalf("BuildBitcoinPaymentURI: %v", err)
	}
	parsedBTC, err := ParsePaymentURI(btcURI)
	if err != nil || parsedBTC.Asset != AssetBTC || parsedBTC.Address != btcAddr || parsedBTC.AmountDecimal != "0.025" || parsedBTC.Label != "Aegis Vault" || parsedBTC.Memo != "Invoice #7" {
		t.Fatalf("ParsePaymentURI(BTC) mismatch: %+v err=%v", parsedBTC, err)
	}

	solURI, err := BuildSolanaPayURI(solAddr, "1.5", "Aegis SOL", "Order 99")
	if err != nil {
		t.Fatalf("BuildSolanaPayURI: %v", err)
	}
	parsedSOL, err := ParsePaymentURI(solURI)
	if err != nil || parsedSOL.Asset != AssetSOL || parsedSOL.Address != solAddr || parsedSOL.AmountDecimal != "1.5" || parsedSOL.Memo != "Order 99" {
		t.Fatalf("ParsePaymentURI(SOL) mismatch: %+v err=%v", parsedSOL, err)
	}

	if _, err := ParsePaymentURI("bitcoin:tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"); err == nil {
		t.Error("expected BIP-21 parser to reject Testnet address")
	}

	// Fee policy calculation
	fees := bitcoin.RecommendedFees{FastestFee: 22, HalfHourFee: 12, HourFee: 8, EconomyFee: 4, MinimumFee: 1}
	policy := CalculateBitcoinFeePolicy(bitcoin.FeeTierNormal, fees, 0, 1, nil, 95000.0, btcAddr)
	if policy.RateSatPerVByte != 12 || policy.EstimatedVBytes <= 100 || policy.ServiceFeeQuote.AppliedOnChain {
		t.Fatalf("unexpected BTC fee policy: %+v", policy)
	}

	zeroBal := int64(0)
	solQuoteSkip := CalculateSolanaServiceFee(200.0, solAddr, &zeroBal)
	if solQuoteSkip.AppliedOnChain || solQuoteSkip.OnChainLamports != 0 || solQuoteSkip.CalculatedLamports != 500 {
		t.Fatalf("expected rent-exemption skip for 0-balance treasury: %+v", solQuoteSkip)
	}
	fundedBal := int64(2_000_000)
	solQuoteApply := CalculateSolanaServiceFee(200.0, solAddr, &fundedBal)
	if !solQuoteApply.AppliedOnChain || solQuoteApply.OnChainLamports != 500 {
		t.Fatalf("expected applied Solana service fee: %+v", solQuoteApply)
	}

	// Pure-Go ISO/IEC 18004 QR SVG generator test (short URI + long multi-version payload)
	svg, err := RenderQRCodeSVG(btcURI, 240)
	if err != nil {
		t.Fatalf("RenderQRCodeSVG(btcURI): %v", err)
	}
	if !strings.HasPrefix(svg, "<svg ") || !strings.HasSuffix(svg, "</svg>") || !strings.Contains(svg, "<path") {
		t.Fatalf("malformed SVG QR output")
	}
	mat, ver, err := GenerateQRMatrix(strings.Repeat("AEGIS-PSBT-TEST-", 25))
	if err != nil {
		t.Fatalf("GenerateQRMatrix(long): %v", err)
	}
	if ver < 7 || len(mat) != ver*4+17 {
		t.Fatalf("unexpected QR version %d / size %d", ver, len(mat))
	}
	// Verify top-left finder pattern dark border (0,0) and inner 3x3 center (3,3)
	if !mat[0][0] || !mat[3][3] || mat[1][1] {
		t.Fatal("QR finder pattern geometry invalid")
	}
}
