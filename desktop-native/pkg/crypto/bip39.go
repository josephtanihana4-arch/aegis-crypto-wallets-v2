package crypto

import (
	"crypto/rand"
	"crypto/sha256"
	"errors"
	"fmt"
	"strings"
	"sync"
)

// BIP-39 specification constants.
const (
	BIP39WordlistCount = 2048
	BIP39PBKDF2Iter    = 2048
	BIP39SeedLen       = 64
)

var (
	bip39Mu      sync.RWMutex
	bip39Words   []string
	bip39WordIdx map[string]int
)

// LoadBIP39Wordlist initializes the global 2048-word BIP-39 English wordlist from raw text.
func LoadBIP39Wordlist(raw string) error {
	fields := strings.Fields(raw)
	if len(fields) != BIP39WordlistCount {
		return fmt.Errorf("bip39: expected %d words, got %d", BIP39WordlistCount, len(fields))
	}
	idxMap := make(map[string]int, BIP39WordlistCount)
	words := make([]string, BIP39WordlistCount)
	for i, w := range fields {
		clean := strings.ToLower(strings.TrimSpace(w))
		if _, dup := idxMap[clean]; dup {
			return fmt.Errorf("bip39: duplicate word %q in wordlist", clean)
		}
		words[i] = clean
		idxMap[clean] = i
	}
	bip39Mu.Lock()
	bip39Words = words
	bip39WordIdx = idxMap
	bip39Mu.Unlock()
	return nil
}

// IsBIP39Loaded reports whether the 2048-word BIP-39 list is loaded.
func IsBIP39Loaded() bool {
	bip39Mu.RLock()
	defer bip39Mu.RUnlock()
	return len(bip39Words) == BIP39WordlistCount
}

func requireWordlist() ([]string, map[string]int, error) {
	bip39Mu.RLock()
	w, m := bip39Words, bip39WordIdx
	bip39Mu.RUnlock()
	if len(w) != BIP39WordlistCount || len(m) != BIP39WordlistCount {
		return nil, nil, errors.New("bip39: wordlist not loaded; call LoadBIP39Wordlist first")
	}
	return w, m, nil
}

// EntropyBytesForWordCount returns required entropy byte size for 12/15/18/21/24-word mnemonics.
func EntropyBytesForWordCount(wordCount int) (int, error) {
	switch wordCount {
	case 12:
		return 16, nil
	case 15:
		return 20, nil
	case 18:
		return 24, nil
	case 21:
		return 28, nil
	case 24:
		return 32, nil
	default:
		return 0, fmt.Errorf("bip39: invalid word count %d (supported: 12, 15, 18, 21, 24)", wordCount)
	}
}

// GenerateMnemonic creates a cryptographically random BIP-39 mnemonic of 12/15/18/21/24 words.
func GenerateMnemonic(wordCount int) (string, error) {
	entLen, err := EntropyBytesForWordCount(wordCount)
	if err != nil {
		return "", err
	}
	entropy := make([]byte, entLen)
	defer ZeroBytes(entropy)
	if _, err := rand.Read(entropy); err != nil {
		return "", fmt.Errorf("bip39: crypto/rand read failed: %w", err)
	}
	return EntropyToMnemonic(entropy)
}

// EntropyToMnemonic converts 16/20/24/28/32 bytes of raw entropy into a BIP-39 space-separated mnemonic.
func EntropyToMnemonic(entropy []byte) (string, error) {
	words, _, err := requireWordlist()
	if err != nil {
		return "", err
	}
	entBits := len(entropy) * 8
	if entBits != 128 && entBits != 160 && entBits != 192 && entBits != 224 && entBits != 256 {
		return "", fmt.Errorf("bip39: invalid entropy length %d bytes", len(entropy))
	}
	checksumBits := entBits / 32
	totalBits := entBits + checksumBits
	wordCount := totalBits / 11

	hash := sha256.Sum256(entropy)
	bitsArr := make([]byte, 0, totalBits)
	for _, b := range entropy {
		for i := 7; i >= 0; i-- {
			bitsArr = append(bitsArr, (b>>uint(i))&1)
		}
	}
	for i := 0; i < checksumBits; i++ {
		bitsArr = append(bitsArr, (hash[0]>>uint(7-i))&1)
	}

	out := make([]string, wordCount)
	for w := 0; w < wordCount; w++ {
		idx := 0
		for b := 0; b < 11; b++ {
			idx = (idx << 1) | int(bitsArr[w*11+b])
		}
		out[w] = words[idx]
	}
	return strings.Join(out, " "), nil
}

