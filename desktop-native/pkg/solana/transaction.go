package solana

import (
	"bytes"
	"crypto/ed25519"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"fmt"
	"strconv"
	"strings"

	"aegis-wallet-native/pkg/crypto"
)

// Solana Mainnet-Beta standard constants & program addresses.
const (
	SystemProgramID        = "11111111111111111111111111111111"
	MemoProgramID          = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"
	ComputeBudgetProgramID = "ComputeBudget111111111111111111111111111111"

	LamportsPerSOL            int64  = 1_000_000_000
	RentExemptMinimumLamports int64  = 890_880
	BaseNetworkFeeLamports    int64  = 5_000
	SystemTransferIxIndex     uint32 = 2
)

var systemProgramIDBytes = make([]byte, 32)

// DerivedKeypair holds a SLIP-0010 Ed25519 Solana keypair for account index i (m/44'/501'/i'/0').
type DerivedKeypair struct {
	PrivateSeed32 []byte
	PublicKey32   []byte
	AddressBase58 string
	AccountIndex  uint32
	Path          string
}

// Wipe zeroes the private seed bytes in memory.
func (k *DerivedKeypair) Wipe() {
	if k == nil {
		return
	}
	crypto.ZeroBytes(k.PrivateSeed32)
}

// DeriveKeypairFromSeed derives a standard Solana SLIP-0010 keypair (Phantom/Solflare/Ledger path m/44'/501'/i'/0').
func DeriveKeypairFromSeed(seed []byte, accountIndex uint32) (*DerivedKeypair, error) {
	path := fmt.Sprintf("m/44'/501'/%d'/0'", accountIndex)
	slip, err := crypto.Slip10Ed25519DerivePath(seed, path)
	if err != nil {
		return nil, err
	}
	defer slip.Wipe()

	privSeed := make([]byte, 32)
	copy(privSeed, slip.PrivateSeed)
	pub := slip.Ed25519PublicKey()
	return &DerivedKeypair{
		PrivateSeed32: privSeed,
		PublicKey32:   pub,
		AddressBase58: crypto.Base58Encode(pub),
		AccountIndex:  accountIndex,
		Path:          path,
	}, nil
}

// DeriveAddressFromSeed derives only the Base58 Solana public address for accountIndex and wipes private material.
func DeriveAddressFromSeed(seed []byte, accountIndex uint32) (string, error) {
	kp, err := DeriveKeypairFromSeed(seed, accountIndex)
	if err != nil {
		return "", err
	}
	defer kp.Wipe()
	return kp.AddressBase58, nil
}

// IsValidSolanaAddress checks that address is a valid Base58 string decoding to exactly 32 bytes.
func IsValidSolanaAddress(address string) bool {
	clean := strings.TrimSpace(address)
	if len(clean) < 32 || len(clean) > 44 {
		return false
	}
	dec, err := crypto.Base58Decode(clean)
	return err == nil && len(dec) == 32
}

// DecodePublicKey decodes a Base58 Solana public key into 32 raw bytes.
func DecodePublicKey(address string) ([]byte, error) {
	clean := strings.TrimSpace(address)
	dec, err := crypto.Base58Decode(clean)
	if err != nil {
		return nil, fmt.Errorf("solana: invalid Base58 pubkey: %w", err)
	}
	if len(dec) != 32 {
		return nil, fmt.Errorf("solana: expected 32-byte public key, got %d bytes", len(dec))
	}
	return dec, nil
}

// SignBytes signs arbitrary bytes using RFC 8032 Ed25519 from a 32-byte private seed.
func SignBytes(message, privateSeed32 []byte) ([]byte, error) {
	if len(privateSeed32) != ed25519.SeedSize {
		return nil, fmt.Errorf("solana: Ed25519 private seed must be 32 bytes, got %d", len(privateSeed32))
	}
	priv := ed25519.NewKeyFromSeed(privateSeed32)
	defer crypto.ZeroBytes(priv)
	return ed25519.Sign(priv, message), nil
}

// VerifySignature verifies a 64-byte Ed25519 signature against a 32-byte public key.
func VerifySignature(message, sig64, pubKey32 []byte) bool {
	if len(sig64) != ed25519.SignatureSize || len(pubKey32) != ed25519.PublicKeySize {
		return false
	}
	return ed25519.Verify(ed25519.PublicKey(pubKey32), message, sig64)
}

