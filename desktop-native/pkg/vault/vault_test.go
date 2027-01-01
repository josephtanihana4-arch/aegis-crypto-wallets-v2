package vault

import (
	"crypto/rand"
	"os"
	"path/filepath"
	"testing"

	"aegis-wallet-native/pkg/crypto"
)

const vaultTestMnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

func initVaultBIP39(t *testing.T) {
	t.Helper()
	if crypto.IsBIP39Loaded() {
		return
	}
	raw, err := os.ReadFile(filepath.Join("..", "..", "assets", "bip39_english.txt"))
	if err != nil {
		t.Fatalf("read bip39: %v", err)
	}
	if err := crypto.LoadBIP39Wordlist(string(raw)); err != nil {
		t.Fatalf("load bip39: %v", err)
	}
}

func TestVaultLifecyclePINLockDeriveKeystorePasskeyAndAddressBook(t *testing.T) {
	initVaultBIP39(t)
	statePath := filepath.Join(t.TempDir(), "wallet_state.json")

	mgr, err := OpenOrCreate(statePath, ModeHotWallet)
	if err != nil {
		t.Fatalf("OpenOrCreate: %v", err)
	}
	pub := mgr.PublicState()
	if pub.BTCAddress == "" || pub.SOLAddress == "" || pub.Mode != ModeHotWallet || !pub.HasSeed {
		t.Fatalf("unexpected initial state: %+v", pub)
	}

	// Import known BIP-39 vector mnemonic and verify deterministic BTC/SOL addresses
	st, err := mgr.ImportMnemonic(vaultTestMnemonic, "", "Vector Vault", ModeColdVault)
	if err != nil {
		t.Fatalf("ImportMnemonic: %v", err)
	}
	if st.BTCAddress != "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu" || st.SOLAddress != "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk" {
		t.Fatalf("imported vector mismatch: btc=%s sol=%s", st.BTCAddress, st.SOLAddress)
	}
	if st.Mode != ModeColdVault {
		t.Fatalf("expected COLD VAULT mode, got %s", st.Mode)
	}

	// Derive next BTC receive (#1) and SOL account (#1)
	btc1, err := mgr.DeriveNextAccount("BTC", 0, "Savings BTC")
	if err != nil || btc1.Address != "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g" || btc1.DerivationPath != "m/84'/0'/0'/0/1" {
		t.Fatalf("DeriveNextAccount(BTC) = (%+v, %v)", btc1, err)
	}
	sol1, err := mgr.DeriveNextAccount("SOL", 0, "Trading SOL")
	if err != nil || sol1.DerivationPath != "m/44'/501'/1'/0'" {
		t.Fatalf("DeriveNextAccount(SOL) = (%+v, %v)", sol1, err)
	}

	// PIN encryption + Lock + Reload from disk + Wrong PIN + Correct PIN Unlock
	if err := mgr.ProtectWithPIN("847291", 10000); err != nil {
		t.Fatalf("ProtectWithPIN: %v", err)
	}
	if err := mgr.Lock(); err != nil {
		t.Fatalf("Lock: %v", err)
	}
	if _, err := mgr.SeedCopy(); err == nil {
		t.Fatal("expected SeedCopy to fail while vault is locked")
	}
	// Reload from disk: must start locked with zero plaintext mnemonic on disk!
	reloaded, err := OpenOrCreate(statePath, ModeHotWallet)
	if err != nil {
		t.Fatalf("reload OpenOrCreate: %v", err)
	}
	if !reloaded.PublicState().Locked || !reloaded.PublicState().PINProtected {
		t.Fatal("reloaded PIN-protected vault must start locked")
	}
	if err := reloaded.Unlock("000000"); err == nil {
		t.Fatal("expected wrong PIN to fail unlock")
	}
	if err := reloaded.Unlock("847291"); err != nil {
		t.Fatalf("Unlock with correct PIN failed: %v", err)
	}
	seed, err := reloaded.SeedCopy()
	if err != nil || len(seed) != 64 {
		t.Fatalf("SeedCopy after unlock failed: len=%d err=%v", len(seed), err)
	}
	crypto.ZeroBytes(seed)

	// Trust Wallet V3 export & re-import into a fresh store
	ksJSON, err := reloaded.ExportTrustWalletV3("ExportPass2027!", crypto.CipherAES256GCM, crypto.KDFPBKDF2)
	if err != nil {
		t.Fatalf("ExportTrustWalletV3: %v", err)
	}
	mgr2, err := OpenOrCreate(filepath.Join(t.TempDir(), "wallet2.json"), ModeHotWallet)
	if err != nil {
		t.Fatalf("OpenOrCreate mgr2: %v", err)
	}
	impSt, err := mgr2.ImportTrustWalletV3(ksJSON, "ExportPass2027!", ModeHotWallet)
	if err != nil || impSt.BTCAddress != "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu" {
		t.Fatalf("ImportTrustWalletV3 mismatch: %+v err=%v", impSt, err)
	}

	// Passkey vault seal & verification
	prf := make([]byte, 32)
	_, _ = rand.Read(prf)
	if err := reloaded.SealPasskey("aegiswallet.app", "cred-mac-touchid", "user-1", prf); err != nil {
		t.Fatalf("SealPasskey: %v", err)
	}
	ok, err := reloaded.VerifyPasskeyUnseal(prf)
	if err != nil || !ok || !reloaded.PublicState().PasskeyEnabled {
		t.Fatalf("VerifyPasskeyUnseal = (%v, %v)", ok, err)
	}

	// Address Book CRUD + invalid address rejection
	entry, err := reloaded.AddAddressBookEntry("Cold Storage", "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", "Taproot")
	if err != nil || entry.Chain != "BTC" {
		t.Fatalf("AddAddressBookEntry(BTC) = (%+v, %v)", entry, err)
	}
	if _, err := reloaded.AddAddressBookEntry("Bad", "not-an-address", ""); err == nil {
		t.Error("expected AddAddressBookEntry to reject invalid address")
	}
	if err := reloaded.RemoveAddressBookEntry(entry.ID); err != nil {
		t.Fatalf("RemoveAddressBookEntry: %v", err)
	}

	// Transaction log & watch-only pairing roundtrip
	if err := reloaded.AppendTxLog(TxLogEntry{Chain: "BTC", Direction: "PSBT_SIGN", TxID: "deadbeef", Address: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", Amount: "0.01", Status: "SIGNED"}); err != nil {
		t.Fatalf("AppendTxLog: %v", err)
	}
	pair, err := reloaded.BuildWatchOnlyPairingPayload()
	if err != nil || pair.BTCAccountZpub != reloaded.PublicState().BTCIdentity.AccountZpub {
		t.Fatalf("BuildWatchOnlyPairingPayload: %+v err=%v", pair, err)
	}
	watchMgr, _ := OpenOrCreate(filepath.Join(t.TempDir(), "watch.json"), ModeHotWallet)
	wSt, err := watchMgr.ImportWatchOnlyPairing(*pair)
	if err != nil || !wSt.WatchOnly || wSt.HasSeed {
		t.Fatalf("ImportWatchOnlyPairing: %+v err=%v", wSt, err)
	}
}
