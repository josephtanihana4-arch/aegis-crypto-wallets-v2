package vault

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"aegis-wallet-native/pkg/airgap"
	"aegis-wallet-native/pkg/bitcoin"
	"aegis-wallet-native/pkg/crypto"
	"aegis-wallet-native/pkg/network"
	"aegis-wallet-native/pkg/solana"
)

// WalletMode distinguishes online Hot Wallet mode from strictly offline Cold Vault mode.
type WalletMode string

const (
	ModeHotWallet WalletMode = "HOT WALLET"
	ModeColdVault WalletMode = "COLD VAULT"
)

// DerivedAccount records a derived Bitcoin BIP-84 or Solana SLIP-0010 account.
type DerivedAccount struct {
	Chain          string `json:"chain"` // "BTC" or "SOL"
	AccountIndex   uint32 `json:"accountIndex"`
	ChangeChain    uint32 `json:"changeChain,omitempty"` // 0=receive, 1=change for BTC
	DerivationPath string `json:"derivationPath"`
	Address        string `json:"address"`
	PublicKeyHex   string `json:"publicKeyHex,omitempty"`
	Label          string `json:"label"`
}

// AddressBookEntry stores a validated favorite recipient address.
type AddressBookEntry struct {
	ID        string `json:"id"`
	Label     string `json:"label"`
	Chain     string `json:"chain"` // "BTC" or "SOL"
	Address   string `json:"address"`
	Note      string `json:"note,omitempty"`
	CreatedAt string `json:"createdAt"`
}

// TxLogEntry persists local audit history of built, signed, or broadcast transactions.
type TxLogEntry struct {
	ID          string `json:"id"`
	Chain       string `json:"chain"`
	Direction   string `json:"direction"` // "OUTBOUND", "PSBT_BUILD", "PSBT_SIGN", "SOL_SIGN", "RAMP"
	TxID        string `json:"txid"`
	Address     string `json:"address"`
	Amount      string `json:"amount"`
	Fee         string `json:"fee,omitempty"`
	Status      string `json:"status"`
	ExplorerURL string `json:"explorerUrl,omitempty"`
	Timestamp   string `json:"timestamp"`
}

// PasskeyStatus tracks WebAuthn/FIDO2 Passkey vault sealing state.
type PasskeyStatus struct {
	Enabled      bool                       `json:"enabled"`
	RPID         string                     `json:"rpId,omitempty"`
	CredentialID string                     `json:"credentialId,omitempty"`
	SealedAtUTC  string                     `json:"sealedAtUtc,omitempty"`
	SealedVault  *crypto.SealedPasskeyVault `json:"sealedVault,omitempty"`
}

// PersistedState is the on-disk JSON representation stored in wallet_state.json (0600).
// When PINProtected is true, MnemonicPlain is cleared and only EncryptedVault is persisted.
type PersistedState struct {
	Version         int                        `json:"version"`
	Mode            WalletMode                 `json:"mode"`
	WalletName      string                     `json:"walletName"`
	WatchOnly       bool                       `json:"watchOnly"`
	PINProtected    bool                       `json:"pinProtected"`
	MnemonicPlain   string                     `json:"mnemonic,omitempty"`
	EncryptedVault  *crypto.EncryptedVaultBlob `json:"encryptedVault,omitempty"`
	BTCIdentity     *bitcoin.AccountIdentity   `json:"btcIdentity"`
	BTCAddress      string                     `json:"btcAddress"`
	SOLAddress      string                     `json:"solAddress"`
	BTCReceiveIndex uint32                     `json:"btcReceiveIndex"`
	BTCChangeIndex  uint32                     `json:"btcChangeIndex"`
	SOLAccountIndex uint32                     `json:"solAccountIndex"`
	DerivedAccounts []DerivedAccount           `json:"derivedAccounts"`
	AddressBook     []AddressBookEntry         `json:"addressBook"`
	TransactionLog  []TxLogEntry               `json:"transactionLog"`
	Passkey         PasskeyStatus              `json:"passkey"`
	BTCTreasuryAddr string                     `json:"btcTreasuryAddr,omitempty"`
	SOLTreasuryAddr string                     `json:"solTreasuryAddr,omitempty"`
	CreatedAt       string                     `json:"createdAt"`
	UpdatedAt       string                     `json:"updatedAt"`
}

