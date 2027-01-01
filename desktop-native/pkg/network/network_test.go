package network

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestBitcoinAPIMockClientAndOutboundSendGuard(t *testing.T) {
	txid := strings.Repeat("ab", 32)
	addr := "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/address/"+addr+"/utxo":
			_, _ = w.Write([]byte(`[{"txid":"` + txid + `","vout":0,"value":250000,"status":{"confirmed":true}},{"txid":"` + txid + `","vout":1,"value":15000,"status":{"confirmed":false}}]`))
		case r.URL.Path == "/address/"+addr:
			_, _ = w.Write([]byte(`{"chain_stats":{"funded_txo_sum":500000,"spent_txo_sum":250000,"tx_count":4},"mempool_stats":{"funded_txo_sum":15000,"spent_txo_sum":0,"tx_count":1}}`))
		case r.URL.Path == "/address/"+addr+"/txs":
			_, _ = w.Write([]byte(`[{"txid":"` + txid + `","fee":1200,"status":{"confirmed":true,"block_time":1700000000,"block_height":880000},"vin":[],"vout":[{"scriptpubkey_address":"` + addr + `","value":250000}]}]`))
		case r.URL.Path == "/v1/fees/recommended":
			_, _ = w.Write([]byte(`{"fastestFee":18,"halfHourFee":12,"hourFee":7,"economyFee":4,"minimumFee":1}`))
		case r.URL.Path == "/blocks/tip/height":
			_, _ = w.Write([]byte("890123"))
		case r.URL.Path == "/tx" && r.Method == http.MethodPost:
			_, _ = w.Write([]byte(txid))
		case r.URL.Path == "/btc/address" && r.Method == http.MethodPost:
			_, _ = w.Write([]byte(`{"address":"` + addr + `","confirmed":250000,"unconfirmed":15000,"utxo":2,"txCount":5,"received":515000}`))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	client := NewBitcoinClient(srv.Client())
	client.EsploraBases = []string{srv.URL}
	client.ExplorerGatewayBase = srv.URL

	ctx := context.Background()
	conf, unconf, err := client.GetAddressBalance(ctx, addr)
	if err != nil || conf != 250000 || unconf != 15000 {
		t.Fatalf("GetAddressBalance = (%d, %d, %v)", conf, unconf, err)
	}
	scan, err := client.ScanAddressMempool(ctx, addr)
	if err != nil || scan.TipBlockHeight != 890123 || scan.RecommendedFees.HalfHourFee != 12 || len(scan.RecentTxs) != 1 {
		t.Fatalf("ScanAddressMempool mismatch: %+v err=%v", scan, err)
	}
	bcastTxid, err := client.BroadcastTransaction(ctx, "020000000001")
	if err != nil || bcastTxid != txid {
		t.Fatalf("BroadcastTransaction = (%s, %v)", bcastTxid, err)
	}
	bcInfo, err := client.GetBlockchainComBTCInfo(ctx, addr)
	if err != nil || bcInfo.ConfirmedSats != 250000 || bcInfo.UTXOCount != 2 {
		t.Fatalf("GetBlockchainComBTCInfo mismatch: %+v err=%v", bcInfo, err)
	}
	if !strings.Contains(BlockchainComBTCAddressURL(addr), addr) {
		t.Error("invalid BlockchainComBTCAddressURL")
	}

	// OutboundSendGuard checks
	if res := EvaluateBTCSend(0, 10000, 500); res.Approved || res.Status != DecisionDeniedZeroBalance {
		t.Errorf("expected DENIED_ZERO_BALANCE, got %+v", res)
	}
	if res := EvaluateBTCSend(10000, 9800, 500); res.Approved || res.Status != DecisionDeniedInsufficient {
		t.Errorf("expected DENIED_INSUFFICIENT_BALANCE, got %+v", res)
	}
	if res := EvaluateBTCSend(50000, 10000, 500); !res.Approved || res.Status != DecisionApproved {
		t.Errorf("expected APPROVED, got %+v", res)
	}
	if res := EvaluateSOLSend(0, 1000000, 5000); res.Approved || res.Status != DecisionDeniedZeroBalance {
		t.Errorf("expected SOL DENIED_ZERO_BALANCE, got %+v", res)
	}
	if res := EvaluateSOLSend(5_000_000, 1_000_000, 5000); !res.Approved || res.Status != DecisionApproved {
		t.Errorf("expected SOL APPROVED, got %+v", res)
	}
}

