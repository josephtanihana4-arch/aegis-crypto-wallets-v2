package network

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"

	"aegis-wallet-native/pkg/solana"
)

// Default live Solana Mainnet-Beta JSON-RPC 2.0 endpoints.
var DefaultSolanaRPCEndpoints = []string{
	"https://api.mainnet-beta.solana.com",
	"https://solana-rpc.publicnode.com",
}

var knownSPLSymbols = map[string]string{
	"EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v": "USDC",
	"Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB": "USDT",
	"So11111111111111111111111111111111111111112":  "wSOL",
	"JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN":  "JUP",
	"DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263": "BONK",
	"mSoLzYCxHdYgdzU16g5QSh3i5K3z3KZK7ytfqcJm7So":  "mSOL",
	"J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn": "JitoSOL",
	"HZ1JovNiVvGrGNiiYvEozEVgZ58xaU3RKwX8eACQBCt3": "PYTH",
}

// SolanaSignatureRecord represents a recent transaction signature from getSignaturesForAddress.
type SolanaSignatureRecord struct {
	Signature          string `json:"signature"`
	Slot               uint64 `json:"slot"`
	BlockTime          *int64 `json:"blockTime,omitempty"`
	Succeeded          bool   `json:"succeeded"`
	ConfirmationStatus string `json:"confirmationStatus"`
}

// SolanaBlockhashResult holds getLatestBlockhash output.
type SolanaBlockhashResult struct {
	Blockhash            string `json:"blockhash"`
	LastValidBlockHeight uint64 `json:"lastValidBlockHeight"`
}

// SolanaTransactionDetail captures key fields returned by getTransaction.
type SolanaTransactionDetail struct {
	Signature string `json:"signature"`
	Slot      uint64 `json:"slot"`
	BlockTime *int64 `json:"blockTime,omitempty"`
	Fee       uint64 `json:"fee"`
	Succeeded bool   `json:"succeeded"`
}

// SolanaSPLHolding describes a non-zero SPL or Token-2022 balance on an account.
type SolanaSPLHolding struct {
	Mint           string `json:"mint"`
	Symbol         string `json:"symbol"`
	UIAmountString string `json:"uiAmountString"`
	Decimals       int    `json:"decimals"`
}

// SolanaPortfolioSnapshot aggregates balance and recent signatures for a Solana account.
type SolanaPortfolioSnapshot struct {
	Lamports         int64                   `json:"lamports"`
	RecentSignatures []SolanaSignatureRecord `json:"recentSignatures"`
	RPCEndpointUsed  string                  `json:"rpcEndpointUsed"`
}

// SolanaAddressScanResult holds full live account metadata, SPL tokens, and signatures.
type SolanaAddressScanResult struct {
	Address              string                  `json:"address"`
	Lamports             int64                   `json:"lamports"`
	AccountExistsOnChain bool                    `json:"accountExistsOnChain"`
	OwnerProgram         string                  `json:"ownerProgram"`
	Executable           bool                    `json:"executable"`
	DataSpaceBytes       int64                   `json:"dataSpaceBytes"`
	Slot                 uint64                  `json:"slot"`
	SPLTokens            []SolanaSPLHolding      `json:"splTokens"`
	RecentSignatures     []SolanaSignatureRecord `json:"recentSignatures"`
	RPCEndpointUsed      string                  `json:"rpcEndpointUsed"`
	ExplorerURL          string                  `json:"explorerUrl"`
}

// SolanaRPCClient is a live Solana JSON-RPC 2.0 client with failover and custom RPC override.
type SolanaRPCClient struct {
	HTTP      *http.Client
	Endpoints []string
}

// NewSolanaRPCClient constructs a SolanaRPCClient targeting Mainnet-Beta endpoints.
func NewSolanaRPCClient(httpClient *http.Client) *SolanaRPCClient {
	if httpClient == nil {
		httpClient = &http.Client{Timeout: 18 * time.Second}
	}
	return &SolanaRPCClient{
		HTTP:      httpClient,
		Endpoints: append([]string(nil), DefaultSolanaRPCEndpoints...),
	}
}

