package bitcoin

import (
	"bytes"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"sort"
	"strings"

	"aegis-wallet-native/pkg/crypto"
)

// BIP-174 PSBT magic header and key type constants.
var psbtMagic = []byte{0x70, 0x73, 0x62, 0x74, 0xff} // "psbt\xff"

const (
	psbtGlobalUnsignedTx   = byte(0x00)
	psbtGlobalXpub         = byte(0x01)
	psbtInNonWitnessUTXO   = byte(0x00)
	psbtInWitnessUTXO      = byte(0x01)
	psbtInPartialSig       = byte(0x02)
	psbtInSighashType      = byte(0x03)
	psbtInBIP32Derivation  = byte(0x06)
	psbtInFinalScriptWit   = byte(0x08)
	psbtOutBIP32Derivation = byte(0x02)
)

// BIP32Origin pairs a 4-byte master key fingerprint with a BIP-32 derivation path.
type BIP32Origin struct {
	MasterFingerprint []byte
	Path              []uint32
}

// PSBTInputMap represents BIP-174 per-input metadata, partial signatures, and final witness.
type PSBTInputMap struct {
	NonWitnessUTXO     []byte
	WitnessUTXOValue   *int64
	WitnessUTXOScript  []byte
	SighashType        *uint32
	BIP32Derivations   map[string]BIP32Origin // pubkeyHex -> origin
	PartialSigs        map[string][]byte      // pubkeyHex -> DER+hashtype
	FinalScriptWitness [][]byte
}

// PSBTOutputMap represents BIP-174 per-output derivation metadata.
type PSBTOutputMap struct {
	BIP32Derivations map[string]BIP32Origin
}

// PSBTDocument holds a parsed BIP-174 PSBT structure.
type PSBTDocument struct {
	UnsignedTx  *UnsignedTx
	GlobalXpubs map[string]BIP32Origin // hex(78-byte xpub) -> origin
	InputMaps   []PSBTInputMap
	OutputMaps  []PSBTOutputMap
}

// InspectedOutput summarizes a decoded Bitcoin PSBT output for offline Cold Vault review.
type InspectedOutput struct {
	Address        string     `json:"address"`
	ValueSats      int64      `json:"valueSats"`
	IsChangeToSelf bool       `json:"isChangeToSelf"`
	ScriptType     ScriptType `json:"scriptType"`
}

// PSBTInspection is returned by Cold Vault offline binary PSBT inspection.
type PSBTInspection struct {
	InputCount            int               `json:"inputCount"`
	TotalInputSats        int64             `json:"totalInputSats"`
	TotalOutputSats       int64             `json:"totalOutputSats"`
	MinerFeeSats          int64             `json:"minerFeeSats"`
	Outputs               []InspectedOutput `json:"outputs"`
	SignedInputsCount     int               `json:"signedInputsCount"`
	AllInputsBelongToSelf bool              `json:"allInputsBelongToVault"`
}

