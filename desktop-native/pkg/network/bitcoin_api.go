package network

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"aegis-wallet-native/pkg/bitcoin"
)

// Default live Bitcoin Mainnet API providers.
var DefaultBitcoinAPIBases = []string{
	"https://mempool.space/api",
	"https://blockstream.info/api",
}

const (
	DefaultBlockchainInfoBase     = "https://blockchain.info"
	DefaultBlockchainExplorerBase = "https://api.blockchain.info/explorer-gateway-kt"
	DefaultBlockchainExplorerWeb  = "https://www.blockchain.com/explorer"
	DefaultMempoolWeb             = "https://mempool.space"
	DefaultSolscanWeb             = "https://solscan.io"
)

// BitcoinTxRecord summarizes a confirmed or mempool Bitcoin transaction relative to wallet addresses.
type BitcoinTxRecord struct {
	TxID        string `json:"txid"`
	NetSats     int64  `json:"netSats"`
	FeeSats     int64  `json:"feeSats"`
	Confirmed   bool   `json:"confirmed"`
	BlockTime   int64  `json:"blockTime,omitempty"`
	BlockHeight int64  `json:"blockHeight,omitempty"`
}

// BitcoinPortfolioSnapshot aggregates live confirmed/unconfirmed balances, UTXOs, history, and fees.
type BitcoinPortfolioSnapshot struct {
	ConfirmedSats   int64                   `json:"confirmedSats"`
	UnconfirmedSats int64                   `json:"unconfirmedSats"`
	UTXOs           []bitcoin.UTXO          `json:"utxos"`
	RecentTxs       []BitcoinTxRecord       `json:"recentTxs"`
	RecommendedFees bitcoin.RecommendedFees `json:"recommendedFees"`
	Source          string                  `json:"source"`
}

// BitcoinAddressScanResult captures a live Mempool/Esplora full scan of any Bitcoin address.
type BitcoinAddressScanResult struct {
	Address                string                  `json:"address"`
	ScriptType             string                  `json:"scriptType"`
	ConfirmedSats          int64                   `json:"confirmedSats"`
	UnconfirmedMempoolSats int64                   `json:"unconfirmedMempoolSats"`
	TotalReceivedSats      int64                   `json:"totalReceivedSats"`
	TotalSentSats          int64                   `json:"totalSentSats"`
	ConfirmedTxCount       int64                   `json:"confirmedTxCount"`
	MempoolTxCount         int64                   `json:"mempoolTxCount"`
	UTXOs                  []bitcoin.UTXO          `json:"utxos"`
	RecentTxs              []BitcoinTxRecord       `json:"recentTxs"`
	TipBlockHeight         int64                   `json:"tipBlockHeight,omitempty"`
	RecommendedFees        bitcoin.RecommendedFees `json:"recommendedFees"`
	ExplorerURL            string                  `json:"explorerUrl"`
}

// BlockchainComBTCInfo models Blockchain.com Explorer Gateway /btc/address responses.
type BlockchainComBTCInfo struct {
	Address           string  `json:"address"`
	ConfirmedSats     int64   `json:"confirmedSats"`
	UnconfirmedSats   int64   `json:"unconfirmedSats"`
	UTXOCount         int     `json:"utxoCount"`
	TxCount           int     `json:"txCount"`
	TotalReceivedSats int64   `json:"totalReceivedSats"`
	TotalBTC          float64 `json:"totalBtc"`
	ExplorerURL       string  `json:"explorerUrl"`
}

// BlockchainComSOLInfo models Blockchain.com Explorer Gateway /sol/address responses.
type BlockchainComSOLInfo struct {
	Address         string  `json:"address"`
	BalanceLamports int64   `json:"balanceLamports"`
	BalanceSOL      float64 `json:"balanceSol"`
	RecentTxCount   int     `json:"recentTxCount"`
	LatestTxID      string  `json:"latestTxId,omitempty"`
	ExplorerURL     string  `json:"explorerUrl"`
}

// BitcoinClient queries Mempool.space, Blockstream Esplora, and Blockchain.com live APIs with failover.
type BitcoinClient struct {
	HTTP                *http.Client
	EsploraBases        []string
	BlockchainInfoBase  string
	ExplorerGatewayBase string
}

