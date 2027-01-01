package bitcoin

import (
	"bytes"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"math"
	"sort"
	"strings"

	"aegis-wallet-native/pkg/crypto"
)

// Bitcoin transaction signing & fee policy constants.
const (
	BIP84AccountPath    = "m/84'/0'/0'"
	SighashAll          = uint32(0x01)
	SighashNone         = uint32(0x02)
	SighashSingle       = uint32(0x03)
	SighashAnyoneCanPay = uint32(0x80)
	DefaultRBFSequence  = uint32(0xFFFFFFFD)
	AppServiceFeeUSD    = 0.0001
	SatsPerBTC          = int64(100_000_000)
	P2WPKHInputVBytes   = 68
	TxBaseOverheadVB    = 10.5
)

// UTXO represents a spendable Bitcoin unspent transaction output.
type UTXO struct {
	TxID            string `json:"txid"`
	Vout            uint32 `json:"vout"`
	ValueSats       int64  `json:"valueSats"`
	Confirmed       bool   `json:"confirmed"`
	DerivationChain uint32 `json:"derivationChain"` // 0 = external receive, 1 = internal change
	DerivationIndex uint32 `json:"derivationIndex"`
	Address         string `json:"address"`
}

// RecommendedFees holds live mempool fee rates in sat/vB.
type RecommendedFees struct {
	FastestFee  int64 `json:"fastestFee"`
	HalfHourFee int64 `json:"halfHourFee"`
	HourFee     int64 `json:"hourFee"`
	EconomyFee  int64 `json:"economyFee"`
	MinimumFee  int64 `json:"minimumFee"`
}

// FeeTier identifies user-selectable Bitcoin fee priority tiers.
type FeeTier string

const (
	FeeTierSlow   FeeTier = "SLOW"
	FeeTierNormal FeeTier = "NORMAL"
	FeeTierFast   FeeTier = "FAST"
	FeeTierCustom FeeTier = "CUSTOM"
)

// SelectFeeRate resolves a FeeTier + optional custom sat/vB rate against live RecommendedFees.
func SelectFeeRate(tier FeeTier, fees RecommendedFees, customSatPerVB int64) int64 {
	clamp := func(v int64) int64 {
		if v < 1 {
			return 1
		}
		return v
	}
	switch FeeTier(strings.ToUpper(string(tier))) {
	case FeeTierSlow:
		if fees.EconomyFee > 0 {
			return clamp(fees.EconomyFee)
		}
		return clamp(fees.HourFee)
	case FeeTierFast:
		return clamp(fees.FastestFee)
	case FeeTierCustom:
		return clamp(customSatPerVB)
	default:
		if fees.HalfHourFee > 0 {
			return clamp(fees.HalfHourFee)
		}
		return clamp(fees.FastestFee)
	}
}

// TxInput describes a transaction input and optional witness/BIP-32 signing metadata.
type TxInput struct {
	TxIDHex           string
	Vout              uint32
	Sequence          uint32
	ValueSats         int64
	ScriptSig         []byte
	ScriptPubKey      []byte
	CompressedPubKey  []byte
	MasterFingerprint []byte
	DerivationPath    []uint32
}

// TxOutput describes a transaction output and optional change-ownership BIP-32 metadata.
type TxOutput struct {
	ValueSats               int64
	ScriptPubKey            []byte
	Label                   string
	ChangePubKey            []byte
	ChangeMasterFingerprint []byte
	ChangeDerivationPath    []uint32
}

// UnsignedTx is an unsigned Bitcoin transaction container.
type UnsignedTx struct {
	Version  int32
	Inputs   []TxInput
	Outputs  []TxOutput
	LockTime uint32
}

// SignedTx represents a finalized, broadcast-ready Bitcoin SegWit transaction.
type SignedTx struct {
	TxID    string `json:"txid"`
	RawHex  string `json:"rawHex"`
	VSize   int    `json:"vsize"`
	Weight  int    `json:"weight"`
	FeeSats int64  `json:"feeSats"`
}

// ParsedRawTx represents a decoded raw Bitcoin wire transaction (legacy or SegWit).
type ParsedRawTx struct {
	Version   int32
	IsSegWit  bool
	Inputs    []TxInput
	Outputs   []TxOutput
	Witnesses [][][]byte
	LockTime  uint32
	TxID      string
	WTxID     string
	Weight    int
	VSize     int
}

// AccountIdentity contains public BIP-84 account metadata safe for watch-only Hot Wallet pairing.
type AccountIdentity struct {
	MasterFingerprintHex string `json:"masterFingerprintHex"`
	AccountZpub          string `json:"accountZpub"`
	ReceiveAddress0      string `json:"receiveAddress0"`
	ReceivePubKeyHex0    string `json:"receivePubKeyHex0"`
	ChangeAddress0       string `json:"changeAddress0"`
	ChangePubKeyHex0     string `json:"changePubKeyHex0"`
}

// ServiceFeeQuote captures the transparent $0.0001 USD app service fee evaluation.
type ServiceFeeQuote struct {
	TargetUSD       float64 `json:"targetUsd"`
	BTCUSDPrice     float64 `json:"btcUsdPrice"`
	TheoreticalSats int64   `json:"theoreticalSats"`
	OnChainSats     int64   `json:"onChainSats"`
	AppliedOnChain  bool    `json:"appliedOnChain"`
	TreasuryAddress string  `json:"treasuryAddress,omitempty"`
	Explanation     string  `json:"explanation"`
}

