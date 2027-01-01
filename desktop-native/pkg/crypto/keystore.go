package crypto

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
)

// Trust Wallet V3 / Web3 Secret Storage JSON structures.
const (
	KeystoreVersion        = 3
	CipherAES256GCM        = "aes-256-gcm"
	CipherAES128GCM        = "aes-128-gcm"
	CipherAES128CTR        = "aes-128-ctr"
	KDFPBKDF2              = "pbkdf2"
	KDFScrypt              = "scrypt"
	DefaultPBKDF2Iter      = 120000
	DefaultScryptN         = 4096
	DefaultScryptR         = 8
	DefaultScryptP         = 6
	DefaultVaultIterations = 120000
)

// KeystoreAccount describes an active account exported in Trust Wallet V3 metadata.
type KeystoreAccount struct {
	Address        string `json:"address"`
	Coin           int    `json:"coin"`
	DerivationPath string `json:"derivationPath"`
	PublicKey      string `json:"publicKey"`
}

// KeystoreCipherParams holds IV/nonce and optional authentication tag metadata.
type KeystoreCipherParams struct {
	IV    string `json:"iv,omitempty"`
	Nonce string `json:"nonce,omitempty"`
	Tag   string `json:"tag,omitempty"`
}

// KeystoreKDFParams supports both PBKDF2-HMAC-SHA256 and Scrypt parameter sets.
type KeystoreKDFParams struct {
	DKLen int    `json:"dklen"`
	Salt  string `json:"salt"`
	// PBKDF2 fields
	C   int    `json:"c,omitempty"`
	PRF string `json:"prf,omitempty"`
	// Scrypt fields
	N int `json:"n,omitempty"`
	R int `json:"r,omitempty"`
	P int `json:"p,omitempty"`
}

// KeystoreCrypto holds the encrypted secret storage section of a V3 keystore.
type KeystoreCrypto struct {
	Cipher       string               `json:"cipher"`
	CipherParams KeystoreCipherParams `json:"cipherparams"`
	CipherText   string               `json:"ciphertext"`
	KDF          string               `json:"kdf"`
	KDFParams    KeystoreKDFParams    `json:"kdfparams"`
	MAC          string               `json:"mac,omitempty"`
}

// WalletBackupMeta carries optional non-secret wallet backup audit metadata.
type WalletBackupMeta struct {
	AppVersion        string `json:"appVersion"`
	CreatedAtUTC      string `json:"createdAtUtc"`
	Network           string `json:"network"`
	MasterFingerprint string `json:"masterFingerprint,omitempty"`
	Mode              string `json:"mode,omitempty"`
}

// TrustWalletKeystoreV3 represents the full JSON structure compatible with Trust Wallet Core & Web3 V3.
type TrustWalletKeystoreV3 struct {
	ActiveAccounts []KeystoreAccount `json:"activeAccounts"`
	Crypto         KeystoreCrypto    `json:"crypto"`
	ID             string            `json:"id"`
	Name           string            `json:"name"`
	Type           string            `json:"type"`
	Version        int               `json:"version"`
	Metadata       *WalletBackupMeta `json:"metadata,omitempty"`
}

// KeystoreOptions controls cipher and KDF selection when exporting a Trust Wallet V3 keystore.
type KeystoreOptions struct {
	WalletName        string
	Cipher            string // "aes-256-gcm" (default) or "aes-128-ctr"
	KDF               string // "pbkdf2" (default) or "scrypt"
	PBKDF2Iterations  int
	ScryptN           int
	ScryptR           int
	ScryptP           int
	BTCAddress        string
	BTCPubKeyHex      string
	SOLAddress        string
	SOLPubKeyHex      string
	MasterFingerprint string
	Mode              string
	AppVersion        string
}

// DecryptedKeystore is returned when a Trust Wallet V3 JSON file is successfully decrypted and verified.
type DecryptedKeystore struct {
	ID       string
	Name     string
	Mnemonic string
	Accounts []KeystoreAccount
	Metadata *WalletBackupMeta
}

// GenerateUUIDv4 generates an RFC 4122 version 4 UUID using crypto/rand.
func GenerateUUIDv4() (string, error) {
	var b [16]byte
	if _, err := rand.Read(b[:]); err != nil {
		return "", err
	}
	b[6] = (b[6] & 0x0f) | 0x40
	b[8] = (b[8] & 0x3f) | 0x80
	return fmt.Sprintf("%08x-%04x-%04x-%04x-%012x", b[0:4], b[4:6], b[6:8], b[8:10], b[10:16]), nil
}

