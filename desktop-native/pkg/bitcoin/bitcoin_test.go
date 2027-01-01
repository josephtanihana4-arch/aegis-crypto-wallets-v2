package bitcoin

import (
	"bytes"
	"encoding/hex"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"aegis-wallet-native/pkg/crypto"
)

const testMnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

func initBitcoinTestSeed(t *testing.T) []byte {
	t.Helper()
	if !crypto.IsBIP39Loaded() {
		raw, err := os.ReadFile(filepath.Join("..", "..", "assets", "bip39_english.txt"))
		if err != nil {
			t.Fatalf("read bip39 wordlist: %v", err)
		}
		if err := crypto.LoadBIP39Wordlist(string(raw)); err != nil {
			t.Fatalf("load bip39 wordlist: %v", err)
		}
	}
	seed, err := crypto.MnemonicToSeed(testMnemonic, "")
	if err != nil {
		t.Fatalf("MnemonicToSeed: %v", err)
	}
	return seed
}

func TestBitcoinAddressesMainnetAndTestnet(t *testing.T) {
	seed := initBitcoinTestSeed(t)
	identity, err := DeriveAccountIdentity(seed)
	if err != nil {
		t.Fatalf("DeriveAccountIdentity: %v", err)
	}
	if identity.AccountZpub != "zpub6rFR7y4Q2AijBEqTUquhVz398htDFrtymD9xYYfG1m4wAcvPhXNfE3EfH1r1ADqtfSdVCToUG868RvUUkgDKf31mGDtKsAYz2oz2AGutZYs" {
		t.Fatalf("unexpected zpub: %s", identity.AccountZpub)
	}
	if identity.ReceiveAddress0 != "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu" {
		t.Fatalf("unexpected receive0: %s", identity.ReceiveAddress0)
	}
	if identity.ChangeAddress0 != "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el" {
		t.Fatalf("unexpected change0: %s", identity.ChangeAddress0)
	}

	// Mainnet all 5 types roundtrip: P2WPKH, P2WSH, P2TR, P2PKH, P2SH
	pubBytes, _ := hex.DecodeString(identity.ReceivePubKeyHex0)
	p2pkh, err := P2PKHFromPubKey(pubBytes, NetworkMainnet)
	if err != nil || !strings.HasPrefix(p2pkh, "1") || !IsValidMainnetAddress(p2pkh) {
		t.Fatalf("P2PKH mainnet failed: %s err=%v", p2pkh, err)
	}
	p2sh, err := P2SHNestedSegWitFromPubKey(pubBytes, NetworkMainnet)
	if err != nil || !strings.HasPrefix(p2sh, "3") || !IsValidMainnetAddress(p2sh) {
		t.Fatalf("P2SH mainnet failed: %s err=%v", p2sh, err)
	}
	p2wsh, err := P2WSHFromWitnessScript([]byte{0x51, 0x21, 0x02}, NetworkMainnet)
	if err != nil || !strings.HasPrefix(p2wsh, "bc1q") || len(p2wsh) != 62 || !IsValidMainnetAddress(p2wsh) {
		t.Fatalf("P2WSH mainnet failed: %s err=%v", p2wsh, err)
	}
	p2tr, err := P2TRFromInternalPubKey(pubBytes, nil, NetworkMainnet)
	if err != nil || !strings.HasPrefix(p2tr, "bc1p") || !IsValidMainnetAddress(p2tr) {
		t.Fatalf("P2TR mainnet failed: %s err=%v", p2tr, err)
	}

	for _, tc := range []struct {
		addr string
		want ScriptType
		net  Network
	}{
		{"bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", ScriptP2WPKH, NetworkMainnet},
		{p2wsh, ScriptP2WSH, NetworkMainnet},
		{"bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", ScriptP2TR, NetworkMainnet},
		{"1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", ScriptP2PKH, NetworkMainnet},
		{"3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", ScriptP2SH, NetworkMainnet},
		{"tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx", ScriptP2WPKH, NetworkTestnet},
		{"mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn", ScriptP2PKH, NetworkTestnet},
	} {
		parsed, err := ParseAddress(tc.addr)
		if err != nil {
			t.Fatalf("ParseAddress(%s) error: %v", tc.addr, err)
		}
		if parsed.ScriptType != tc.want || parsed.Network != tc.net {
			t.Errorf("ParseAddress(%s) = (%s, %s), want (%s, %s)", tc.addr, parsed.ScriptType, parsed.Network, tc.want, tc.net)
		}
		reenc, ok := ScriptPubKeyToAddress(parsed.ScriptPubKey, parsed.Network)
		if !ok || reenc != parsed.Address {
			t.Errorf("ScriptPubKeyToAddress mismatch: got=%s ok=%v want=%s", reenc, ok, parsed.Address)
		}
	}

	// Mainnet validator must reject Testnet addresses
	if IsValidMainnetAddress("tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx") {
		t.Error("IsValidMainnetAddress accepted tb1q testnet address")
	}
	if !IsValidTestnetAddress("tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx") {
		t.Error("IsValidTestnetAddress rejected tb1q testnet address")
	}
	tbP2TR, err := P2TRFromInternalPubKey(pubBytes, nil, NetworkTestnet)
	if err != nil || !strings.HasPrefix(tbP2TR, "tb1p") || !IsValidTestnetAddress(tbP2TR) {
		t.Errorf("Testnet P2TR failed: %s err=%v", tbP2TR, err)
	}
}