// AccountMeta describes an account reference within a Solana instruction.
type AccountMeta struct {
	Pubkey     string
	IsSigner   bool
	IsWritable bool
}

// Instruction represents an uncompiled Solana program instruction.
type Instruction struct {
	ProgramID string
	Accounts  []AccountMeta
	Data      []byte
}

// TransferSpec specifies a single SystemProgram.Transfer instruction.
type TransferSpec struct {
	FromAddress string `json:"fromAddress"`
	ToAddress   string `json:"toAddress"`
	Lamports    uint64 `json:"lamports"`
	Label       string `json:"label,omitempty"`
}

// CompiledInstruction is a binary Solana Legacy Message instruction referencing account key indices.
type CompiledInstruction struct {
	ProgramIDIndex uint8
	AccountIndices []uint8
	Data           []byte
}

// Message represents a Solana Legacy transaction message.
type Message struct {
	NumRequiredSignatures       uint8
	NumReadonlySignedAccounts   uint8
	NumReadonlyUnsignedAccounts uint8
	AccountKeys                 [][]byte
	RecentBlockhash             []byte
	Instructions                []CompiledInstruction
}

// InspectedTransfer describes a SystemProgram transfer decoded offline from raw message bytes.
type InspectedTransfer struct {
	FromAddress string `json:"fromAddress"`
	ToAddress   string `json:"toAddress"`
	Lamports    uint64 `json:"lamports"`
}

// Inspection summarizes Cold Vault offline decoding of a binary Solana message.
type Inspection struct {
	FeePayerAddress               string              `json:"feePayerAddress"`
	RecentBlockhashBase58         string              `json:"recentBlockhashBase58"`
	Transfers                     []InspectedTransfer `json:"transfers"`
	Memos                         []string            `json:"memos,omitempty"`
	HasUnknownProgramInstructions bool                `json:"hasUnknownProgramInstructions"`
	TotalOutflowLamports          uint64              `json:"totalOutflowLamports"`
	EstimatedNetworkFeeLamports   int64               `json:"estimatedNetworkFeeLamports"`
	FeePayerMatchesVault          bool                `json:"feePayerMatchesVault"`
	MatchedAccountIndex           *uint32             `json:"matchedAccountIndex,omitempty"`
}

// SignedTx contains a signed Solana wire transaction ready for JSON-RPC sendTransaction.
type SignedTx struct {
	SignatureBase58 string `json:"signatureBase58"`
	WireBase64      string `json:"wireBase64"`
	WireBytes       []byte `json:"-"`
}

// SystemTransferInstruction builds a SystemProgram::Transfer instruction (index=2, u64 lamports LE).
func SystemTransferInstruction(from, to string, lamports uint64) (Instruction, error) {
	if lamports == 0 {
		return Instruction{}, errors.New("solana: transfer lamports must be > 0")
	}
	if !IsValidSolanaAddress(from) || !IsValidSolanaAddress(to) {
		return Instruction{}, errors.New("solana: invalid from or to address")
	}
	data := make([]byte, 12)
	binary.LittleEndian.PutUint32(data[0:4], SystemTransferIxIndex)
	binary.LittleEndian.PutUint64(data[4:12], lamports)
	return Instruction{
		ProgramID: SystemProgramID,
		Accounts: []AccountMeta{
			{Pubkey: strings.TrimSpace(from), IsSigner: true, IsWritable: true},
			{Pubkey: strings.TrimSpace(to), IsSigner: false, IsWritable: true},
		},
		Data: data,
	}, nil
}

// MemoInstruction builds an SPL Memo v2 instruction containing UTF-8 text.
func MemoInstruction(memo, signer string) (Instruction, error) {
	clean := strings.TrimSpace(memo)
	if clean == "" {
		return Instruction{}, errors.New("solana: memo cannot be empty")
	}
	if len(clean) > 566 {
		return Instruction{}, errors.New("solana: memo exceeds 566-byte safe transaction budget")
	}
	var accts []AccountMeta
	if s := strings.TrimSpace(signer); s != "" {
		if !IsValidSolanaAddress(s) {
			return Instruction{}, errors.New("solana: invalid memo signer address")
		}
		accts = append(accts, AccountMeta{Pubkey: s, IsSigner: true, IsWritable: false})
	}
	return Instruction{
		ProgramID: MemoProgramID,
		Accounts:  accts,
		Data:      []byte(clean),
	}, nil
}