func (c *SolanaRPCClient) rpcCall(ctx context.Context, method string, params any) (json.RawMessage, string, error) {
	reqBody, err := json.Marshal(map[string]any{
		"jsonrpc": "2.0",
		"id":      1,
		"method":  method,
		"params":  params,
	})
	if err != nil {
		return nil, "", err
	}

	var lastErr error
	for _, endpoint := range c.Endpoints {
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(reqBody))
		if err != nil {
			lastErr = err
			continue
		}
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Accept", "application/json")
		resp, err := c.HTTP.Do(req)
		if err != nil {
			lastErr = err
			continue
		}
		raw, rErr := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
		_ = resp.Body.Close()
		if rErr != nil {
			lastErr = rErr
			continue
		}
		if resp.StatusCode < 200 || resp.StatusCode >= 300 {
			lastErr = fmt.Errorf("solana rpc %s HTTP %d: %s", endpoint, resp.StatusCode, strings.TrimSpace(string(raw)))
			continue
		}
		var env struct {
			Result json.RawMessage `json:"result"`
			Error  *struct {
				Code    int    `json:"code"`
				Message string `json:"message"`
			} `json:"error"`
		}
		if err := json.Unmarshal(raw, &env); err != nil {
			lastErr = fmt.Errorf("solana rpc invalid JSON: %w", err)
			continue
		}
		if env.Error != nil {
			rpcErr := fmt.Errorf("solana rpc error (%d): %s", env.Error.Code, env.Error.Message)
			if method == "sendTransaction" {
				return nil, endpoint, rpcErr
			}
			lastErr = rpcErr
			continue
		}
		if len(env.Result) == 0 {
			lastErr = fmt.Errorf("solana rpc returned empty result for %s", method)
			continue
		}
		return env.Result, endpoint, nil
	}
	if lastErr == nil {
		lastErr = errors.New("solana rpc: no endpoints configured")
	}
	return nil, "", lastErr
}

// GetBalance fetches lamports for address via getBalance.
func (c *SolanaRPCClient) GetBalance(ctx context.Context, address string) (int64, error) {
	raw, _, err := c.rpcCall(ctx, "getBalance", []any{
		strings.TrimSpace(address),
		map[string]string{"commitment": "confirmed"},
	})
	if err != nil {
		return 0, err
	}
	var out struct {
		Value int64 `json:"value"`
	}
	if err := json.Unmarshal(raw, &out); err != nil {
		return 0, err
	}
	return out.Value, nil
}

// GetLatestBlockhash fetches a finalized recent blockhash via getLatestBlockhash.
func (c *SolanaRPCClient) GetLatestBlockhash(ctx context.Context) (*SolanaBlockhashResult, error) {
	raw, _, err := c.rpcCall(ctx, "getLatestBlockhash", []any{
		map[string]string{"commitment": "finalized"},
	})
	if err != nil {
		return nil, err
	}
	var out struct {
		Value SolanaBlockhashResult `json:"value"`
	}
	if err := json.Unmarshal(raw, &out); err != nil || out.Value.Blockhash == "" {
		return nil, fmt.Errorf("solana rpc: invalid getLatestBlockhash response: %v", err)
	}
	return &out.Value, nil
}

// GetSignaturesForAddress fetches up to limit recent signatures for address.
func (c *SolanaRPCClient) GetSignaturesForAddress(ctx context.Context, address string, limit int) ([]SolanaSignatureRecord, error) {
	if limit <= 0 {
		limit = 15
	}
	raw, _, err := c.rpcCall(ctx, "getSignaturesForAddress", []any{
		strings.TrimSpace(address),
		map[string]int{"limit": limit},
	})
	if err != nil {
		return nil, err
	}
	var items []struct {
		Signature          string          `json:"signature"`
		Slot               uint64          `json:"slot"`
		BlockTime          *int64          `json:"blockTime"`
		Err                json.RawMessage `json:"err"`
		ConfirmationStatus string          `json:"confirmationStatus"`
	}
	if err := json.Unmarshal(raw, &items); err != nil {
		return nil, err
	}
	out := make([]SolanaSignatureRecord, 0, len(items))
	for _, it := range items {
		errTrim := strings.TrimSpace(string(it.Err))
		succeeded := errTrim == "" || errTrim == "null"
		status := it.ConfirmationStatus
		if status == "" {
			status = "confirmed"
		}
		out = append(out, SolanaSignatureRecord{
			Signature:          it.Signature,
			Slot:               it.Slot,
			BlockTime:          it.BlockTime,
			Succeeded:          succeeded,
			ConfirmationStatus: status,
		})
	}
	return out, nil
}