// CreateUnsignedPSBT builds a binary BIP-174 PSBT from an UnsignedTx.
func CreateUnsignedPSBT(tx *UnsignedTx) ([]byte, error) {
	if tx == nil || len(tx.Inputs) == 0 || len(tx.Outputs) == 0 {
		return nil, errors.New("psbt: unsigned tx must have inputs and outputs")
	}
	inMaps := make([]PSBTInputMap, len(tx.Inputs))
	for i, inp := range tx.Inputs {
		val := inp.ValueSats
		sh := SighashAll
		m := PSBTInputMap{
			WitnessUTXOValue:  &val,
			WitnessUTXOScript: append([]byte(nil), inp.ScriptPubKey...),
			SighashType:       &sh,
			BIP32Derivations:  make(map[string]BIP32Origin),
			PartialSigs:       make(map[string][]byte),
		}
		if len(inp.CompressedPubKey) == 33 && len(inp.MasterFingerprint) == 4 && len(inp.DerivationPath) > 0 {
			m.BIP32Derivations[hex.EncodeToString(inp.CompressedPubKey)] = BIP32Origin{
				MasterFingerprint: append([]byte(nil), inp.MasterFingerprint...),
				Path:              append([]uint32(nil), inp.DerivationPath...),
			}
		}
		inMaps[i] = m
	}

	outMaps := make([]PSBTOutputMap, len(tx.Outputs))
	for i, outp := range tx.Outputs {
		m := PSBTOutputMap{BIP32Derivations: make(map[string]BIP32Origin)}
		if len(outp.ChangePubKey) == 33 && len(outp.ChangeMasterFingerprint) == 4 && len(outp.ChangeDerivationPath) > 0 {
			m.BIP32Derivations[hex.EncodeToString(outp.ChangePubKey)] = BIP32Origin{
				MasterFingerprint: append([]byte(nil), outp.ChangeMasterFingerprint...),
				Path:              append([]uint32(nil), outp.ChangeDerivationPath...),
			}
		}
		outMaps[i] = m
	}

	return SerializePSBT(&PSBTDocument{
		UnsignedTx:  tx,
		GlobalXpubs: make(map[string]BIP32Origin),
		InputMaps:   inMaps,
		OutputMaps:  outMaps,
	})
}

// SerializePSBT encodes a PSBTDocument into standard BIP-174 binary bytes.
func SerializePSBT(doc *PSBTDocument) ([]byte, error) {
	if doc == nil || doc.UnsignedTx == nil {
		return nil, errors.New("psbt: document or unsigned tx is nil")
	}
	var out bytes.Buffer
	out.Write(psbtMagic)

	legacyTx, err := SerializeUnsignedLegacyTx(doc.UnsignedTx)
	if err != nil {
		return nil, err
	}
	writePSBTKeyVal(&out, []byte{psbtGlobalUnsignedTx}, legacyTx)

	if len(doc.GlobalXpubs) > 0 {
		keys := sortedMapKeys(doc.GlobalXpubs)
		for _, xpubHex := range keys {
			xpubBytes, err := hex.DecodeString(xpubHex)
			if err != nil {
				return nil, err
			}
			k := append([]byte{psbtGlobalXpub}, xpubBytes...)
			writePSBTKeyVal(&out, k, encodeBIP32Origin(doc.GlobalXpubs[xpubHex]))
		}
	}
	out.WriteByte(0x00) // End global map

	for _, m := range doc.InputMaps {
		if len(m.NonWitnessUTXO) > 0 {
			writePSBTKeyVal(&out, []byte{psbtInNonWitnessUTXO}, m.NonWitnessUTXO)
		}
		if m.WitnessUTXOValue != nil && len(m.WitnessUTXOScript) > 0 {
			var wu bytes.Buffer
			_ = binary.Write(&wu, binary.LittleEndian, uint64(*m.WitnessUTXOValue))
			crypto.WriteCompactSize(&wu, uint64(len(m.WitnessUTXOScript)))
			wu.Write(m.WitnessUTXOScript)
			writePSBTKeyVal(&out, []byte{psbtInWitnessUTXO}, wu.Bytes())
		}
		for _, pubHex := range sortedByteMapKeys(m.PartialSigs) {
			pub, err := hex.DecodeString(pubHex)
			if err != nil {
				return nil, err
			}
			k := append([]byte{psbtInPartialSig}, pub...)
			writePSBTKeyVal(&out, k, m.PartialSigs[pubHex])
		}
		if m.SighashType != nil {
			var sh [4]byte
			binary.LittleEndian.PutUint32(sh[:], *m.SighashType)
			writePSBTKeyVal(&out, []byte{psbtInSighashType}, sh[:])
		}
		for _, pubHex := range sortedMapKeys(m.BIP32Derivations) {
			pub, err := hex.DecodeString(pubHex)
			if err != nil {
				return nil, err
			}
			k := append([]byte{psbtInBIP32Derivation}, pub...)
			writePSBTKeyVal(&out, k, encodeBIP32Origin(m.BIP32Derivations[pubHex]))
		}
		if len(m.FinalScriptWitness) > 0 {
			var ws bytes.Buffer
			crypto.WriteCompactSize(&ws, uint64(len(m.FinalScriptWitness)))
			for _, item := range m.FinalScriptWitness {
				crypto.WriteCompactSize(&ws, uint64(len(item)))
				ws.Write(item)
			}
			writePSBTKeyVal(&out, []byte{psbtInFinalScriptWit}, ws.Bytes())
		}
		out.WriteByte(0x00) // End input map
	}

	for _, m := range doc.OutputMaps {
		for _, pubHex := range sortedMapKeys(m.BIP32Derivations) {
			pub, err := hex.DecodeString(pubHex)
			if err != nil {
				return nil, err
			}
			k := append([]byte{psbtOutBIP32Derivation}, pub...)
			writePSBTKeyVal(&out, k, encodeBIP32Origin(m.BIP32Derivations[pubHex]))
		}
		out.WriteByte(0x00) // End output map
	}

	return out.Bytes(), nil
}