// ComputeUnitLimitInstruction builds a ComputeBudget::SetComputeUnitLimit instruction (discriminator=2).
func ComputeUnitLimitInstruction(units uint32) Instruction {
	data := make([]byte, 5)
	data[0] = 2
	binary.LittleEndian.PutUint32(data[1:5], units)
	return Instruction{ProgramID: ComputeBudgetProgramID, Data: data}
}

// ComputeUnitPriceInstruction builds a ComputeBudget::SetComputeUnitPrice instruction (discriminator=3).
func ComputeUnitPriceInstruction(microLamports uint64) Instruction {
	data := make([]byte, 9)
	data[0] = 3
	binary.LittleEndian.PutUint64(data[1:9], microLamports)
	return Instruction{ProgramID: ComputeBudgetProgramID, Data: data}
}

// BuildMessage compiles instructions into a canonical binary Solana Legacy Message.
func BuildMessage(feePayerAddress, recentBlockhashBase58 string, instructions []Instruction) ([]byte, error) {
	if len(instructions) == 0 {
		return nil, errors.New("solana: at least one instruction is required")
	}
	feePayer := strings.TrimSpace(feePayerAddress)
	feePayerBytes, err := DecodePublicKey(feePayer)
	if err != nil {
		return nil, fmt.Errorf("solana: invalid fee payer: %w", err)
	}
	blockhashBytes, err := crypto.Base58Decode(strings.TrimSpace(recentBlockhashBase58))
	if err != nil || len(blockhashBytes) != 32 {
		return nil, errors.New("solana: recentBlockhash must be a valid 32-byte Base58 hash")
	}

	type acctEntry struct {
		addr       string
		keyBytes   []byte
		isSigner   bool
		isWritable bool
	}
	var insertionOrder []string
	metaMap := make(map[string]*acctEntry)

	upsert := func(addr string, signer, writable bool) error {
		clean := strings.TrimSpace(addr)
		if existing, ok := metaMap[clean]; ok {
			existing.isSigner = existing.isSigner || signer
			existing.isWritable = existing.isWritable || writable
			return nil
		}
		var kb []byte
		if clean == feePayer {
			kb = feePayerBytes
		} else {
			var err error
			kb, err = DecodePublicKey(clean)
			if err != nil {
				return err
			}
		}
		metaMap[clean] = &acctEntry{addr: clean, keyBytes: kb, isSigner: signer, isWritable: writable}
		insertionOrder = append(insertionOrder, clean)
		return nil
	}

	// Fee payer is ALWAYS first writable signer.
	_ = upsert(feePayer, true, true)
	for _, ix := range instructions {
		for _, am := range ix.Accounts {
			if err := upsert(am.Pubkey, am.IsSigner, am.IsWritable); err != nil {
				return nil, err
			}
		}
		if err := upsert(ix.ProgramID, false, false); err != nil {
			return nil, err
		}
	}

	// Strict Solana canonical ordering:
	// 1. Writable signers (fee payer first)
	// 2. Readonly signers
	// 3. Writable non-signers
	// 4. Readonly non-signers
	var writableSigners, readonlySigners, writableNonSigners, readonlyNonSigners []*acctEntry
	for _, addr := range insertionOrder {
		e := metaMap[addr]
		switch {
		case e.isSigner && e.isWritable:
			writableSigners = append(writableSigners, e)
		case e.isSigner && !e.isWritable:
			readonlySigners = append(readonlySigners, e)
		case !e.isSigner && e.isWritable:
			writableNonSigners = append(writableNonSigners, e)
		default:
			readonlyNonSigners = append(readonlyNonSigners, e)
		}
	}
	ordered := make([]*acctEntry, 0, len(insertionOrder))
	ordered = append(ordered, writableSigners...)
	ordered = append(ordered, readonlySigners...)
	ordered = append(ordered, writableNonSigners...)
	ordered = append(ordered, readonlyNonSigners...)

	indexByAddr := make(map[string]uint8, len(ordered))
	accountKeys := make([][]byte, len(ordered))
	for i, e := range ordered {
		indexByAddr[e.addr] = uint8(i)
		accountKeys[i] = e.keyBytes
	}

	compiled := make([]CompiledInstruction, len(instructions))
	for i, ix := range instructions {
		accIdxs := make([]uint8, len(ix.Accounts))
		for j, am := range ix.Accounts {
			accIdxs[j] = indexByAddr[strings.TrimSpace(am.Pubkey)]
		}
		compiled[i] = CompiledInstruction{
			ProgramIDIndex: indexByAddr[strings.TrimSpace(ix.ProgramID)],
			AccountIndices: accIdxs,
			Data:           append([]byte(nil), ix.Data...),
		}
	}

	msg := &Message{
		NumRequiredSignatures:       uint8(len(writableSigners) + len(readonlySigners)),
		NumReadonlySignedAccounts:   uint8(len(readonlySigners)),
		NumReadonlyUnsignedAccounts: uint8(len(readonlyNonSigners)),
		AccountKeys:                 accountKeys,
		RecentBlockhash:             blockhashBytes,
		Instructions:                compiled,
	}
	return SerializeMessage(msg)
}