// NewBitcoinClient returns a configured Bitcoin Mainnet HTTP client.
func NewBitcoinClient(httpClient *http.Client) *BitcoinClient {
	if httpClient == nil {
		httpClient = &http.Client{Timeout: 15 * time.Second}
	}
	return &BitcoinClient{
		HTTP:                httpClient,
		EsploraBases:        append([]string(nil), DefaultBitcoinAPIBases...),
		BlockchainInfoBase:  DefaultBlockchainInfoBase,
		ExplorerGatewayBase: DefaultBlockchainExplorerBase,
	}
}

func (c *BitcoinClient) getWithFailover(ctx context.Context, path string) ([]byte, string, error) {
	var lastErr error
	for _, base := range c.EsploraBases {
		u := strings.TrimRight(base, "/") + path
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
		if err != nil {
			lastErr = err
			continue
		}
		req.Header.Set("Accept", "application/json")
		req.Header.Set("User-Agent", "AegisWalletNative/1.52.0")
		resp, err := c.HTTP.Do(req)
		if err != nil {
			lastErr = err
			continue
		}
		body, rErr := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
		_ = resp.Body.Close()
		if rErr != nil {
			lastErr = rErr
			continue
		}
		if resp.StatusCode >= 200 && resp.StatusCode < 300 {
			return body, base, nil
		}
		lastErr = fmt.Errorf("bitcoin api %s HTTP %d: %s", u, resp.StatusCode, strings.TrimSpace(string(body)))
	}
	if lastErr == nil {
		lastErr = errors.New("bitcoin api: no Esplora endpoints configured")
	}
	return nil, "", lastErr
}

// GetAddressUTXOs fetches spendable UTXOs for address from Mempool/Esplora.
func (c *BitcoinClient) GetAddressUTXOs(ctx context.Context, address string) ([]bitcoin.UTXO, error) {
	addr := strings.TrimSpace(address)
	raw, _, err := c.getWithFailover(ctx, "/address/"+url.PathEscape(addr)+"/utxo")
	if err != nil {
		return nil, err
	}
	var items []struct {
		TxID   string `json:"txid"`
		Vout   uint32 `json:"vout"`
		Value  int64  `json:"value"`
		Status struct {
			Confirmed bool `json:"confirmed"`
		} `json:"status"`
	}
	if err := json.Unmarshal(raw, &items); err != nil {
		return nil, fmt.Errorf("bitcoin api: parse utxos: %w", err)
	}
	out := make([]bitcoin.UTXO, 0, len(items))
	for _, it := range items {
		out = append(out, bitcoin.UTXO{
			TxID:      it.TxID,
			Vout:      it.Vout,
			ValueSats: it.Value,
			Confirmed: it.Status.Confirmed,
			Address:   addr,
		})
	}
	return out, nil
}

// GetAddressBalance returns confirmed and unconfirmed satoshis for address, falling back to blockchain.info.
func (c *BitcoinClient) GetAddressBalance(ctx context.Context, address string) (confirmed int64, unconfirmed int64, err error) {
	utxos, err := c.GetAddressUTXOs(ctx, address)
	if err == nil {
		for _, u := range utxos {
			if u.Confirmed {
				confirmed += u.ValueSats
			} else {
				unconfirmed += u.ValueSats
			}
		}
		return confirmed, unconfirmed, nil
	}
	// Fallback to blockchain.info/q/addressbalance
	if c.BlockchainInfoBase != "" {
		u := strings.TrimRight(c.BlockchainInfoBase, "/") + "/q/addressbalance/" + url.PathEscape(strings.TrimSpace(address))
		req, rErr := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
		if rErr == nil {
			resp, doErr := c.HTTP.Do(req)
			if doErr == nil {
				body, _ := io.ReadAll(io.LimitReader(resp.Body, 1024))
				_ = resp.Body.Close()
				if resp.StatusCode == http.StatusOK {
					if sats, pErr := strconv.ParseInt(strings.TrimSpace(string(body)), 10, 64); pErr == nil {
						return sats, 0, nil
					}
				}
			}
		}
	}
	return 0, 0, err
}

// GetAddressTxs fetches recent transactions for address.
func (c *BitcoinClient) GetAddressTxs(ctx context.Context, address string, limit int) ([]BitcoinTxRecord, error) {
	if limit <= 0 {
		limit = 20
	}
	addr := strings.TrimSpace(address)
	raw, _, err := c.getWithFailover(ctx, "/address/"+url.PathEscape(addr)+"/txs")
	if err != nil {
		return nil, err
	}
	return parseEsploraTxs(raw, map[string]bool{addr: true}, limit)
}