// ParsePSBT parses binary BIP-174 PSBT bytes into a PSBTDocument.
func ParsePSBT(raw []byte) (*PSBTDocument, error) {
	if len(raw) <= len(psbtMagic) || !bytes.Equal(raw[:len(psbtMagic)], psbtMagic) {
		return nil, errors.New("psbt: invalid magic header (expected psbt\\xff)")
	}
	offset := len(psbtMagic)
	var unsignedTxRaw []byte
	globalXpubs := make(map[string]BIP32Origin)

	// Parse global map
	for offset < len(raw) {
		kLen, next, err := crypto.ReadCompactSize(raw, offset)
		if err != nil {
			return nil, fmt.Errorf("psbt: global key length: %w", err)
		}
		offset = next
		if kLen == 0 {
			break
		}
		if offset+int(kLen) > len(raw) {
			return nil, errors.New("psbt: truncated global key")
		}
		key := raw[offset : offset+int(kLen)]
		offset += int(kLen)

		vLen, next, err := crypto.ReadCompactSize(raw, offset)
		if err != nil {
			return nil, fmt.Errorf("psbt: global value length: %w", err)
		}
		offset = next
		if offset+int(vLen) > len(raw) {
			return nil, errors.New("psbt: truncated global value")
		}
		val := raw[offset : offset+int(vLen)]
		offset += int(vLen)

		switch key[0] {
		case psbtGlobalUnsignedTx:
			if len(key) == 1 {
				unsignedTxRaw = append([]byte(nil), val...)
			}
		case psbtGlobalXpub:
			if len(key) > 1 {
				origin, err := decodeBIP32Origin(val)
				if err != nil {
					return nil, err
				}
				globalXpubs[hex.EncodeToString(key[1:])] = origin
			}
		}
	}

	if len(unsignedTxRaw) == 0 {
		return nil, errors.New("psbt: missing GLOBAL_UNSIGNED_TX")
	}
	parsedLegacy, err := ParseRawTx(unsignedTxRaw)
	if err != nil {
		return nil, fmt.Errorf("psbt: parse global unsigned tx: %w", err)
	}
	if parsedLegacy.IsSegWit {
		return nil, errors.New("psbt: BIP-174 requires non-witness serialization in GLOBAL_UNSIGNED_TX")
	}

	unsignedTx := &UnsignedTx{
		Version:  parsedLegacy.Version,
		Inputs:   parsedLegacy.Inputs,
		Outputs:  parsedLegacy.Outputs,
		LockTime: parsedLegacy.LockTime,
	}

	// Parse input maps
	inputMaps := make([]PSBTInputMap, len(unsignedTx.Inputs))
	for i := range unsignedTx.Inputs {
		m := PSBTInputMap{
			BIP32Derivations: make(map[string]BIP32Origin),
			PartialSigs:      make(map[string][]byte),
		}
		for offset < len(raw) {
			kLen, next, err := crypto.ReadCompactSize(raw, offset)
			if err != nil {
				return nil, fmt.Errorf("psbt: input #%d key length: %w", i, err)
			}
			offset = next
			if kLen == 0 {
				break
			}
			if offset+int(kLen) > len(raw) {
				return nil, errors.New("psbt: truncated input key")
			}
			key := raw[offset : offset+int(kLen)]
			offset += int(kLen)

			vLen, next, err := crypto.ReadCompactSize(raw, offset)
			if err != nil {
				return nil, fmt.Errorf("psbt: input #%d value length: %w", i, err)
			}
			offset = next
			if offset+int(vLen) > len(raw) {
				return nil, errors.New("psbt: truncated input value")
			}
			val := raw[offset : offset+int(vLen)]
			offset += int(vLen)

			switch key[0] {
			case psbtInNonWitnessUTXO:
				m.NonWitnessUTXO = append([]byte(nil), val...)
			case psbtInWitnessUTXO:
				if len(val) < 9 {
					return nil, errors.New("psbt: truncated WITNESS_UTXO")
				}
				v := int64(binary.LittleEndian.Uint64(val[0:8]))
				sLen, sPos, err := crypto.ReadCompactSize(val, 8)
				if err != nil || sPos+int(sLen) > len(val) {
					return nil, errors.New("psbt: invalid WITNESS_UTXO script")
				}
				m.WitnessUTXOValue = &v
				m.WitnessUTXOScript = append([]byte(nil), val[sPos:sPos+int(sLen)]...)
			case psbtInPartialSig:
				if len(key) > 1 {
					m.PartialSigs[hex.EncodeToString(key[1:])] = append([]byte(nil), val...)
				}
			case psbtInSighashType:
				if len(val) != 4 {
					return nil, errors.New("psbt: invalid SIGHASH_TYPE length")
				}
				sh := binary.LittleEndian.Uint32(val)
				m.SighashType = &sh
			case psbtInBIP32Derivation:
				if len(key) > 1 {
					origin, err := decodeBIP32Origin(val)
					if err != nil {
						return nil, err
					}
					m.BIP32Derivations[hex.EncodeToString(key[1:])] = origin
				}
			case psbtInFinalScriptWit:
				stack, err := parseWitnessStack(val)
				if err != nil {
					return nil, err
				}
				m.FinalScriptWitness = stack
			}
		}
		inputMaps[i] = m
		if m.WitnessUTXOValue != nil && len(m.WitnessUTXOScript) > 0 {
			unsignedTx.Inputs[i].ValueSats = *m.WitnessUTXOValue
			unsignedTx.Inputs[i].ScriptPubKey = m.WitnessUTXOScript
			for pubHex, origin := range m.BIP32Derivations {
				if pubBytes, err := hex.DecodeString(pubHex); err == nil {
					unsignedTx.Inputs[i].CompressedPubKey = pubBytes
					unsignedTx.Inputs[i].MasterFingerprint = origin.MasterFingerprint
					unsignedTx.Inputs[i].DerivationPath = origin.Path
				}
				break
			}
		}
	}

	// Parse output maps
	outputMaps := make([]PSBTOutputMap, len(unsignedTx.Outputs))
	for i := range unsignedTx.Outputs {
		m := PSBTOutputMap{BIP32Derivations: make(map[string]BIP32Origin)}
		for offset < len(raw) {
			kLen, next, err := crypto.ReadCompactSize(raw, offset)
			if err != nil {
				return nil, fmt.Errorf("psbt: output #%d key length: %w", i, err)
			}
			offset = next
			if kLen == 0 {
				break
			}
			if offset+int(kLen) > len(raw) {
				return nil, errors.New("psbt: truncated output key")
			}
			key := raw[offset : offset+int(kLen)]
			offset += int(kLen)

			vLen, next, err := crypto.ReadCompactSize(raw, offset)
			if err != nil {
				return nil, fmt.Errorf("psbt: output #%d value length: %w", i, err)
			}
			offset = next
			if offset+int(vLen) > len(raw) {
				return nil, errors.New("psbt: truncated output value")
			}
			val := raw[offset : offset+int(vLen)]
			offset += int(vLen)

			if key[0] == psbtOutBIP32Derivation && len(key) > 1 {
				origin, err := decodeBIP32Origin(val)
				if err != nil {
					return nil, err
				}
				m.BIP32Derivations[hex.EncodeToString(key[1:])] = origin
			}
		}
		outputMaps[i] = m
	}

	return &PSBTDocument{
		UnsignedTx:  unsignedTx,
		GlobalXpubs: globalXpubs,
		InputMaps:   inputMaps,
		OutputMaps:  outputMaps,
	}, nil
}

