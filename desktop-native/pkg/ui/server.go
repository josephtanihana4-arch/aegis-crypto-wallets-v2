package ui

import (
	"context"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/http"
	"runtime"
	"strconv"
	"strings"
	"time"

	"aegis-wallet-native/pkg/airgap"
	"aegis-wallet-native/pkg/bitcoin"
	"aegis-wallet-native/pkg/crypto"
	"aegis-wallet-native/pkg/network"
	"aegis-wallet-native/pkg/solana"
	"aegis-wallet-native/pkg/vault"
)

const AppVersion = "1.52.0"

// Server exposes the native desktop dashboard and local JSON REST API.
type Server struct {
	Vault   *vault.Manager
	Bitcoin *network.BitcoinClient
	Solana  *network.SolanaRPCClient
	Ramp    *network.RampClient
	LogoPNG []byte

	startedAt time.Time
	htmlCache string
	mux       *http.ServeMux
}

// NewServer constructs a fully wired native desktop HTTP server.
func NewServer(v *vault.Manager, btc *network.BitcoinClient, sol *network.SolanaRPCClient, ramp *network.RampClient, logoPNG []byte) *Server {
	if btc == nil {
		btc = network.NewBitcoinClient(nil)
	}
	if sol == nil {
		sol = network.NewSolanaRPCClient(nil)
	}
	if ramp == nil {
		ramp = network.NewRampClient(nil)
	}
	s := &Server{
		Vault:     v,
		Bitcoin:   btc,
		Solana:    sol,
		Ramp:      ramp,
		LogoPNG:   logoPNG,
		startedAt: time.Now().UTC(),
		mux:       http.NewServeMux(),
	}
	s.htmlCache = RenderDashboardHTML(logoPNG, AppVersion)
	s.registerRoutes()
	return s
}

// Handler returns the http.Handler serving all UI and REST routes.
func (s *Server) Handler() http.Handler {
	return s.mux
}

func (s *Server) registerRoutes() {
	s.mux.HandleFunc("/", s.handleDashboard)
	s.mux.HandleFunc("/api/health", s.handleHealth)
	s.mux.HandleFunc("/api/wallet", s.handleWalletLegacy)
	s.mux.HandleFunc("/api/state", s.handleState)
	s.mux.HandleFunc("/api/balances", s.handleBalances)
	s.mux.HandleFunc("/api/send/verify", s.handleSendVerify)
	s.mux.HandleFunc("/api/psbt/build", s.handlePSBTBuild)
	s.mux.HandleFunc("/api/psbt/inspect", s.handlePSBTInspect)
	s.mux.HandleFunc("/api/psbt/sign", s.handlePSBTSign)
	s.mux.HandleFunc("/api/psbt/finalize", s.handlePSBTFinalize)
	s.mux.HandleFunc("/api/solana/build", s.handleSolanaBuild)
	s.mux.HandleFunc("/api/airgap/encode", s.handleAirGapEncode)
	s.mux.HandleFunc("/api/airgap/decode", s.handleAirGapDecode)
	s.mux.HandleFunc("/api/ramp/quote", s.handleRampQuote)
	s.mux.HandleFunc("/api/ramp/order", s.handleRampOrder)
	s.mux.HandleFunc("/api/keystore/export", s.handleKeystoreExport)
	s.mux.HandleFunc("/api/keystore/import", s.handleKeystoreImport)
	s.mux.HandleFunc("/api/wallet/derive", s.handleWalletDerive)
	s.mux.HandleFunc("/api/wallet/mode", s.handleWalletMode)
	s.mux.HandleFunc("/api/wallet/create", s.handleWalletCreate)
	s.mux.HandleFunc("/api/wallet/import", s.handleWalletImport)
	s.mux.HandleFunc("/api/wallet/lock", s.handleWalletLock)
	s.mux.HandleFunc("/api/wallet/unlock", s.handleWalletUnlock)
	s.mux.HandleFunc("/api/wallet/passkey", s.handleWalletPasskey)
	s.mux.HandleFunc("/api/addressbook", s.handleAddressBook)
	s.mux.HandleFunc("/api/explorer", s.handleExplorer)
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeErr(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]any{"error": msg})
}

func decodeBody(r *http.Request, dst any) error {
	defer r.Body.Close()
	return json.NewDecoder(http.MaxBytesReader(nil, r.Body, 2<<20)).Decode(dst)
}