// PublicState is a safe, secret-free view returned to UI/REST clients.
type PublicState struct {
	Mode            WalletMode               `json:"mode"`
	WalletName      string                   `json:"walletName"`
	WatchOnly       bool                     `json:"watchOnly"`
	PINProtected    bool                     `json:"pinProtected"`
	Locked          bool                     `json:"locked"`
	HasSeed         bool                     `json:"hasSeed"`
	BTCIdentity     *bitcoin.AccountIdentity `json:"btcIdentity"`
	BTCAddress      string                   `json:"btcAddress"`
	SOLAddress      string                   `json:"solAddress"`
	BTCReceiveIndex uint32                   `json:"btcReceiveIndex"`
	BTCChangeIndex  uint32                   `json:"btcChangeIndex"`
	SOLAccountIndex uint32                   `json:"solAccountIndex"`
	DerivedAccounts []DerivedAccount         `json:"derivedAccounts"`
	AddressBook     []AddressBookEntry       `json:"addressBook"`
	TransactionLog  []TxLogEntry             `json:"transactionLog"`
	PasskeyEnabled  bool                     `json:"passkeyEnabled"`
	PasskeyRPID     string                   `json:"passkeyRpId,omitempty"`
	PasskeyCredID   string                   `json:"passkeyCredentialId,omitempty"`
	CreatedAt       string                   `json:"createdAt"`
	UpdatedAt       string                   `json:"updatedAt"`
}

// Manager manages thread-safe encrypted local/portable wallet state.
type Manager struct {
	mu           sync.RWMutex
	filePath     string
	state        PersistedState
	unlockedSeed []byte
	unlockedMnem string
}

// DefaultStatePath returns the OS user config directory path for Aegis wallet state.
func DefaultStatePath(customDir string) (string, error) {
	dir := strings.TrimSpace(customDir)
	if dir == "" {
		base, err := os.UserConfigDir()
		if err != nil {
			base = "."
		}
		dir = filepath.Join(base, "AegisCryptoWallet")
	}
	if err := os.MkdirAll(dir, 0700); err != nil {
		return "", err
	}
	return filepath.Join(dir, "wallet_state.json"), nil
}

// OpenOrCreate loads an existing wallet state file or generates a brand new BIP-39 mainnet wallet.
func OpenOrCreate(statePath string, initialMode WalletMode) (*Manager, error) {
	if initialMode == "" {
		initialMode = ModeHotWallet
	}
	m := &Manager{filePath: statePath}

	raw, err := os.ReadFile(statePath)
	if err == nil && len(raw) > 0 {
		var st PersistedState
		if json.Unmarshal(raw, &st) == nil && st.BTCAddress != "" && st.SOLAddress != "" {
			m.state = st
			if !st.PINProtected && st.MnemonicPlain != "" && crypto.ValidateMnemonic(st.MnemonicPlain) {
				if seed, sErr := crypto.MnemonicToSeed(st.MnemonicPlain, ""); sErr == nil {
					m.unlockedMnem = st.MnemonicPlain
					m.unlockedSeed = seed
					if st.BTCIdentity == nil {
						if id, idErr := bitcoin.DeriveAccountIdentity(seed); idErr == nil {
							m.state.BTCIdentity = id
							m.state.BTCAddress = id.ReceiveAddress0
						}
					}
					if solAddr, solErr := solana.DeriveAddressFromSeed(seed, 0); solErr == nil && !solana.IsValidSolanaAddress(m.state.SOLAddress) {
						m.state.SOLAddress = solAddr
					}
				}
			}
			m.ensureDefaultDerivedAccountsLocked()
			return m, nil
		}
	}

	mnem, err := crypto.GenerateMnemonic(12)
	if err != nil {
		return nil, fmt.Errorf("vault: generate mnemonic: %w", err)
	}
	if err := m.initFromMnemonicLocked(mnem, "", "Aegis Main Wallet", initialMode); err != nil {
		return nil, err
	}
	if err := m.saveLocked(); err != nil {
		return nil, err
	}
	return m, nil
}