// BuiltPlan summarizes a constructed unsigned transaction, coin selection strategy, and fee breakdown.
type BuiltPlan struct {
	UnsignedTx          *UnsignedTx     `json:"-"`
	SelectionStrategy   string          `json:"selectionStrategy"`
	EstimatedVBytes     int             `json:"estimatedVBytes"`
	MinerFeeSats        int64           `json:"minerFeeSats"`
	FeeRateSatPerVByte  int64           `json:"feeRateSatPerVByte"`
	RecipientAmountSats int64           `json:"recipientAmountSats"`
	ChangeAmountSats    int64           `json:"changeAmountSats"`
	ServiceFee          ServiceFeeQuote `json:"serviceFee"`
}

// MessageProof is an offline Bitcoin personal message proof-of-ownership signature.
type MessageProof struct {
	Address         string `json:"address"`
	DerivationPath  string `json:"derivationPath"`
	PublicKeyHex    string `json:"publicKeyHex"`
	SignatureDERHex string `json:"signatureDerHex"`
	MessageHashHex  string `json:"messageHashHex"`
}

// DeriveAccountIdentity derives BIP-84 Mainnet account zpub, master fingerprint, receive #0, and change #0.
func DeriveAccountIdentity(seed []byte) (*AccountIdentity, error) {
	master, err := crypto.MasterKeyFromSeed(seed)
	if err != nil {
		return nil, err
	}
	masterFP, err := master.Fingerprint()
	master.Wipe()
	if err != nil {
		return nil, err
	}

	account, err := crypto.DerivePath(seed, BIP84AccountPath)
	if err != nil {
		return nil, err
	}
	defer account.Wipe()

	extPub, err := account.ToExtendedPublicKey(crypto.VersionMainnetZpub)
	if err != nil {
		return nil, err
	}
	zpub, err := extPub.Serialize(crypto.VersionMainnetZpub)
	if err != nil {
		return nil, err
	}

	extChain, err := account.DeriveChildPrivate(0)
	if err != nil {
		return nil, err
	}
	defer extChain.Wipe()
	recv0, err := extChain.DeriveChildPrivate(0)
	if err != nil {
		return nil, err
	}
	defer recv0.Wipe()
	recvPub, err := recv0.PublicKeyCompressed()
	if err != nil {
		return nil, err
	}
	recvAddr, err := P2WPKHFromCompressedPubKey(recvPub, NetworkMainnet)
	if err != nil {
		return nil, err
	}

	intChain, err := account.DeriveChildPrivate(1)
	if err != nil {
		return nil, err
	}
	defer intChain.Wipe()
	chg0, err := intChain.DeriveChildPrivate(0)
	if err != nil {
		return nil, err
	}
	defer chg0.Wipe()
	chgPub, err := chg0.PublicKeyCompressed()
	if err != nil {
		return nil, err
	}
	chgAddr, err := P2WPKHFromCompressedPubKey(chgPub, NetworkMainnet)
	if err != nil {
		return nil, err
	}

	return &AccountIdentity{
		MasterFingerprintHex: hex.EncodeToString(masterFP[:]),
		AccountZpub:          zpub,
		ReceiveAddress0:      recvAddr,
		ReceivePubKeyHex0:    hex.EncodeToString(recvPub),
		ChangeAddress0:       chgAddr,
		ChangePubKeyHex0:     hex.EncodeToString(chgPub),
	}, nil
}

// DeriveBIP84Key derives the private key at m/84'/0'/0'/chain/index.
func DeriveBIP84Key(seed []byte, chain, index uint32) (*crypto.ExtendedPrivateKey, error) {
	if chain > 1 {
		return nil, fmt.Errorf("bitcoin: BIP-84 chain must be 0 or 1, got %d", chain)
	}
	return crypto.DeriveBIP84Key(seed, false, 0, chain, index)
}

// DeriveWatchOnlyAddress derives a Mainnet P2WPKH address and 33-byte pubkey from an account zpub.
func DeriveWatchOnlyAddress(accountZpub string, chain, index uint32) (string, []byte, error) {
	if chain > 1 {
		return "", nil, fmt.Errorf("bitcoin: BIP-84 chain must be 0 or 1, got %d", chain)
	}
	acctPub, err := crypto.DeserializeExtendedPublicKey(accountZpub)
	if err != nil {
		return "", nil, err
	}
	chainPub, err := acctPub.DeriveChildPublic(chain)
	if err != nil {
		return "", nil, err
	}
	addrPub, err := chainPub.DeriveChildPublic(index)
	if err != nil {
		return "", nil, err
	}
	addr, err := P2WPKHFromCompressedPubKey(addrPub.PublicKey, NetworkMainnet)
	if err != nil {
		return "", nil, err
	}
	return addr, addrPub.PublicKey, nil
}

// BIP84PathElements returns uint32 BIP-32 path elements for m/84'/0'/0'/chain/index.
func BIP84PathElements(chain, index uint32) []uint32 {
	return []uint32{
		84 | crypto.HardenedOffset,
		0 | crypto.HardenedOffset,
		0 | crypto.HardenedOffset,
		chain,
		index,
	}
}

// EstimateVBytes computes exact SegWit v0 virtual size for P2WPKH inputs and arbitrary output script types.
func EstimateVBytes(inputCount int, outputTypes []ScriptType) int {
	outVB := 0
	for _, st := range outputTypes {
		outVB += st.OutputVBytes()
	}
	return int(math.Ceil(TxBaseOverheadVB + float64(inputCount*P2WPKHInputVBytes) + float64(outVB)))
}