// PSBTToBase64 encodes binary PSBT bytes into standard Base64 ("cHNidP...").
func PSBTToBase64(psbtBytes []byte) string {
	return base64.StdEncoding.EncodeToString(psbtBytes)
}

// PSBTFromBase64 decodes Base64 PSBT text into raw binary PSBT bytes.
func PSBTFromBase64(b64 string) ([]byte, error) {
	return base64.StdEncoding.DecodeString(strings.TrimSpace(b64))
}

// InspectPSBTForColdVault performs offline binary PSBT inspection against the Cold Vault's zpub,
// verifying input ownership and cryptographically identifying self-change outputs.
func InspectPSBTForColdVault(psbtBytes []byte, identity *AccountIdentity, scanLimit int) (*PSBTInspection, error) {
	if identity == nil {
		return nil, errors.New("psbt: vault identity is required")
	}
	if scanLimit <= 0 {
		scanLimit = 50
	}
	doc, err := ParsePSBT(psbtBytes)
	if err != nil {
		return nil, err
	}
	var totalIn int64
	for i, m := range doc.InputMaps {
		if m.WitnessUTXOValue == nil {
			return nil, fmt.Errorf("psbt: input #%d missing WITNESS_UTXO", i)
		}
		totalIn += *m.WitnessUTXOValue
	}
	var totalOut int64
	for _, outp := range doc.UnsignedTx.Outputs {
		totalOut += outp.ValueSats
	}
	if totalIn < totalOut {
		return nil, fmt.Errorf("psbt: outputs (%d) exceed inputs (%d)", totalOut, totalIn)
	}

	knownSelf := map[string]bool{
		identity.ReceiveAddress0: true,
		identity.ChangeAddress0:  true,
	}
	for idx := uint32(0); idx < uint32(scanLimit); idx++ {
		if a, _, err := DeriveWatchOnlyAddress(identity.AccountZpub, 0, idx); err == nil {
			knownSelf[a] = true
		}
		if a, _, err := DeriveWatchOnlyAddress(identity.AccountZpub, 1, idx); err == nil {
			knownSelf[a] = true
		}
	}
	checkOrigin := func(origin BIP32Origin) {
		if strings.EqualFold(hex.EncodeToString(origin.MasterFingerprint), identity.MasterFingerprintHex) && len(origin.Path) == 5 {
			chain, idx := origin.Path[3], origin.Path[4]
			if chain <= 1 && idx < 10000 {
				if a, _, err := DeriveWatchOnlyAddress(identity.AccountZpub, chain, idx); err == nil {
					knownSelf[a] = true
				}
			}
		}
	}
	for _, m := range doc.InputMaps {
		for _, o := range m.BIP32Derivations {
			checkOrigin(o)
		}
	}
	for _, m := range doc.OutputMaps {
		for _, o := range m.BIP32Derivations {
			checkOrigin(o)
		}
	}

	inspectedOuts := make([]InspectedOutput, len(doc.UnsignedTx.Outputs))
	for i, outp := range doc.UnsignedTx.Outputs {
		addr, ok := ScriptPubKeyToAddress(outp.ScriptPubKey, NetworkMainnet)
		if !ok {
			addr = fmt.Sprintf("UnknownScript(%s)", hex.EncodeToString(outp.ScriptPubKey))
		}
		inspectedOuts[i] = InspectedOutput{
			Address:        addr,
			ValueSats:      outp.ValueSats,
			IsChangeToSelf: knownSelf[addr],
			ScriptType:     DetectScriptType(outp.ScriptPubKey),
		}
	}

	allBelong := true
	signedCount := 0
	for _, m := range doc.InputMaps {
		if len(m.PartialSigs) > 0 || len(m.FinalScriptWitness) > 0 {
			signedCount++
		}
		if len(m.WitnessUTXOScript) == 0 {
			allBelong = false
			continue
		}
		inAddr, ok := ScriptPubKeyToAddress(m.WitnessUTXOScript, NetworkMainnet)
		if !ok || !knownSelf[inAddr] {
			allBelong = false
		}
	}

	return &PSBTInspection{
		InputCount:            len(doc.InputMaps),
		TotalInputSats:        totalIn,
		TotalOutputSats:       totalOut,
		MinerFeeSats:          totalIn - totalOut,
		Outputs:               inspectedOuts,
		SignedInputsCount:     signedCount,
		AllInputsBelongToSelf: allBelong,
	}, nil
}