// BuildTransferMessage builds an atomic Solana transaction message with one or more transfers and optional memo.
func BuildTransferMessage(feePayerAddress, recentBlockhashBase58 string, transfers []TransferSpec, memo string) ([]byte, error) {
	if len(transfers) == 0 {
		return nil, errors.New("solana: at least one transfer is required")
	}
	feePayer := strings.TrimSpace(feePayerAddress)
	ixs := make([]Instruction, 0, len(transfers)+1)
	for _, t := range transfers {
		if strings.TrimSpace(t.FromAddress) != feePayer {
			return nil, errors.New("solana: all transfers in single-signer tx must debit the fee payer")
		}
		ix, err := SystemTransferInstruction(t.FromAddress, t.ToAddress, t.Lamports)
		if err != nil {
			return nil, err
		}
		ixs = append(ixs, ix)
	}
	if strings.TrimSpace(memo) != "" {
		memoIx, err := MemoInstruction(memo, feePayer)
		if err != nil {
			return nil, err
		}
		ixs = append(ixs, memoIx)
	}
	return BuildMessage(feePayer, recentBlockhashBase58, ixs)
}

// SerializeMessage encodes a Solana Legacy Message into wire bytes.
func SerializeMessage(msg *Message) ([]byte, error) {
	if msg == nil {
		return nil, errors.New("solana: nil message")
	}
	if len(msg.RecentBlockhash) != 32 {
		return nil, errors.New("solana: blockhash must be 32 bytes")
	}
	var out bytes.Buffer
	out.WriteByte(msg.NumRequiredSignatures)
	out.WriteByte(msg.NumReadonlySignedAccounts)
	out.WriteByte(msg.NumReadonlyUnsignedAccounts)

	if err := WriteShortVec(&out, len(msg.AccountKeys)); err != nil {
		return nil, err
	}
	for _, k := range msg.AccountKeys {
		if len(k) != 32 {
			return nil, errors.New("solana: account key must be 32 bytes")
		}
		out.Write(k)
	}
	out.Write(msg.RecentBlockhash)

	if err := WriteShortVec(&out, len(msg.Instructions)); err != nil {
		return nil, err
	}
	for _, ix := range msg.Instructions {
		out.WriteByte(ix.ProgramIDIndex)
		if err := WriteShortVec(&out, len(ix.AccountIndices)); err != nil {
			return nil, err
		}
		out.Write(ix.AccountIndices)
		if err := WriteShortVec(&out, len(ix.Data)); err != nil {
			return nil, err
		}
		out.Write(ix.Data)
	}
	return out.Bytes(), nil
}