func (m *Manager) initFromMnemonicLocked(mnemonic, passphrase, name string, mode WalletMode) error {
	clean := strings.Join(crypto.NormalizeMnemonicWords(mnemonic), " ")
	seed, err := crypto.MnemonicToSeed(clean, passphrase)
	if err != nil {
		return err
	}
	btcId, err := bitcoin.DeriveAccountIdentity(seed)
	if err != nil {
		crypto.ZeroBytes(seed)
		return err
	}
	solAddr, err := solana.DeriveAddressFromSeed(seed, 0)
	if err != nil {
		crypto.ZeroBytes(seed)
		return err
	}
	if m.unlockedSeed != nil {
		crypto.ZeroBytes(m.unlockedSeed)
	}
	m.unlockedSeed = seed
	m.unlockedMnem = clean

	if name == "" {
		name = "Aegis Main Wallet"
	}
	if mode == "" {
		mode = ModeHotWallet
	}
	now := time.Now().UTC().Format(time.RFC3339)
	m.state = PersistedState{
		Version:         2,
		Mode:            mode,
		WalletName:      name,
		WatchOnly:       false,
		PINProtected:    false,
		MnemonicPlain:   clean,
		BTCIdentity:     btcId,
		BTCAddress:      btcId.ReceiveAddress0,
		SOLAddress:      solAddr,
		BTCReceiveIndex: 0,
		BTCChangeIndex:  0,
		SOLAccountIndex: 0,
		AddressBook:     m.state.AddressBook,
		TransactionLog:  m.state.TransactionLog,
		CreatedAt:       now,
		UpdatedAt:       now,
	}
	m.ensureDefaultDerivedAccountsLocked()
	return nil
}

func (m *Manager) ensureDefaultDerivedAccountsLocked() {
	if len(m.state.DerivedAccounts) > 0 {
		return
	}
	if m.state.BTCAddress != "" {
		pubHex := ""
		if m.state.BTCIdentity != nil {
			pubHex = m.state.BTCIdentity.ReceivePubKeyHex0
		}
		m.state.DerivedAccounts = append(m.state.DerivedAccounts, DerivedAccount{
			Chain:          "BTC",
			AccountIndex:   0,
			ChangeChain:    0,
			DerivationPath: "m/84'/0'/0'/0/0",
			Address:        m.state.BTCAddress,
			PublicKeyHex:   pubHex,
			Label:          "BTC Receive #0",
		})
	}
	if m.state.SOLAddress != "" {
		m.state.DerivedAccounts = append(m.state.DerivedAccounts, DerivedAccount{
			Chain:          "SOL",
			AccountIndex:   0,
			DerivationPath: "m/44'/501'/0'/0'",
			Address:        m.state.SOLAddress,
			Label:          "SOL Account #0",
		})
	}
}

func (m *Manager) saveLocked() error {
	m.state.UpdatedAt = time.Now().UTC().Format(time.RFC3339)
	data, err := json.MarshalIndent(m.state, "", "  ")
	if err != nil {
		return err
	}
	dir := filepath.Dir(m.filePath)
	if err := os.MkdirAll(dir, 0700); err != nil {
		return err
	}
	tmp := m.filePath + ".tmp"
	if err := os.WriteFile(tmp, data, 0600); err != nil {
		return err
	}
	return os.Rename(tmp, m.filePath)
}

// PublicState returns a snapshot safe to expose over local API/UI (never contains raw mnemonic or seed).
func (m *Manager) PublicState() PublicState {
	m.mu.RLock()
	defer m.mu.RUnlock()

	var idCopy *bitcoin.AccountIdentity
	if m.state.BTCIdentity != nil {
		cp := *m.state.BTCIdentity
		idCopy = &cp
	}
	return PublicState{
		Mode:            m.state.Mode,
		WalletName:      m.state.WalletName,
		WatchOnly:       m.state.WatchOnly,
		PINProtected:    m.state.PINProtected,
		Locked:          m.state.PINProtected && len(m.unlockedSeed) == 0,
		HasSeed:         len(m.unlockedSeed) > 0,
		BTCIdentity:     idCopy,
		BTCAddress:      m.state.BTCAddress,
		SOLAddress:      m.state.SOLAddress,
		BTCReceiveIndex: m.state.BTCReceiveIndex,
		BTCChangeIndex:  m.state.BTCChangeIndex,
		SOLAccountIndex: m.state.SOLAccountIndex,
		DerivedAccounts: append([]DerivedAccount(nil), m.state.DerivedAccounts...),
		AddressBook:     append([]AddressBookEntry(nil), m.state.AddressBook...),
		TransactionLog:  append([]TxLogEntry(nil), m.state.TransactionLog...),
		PasskeyEnabled:  m.state.Passkey.Enabled,
		PasskeyRPID:     m.state.Passkey.RPID,
		PasskeyCredID:   m.state.Passkey.CredentialID,
		CreatedAt:       m.state.CreatedAt,
		UpdatedAt:       m.state.UpdatedAt,
	}
}