// CalculateServiceFee evaluates the $0.0001 USD service fee while strictly honoring Bitcoin's dust threshold.
func CalculateServiceFee(btcUSDPrice float64, treasuryAddress string) ServiceFeeQuote {
	safePrice := btcUSDPrice
	if safePrice <= 0 {
		safePrice = 90000.0
	}
	exactSats := (AppServiceFeeUSD / safePrice) * float64(SatsPerBTC)
	theoretical := int64(math.Ceil(exactSats))
	if theoretical < 1 {
		theoretical = 1
	}

	cleanTreasury := strings.TrimSpace(treasuryAddress)
	parsedTreasury, err := ParseMainnetAddress(cleanTreasury)
	if cleanTreasury == "" || err != nil {
		return ServiceFeeQuote{
			TargetUSD:       AppServiceFeeUSD,
			BTCUSDPrice:     safePrice,
			TheoreticalSats: theoretical,
			OnChainSats:     0,
			AppliedOnChain:  false,
			Explanation:     fmt.Sprintf("$0.0001 USD (~%d sat) — configure a valid BTC treasury address (subject to 294-sat dust rule)", theoretical),
		}
	}

	dust := parsedTreasury.ScriptType.DustLimitSats()
	if theoretical >= dust {
		return ServiceFeeQuote{
			TargetUSD:       AppServiceFeeUSD,
			BTCUSDPrice:     safePrice,
			TheoreticalSats: theoretical,
			OnChainSats:     theoretical,
			AppliedOnChain:  true,
			TreasuryAddress: parsedTreasury.Address,
			Explanation:     fmt.Sprintf("$0.0001 USD (%d sats) sent to treasury on-chain", theoretical),
		}
	}
	return ServiceFeeQuote{
		TargetUSD:       AppServiceFeeUSD,
		BTCUSDPrice:     safePrice,
		TheoreticalSats: theoretical,
		OnChainSats:     0,
		AppliedOnChain:  false,
		TreasuryAddress: parsedTreasury.Address,
		Explanation:     fmt.Sprintf("$0.0001 USD (~%d sat) waived on-chain — below Bitcoin's %d-sat dust limit", theoretical, dust),
	}
}

// EstimateMaxSendableSats computes the maximum satoshis sendable in a full UTXO sweep without change.
func EstimateMaxSendableSats(utxos []UTXO, recipientAddress string, feeRateSatPerVB int64, btcUSDPrice float64, treasuryAddress string) int64 {
	if len(utxos) == 0 {
		return 0
	}
	if feeRateSatPerVB < 1 {
		feeRateSatPerVB = 1
	}
	recipType := ScriptP2WPKH
	if parsed, err := ParseMainnetAddress(recipientAddress); err == nil {
		recipType = parsed.ScriptType
	}
	svc := CalculateServiceFee(btcUSDPrice, treasuryAddress)
	outTypes := []ScriptType{recipType}
	svcSats := int64(0)
	if svc.AppliedOnChain && svc.TreasuryAddress != "" {
		if tp, err := ParseMainnetAddress(svc.TreasuryAddress); err == nil {
			outTypes = append(outTypes, tp.ScriptType)
			svcSats = svc.OnChainSats
		}
	}
	var total int64
	for _, u := range utxos {
		total += u.ValueSats
	}
	vb := EstimateVBytes(len(utxos), outTypes)
	fee := int64(vb) * feeRateSatPerVB
	maxSats := total - fee - svcSats
	if maxSats >= recipType.DustLimitSats() {
		return maxSats
	}
	return 0
}

// SelectCoinsBranchAndBound searches for a changeless UTXO subset within [target, target + costOfChange]
// minimizing excess waste (Bitcoin Core BnB coin selection). Returns nil if no changeless match exists.
func SelectCoinsBranchAndBound(utxos []UTXO, baseTargetSats int64, baseOutputTypes []ScriptType, feeRateSatPerVB int64) ([]UTXO, int, int64) {
	if len(utxos) == 0 || feeRateSatPerVB < 1 {
		return nil, 0, 0
	}
	// Effective value of each P2WPKH input at current fee rate
	inputCost := int64(P2WPKHInputVBytes) * feeRateSatPerVB
	baseOverheadVB := EstimateVBytes(0, baseOutputTypes)
	baseOverheadFee := int64(baseOverheadVB) * feeRateSatPerVB
	targetEff := baseTargetSats + baseOverheadFee

	// Cost of adding a P2WPKH change output plus spending it later (or dust buffer)
	costOfChange := int64(ScriptP2WPKH.OutputVBytes())*feeRateSatPerVB + DustP2WPKHSats

	type cand struct {
		utxo   UTXO
		effVal int64
	}
	cands := make([]cand, 0, len(utxos))
	var totalAvail int64
	for _, u := range utxos {
		ev := u.ValueSats - inputCost
		if ev > 0 {
			cands = append(cands, cand{utxo: u, effVal: ev})
			totalAvail += ev
		}
	}
	if len(cands) == 0 || totalAvail < targetEff {
		return nil, 0, 0
	}
	sort.Slice(cands, func(i, j int) bool {
		return cands[i].effVal > cands[j].effVal
	})

	suffixSum := make([]int64, len(cands)+1)
	for i := len(cands) - 1; i >= 0; i-- {
		suffixSum[i] = suffixSum[i+1] + cands[i].effVal
	}

	const maxTries = 50000
	tries := 0
	bestExcess := int64(math.MaxInt64)
	var bestSel []int

	curSel := make([]int, 0, len(cands))
	var dfs func(idx int, curSum int64)
	dfs = func(idx int, curSum int64) {
		tries++
		if tries > maxTries {
			return
		}
		if curSum >= targetEff {
			excess := curSum - targetEff
			if excess <= costOfChange && excess < bestExcess {
				bestExcess = excess
				bestSel = append(bestSel[:0], curSel...)
			}
			return
		}
		if idx >= len(cands) || curSum+suffixSum[idx] < targetEff {
			return
		}
		// Include cands[idx]
		curSel = append(curSel, idx)
		dfs(idx+1, curSum+cands[idx].effVal)
		curSel = curSel[:len(curSel)-1]

		// Exclude cands[idx]
		dfs(idx+1, curSum)
	}
	dfs(0, 0)

	if len(bestSel) == 0 {
		return nil, 0, 0
	}
	selected := make([]UTXO, len(bestSel))
	var sumRaw int64
	for i, idx := range bestSel {
		selected[i] = cands[idx].utxo
		sumRaw += cands[idx].utxo.ValueSats
	}
	vbytes := EstimateVBytes(len(selected), baseOutputTypes)
	feeSats := sumRaw - baseTargetSats
	return selected, vbytes, feeSats
}