// GetRecommendedFees fetches live sat/vB rates from Mempool.space or Esplora /fee-estimates.
func (c *BitcoinClient) GetRecommendedFees(ctx context.Context) (bitcoin.RecommendedFees, error) {
	if raw, _, err := c.getWithFailover(ctx, "/v1/fees/recommended"); err == nil {
		var f bitcoin.RecommendedFees
		if json.Unmarshal(raw, &f) == nil && f.FastestFee > 0 {
			if f.HalfHourFee < 1 {
				f.HalfHourFee = f.FastestFee
			}
			if f.HourFee < 1 {
				f.HourFee = f.HalfHourFee
			}
			if f.EconomyFee < 1 {
				f.EconomyFee = 1
			}
			if f.MinimumFee < 1 {
				f.MinimumFee = 1
			}
			return f, nil
		}
	}
	if raw, _, err := c.getWithFailover(ctx, "/fee-estimates"); err == nil {
		var m map[string]float64
		if json.Unmarshal(raw, &m) == nil && len(m) > 0 {
			rate := func(k string, def int64) int64 {
				if v, ok := m[k]; ok && v > 0 {
					return int64(math.Ceil(v))
				}
				return def
			}
			return bitcoin.RecommendedFees{
				FastestFee:  rate("1", 15),
				HalfHourFee: rate("3", 10),
				HourFee:     rate("6", 6),
				EconomyFee:  rate("25", 3),
				MinimumFee:  rate("144", 1),
			}, nil
		}
	}
	return bitcoin.RecommendedFees{FastestFee: 15, HalfHourFee: 10, HourFee: 6, EconomyFee: 3, MinimumFee: 1}, nil
}

// GetTipHeight fetches the current Bitcoin Mainnet block tip height.
func (c *BitcoinClient) GetTipHeight(ctx context.Context) (int64, error) {
	raw, _, err := c.getWithFailover(ctx, "/blocks/tip/height")
	if err != nil {
		return 0, err
	}
	return strconv.ParseInt(strings.TrimSpace(string(raw)), 10, 64)
}

// ScanAddressMempool runs a full live address scan (stats, UTXOs, txs, tip height, fees).
func (c *BitcoinClient) ScanAddressMempool(ctx context.Context, rawAddr string) (*BitcoinAddressScanResult, error) {
	parsed, err := bitcoin.ParseMainnetAddress(rawAddr)
	if err != nil {
		return nil, err
	}
	addr := parsed.Address
	rawStats, _, err := c.getWithFailover(ctx, "/address/"+url.PathEscape(addr))
	if err != nil {
		return nil, err
	}
	var st struct {
		ChainStats struct {
			FundedTxoSum int64 `json:"funded_txo_sum"`
			SpentTxoSum  int64 `json:"spent_txo_sum"`
			TxCount      int64 `json:"tx_count"`
		} `json:"chain_stats"`
		MempoolStats struct {
			FundedTxoSum int64 `json:"funded_txo_sum"`
			SpentTxoSum  int64 `json:"spent_txo_sum"`
			TxCount      int64 `json:"tx_count"`
		} `json:"mempool_stats"`
	}
	if err := json.Unmarshal(rawStats, &st); err != nil {
		return nil, fmt.Errorf("bitcoin api: parse address stats: %w", err)
	}
	utxos, _ := c.GetAddressUTXOs(ctx, addr)
	txs, _ := c.GetAddressTxs(ctx, addr, 20)
	tip, _ := c.GetTipHeight(ctx)
	fees, _ := c.GetRecommendedFees(ctx)

	return &BitcoinAddressScanResult{
		Address:                addr,
		ScriptType:             string(parsed.ScriptType),
		ConfirmedSats:          st.ChainStats.FundedTxoSum - st.ChainStats.SpentTxoSum,
		UnconfirmedMempoolSats: st.MempoolStats.FundedTxoSum - st.MempoolStats.SpentTxoSum,
		TotalReceivedSats:      st.ChainStats.FundedTxoSum + st.MempoolStats.FundedTxoSum,
		TotalSentSats:          st.ChainStats.SpentTxoSum + st.MempoolStats.SpentTxoSum,
		ConfirmedTxCount:       st.ChainStats.TxCount,
		MempoolTxCount:         st.MempoolStats.TxCount,
		UTXOs:                  utxos,
		RecentTxs:              txs,
		TipBlockHeight:         tip,
		RecommendedFees:        fees,
		ExplorerURL:            BlockchainComBTCAddressURL(addr),
	}, nil
}

