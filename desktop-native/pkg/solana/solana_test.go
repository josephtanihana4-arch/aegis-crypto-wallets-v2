package solana

import (
	"bytes"
	"encoding/base64"
	"encoding/hex"
	"os"
	"path/filepath"
	"testing"

	"aegis-wallet-native/pkg/crypto"
)

const solTestMnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

func initSolanaSeed(t *testing.T) []byte {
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
	seed, err := crypto.MnemonicToSeed(solTestMnemonic, "")
	if err != nil {
		t.Fatalf("MnemonicToSeed: %v", err)
	}
	return seed
}

func TestSolanaKeypairSLIP0010Vector(t *testing.T) {
	seed := initSolanaSeed(t)
	kp, err := DeriveKeypairFromSeed(seed, 0)
	if err != nil {
		t.Fatalf("DeriveKeypairFromSeed: %v", err)
	}
	defer kp.Wipe()

	if hex.EncodeToString(kp.PrivateSeed32) != "37df573b3ac4ad5b522e064e25b63ea16bcbe79d449e81a0268d1047948bb445" {
		t.Errorf("private seed mismatch: %x", kp.PrivateSeed32)
	}
	if hex.EncodeToString(kp.PublicKey32) != "f036276246a75b9de3349ed42b15e232f6518fc20f5fcd4f1d64e81f9bd258f7" {
		t.Errorf("public key mismatch: %x", kp.PublicKey32)
	}
	if kp.AddressBase58 != "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk" {
		t.Errorf("address = %s, want HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", kp.AddressBase58)
	}
	if !IsValidSolanaAddress(kp.AddressBase58) {
		t.Error("IsValidSolanaAddress returned false for valid address")
	}
	if IsValidSolanaAddress("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu") {
		t.Error("IsValidSolanaAddress accepted a Bitcoin Bech32 address")
	}
}

func TestCompactU16ShortVecBoundaries(t *testing.T) {
	for _, v := range []int{0, 1, 127, 128, 255, 16383, 16384, 65535} {
		var buf bytes.Buffer
		if err := WriteShortVec(&buf, v); err != nil {
			t.Fatalf("WriteShortVec(%d): %v", v, err)
		}
		got, next, err := ReadShortVec(buf.Bytes(), 0)
		if err != nil || got != v || next != buf.Len() {
			t.Fatalf("ReadShortVec(%d) = (%d, %d, %v)", v, got, next, err)
		}
	}
	var buf bytes.Buffer
	if err := WriteShortVec(&buf, 70000); err == nil {
		t.Error("expected WriteShortVec to reject value > 65535")
	}
}