func TestSolanaRPCMockClient(t *testing.T) {
	solAddr := "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
	sigMock := strings.Repeat("5", 88)

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var req struct {
			Method string `json:"method"`
		}
		_ = json.NewDecoder(r.Body).Decode(&req)
		switch req.Method {
		case "getBalance":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":{"context":{"slot":300100},"value":2500000000},"id":1}`))
		case "getLatestBlockhash":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":{"value":{"blockhash":"4vJ9JU1bJJE96FWSJKvHsmmFADCg4gpZQff4P3bkLKi","lastValidBlockHeight":310000}},"id":1}`))
		case "getSignaturesForAddress":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":[{"signature":"` + sigMock + `","slot":300050,"blockTime":1700000100,"err":null,"confirmationStatus":"finalized"}],"id":1}`))
		case "getTransaction":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":{"slot":300050,"blockTime":1700000100,"meta":{"fee":5000,"err":null}},"id":1}`))
		case "getMinimumBalanceForRentExemption":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":890880,"id":1}`))
		case "getFeeForMessage":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":{"value":5000},"id":1}`))
		case "sendTransaction":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":"` + sigMock + `","id":1}`))
		case "getAccountInfo":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":{"context":{"slot":300100},"value":{"lamports":2500000000,"owner":"11111111111111111111111111111111","executable":false,"space":0}},"id":1}`))
		case "getTokenAccountsByOwner":
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","result":{"value":[{"account":{"data":{"parsed":{"info":{"mint":"EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v","tokenAmount":{"amount":"50000000","uiAmountString":"50.00","decimals":6}}}}}}]},"id":1}`))
		default:
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","error":{"code":-32601,"message":"Method not found"},"id":1}`))
		}
	}))
	defer srv.Close()

	rpc := NewSolanaRPCClient(srv.Client())
	rpc.Endpoints = []string{srv.URL}
	ctx := context.Background()

	bal, err := rpc.GetBalance(ctx, solAddr)
	if err != nil || bal != 2_500_000_000 {
		t.Fatalf("GetBalance = (%d, %v)", bal, err)
	}
	bh, err := rpc.GetLatestBlockhash(ctx)
	if err != nil || bh.Blockhash != "4vJ9JU1bJJE96FWSJKvHsmmFADCg4gpZQff4P3bkLKi" {
		t.Fatalf("GetLatestBlockhash = (%+v, %v)", bh, err)
	}
	rent, err := rpc.GetMinimumBalanceForRentExemption(ctx, 0)
	if err != nil || rent != 890880 {
		t.Fatalf("GetMinimumBalanceForRentExemption = (%d, %v)", rent, err)
	}
	fee, err := rpc.GetFeeForMessage(ctx, "AQAB")
	if err != nil || fee != 5000 {
		t.Fatalf("GetFeeForMessage = (%d, %v)", fee, err)
	}
	txDet, err := rpc.GetTransaction(ctx, sigMock)
	if err != nil || txDet.Fee != 5000 || !txDet.Succeeded {
		t.Fatalf("GetTransaction = (%+v, %v)", txDet, err)
	}
	sentSig, err := rpc.SendTransaction(ctx, "AAAA")
	if err != nil || sentSig != sigMock {
		t.Fatalf("SendTransaction = (%s, %v)", sentSig, err)
	}
	scan, err := rpc.ScanAddress(ctx, solAddr)
	if err != nil || !scan.AccountExistsOnChain || len(scan.SPLTokens) == 0 || scan.SPLTokens[0].Symbol != "USDC" {
		t.Fatalf("ScanAddress mismatch: %+v err=%v", scan, err)
	}
}

