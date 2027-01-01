package network

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

// Public Ramp & Price Feed endpoints (ZERO embedded live private keys).
const (
	DefaultPayMeGateRelayURL  = "https://aegis-paymegate-relay.aegis-wallet-relay.workers.dev"
	DefaultMoonPayBuyURL      = "https://buy.moonpay.com/v2/buy"
	DefaultMoonPaySellURL     = "https://sell.moonpay.com/v2/sell"
	DefaultChangeNOWAPIBase   = "https://api.changenow.io/v1"
	DefaultChangeNOWWidgetURL = "https://changenow.io/embeds/exchange-widget/v2/widget.html"
	DefaultCoinGeckoPriceURL  = "https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,solana&vs_currencies=usd"
	DefaultCoinbaseSpotBase   = "https://api.coinbase.com/v2/prices"
)

var (
	amountRegex   = regexp.MustCompile(`^[0-9]{1,18}(\.[0-9]{1,2})?$`)
	currencyRegex = regexp.MustCompile(`^[A-Z]{3}$`)
)

// PayMeGatePaymentMethod describes one of PayMeGate's 20 live payment methods.
type PayMeGatePaymentMethod struct {
	Key             string `json:"key"`
	DisplayName     string `json:"displayName"`
	MinimumAmount   string `json:"minimumAmount"`
	MinimumCurrency string `json:"minimumCurrency"`
	Fees            string `json:"fees,omitempty"`
	Status          string `json:"status"`
}

// PayMeGate20LiveMethods mirrors the exact 20 live PayMeGate methods from Android SellOffRampPopup.kt.
var PayMeGate20LiveMethods = []PayMeGatePaymentMethod{
	{Key: "crypto", DisplayName: "Crypto (BTC / SOL)", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "stripe", DisplayName: "Stripe", MinimumAmount: "2.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "creditcard", DisplayName: "Credit Card", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "transak", DisplayName: "Transak", MinimumAmount: "15.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "coinbase", DisplayName: "Coinbase", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "skrill", DisplayName: "Skrill", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "paypal", DisplayName: "PayPal", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "robinhood", DisplayName: "Robinhood", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "revolut", DisplayName: "Revolut", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "topper", DisplayName: "Topper", MinimumAmount: "10.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "googlepay", DisplayName: "Google Pay", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "applepay", DisplayName: "Apple Pay", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "binance", DisplayName: "Binance", MinimumAmount: "10.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "banxa", DisplayName: "Banxa", MinimumAmount: "20.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "blockchaincom", DisplayName: "Blockchain.com", MinimumAmount: "10.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "particle", DisplayName: "Particle", MinimumAmount: "10.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "cashapp", DisplayName: "Cash App", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "venmo", DisplayName: "Venmo", MinimumAmount: "5.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "sardine", DisplayName: "Sardine", MinimumAmount: "15.00", MinimumCurrency: "USD", Status: "AVAILABLE"},
	{Key: "interac", DisplayName: "Interac", MinimumAmount: "10.00", MinimumCurrency: "CAD", Status: "AVAILABLE"},
}

// PayMeGateOrderRequest specifies parameters to create a live checkout order via the public Cloudflare relay.
type PayMeGateOrderRequest struct {
	AmountDecimal      string   `json:"amountDecimal"`
	Currency           string   `json:"currency"`
	PaymentMethodsKeys []string `json:"paymentMethodsKeys"`
	CustomerEmail      string   `json:"customerEmail"`
	CustomerFullName   string   `json:"customerFullName,omitempty"`
	TargetAsset        string   `json:"targetAsset"`
	TargetAddress      string   `json:"targetAddress"`
	Description        string   `json:"description,omitempty"`
}

// PayMeGateOrderRecord captures a live PayMeGate order and hosted checkout link.
type PayMeGateOrderRecord struct {
	OrderUUID          string   `json:"orderUUID"`
	ExternalID         string   `json:"externalId,omitempty"`
	Amount             string   `json:"amount"`
	Currency           string   `json:"currency"`
	Status             string   `json:"status"`
	CheckoutURL        string   `json:"checkoutUrl"`
	DirectPaymentLink  string   `json:"directPaymentLink,omitempty"`
	PaymentMethodsKeys []string `json:"paymentMethodsKeys,omitempty"`
	TargetAsset        string   `json:"targetAsset,omitempty"`
	TargetAddress      string   `json:"targetAddress,omitempty"`
	CreatedAt          string   `json:"createdAt,omitempty"`
	ExpiresAt          string   `json:"expiresAt,omitempty"`
}