// EncryptTrustWalletV3 encrypts a BIP-39 mnemonic into Trust Wallet V3 JSON format.
// Supports both AES-256-GCM + PBKDF2-HMAC-SHA256 and Trust Wallet Core AES-128-CTR + Scrypt + Keccak-256 MAC.
func EncryptTrustWalletV3(mnemonic, password string, opts KeystoreOptions) (string, error) {
	cleanMnemonic := strings.TrimSpace(mnemonic)
	if cleanMnemonic == "" {
		return "", errors.New("keystore: mnemonic cannot be empty")
	}
	if password == "" {
		return "", errors.New("keystore: password is required")
	}

	cipherName := strings.ToLower(strings.TrimSpace(opts.Cipher))
	if cipherName == "" {
		cipherName = CipherAES256GCM
	}
	if cipherName != CipherAES256GCM && cipherName != CipherAES128CTR && cipherName != CipherAES128GCM {
		return "", fmt.Errorf("keystore: unsupported cipher %q", cipherName)
	}

	kdfName := strings.ToLower(strings.TrimSpace(opts.KDF))
	if kdfName == "" {
		if cipherName == CipherAES128CTR {
			kdfName = KDFScrypt
		} else {
			kdfName = KDFPBKDF2
		}
	}
	if kdfName != KDFPBKDF2 && kdfName != KDFScrypt {
		return "", fmt.Errorf("keystore: unsupported KDF %q", kdfName)
	}

	salt := make([]byte, 32)
	if _, err := rand.Read(salt); err != nil {
		return "", fmt.Errorf("keystore: salt generation failed: %w", err)
	}

	const dkLen = 32
	var derivedKey []byte
	var kdfParams KeystoreKDFParams

	switch kdfName {
	case KDFPBKDF2:
		iter := opts.PBKDF2Iterations
		if iter <= 0 {
			iter = DefaultPBKDF2Iter
		}
		derivedKey = PBKDF2HMACSHA256([]byte(password), salt, iter, dkLen)
		kdfParams = KeystoreKDFParams{
			DKLen: dkLen,
			Salt:  hex.EncodeToString(salt),
			C:     iter,
			PRF:   "hmac-sha256",
		}
	case KDFScrypt:
		n := opts.ScryptN
		if n <= 0 {
			n = DefaultScryptN
		}
		r := opts.ScryptR
		if r <= 0 {
			r = DefaultScryptR
		}
		p := opts.ScryptP
		if p <= 0 {
			p = DefaultScryptP
		}
		var err error
		derivedKey, err = Scrypt([]byte(password), salt, n, r, p, dkLen)
		if err != nil {
			return "", fmt.Errorf("keystore: scrypt failed: %w", err)
		}
		kdfParams = KeystoreKDFParams{
			DKLen: dkLen,
			Salt:  hex.EncodeToString(salt),
			N:     n,
			R:     r,
			P:     p,
		}
	}
	defer ZeroBytes(derivedKey)

	var kc KeystoreCrypto
	kc.Cipher = cipherName
	kc.KDF = kdfName
	kc.KDFParams = kdfParams

	plaintext := []byte(cleanMnemonic)
	switch cipherName {
	case CipherAES256GCM, CipherAES128GCM:
		keyLen := 32
		if cipherName == CipherAES128GCM {
			keyLen = 16
		}
		block, err := aes.NewCipher(derivedKey[:keyLen])
		if err != nil {
			return "", err
		}
		gcm, err := cipher.NewGCM(block)
		if err != nil {
			return "", err
		}
		nonce := make([]byte, gcm.NonceSize())
		if _, err := rand.Read(nonce); err != nil {
			return "", err
		}
		sealed := gcm.Seal(nil, nonce, plaintext, nil)
		tagSize := gcm.Overhead()
		ct := sealed[:len(sealed)-tagSize]
		tag := sealed[len(sealed)-tagSize:]
		kc.CipherParams = KeystoreCipherParams{
			Nonce: hex.EncodeToString(nonce),
			IV:    hex.EncodeToString(nonce),
			Tag:   hex.EncodeToString(tag),
		}
		kc.CipherText = hex.EncodeToString(ct)
		macInput := SHA256(append(append([]byte{}, derivedKey[16:32]...), sealed...))
		kc.MAC = hex.EncodeToString(macInput)

	case CipherAES128CTR:
		encKey := derivedKey[:16]
		macKey := derivedKey[16:32]
		iv := make([]byte, aes.BlockSize)
		if _, err := rand.Read(iv); err != nil {
			return "", err
		}
		block, err := aes.NewCipher(encKey)
		if err != nil {
			return "", err
		}
		ct := make([]byte, len(plaintext))
		cipher.NewCTR(block, iv).XORKeyStream(ct, plaintext)
		mac := Keccak256(macKey, ct)
		kc.CipherParams = KeystoreCipherParams{
			IV: hex.EncodeToString(iv),
		}
		kc.CipherText = hex.EncodeToString(ct)
		kc.MAC = hex.EncodeToString(mac)
	}

	walletName := strings.TrimSpace(opts.WalletName)
	if walletName == "" {
		walletName = "Main_Wallet_1"
	}
	id, err := GenerateUUIDv4()
	if err != nil {
		return "", err
	}

	accounts := make([]KeystoreAccount, 0, 2)
	if addr := strings.TrimSpace(opts.BTCAddress); addr != "" {
		accounts = append(accounts, KeystoreAccount{
			Address:        addr,
			Coin:           0,
			DerivationPath: "m/84'/0'/0'/0/0",
			PublicKey:      strings.TrimSpace(opts.BTCPubKeyHex),
		})
	}
	if addr := strings.TrimSpace(opts.SOLAddress); addr != "" {
		accounts = append(accounts, KeystoreAccount{
			Address:        addr,
			Coin:           501,
			DerivationPath: "m/44'/501'/0'/0'",
			PublicKey:      strings.TrimSpace(opts.SOLPubKeyHex),
		})
	}

	appVer := opts.AppVersion
	if appVer == "" {
		appVer = "1.52.0"
	}
	ks := TrustWalletKeystoreV3{
		ActiveAccounts: accounts,
		Crypto:         kc,
		ID:             id,
		Name:           walletName,
		Type:           "mnemonic",
		Version:        KeystoreVersion,
		Metadata: &WalletBackupMeta{
			AppVersion:        appVer,
			CreatedAtUTC:      time.Now().UTC().Format(time.RFC3339),
			Network:           "mainnet",
			MasterFingerprint: opts.MasterFingerprint,
			Mode:              opts.Mode,
		},
	}

	out, err := json.MarshalIndent(ks, "", "  ")
	if err != nil {
		return "", err
	}
	return string(out), nil
}