func TestBIP143OfficialSighashAndRFC6979SignatureVector(t *testing.T) {
	// Official BIP-143 Native P2WPKH specification test vector
	raw0, _ := hex.DecodeString("fff7f7881a8099afa6940d42d1e7f6362bec38171ea3edf433541db4e4ad969f")
	raw1, _ := hex.DecodeString("ef51e1b804cc89d182d279655c3aa89e815b1b309fe287d9b2b55d57b90ec68a")
	txid0, _ := LittleEndianToTxID(raw0)
	txid1, _ := LittleEndianToTxID(raw1)

	out0Script, _ := hex.DecodeString("76a9148280b37df378db99f66f85c95a783a76ac7a6d5988ac")
	out1Script, _ := hex.DecodeString("76a9143bde42dbee7e4dbe6a21b2d50ce2f0167faa815988ac")
	tx := &UnsignedTx{
		Version: 1,
		Inputs: []TxInput{
			{TxIDHex: txid0, Vout: 0, Sequence: 0xFFFFFFEE, ValueSats: 625_000_000},
			{TxIDHex: txid1, Vout: 1, Sequence: 0xFFFFFFFF, ValueSats: 600_000_000},
		},
		Outputs: []TxOutput{
			{ValueSats: 112_340_000, ScriptPubKey: out0Script},
			{ValueSats: 223_450_000, ScriptPubKey: out1Script},
		},
		LockTime: 0x11,
	}

	pkh, _ := hex.DecodeString("1d0f172a0ecb48aee1be1f2687d2963ae33f71a1")
	sighash, err := BIP143SighashP2WPKH(tx, 1, pkh, SighashAll)
	if err != nil {
		t.Fatalf("BIP143SighashP2WPKH: %v", err)
	}
	wantHash := "c37af31116d1b27caf68aae9e3ac82f1477929014d5b917657d0eb49478cb670"
	if hex.EncodeToString(sighash) != wantHash {
		t.Fatalf("BIP-143 sighash = %x, want %s", sighash, wantHash)
	}

	privKey, _ := hex.DecodeString("619c335025c7f4012e556c2a58b2506e30b8511b53ade95ea316fd8c3286feb9")
	pubKey, _ := hex.DecodeString("025476c2e83188368da1ff3e292e7acafcdb3566bb0ad253f62fc70f07aeee6357")
	sig, err := SignECDSADERWithSighash(sighash, privKey, SighashAll)
	if err != nil {
		t.Fatalf("SignECDSADERWithSighash: %v", err)
	}
	wantSig := "304402203609e17b84f6a7d30c80bfa610b5b4542f32a8a0d5447a12fb1366d7f01cc44a0220573a954c4518331561406f90300e8f3358f51928d43c212a8caed02de67eebee01"
	if hex.EncodeToString(sig) != wantSig {
		t.Fatalf("DER+SIGHASH mismatch:\ngot:  %x\nwant: %s", sig, wantSig)
	}
	if !VerifyECDSADERWithSighash(sighash, sig, pubKey) {
		t.Fatal("VerifyECDSADERWithSighash failed")
	}
}

