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
	"strings"
	"time"
)

// Official MoonPay PayBox Plugin endpoints (https://github.com/moonpay/paybox-plugin).
const (
	DefaultPayBoxAppURL  = "https://paybox.sh"
	DefaultPayBoxMCPURL  = "https://api.paybox.sh/mcp"
	DefaultPayBoxDocsURL = "https://docs.paybox.sh"
)

// PayBoxPluginConfig describes the installed PayBox MCP plugin and payment rails.
type PayBoxPluginConfig struct {
	PluginName     string   `json:"pluginName"`
	AppURL         string   `json:"appUrl"`
	MCPEndpoint    string   `json:"mcpEndpoint"`
	DocsURL        string   `json:"docsUrl"`
	PaymentMethods []string `json:"paymentMethods"`
	Tools          []string `json:"tools"`
}

// PayBoxHealthStatus reports real HTTP probe results for PayBox portal and MCP server.
type PayBoxHealthStatus struct {
	PortalReachable bool   `json:"portalReachable"`
	PortalHTTPCode  int    `json:"portalHttpCode"`
	MCPReachable    bool   `json:"mcpReachable"`
	MCPHTTPCode     int    `json:"mcpHttpCode"`
	CheckedAtUTC    string `json:"checkedAtUtc"`
}

// PayBoxPluginClient connects Desktop Aegis Wallet to the live PayBox plugin and MoonPay Google Pay / Apple Pay rails.
type PayBoxPluginClient struct {
	HTTP        *http.Client
	AppURL      string
	MCPEndpoint string
}

// NewPayBoxPluginClient returns a live PayBoxPluginClient with zero embedded private secrets.
func NewPayBoxPluginClient(httpClient *http.Client) *PayBoxPluginClient {
	if httpClient == nil {
		httpClient = &http.Client{Timeout: 12 * time.Second}
	}
	return &PayBoxPluginClient{
		HTTP:        httpClient,
		AppURL:      DefaultPayBoxAppURL,
		MCPEndpoint: DefaultPayBoxMCPURL,
	}
}

// InstalledConfig returns the installed PayBox + Google Pay + Apple Pay plugin manifest metadata.
func (c *PayBoxPluginClient) InstalledConfig() PayBoxPluginConfig {
	return PayBoxPluginConfig{
		PluginName:     "moonpay/paybox-plugin",
		AppURL:         c.AppURL,
		MCPEndpoint:    c.MCPEndpoint,
		DocsURL:        DefaultPayBoxDocsURL,
		PaymentMethods: []string{"google_pay", "apple_pay", "credit_debit_card", "paybox_wallet"},
		Tools: []string{
			"list_credentials",
			"get_portfolio",
			"request_swap",
			"request_transfer",
			"request_payment",
			"request_wallet_sign",
			"get_buy_link",
			"discover_services",
			"pay_x402",
			"discover_plugins",
		},
	}
}

// BuildMoonPayPaymentMethodURL generates an official MoonPay On-Ramp URL targeting Google Pay or Apple Pay.
func BuildMoonPayPaymentMethodURL(asset, walletAddress, fiatCurrency, fiatAmount, paymentMethod string) (string, error) {
	a := strings.ToLower(strings.TrimSpace(asset))
	if a != "btc" && a != "sol" {
		return "", fmt.Errorf("paybox: unsupported asset %q (expected btc or sol)", asset)
	}
	method := strings.ToLower(strings.TrimSpace(paymentMethod))
	switch method {
	case "google_pay", "apple_pay", "credit_debit_card", "":
	default:
		return "", fmt.Errorf("paybox: unsupported paymentMethod %q", paymentMethod)
	}
	cur := strings.ToLower(strings.TrimSpace(fiatCurrency))
	if cur == "" {
		cur = "usd"
	}
	u, err := url.Parse(DefaultMoonPayBuyURL)
	if err != nil {
		return "", err
	}
	q := u.Query()
	q.Set("currencyCode", a)
	q.Set("baseCurrencyCode", cur)
	if addr := strings.TrimSpace(walletAddress); addr != "" {
		q.Set("walletAddress", addr)
	}
	if amt := strings.TrimSpace(fiatAmount); amt != "" {
		q.Set("baseCurrencyAmount", amt)
	}
	if method != "" {
		q.Set("paymentMethod", method)
	}
	q.Set("theme", "dark")
	u.RawQuery = q.Encode()
	return u.String(), nil
}