func (s *Server) handleDashboard(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != "/" {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	_, _ = w.Write([]byte(s.htmlCache))
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	st := s.Vault.PublicState()
	writeJSON(w, http.StatusOK, map[string]any{
		"status":    "ok",
		"version":   AppVersion,
		"platform":  runtime.GOOS + "/" + runtime.GOARCH,
		"mode":      st.Mode,
		"uptimeSec": int64(time.Since(s.startedAt).Seconds()),
	})
}

func (s *Server) handleWalletLegacy(w http.ResponseWriter, r *http.Request) {
	st := s.Vault.PublicState()
	writeJSON(w, http.StatusOK, map[string]any{
		"mode":       st.Mode,
		"btcAddress": st.BTCAddress,
		"solAddress": st.SOLAddress,
		"watchOnly":  st.WatchOnly,
		"locked":     st.Locked,
	})
}

func (s *Server) handleState(w http.ResponseWriter, r *http.Request) {
	st := s.Vault.PublicState()
	writeJSON(w, http.StatusOK, map[string]any{
		"version":        AppVersion,
		"platform":       runtime.GOOS + "/" + runtime.GOARCH,
		"wallet":         st,
		"payMeGateRelay": s.Ramp.PayMeGateRelayURL,
		"paymentMethods": network.PayMeGate20LiveMethods,
		"moonPayBuyUrl":  network.MoonPayBuyURL("btc", "usd", st.BTCAddress, "100"),
		"moonPaySellUrl": network.MoonPaySellURL("btc", "usd", st.BTCAddress, ""),
		"changeNowUrl":   network.ChangeNOWWidgetURL("btc", "sol", "0.01", false),
		"btcExplorerUrl": network.BlockchainComBTCAddressURL(st.BTCAddress),
		"solExplorerUrl": network.BlockchainComSOLAddressURL(st.SOLAddress),
		"mempoolBtcUrl":  network.MempoolBTCAddressURL(st.BTCAddress),
		"solscanSolUrl":  network.SolscanAddressURL(st.SOLAddress),
	})
}

func (s *Server) handleBalances(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 18*time.Second)
	defer cancel()

	st := s.Vault.PublicState()
	if st.Mode == vault.ModeColdVault {
		writeJSON(w, http.StatusOK, map[string]any{
			"offline":     true,
			"mode":        st.Mode,
			"btc":         0.0,
			"btcSats":     int64(0),
			"sol":         0.0,
			"solLamports": int64(0),
			"btcUsd":      0.0,
			"solUsd":      0.0,
			"message":     "Cold Vault air-gapped mode active — network balance queries disabled",
		})
		return
	}

	var btcConf, btcUnconf, solLamports int64
	var utxos []bitcoin.UTXO
	var btcTxs []network.BitcoinTxRecord
	var solSigs []network.SolanaSignatureRecord
	var fees bitcoin.RecommendedFees
	var btcErr, solErr, priceErr string
	btcSource := "Mempool/Blockchain.com"
	solSource := "Solana Mainnet-Beta RPC"

	if st.BTCIdentity != nil {
		if snap, err := s.Bitcoin.FetchPortfolio(ctx, st.BTCIdentity, int(st.BTCReceiveIndex)+1); err == nil {
			btcConf = snap.ConfirmedSats
			btcUnconf = snap.UnconfirmedSats
			utxos = snap.UTXOs
			btcTxs = snap.RecentTxs
			fees = snap.RecommendedFees
			btcSource = snap.Source
		} else {
			c, u, err2 := s.Bitcoin.GetAddressBalance(ctx, st.BTCAddress)
			if err2 == nil {
				btcConf, btcUnconf = c, u
			} else {
				btcErr = err.Error()
			}
			fees, _ = s.Bitcoin.GetRecommendedFees(ctx)
		}
	}

	if snap, err := s.Solana.FetchPortfolio(ctx, st.SOLAddress); err == nil {
		solLamports = snap.Lamports
		solSigs = snap.RecentSignatures
		solSource = snap.RPCEndpointUsed
	} else {
		solErr = err.Error()
	}

	var btcUSD, solUSD float64
	priceSource := "unavailable"
	if prices, err := s.Ramp.FetchLiveSpotPrices(ctx); err == nil {
		btcUSD = prices.BTCUSD
		solUSD = prices.SOLUSD
		priceSource = prices.Source
	} else {
		priceErr = err.Error()
	}

	totalSats := btcConf + btcUnconf
	btcFloat := float64(totalSats) / float64(bitcoin.SatsPerBTC)
	solFloat := float64(solLamports) / float64(solana.LamportsPerSOL)

	writeJSON(w, http.StatusOK, map[string]any{
		"btc":             btcFloat,
		"btcSats":         totalSats,
		"btcConfirmed":    btcConf,
		"btcUnconfirmed":  btcUnconf,
		"sol":             solFloat,
		"solLamports":     solLamports,
		"solFormatted":    solana.FormatLamportsToSOL(solLamports),
		"btcUsd":          btcUSD,
		"solUsd":          solUSD,
		"btcValueUsd":     btcFloat * btcUSD,
		"solValueUsd":     solFloat * solUSD,
		"totalUsd":        btcFloat*btcUSD + solFloat*solUSD,
		"utxos":           utxos,
		"btcRecentTxs":    btcTxs,
		"solRecentSigs":   solSigs,
		"recommendedFees": fees,
		"sources": map[string]string{
			"btc":   btcSource,
			"sol":   solSource,
			"price": priceSource,
		},
		"errors": map[string]string{
			"btc":   btcErr,
			"sol":   solErr,
			"price": priceErr,
		},
	})
}