// BuildTransaction selects UTXOs (trying Branch-and-Bound changeless first, then Largest-First),
// enforces Bitcoin dust rules, and returns a complete unsigned SegWit transaction plan.
func BuildTransaction(
	utxos []UTXO,
	identity *AccountIdentity,
	recipientAddress string,
	amountSats int64,
	feeRateSatPerVB int64,
	btcUSDPrice float64,
	treasuryAddress string,
) (*BuiltPlan, error) {
	if len(utxos) == 0 {
		return nil, errors.New("bitcoin: no spendable UTXOs available")
	}
	if identity == nil {
		return nil, errors.New("bitcoin: account identity is required")
	}
	if feeRateSatPerVB < 1 {
		return nil, errors.New("bitcoin: fee rate must be at least 1 sat/vB")
	}
	recip, err := ParseMainnetAddress(recipientAddress)
	if err != nil {
		return nil, fmt.Errorf("bitcoin: invalid recipient address: %w", err)
	}
	if amountSats < recip.ScriptType.DustLimitSats() {
		return nil, fmt.Errorf("bitcoin: amount %d sats is below %s dust limit (%d sats)", amountSats, recip.ScriptType, recip.ScriptType.DustLimitSats())
	}

	svcQuote := CalculateServiceFee(btcUSDPrice, treasuryAddress)
	var treasuryParsed *ParsedAddress
	var svcSats int64
	if svcQuote.AppliedOnChain && svcQuote.TreasuryAddress != "" {
		tp, err := ParseMainnetAddress(svcQuote.TreasuryAddress)
		if err == nil {
			treasuryParsed = tp
			svcSats = svcQuote.OnChainSats
		}
	}

	baseOutTypes := []ScriptType{recip.ScriptType}
	if treasuryParsed != nil {
		baseOutTypes = append(baseOutTypes, treasuryParsed.ScriptType)
	}

	var selected []UTXO
	var finalVBytes int
	var finalFee int64
	var changeSats int64
	var hasChange bool
	strategy := "LARGEST_FIRST"

	// 1. Try Branch-and-Bound exact changeless match first (avoids unnecessary change output!)
	if bnbSel, bnbVB, bnbFee := SelectCoinsBranchAndBound(utxos, amountSats+svcSats, baseOutTypes, feeRateSatPerVB); len(bnbSel) > 0 {
		selected = bnbSel
		finalVBytes = bnbVB
		finalFee = bnbFee
		changeSats = 0
		hasChange = false
		strategy = "BRANCH_AND_BOUND"
	} else {
		// 2. Largest-First coin selection
		sorted := make([]UTXO, len(utxos))
		copy(sorted, utxos)
		sort.Slice(sorted, func(i, j int) bool {
			return sorted[i].ValueSats > sorted[j].ValueSats
		})

		var selTotal int64
		outTypesWithChange := append(append([]ScriptType{}, baseOutTypes...), ScriptP2WPKH)
		for _, u := range sorted {
			selected = append(selected, u)
			selTotal += u.ValueSats

			vbChg := EstimateVBytes(len(selected), outTypesWithChange)
			feeChg := int64(vbChg) * feeRateSatPerVB
			remChg := selTotal - amountSats - svcSats - feeChg
			if remChg >= DustP2WPKHSats {
				finalVBytes = vbChg
				finalFee = feeChg
				changeSats = remChg
				hasChange = true
				break
			}

			vbNoChg := EstimateVBytes(len(selected), baseOutTypes)
			feeNoChg := int64(vbNoChg) * feeRateSatPerVB
			remNoChg := selTotal - amountSats - svcSats - feeNoChg
			if remNoChg >= 0 {
				finalVBytes = vbNoChg
				finalFee = feeNoChg + remNoChg
				changeSats = 0
				hasChange = false
				break
			}
		}

		if finalFee <= 0 || selTotal < amountSats+svcSats+finalFee {
			var avail int64
			for _, u := range sorted {
				avail += u.ValueSats
			}
			minFee := int64(EstimateVBytes(len(sorted), baseOutTypes)) * feeRateSatPerVB
			return nil, fmt.Errorf("bitcoin: insufficient balance (available %d sats, need at least %d sats incl. ~%d sat fee)", avail, amountSats+svcSats+minFee, minFee)
		}
	}

	masterFP, err := hex.DecodeString(identity.MasterFingerprintHex)
	if err != nil || len(masterFP) != 4 {
		return nil, errors.New("bitcoin: invalid masterFingerprintHex in AccountIdentity")
	}

	txInputs := make([]TxInput, len(selected))
	for i, u := range selected {
		_, pubKey, err := DeriveWatchOnlyAddress(identity.AccountZpub, u.DerivationChain, u.DerivationIndex)
		if err != nil {
			return nil, fmt.Errorf("bitcoin: derive input #%d key: %w", i, err)
		}
		txInputs[i] = TxInput{
			TxIDHex:           u.TxID,
			Vout:              u.Vout,
			Sequence:          DefaultRBFSequence,
			ValueSats:         u.ValueSats,
			ScriptPubKey:      P2WPKHScriptPubKeyFromPubKey(pubKey),
			CompressedPubKey:  pubKey,
			MasterFingerprint: masterFP,
			DerivationPath:    BIP84PathElements(u.DerivationChain, u.DerivationIndex),
		}
	}

	txOutputs := make([]TxOutput, 0, 3)
	txOutputs = append(txOutputs, TxOutput{
		ValueSats:    amountSats,
		ScriptPubKey: recip.ScriptPubKey,
		Label:        "Recipient",
	})
	if treasuryParsed != nil && svcSats >= treasuryParsed.ScriptType.DustLimitSats() {
		txOutputs = append(txOutputs, TxOutput{
			ValueSats:    svcSats,
			ScriptPubKey: treasuryParsed.ScriptPubKey,
			Label:        "App Service Fee ($0.0001 USD)",
		})
	}
	if hasChange && changeSats >= DustP2WPKHSats {
		chgPub, err := hex.DecodeString(identity.ChangePubKeyHex0)
		if err != nil || len(chgPub) != 33 {
			return nil, errors.New("bitcoin: invalid changePubKeyHex0 in AccountIdentity")
		}
		txOutputs = append(txOutputs, TxOutput{
			ValueSats:               changeSats,
			ScriptPubKey:            P2WPKHScriptPubKeyFromPubKey(chgPub),
			Label:                   "Change (Your Wallet)",
			ChangePubKey:            chgPub,
			ChangeMasterFingerprint: masterFP,
			ChangeDerivationPath:    BIP84PathElements(1, 0),
		})
	}

	return &BuiltPlan{
		UnsignedTx: &UnsignedTx{
			Version:  2,
			Inputs:   txInputs,
			Outputs:  txOutputs,
			LockTime: 0,
		},
		SelectionStrategy:   strategy,
		EstimatedVBytes:     finalVBytes,
		MinerFeeSats:        finalFee,
		FeeRateSatPerVByte:  feeRateSatPerVB,
		RecipientAmountSats: amountSats,
		ChangeAmountSats:    changeSats,
		ServiceFee:          svcQuote,
	}, nil
}