// SignPSBTOffline signs all matching BIP-84 P2WPKH inputs of a PSBT offline using the master seed.
func SignPSBTOffline(psbtBytes, seed []byte) ([]byte, error) {
	doc, err := ParsePSBT(psbtBytes)
	if err != nil {
		return nil, err
	}
	identity, err := DeriveAccountIdentity(seed)
	if err != nil {
		return nil, err
	}

	for idx := range doc.InputMaps {
		m := &doc.InputMaps[idx]
		if m.WitnessUTXOValue == nil || len(m.WitnessUTXOScript) == 0 {
			return nil, fmt.Errorf("psbt: input #%d missing WITNESS_UTXO", idx)
		}
		sighashType := SighashAll
		if m.SighashType != nil {
			sighashType = *m.SighashType
		}
		if sighashType != SighashAll {
			return nil, fmt.Errorf("psbt: unsupported sighash type %d (only SIGHASH_ALL allowed)", sighashType)
		}

		var matchedChain, matchedIdx uint32
		found := false
		for _, origin := range m.BIP32Derivations {
			if strings.EqualFold(hex.EncodeToString(origin.MasterFingerprint), identity.MasterFingerprintHex) && len(origin.Path) == 5 {
				matchedChain = origin.Path[3]
				matchedIdx = origin.Path[4]
				found = true
				break
			}
		}
		if !found {
		scanLoop:
			for chain := uint32(0); chain <= 1; chain++ {
				for addrIdx := uint32(0); addrIdx < 50; addrIdx++ {
					_, pub, err := DeriveWatchOnlyAddress(identity.AccountZpub, chain, addrIdx)
					if err == nil && bytes.Equal(P2WPKHScriptPubKeyFromPubKey(pub), m.WitnessUTXOScript) {
						matchedChain = chain
						matchedIdx = addrIdx
						found = true
						break scanLoop
					}
				}
			}
		}
		if !found {
			return nil, fmt.Errorf("psbt: input #%d does not belong to this vault's BIP-84 account", idx)
		}

		key, err := DeriveBIP84Key(seed, matchedChain, matchedIdx)
		if err != nil {
			return nil, err
		}
		pubKey, err := key.PublicKeyCompressed()
		if err != nil {
			key.Wipe()
			return nil, err
		}
		pkh := crypto.Hash160(pubKey)
		if !bytes.Equal(P2WPKHScriptPubKey(pkh), m.WitnessUTXOScript) {
			key.Wipe()
			return nil, fmt.Errorf("psbt: input #%d scriptPubKey mismatch at m/84'/0'/0'/%d/%d", idx, matchedChain, matchedIdx)
		}
		sighash, err := BIP143SighashP2WPKH(doc.UnsignedTx, idx, pkh, sighashType)
		if err != nil {
			key.Wipe()
			return nil, err
		}
		sig, err := SignECDSADERWithSighash(sighash, key.PrivateKey, sighashType)
		key.Wipe()
		if err != nil {
			return nil, err
		}
		if !VerifyECDSADERWithSighash(sighash, sig, pubKey) {
			return nil, fmt.Errorf("psbt: offline ECDSA self-verification failed for input #%d", idx)
		}

		if m.PartialSigs == nil {
			m.PartialSigs = make(map[string][]byte)
		}
		m.PartialSigs[hex.EncodeToString(pubKey)] = sig
		m.FinalScriptWitness = [][]byte{sig, pubKey}
	}

	return SerializePSBT(doc)
}