func TestRampAPIPayMeGateMoonPayChangeNOWAndPrices(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/v1/health":
			_, _ = w.Write([]byte(`{"status":"ok"}`))
		case r.URL.Path == "/v1/payment-methods":
			_, _ = w.Write([]byte(`{"data":{"paymentMethods":[{"key":"applepay","displayName":"Apple Pay","minimumAmount":"5.00","minimumCurrency":"USD","status":"AVAILABLE"},{"key":"stripe","displayName":"Stripe","minimumAmount":"2.00","minimumCurrency":"USD","status":"AVAILABLE"}]}}`))
		case r.URL.Path == "/v1/orders" && r.Method == http.MethodPost:
			_, _ = w.Write([]byte(`{"data":{"orderUUID":"ord-12345","amount":"50.00","currency":"USD","status":"PENDING","checkoutUrl":"https://checkout.paymegate.com/ord-12345"}}`))
		case r.URL.Path == "/v1/orders/ord-12345":
			_, _ = w.Write([]byte(`{"data":{"orderUUID":"ord-12345","amount":"50.00","currency":"USD","status":"COMPLETED","checkoutUrl":"https://checkout.paymegate.com/ord-12345"}}`))
		case r.URL.Path == "/currencies":
			_, _ = w.Write([]byte(`[{"ticker":"btc","name":"Bitcoin","isFiat":false,"featured":true},{"ticker":"sol","name":"Solana","isFiat":false,"featured":true}]`))
		case strings.HasPrefix(r.URL.Path, "/exchange-amount/"):
			_, _ = w.Write([]byte(`{"estimatedAmount":475.25,"transactionSpeedForecast":"5-15"}`))
		case strings.HasPrefix(r.URL.Path, "/min-amount/"):
			_, _ = w.Write([]byte(`{"minAmount":0.0005}`))
		case r.URL.Path == "/coingecko":
			_, _ = w.Write([]byte(`{"bitcoin":{"usd":96420.5},"solana":{"usd":212.75}}`))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	ramp := NewRampClient(srv.Client())
	ramp.PayMeGateRelayURL = srv.URL
	ramp.ChangeNOWBaseURL = srv.URL
	ramp.CoinGeckoURL = srv.URL + "/coingecko"

	ctx := context.Background()
	ok, err := ramp.CheckPayMeGateHealth(ctx)
	if err != nil || !ok {
		t.Fatalf("CheckPayMeGateHealth = (%v, %v)", ok, err)
	}
	methods, live, err := ramp.ListPayMeGatePaymentMethods(ctx, false)
	if err != nil || !live || len(methods) != 2 {
		t.Fatalf("ListPayMeGatePaymentMethods = (%d, %v, %v)", len(methods), live, err)
	}
	if len(PayMeGate20LiveMethods) != 20 {
		t.Fatalf("expected exactly 20 live fallback methods, got %d", len(PayMeGate20LiveMethods))
	}

	ord, err := ramp.CreatePayMeGateOrder(ctx, PayMeGateOrderRequest{
		AmountDecimal:      "50.00",
		Currency:           "USD",
		PaymentMethodsKeys: []string{"applepay"},
		CustomerEmail:      "user@example.com",
		TargetAsset:        "BTC",
		TargetAddress:      "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
	})
	if err != nil || ord.OrderUUID != "ord-12345" || !strings.HasPrefix(ord.CheckoutURL, "https://") {
		t.Fatalf("CreatePayMeGateOrder = (%+v, %v)", ord, err)
	}
	ordGot, err := ramp.GetPayMeGateOrder(ctx, "ord-12345")
	if err != nil || ordGot.Status != "COMPLETED" {
		t.Fatalf("GetPayMeGateOrder = (%+v, %v)", ordGot, err)
	}

	// MoonPay URL builders
	buyURL := MoonPayBuyURL("btc", "usd", "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", "100")
	sellURL := MoonPaySellURL("sol", "usd", "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", "2.5")
	if !strings.Contains(buyURL, "buy.moonpay.com") || !strings.Contains(buyURL, "walletAddress=bc1q") {
		t.Errorf("invalid MoonPayBuyURL: %s", buyURL)
	}
	if !strings.Contains(sellURL, "sell.moonpay.com") || !strings.Contains(sellURL, "refundWalletAddress=HAgk") {
		t.Errorf("invalid MoonPaySellURL: %s", sellURL)
	}

	// ChangeNOW currencies & live quote
	curs, err := ramp.ListChangeNOWCurrencies(ctx)
	if err != nil || len(curs) != 2 {
		t.Fatalf("ListChangeNOWCurrencies = (%d, %v)", len(curs), err)
	}
	quote, err := ramp.GetChangeNOWQuote(ctx, "btc", "sol", 1.0)
	if err != nil || quote.EstimatedAmount != 475.25 || quote.MinAmount != 0.0005 {
		t.Fatalf("GetChangeNOWQuote = (%+v, %v)", quote, err)
	}

	// CoinGecko live prices
	prices, err := ramp.FetchLiveSpotPrices(ctx)
	if err != nil || prices.BTCUSD != 96420.5 || prices.SOLUSD != 212.75 {
		t.Fatalf("FetchLiveSpotPrices = (%+v, %v)", prices, err)
	}
}