// TxIDToLittleEndian reverses a 64-char display hex Bitcoin txid into 32-byte wire order.
func TxIDToLittleEndian(txidHex string) ([]byte, error) {
	b, err := hex.DecodeString(strings.TrimSpace(txidHex))
	if err != nil || len(b) != 32 {
		return nil, fmt.Errorf("bitcoin: txid must be 32 bytes hex: %q", txidHex)
	}
	return crypto.ReverseBytes(b), nil
}

// LittleEndianToTxID converts 32 wire-order txid bytes into a 64-char display hex string.
func LittleEndianToTxID(raw32 []byte) (string, error) {
	if len(raw32) != 32 {
		return "", fmt.Errorf("bitcoin: expected 32 txid bytes, got %d", len(raw32))
	}
	return hex.EncodeToString(crypto.ReverseBytes(raw32)), nil
}

// BIP143SighashP2WPKH computes the exact BIP-143 SegWit v0 sighash digest for a P2WPKH input.
func BIP143SighashP2WPKH(tx *UnsignedTx, inputIndex int, pubKeyHash20 []byte, sighashType uint32) ([]byte, error) {
	if tx == nil || inputIndex < 0 || inputIndex >= len(tx.Inputs) {
		return nil, fmt.Errorf("bip143: invalid input index %d", inputIndex)
	}
	if len(pubKeyHash20) != 20 {
		return nil, fmt.Errorf("bip143: pubKeyHash must be 20 bytes, got %d", len(pubKeyHash20))
	}

	baseType := sighashType & 0x1f
	anyoneCanPay := (sighashType & SighashAnyoneCanPay) != 0

	zero32 := make([]byte, 32)
	hashPrevouts := zero32
	if !anyoneCanPay {
		var buf bytes.Buffer
		for _, inp := range tx.Inputs {
			le, err := TxIDToLittleEndian(inp.TxIDHex)
			if err != nil {
				return nil, err
			}
			buf.Write(le)
			_ = binary.Write(&buf, binary.LittleEndian, inp.Vout)
		}
		hashPrevouts = crypto.DoubleSHA256(buf.Bytes())
	}

	hashSequence := zero32
	if !anyoneCanPay && baseType != SighashSingle && baseType != SighashNone {
		var buf bytes.Buffer
		for _, inp := range tx.Inputs {
			_ = binary.Write(&buf, binary.LittleEndian, inp.Sequence)
		}
		hashSequence = crypto.DoubleSHA256(buf.Bytes())
	}

	hashOutputs := zero32
	if baseType != SighashSingle && baseType != SighashNone {
		var buf bytes.Buffer
		for _, outp := range tx.Outputs {
			_ = binary.Write(&buf, binary.LittleEndian, uint64(outp.ValueSats))
			crypto.WriteCompactSize(&buf, uint64(len(outp.ScriptPubKey)))
			buf.Write(outp.ScriptPubKey)
		}
		hashOutputs = crypto.DoubleSHA256(buf.Bytes())
	} else if baseType == SighashSingle && inputIndex < len(tx.Outputs) {
		var buf bytes.Buffer
		outp := tx.Outputs[inputIndex]
		_ = binary.Write(&buf, binary.LittleEndian, uint64(outp.ValueSats))
		crypto.WriteCompactSize(&buf, uint64(len(outp.ScriptPubKey)))
		buf.Write(outp.ScriptPubKey)
		hashOutputs = crypto.DoubleSHA256(buf.Bytes())
	}

	target := tx.Inputs[inputIndex]
	targetLE, err := TxIDToLittleEndian(target.TxIDHex)
	if err != nil {
		return nil, err
	}

	// BIP-143 P2WPKH scriptCode: 0x19 76 a9 14 <20-byte hash> 88 ac
	scriptCode := make([]byte, 26)
	scriptCode[0] = 0x19
	scriptCode[1] = 0x76
	scriptCode[2] = 0xa9
	scriptCode[3] = 0x14
	copy(scriptCode[4:24], pubKeyHash20)
	scriptCode[24] = 0x88
	scriptCode[25] = 0xac

	var pre bytes.Buffer
	_ = binary.Write(&pre, binary.LittleEndian, tx.Version)
	pre.Write(hashPrevouts)
	pre.Write(hashSequence)
	pre.Write(targetLE)
	_ = binary.Write(&pre, binary.LittleEndian, target.Vout)
	pre.Write(scriptCode)
	_ = binary.Write(&pre, binary.LittleEndian, uint64(target.ValueSats))
	_ = binary.Write(&pre, binary.LittleEndian, target.Sequence)
	pre.Write(hashOutputs)
	_ = binary.Write(&pre, binary.LittleEndian, tx.LockTime)
	_ = binary.Write(&pre, binary.LittleEndian, sighashType)

	return crypto.DoubleSHA256(pre.Bytes()), nil
}