// ChangeNOWCurrency represents an available currency returned by ChangeNOW public API.
type ChangeNOWCurrency struct {
	Ticker   string `json:"ticker"`
	Name     string `json:"name"`
	Image    string `json:"image,omitempty"`
	IsFiat   bool   `json:"isFiat"`
	Featured bool   `json:"featured"`
}

// ChangeNOWQuote holds a live estimated exchange rate and minimum amount quote.
type ChangeNOWQuote struct {
	FromCurrency     string  `json:"fromCurrency"`
	ToCurrency       string  `json:"toCurrency"`
	FromAmount       float64 `json:"fromAmount"`
	EstimatedAmount  float64 `json:"estimatedAmount"`
	MinAmount        float64 `json:"minAmount,omitempty"`
	TransactionSpeed string  `json:"transactionSpeedForecast,omitempty"`
	WarningMessage   string  `json:"warningMessage,omitempty"`
	WidgetURL        string  `json:"widgetUrl"`
	MoonPayBuyLink   string  `json:"moonPayBuyUrl,omitempty"`
	MoonPaySellLink  string  `json:"moonPaySellUrl,omitempty"`
}

// LiveSpotPrices stores BTC and SOL USD prices with source and timestamp.
type LiveSpotPrices struct {
	BTCUSD       float64 `json:"btcUsd"`
	SOLUSD       float64 `json:"solUsd"`
	Source       string  `json:"source"`
	FetchedAtUTC string  `json:"fetchedAtUtc"`
}

// RampClient orchestrates live PayMeGate relay, MoonPay URLs, ChangeNOW quotes, and CoinGecko/Coinbase prices.
type RampClient struct {
	HTTP              *http.Client
	PayMeGateRelayURL string
	ChangeNOWBaseURL  string
	CoinGeckoURL      string
	CoinbaseSpotBase  string

	priceMu     sync.RWMutex
	cachedPrice *LiveSpotPrices
	cachedAt    time.Time
}

// NewRampClient constructs a RampClient with zero embedded private API keys.
func NewRampClient(httpClient *http.Client) *RampClient {
	if httpClient == nil {
		httpClient = &http.Client{Timeout: 15 * time.Second}
	}
	return &RampClient{
		HTTP:              httpClient,
		PayMeGateRelayURL: DefaultPayMeGateRelayURL,
		ChangeNOWBaseURL:  DefaultChangeNOWAPIBase,
		CoinGeckoURL:      DefaultCoinGeckoPriceURL,
		CoinbaseSpotBase:  DefaultCoinbaseSpotBase,
	}
}

// CheckPayMeGateHealth verifies the Cloudflare PayMeGate relay health endpoint.
func (r *RampClient) CheckPayMeGateHealth(ctx context.Context) (bool, error) {
	u := strings.TrimRight(r.PayMeGateRelayURL, "/") + "/v1/health"
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return false, err
	}
	req.Header.Set("Accept", "application/json")
	resp, err := r.HTTP.Do(req)
	if err != nil {
		return false, err
	}
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
	_ = resp.Body.Close()
	return resp.StatusCode >= 200 && resp.StatusCode < 300 && strings.Contains(string(body), `"ok"`), nil
}

// ListPayMeGatePaymentMethods queries live payment methods from the public relay, falling back to the 20 verified methods.
func (r *RampClient) ListPayMeGatePaymentMethods(ctx context.Context, forceFetch bool) ([]PayMeGatePaymentMethod, bool, error) {
	path := "/v1/payment-methods"
	if forceFetch {
		path += "?forceFetch=true"
	}
	data, err := r.payMeGateRequest(ctx, http.MethodGet, path, nil)
	if err != nil {
		return append([]PayMeGatePaymentMethod(nil), PayMeGate20LiveMethods...), false, err
	}
	var wrap struct {
		PaymentMethods []PayMeGatePaymentMethod `json:"paymentMethods"`
	}
	if err := json.Unmarshal(data, &wrap); err != nil || len(wrap.PaymentMethods) == 0 {
		return append([]PayMeGatePaymentMethod(nil), PayMeGate20LiveMethods...), false, err
	}
	return wrap.PaymentMethods, true, nil
}