// DecryptTrustWalletV3 decrypts and verifies a Trust Wallet V3 JSON keystore (AES-256-GCM / AES-128-GCM / AES-128-CTR).
func DecryptTrustWalletV3(rawJSON, password string) (*DecryptedKeystore, error) {
	if password == "" {
		return nil, errors.New("keystore: password is required")
	}
	var ks TrustWalletKeystoreV3
	if err := json.Unmarshal([]byte(rawJSON), &ks); err != nil {
		return nil, fmt.Errorf("keystore: invalid JSON: %w", err)
	}
	if ks.Version != 0 && ks.Version != KeystoreVersion {
		return nil, fmt.Errorf("keystore: unsupported keystore version %d", ks.Version)
	}
	if ks.Crypto.CipherText == "" || ks.Crypto.KDFParams.Salt == "" {
		return nil, errors.New("keystore: missing ciphertext or kdfparams.salt")
	}

	salt, err := DecodeHexStrict(ks.Crypto.KDFParams.Salt)
	if err != nil {
		return nil, fmt.Errorf("keystore: invalid salt hex: %w", err)
	}
	ciphertext, err := DecodeHexStrict(ks.Crypto.CipherText)
	if err != nil {
		return nil, fmt.Errorf("keystore: invalid ciphertext hex: %w", err)
	}

	dkLen := ks.Crypto.KDFParams.DKLen
	if dkLen <= 0 {
		dkLen = 32
	}
	kdfName := strings.ToLower(strings.TrimSpace(ks.Crypto.KDF))
	if kdfName == "" {
		kdfName = KDFScrypt
	}

	var derivedKey []byte
	switch kdfName {
	case KDFPBKDF2:
		iter := ks.Crypto.KDFParams.C
		if iter <= 0 {
			iter = 262144
		}
		if ks.Crypto.KDFParams.PRF != "" &&
			!strings.EqualFold(ks.Crypto.KDFParams.PRF, "hmac-sha256") &&
			!strings.EqualFold(ks.Crypto.KDFParams.PRF, "hmac-sha512") {
			return nil, fmt.Errorf("keystore: unsupported PBKDF2 PRF %q", ks.Crypto.KDFParams.PRF)
		}
		if strings.EqualFold(ks.Crypto.KDFParams.PRF, "hmac-sha512") {
			derivedKey = PBKDF2HMACSHA512([]byte(password), salt, iter, dkLen)
		} else {
			derivedKey = PBKDF2HMACSHA256([]byte(password), salt, iter, dkLen)
		}
	case KDFScrypt:
		n := ks.Crypto.KDFParams.N
		if n <= 0 {
			n = DefaultScryptN
		}
		r := ks.Crypto.KDFParams.R
		if r <= 0 {
			r = DefaultScryptR
		}
		p := ks.Crypto.KDFParams.P
		if p <= 0 {
			p = DefaultScryptP
		}
		derivedKey, err = Scrypt([]byte(password), salt, n, r, p, dkLen)
		if err != nil {
			return nil, fmt.Errorf("keystore: scrypt key derivation failed: %w", err)
		}
	default:
		return nil, fmt.Errorf("keystore: unsupported KDF %q", ks.Crypto.KDF)
	}
	defer ZeroBytes(derivedKey)

	cipherName := strings.ToLower(strings.TrimSpace(ks.Crypto.Cipher))
	if cipherName == "" {
		cipherName = CipherAES128CTR
	}

	var plainBytes []byte
	switch cipherName {
	case CipherAES256GCM, CipherAES128GCM:
		nonceHex := ks.Crypto.CipherParams.Nonce
		if nonceHex == "" {
			nonceHex = ks.Crypto.CipherParams.IV
		}
		if nonceHex == "" {
			return nil, errors.New("keystore: missing GCM nonce/iv")
		}
		nonce, err := DecodeHexStrict(nonceHex)
		if err != nil {
			return nil, fmt.Errorf("keystore: invalid nonce hex: %w", err)
		}
		combined := append([]byte{}, ciphertext...)
		if ks.Crypto.CipherParams.Tag != "" {
			tag, err := DecodeHexStrict(ks.Crypto.CipherParams.Tag)
			if err != nil {
				return nil, fmt.Errorf("keystore: invalid GCM tag hex: %w", err)
			}
			combined = append(combined, tag...)
		}
		keyLen := 32
		if cipherName == CipherAES128GCM {
			keyLen = 16
		}
		if len(derivedKey) < keyLen {
			return nil, errors.New("keystore: derived key shorter than cipher key length")
		}
		block, err := aes.NewCipher(derivedKey[:keyLen])
		if err != nil {
			return nil, err
		}
		gcm, err := cipher.NewGCM(block)
		if err != nil {
			return nil, err
		}
		plainBytes, err = gcm.Open(nil, nonce, combined, nil)
		if err != nil {
			return nil, errors.New("keystore: wrong password or corrupted AES-GCM keystore")
		}

	case CipherAES128CTR:
		ivHex := ks.Crypto.CipherParams.IV
		if ivHex == "" {
			ivHex = ks.Crypto.CipherParams.Nonce
		}
		if ivHex == "" || ks.Crypto.MAC == "" {
			return nil, errors.New("keystore: missing IV or MAC for aes-128-ctr")
		}
		iv, err := DecodeHexStrict(ivHex)
		if err != nil || len(iv) != aes.BlockSize {
			return nil, errors.New("keystore: invalid AES-CTR IV")
		}
		expectedMAC, err := DecodeHexStrict(ks.Crypto.MAC)
		if err != nil {
			return nil, errors.New("keystore: invalid MAC hex")
		}
		if len(derivedKey) < 32 {
			return nil, errors.New("keystore: derived key must be at least 32 bytes for aes-128-ctr")
		}
		encKey := derivedKey[:16]
		macKey := derivedKey[16:32]

		keccakMAC := Keccak256(macKey, ciphertext)
		shaInput := make([]byte, len(macKey)+len(ciphertext))
		copy(shaInput, macKey)
		copy(shaInput[len(macKey):], ciphertext)
		shaMAC := SHA256(shaInput)

		if !ConstantTimeEqual(keccakMAC, expectedMAC) && !ConstantTimeEqual(shaMAC, expectedMAC) {
			return nil, errors.New("keystore: wrong password or corrupted Trust Wallet file (MAC mismatch)")
		}
		block, err := aes.NewCipher(encKey)
		if err != nil {
			return nil, err
		}
		plainBytes = make([]byte, len(ciphertext))
		cipher.NewCTR(block, iv).XORKeyStream(plainBytes, ciphertext)

	default:
		return nil, fmt.Errorf("keystore: unsupported cipher %q", ks.Crypto.Cipher)
	}
	defer ZeroBytes(plainBytes)

	plainStr := strings.TrimSpace(string(plainBytes))
	if strings.HasPrefix(plainStr, "{") {
		var nested map[string]any
		if json.Unmarshal([]byte(plainStr), &nested) == nil {
			for _, field := range []string{"mnemonic", "seedPhrase", "phrase"} {
				if v, ok := nested[field].(string); ok && strings.TrimSpace(v) != "" {
					plainStr = strings.TrimSpace(v)
					break
				}
			}
		}
	}
	if plainStr == "" {
		return nil, errors.New("keystore: decrypted secret is empty")
	}

	name := ks.Name
	if name == "" {
		name = "Main_Wallet_1"
	}
	id := ks.ID
	if id == "" {
		id, _ = GenerateUUIDv4()
	}
	return &DecryptedKeystore{
		ID:       id,
		Name:     name,
		Mnemonic: plainStr,
		Accounts: ks.ActiveAccounts,
		Metadata: ks.Metadata,
	}, nil
}