func TestSolanaTransferMemoColdInspectSignAndVerify(t *testing.T) {
	seed := initSolanaSeed(t)
	sender, err := DeriveKeypairFromSeed(seed, 0)
	if err != nil {
		t.Fatalf("derive sender: %v", err)
	}
	defer sender.Wipe()
	recipient, _ := DeriveKeypairFromSeed(seed, 1)
	defer recipient.Wipe()
	treasury, _ := DeriveKeypairFromSeed(seed, 2)
	defer treasury.Wipe()

	blockhash := "4vJ9JU1bJJE96FWSJKvHsmmFADCg4gpZQff4P3bkLKi"
	msgBytes, err := BuildTransferMessage(
		sender.AddressBase58,
		blockhash,
		[]TransferSpec{
			{FromAddress: sender.AddressBase58, ToAddress: recipient.AddressBase58, Lamports: 100_000_000, Label: "Recipient"},
			{FromAddress: sender.AddressBase58, ToAddress: treasury.AddressBase58, Lamports: 500, Label: "App Fee"},
		},
		"Aegis Desktop Parity Memo #42",
	)
	if err != nil {
		t.Fatalf("BuildTransferMessage: %v", err)
	}

	// Cold Vault offline inspection
	insp, err := InspectMessageForColdVault(msgBytes, map[uint32]string{0: sender.AddressBase58})
	if err != nil {
		t.Fatalf("InspectMessageForColdVault: %v", err)
	}
	if !insp.FeePayerMatchesVault || insp.HasUnknownProgramInstructions || len(insp.Transfers) != 2 {
		t.Fatalf("unexpected inspection: %+v", insp)
	}
	if insp.TotalOutflowLamports != 100_000_500 || insp.EstimatedNetworkFeeLamports != 5_000 {
		t.Errorf("outflow=%d fee=%d", insp.TotalOutflowLamports, insp.EstimatedNetworkFeeLamports)
	}
	if len(insp.Memos) != 1 || insp.Memos[0] != "Aegis Desktop Parity Memo #42" {
		t.Errorf("memos = %v", insp.Memos)
	}

	// Cold Vault offline Ed25519 sign
	signed, err := SignMessageToWireTx(msgBytes, seed, 0)
	if err != nil {
		t.Fatalf("SignMessageToWireTx: %v", err)
	}
	if len(signed.SignatureBase58) < 80 || len(signed.SignatureBase58) > 92 {
		t.Errorf("unexpected signature length: %d", len(signed.SignatureBase58))
	}

	// Hot Wallet wire verification before RPC broadcast
	rawWire, err := base64.StdEncoding.DecodeString(signed.WireBase64)
	if err != nil {
		t.Fatalf("decode wire base64: %v", err)
	}
	sig58, verifiedMsg, err := VerifySignedWireTx(rawWire)
	if err != nil {
		t.Fatalf("VerifySignedWireTx: %v", err)
	}
	if sig58 != signed.SignatureBase58 || verifiedMsg.NumRequiredSignatures != 1 || len(verifiedMsg.Instructions) != 3 {
		t.Fatalf("verified wire mismatch: sig=%s reqSigs=%d ix=%d", sig58, verifiedMsg.NumRequiredSignatures, len(verifiedMsg.Instructions))
	}

	// Tampered wire transaction must be rejected!
	tampered := append([]byte(nil), rawWire...)
	tampered[len(tampered)-1] ^= 0x01
	if _, _, err := VerifySignedWireTx(tampered); err == nil {
		t.Error("VerifySignedWireTx accepted tampered wire transaction")
	}

	// Auto-match account index (account #2)
	msgAcc2, err := BuildTransferMessage(treasury.AddressBase58, blockhash, []TransferSpec{
		{FromAddress: treasury.AddressBase58, ToAddress: sender.AddressBase58, Lamports: 1_000},
	}, "")
	if err != nil {
		t.Fatalf("BuildTransferMessage acc2: %v", err)
	}
	signedAcc2, err := SignMessageAutoMatchAccount(msgAcc2, seed, nil, 10)
	if err != nil {
		t.Fatalf("SignMessageAutoMatchAccount: %v", err)
	}
	if _, _, err := VerifySignedWireTx(signedAcc2.WireBytes); err != nil {
		t.Fatalf("VerifySignedWireTx acc2: %v", err)
	}
}

func TestLamportSOLFormatting(t *testing.T) {
	if got := FormatLamportsToSOL(1_250_000_000); got != "1.250000000" {
		t.Errorf("FormatLamportsToSOL = %s", got)
	}
	if got := FormatLamportsToSOL(500); got != "0.000000500" {
		t.Errorf("FormatLamportsToSOL(500) = %s", got)
	}
	lamports, err := ParseSOLToLamports("2.500000001")
	if err != nil || lamports != 2_500_000_001 {
		t.Fatalf("ParseSOLToLamports = (%d, %v)", lamports, err)
	}
	if _, err := ParseSOLToLamports("-1.0"); err == nil {
		t.Error("expected negative SOL parse error")
	}
	if _, err := ParseSOLToLamports("0.0000000001"); err == nil {
		t.Error("expected >9 decimals SOL parse error")
	}
}
