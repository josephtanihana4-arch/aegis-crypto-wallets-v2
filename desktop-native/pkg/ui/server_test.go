package ui

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"aegis-wallet-native/pkg/bitcoin"
	"aegis-wallet-native/pkg/crypto"
	"aegis-wallet-native/pkg/network"
	"aegis-wallet-native/pkg/vault"
)

func setupTestServer(t *testing.T) (*Server, *vault.Manager) {
	t.Helper()
	if !crypto.IsBIP39Loaded() {
		raw, err := os.ReadFile(filepath.Join("..", "..", "assets", "bip39_english.txt"))
		if err != nil {
			t.Fatalf("read bip39: %v", err)
		}
		if err := crypto.LoadBIP39Wordlist(string(raw)); err != nil {
			t.Fatalf("load bip39: %v", err)
		}
	}
	mgr, err := vault.OpenOrCreate(filepath.Join(t.TempDir(), "state.json"), vault.ModeHotWallet)
	if err != nil {
		t.Fatalf("OpenOrCreate: %v", err)
	}
	_, err = mgr.ImportMnemonic("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about", "", "UI Test Vault", vault.ModeHotWallet)
	if err != nil {
		t.Fatalf("ImportMnemonic: %v", err)
	}
	mockSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case strings.HasSuffix(r.URL.Path, "/v1/fees/recommended"):
			_, _ = w.Write([]byte(`{"fastestFee":15,"halfHourFee":10,"hourFee":5,"economyFee":3,"minimumFee":1}`))
		case strings.HasSuffix(r.URL.Path, "/v1/payment-methods"):
			_, _ = w.Write([]byte(`{"data":{"paymentMethods":[{"key":"applepay","displayName":"Apple Pay","minimumAmount":"5.00","minimumCurrency":"USD","status":"AVAILABLE"}]}}`))
		case strings.Contains(r.URL.Path, "/exchange-amount/"):
			_, _ = w.Write([]byte(`{"estimatedAmount":5.5,"transactionSpeedForecast":"10"}`))
		case r.URL.Path == "/coingecko":
			_, _ = w.Write([]byte(`{"bitcoin":{"usd":95000},"solana":{"usd":200}}`))
		default:
			_, _ = w.Write([]byte(`[]`))
		}
	}))
	t.Cleanup(mockSrv.Close)

	btcClient := network.NewBitcoinClient(mockSrv.Client())
	btcClient.EsploraBases = []string{mockSrv.URL}
	btcClient.BlockchainInfoBase = ""
	solClient := network.NewSolanaRPCClient(mockSrv.Client())
	solClient.Endpoints = []string{mockSrv.URL}
	rampClient := network.NewRampClient(mockSrv.Client())
	rampClient.PayMeGateRelayURL = mockSrv.URL
	rampClient.ChangeNOWBaseURL = mockSrv.URL
	rampClient.CoinGeckoURL = mockSrv.URL + "/coingecko"

	srv := NewServer(mgr, btcClient, solClient, rampClient, []byte{0x89, 0x50, 0x4e, 0x47})
	return srv, mgr
}

