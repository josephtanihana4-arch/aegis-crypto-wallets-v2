package crypto

import (
	"bytes"
	"crypto/rand"
	"encoding/hex"
	"math/big"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func loadTestBIP39(t *testing.T) {
	t.Helper()
	if IsBIP39Loaded() {
		return
	}
	raw, err := os.ReadFile(filepath.Join("..", "..", "assets", "bip39_english.txt"))
	if err != nil {
		t.Fatalf("failed to load bip39_english.txt: %v", err)
	}
	if err := LoadBIP39Wordlist(string(raw)); err != nil {
		t.Fatalf("LoadBIP39Wordlist failed: %v", err)
	}
}

func TestRIPEMD160Vectors(t *testing.T) {
	vectors := []struct {
		in   string
		want string
	}{
		{"", "9c1185a5c5e9fc54612808977ee8f548b2258d31"},
		{"a", "0bdc9d2d256b3ee9daae347be6f4dc835a467ffe"},
		{"abc", "8eb208f7e05d987a9b044a8e98c6b087f15a0bfc"},
		{"message digest", "5d0689ef49d2fae572b881b123a85ffa21595f36"},
		{"abcdefghijklmnopqrstuvwxyz", "f71c27109c692c1b56bbdceb5b9d2865b3708dbc"},
		{"abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq", "12a053384a9c0c88e405a06c27dcf49ada62eb2b"},
		{"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789", "b0e20b6e3116640286ed3a87a5713079b21f5189"},
		{strings.Repeat("1234567890", 8), "9b752e45573d4b39f4dbd3323cab82bf63326bfb"},
	}
	for _, tc := range vectors {
		got := RIPEMD160([]byte(tc.in))
		if hex.EncodeToString(got[:]) != tc.want {
			t.Errorf("RIPEMD160(%q) = %x, want %s", tc.in, got, tc.want)
		}
		// Verify streaming writes in small chunks match single-shot digest.
		h := NewRIPEMD160()
		b := []byte(tc.in)
		for i := 0; i < len(b); i += 3 {
			end := i + 3
			if end > len(b) {
				end = len(b)
			}
			_, _ = h.Write(b[i:end])
		}
		if hex.EncodeToString(h.Sum(nil)) != tc.want {
			t.Errorf("streaming RIPEMD160(%q) mismatch", tc.in)
		}
	}
}

func TestKeccak256AndScryptVectors(t *testing.T) {
	keccakCases := []struct {
		in   string
		want string
	}{
		{"", "c5d2460186f7233c927e7db2dcc703c0e500b653ca82273b7bfad8045d85a470"},
		{"abc", "4e03657aea45a94fc7d47ba826c8d667c0d1e6e33a64a036ec44f58fa12d6c45"},
		{"testing", "5f16f4c7f149ac4f9510d9cf8cf384038ad348b3bcdc01915f95de12df9d1b02"},
	}
	for _, tc := range keccakCases {
		got := Keccak256([]byte(tc.in))
		if hex.EncodeToString(got) != tc.want {
			t.Errorf("Keccak256(%q) = %x, want %s", tc.in, got, tc.want)
		}
	}

	// RFC 7914 Section 12 official Scrypt vector #1: scrypt("", "", 16, 1, 1, 64)
	dk, err := Scrypt([]byte(""), []byte(""), 16, 1, 1, 64)
	if err != nil {
		t.Fatalf("Scrypt failed: %v", err)
	}
	wantScrypt := "77d6576238657b203b19ca42c18a0497f16b4844e3074ae8dfdffa3fede21442fcd0069ded0948f8326a753a0fc81f17e8d3e0fb2e0d3628cf35e20c38d18906"
	if hex.EncodeToString(dk) != wantScrypt {
		t.Errorf("Scrypt RFC 7914 vector mismatch:\ngot:  %x\nwant: %s", dk, wantScrypt)
	}

	// RFC 7914 Vector #2: scrypt("password", "NaCl", 1024, 8, 16, 64)
	dk2, err := Scrypt([]byte("password"), []byte("NaCl"), 1024, 8, 16, 64)
	if err != nil {
		t.Fatalf("Scrypt vector #2 failed: %v", err)
	}
	wantScrypt2 := "fdbabe1c9d3472007856e7190d01e9fe7c6ad7cbc8237830e77376634b3731622eaf30d92e22a3886ff109279d9830dac727afb94a83ee6d8360cbdfa2cc0640"
	if hex.EncodeToString(dk2) != wantScrypt2 {
		t.Errorf("Scrypt vector #2 mismatch:\ngot:  %x\nwant: %s", dk2, wantScrypt2)
	}
}

func TestHashesBase58AndCompactSize(t *testing.T) {
	// DoubleSHA256("hello")
	gotD := DoubleSHA256([]byte("hello"))
	wantD := "9595c9df90075148eb06860365df33584b75bff782a510c6cd4883a419833d50"
	if hex.EncodeToString(gotD) != wantD {
		t.Errorf("DoubleSHA256(hello) = %x, want %s", gotD, wantD)
	}

	// Hash160 of Satoshi's Genesis pubkey -> 1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa
	genesisPubHex := "04678afdb0fe5548271967f1a67130b7105cd6a828e03909a67962e0ea1f61deb649f6bc3f4cef38c4f35504e51ec112de5c384df7ba0b8d578a4c702b6bf11d5f"
	genesisPub, _ := hex.DecodeString(genesisPubHex)
	h160 := Hash160(genesisPub)
	addr := Base58CheckEncode(append([]byte{0x00}, h160...))
	if addr != "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa" {
		t.Errorf("Genesis P2PKH = %s, want 1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", addr)
	}
	decoded, err := Base58CheckDecode(addr)
	if err != nil || decoded[0] != 0x00 || !bytes.Equal(decoded[1:], h160) {
		t.Fatalf("Base58CheckDecode mismatch: err=%v", err)
	}
	if _, err := Base58CheckDecode("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNb"); err == nil {
		t.Error("expected Base58CheckDecode to reject bad checksum")
	}

	// Base58 leading zero preservation (Solana System Program 32 zero bytes -> 32 '1's)
	sysProg := Base58Encode(make([]byte, 32))
	if sysProg != strings.Repeat("1", 32) {
		t.Errorf("Base58(32 zeros) = %q", sysProg)
	}
	sysDec, err := Base58Decode(sysProg)
	if err != nil || len(sysDec) != 32 {
		t.Errorf("Base58Decode(32 ones) failed: len=%d err=%v", len(sysDec), err)
	}

	// BIP-340 TaggedHash
	th := TaggedHash("BIP0340/challenge", []byte("test"))
	if len(th) != 32 || bytes.Equal(th[:], make([]byte, 32)) {
		t.Error("unexpected zero TaggedHash")
	}

	// CompactSize round-trip across all boundaries
	for _, n := range []uint64{0, 1, 252, 253, 65535, 65536, 0xffffffff, 0x100000000} {
		var buf bytes.Buffer
		WriteCompactSize(&buf, n)
		gotN, next, err := ReadCompactSize(buf.Bytes(), 0)
		if err != nil || gotN != n || next != buf.Len() {
			t.Errorf("CompactSize(%d) round-trip failed: got=%d next=%d err=%v", n, gotN, next, err)
		}
	}
}

func TestBech32AndBech32mVectors(t *testing.T) {
	// Official BIP-173 & BIP-350 SegWit vectors
	valid := []struct {
		addr   string
		hrp    string
		ver    byte
		enc    Bech32Encoding
		progLn int
	}{
		{"BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4", "bc", 0, EncodingBech32, 20},
		{"bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", "bc", 0, EncodingBech32, 20},
		{"tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7", "tb", 0, EncodingBech32, 32},
		{"bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", "bc", 1, EncodingBech32m, 32},
		{"tb1pqqqqp399et2xygdj5xreqhjjvcmzhxw4aywxecjdzew6hylgvsesf3hn0c", "tb", 1, EncodingBech32m, 32},
		{"bc1pw508d6qejxtdg4y5r3zarvary0c5xw7kw508d6qejxtdg4y5r3zarvary0c5xw7kt5nd6y", "bc", 1, EncodingBech32m, 40},
	}
	for _, tc := range valid {
		if tc.ver == 1 && tc.progLn == 40 {
			// Skip strict v1 32-byte Taproot rule for the 40-byte BIP-350 non-Taproot vector:
			// verify raw Bech32m decode succeeds instead.
			hrp, data5, enc, err := Bech32Decode(tc.addr)
			if err != nil || hrp != tc.hrp || enc != EncodingBech32m || data5[0] != 1 {
				t.Errorf("Bech32Decode(%s) failed: hrp=%s enc=%v err=%v", tc.addr, hrp, enc, err)
			}
			continue
		}
		dec, err := DecodeSegWitAddress(tc.addr)
		if err != nil {
			t.Fatalf("DecodeSegWitAddress(%s) failed: %v", tc.addr, err)
		}
		if dec.HRP != tc.hrp || dec.WitnessVersion != tc.ver || dec.Encoding != tc.enc || len(dec.WitnessProgram) != tc.progLn {
			t.Errorf("DecodeSegWitAddress(%s) mismatch: %+v", tc.addr, dec)
		}
		reenc, err := EncodeSegWitAddress(dec.HRP, dec.WitnessVersion, dec.WitnessProgram)
		if err != nil || reenc != strings.ToLower(tc.addr) {
			t.Errorf("EncodeSegWitAddress roundtrip mismatch: got=%s want=%s err=%v", reenc, strings.ToLower(tc.addr), err)
		}
	}

	// Invalid vectors (mixed case, v0 with Bech32m, v1 with Bech32, invalid checksum)
	invalid := []string{
		"bc1qCr8te4kr609gcawutmrza0j4xv80jy8z306fyu",                     // mixed case
		"bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyv",                     // bad checksum
		"bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqh2y7hd", // v1 encoded with BIP-173 bech32 instead of bech32m
		"bc1zw508d6qejxtdg4y5r3zarvaryvqyzf3du",                          // invalid program
		"bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t5",                     // wrong checksum
	}
	for _, bad := range invalid {
		if _, err := DecodeSegWitAddress(bad); err == nil {
			t.Errorf("expected DecodeSegWitAddress(%q) to fail", bad)
		}
	}
}

func TestSecp256k1ArithmeticECDSAAndTaproot(t *testing.T) {
	// Generator G must be on curve, 2G == G+G, and N*G == infinity.
	g := Generator()
	if !g.IsOnCurve() {
		t.Fatal("secp256k1 generator G is not on curve")
	}
	g2a := PointDouble(g)
	g2b := PointAdd(g, g)
	g2c := ScalarBaseMult(big.NewInt(2))
	if g2a.X.Cmp(g2b.X) != 0 || g2a.Y.Cmp(g2b.Y) != 0 || g2a.X.Cmp(g2c.X) != 0 {
		t.Fatal("2G != G+G != ScalarBaseMult(2)")
	}
	if !ScalarBaseMult(Secp256k1N).IsInfinity() {
		t.Fatal("N * G must be point at infinity")
	}

	// Official BIP-143 RFC 6979 low-S DER signature exact byte-for-byte verification!
	sighash, _ := hex.DecodeString("c37af31116d1b27caf68aae9e3ac82f1477929014d5b917657d0eb49478cb670")
	privKey, _ := hex.DecodeString("619c335025c7f4012e556c2a58b2506e30b8511b53ade95ea316fd8c3286feb9")
	wantPub := "025476c2e83188368da1ff3e292e7acafcdb3566bb0ad253f62fc70f07aeee6357"
	wantDER := "304402203609e17b84f6a7d30c80bfa610b5b4542f32a8a0d5447a12fb1366d7f01cc44a0220573a954c4518331561406f90300e8f3358f51928d43c212a8caed02de67eebee"

	pub, err := PrivateKeyToCompressedPubKey(privKey)
	if err != nil {
		t.Fatalf("PrivateKeyToCompressedPubKey failed: %v", err)
	}
	if hex.EncodeToString(pub) != wantPub {
		t.Fatalf("compressed pubkey = %x, want %s", pub, wantPub)
	}

	// Uncompressed & compressed parse roundtrip
	pt, err := ParsePubKey(pub)
	if err != nil {
		t.Fatalf("ParsePubKey(compressed) failed: %v", err)
	}
	uncomp, err := pt.SerializeUncompressed()
	if err != nil || len(uncomp) != 65 || uncomp[0] != 0x04 {
		t.Fatalf("SerializeUncompressed failed: %v", err)
	}
	pt2, err := ParsePubKey(uncomp)
	if err != nil || pt2.X.Cmp(pt.X) != 0 || pt2.Y.Cmp(pt.Y) != 0 {
		t.Fatal("ParsePubKey(uncompressed) mismatch")
	}

	sig, err := SignECDSA(sighash, privKey)
	if err != nil {
		t.Fatalf("SignECDSA failed: %v", err)
	}
	if sig.S.Cmp(Secp256k1HalfN) > 0 {
		t.Fatal("ECDSA signature S is not canonical low-S")
	}
	der := sig.EncodeDER()
	if hex.EncodeToString(der) != wantDER {
		t.Fatalf("RFC 6979 DER mismatch:\ngot:  %x\nwant: %s", der, wantDER)
	}
	parsedSig, err := DecodeDERSignature(der)
	if err != nil {
		t.Fatalf("DecodeDERSignature failed: %v", err)
	}
	if !VerifyECDSA(sighash, parsedSig, pub) {
		t.Fatal("VerifyECDSA failed for valid signature")
	}
	tampered := append([]byte{}, sighash...)
	tampered[0] ^= 0x01
	if VerifyECDSA(tampered, parsedSig, pub) {
		t.Fatal("VerifyECDSA unexpectedly succeeded on tampered digest")
	}

	// BIP-340 Schnorr sign/verify & BIP-341 Taproot key tweak consistency
	tweakedPriv, err := TaprootTweakPrivKey(privKey, nil)
	if err != nil {
		t.Fatalf("TaprootTweakPrivKey failed: %v", err)
	}
	tweakedPubX, _, err := TaprootTweakPubKey(pub, nil)
	if err != nil {
		t.Fatalf("TaprootTweakPubKey failed: %v", err)
	}
	ptFromPriv, err := ScalarBaseMultBytes(tweakedPriv)
	if err != nil {
		t.Fatalf("ScalarBaseMultBytes(tweakedPriv) failed: %v", err)
	}
	ptX, _ := ptFromPriv.SerializeXOnly()
	if !bytes.Equal(ptX, tweakedPubX) {
		t.Fatalf("Taproot tweaked privkey pub X %x != tweaked pub X %x", ptX, tweakedPubX)
	}
	aux := make([]byte, 32)
	schnorrSig, err := SignSchnorrBIP340(sighash, tweakedPriv, aux)
	if err != nil {
		t.Fatalf("SignSchnorrBIP340 failed: %v", err)
	}
	if !VerifySchnorrBIP340(sighash, schnorrSig, tweakedPubX) {
		t.Fatal("VerifySchnorrBIP340 failed on valid signature")
	}
	if VerifySchnorrBIP340(tampered, schnorrSig, tweakedPubX) {
		t.Fatal("VerifySchnorrBIP340 accepted tampered message")
	}
}

func TestBIP39AndBIP32AndSLIP0010Vectors(t *testing.T) {
	loadTestBIP39(t)

	// Official BIP-39 all-zero 128-bit entropy test vector
	zeroEntropy := make([]byte, 16)
	mnemonic, err := EntropyToMnemonic(zeroEntropy)
	if err != nil {
		t.Fatalf("EntropyToMnemonic failed: %v", err)
	}
	wantMnemonic := "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
	if mnemonic != wantMnemonic {
		t.Fatalf("mnemonic = %q, want %q", mnemonic, wantMnemonic)
	}
	if !ValidateMnemonic(mnemonic) {
		t.Fatal("ValidateMnemonic returned false for official vector")
	}
	if ValidateMnemonic("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon") {
		t.Fatal("ValidateMnemonic accepted invalid checksum")
	}
	recEnt, err := MnemonicToEntropy(mnemonic)
	if err != nil || !bytes.Equal(recEnt, zeroEntropy) {
		t.Fatalf("MnemonicToEntropy mismatch: err=%v ent=%x", err, recEnt)
	}

	// Test all supported BIP-39 lengths: 12, 15, 18, 21, 24
	for _, wc := range []int{12, 15, 18, 21, 24} {
		m, err := GenerateMnemonic(wc)
		if err != nil {
			t.Fatalf("GenerateMnemonic(%d) failed: %v", wc, err)
		}
		if len(strings.Fields(m)) != wc || !ValidateMnemonic(m) {
			t.Fatalf("invalid generated %d-word mnemonic", wc)
		}
	}

	// Official PBKDF2-HMAC-SHA512 seed vector
	seed, err := MnemonicToSeed(wantMnemonic, "")
	if err != nil {
		t.Fatalf("MnemonicToSeed failed: %v", err)
	}
	wantSeed := "5eb00bbddcf069084889a8ab9155568165f5c453ccb85e70811aaed6f6da5fc19a5ac40b389cd370d086206dec8aa6c43daea6690f20ad3d8d48b2d2ce9e38e4"
	if hex.EncodeToString(seed) != wantSeed {
		t.Fatalf("BIP-39 seed mismatch:\ngot:  %x\nwant: %s", seed, wantSeed)
	}

	// Official BIP-84 mainnet vector: zpub + bc1q receive0, receive1, change0
	account, err := DerivePath(seed, "m/84'/0'/0'")
	if err != nil {
		t.Fatalf("DerivePath m/84'/0'/0' failed: %v", err)
	}
	defer account.Wipe()
	extPub, err := account.ToExtendedPublicKey(VersionMainnetZpub)
	if err != nil {
		t.Fatalf("ToExtendedPublicKey failed: %v", err)
	}
	zpub, err := extPub.Serialize(VersionMainnetZpub)
	if err != nil {
		t.Fatalf("zpub Serialize failed: %v", err)
	}
	wantZpub := "zpub6rFR7y4Q2AijBEqTUquhVz398htDFrtymD9xYYfG1m4wAcvPhXNfE3EfH1r1ADqtfSdVCToUG868RvUUkgDKf31mGDtKsAYz2oz2AGutZYs"
	if zpub != wantZpub {
		t.Fatalf("BIP-84 zpub = %s, want %s", zpub, wantZpub)
	}

	// Watch-only public derivation from zpub must match private derivation!
	parsedZpub, err := DeserializeExtendedPublicKey(zpub)
	if err != nil {
		t.Fatalf("DeserializeExtendedPublicKey failed: %v", err)
	}
	extChain, _ := parsedZpub.DeriveChildPublic(0)
	recv0Pub, _ := extChain.DeriveChildPublic(0)
	recv1Pub, _ := extChain.DeriveChildPublic(1)
	intChain, _ := parsedZpub.DeriveChildPublic(1)
	chg0Pub, _ := intChain.DeriveChildPublic(0)

	addr0, _ := EncodeSegWitAddress("bc", 0, Hash160(recv0Pub.PublicKey))
	addr1, _ := EncodeSegWitAddress("bc", 0, Hash160(recv1Pub.PublicKey))
	chg0, _ := EncodeSegWitAddress("bc", 0, Hash160(chg0Pub.PublicKey))
	if addr0 != "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu" {
		t.Errorf("BIP-84 recv0 = %s", addr0)
	}
	if addr1 != "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g" {
		t.Errorf("BIP-84 recv1 = %s", addr1)
	}
	if chg0 != "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el" {
		t.Errorf("BIP-84 change0 = %s", chg0)
	}

	// Extended private key serialize/deserialize roundtrip
	zprv, err := account.Serialize(VersionMainnetZprv)
	if err != nil {
		t.Fatalf("zprv Serialize failed: %v", err)
	}
	deserPriv, ver, err := DeserializeExtendedPrivateKey(zprv)
	if err != nil || ver != VersionMainnetZprv || !bytes.Equal(deserPriv.PrivateKey, account.PrivateKey) {
		t.Fatalf("zprv roundtrip mismatch: err=%v ver=%x", err, ver)
	}
	deserPriv.Wipe()

	// Official Solana SLIP-0010 m/44'/501'/0'/0' Phantom / Solana CLI vector
	solKey, err := Slip10Ed25519DerivePath(seed, "m/44'/501'/0'/0'")
	if err != nil {
		t.Fatalf("Slip10Ed25519DerivePath failed: %v", err)
	}
	defer solKey.Wipe()
	if hex.EncodeToString(solKey.PrivateSeed) != "37df573b3ac4ad5b522e064e25b63ea16bcbe79d449e81a0268d1047948bb445" {
		t.Errorf("Solana private seed = %x", solKey.PrivateSeed)
	}
	solPub := solKey.Ed25519PublicKey()
	if hex.EncodeToString(solPub) != "f036276246a75b9de3349ed42b15e232f6518fc20f5fcd4f1d64e81f9bd258f7" {
		t.Errorf("Solana pubkey = %x", solPub)
	}
	if Base58Encode(solPub) != "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk" {
		t.Errorf("Solana address = %s, want HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", Base58Encode(solPub))
	}
}

func TestTrustWalletKeystoreVaultAndPasskey(t *testing.T) {
	mnemonic := "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
	password := "AegisStrongPassword2027!"

	// 1. Trust Wallet V3 AES-128-CTR + Scrypt + Keccak-256 MAC (Android TrustWalletKeystore parity)
	ctrJSON, err := EncryptTrustWalletV3(mnemonic, password, KeystoreOptions{
		WalletName: "Main_Wallet_1",
		Cipher:     CipherAES128CTR,
		KDF:        KDFScrypt,
		ScryptN:    1024,
		ScryptR:    8,
		ScryptP:    1,
		BTCAddress: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
		SOLAddress: "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk",
	})
	if err != nil {
		t.Fatalf("EncryptTrustWalletV3(CTR+scrypt) failed: %v", err)
	}
	if !strings.Contains(ctrJSON, `"cipher": "aes-128-ctr"`) || !strings.Contains(ctrJSON, `"kdf": "scrypt"`) {
		t.Fatalf("unexpected CTR keystore JSON: %s", ctrJSON)
	}
	decCTR, err := DecryptTrustWalletV3(ctrJSON, password)
	if err != nil {
		t.Fatalf("DecryptTrustWalletV3(CTR) failed: %v", err)
	}
	if decCTR.Mnemonic != mnemonic || decCTR.Name != "Main_Wallet_1" || len(decCTR.Accounts) != 2 {
		t.Fatalf("decrypted CTR keystore mismatch: %+v", decCTR)
	}
	if _, err := DecryptTrustWalletV3(ctrJSON, "WrongPassword!"); err == nil {
		t.Fatal("expected wrong password to fail CTR MAC check")
	}

	// 2. Trust Wallet V3 AES-256-GCM + PBKDF2-HMAC-SHA256
	gcmJSON, err := EncryptTrustWalletV3(mnemonic, password, KeystoreOptions{
		WalletName:       "Desktop_GCM_Vault",
		Cipher:           CipherAES256GCM,
		KDF:              KDFPBKDF2,
		PBKDF2Iterations: 10000,
		BTCAddress:       "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
	})
	if err != nil {
		t.Fatalf("EncryptTrustWalletV3(GCM+pbkdf2) failed: %v", err)
	}
	decGCM, err := DecryptTrustWalletV3(gcmJSON, password)
	if err != nil || decGCM.Mnemonic != mnemonic {
		t.Fatalf("DecryptTrustWalletV3(GCM) failed: err=%v got=%+v", err, decGCM)
	}
	if _, err := DecryptTrustWalletV3(gcmJSON, "WrongPassword!"); err == nil {
		t.Fatal("expected wrong password to fail GCM auth tag")
	}

	// 3. AesVaultCrypto PIN vault roundtrip
	blob, err := EncryptVaultBlob([]byte(mnemonic), "847291", 10000)
	if err != nil {
		t.Fatalf("EncryptVaultBlob failed: %v", err)
	}
	plain, err := DecryptVaultBlob(blob, "847291")
	if err != nil || string(plain) != mnemonic {
		t.Fatalf("DecryptVaultBlob failed: err=%v plain=%q", err, string(plain))
	}
	if _, err := DecryptVaultBlob(blob, "000000"); err == nil {
		t.Fatal("expected wrong PIN to fail AesVaultCrypto decryption")
	}

	// 4. Passkey vault sealing roundtrip & AAD tamper detection
	prf := make([]byte, 32)
	_, _ = rand.Read(prf)
	meta := PasskeyMetadata{
		RPID:         "aegiswallet.app",
		CredentialID: "cred_desktop_001",
		UserHandle:   "user_aegis_main",
	}
	sealed, err := SealVaultWithPasskey([]byte(mnemonic), prf, meta)
	if err != nil {
		t.Fatalf("SealVaultWithPasskey failed: %v", err)
	}
	unsealed, err := UnsealVaultWithPasskey(sealed, prf)
	if err != nil || string(unsealed) != mnemonic {
		t.Fatalf("UnsealVaultWithPasskey failed: err=%v", err)
	}
	// Mutating RPID must fail GCM AAD authentication
	sealedTampered := *sealed
	sealedTampered.Metadata.RPID = "evil.example"
	if _, err := UnsealVaultWithPasskey(&sealedTampered, prf); err == nil {
		t.Fatal("expected tampered Passkey RPID to fail AAD verification")
	}
}