// SignECDSADERWithSighash signs a 32-byte sighash using RFC 6979 low-S ECDSA and appends the 1-byte sighash flag.
func SignECDSADERWithSighash(sighash32, privKey32 []byte, sighashType uint32) ([]byte, error) {
	sig, err := crypto.SignECDSA(sighash32, privKey32)
	if err != nil {
		return nil, err
	}
	der := sig.EncodeDER()
	return append(der, byte(sighashType)), nil
}

// VerifyECDSADERWithSighash verifies a DER+sighashType signature and enforces canonical BIP-62 low-S.
func VerifyECDSADERWithSighash(sighash32, derWithType, compressedPubKey33 []byte) bool {
	if len(derWithType) < 9 {
		return false
	}
	der := derWithType[:len(derWithType)-1]
	sig, err := crypto.DecodeDERSignature(der)
	if err != nil {
		return false
	}
	if sig.S.Cmp(crypto.Secp256k1HalfN) > 0 {
		return false
	}
	return crypto.VerifyECDSA(sighash32, sig, compressedPubKey33)
}

// SignTransactionDirect signs all P2WPKH inputs directly using the BIP-39 seed (Hot Wallet direct signing).
func SignTransactionDirect(tx *UnsignedTx, seed []byte) (*SignedTx, error) {
	if tx == nil || len(tx.Inputs) == 0 {
		return nil, errors.New("bitcoin: unsigned transaction has no inputs")
	}
	witnesses := make([][][]byte, len(tx.Inputs))
	var totalIn int64
	for i, inp := range tx.Inputs {
		totalIn += inp.ValueSats
		var chain, index uint32
		if len(inp.DerivationPath) >= 2 {
			chain = inp.DerivationPath[len(inp.DerivationPath)-2]
			index = inp.DerivationPath[len(inp.DerivationPath)-1]
		}
		key, err := DeriveBIP84Key(seed, chain, index)
		if err != nil {
			return nil, fmt.Errorf("bitcoin: derive signing key for input #%d: %w", i, err)
		}
		pubKey, err := key.PublicKeyCompressed()
		if err != nil {
			key.Wipe()
			return nil, err
		}
		pkh := crypto.Hash160(pubKey)
		expectedScript := P2WPKHScriptPubKey(pkh)
		if !bytes.Equal(inp.ScriptPubKey, expectedScript) {
			key.Wipe()
			return nil, fmt.Errorf("bitcoin: input #%d scriptPubKey mismatch for m/84'/0'/0'/%d/%d", i, chain, index)
		}
		sighash, err := BIP143SighashP2WPKH(tx, i, pkh, SighashAll)
		if err != nil {
			key.Wipe()
			return nil, err
		}
		sig, err := SignECDSADERWithSighash(sighash, key.PrivateKey, SighashAll)
		key.Wipe()
		if err != nil {
			return nil, err
		}
		if !VerifyECDSADERWithSighash(sighash, sig, pubKey) {
			return nil, fmt.Errorf("bitcoin: ECDSA self-verification failed on input #%d", i)
		}
		witnesses[i] = [][]byte{sig, pubKey}
	}
	var totalOut int64
	for _, outp := range tx.Outputs {
		totalOut += outp.ValueSats
	}
	if totalIn < totalOut {
		return nil, errors.New("bitcoin: outputs exceed inputs")
	}
	return SerializeSignedSegWitTx(tx, witnesses, totalIn-totalOut)
}

// SerializeUnsignedLegacyTx serializes a transaction in non-witness legacy format (used for txid & BIP-174 global tx).
func SerializeUnsignedLegacyTx(tx *UnsignedTx) ([]byte, error) {
	var buf bytes.Buffer
	_ = binary.Write(&buf, binary.LittleEndian, tx.Version)
	crypto.WriteCompactSize(&buf, uint64(len(tx.Inputs)))
	for _, inp := range tx.Inputs {
		le, err := TxIDToLittleEndian(inp.TxIDHex)
		if err != nil {
			return nil, err
		}
		buf.Write(le)
		_ = binary.Write(&buf, binary.LittleEndian, inp.Vout)
		buf.WriteByte(0x00) // empty scriptSig for unsigned SegWit tx
		_ = binary.Write(&buf, binary.LittleEndian, inp.Sequence)
	}
	crypto.WriteCompactSize(&buf, uint64(len(tx.Outputs)))
	for _, outp := range tx.Outputs {
		_ = binary.Write(&buf, binary.LittleEndian, uint64(outp.ValueSats))
		crypto.WriteCompactSize(&buf, uint64(len(outp.ScriptPubKey)))
		buf.Write(outp.ScriptPubKey)
	}
	_ = binary.Write(&buf, binary.LittleEndian, tx.LockTime)
	return buf.Bytes(), nil
}