func doReq(t *testing.T, h http.Handler, method, target string, body any) *httptest.ResponseRecorder {
	t.Helper()
	var buf bytes.Buffer
	if body != nil {
		if err := json.NewEncoder(&buf).Encode(body); err != nil {
			t.Fatalf("encode req: %v", err)
		}
	}
	req := httptest.NewRequest(method, target, &buf)
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func TestUIServerDashboardAndEndToEndEndpoints(t *testing.T) {
	srv, _ := setupTestServer(t)
	h := srv.Handler()

	// 1. Dashboard HTML & /api/state
	rec := doReq(t, h, http.MethodGet, "/", nil)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "Aegis Crypto Wallet") {
		t.Fatalf("GET / failed: %d", rec.Code)
	}
	rec = doReq(t, h, http.MethodGet, "/api/state", nil)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu") {
		t.Fatalf("GET /api/state failed: %d %s", rec.Code, rec.Body.String())
	}

	// 2. /api/send/verify (0 balance DENIED, sufficient balance APPROVED)
	zero := int64(0)
	rec = doReq(t, h, http.MethodPost, "/api/send/verify", map[string]any{
		"asset":         "BTC",
		"recipient":     "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0",
		"amountDecimal": "0.001",
		"availableSats": zero,
	})
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "DENIED_ZERO_BALANCE") {
		t.Fatalf("expected zero balance deny: %s", rec.Body.String())
	}
	sufficient := int64(500_000)
	rec = doReq(t, h, http.MethodPost, "/api/send/verify", map[string]any{
		"asset":         "BTC",
		"recipient":     "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0",
		"amountDecimal": "0.001",
		"availableSats": sufficient,
	})
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"approved":true`) {
		t.Fatalf("expected sufficient balance approval: %s", rec.Body.String())
	}

	// 3. PSBT full pipeline via REST: build -> inspect -> sign -> finalize
	buildRec := doReq(t, h, http.MethodPost, "/api/psbt/build", map[string]any{
		"recipient":       "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0",
		"amountSats":      100_000,
		"feeRateSatPerVb": 10,
		"utxos": []bitcoin.UTXO{{
			TxID:            strings.Repeat("ab", 32),
			Vout:            0,
			ValueSats:       500_000,
			Confirmed:       true,
			DerivationChain: 0,
			DerivationIndex: 0,
		}},
	})
	if buildRec.Code != http.StatusOK {
		t.Fatalf("/api/psbt/build failed: %d %s", buildRec.Code, buildRec.Body.String())
	}
	var built struct {
		PSBTBase64 string `json:"psbtBase64"`
		FirstQRSVG string `json:"firstQrSvg"`
	}
	_ = json.Unmarshal(buildRec.Body.Bytes(), &built)
	if !strings.HasPrefix(built.PSBTBase64, "cHNidP") || !strings.HasPrefix(built.FirstQRSVG, "<svg ") {
		t.Fatalf("unexpected PSBT build response")
	}

	signRec := doReq(t, h, http.MethodPost, "/api/psbt/sign", map[string]any{"psbt": built.PSBTBase64})
	if signRec.Code != http.StatusOK {
		t.Fatalf("/api/psbt/sign failed: %d %s", signRec.Code, signRec.Body.String())
	}
	var signedResp struct {
		SignedPSBTBase64 string `json:"signedPsbtBase64"`
	}
	_ = json.Unmarshal(signRec.Body.Bytes(), &signedResp)

	finRec := doReq(t, h, http.MethodPost, "/api/psbt/finalize", map[string]any{"psbt": signedResp.SignedPSBTBase64})
	if finRec.Code != http.StatusOK || !strings.Contains(finRec.Body.String(), "020000000001") {
		t.Fatalf("/api/psbt/finalize failed: %d %s", finRec.Code, finRec.Body.String())
	}

	// 4. Solana TX build & Ed25519 sign via REST
	solRec := doReq(t, h, http.MethodPost, "/api/solana/build", map[string]any{
		"recipient":       "11111111111111111111111111111111",
		"amountSol":       "0.25",
		"memo":            "Desktop Test",
		"recentBlockhash": "4vJ9JU1bJJE96FWSJKvHsmmFADCg4gpZQff4P3bkLKi",
		"sign":            true,
	})
	if solRec.Code != http.StatusOK || !strings.Contains(solRec.Body.String(), "wireBase64") {
		t.Fatalf("/api/solana/build failed: %d %s", solRec.Code, solRec.Body.String())
	}

	// 5. Air-Gap encode & decode roundtrip
	encRec := doReq(t, h, http.MethodPost, "/api/airgap/encode", map[string]any{"type": "watch_pairing"})
	if encRec.Code != http.StatusOK {
		t.Fatalf("/api/airgap/encode failed: %d %s", encRec.Code, encRec.Body.String())
	}
	var encOut struct {
		Frames []string `json:"frames"`
	}
	_ = json.Unmarshal(encRec.Body.Bytes(), &encOut)
	decRec := doReq(t, h, http.MethodPost, "/api/airgap/decode", map[string]any{"frames": encOut.Frames})
	if decRec.Code != http.StatusOK || !strings.Contains(decRec.Body.String(), "WATCH_PAIRING") {
		t.Fatalf("/api/airgap/decode failed: %d %s", decRec.Code, decRec.Body.String())
	}

	// 6. Ramp quote, Keystore export, HD derive
	if r := doReq(t, h, http.MethodGet, "/api/ramp/quote?from=btc&to=sol&amount=0.1", nil); r.Code != http.StatusOK || !strings.Contains(r.Body.String(), "moonPayBuyBtcUrl") {
		t.Fatalf("/api/ramp/quote failed: %d %s", r.Code, r.Body.String())
	}
	if r := doReq(t, h, http.MethodPost, "/api/keystore/export", map[string]any{"password": "BackupPassword123!", "cipher": "aes-256-gcm", "kdf": "pbkdf2"}); r.Code != http.StatusOK || !strings.Contains(r.Body.String(), "aes-256-gcm") {
		t.Fatalf("/api/keystore/export failed: %d %s", r.Code, r.Body.String())
	}
	if r := doReq(t, h, http.MethodPost, "/api/wallet/derive", map[string]any{"chain": "BTC"}); r.Code != http.StatusOK || !strings.Contains(r.Body.String(), "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g") {
		t.Fatalf("/api/wallet/derive failed: %d %s", r.Code, r.Body.String())
	}
}