// ParseMessage decodes raw binary bytes into a Solana Legacy Message.
func ParseMessage(raw []byte) (*Message, error) {
	if len(raw) < 38 {
		return nil, errors.New("solana: message too short")
	}
	pos := 0
	numReq := raw[pos]
	numRoSigned := raw[pos+1]
	numRoUnsigned := raw[pos+2]
	pos += 3

	numAccts, next, err := ReadShortVec(raw, pos)
	if err != nil {
		return nil, err
	}
	pos = next
	keys := make([][]byte, numAccts)
	for i := 0; i < numAccts; i++ {
		if pos+32 > len(raw) {
			return nil, errors.New("solana: truncated account keys")
		}
		k := make([]byte, 32)
		copy(k, raw[pos:pos+32])
		keys[i] = k
		pos += 32
	}

	if pos+32 > len(raw) {
		return nil, errors.New("solana: truncated recent blockhash")
	}
	bh := make([]byte, 32)
	copy(bh, raw[pos:pos+32])
	pos += 32

	numIx, next, err := ReadShortVec(raw, pos)
	if err != nil {
		return nil, err
	}
	pos = next
	ixs := make([]CompiledInstruction, numIx)
	for i := 0; i < numIx; i++ {
		if pos >= len(raw) {
			return nil, errors.New("solana: truncated instruction program index")
		}
		progIdx := raw[pos]
		pos++
		accCount, n2, err := ReadShortVec(raw, pos)
		if err != nil {
			return nil, err
		}
		pos = n2
		if pos+accCount > len(raw) {
			return nil, errors.New("solana: truncated instruction account indices")
		}
		accIdxs := make([]uint8, accCount)
		copy(accIdxs, raw[pos:pos+accCount])
		pos += accCount

		dataLen, n3, err := ReadShortVec(raw, pos)
		if err != nil {
			return nil, err
		}
		pos = n3
		if pos+dataLen > len(raw) {
			return nil, errors.New("solana: truncated instruction data")
		}
		data := make([]byte, dataLen)
		copy(data, raw[pos:pos+dataLen])
		pos += dataLen
		ixs[i] = CompiledInstruction{
			ProgramIDIndex: progIdx,
			AccountIndices: accIdxs,
			Data:           data,
		}
	}
	if pos != len(raw) {
		return nil, fmt.Errorf("solana: trailing %d bytes after message", len(raw)-pos)
	}
	return &Message{
		NumRequiredSignatures:       numReq,
		NumReadonlySignedAccounts:   numRoSigned,
		NumReadonlyUnsignedAccounts: numRoUnsigned,
		AccountKeys:                 keys,
		RecentBlockhash:             bh,
		Instructions:                ixs,
	}, nil
}

// InspectMessageForColdVault decodes raw binary message bytes directly without trusting external labels.
func InspectMessageForColdVault(messageBytes []byte, vaultAccountsByIndex map[uint32]string) (*Inspection, error) {
	msg, err := ParseMessage(messageBytes)
	if err != nil {
		return nil, err
	}
	if len(msg.AccountKeys) == 0 {
		return nil, errors.New("solana: message has no account keys")
	}
	memoProgBytes, _ := DecodePublicKey(MemoProgramID)
	feePayer := crypto.Base58Encode(msg.AccountKeys[0])
	blockhash := crypto.Base58Encode(msg.RecentBlockhash)

	var transfers []InspectedTransfer
	var memos []string
	hasUnknown := false
	var totalOut uint64

	for _, ix := range msg.Instructions {
		if int(ix.ProgramIDIndex) >= len(msg.AccountKeys) {
			hasUnknown = true
			continue
		}
		progKey := msg.AccountKeys[ix.ProgramIDIndex]
		if bytes.Equal(progKey, systemProgramIDBytes) &&
			len(ix.AccountIndices) == 2 &&
			len(ix.Data) == 12 &&
			binary.LittleEndian.Uint32(ix.Data[0:4]) == SystemTransferIxIndex {
			fromIdx := int(ix.AccountIndices[0])
			toIdx := int(ix.AccountIndices[1])
			if fromIdx >= len(msg.AccountKeys) || toIdx >= len(msg.AccountKeys) {
				hasUnknown = true
				continue
			}
			fromAddr := crypto.Base58Encode(msg.AccountKeys[fromIdx])
			toAddr := crypto.Base58Encode(msg.AccountKeys[toIdx])
			lamports := binary.LittleEndian.Uint64(ix.Data[4:12])
			transfers = append(transfers, InspectedTransfer{
				FromAddress: fromAddr,
				ToAddress:   toAddr,
				Lamports:    lamports,
			})
			if fromAddr == feePayer {
				totalOut += lamports
			}
		} else if bytes.Equal(progKey, memoProgBytes) {
			memos = append(memos, string(ix.Data))
		} else {
			hasUnknown = true
		}
	}

	var matchedIdx *uint32
	for idx, addr := range vaultAccountsByIndex {
		if addr == feePayer {
			v := idx
			matchedIdx = &v
			break
		}
	}

	return &Inspection{
		FeePayerAddress:               feePayer,
		RecentBlockhashBase58:         blockhash,
		Transfers:                     transfers,
		Memos:                         memos,
		HasUnknownProgramInstructions: hasUnknown,
		TotalOutflowLamports:          totalOut,
		EstimatedNetworkFeeLamports:   int64(msg.NumRequiredSignatures) * BaseNetworkFeeLamports,
		FeePayerMatchesVault:          matchedIdx != nil,
		MatchedAccountIndex:           matchedIdx,
	}, nil
}