// CreatePayMeGateOrder creates a live fiat/crypto checkout order via POST /v1/orders on the public relay.
func (r *RampClient) CreatePayMeGateOrder(ctx context.Context, orderReq PayMeGateOrderRequest) (*PayMeGateOrderRecord, error) {
	amt := strings.TrimSpace(orderReq.AmountDecimal)
	if !amountRegex.MatchString(amt) {
		return nil, errors.New("ramp: amount must be a positive decimal (e.g. 25.00)")
	}
	if v, err := strconv.ParseFloat(amt, 64); err != nil || v <= 0 {
		return nil, errors.New("ramp: amount must be > 0")
	}
	cur := strings.ToUpper(strings.TrimSpace(orderReq.Currency))
	if cur == "" {
		cur = "USD"
	}
	if !currencyRegex.MatchString(cur) {
		return nil, errors.New("ramp: currency must be a 3-letter ISO code")
	}
	email := strings.TrimSpace(orderReq.CustomerEmail)
	if email == "" {
		email = "checkout@aegiswallet.app"
	}
	if !strings.Contains(email, "@") || !strings.Contains(email, ".") {
		return nil, errors.New("ramp: valid customer email is required")
	}
	keys := make([]string, 0, len(orderReq.PaymentMethodsKeys))
	for _, k := range orderReq.PaymentMethodsKeys {
		ck := strings.ToLower(strings.TrimSpace(k))
		if ck != "" {
			keys = append(keys, ck)
		}
	}
	if len(keys) == 0 {
		keys = []string{"*"}
	}
	asset := strings.ToUpper(strings.TrimSpace(orderReq.TargetAsset))
	if asset == "" {
		asset = "BTC"
	}
	desc := strings.TrimSpace(orderReq.Description)
	if desc == "" {
		desc = fmt.Sprintf("Aegis Wallet %s Checkout (%s %s)", asset, amt, cur)
	}
	customer := map[string]string{"email": email}
	if fn := strings.TrimSpace(orderReq.CustomerFullName); fn != "" {
		customer["fullName"] = fn
	}

	payload := map[string]any{
		"externalId":         fmt.Sprintf("aegis_%s_%d", strings.ToLower(asset), time.Now().Unix()),
		"amount":             amt,
		"currency":           cur,
		"paymentMethodsKeys": keys,
		"customer":           customer,
		"description":        desc,
		"metadata": map[string]string{
			"source":        "AegisDesktopNative",
			"targetAsset":   asset,
			"targetAddress": strings.TrimSpace(orderReq.TargetAddress),
		},
	}
	data, err := r.payMeGateRequest(ctx, http.MethodPost, "/v1/orders", payload)
	if err != nil {
		return nil, err
	}
	var rec PayMeGateOrderRecord
	if err := json.Unmarshal(data, &rec); err != nil {
		return nil, err
	}
	if rec.TargetAsset == "" {
		rec.TargetAsset = asset
	}
	if rec.TargetAddress == "" {
		rec.TargetAddress = strings.TrimSpace(orderReq.TargetAddress)
	}
	return &rec, nil
}

// GetPayMeGateOrder fetches an order's current settlement status via GET /v1/orders/<uuid>.
func (r *RampClient) GetPayMeGateOrder(ctx context.Context, orderUUID string) (*PayMeGateOrderRecord, error) {
	data, err := r.payMeGateRequest(ctx, http.MethodGet, "/v1/orders/"+url.PathEscape(strings.TrimSpace(orderUUID)), nil)
	if err != nil {
		return nil, err
	}
	var rec PayMeGateOrderRecord
	if err := json.Unmarshal(data, &rec); err != nil {
		return nil, err
	}
	return &rec, nil
}

func (r *RampClient) payMeGateRequest(ctx context.Context, method, path string, bodyObj any) (json.RawMessage, error) {
	base := strings.TrimRight(strings.TrimSpace(r.PayMeGateRelayURL), "/")
	if base == "" {
		return nil, errors.New("ramp: PayMeGate relay URL is not configured")
	}
	var bodyReader io.Reader
	if bodyObj != nil {
		b, err := json.Marshal(bodyObj)
		if err != nil {
			return nil, err
		}
		bodyReader = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, base+path, bodyReader)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Accept", "application/json")
	req.Header.Set("User-Agent", "AegisWalletNative/1.52.0")
	if bodyObj != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := r.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	_ = resp.Body.Close()
	var env struct {
		Data    json.RawMessage `json:"data"`
		Message string          `json:"message"`
		Error   *struct {
			Message string `json:"message"`
		} `json:"error"`
	}
	_ = json.Unmarshal(raw, &env)
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		msg := env.Message
		if env.Error != nil && env.Error.Message != "" {
			msg = env.Error.Message
		}
		if msg == "" {
			msg = strings.TrimSpace(string(raw))
		}
		return nil, fmt.Errorf("paymegate HTTP %d: %s", resp.StatusCode, msg)
	}
	if len(env.Data) == 0 {
		return nil, errors.New("paymegate: missing data object in response")
	}
	return env.Data, nil
}