// BuildGooglePayBuyURL builds a MoonPay Buy URL pre-selected for Google Pay.
func BuildGooglePayBuyURL(asset, walletAddress, fiatCurrency, fiatAmount string) (string, error) {
	return BuildMoonPayPaymentMethodURL(asset, walletAddress, fiatCurrency, fiatAmount, "google_pay")
}

// BuildApplePayBuyURL builds a MoonPay Buy URL pre-selected for Apple Pay.
func BuildApplePayBuyURL(asset, walletAddress, fiatCurrency, fiatAmount string) (string, error) {
	return BuildMoonPayPaymentMethodURL(asset, walletAddress, fiatCurrency, fiatAmount, "apple_pay")
}

// CheckHealth probes both https://paybox.sh and https://api.paybox.sh/mcp with real HTTP requests.
func (c *PayBoxPluginClient) CheckHealth(ctx context.Context) (*PayBoxHealthStatus, error) {
	status := &PayBoxHealthStatus{
		CheckedAtUTC: time.Now().UTC().Format(time.RFC3339),
	}

	portalReq, err := http.NewRequestWithContext(ctx, http.MethodHead, c.AppURL, nil)
	if err == nil {
		if resp, err := c.HTTP.Do(portalReq); err == nil {
			status.PortalHTTPCode = resp.StatusCode
			status.PortalReachable = resp.StatusCode >= 200 && resp.StatusCode < 400
			_ = resp.Body.Close()
		}
	}

	initBody := []byte(`{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"aegis-wallet","version":"1.57.0"}}}`)
	mcpReq, err := http.NewRequestWithContext(ctx, http.MethodPost, c.MCPEndpoint, bytes.NewReader(initBody))
	if err == nil {
		mcpReq.Header.Set("Content-Type", "application/json")
		mcpReq.Header.Set("Accept", "application/json, text/event-stream")
		if resp, err := c.HTTP.Do(mcpReq); err == nil {
			status.MCPHTTPCode = resp.StatusCode
			// 200 OK or 401 Unauthorized (OAuth challenge) both prove the real PayBox MCP endpoint is live.
			status.MCPReachable = resp.StatusCode == http.StatusOK || resp.StatusCode == http.StatusUnauthorized
			_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
			_ = resp.Body.Close()
		}
	}

	return status, nil
}

// CallMCPTool executes an authenticated JSON-RPC call against the real PayBox MCP server using a user-provided OAuth bearer token.
func (c *PayBoxPluginClient) CallMCPTool(ctx context.Context, bearerToken, toolName string, arguments map[string]any) (json.RawMessage, error) {
	token := strings.TrimSpace(bearerToken)
	if token == "" {
		return nil, errors.New("paybox: OAuth bearer token is required to call PayBox MCP tools")
	}
	if strings.TrimSpace(toolName) == "" {
		return nil, errors.New("paybox: tool name is required")
	}
	if arguments == nil {
		arguments = map[string]any{}
	}
	payload := map[string]any{
		"jsonrpc": "2.0",
		"id":      1,
		"method":  "tools/call",
		"params": map[string]any{
			"name":      toolName,
			"arguments": arguments,
		},
	}
	raw, err := json.Marshal(payload)
	if err != nil {
		return nil, err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.MCPEndpoint, bytes.NewReader(raw))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json, text/event-stream")
	req.Header.Set("Authorization", "Bearer "+token)

	resp, err := c.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 256*1024))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("paybox: MCP HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}
	return json.RawMessage(body), nil
}