// SignMessageToWireTx signs a serialized Solana Legacy Message with SLIP-0010 accountIndex and returns broadcast-ready wire bytes.
func SignMessageToWireTx(messageBytes, seed []byte, accountIndex uint32) (*SignedTx, error) {
	msg, err := ParseMessage(messageBytes)
	if err != nil {
		return nil, err
	}
	if msg.NumRequiredSignatures != 1 {
		return nil, fmt.Errorf("solana: only single-signer transactions supported, got %d", msg.NumRequiredSignatures)
	}
	kp, err := DeriveKeypairFromSeed(seed, accountIndex)
	if err != nil {
		return nil, err
	}
	defer kp.Wipe()

	if !bytes.Equal(msg.AccountKeys[0], kp.PublicKey32) {
		return nil, fmt.Errorf("solana: message fee payer does not match derived account #%d (%s)", accountIndex, kp.AddressBase58)
	}
	sig, err := SignBytes(messageBytes, kp.PrivateSeed32)
	if err != nil {
		return nil, err
	}
	if !VerifySignature(messageBytes, sig, kp.PublicKey32) {
		return nil, errors.New("solana: Ed25519 signature self-verification failed")
	}
	wire, err := AssembleSignedWireTx([][]byte{sig}, messageBytes)
	if err != nil {
		return nil, err
	}
	return &SignedTx{
		SignatureBase58: crypto.Base58Encode(sig),
		WireBase64:      base64.StdEncoding.EncodeToString(wire),
		WireBytes:       wire,
	}, nil
}

// SignMessageAutoMatchAccount scans SLIP-0010 account indices to locate the matching fee payer key and signs.
func SignMessageAutoMatchAccount(messageBytes, seed []byte, preferredIndex *uint32, maxAccountScan uint32) (*SignedTx, error) {
	msg, err := ParseMessage(messageBytes)
	if err != nil {
		return nil, err
	}
	if msg.NumRequiredSignatures != 1 || len(msg.AccountKeys) == 0 {
		return nil, errors.New("solana: only single-signer transactions are supported")
	}
	if maxAccountScan == 0 {
		maxAccountScan = 25
	}
	target := msg.AccountKeys[0]
	if preferredIndex != nil {
		kp, err := DeriveKeypairFromSeed(seed, *preferredIndex)
		if err == nil {
			matches := bytes.Equal(kp.PublicKey32, target)
			kp.Wipe()
			if matches {
				return SignMessageToWireTx(messageBytes, seed, *preferredIndex)
			}
		}
	}
	for idx := uint32(0); idx < maxAccountScan; idx++ {
		kp, err := DeriveKeypairFromSeed(seed, idx)
		if err != nil {
			return nil, err
		}
		matches := bytes.Equal(kp.PublicKey32, target)
		kp.Wipe()
		if matches {
			return SignMessageToWireTx(messageBytes, seed, idx)
		}
	}
	return nil, fmt.Errorf("solana: fee payer %s not found in derived accounts 0..%d", crypto.Base58Encode(target), maxAccountScan-1)
}

// AssembleSignedWireTx prepends compact-u16 signature count + 64-byte Ed25519 signatures before messageBytes.
func AssembleSignedWireTx(signatures [][]byte, messageBytes []byte) ([]byte, error) {
	var out bytes.Buffer
	if err := WriteShortVec(&out, len(signatures)); err != nil {
		return nil, err
	}
	for _, s := range signatures {
		if len(s) != ed25519.SignatureSize {
			return nil, fmt.Errorf("solana: signature must be 64 bytes, got %d", len(s))
		}
		out.Write(s)
	}
	out.Write(messageBytes)
	return out.Bytes(), nil
}