// MoonPayBuyURL builds a live MoonPay On-Ramp checkout URL prefilled with the user's wallet address.
func MoonPayBuyURL(asset, fiatCurrency, walletAddress, fiatAmount string) string {
	code := strings.ToLower(strings.TrimSpace(asset))
	if code == "" {
		code = "btc"
	}
	fiat := strings.ToLower(strings.TrimSpace(fiatCurrency))
	if fiat == "" {
		fiat = "usd"
	}
	q := url.Values{}
	q.Set("currencyCode", code)
	q.Set("baseCurrencyCode", fiat)
	if addr := strings.TrimSpace(walletAddress); addr != "" {
		q.Set("walletAddress", addr)
	}
	if amt := strings.TrimSpace(fiatAmount); amt != "" {
		q.Set("baseCurrencyAmount", amt)
	}
	return DefaultMoonPayBuyURL + "?" + q.Encode()
}

// MoonPaySellURL builds a live MoonPay Off-Ramp checkout URL prefilled with the user's refund address.
func MoonPaySellURL(asset, fiatCurrency, refundAddress, cryptoAmount string) string {
	code := strings.ToLower(strings.TrimSpace(asset))
	if code == "" {
		code = "btc"
	}
	fiat := strings.ToLower(strings.TrimSpace(fiatCurrency))
	if fiat == "" {
		fiat = "usd"
	}
	q := url.Values{}
	q.Set("baseCurrencyCode", code)
	q.Set("quoteCurrencyCode", fiat)
	if addr := strings.TrimSpace(refundAddress); addr != "" {
		q.Set("refundWalletAddress", addr)
	}
	if amt := strings.TrimSpace(cryptoAmount); amt != "" {
		q.Set("baseCurrencyAmount", amt)
	}
	return DefaultMoonPaySellURL + "?" + q.Encode()
}

// ChangeNOWWidgetURL builds a live ChangeNOW embedded Buy/Sell/Swap widget URL.
func ChangeNOWWidgetURL(from, to, amount string, isFiat bool) string {
	q := url.Values{}
	q.Set("FAQ", "false")
	q.Set("backgroundColor", "0B0F17")
	q.Set("darkMode", "true")
	q.Set("primaryColor", "3AF2A1")
	q.Set("lang", "en-US")
	q.Set("logo", "true")
	q.Set("from", strings.ToLower(strings.TrimSpace(from)))
	q.Set("to", strings.ToLower(strings.TrimSpace(to)))
	if amount != "" {
		q.Set("amount", amount)
		q.Set("amountFiat", amount)
	}
	if isFiat {
		q.Set("isFiat", "true")
	}
	return DefaultChangeNOWWidgetURL + "?" + q.Encode()
}

// ListChangeNOWCurrencies fetches live supported currencies from ChangeNOW public API.
func (r *RampClient) ListChangeNOWCurrencies(ctx context.Context) ([]ChangeNOWCurrency, error) {
	u := strings.TrimRight(r.ChangeNOWBaseURL, "/") + "/currencies?active=true"
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	resp, err := r.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	_ = resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("changenow currencies HTTP %d", resp.StatusCode)
	}
	var out []ChangeNOWCurrency
	if err := json.Unmarshal(body, &out); err != nil {
		return nil, err
	}
	return out, nil
}