// EncryptedVaultBlob matches Android AesVaultCrypto (AES-256-GCM + PBKDF2-HMAC-SHA256).
type EncryptedVaultBlob struct {
	Version       int    `json:"version"`
	Iterations    int    `json:"iterations"`
	SaltB64       string `json:"saltB64"`
	IVB64         string `json:"ivB64"`
	CiphertextB64 string `json:"ciphertextB64"`
}

// EncryptVaultBlob encrypts plaintext under a PIN/passphrase (>= 6 chars) using PBKDF2-HMAC-SHA256 + AES-256-GCM.
func EncryptVaultBlob(plaintext []byte, pin string, iterations int) (*EncryptedVaultBlob, error) {
	if len(pin) < 6 {
		return nil, errors.New("vault: PIN must be at least 6 characters")
	}
	if iterations <= 0 {
		iterations = DefaultVaultIterations
	}
	salt := make([]byte, 16)
	iv := make([]byte, 12)
	if _, err := rand.Read(salt); err != nil {
		return nil, err
	}
	if _, err := rand.Read(iv); err != nil {
		return nil, err
	}

	key := PBKDF2HMACSHA256([]byte(pin), salt, iterations, 32)
	defer ZeroBytes(key)

	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	ct := gcm.Seal(nil, iv, plaintext, nil)
	return &EncryptedVaultBlob{
		Version:       1,
		Iterations:    iterations,
		SaltB64:       base64.StdEncoding.EncodeToString(salt),
		IVB64:         base64.StdEncoding.EncodeToString(iv),
		CiphertextB64: base64.StdEncoding.EncodeToString(ct),
	}, nil
}