// CreateNewWallet generates a fresh 12- or 24-word BIP-39 wallet and persists it.
func (m *Manager) CreateNewWallet(wordCount int, name string, mode WalletMode) (string, PublicState, error) {
	if wordCount == 0 {
		wordCount = 12
	}
	mnem, err := crypto.GenerateMnemonic(wordCount)
	if err != nil {
		return "", PublicState{}, err
	}
	m.mu.Lock()
	if err := m.initFromMnemonicLocked(mnem, "", name, mode); err != nil {
		m.mu.Unlock()
		return "", PublicState{}, err
	}
	if err := m.saveLocked(); err != nil {
		m.mu.Unlock()
		return "", PublicState{}, err
	}
	m.mu.Unlock()
	return mnem, m.PublicState(), nil
}

// ImportMnemonic restores a wallet from an existing BIP-39 mnemonic phrase.
func (m *Manager) ImportMnemonic(mnemonic, passphrase, name string, mode WalletMode) (PublicState, error) {
	m.mu.Lock()
	if err := m.initFromMnemonicLocked(mnemonic, passphrase, name, mode); err != nil {
		m.mu.Unlock()
		return PublicState{}, err
	}
	if err := m.saveLocked(); err != nil {
		m.mu.Unlock()
		return PublicState{}, err
	}
	m.mu.Unlock()
	return m.PublicState(), nil
}

// ImportWatchOnlyPairing configures the wallet in Watch-Only Hot mode paired with an offline Cold Vault.
func (m *Manager) ImportWatchOnlyPairing(pair airgap.WatchOnlyPairingPayload) (PublicState, error) {
	if !bitcoin.IsValidMainnetAddress(pair.BTCReceiveAddress0) || !solana.IsValidSolanaAddress(pair.SolanaAddress) {
		return PublicState{}, errors.New("vault: invalid BTC or SOL address in watch-only pairing")
	}
	if _, err := crypto.DeserializeExtendedPublicKey(pair.BTCAccountZpub); err != nil {
		return PublicState{}, fmt.Errorf("vault: invalid pairing zpub: %w", err)
	}
	m.mu.Lock()
	if m.unlockedSeed != nil {
		crypto.ZeroBytes(m.unlockedSeed)
		m.unlockedSeed = nil
	}
	m.unlockedMnem = ""
	now := time.Now().UTC().Format(time.RFC3339)
	m.state = PersistedState{
		Version:      2,
		Mode:         ModeHotWallet,
		WalletName:   pair.Label,
		WatchOnly:    true,
		PINProtected: false,
		BTCIdentity: &bitcoin.AccountIdentity{
			MasterFingerprintHex: pair.BTCMasterFingerprint,
			AccountZpub:          pair.BTCAccountZpub,
			ReceiveAddress0:      pair.BTCReceiveAddress0,
			ReceivePubKeyHex0:    pair.BTCReceivePubKeyHex0,
			ChangeAddress0:       pair.BTCChangeAddress0,
			ChangePubKeyHex0:     pair.BTCChangePubKeyHex0,
		},
		BTCAddress:     pair.BTCReceiveAddress0,
		SOLAddress:     pair.SolanaAddress,
		AddressBook:    m.state.AddressBook,
		TransactionLog: m.state.TransactionLog,
		CreatedAt:      now,
		UpdatedAt:      now,
	}
	m.ensureDefaultDerivedAccountsLocked()
	err := m.saveLocked()
	m.mu.Unlock()
	if err != nil {
		return PublicState{}, err
	}
	return m.PublicState(), nil
}