// FetchPortfolio queries receive indices 0..receiveCount-1 and change index 0 from live Esplora nodes.
func (c *BitcoinClient) FetchPortfolio(ctx context.Context, identity *bitcoin.AccountIdentity, receiveCount int) (*BitcoinPortfolioSnapshot, error) {
	if identity == nil {
		return nil, errors.New("bitcoin api: identity is nil")
	}
	if receiveCount < 1 {
		receiveCount = 1
	}
	if receiveCount > 20 {
		receiveCount = 20
	}
	type addrSpec struct {
		addr  string
		chain uint32
		index uint32
	}
	addrs := make([]addrSpec, 0, receiveCount+1)
	ownSet := make(map[string]bool, receiveCount+1)
	for i := 0; i < receiveCount; i++ {
		addr := identity.ReceiveAddress0
		if i > 0 {
			a, _, err := bitcoin.DeriveWatchOnlyAddress(identity.AccountZpub, 0, uint32(i))
			if err != nil {
				continue
			}
			addr = a
		}
		addrs = append(addrs, addrSpec{addr: addr, chain: 0, index: uint32(i)})
		ownSet[addr] = true
	}
	addrs = append(addrs, addrSpec{addr: identity.ChangeAddress0, chain: 1, index: 0})
	ownSet[identity.ChangeAddress0] = true

	var allUTXOs []bitcoin.UTXO
	txMap := make(map[string]BitcoinTxRecord)
	var confirmed, unconfirmed int64
	source := "Mempool/Esplora"

	for _, a := range addrs {
		utxos, err := c.GetAddressUTXOs(ctx, a.addr)
		if err != nil {
			return nil, err
		}
		for _, u := range utxos {
			u.DerivationChain = a.chain
			u.DerivationIndex = a.index
			if u.Confirmed {
				confirmed += u.ValueSats
			} else {
				unconfirmed += u.ValueSats
			}
			allUTXOs = append(allUTXOs, u)
		}
		if raw, base, err := c.getWithFailover(ctx, "/address/"+url.PathEscape(a.addr)+"/txs"); err == nil {
			source = base
			if recs, err := parseEsploraTxs(raw, ownSet, 15); err == nil {
				for _, r := range recs {
					txMap[r.TxID] = r
				}
			}
		}
	}

	recent := make([]BitcoinTxRecord, 0, len(txMap))
	for _, r := range txMap {
		recent = append(recent, r)
	}
	fees, _ := c.GetRecommendedFees(ctx)
	return &BitcoinPortfolioSnapshot{
		ConfirmedSats:   confirmed,
		UnconfirmedSats: unconfirmed,
		UTXOs:           allUTXOs,
		RecentTxs:       recent,
		RecommendedFees: fees,
		Source:          source,
	}, nil
}

// BroadcastTransaction submits raw signed Bitcoin SegWit hex via POST /tx to Mempool/Blockstream.
func (c *BitcoinClient) BroadcastTransaction(ctx context.Context, rawTxHex string) (string, error) {
	clean := strings.TrimSpace(rawTxHex)
	if clean == "" {
		return "", errors.New("bitcoin api: empty raw transaction hex")
	}
	var lastErr error
	for _, base := range c.EsploraBases {
		u := strings.TrimRight(base, "/") + "/tx"
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, u, strings.NewReader(clean))
		if err != nil {
			lastErr = err
			continue
		}
		req.Header.Set("Content-Type", "text/plain; charset=utf-8")
		resp, err := c.HTTP.Do(req)
		if err != nil {
			lastErr = err
			continue
		}
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 8192))
		_ = resp.Body.Close()
		txt := strings.TrimSpace(string(body))
		if resp.StatusCode >= 200 && resp.StatusCode < 300 && len(txt) == 64 {
			return txt, nil
		}
		lastErr = fmt.Errorf("bitcoin broadcast rejected by %s (HTTP %d): %s", base, resp.StatusCode, txt)
		if resp.StatusCode == http.StatusBadRequest {
			return "", lastErr
		}
	}
	return "", lastErr
}