// DecryptVaultBlob decrypts an EncryptedVaultBlob using the user's PIN.
func DecryptVaultBlob(blob *EncryptedVaultBlob, pin string) ([]byte, error) {
	if blob == nil {
		return nil, errors.New("vault: encrypted blob is nil")
	}
	if pin == "" {
		return nil, errors.New("vault: PIN is required")
	}
	salt, err := base64.StdEncoding.DecodeString(blob.SaltB64)
	if err != nil {
		return nil, fmt.Errorf("vault: invalid salt base64: %w", err)
	}
	iv, err := base64.StdEncoding.DecodeString(blob.IVB64)
	if err != nil || len(iv) != 12 {
		return nil, errors.New("vault: invalid IV")
	}
	ct, err := base64.StdEncoding.DecodeString(blob.CiphertextB64)
	if err != nil {
		return nil, fmt.Errorf("vault: invalid ciphertext base64: %w", err)
	}
	iter := blob.Iterations
	if iter <= 0 {
		iter = DefaultVaultIterations
	}
	key := PBKDF2HMACSHA256([]byte(pin), salt, iter, 32)
	defer ZeroBytes(key)

	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	pt, err := gcm.Open(nil, iv, ct, nil)
	if err != nil {
		return nil, errors.New("vault: incorrect PIN or corrupted vault data")
	}
	return pt, nil
}