// SetMode switches between HOT WALLET and COLD VAULT modes.
func (m *Manager) SetMode(mode WalletMode) error {
	if mode != ModeHotWallet && mode != ModeColdVault {
		return fmt.Errorf("vault: unsupported mode %q", mode)
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	m.state.Mode = mode
	return m.saveLocked()
}

// ProtectWithPIN encrypts the active mnemonic with AES-256-GCM (PBKDF2-HMAC-SHA256) and erases plaintext on disk.
func (m *Manager) ProtectWithPIN(pin string, iterations int) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.unlockedMnem == "" {
		return errors.New("vault: no unlocked mnemonic to encrypt")
	}
	blob, err := crypto.EncryptVaultBlob([]byte(m.unlockedMnem), pin, iterations)
	if err != nil {
		return err
	}
	m.state.PINProtected = true
	m.state.EncryptedVault = blob
	m.state.MnemonicPlain = ""
	return m.saveLocked()
}

// Lock wipes the unlocked seed and mnemonic from RAM (requires PINProtected to be enabled).
func (m *Manager) Lock() error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if !m.state.PINProtected || m.state.EncryptedVault == nil {
		return errors.New("vault: set a PIN first before locking vault")
	}
	if m.unlockedSeed != nil {
		crypto.ZeroBytes(m.unlockedSeed)
		m.unlockedSeed = nil
	}
	m.unlockedMnem = ""
	return nil
}

// Unlock decrypts the encrypted vault blob using PIN and restores signing capability in RAM.
func (m *Manager) Unlock(pin string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.state.EncryptedVault == nil {
		return errors.New("vault: vault is not PIN-encrypted")
	}
	plain, err := crypto.DecryptVaultBlob(m.state.EncryptedVault, pin)
	if err != nil {
		return err
	}
	defer crypto.ZeroBytes(plain)
	mnem := string(plain)
	seed, err := crypto.MnemonicToSeed(mnem, "")
	if err != nil {
		return err
	}
	if m.unlockedSeed != nil {
		crypto.ZeroBytes(m.unlockedSeed)
	}
	m.unlockedSeed = seed
	m.unlockedMnem = mnem
	return nil
}

// SeedCopy returns a fresh copy of the unlocked 64-byte master seed (caller MUST wipe via crypto.ZeroBytes).
func (m *Manager) SeedCopy() ([]byte, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	if len(m.unlockedSeed) == 0 {
		if m.state.WatchOnly {
			return nil, errors.New("vault: watch-only wallet cannot sign offline — use Air-Gap Cold Vault")
		}
		return nil, errors.New("vault: wallet is locked; unlock with PIN first")
	}
	cp := make([]byte, len(m.unlockedSeed))
	copy(cp, m.unlockedSeed)
	return cp, nil
}

// DeriveNextAccount increments HD index for BTC (receive/change) or SOL and records the newly derived account.
func (m *Manager) DeriveNextAccount(chain string, changeChain uint32, label string) (*DerivedAccount, error) {
	m.mu.Lock()
	defer m.mu.Unlock()

	switch strings.ToUpper(strings.TrimSpace(chain)) {
	case "BTC":
		if m.state.BTCIdentity == nil || m.state.BTCIdentity.AccountZpub == "" {
			return nil, errors.New("vault: missing BTC account zpub")
		}
		if changeChain > 1 {
			return nil, errors.New("vault: BTC changeChain must be 0 or 1")
		}
		var idx uint32
		if changeChain == 0 {
			m.state.BTCReceiveIndex++
			idx = m.state.BTCReceiveIndex
		} else {
			m.state.BTCChangeIndex++
			idx = m.state.BTCChangeIndex
		}
		addr, pub, err := bitcoin.DeriveWatchOnlyAddress(m.state.BTCIdentity.AccountZpub, changeChain, idx)
		if err != nil {
			return nil, err
		}
		if label == "" {
			if changeChain == 0 {
				label = fmt.Sprintf("BTC Receive #%d", idx)
			} else {
				label = fmt.Sprintf("BTC Change #%d", idx)
			}
		}
		acct := DerivedAccount{
			Chain:          "BTC",
			AccountIndex:   idx,
			ChangeChain:    changeChain,
			DerivationPath: fmt.Sprintf("m/84'/0'/0'/%d/%d", changeChain, idx),
			Address:        addr,
			PublicKeyHex:   fmt.Sprintf("%x", pub),
			Label:          label,
		}
		m.state.DerivedAccounts = append(m.state.DerivedAccounts, acct)
		if err := m.saveLocked(); err != nil {
			return nil, err
		}
		return &acct, nil

	case "SOL":
		if len(m.unlockedSeed) == 0 {
			return nil, errors.New("vault: deriving new hardened SLIP-0010 SOL accounts requires unlocked seed")
		}
		m.state.SOLAccountIndex++
		idx := m.state.SOLAccountIndex
		kp, err := solana.DeriveKeypairFromSeed(m.unlockedSeed, idx)
		if err != nil {
			return nil, err
		}
		defer kp.Wipe()
		if label == "" {
			label = fmt.Sprintf("SOL Account #%d", idx)
		}
		acct := DerivedAccount{
			Chain:          "SOL",
			AccountIndex:   idx,
			DerivationPath: kp.Path,
			Address:        kp.AddressBase58,
			PublicKeyHex:   fmt.Sprintf("%x", kp.PublicKey32),
			Label:          label,
		}
		m.state.DerivedAccounts = append(m.state.DerivedAccounts, acct)
		if err := m.saveLocked(); err != nil {
			return nil, err
		}
		return &acct, nil

	default:
		return nil, fmt.Errorf("vault: unsupported chain %q (use BTC or SOL)", chain)
	}
}