// SerializeSignedSegWitTx serializes a signed BIP-141 SegWit transaction and calculates txid, weight, and vsize.
func SerializeSignedSegWitTx(tx *UnsignedTx, witnessStacks [][][]byte, feeSats int64) (*SignedTx, error) {
	if len(witnessStacks) != len(tx.Inputs) {
		return nil, errors.New("bitcoin: witness stack count must match input count")
	}
	legacyBytes, err := SerializeUnsignedLegacyTx(tx)
	if err != nil {
		return nil, err
	}
	txid, err := LittleEndianToTxID(crypto.DoubleSHA256(legacyBytes))
	if err != nil {
		return nil, err
	}

	var buf bytes.Buffer
	_ = binary.Write(&buf, binary.LittleEndian, tx.Version)
	buf.WriteByte(0x00) // SegWit marker
	buf.WriteByte(0x01) // SegWit flag
	crypto.WriteCompactSize(&buf, uint64(len(tx.Inputs)))
	for _, inp := range tx.Inputs {
		le, err := TxIDToLittleEndian(inp.TxIDHex)
		if err != nil {
			return nil, err
		}
		buf.Write(le)
		_ = binary.Write(&buf, binary.LittleEndian, inp.Vout)
		buf.WriteByte(0x00)
		_ = binary.Write(&buf, binary.LittleEndian, inp.Sequence)
	}
	crypto.WriteCompactSize(&buf, uint64(len(tx.Outputs)))
	for _, outp := range tx.Outputs {
		_ = binary.Write(&buf, binary.LittleEndian, uint64(outp.ValueSats))
		crypto.WriteCompactSize(&buf, uint64(len(outp.ScriptPubKey)))
		buf.Write(outp.ScriptPubKey)
	}
	for _, stack := range witnessStacks {
		crypto.WriteCompactSize(&buf, uint64(len(stack)))
		for _, item := range stack {
			crypto.WriteCompactSize(&buf, uint64(len(item)))
			buf.Write(item)
		}
	}
	_ = binary.Write(&buf, binary.LittleEndian, tx.LockTime)

	full := buf.Bytes()
	weight := len(legacyBytes)*3 + len(full)
	vsize := (weight + 3) / 4
	return &SignedTx{
		TxID:    txid,
		RawHex:  hex.EncodeToString(full),
		VSize:   vsize,
		Weight:  weight,
		FeeSats: feeSats,
	}, nil
}

