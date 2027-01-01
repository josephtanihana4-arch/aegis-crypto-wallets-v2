package network

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestBuildGooglePayAndApplePayURLs(t *testing.T) {
	gpayURL, err := BuildGooglePayBuyURL("BTC", "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", "USD", "100")
	if err != nil {
		t.Fatalf("BuildGooglePayBuyURL failed: %v", err)
	}
	if !strings.Contains(gpayURL, "paymentMethod=google_pay") || !strings.Contains(gpayURL, "currencyCode=btc") {
		t.Fatalf("unexpected Google Pay URL: %s", gpayURL)
	}

	apayURL, err := BuildApplePayBuyURL("SOL", "11111111111111111111111111111111", "EUR", "50")
	if err != nil {
		t.Fatalf("BuildApplePayBuyURL failed: %v", err)
	}
	if !strings.Contains(apayURL, "paymentMethod=apple_pay") || !strings.Contains(apayURL, "currencyCode=sol") || !strings.Contains(apayURL, "baseCurrencyCode=eur") {
		t.Fatalf("unexpected Apple Pay URL: %s", apayURL)
	}

	if _, err := BuildMoonPayPaymentMethodURL("ETH", "", "USD", "10", "google_pay"); err == nil {
		t.Fatal("expected unsupported asset error")
	}
}

func TestPayBoxPluginClientFailClosedAndLiveRPC(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/portal":
			w.WriteHeader(http.StatusOK)
		case "/mcp":
			if r.Header.Get("Authorization") == "" {
				w.WriteHeader(http.StatusUnauthorized)
				_, _ = w.Write([]byte(`{"error":"oauth_required"}`))
				return
			}
			w.Header().Set("Content-Type", "application/json")
			_, _ = w.Write([]byte(`{"jsonrpc":"2.0","id":1,"result":{"status":"ok"}}`))
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer srv.Close()

	client := NewPayBoxPluginClient(srv.Client())
	client.AppURL = srv.URL + "/portal"
	client.MCPEndpoint = srv.URL + "/mcp"

	cfg := client.InstalledConfig()
	if cfg.PluginName != "moonpay/paybox-plugin" || len(cfg.PaymentMethods) < 4 {
		t.Fatalf("unexpected installed config: %+v", cfg)
	}

	health, err := client.CheckHealth(context.Background())
	if err != nil {
		t.Fatalf("CheckHealth failed: %v", err)
	}
	if !health.PortalReachable || !health.MCPReachable {
		t.Fatalf("expected portal and MCP reachable, got %+v", health)
	}

	if _, err := client.CallMCPTool(context.Background(), "", "get_portfolio", nil); err == nil {
		t.Fatal("expected fail-closed error when bearer token is empty")
	}

	raw, err := client.CallMCPTool(context.Background(), "user-oauth-token", "get_portfolio", map[string]any{})
	if err != nil {
		t.Fatalf("CallMCPTool failed: %v", err)
	}
	if !strings.Contains(string(raw), `"status":"ok"`) {
		t.Fatalf("unexpected MCP response: %s", string(raw))
	}
}