// ExportTrustWalletV3 exports the unlocked mnemonic into an encrypted Trust Wallet V3 JSON keystore.
func (m *Manager) ExportTrustWalletV3(password, cipherName, kdfName string) (string, error) {
	m.mu.RLock()
	mnem := m.unlockedMnem
	name := m.state.WalletName
	btcAddr := m.state.BTCAddress
	solAddr := m.state.SOLAddress
	mode := string(m.state.Mode)
	fp := ""
	if m.state.BTCIdentity != nil {
		fp = m.state.BTCIdentity.MasterFingerprintHex
	}
	m.mu.RUnlock()

	if mnem == "" {
		return "", errors.New("vault: unlock wallet before exporting Trust Wallet V3 keystore")
	}
	return crypto.EncryptTrustWalletV3(mnem, password, crypto.KeystoreOptions{
		WalletName:        name,
		Cipher:            cipherName,
		KDF:               kdfName,
		BTCAddress:        btcAddr,
		SOLAddress:        solAddr,
		MasterFingerprint: fp,
		Mode:              mode,
	})
}

// ImportTrustWalletV3 decrypts a Trust Wallet V3 JSON keystore and loads its mnemonic into the vault.
func (m *Manager) ImportTrustWalletV3(rawJSON, password string, mode WalletMode) (PublicState, error) {
	dec, err := crypto.DecryptTrustWalletV3(rawJSON, password)
	if err != nil {
		return PublicState{}, err
	}
	return m.ImportMnemonic(dec.Mnemonic, "", dec.Name, mode)
}

// SealPasskey seals the active mnemonic using a Passkey PRF output and stores Passkey metadata.
func (m *Manager) SealPasskey(rpID, credID, userHandle string, prfSecret []byte) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.unlockedMnem == "" {
		return errors.New("vault: unlock wallet before sealing with Passkey")
	}
	sealed, err := crypto.SealVaultWithPasskey([]byte(m.unlockedMnem), prfSecret, crypto.PasskeyMetadata{
		RPID:         rpID,
		CredentialID: credID,
		UserHandle:   userHandle,
	})
	if err != nil {
		return err
	}
	m.state.Passkey = PasskeyStatus{
		Enabled:      true,
		RPID:         sealed.Metadata.RPID,
		CredentialID: sealed.Metadata.CredentialID,
		SealedAtUTC:  sealed.Metadata.CreatedAtUTC,
		SealedVault:  sealed,
	}
	return m.saveLocked()
}

// VerifyPasskeyUnseal proves Passkey PRF unsealing matches the sealed mnemonic.
func (m *Manager) VerifyPasskeyUnseal(prfSecret []byte) (bool, error) {
	m.mu.RLock()
	sealed := m.state.Passkey.SealedVault
	m.mu.RUnlock()
	if sealed == nil {
		return false, errors.New("vault: no Passkey sealed vault configured")
	}
	pt, err := crypto.UnsealVaultWithPasskey(sealed, prfSecret)
	if err != nil {
		return false, err
	}
	defer crypto.ZeroBytes(pt)
	return crypto.ValidateMnemonic(string(pt)), nil
}