// PasskeyMetadata describes a WebAuthn/FIDO2 Passkey credential bound to a sealed vault envelope.
type PasskeyMetadata struct {
	RPID         string `json:"rpId"`
	CredentialID string `json:"credentialId"`
	UserHandle   string `json:"userHandle"`
	Algorithm    string `json:"algorithm"`
	CreatedAtUTC string `json:"createdAtUtc"`
}

// SealedPasskeyVault stores an AES-256-GCM encrypted vault secret bound to Passkey AAD metadata.
type SealedPasskeyVault struct {
	Version       int             `json:"version"`
	Metadata      PasskeyMetadata `json:"metadata"`
	SaltB64       string          `json:"saltB64"`
	NonceB64      string          `json:"nonceB64"`
	CiphertextB64 string          `json:"ciphertextB64"`
}

// SealVaultWithPasskey seals vault secret bytes using an authenticator-derived PRF/secret and AAD-bound metadata.
func SealVaultWithPasskey(secret, passkeyPRFOutput []byte, meta PasskeyMetadata) (*SealedPasskeyVault, error) {
	if len(secret) == 0 {
		return nil, errors.New("passkey: secret cannot be empty")
	}
	if len(passkeyPRFOutput) < 16 {
		return nil, errors.New("passkey: authenticator PRF output must be at least 16 bytes")
	}
	if strings.TrimSpace(meta.RPID) == "" || strings.TrimSpace(meta.CredentialID) == "" {
		return nil, errors.New("passkey: rpId and credentialId are required")
	}
	if meta.Algorithm == "" {
		meta.Algorithm = "ES256+PRF-AES256GCM"
	}
	if meta.CreatedAtUTC == "" {
		meta.CreatedAtUTC = time.Now().UTC().Format(time.RFC3339)
	}

	salt := make([]byte, 32)
	nonce := make([]byte, 12)
	if _, err := rand.Read(salt); err != nil {
		return nil, err
	}
	if _, err := rand.Read(nonce); err != nil {
		return nil, err
	}

	aad := []byte(fmt.Sprintf("aegis-passkey-v1|%s|%s|%s", meta.RPID, meta.CredentialID, meta.UserHandle))
	kek := derivePasskeyKEK(passkeyPRFOutput, salt, aad)
	defer ZeroBytes(kek)

	block, err := aes.NewCipher(kek)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	ct := gcm.Seal(nil, nonce, secret, aad)
	return &SealedPasskeyVault{
		Version:       1,
		Metadata:      meta,
		SaltB64:       base64.StdEncoding.EncodeToString(salt),
		NonceB64:      base64.StdEncoding.EncodeToString(nonce),
		CiphertextB64: base64.StdEncoding.EncodeToString(ct),
	}, nil
}

// UnsealVaultWithPasskey verifies Passkey AAD metadata and decrypts the sealed vault secret.
func UnsealVaultWithPasskey(sealed *SealedPasskeyVault, passkeyPRFOutput []byte) ([]byte, error) {
	if sealed == nil {
		return nil, errors.New("passkey: sealed vault is nil")
	}
	if len(passkeyPRFOutput) < 16 {
		return nil, errors.New("passkey: invalid authenticator PRF output")
	}
	salt, err := base64.StdEncoding.DecodeString(sealed.SaltB64)
	if err != nil {
		return nil, errors.New("passkey: invalid salt")
	}
	nonce, err := base64.StdEncoding.DecodeString(sealed.NonceB64)
	if err != nil || len(nonce) != 12 {
		return nil, errors.New("passkey: invalid nonce")
	}
	ct, err := base64.StdEncoding.DecodeString(sealed.CiphertextB64)
	if err != nil {
		return nil, errors.New("passkey: invalid ciphertext")
	}
	aad := []byte(fmt.Sprintf("aegis-passkey-v1|%s|%s|%s", sealed.Metadata.RPID, sealed.Metadata.CredentialID, sealed.Metadata.UserHandle))
	kek := derivePasskeyKEK(passkeyPRFOutput, salt, aad)
	defer ZeroBytes(kek)

	block, err := aes.NewCipher(kek)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	pt, err := gcm.Open(nil, nonce, ct, aad)
	if err != nil {
		return nil, errors.New("passkey: authentication failed or sealed vault tampered")
	}
	return pt, nil
}

func derivePasskeyKEK(prfOutput, salt, info []byte) []byte {
	prk := HMACSHA256(salt, prfOutput)
	defer ZeroBytes(prk)
	msg := make([]byte, len(info)+1)
	copy(msg, info)
	msg[len(info)] = 0x01
	return HMACSHA256(prk, msg)
}