// GetTransaction queries a transaction's confirmation metadata and fee via getTransaction.
func (c *SolanaRPCClient) GetTransaction(ctx context.Context, signature string) (*SolanaTransactionDetail, error) {
	sig := strings.TrimSpace(signature)
	raw, _, err := c.rpcCall(ctx, "getTransaction", []any{
		sig,
		map[string]any{"encoding": "json", "maxSupportedTransactionVersion": 0},
	})
	if err != nil {
		return nil, err
	}
	if strings.TrimSpace(string(raw)) == "null" {
		return nil, fmt.Errorf("solana rpc: transaction %s not found", sig)
	}
	var out struct {
		Slot      uint64 `json:"slot"`
		BlockTime *int64 `json:"blockTime"`
		Meta      *struct {
			Fee uint64          `json:"fee"`
			Err json.RawMessage `json:"err"`
		} `json:"meta"`
	}
	if err := json.Unmarshal(raw, &out); err != nil {
		return nil, err
	}
	succeeded := true
	var fee uint64
	if out.Meta != nil {
		fee = out.Meta.Fee
		e := strings.TrimSpace(string(out.Meta.Err))
		succeeded = e == "" || e == "null"
	}
	return &SolanaTransactionDetail{
		Signature: sig,
		Slot:      out.Slot,
		BlockTime: out.BlockTime,
		Fee:       fee,
		Succeeded: succeeded,
	}, nil
}

// GetMinimumBalanceForRentExemption returns the rent-exempt lamport minimum for dataLen bytes.
func (c *SolanaRPCClient) GetMinimumBalanceForRentExemption(ctx context.Context, dataLen int) (int64, error) {
	raw, _, err := c.rpcCall(ctx, "getMinimumBalanceForRentExemption", []any{dataLen})
	if err != nil {
		return 0, err
	}
	var lamports int64
	if err := json.Unmarshal(raw, &lamports); err != nil {
		return 0, err
	}
	return lamports, nil
}

// GetFeeForMessage queries exact network fee lamports for a base64-encoded Solana message.
func (c *SolanaRPCClient) GetFeeForMessage(ctx context.Context, messageBase64 string) (int64, error) {
	raw, _, err := c.rpcCall(ctx, "getFeeForMessage", []any{
		strings.TrimSpace(messageBase64),
		map[string]string{"commitment": "confirmed"},
	})
	if err != nil {
		return solana.BaseNetworkFeeLamports, err
	}
	var out struct {
		Value *int64 `json:"value"`
	}
	if err := json.Unmarshal(raw, &out); err != nil || out.Value == nil {
		return solana.BaseNetworkFeeLamports, nil
	}
	return *out.Value, nil
}

// SendTransaction broadcasts a base64-encoded signed Solana wire transaction via sendTransaction.
func (c *SolanaRPCClient) SendTransaction(ctx context.Context, signedWireBase64 string) (string, error) {
	raw, _, err := c.rpcCall(ctx, "sendTransaction", []any{
		strings.TrimSpace(signedWireBase64),
		map[string]any{
			"encoding":            "base64",
			"skipPreflight":       false,
			"preflightCommitment": "confirmed",
			"maxRetries":          3,
		},
	})
	if err != nil {
		return "", err
	}
	var sig string
	if err := json.Unmarshal(raw, &sig); err != nil || sig == "" {
		return "", fmt.Errorf("solana rpc: unexpected sendTransaction result: %s", string(raw))
	}
	return sig, nil
}