func TestPSBTEndToEndHotColdCombinerAndRawTxParser(t *testing.T) {
	seed := initBitcoinTestSeed(t)
	identity, err := DeriveAccountIdentity(seed)
	if err != nil {
		t.Fatalf("DeriveAccountIdentity: %v", err)
	}

	utxos := []UTXO{
		{
			TxID:            "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90",
			Vout:            0,
			ValueSats:       500_000,
			Confirmed:       true,
			DerivationChain: 0,
			DerivationIndex: 0,
			Address:         identity.ReceiveAddress0,
		},
	}
	recipient := "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0"
	treasury := "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"

	// Build transaction (at $95,000 BTC, $0.0001 USD = 1 sat < 294 dust -> waived on-chain)
	plan, err := BuildTransaction(utxos, identity, recipient, 100_000, 10, 95_000.0, treasury)
	if err != nil {
		t.Fatalf("BuildTransaction: %v", err)
	}
	if plan.ServiceFee.AppliedOnChain || plan.ServiceFee.OnChainSats != 0 {
		t.Fatalf("expected dust treasury fee to be waived on-chain: %+v", plan.ServiceFee)
	}
	if len(plan.UnsignedTx.Outputs) != 2 {
		t.Fatalf("expected 2 outputs (recipient + change), got %d", len(plan.UnsignedTx.Outputs))
	}

	// Step 1: Hot Wallet creates unsigned BIP-174 PSBT
	unsignedPSBT, err := CreateUnsignedPSBT(plan.UnsignedTx)
	if err != nil {
		t.Fatalf("CreateUnsignedPSBT: %v", err)
	}
	b64 := PSBTToBase64(unsignedPSBT)
	if !strings.HasPrefix(b64, "cHNidP") {
		t.Fatalf("PSBT base64 missing BIP-174 magic prefix: %s", b64)
	}
	roundtripPSBT, err := PSBTFromBase64(b64)
	if err != nil || !bytes.Equal(roundtripPSBT, unsignedPSBT) {
		t.Fatalf("PSBT base64 roundtrip failed: %v", err)
	}

	// Step 2: Cold Vault offline inspection
	insp, err := InspectPSBTForColdVault(unsignedPSBT, identity, 20)
	if err != nil {
		t.Fatalf("InspectPSBTForColdVault: %v", err)
	}
	if insp.InputCount != 1 || insp.TotalInputSats != 500_000 || insp.MinerFeeSats != plan.MinerFeeSats || !insp.AllInputsBelongToSelf {
		t.Fatalf("unexpected PSBT inspection: %+v", insp)
	}
	if insp.Outputs[0].Address != recipient || insp.Outputs[0].IsChangeToSelf {
		t.Fatalf("unexpected recipient inspection: %+v", insp.Outputs[0])
	}
	if insp.Outputs[1].Address != identity.ChangeAddress0 || !insp.Outputs[1].IsChangeToSelf {
		t.Fatalf("unexpected change inspection: %+v", insp.Outputs[1])
	}

	// Step 3: Cold Vault signs offline
	signedPSBT, err := SignPSBTOffline(unsignedPSBT, seed)
	if err != nil {
		t.Fatalf("SignPSBTOffline: %v", err)
	}

	// Combine unsigned + signed PSBT (BIP-174 Combiner)
	combinedPSBT, err := CombinePSBTs(unsignedPSBT, signedPSBT)
	if err != nil {
		t.Fatalf("CombinePSBTs: %v", err)
	}

	// Step 4: Hot Wallet finalizes & verifies signatures into broadcast-ready SegWit hex
	finalized, err := FinalizePSBTToRawTx(combinedPSBT)
	if err != nil {
		t.Fatalf("FinalizePSBTToRawTx: %v", err)
	}
	if len(finalized.TxID) != 64 || !strings.HasPrefix(finalized.RawHex, "020000000001") {
		t.Fatalf("invalid finalized tx: %+v", finalized)
	}
	if finalized.FeeSats != plan.MinerFeeSats {
		t.Errorf("finalized fee = %d, want %d", finalized.FeeSats, plan.MinerFeeSats)
	}

	// Direct Hot signing must produce byte-for-byte identical RFC 6979 txid & raw hex!
	direct, err := SignTransactionDirect(plan.UnsignedTx, seed)
	if err != nil {
		t.Fatalf("SignTransactionDirect: %v", err)
	}
	if direct.TxID != finalized.TxID || direct.RawHex != finalized.RawHex {
		t.Fatalf("PSBT finalized tx != Direct signed tx:\nPSBT:   %s\nDirect: %s", finalized.RawHex, direct.RawHex)
	}

	// Raw SegWit wire transaction parser round-trip!
	rawBytes, _ := hex.DecodeString(finalized.RawHex)
	parsedTx, err := ParseRawTx(rawBytes)
	if err != nil {
		t.Fatalf("ParseRawTx: %v", err)
	}
	if !parsedTx.IsSegWit || parsedTx.TxID != finalized.TxID || parsedTx.VSize != finalized.VSize || len(parsedTx.Witnesses) != 1 || len(parsedTx.Witnesses[0]) != 2 {
		t.Fatalf("ParseRawTx mismatch: %+v", parsedTx)
	}
}