// GetChangeNOWQuote fetches live ChangeNOW estimated output + minimum amount for from->to.
func (r *RampClient) GetChangeNOWQuote(ctx context.Context, from, to string, amount float64) (*ChangeNOWQuote, error) {
	if amount <= 0 {
		return nil, errors.New("changenow: amount must be > 0")
	}
	f := strings.ToLower(strings.TrimSpace(from))
	t := strings.ToLower(strings.TrimSpace(to))
	pair := url.PathEscape(f) + "_" + url.PathEscape(t)
	amtStr := strconv.FormatFloat(amount, 'f', -1, 64)
	u := fmt.Sprintf("%s/exchange-amount/%s/%s", strings.TrimRight(r.ChangeNOWBaseURL, "/"), url.PathEscape(amtStr), pair)

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	resp, err := r.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	_ = resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("changenow quote HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}
	var q ChangeNOWQuote
	if err := json.Unmarshal(body, &q); err != nil {
		return nil, err
	}
	q.FromCurrency = strings.ToUpper(f)
	q.ToCurrency = strings.ToUpper(t)
	q.FromAmount = amount
	q.WidgetURL = ChangeNOWWidgetURL(f, t, amtStr, f == "usd" || f == "eur" || f == "gbp")

	// Best-effort min-amount lookup
	minU := fmt.Sprintf("%s/min-amount/%s", strings.TrimRight(r.ChangeNOWBaseURL, "/"), pair)
	if minReq, err := http.NewRequestWithContext(ctx, http.MethodGet, minU, nil); err == nil {
		if minResp, err := r.HTTP.Do(minReq); err == nil {
			var m struct {
				MinAmount float64 `json:"minAmount"`
			}
			_ = json.NewDecoder(minResp.Body).Decode(&m)
			_ = minResp.Body.Close()
			q.MinAmount = m.MinAmount
		}
	}
	return &q, nil
}

// FetchLiveSpotPrices fetches live BTC/USD and SOL/USD prices from CoinGecko with Coinbase failover and 30s cache.
func (r *RampClient) FetchLiveSpotPrices(ctx context.Context) (*LiveSpotPrices, error) {
	r.priceMu.RLock()
	if r.cachedPrice != nil && time.Since(r.cachedAt) < 30*time.Second {
		cp := *r.cachedPrice
		r.priceMu.RUnlock()
		return &cp, nil
	}
	r.priceMu.RUnlock()

	nowStr := time.Now().UTC().Format(time.RFC3339)

	// 1. CoinGecko primary
	if r.CoinGeckoURL != "" {
		if req, err := http.NewRequestWithContext(ctx, http.MethodGet, r.CoinGeckoURL, nil); err == nil {
			if resp, err := r.HTTP.Do(req); err == nil {
				var cg map[string]map[string]float64
				decErr := json.NewDecoder(resp.Body).Decode(&cg)
				_ = resp.Body.Close()
				if resp.StatusCode == http.StatusOK && decErr == nil {
					btc := cg["bitcoin"]["usd"]
					sol := cg["solana"]["usd"]
					if btc > 0 && sol > 0 {
						p := &LiveSpotPrices{BTCUSD: btc, SOLUSD: sol, Source: "CoinGecko Live", FetchedAtUTC: nowStr}
						r.cachePrice(p)
						return p, nil
					}
				}
			}
		}
	}

	// 2. Coinbase Spot API failover
	if r.CoinbaseSpotBase != "" {
		btc, errB := r.fetchCoinbaseSpot(ctx, "BTC-USD")
		sol, errS := r.fetchCoinbaseSpot(ctx, "SOL-USD")
		if errB == nil && errS == nil && btc > 0 && sol > 0 {
			p := &LiveSpotPrices{BTCUSD: btc, SOLUSD: sol, Source: "Coinbase Live", FetchedAtUTC: nowStr}
			r.cachePrice(p)
			return p, nil
		}
	}

	return nil, errors.New("price feed: unable to fetch live BTC/SOL USD prices from CoinGecko or Coinbase")
}

func (r *RampClient) fetchCoinbaseSpot(ctx context.Context, pair string) (float64, error) {
	u := strings.TrimRight(r.CoinbaseSpotBase, "/") + "/" + pair + "/spot"
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return 0, err
	}
	resp, err := r.HTTP.Do(req)
	if err != nil {
		return 0, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return 0, fmt.Errorf("coinbase HTTP %d", resp.StatusCode)
	}
	var out struct {
		Data struct {
			Amount string `json:"amount"`
		} `json:"data"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&out); err != nil {
		return 0, err
	}
	return strconv.ParseFloat(out.Data.Amount, 64)
}

func (r *RampClient) cachePrice(p *LiveSpotPrices) {
	r.priceMu.Lock()
	cp := *p
	r.cachedPrice = &cp
	r.cachedAt = time.Now()
	r.priceMu.Unlock()
}