// FetchPortfolio returns balance and recent signatures for address.
func (c *SolanaRPCClient) FetchPortfolio(ctx context.Context, address string) (*SolanaPortfolioSnapshot, error) {
	addr := strings.TrimSpace(address)
	raw, endpoint, err := c.rpcCall(ctx, "getBalance", []any{addr, map[string]string{"commitment": "confirmed"}})
	if err != nil {
		return nil, err
	}
	var bal struct {
		Value int64 `json:"value"`
	}
	if err := json.Unmarshal(raw, &bal); err != nil {
		return nil, err
	}
	sigs, _ := c.GetSignaturesForAddress(ctx, addr, 15)
	return &SolanaPortfolioSnapshot{
		Lamports:         bal.Value,
		RecentSignatures: sigs,
		RPCEndpointUsed:  endpoint,
	}, nil
}

// ScanAddress performs a full live Solana address inspection including SPL & Token-2022 holdings.
func (c *SolanaRPCClient) ScanAddress(ctx context.Context, rawAddr string) (*SolanaAddressScanResult, error) {
	addr := strings.TrimSpace(rawAddr)
	if !solana.IsValidSolanaAddress(addr) {
		return nil, errors.New("solana rpc: invalid Base58 address")
	}
	raw, endpoint, err := c.rpcCall(ctx, "getAccountInfo", []any{
		addr,
		map[string]string{"encoding": "jsonParsed", "commitment": "confirmed"},
	})
	if err != nil {
		return nil, err
	}
	var env struct {
		Context struct {
			Slot uint64 `json:"slot"`
		} `json:"context"`
		Value *struct {
			Lamports   int64  `json:"lamports"`
			Owner      string `json:"owner"`
			Executable bool   `json:"executable"`
			Space      int64  `json:"space"`
		} `json:"value"`
	}
	if err := json.Unmarshal(raw, &env); err != nil {
		return nil, err
	}
	res := &SolanaAddressScanResult{
		Address:         addr,
		Slot:            env.Context.Slot,
		OwnerProgram:    "Unfunded / System",
		RPCEndpointUsed: endpoint,
		ExplorerURL:     BlockchainComSOLAddressURL(addr),
	}
	if env.Value != nil {
		res.AccountExistsOnChain = true
		res.Lamports = env.Value.Lamports
		res.OwnerProgram = env.Value.Owner
		res.Executable = env.Value.Executable
		res.DataSpaceBytes = env.Value.Space
	}

	tokenPrograms := []string{
		"TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
		"TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb",
	}
	for _, prog := range tokenPrograms {
		tRaw, _, tErr := c.rpcCall(ctx, "getTokenAccountsByOwner", []any{
			addr,
			map[string]string{"programId": prog},
			map[string]string{"encoding": "jsonParsed", "commitment": "confirmed"},
		})
		if tErr != nil {
			continue
		}
		var tEnv struct {
			Value []struct {
				Account struct {
					Data struct {
						Parsed struct {
							Info struct {
								Mint        string `json:"mint"`
								TokenAmount struct {
									Amount         string `json:"amount"`
									UIAmountString string `json:"uiAmountString"`
									Decimals       int    `json:"decimals"`
								} `json:"tokenAmount"`
							} `json:"info"`
						} `json:"parsed"`
					} `json:"data"`
				} `json:"account"`
			} `json:"value"`
		}
		if json.Unmarshal(tRaw, &tEnv) == nil {
			for _, it := range tEnv.Value {
				info := it.Account.Data.Parsed.Info
				if info.Mint == "" || info.TokenAmount.Amount == "" || info.TokenAmount.Amount == "0" {
					continue
				}
				sym := knownSPLSymbols[info.Mint]
				if sym == "" {
					sym = "SPL"
				}
				res.SPLTokens = append(res.SPLTokens, SolanaSPLHolding{
					Mint:           info.Mint,
					Symbol:         sym,
					UIAmountString: info.TokenAmount.UIAmountString,
					Decimals:       info.TokenAmount.Decimals,
				})
			}
		}
	}
	res.RecentSignatures, _ = c.GetSignaturesForAddress(ctx, addr, 15)
	return res, nil
}