// GetBlockchainComBTCInfo queries Blockchain.com Explorer Gateway /btc/address.
func (c *BitcoinClient) GetBlockchainComBTCInfo(ctx context.Context, address string) (*BlockchainComBTCInfo, error) {
	clean := strings.TrimSpace(address)
	payload, _ := json.Marshal(map[string]string{"network": "BTC", "address": clean})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, strings.TrimRight(c.ExplorerGatewayBase, "/")+"/btc/address", bytes.NewReader(payload))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json")
	resp, err := c.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	_ = resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("blockchain.com explorer HTTP %d: %s", resp.StatusCode, string(body))
	}
	var out struct {
		Address     string `json:"address"`
		Confirmed   int64  `json:"confirmed"`
		Unconfirmed int64  `json:"unconfirmed"`
		UTXO        int    `json:"utxo"`
		TxCount     int    `json:"txCount"`
		Received    int64  `json:"received"`
	}
	if err := json.Unmarshal(body, &out); err != nil {
		return nil, err
	}
	if out.Address == "" {
		out.Address = clean
	}
	return &BlockchainComBTCInfo{
		Address:           out.Address,
		ConfirmedSats:     out.Confirmed,
		UnconfirmedSats:   out.Unconfirmed,
		UTXOCount:         out.UTXO,
		TxCount:           out.TxCount,
		TotalReceivedSats: out.Received,
		TotalBTC:          float64(out.Confirmed+out.Unconfirmed) / float64(bitcoin.SatsPerBTC),
		ExplorerURL:       BlockchainComBTCAddressURL(out.Address),
	}, nil
}

// GetBlockchainComSOLInfo queries Blockchain.com Explorer Gateway /sol/address.
func (c *BitcoinClient) GetBlockchainComSOLInfo(ctx context.Context, address string, limit int) (*BlockchainComSOLInfo, error) {
	if limit <= 0 {
		limit = 10
	}
	clean := strings.TrimSpace(address)
	payload, _ := json.Marshal(map[string]any{"network": "SOL", "address": clean, "limit": limit})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, strings.TrimRight(c.ExplorerGatewayBase, "/")+"/sol/address", bytes.NewReader(payload))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json")
	resp, err := c.HTTP.Do(req)
	if err != nil {
		return nil, err
	}
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	_ = resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("blockchain.com explorer HTTP %d: %s", resp.StatusCode, string(body))
	}
	var out struct {
		Address      string `json:"address"`
		Balance      int64  `json:"balance"`
		Transactions []struct {
			TxID string `json:"txId"`
		} `json:"transactions"`
	}
	if err := json.Unmarshal(body, &out); err != nil {
		return nil, err
	}
	if out.Address == "" {
		out.Address = clean
	}
	latest := ""
	if len(out.Transactions) > 0 {
		latest = out.Transactions[0].TxID
	}
	return &BlockchainComSOLInfo{
		Address:         out.Address,
		BalanceLamports: out.Balance,
		BalanceSOL:      float64(out.Balance) / 1e9,
		RecentTxCount:   len(out.Transactions),
		LatestTxID:      latest,
		ExplorerURL:     BlockchainComSOLAddressURL(out.Address),
	}, nil
}

func parseEsploraTxs(raw []byte, ownAddrs map[string]bool, limit int) ([]BitcoinTxRecord, error) {
	var txs []struct {
		TxID   string `json:"txid"`
		Fee    int64  `json:"fee"`
		Status struct {
			Confirmed   bool  `json:"confirmed"`
			BlockTime   int64 `json:"block_time"`
			BlockHeight int64 `json:"block_height"`
		} `json:"status"`
		Vin []struct {
			Prevout *struct {
				Address string `json:"scriptpubkey_address"`
				Value   int64  `json:"value"`
			} `json:"prevout"`
		} `json:"vin"`
		Vout []struct {
			Address string `json:"scriptpubkey_address"`
			Value   int64  `json:"value"`
		} `json:"vout"`
	}
	if err := json.Unmarshal(raw, &txs); err != nil {
		return nil, err
	}
	if len(txs) > limit {
		txs = txs[:limit]
	}
	out := make([]BitcoinTxRecord, 0, len(txs))
	for _, tx := range txs {
		var spent, recv int64
		for _, vin := range tx.Vin {
			if vin.Prevout != nil && ownAddrs[vin.Prevout.Address] {
				spent += vin.Prevout.Value
			}
		}
		for _, vout := range tx.Vout {
			if ownAddrs[vout.Address] {
				recv += vout.Value
			}
		}
		out = append(out, BitcoinTxRecord{
			TxID:        tx.TxID,
			NetSats:     recv - spent,
			FeeSats:     tx.Fee,
			Confirmed:   tx.Status.Confirmed,
			BlockTime:   tx.Status.BlockTime,
			BlockHeight: tx.Status.BlockHeight,
		})
	}
	return out, nil
}