// CombinePSBTs merges partial signatures, BIP-32 origins, and final witnesses from multiple PSBTs
// sharing the exact same GLOBAL_UNSIGNED_TX (BIP-174 Combiner role).
func CombinePSBTs(psbts ...[]byte) ([]byte, error) {
	if len(psbts) == 0 {
		return nil, errors.New("psbt: no PSBTs provided to combine")
	}
	base, err := ParsePSBT(psbts[0])
	if err != nil {
		return nil, fmt.Errorf("psbt: parse base PSBT: %w", err)
	}
	baseLegacy, err := SerializeUnsignedLegacyTx(base.UnsignedTx)
	if err != nil {
		return nil, err
	}

	for pIdx := 1; pIdx < len(psbts); pIdx++ {
		other, err := ParsePSBT(psbts[pIdx])
		if err != nil {
			return nil, fmt.Errorf("psbt: parse PSBT #%d: %w", pIdx, err)
		}
		otherLegacy, err := SerializeUnsignedLegacyTx(other.UnsignedTx)
		if err != nil {
			return nil, err
		}
		if !bytes.Equal(baseLegacy, otherLegacy) {
			return nil, fmt.Errorf("psbt: cannot combine PSBT #%d with different unsigned transaction", pIdx)
		}
		for k, v := range other.GlobalXpubs {
			base.GlobalXpubs[k] = v
		}
		for i := range base.InputMaps {
			dst := &base.InputMaps[i]
			src := other.InputMaps[i]
			if dst.WitnessUTXOValue == nil && src.WitnessUTXOValue != nil {
				v := *src.WitnessUTXOValue
				dst.WitnessUTXOValue = &v
				dst.WitnessUTXOScript = append([]byte(nil), src.WitnessUTXOScript...)
			}
			if len(dst.NonWitnessUTXO) == 0 && len(src.NonWitnessUTXO) > 0 {
				dst.NonWitnessUTXO = append([]byte(nil), src.NonWitnessUTXO...)
			}
			if dst.SighashType == nil && src.SighashType != nil {
				sh := *src.SighashType
				dst.SighashType = &sh
			}
			for pubHex, sig := range src.PartialSigs {
				dst.PartialSigs[pubHex] = append([]byte(nil), sig...)
			}
			for pubHex, origin := range src.BIP32Derivations {
				dst.BIP32Derivations[pubHex] = origin
			}
			if len(dst.FinalScriptWitness) == 0 && len(src.FinalScriptWitness) > 0 {
				dst.FinalScriptWitness = src.FinalScriptWitness
			}
		}
		for i := range base.OutputMaps {
			for pubHex, origin := range other.OutputMaps[i].BIP32Derivations {
				base.OutputMaps[i].BIP32Derivations[pubHex] = origin
			}
		}
	}
	return SerializePSBT(base)
}