func TestCoinSelectionBnBMaxSweepAndPersonalMessage(t *testing.T) {
	seed := initBitcoinTestSeed(t)
	identity, err := DeriveAccountIdentity(seed)
	if err != nil {
		t.Fatalf("DeriveAccountIdentity: %v", err)
	}

	// Setup UTXOs where one exact subset hits target + fee with zero change (triggers Branch-and-Bound!)
	// 1 input (68 vB) + 1 P2WPKH output (31 vB) + 10.5 vB overhead = 110 vB -> at 10 sat/vB = 1100 sat fee
	utxos := []UTXO{
		{TxID: strings.Repeat("11", 32), Vout: 0, ValueSats: 250_000, Confirmed: true, DerivationChain: 0, DerivationIndex: 0},
		{TxID: strings.Repeat("22", 32), Vout: 1, ValueSats: 51_100, Confirmed: true, DerivationChain: 0, DerivationIndex: 1},
	}
	recip := "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"
	plan, err := BuildTransaction(utxos, identity, recip, 50_000, 10, 95_000.0, "")
	if err != nil {
		t.Fatalf("BuildTransaction BnB: %v", err)
	}
	if plan.SelectionStrategy != "BRANCH_AND_BOUND" || plan.ChangeAmountSats != 0 || len(plan.UnsignedTx.Outputs) != 1 {
		t.Fatalf("expected BRANCH_AND_BOUND changeless tx, got strategy=%s change=%d outs=%d", plan.SelectionStrategy, plan.ChangeAmountSats, len(plan.UnsignedTx.Outputs))
	}

	// Dust rejection
	if _, err := BuildTransaction(utxos, identity, recip, 200, 10, 95_000.0, ""); err == nil {
		t.Error("expected BuildTransaction to reject below-dust amount 200 sats")
	}

	// Max sweep calculation
	maxSats := EstimateMaxSendableSats(utxos, recip, 10, 95_000.0, "")
	if maxSats <= 290_000 || maxSats >= 301_100 {
		t.Errorf("unexpected max sendable sats: %d", maxSats)
	}

	// Fee tiers
	fees := RecommendedFees{FastestFee: 25, HalfHourFee: 14, HourFee: 8, EconomyFee: 4, MinimumFee: 2}
	if SelectFeeRate(FeeTierSlow, fees, 0) != 4 || SelectFeeRate(FeeTierNormal, fees, 0) != 14 ||
		SelectFeeRate(FeeTierFast, fees, 0) != 25 || SelectFeeRate(FeeTierCustom, fees, 42) != 42 {
		t.Error("SelectFeeRate tier mismatch")
	}

	// Personal message proof-of-ownership
	proof, err := SignPersonalMessage("Aegis Cold Vault Ownership Proof #1", seed, 0)
	if err != nil {
		t.Fatalf("SignPersonalMessage: %v", err)
	}
	if proof.Address != identity.ReceiveAddress0 {
		t.Errorf("proof address = %s, want %s", proof.Address, identity.ReceiveAddress0)
	}
	if !VerifyPersonalMessage("Aegis Cold Vault Ownership Proof #1", proof.SignatureDERHex, proof.PublicKeyHex) {
		t.Error("VerifyPersonalMessage failed for valid signature")
	}
	if VerifyPersonalMessage("Tampered message", proof.SignatureDERHex, proof.PublicKeyHex) {
		t.Error("VerifyPersonalMessage accepted tampered message")
	}
}