// Explorer URL builders (Blockchain.com, Mempool.space, Solscan).
func BlockchainComBTCAddressURL(addr string) string {
	return DefaultBlockchainExplorerWeb + "/addresses/btc/" + url.PathEscape(strings.TrimSpace(addr))
}
func BlockchainComBTCTxURL(txid string) string {
	return DefaultBlockchainExplorerWeb + "/transactions/btc/" + url.PathEscape(strings.TrimSpace(txid))
}
func BlockchainComSOLAddressURL(addr string) string {
	return DefaultBlockchainExplorerWeb + "/search?search=" + url.QueryEscape(strings.TrimSpace(addr))
}
func MempoolBTCAddressURL(addr string) string {
	return DefaultMempoolWeb + "/address/" + url.PathEscape(strings.TrimSpace(addr))
}
func MempoolBTCTxURL(txid string) string {
	return DefaultMempoolWeb + "/tx/" + url.PathEscape(strings.TrimSpace(txid))
}
func SolscanAddressURL(addr string) string {
	return DefaultSolscanWeb + "/account/" + url.PathEscape(strings.TrimSpace(addr))
}
func SolscanTxURL(sig string) string {
	return DefaultSolscanWeb + "/tx/" + url.PathEscape(strings.TrimSpace(sig))
}

// ---- OutboundSendGuard (1:1 Parity with Android OutboundSendGuard.kt) ----

// SendDecisionStatus mirrors Android SendDecisionStatus.
type SendDecisionStatus string

const (
	DecisionApproved            SendDecisionStatus = "APPROVED"
	DecisionDeniedZeroBalance   SendDecisionStatus = "DENIED_ZERO_BALANCE"
	DecisionDeniedInsufficient  SendDecisionStatus = "DENIED_INSUFFICIENT_BALANCE"
	DecisionDeniedInvalidAmount SendDecisionStatus = "DENIED_INVALID_AMOUNT"
)

// SendApprovalResult holds the live-balance outbound send approval decision.
type SendApprovalResult struct {
	Approved bool               `json:"approved"`
	Status   SendDecisionStatus `json:"status"`
	Message  string             `json:"message"`
}

// EvaluateBTCSend enforces strict live-balance approval/denial before BTC signing/broadcast.
func EvaluateBTCSend(availableSats, requestedSats, estimatedFeeSats int64) SendApprovalResult {
	if requestedSats <= 0 {
		return SendApprovalResult{false, DecisionDeniedInvalidAmount, "SEND DENIED: BTC amount must be greater than 0."}
	}
	if availableSats <= 0 {
		return SendApprovalResult{false, DecisionDeniedZeroBalance, "SEND DENIED: 0 BTC balance in wallet — receive BTC before sending outbound."}
	}
	if estimatedFeeSats < 0 {
		estimatedFeeSats = 0
	}
	totalNeeded := requestedSats + estimatedFeeSats
	if totalNeeded > availableSats {
		return SendApprovalResult{
			Approved: false,
			Status:   DecisionDeniedInsufficient,
			Message:  fmt.Sprintf("SEND DENIED: Insufficient BTC balance (need %.8f BTC incl. fee, available %.8f BTC).", float64(totalNeeded)/1e8, float64(availableSats)/1e8),
		}
	}
	return SendApprovalResult{true, DecisionApproved, "SEND APPROVED: Live BTC balance verified."}
}

// EvaluateSOLSend enforces strict live-balance approval/denial before SOL signing/broadcast.
func EvaluateSOLSend(availableLamports, requestedLamports, estimatedFeeLamports int64) SendApprovalResult {
	if requestedLamports <= 0 {
		return SendApprovalResult{false, DecisionDeniedInvalidAmount, "SEND DENIED: SOL amount must be greater than 0."}
	}
	if availableLamports <= 0 {
		return SendApprovalResult{false, DecisionDeniedZeroBalance, "SEND DENIED: 0 SOL balance in wallet — receive SOL before sending outbound."}
	}
	if estimatedFeeLamports < 0 {
		estimatedFeeLamports = 0
	}
	totalNeeded := requestedLamports + estimatedFeeLamports
	if totalNeeded > availableLamports {
		return SendApprovalResult{
			Approved: false,
			Status:   DecisionDeniedInsufficient,
			Message:  fmt.Sprintf("SEND DENIED: Insufficient SOL balance (need %.6f SOL incl. fee, available %.6f SOL).", float64(totalNeeded)/1e9, float64(availableLamports)/1e9),
		}
	}
	return SendApprovalResult{true, DecisionApproved, "SEND APPROVED: Live SOL balance verified."}
}