func (s *Server) handleSendVerify(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Asset           string `json:"asset"`
		Recipient       string `json:"recipient"`
		AmountDecimal   string `json:"amountDecimal"`
		FeeTier         string `json:"feeTier"`
		CustomSatPerVB  int64  `json:"customSatPerVb"`
		AvailableSats   *int64 `json:"availableSats,omitempty"`
		AvailableLampts *int64 `json:"availableLamports,omitempty"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid JSON: "+err.Error())
		return
	}

	asset := strings.ToUpper(strings.TrimSpace(req.Asset))
	recipient := strings.TrimSpace(req.Recipient)
	// Support scanning BIP-21 or Solana Pay URIs directly in the recipient field
	if strings.HasPrefix(strings.ToLower(recipient), "bitcoin:") || strings.HasPrefix(strings.ToLower(recipient), "solana:") {
		if parsed, err := airgap.ParsePaymentURI(recipient); err == nil {
			recipient = parsed.Address
			if asset == "" {
				asset = string(parsed.Asset)
			}
			if req.AmountDecimal == "" && parsed.AmountDecimal != "" {
				req.AmountDecimal = parsed.AmountDecimal
			}
		}
	}

	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	st := s.Vault.PublicState()

	switch asset {
	case "BTC":
		parsedAddr, err := bitcoin.ParseMainnetAddress(recipient)
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]any{
				"approved": false,
				"status":   "DENIED_INVALID_ADDRESS",
				"message":  "SEND DENIED: " + err.Error(),
			})
			return
		}
		amtFloat, err := strconv.ParseFloat(strings.TrimSpace(req.AmountDecimal), 64)
		if err != nil || amtFloat <= 0 {
			writeJSON(w, http.StatusOK, network.EvaluateBTCSend(0, 0, 0))
			return
		}
		reqSats := int64(amtFloat * float64(bitcoin.SatsPerBTC))
		if reqSats < parsedAddr.ScriptType.DustLimitSats() {
			writeJSON(w, http.StatusOK, map[string]any{
				"approved": false,
				"status":   "DENIED_BELOW_DUST",
				"message":  fmt.Sprintf("SEND DENIED: %d sats is below %s dust threshold (%d sats)", reqSats, parsedAddr.ScriptType, parsedAddr.ScriptType.DustLimitSats()),
			})
			return
		}
		var availSats int64
		if req.AvailableSats != nil {
			availSats = *req.AvailableSats
		} else if st.Mode != vault.ModeColdVault {
			c, u, _ := s.Bitcoin.GetAddressBalance(ctx, st.BTCAddress)
			availSats = c + u
		}
		fees, _ := s.Bitcoin.GetRecommendedFees(ctx)
		if fees.FastestFee == 0 {
			fees = bitcoin.RecommendedFees{FastestFee: 15, HalfHourFee: 10, HourFee: 6, EconomyFee: 3, MinimumFee: 1}
		}
		policy := airgap.CalculateBitcoinFeePolicy(
			bitcoin.FeeTier(req.FeeTier),
			fees,
			req.CustomSatPerVB,
			1,
			[]bitcoin.ScriptType{parsedAddr.ScriptType, bitcoin.ScriptP2WPKH},
			95000.0,
			"",
		)
		res := network.EvaluateBTCSend(availSats, reqSats, policy.MinerFeeSats)
		writeJSON(w, http.StatusOK, map[string]any{
			"approved":      res.Approved,
			"status":        res.Status,
			"message":       res.Message,
			"recipient":     parsedAddr.Address,
			"scriptType":    parsedAddr.ScriptType,
			"requestedSats": reqSats,
			"availableSats": availSats,
			"feePolicy":     policy,
		})

	case "SOL":
		if !solana.IsValidSolanaAddress(recipient) {
			writeJSON(w, http.StatusOK, map[string]any{
				"approved": false,
				"status":   "DENIED_INVALID_ADDRESS",
				"message":  "SEND DENIED: Invalid Solana Mainnet-Beta Base58 address.",
			})
			return
		}
		reqLamports, err := solana.ParseSOLToLamports(req.AmountDecimal)
		if err != nil || reqLamports <= 0 {
			writeJSON(w, http.StatusOK, network.EvaluateSOLSend(0, 0, solana.BaseNetworkFeeLamports))
			return
		}
		var availLamports int64
		if req.AvailableLampts != nil {
			availLamports = *req.AvailableLampts
		} else if st.Mode != vault.ModeColdVault {
			availLamports, _ = s.Solana.GetBalance(ctx, st.SOLAddress)
		}
		res := network.EvaluateSOLSend(availLamports, reqLamports, solana.BaseNetworkFeeLamports)
		writeJSON(w, http.StatusOK, map[string]any{
			"approved":           res.Approved,
			"status":             res.Status,
			"message":            res.Message,
			"recipient":          recipient,
			"requestedLamports":  reqLamports,
			"availableLamports":  availLamports,
			"networkFeeLamports": solana.BaseNetworkFeeLamports,
		})

	default:
		writeErr(w, http.StatusBadRequest, "asset must be BTC or SOL")
	}
}

func (s *Server) handlePSBTBuild(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Recipient       string         `json:"recipient"`
		AmountSats      int64          `json:"amountSats"`
		FeeRateSatPerVB int64          `json:"feeRateSatPerVb"`
		FeeTier         string         `json:"feeTier"`
		BTCUSDPrice     float64        `json:"btcUsdPrice"`
		TreasuryAddress string         `json:"treasuryAddress"`
		UTXOs           []bitcoin.UTXO `json:"utxos,omitempty"`
		SignDirect      bool           `json:"signDirect"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid JSON: "+err.Error())
		return
	}
	st := s.Vault.PublicState()
	if st.BTCIdentity == nil {
		writeErr(w, http.StatusBadRequest, "wallet has no Bitcoin identity")
		return
	}
	utxos := req.UTXOs
	if len(utxos) == 0 && st.Mode != vault.ModeColdVault {
		ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
		defer cancel()
		if snap, err := s.Bitcoin.FetchPortfolio(ctx, st.BTCIdentity, int(st.BTCReceiveIndex)+1); err == nil {
			utxos = snap.UTXOs
			if req.FeeRateSatPerVB <= 0 {
				req.FeeRateSatPerVB = bitcoin.SelectFeeRate(bitcoin.FeeTier(req.FeeTier), snap.RecommendedFees, 0)
			}
		}
	}
	if req.FeeRateSatPerVB <= 0 {
		req.FeeRateSatPerVB = 10
	}
	plan, err := bitcoin.BuildTransaction(utxos, st.BTCIdentity, req.Recipient, req.AmountSats, req.FeeRateSatPerVB, req.BTCUSDPrice, req.TreasuryAddress)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	psbtBytes, err := bitcoin.CreateUnsignedPSBT(plan.UnsignedTx)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	psbtB64 := bitcoin.PSBTToBase64(psbtBytes)
	airgapStr := airgap.EncodeUnsignedPSBT(psbtBytes)
	frames := airgap.EncodeFrames(airgapStr, airgap.DefaultChunkSize)
	qrSVG, _ := airgap.RenderQRCodeSVG(frames[0], 240)

	resp := map[string]any{
		"psbtBase64":    psbtB64,
		"airGapPayload": airgapStr,
		"compactUri":    airgap.EncodeCompactPSBTURI(psbtBytes),
		"qrFrames":      frames,
		"firstQrSvg":    qrSVG,
		"plan":          plan,
	}

	if req.SignDirect {
		seed, err := s.Vault.SeedCopy()
		if err != nil {
			writeErr(w, http.StatusForbidden, err.Error())
			return
		}
		defer crypto.ZeroBytes(seed)
		signed, err := bitcoin.SignTransactionDirect(plan.UnsignedTx, seed)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		resp["signedTx"] = signed
		_ = s.Vault.AppendTxLog(vault.TxLogEntry{
			Chain:     "BTC",
			Direction: "OUTBOUND",
			TxID:      signed.TxID,
			Address:   req.Recipient,
			Amount:    fmt.Sprintf("%.8f BTC", float64(req.AmountSats)/1e8),
			Fee:       fmt.Sprintf("%d sats", signed.FeeSats),
			Status:    "SIGNED_READY",
		})
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handlePSBTInspect(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		PSBT string `json:"psbt"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	psbtBytes, err := decodePSBTInput(req.PSBT)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	insp, err := bitcoin.InspectPSBTForColdVault(psbtBytes, s.Vault.PublicState().BTCIdentity, 25)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, insp)
}

func (s *Server) handlePSBTSign(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		PSBT string `json:"psbt"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	psbtBytes, err := decodePSBTInput(req.PSBT)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	seed, err := s.Vault.SeedCopy()
	if err != nil {
		writeErr(w, http.StatusForbidden, err.Error())
		return
	}
	defer crypto.ZeroBytes(seed)

	signedPSBT, err := bitcoin.SignPSBTOffline(psbtBytes, seed)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	airgapStr := airgap.EncodeSignedPSBT(signedPSBT)
	frames := airgap.EncodeFrames(airgapStr, airgap.DefaultChunkSize)
	qrSVG, _ := airgap.RenderQRCodeSVG(frames[0], 240)
	_ = s.Vault.AppendTxLog(vault.TxLogEntry{
		Chain:     "BTC",
		Direction: "PSBT_SIGN",
		Status:    "SIGNED_OFFLINE",
	})
	writeJSON(w, http.StatusOK, map[string]any{
		"signedPsbtBase64": bitcoin.PSBTToBase64(signedPSBT),
		"airGapPayload":    airgapStr,
		"compactUri":       airgap.EncodeCompactSignedURI("btc", signedPSBT),
		"qrFrames":         frames,
		"firstQrSvg":       qrSVG,
	})
}

func (s *Server) handlePSBTFinalize(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		PSBT      string `json:"psbt"`
		Broadcast bool   `json:"broadcast"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	psbtBytes, err := decodePSBTInput(req.PSBT)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	signed, err := bitcoin.FinalizePSBTToRawTx(psbtBytes)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	resp := map[string]any{
		"signedTx":    signed,
		"explorerUrl": network.BlockchainComBTCTxURL(signed.TxID),
	}
	if req.Broadcast {
		if s.Vault.PublicState().Mode == vault.ModeColdVault {
			writeErr(w, http.StatusForbidden, "cannot broadcast in Cold Vault air-gapped mode")
			return
		}
		ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
		defer cancel()
		txid, err := s.Bitcoin.BroadcastTransaction(ctx, signed.RawHex)
		if err != nil {
			writeErr(w, http.StatusBadGateway, err.Error())
			return
		}
		resp["broadcastTxid"] = txid
		_ = s.Vault.AppendTxLog(vault.TxLogEntry{
			Chain:       "BTC",
			Direction:   "OUTBOUND",
			TxID:        txid,
			Fee:         fmt.Sprintf("%d sats", signed.FeeSats),
			Status:      "BROADCAST",
			ExplorerURL: network.BlockchainComBTCTxURL(txid),
		})
	}
	writeJSON(w, http.StatusOK, resp)
}

func decodePSBTInput(raw string) ([]byte, error) {
	t := strings.TrimSpace(raw)
	if t == "" {
		return nil, fmt.Errorf("empty PSBT input")
	}
	if strings.HasPrefix(t, airgap.PrefixBTCPSBTUnsigned) ||
		strings.HasPrefix(t, airgap.PrefixBTCPSBTSigned) ||
		strings.HasPrefix(t, airgap.PrefixURIPSBT) ||
		strings.HasPrefix(t, airgap.PrefixURISigned) {
		dec, err := airgap.DecodePayload(t)
		if err != nil {
			return nil, err
		}
		return dec.PSBTBytes, nil
	}
	return bitcoin.PSBTFromBase64(t)
}

func (s *Server) handleSolanaBuild(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Recipient       string `json:"recipient"`
		AmountSOL       string `json:"amountSol"`
		Lamports        uint64 `json:"lamports"`
		Memo            string `json:"memo"`
		RecentBlockhash string `json:"recentBlockhash"`
		AccountIndex    uint32 `json:"accountIndex"`
		Sign            bool   `json:"sign"`
		Broadcast       bool   `json:"broadcast"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	lamports := req.Lamports
	if lamports == 0 && strings.TrimSpace(req.AmountSOL) != "" {
		parsed, err := solana.ParseSOLToLamports(req.AmountSOL)
		if err != nil || parsed <= 0 {
			writeErr(w, http.StatusBadRequest, "invalid SOL amount")
			return
		}
		lamports = uint64(parsed)
	}
	st := s.Vault.PublicState()
	feePayer := st.SOLAddress
	for _, a := range st.DerivedAccounts {
		if a.Chain == "SOL" && a.AccountIndex == req.AccountIndex {
			feePayer = a.Address
			break
		}
	}
	bh := strings.TrimSpace(req.RecentBlockhash)
	if bh == "" && st.Mode != vault.ModeColdVault {
		ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
		defer cancel()
		res, err := s.Solana.GetLatestBlockhash(ctx)
		if err != nil {
			writeErr(w, http.StatusBadGateway, "fetch recentBlockhash failed: "+err.Error())
			return
		}
		bh = res.Blockhash
	}
	if bh == "" {
		writeErr(w, http.StatusBadRequest, "recentBlockhash is required in offline mode")
		return
	}

	msgBytes, err := solana.BuildTransferMessage(
		feePayer,
		bh,
		[]solana.TransferSpec{{FromAddress: feePayer, ToAddress: req.Recipient, Lamports: lamports}},
		req.Memo,
	)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	airgapUnsigned, _ := airgap.EncodeUnsignedSolana(msgBytes, feePayer, "")
	frames := airgap.EncodeFrames(airgapUnsigned, airgap.DefaultChunkSize)
	qrSVG, _ := airgap.RenderQRCodeSVG(frames[0], 240)

	resp := map[string]any{
		"feePayer":        feePayer,
		"recentBlockhash": bh,
		"messageBase64":   base64.StdEncoding.EncodeToString(msgBytes),
		"airGapPayload":   airgapUnsigned,
		"compactUri":      airgap.EncodeCompactSolURI(msgBytes),
		"qrFrames":        frames,
		"firstQrSvg":      qrSVG,
	}

	if req.Sign {
		seed, err := s.Vault.SeedCopy()
		if err != nil {
			writeErr(w, http.StatusForbidden, err.Error())
			return
		}
		defer crypto.ZeroBytes(seed)
		signed, err := solana.SignMessageToWireTx(msgBytes, seed, req.AccountIndex)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		signedAirGap, _ := airgap.EncodeSignedSolana(signed.WireBytes, feePayer)
		resp["signedTx"] = signed
		resp["signedAirGapPayload"] = signedAirGap
		resp["signedCompactUri"] = airgap.EncodeCompactSignedURI("sol", signed.WireBytes)
		resp["explorerUrl"] = network.SolscanTxURL(signed.SignatureBase58)

		if req.Broadcast {
			if st.Mode == vault.ModeColdVault {
				writeErr(w, http.StatusForbidden, "cannot broadcast in Cold Vault mode")
				return
			}
			ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
			defer cancel()
			sig, err := s.Solana.SendTransaction(ctx, signed.WireBase64)
			if err != nil {
				writeErr(w, http.StatusBadGateway, err.Error())
				return
			}
			resp["broadcastSignature"] = sig
			_ = s.Vault.AppendTxLog(vault.TxLogEntry{
				Chain:       "SOL",
				Direction:   "OUTBOUND",
				TxID:        sig,
				Address:     req.Recipient,
				Amount:      solana.FormatLamportsToSOL(int64(lamports)) + " SOL",
				Fee:         "5000 lamports",
				Status:      "BROADCAST",
				ExplorerURL: network.SolscanTxURL(sig),
			})
		}
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleAirGapEncode(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Type      string `json:"type"` // "watch_pairing", "bip21", "solana_pay", "raw"
		Payload   string `json:"payload"`
		Address   string `json:"address"`
		Amount    string `json:"amount"`
		Label     string `json:"label"`
		Memo      string `json:"memo"`
		ChunkSize int    `json:"chunkSize"`
		QRPixelSz int    `json:"qrPixelSize"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	st := s.Vault.PublicState()
	var encoded string
	var err error
	switch strings.ToLower(strings.TrimSpace(req.Type)) {
	case "watch_pairing":
		pair, pErr := s.Vault.BuildWatchOnlyPairingPayload()
		if pErr != nil {
			writeErr(w, http.StatusBadRequest, pErr.Error())
			return
		}
		encoded, err = airgap.EncodeWatchPairing(*pair)
	case "bip21":
		addr := req.Address
		if addr == "" {
			addr = st.BTCAddress
		}
		encoded, err = airgap.BuildBitcoinPaymentURI(addr, req.Amount, req.Label, req.Memo)
	case "solana_pay":
		addr := req.Address
		if addr == "" {
			addr = st.SOLAddress
		}
		encoded, err = airgap.BuildSolanaPayURI(addr, req.Amount, req.Label, req.Memo)
	default:
		encoded = strings.TrimSpace(req.Payload)
		if encoded == "" {
			err = fmt.Errorf("payload is required")
		}
	}
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	frames := airgap.EncodeFrames(encoded, req.ChunkSize)
	svgs := make([]string, 0, len(frames))
	for _, f := range frames {
		svg, svgErr := airgap.RenderQRCodeSVG(f, req.QRPixelSz)
		if svgErr != nil {
			writeErr(w, http.StatusBadRequest, svgErr.Error())
			return
		}
		svgs = append(svgs, svg)
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"payload":    encoded,
		"frameCount": len(frames),
		"frames":     frames,
		"qrSvgs":     svgs,
	})
}

func (s *Server) handleAirGapDecode(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Frames  []string `json:"frames"`
		Payload string   `json:"payload"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	inputs := req.Frames
	if len(inputs) == 0 && strings.TrimSpace(req.Payload) != "" {
		inputs = []string{req.Payload}
	}
	if len(inputs) == 0 {
		writeErr(w, http.StatusBadRequest, "frames or payload required")
		return
	}

	col := airgap.NewMultiFrameCollector()
	var prog *airgap.FrameProgress
	for _, f := range inputs {
		var err error
		prog, err = col.Feed(f)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
	}
	if prog.CompletedPayload == "" {
		writeJSON(w, http.StatusOK, map[string]any{
			"complete": false,
			"progress": prog,
		})
		return
	}

	if dec, err := airgap.DecodePayload(prog.CompletedPayload); err == nil {
		resp := map[string]any{
			"complete":       true,
			"sha256Verified": prog.SHA256Verified,
			"kind":           dec.Kind,
			"decoded":        dec,
		}
		if dec.Kind == airgap.KindColdOnRamp && dec.ColdOnRamp != nil {
			resp["proofVerified"] = airgap.VerifyColdOnRampProof(*dec.ColdOnRamp)
		}
		if dec.Kind == airgap.KindColdOffRamp && dec.ColdOffRamp != nil {
			resp["proofVerified"] = airgap.VerifyColdOffRampProof(*dec.ColdOffRamp)
		}
		if (dec.Kind == airgap.KindUnsignedBitcoinPSBT || dec.Kind == airgap.KindSignedBitcoinPSBT) && s.Vault.PublicState().BTCIdentity != nil {
			if insp, iErr := bitcoin.InspectPSBTForColdVault(dec.PSBTBytes, s.Vault.PublicState().BTCIdentity, 25); iErr == nil {
				resp["psbtInspection"] = insp
			}
		}
		if dec.Kind == airgap.KindUnsignedSolanaTx {
			if insp, iErr := solana.InspectMessageForColdVault(dec.SolanaRawBytes, map[uint32]string{0: s.Vault.PublicState().SOLAddress}); iErr == nil {
				resp["solanaInspection"] = insp
			}
		}
		writeJSON(w, http.StatusOK, resp)
		return
	}

	if uri, err := airgap.ParsePaymentURI(prog.CompletedPayload); err == nil {
		writeJSON(w, http.StatusOK, map[string]any{
			"complete":   true,
			"kind":       "PAYMENT_URI",
			"paymentUri": uri,
		})
		return
	}

	writeErr(w, http.StatusBadRequest, "unrecognized Air-Gap or Payment URI payload")
}

func (s *Server) handleRampQuote(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	st := s.Vault.PublicState()

	from := strings.ToLower(r.URL.Query().Get("from"))
	if from == "" {
		from = "btc"
	}
	to := strings.ToLower(r.URL.Query().Get("to"))
	if to == "" {
		to = "sol"
	}
	amtStr := r.URL.Query().Get("amount")
	amt, err := strconv.ParseFloat(amtStr, 64)
	if err != nil || amt <= 0 {
		amt = 0.01
		amtStr = "0.01"
	}
	fiat := strings.ToUpper(r.URL.Query().Get("fiat"))
	if fiat == "" {
		fiat = "USD"
	}

	methods, liveMethods, _ := s.Ramp.ListPayMeGatePaymentMethods(ctx, false)
	prices, _ := s.Ramp.FetchLiveSpotPrices(ctx)
	cnQuote, cnErr := s.Ramp.GetChangeNOWQuote(ctx, from, to, amt)
	if cnQuote == nil {
		cnQuote = &network.ChangeNOWQuote{
			FromCurrency: strings.ToUpper(from),
			ToCurrency:   strings.ToUpper(to),
			FromAmount:   amt,
			WidgetURL:    network.ChangeNOWWidgetURL(from, to, amtStr, false),
		}
		if cnErr != nil {
			cnQuote.WarningMessage = cnErr.Error()
		}
	}

	targetAddr := st.BTCAddress
	if to == "sol" || from == "sol" {
		targetAddr = st.SOLAddress
	}
	cnQuote.MoonPayBuyLink = network.MoonPayBuyURL(from, fiat, targetAddr, "100")
	cnQuote.MoonPaySellLink = network.MoonPaySellURL(from, fiat, targetAddr, amtStr)

	writeJSON(w, http.StatusOK, map[string]any{
		"payMeGateRelayUrl":    s.Ramp.PayMeGateRelayURL,
		"payMeGateMethodsLive": liveMethods,
		"payMeGateMethods":     methods,
		"changeNowQuote":       cnQuote,
		"moonPayBuyBtcUrl":     network.MoonPayBuyURL("btc", fiat, st.BTCAddress, "100"),
		"moonPayBuySolUrl":     network.MoonPayBuyURL("sol", fiat, st.SOLAddress, "100"),
		"moonPaySellBtcUrl":    network.MoonPaySellURL("btc", fiat, st.BTCAddress, ""),
		"moonPaySellSolUrl":    network.MoonPaySellURL("sol", fiat, st.SOLAddress, ""),
		"prices":               prices,
	})
}

func (s *Server) handleRampOrder(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req network.PayMeGateOrderRequest
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	st := s.Vault.PublicState()
	if req.TargetAddress == "" {
		if strings.EqualFold(req.TargetAsset, "SOL") {
			req.TargetAddress = st.SOLAddress
		} else {
			req.TargetAddress = st.BTCAddress
		}
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	order, err := s.Ramp.CreatePayMeGateOrder(ctx, req)
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	_ = s.Vault.AppendTxLog(vault.TxLogEntry{
		Chain:     strings.ToUpper(order.TargetAsset),
		Direction: "RAMP",
		TxID:      order.OrderUUID,
		Address:   order.TargetAddress,
		Amount:    order.Amount + " " + order.Currency,
		Status:    order.Status,
	})
	writeJSON(w, http.StatusOK, order)
}

func (s *Server) handleKeystoreExport(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Password string `json:"password"`
		Cipher   string `json:"cipher"`
		KDF      string `json:"kdf"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	ksJSON, err := s.Vault.ExportTrustWalletV3(req.Password, req.Cipher, req.KDF)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"keystoreJson": ksJSON,
		"format":       "TrustWallet-V3",
	})
}

func (s *Server) handleKeystoreImport(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		KeystoreJSON string `json:"keystoreJson"`
		Password     string `json:"password"`
		Mode         string `json:"mode"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	st, err := s.Vault.ImportTrustWalletV3(req.KeystoreJSON, req.Password, vault.WalletMode(req.Mode))
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, st)
}

func (s *Server) handleWalletDerive(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Chain       string `json:"chain"`
		ChangeChain uint32 `json:"changeChain"`
		Label       string `json:"label"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	acct, err := s.Vault.DeriveNextAccount(req.Chain, req.ChangeChain, req.Label)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"derivedAccount": acct,
		"state":          s.Vault.PublicState(),
	})
}

func (s *Server) handleWalletMode(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Mode string `json:"mode"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.Vault.SetMode(vault.WalletMode(strings.ToUpper(strings.TrimSpace(req.Mode)))); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, s.Vault.PublicState())
}

func (s *Server) handleWalletCreate(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		WordCount int    `json:"wordCount"`
		Name      string `json:"name"`
		Mode      string `json:"mode"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	mnem, st, err := s.Vault.CreateNewWallet(req.WordCount, req.Name, vault.WalletMode(req.Mode))
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"mnemonic": mnem,
		"wallet":   st,
	})
}

func (s *Server) handleWalletImport(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		Mnemonic   string `json:"mnemonic"`
		Passphrase string `json:"passphrase"`
		Name       string `json:"name"`
		Mode       string `json:"mode"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	st, err := s.Vault.ImportMnemonic(req.Mnemonic, req.Passphrase, req.Name, vault.WalletMode(req.Mode))
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, st)
}

func (s *Server) handleWalletLock(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		PIN string `json:"pin"`
	}
	_ = decodeBody(r, &req)
	if req.PIN != "" && !s.Vault.PublicState().PINProtected {
		if err := s.Vault.ProtectWithPIN(req.PIN, crypto.DefaultVaultIterations); err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
	}
	if err := s.Vault.Lock(); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, s.Vault.PublicState())
}