// FinalizePSBTToRawTx verifies every input ECDSA signature and produces a broadcast-ready SegWit SignedTx.
func FinalizePSBTToRawTx(signedPSBTBytes []byte) (*SignedTx, error) {
	doc, err := ParsePSBT(signedPSBTBytes)
	if err != nil {
		return nil, err
	}
	var totalIn int64
	for i, m := range doc.InputMaps {
		if m.WitnessUTXOValue == nil {
			return nil, fmt.Errorf("psbt: signed PSBT input #%d missing WITNESS_UTXO", i)
		}
		totalIn += *m.WitnessUTXOValue
	}
	var totalOut int64
	for _, outp := range doc.UnsignedTx.Outputs {
		totalOut += outp.ValueSats
	}
	if totalIn < totalOut {
		return nil, errors.New("psbt: outputs exceed inputs")
	}

	witnesses := make([][][]byte, len(doc.InputMaps))
	for i, m := range doc.InputMaps {
		stack := m.FinalScriptWitness
		if len(stack) == 0 {
			for _, pubHex := range sortedByteMapKeys(m.PartialSigs) {
				pub, err := hex.DecodeString(pubHex)
				if err != nil {
					return nil, err
				}
				stack = [][]byte{m.PartialSigs[pubHex], pub}
				break
			}
		}
		if len(stack) != 2 {
			return nil, fmt.Errorf("psbt: input #%d is unsigned or does not have a 2-item P2WPKH witness", i)
		}
		pubKey := stack[1]
		pkh := crypto.Hash160(pubKey)
		sighash, err := BIP143SighashP2WPKH(doc.UnsignedTx, i, pkh, SighashAll)
		if err != nil {
			return nil, err
		}
		if !VerifyECDSADERWithSighash(sighash, stack[0], pubKey) {
			return nil, fmt.Errorf("psbt: invalid ECDSA signature on input #%d", i)
		}
		witnesses[i] = stack
	}

	return SerializeSignedSegWitTx(doc.UnsignedTx, witnesses, totalIn-totalOut)
}