// AddAddressBookEntry validates and stores a BTC or SOL contact entry.
func (m *Manager) AddAddressBookEntry(label, address, note string) (*AddressBookEntry, error) {
	cleanAddr := strings.TrimSpace(address)
	cleanLabel := strings.TrimSpace(label)
	if cleanLabel == "" {
		return nil, errors.New("vault: address book label is required")
	}
	var chain string
	switch {
	case bitcoin.IsValidMainnetAddress(cleanAddr):
		chain = "BTC"
	case solana.IsValidSolanaAddress(cleanAddr):
		chain = "SOL"
	default:
		return nil, errors.New("vault: address is neither valid Bitcoin Mainnet nor Solana Mainnet-Beta")
	}
	id, err := crypto.GenerateUUIDv4()
	if err != nil {
		return nil, err
	}
	entry := AddressBookEntry{
		ID:        id,
		Label:     cleanLabel,
		Chain:     chain,
		Address:   cleanAddr,
		Note:      strings.TrimSpace(note),
		CreatedAt: time.Now().UTC().Format(time.RFC3339),
	}
	m.mu.Lock()
	m.state.AddressBook = append(m.state.AddressBook, entry)
	err = m.saveLocked()
	m.mu.Unlock()
	if err != nil {
		return nil, err
	}
	return &entry, nil
}

// RemoveAddressBookEntry deletes an address book entry by ID.
func (m *Manager) RemoveAddressBookEntry(id string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	filtered := make([]AddressBookEntry, 0, len(m.state.AddressBook))
	removed := false
	for _, e := range m.state.AddressBook {
		if e.ID == id {
			removed = true
			continue
		}
		filtered = append(filtered, e)
	}
	if !removed {
		return errors.New("vault: address book entry not found")
	}
	m.state.AddressBook = filtered
	return m.saveLocked()
}

// AppendTxLog appends a transaction/signing/ramp audit entry (retaining latest 100 entries).
func (m *Manager) AppendTxLog(entry TxLogEntry) error {
	if entry.ID == "" {
		entry.ID, _ = crypto.GenerateUUIDv4()
	}
	if entry.Timestamp == "" {
		entry.Timestamp = time.Now().UTC().Format(time.RFC3339)
	}
	if entry.ExplorerURL == "" && entry.TxID != "" {
		if strings.EqualFold(entry.Chain, "BTC") {
			entry.ExplorerURL = network.BlockchainComBTCTxURL(entry.TxID)
		} else if strings.EqualFold(entry.Chain, "SOL") {
			entry.ExplorerURL = network.SolscanTxURL(entry.TxID)
		}
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	m.state.TransactionLog = append([]TxLogEntry{entry}, m.state.TransactionLog...)
	if len(m.state.TransactionLog) > 100 {
		m.state.TransactionLog = m.state.TransactionLog[:100]
	}
	return m.saveLocked()
}

// BuildWatchOnlyPairingPayload creates an Air-Gap pairing payload from the current wallet's public keys.
func (m *Manager) BuildWatchOnlyPairingPayload() (*airgap.WatchOnlyPairingPayload, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	if m.state.BTCIdentity == nil {
		return nil, errors.New("vault: missing BTC identity")
	}
	solAccts := []airgap.SolanaPublicAccount{}
	for _, a := range m.state.DerivedAccounts {
		if a.Chain == "SOL" {
			solAccts = append(solAccts, airgap.SolanaPublicAccount{
				AccountIndex: a.AccountIndex,
				Address:      a.Address,
				Label:        a.Label,
			})
		}
	}
	return &airgap.WatchOnlyPairingPayload{
		Version:              2,
		Network:              "mainnet",
		Label:                m.state.WalletName,
		BTCMasterFingerprint: m.state.BTCIdentity.MasterFingerprintHex,
		BTCAccountZpub:       m.state.BTCIdentity.AccountZpub,
		BTCReceiveAddress0:   m.state.BTCIdentity.ReceiveAddress0,
		BTCReceivePubKeyHex0: m.state.BTCIdentity.ReceivePubKeyHex0,
		BTCChangeAddress0:    m.state.BTCIdentity.ChangeAddress0,
		BTCChangePubKeyHex0:  m.state.BTCIdentity.ChangePubKeyHex0,
		SolanaAddress:        m.state.SOLAddress,
		BTCReceiveCount:      int(m.state.BTCReceiveIndex) + 1,
		SolanaAccounts:       solAccts,
	}, nil
}