func (s *Server) handleWalletUnlock(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		PIN string `json:"pin"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if err := s.Vault.Unlock(req.PIN); err != nil {
		writeErr(w, http.StatusUnauthorized, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, s.Vault.PublicState())
}

func (s *Server) handleWalletPasskey(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeErr(w, http.StatusMethodNotAllowed, "POST required")
		return
	}
	var req struct {
		RPID         string `json:"rpId"`
		CredentialID string `json:"credentialId"`
		UserHandle   string `json:"userHandle"`
		PRFHex       string `json:"prfHex"`
	}
	if err := decodeBody(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	prf, err := hex.DecodeString(strings.TrimSpace(req.PRFHex))
	if err != nil || len(prf) < 16 {
		writeErr(w, http.StatusBadRequest, "prfHex must be at least 16 bytes hex")
		return
	}
	if err := s.Vault.SealPasskey(req.RPID, req.CredentialID, req.UserHandle, prf); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, s.Vault.PublicState())
}

func (s *Server) handleAddressBook(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		writeJSON(w, http.StatusOK, s.Vault.PublicState().AddressBook)
	case http.MethodPost:
		var req struct {
			Label   string `json:"label"`
			Address string `json:"address"`
			Note    string `json:"note"`
		}
		if err := decodeBody(r, &req); err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		entry, err := s.Vault.AddAddressBookEntry(req.Label, req.Address, req.Note)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, entry)
	case http.MethodDelete:
		id := r.URL.Query().Get("id")
		if err := s.Vault.RemoveAddressBookEntry(id); err != nil {
			writeErr(w, http.StatusNotFound, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]string{"deleted": id})
	default:
		writeErr(w, http.StatusMethodNotAllowed, "GET, POST, or DELETE required")
	}
}

func (s *Server) handleExplorer(w http.ResponseWriter, r *http.Request) {
	addr := strings.TrimSpace(r.URL.Query().Get("address"))
	if addr == "" {
		st := s.Vault.PublicState()
		if strings.EqualFold(r.URL.Query().Get("chain"), "SOL") {
			addr = st.SOLAddress
		} else {
			addr = st.BTCAddress
		}
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()

	if bitcoin.IsValidMainnetAddress(addr) {
		scan, err := s.Bitcoin.ScanAddressMempool(ctx, addr)
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]any{
				"chain":       "BTC",
				"address":     addr,
				"explorerUrl": network.BlockchainComBTCAddressURL(addr),
				"mempoolUrl":  network.MempoolBTCAddressURL(addr),
				"error":       err.Error(),
			})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"chain":       "BTC",
			"scan":        scan,
			"explorerUrl": network.BlockchainComBTCAddressURL(addr),
			"mempoolUrl":  network.MempoolBTCAddressURL(addr),
		})
		return
	}

	if solana.IsValidSolanaAddress(addr) {
		scan, err := s.Solana.ScanAddress(ctx, addr)
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]any{
				"chain":       "SOL",
				"address":     addr,
				"explorerUrl": network.BlockchainComSOLAddressURL(addr),
				"solscanUrl":  network.SolscanAddressURL(addr),
				"error":       err.Error(),
			})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"chain":       "SOL",
			"scan":        scan,
			"explorerUrl": network.BlockchainComSOLAddressURL(addr),
			"solscanUrl":  network.SolscanAddressURL(addr),
		})
		return
	}

	writeErr(w, http.StatusBadRequest, "address is neither a valid Bitcoin Mainnet nor Solana Mainnet-Beta address")
}