// ParseRawTx parses a raw legacy or SegWit Bitcoin wire transaction from hex or raw bytes.
func ParseRawTx(raw []byte) (*ParsedRawTx, error) {
	if len(raw) < 10 {
		return nil, errors.New("bitcoin: raw transaction too short")
	}
	pos := 0
	version := int32(binary.LittleEndian.Uint32(raw[pos : pos+4]))
	pos += 4

	isSegWit := false
	if pos+2 <= len(raw) && raw[pos] == 0x00 && raw[pos+1] == 0x01 {
		isSegWit = true
		pos += 2
	}

	inCount, next, err := crypto.ReadCompactSize(raw, pos)
	if err != nil {
		return nil, fmt.Errorf("bitcoin: read input count: %w", err)
	}
	pos = next
	inputs := make([]TxInput, 0, inCount)
	for i := uint64(0); i < inCount; i++ {
		if pos+36 > len(raw) {
			return nil, errors.New("bitcoin: truncated transaction input outpoint")
		}
		txid, _ := LittleEndianToTxID(raw[pos : pos+32])
		pos += 32
		vout := binary.LittleEndian.Uint32(raw[pos : pos+4])
		pos += 4
		sLen, sPos, err := crypto.ReadCompactSize(raw, pos)
		if err != nil {
			return nil, err
		}
		pos = sPos
		if pos+int(sLen)+4 > len(raw) {
			return nil, errors.New("bitcoin: truncated input scriptSig or sequence")
		}
		scriptSig := make([]byte, sLen)
		copy(scriptSig, raw[pos:pos+int(sLen)])
		pos += int(sLen)
		seq := binary.LittleEndian.Uint32(raw[pos : pos+4])
		pos += 4
		inputs = append(inputs, TxInput{
			TxIDHex:   txid,
			Vout:      vout,
			ScriptSig: scriptSig,
			Sequence:  seq,
		})
	}

	outCount, next, err := crypto.ReadCompactSize(raw, pos)
	if err != nil {
		return nil, fmt.Errorf("bitcoin: read output count: %w", err)
	}
	pos = next
	outputs := make([]TxOutput, 0, outCount)
	for i := uint64(0); i < outCount; i++ {
		if pos+8 > len(raw) {
			return nil, errors.New("bitcoin: truncated output value")
		}
		val := int64(binary.LittleEndian.Uint64(raw[pos : pos+8]))
		pos += 8
		sLen, sPos, err := crypto.ReadCompactSize(raw, pos)
		if err != nil {
			return nil, err
		}
		pos = sPos
		if pos+int(sLen) > len(raw) {
			return nil, errors.New("bitcoin: truncated output scriptPubKey")
		}
		spk := make([]byte, sLen)
		copy(spk, raw[pos:pos+int(sLen)])
		pos += int(sLen)
		outputs = append(outputs, TxOutput{
			ValueSats:    val,
			ScriptPubKey: spk,
		})
	}

	var witnesses [][][]byte
	if isSegWit {
		witnesses = make([][][]byte, len(inputs))
		for i := range inputs {
			wCount, wPos, err := crypto.ReadCompactSize(raw, pos)
			if err != nil {
				return nil, fmt.Errorf("bitcoin: read witness count: %w", err)
			}
			pos = wPos
			stack := make([][]byte, 0, wCount)
			for j := uint64(0); j < wCount; j++ {
				itemLen, itemPos, err := crypto.ReadCompactSize(raw, pos)
				if err != nil {
					return nil, err
				}
				pos = itemPos
				if pos+int(itemLen) > len(raw) {
					return nil, errors.New("bitcoin: truncated witness item")
				}
				item := make([]byte, itemLen)
				copy(item, raw[pos:pos+int(itemLen)])
				pos += int(itemLen)
				stack = append(stack, item)
			}
			witnesses[i] = stack
		}
	}

	if pos+4 != len(raw) {
		return nil, fmt.Errorf("bitcoin: expected locktime at offset %d, total len %d", pos, len(raw))
	}
	lockTime := binary.LittleEndian.Uint32(raw[pos : pos+4])

	// Reconstruct non-witness legacy serialization for canonical TxID & weight
	var legacyBuf bytes.Buffer
	_ = binary.Write(&legacyBuf, binary.LittleEndian, version)
	crypto.WriteCompactSize(&legacyBuf, uint64(len(inputs)))
	for _, inp := range inputs {
		le, _ := TxIDToLittleEndian(inp.TxIDHex)
		legacyBuf.Write(le)
		_ = binary.Write(&legacyBuf, binary.LittleEndian, inp.Vout)
		crypto.WriteCompactSize(&legacyBuf, uint64(len(inp.ScriptSig)))
		legacyBuf.Write(inp.ScriptSig)
		_ = binary.Write(&legacyBuf, binary.LittleEndian, inp.Sequence)
	}
	crypto.WriteCompactSize(&legacyBuf, uint64(len(outputs)))
	for _, outp := range outputs {
		_ = binary.Write(&legacyBuf, binary.LittleEndian, uint64(outp.ValueSats))
		crypto.WriteCompactSize(&legacyBuf, uint64(len(outp.ScriptPubKey)))
		legacyBuf.Write(outp.ScriptPubKey)
	}
	_ = binary.Write(&legacyBuf, binary.LittleEndian, lockTime)

	legacy := legacyBuf.Bytes()
	txid, _ := LittleEndianToTxID(crypto.DoubleSHA256(legacy))
	wtxid, _ := LittleEndianToTxID(crypto.DoubleSHA256(raw))
	weight := len(legacy)*3 + len(raw)
	if !isSegWit {
		weight = len(raw) * 4
	}
	return &ParsedRawTx{
		Version:   version,
		IsSegWit:  isSegWit,
		Inputs:    inputs,
		Outputs:   outputs,
		Witnesses: witnesses,
		LockTime:  lockTime,
		TxID:      txid,
		WTxID:     wtxid,
		Weight:    weight,
		VSize:     (weight + 3) / 4,
	}, nil
}

// BitcoinPersonalMessageHash computes DoubleSHA256("\x18Bitcoin Signed Message:\n" || varint(len) || msg).
func BitcoinPersonalMessageHash(message string) []byte {
	const prefix = "Bitcoin Signed Message:\n"
	var buf bytes.Buffer
	crypto.WriteCompactSize(&buf, uint64(len(prefix)))
	buf.WriteString(prefix)
	crypto.WriteCompactSize(&buf, uint64(len(message)))
	buf.WriteString(message)
	return crypto.DoubleSHA256(buf.Bytes())
}

// SignPersonalMessage creates an offline Proof-of-Ownership ECDSA signature for BIP-84 receive index.
func SignPersonalMessage(message string, seed []byte, receiveIndex uint32) (*MessageProof, error) {
	if message == "" {
		return nil, errors.New("bitcoin: message to sign cannot be empty")
	}
	key, err := DeriveBIP84Key(seed, 0, receiveIndex)
	if err != nil {
		return nil, err
	}
	defer key.Wipe()

	pubKey, err := key.PublicKeyCompressed()
	if err != nil {
		return nil, err
	}
	addr, err := P2WPKHFromCompressedPubKey(pubKey, NetworkMainnet)
	if err != nil {
		return nil, err
	}
	digest := BitcoinPersonalMessageHash(message)
	sigWithType, err := SignECDSADERWithSighash(digest, key.PrivateKey, SighashAll)
	if err != nil {
		return nil, err
	}
	derOnly := sigWithType[:len(sigWithType)-1]
	if !VerifyPersonalMessage(message, hex.EncodeToString(derOnly), hex.EncodeToString(pubKey)) {
		return nil, errors.New("bitcoin: personal message self-verification failed")
	}
	return &MessageProof{
		Address:         addr,
		DerivationPath:  fmt.Sprintf("m/84'/0'/0'/0/%d", receiveIndex),
		PublicKeyHex:    hex.EncodeToString(pubKey),
		SignatureDERHex: hex.EncodeToString(derOnly),
		MessageHashHex:  hex.EncodeToString(digest),
	}, nil
}

// VerifyPersonalMessage verifies a DER signature produced by SignPersonalMessage.
func VerifyPersonalMessage(message, derSigHex, compressedPubKeyHex string) bool {
	der, err := hex.DecodeString(strings.TrimSpace(derSigHex))
	if err != nil {
		return false
	}
	pub, err := hex.DecodeString(strings.TrimSpace(compressedPubKeyHex))
	if err != nil {
		return false
	}
	digest := BitcoinPersonalMessageHash(message)
	return VerifyECDSADERWithSighash(digest, append(der, byte(SighashAll)), pub)
}