// VerifySignedWireTx parses and cryptographically verifies every Ed25519 signature in a wire transaction.
func VerifySignedWireTx(wireBytes []byte) (string, *Message, error) {
	sigCount, pos, err := ReadShortVec(wireBytes, 0)
	if err != nil {
		return "", nil, err
	}
	if sigCount < 1 {
		return "", nil, errors.New("solana: signed tx must contain at least 1 signature")
	}
	sigs := make([][]byte, sigCount)
	for i := 0; i < sigCount; i++ {
		if pos+64 > len(wireBytes) {
			return "", nil, errors.New("solana: truncated signature bytes")
		}
		sigs[i] = wireBytes[pos : pos+64]
		pos += 64
	}
	msgBytes := wireBytes[pos:]
	msg, err := ParseMessage(msgBytes)
	if err != nil {
		return "", nil, err
	}
	if len(sigs) != int(msg.NumRequiredSignatures) {
		return "", nil, fmt.Errorf("solana: signature count %d != required %d", len(sigs), msg.NumRequiredSignatures)
	}
	for i, sig := range sigs {
		if i >= len(msg.AccountKeys) || !VerifySignature(msgBytes, sig, msg.AccountKeys[i]) {
			return "", nil, fmt.Errorf("solana: invalid Ed25519 signature at index %d", i)
		}
	}
	return crypto.Base58Encode(sigs[0]), msg, nil
}

// WriteShortVec encodes a uint16 length in Solana compact-u16 wire format.
func WriteShortVec(out *bytes.Buffer, value int) error {
	if value < 0 || value > 65535 {
		return fmt.Errorf("solana: shortvec out of u16 range: %d", value)
	}
	rem := value
	for {
		elem := byte(rem & 0x7f)
		rem >>= 7
		if rem == 0 {
			out.WriteByte(elem)
			return nil
		}
		out.WriteByte(elem | 0x80)
	}
}

// ReadShortVec decodes a Solana compact-u16 integer starting at startOffset.
func ReadShortVec(data []byte, startOffset int) (int, int, error) {
	val := 0
	shift := uint(0)
	offset := startOffset
	for {
		if offset >= len(data) {
			return 0, offset, errors.New("solana: unexpected EOF reading shortvec")
		}
		b := data[offset]
		offset++
		val |= int(b&0x7f) << shift
		if b&0x80 == 0 {
			break
		}
		shift += 7
		if shift > 14 {
			return 0, offset, errors.New("solana: shortvec exceeds 3 bytes")
		}
	}
	if val > 65535 {
		return 0, offset, errors.New("solana: shortvec value exceeds u16 max")
	}
	return val, offset, nil
}

// FormatLamportsToSOL formats integer lamports into an exact human-readable SOL string (e.g. "1.250000000").
func FormatLamportsToSOL(lamports int64) string {
	neg := lamports < 0
	abs := lamports
	if neg {
		abs = -abs
	}
	whole := abs / LamportsPerSOL
	frac := abs % LamportsPerSOL
	prefix := ""
	if neg {
		prefix = "-"
	}
	return fmt.Sprintf("%s%d.%09d", prefix, whole, frac)
}

// ParseSOLToLamports parses a decimal SOL string into exact integer lamports without float precision loss.
func ParseSOLToLamports(solStr string) (int64, error) {
	clean := strings.TrimSpace(solStr)
	if clean == "" {
		return 0, errors.New("solana: empty SOL amount")
	}
	if strings.HasPrefix(clean, "-") {
		return 0, errors.New("solana: SOL amount cannot be negative")
	}
	parts := strings.Split(clean, ".")
	if len(parts) > 2 {
		return 0, fmt.Errorf("solana: invalid SOL amount %q", solStr)
	}
	wholeStr := parts[0]
	if wholeStr == "" {
		wholeStr = "0"
	}
	whole, err := strconv.ParseInt(wholeStr, 10, 64)
	if err != nil || whole < 0 {
		return 0, fmt.Errorf("solana: invalid SOL whole part %q", solStr)
	}
	var frac int64
	if len(parts) == 2 && parts[1] != "" {
		fStr := parts[1]
		if len(fStr) > 9 {
			return 0, errors.New("solana: SOL precision exceeds 9 decimal places (1 lamport)")
		}
		fStr = fStr + strings.Repeat("0", 9-len(fStr))
		frac, err = strconv.ParseInt(fStr, 10, 64)
		if err != nil || frac < 0 {
			return 0, fmt.Errorf("solana: invalid SOL fractional part %q", solStr)
		}
	}
	return whole*LamportsPerSOL + frac, nil
}