func writePSBTKeyVal(out *bytes.Buffer, key, val []byte) {
	crypto.WriteCompactSize(out, uint64(len(key)))
	out.Write(key)
	crypto.WriteCompactSize(out, uint64(len(val)))
	out.Write(val)
}

func encodeBIP32Origin(o BIP32Origin) []byte {
	var buf bytes.Buffer
	buf.Write(o.MasterFingerprint[:4])
	for _, p := range o.Path {
		_ = binary.Write(&buf, binary.LittleEndian, p)
	}
	return buf.Bytes()
}

func decodeBIP32Origin(b []byte) (BIP32Origin, error) {
	if len(b) < 4 || (len(b)-4)%4 != 0 {
		return BIP32Origin{}, fmt.Errorf("psbt: invalid BIP-32 origin byte length %d", len(b))
	}
	fp := make([]byte, 4)
	copy(fp, b[:4])
	count := (len(b) - 4) / 4
	path := make([]uint32, count)
	for i := 0; i < count; i++ {
		path[i] = binary.LittleEndian.Uint32(b[4+i*4 : 8+i*4])
	}
	return BIP32Origin{MasterFingerprint: fp, Path: path}, nil
}

func parseWitnessStack(raw []byte) ([][]byte, error) {
	pos := 0
	count, next, err := crypto.ReadCompactSize(raw, pos)
	if err != nil {
		return nil, err
	}
	pos = next
	stack := make([][]byte, 0, count)
	for i := uint64(0); i < count; i++ {
		itemLen, itemPos, err := crypto.ReadCompactSize(raw, pos)
		if err != nil {
			return nil, err
		}
		pos = itemPos
		if pos+int(itemLen) > len(raw) {
			return nil, errors.New("psbt: truncated witness item")
		}
		item := make([]byte, itemLen)
		copy(item, raw[pos:pos+int(itemLen)])
		pos += int(itemLen)
		stack = append(stack, item)
	}
	return stack, nil
}

func sortedMapKeys(m map[string]BIP32Origin) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

func sortedByteMapKeys(m map[string][]byte) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}