// MnemonicToEntropy validates a BIP-39 mnemonic and recovers its original entropy bytes.
func MnemonicToEntropy(mnemonic string) ([]byte, error) {
	_, idxMap, err := requireWordlist()
	if err != nil {
		return nil, err
	}
	parts := NormalizeMnemonicWords(mnemonic)
	entBytes, err := EntropyBytesForWordCount(len(parts))
	if err != nil {
		return nil, err
	}
	entBits := entBytes * 8
	checksumBits := entBits / 32
	totalBits := entBits + checksumBits

	bitsArr := make([]byte, 0, totalBits)
	for i, w := range parts {
		idx, ok := idxMap[w]
		if !ok {
			return nil, fmt.Errorf("bip39: unknown word %q at position %d", w, i+1)
		}
		for b := 10; b >= 0; b-- {
			bitsArr = append(bitsArr, byte((idx>>uint(b))&1))
		}
	}

	entropy := make([]byte, entBytes)
	for i := 0; i < entBytes; i++ {
		var val byte
		for b := 0; b < 8; b++ {
			val = (val << 1) | bitsArr[i*8+b]
		}
		entropy[i] = val
	}

	hash := sha256.Sum256(entropy)
	for i := 0; i < checksumBits; i++ {
		expected := (hash[0] >> uint(7-i)) & 1
		actual := bitsArr[entBits+i]
		if expected != actual {
			ZeroBytes(entropy)
			return nil, errors.New("bip39: mnemonic checksum verification failed")
		}
	}
	return entropy, nil
}

// ValidateMnemonic checks word membership, length, and SHA-256 checksum validity.
func ValidateMnemonic(mnemonic string) bool {
	ent, err := MnemonicToEntropy(mnemonic)
	if err != nil {
		return false
	}
	ZeroBytes(ent)
	return true
}

// MnemonicToSeed derives the standard 64-byte BIP-39 master seed via PBKDF2-HMAC-SHA512 (2048 iterations).
func MnemonicToSeed(mnemonic, passphrase string) ([]byte, error) {
	if !ValidateMnemonic(mnemonic) {
		return nil, errors.New("bip39: invalid mnemonic phrase")
	}
	normalized := strings.Join(NormalizeMnemonicWords(mnemonic), " ")
	salt := "mnemonic" + passphrase
	return PBKDF2HMACSHA512([]byte(normalized), []byte(salt), BIP39PBKDF2Iter, BIP39SeedLen), nil
}

// NormalizeMnemonicWords lowercases and splits a mnemonic string on whitespace.
func NormalizeMnemonicWords(mnemonic string) []string {
	raw := strings.Fields(strings.ToLower(strings.TrimSpace(mnemonic)))
	return raw
}

// SuggestBIP39Words returns up to limit wordlist entries matching prefix (useful for desktop import UI).
func SuggestBIP39Words(prefix string, limit int) []string {
	words, _, err := requireWordlist()
	if err != nil || limit <= 0 {
		return nil
	}
	p := strings.ToLower(strings.TrimSpace(prefix))
	if p == "" {
		return nil
	}
	var out []string
	for _, w := range words {
		if strings.HasPrefix(w, p) {
			out = append(out, w)
			if len(out) >= limit {
				break
			}
		}
	}
	return out
}
