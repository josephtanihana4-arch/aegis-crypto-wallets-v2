'use strict';

const { LAMPORTS_PER_SOL, TOKEN_PROGRAM_ID, isValidSolanaAddress } = require('../solana/transaction');

const DEFAULT_SOLANA_ENDPOINTS = Object.freeze(['https://api.mainnet-beta.solana.com', 'https://solana-rpc.publicnode.com']);
const EXPLORER_ADDR_BASE = 'https://www.blockchain.com/explorer/addresses/sol/';
const EXPLORER_TX_BASE = 'https://www.blockchain.com/explorer/transactions/sol/';
const SOLSCAN_TX_BASE = 'https://solscan.io/tx/';

class SolanaRpcError extends Error {
  constructor(message, { code = null, data = null, endpoint = null } = {}) {
    super(message);
    this.name = 'SolanaRpcError';
    this.code = code;
    this.data = data;
    this.endpoint = endpoint;
  }
}

class SolanaRpcClient {
  constructor(options = {}) {
    this.endpoints = Array.isArray(options.endpoints) && options.endpoints.length
      ? options.endpoints.slice()
      : (options.rpcUrl ? [String(options.rpcUrl)] : DEFAULT_SOLANA_ENDPOINTS.slice());
    this.commitment = options.commitment || 'confirmed';
    this.timeoutMs = Number(options.timeoutMs || 15000);
    this.fetchFn = options.fetchFn || globalThis.fetch;
    this._nextId = 1;
    if (typeof this.fetchFn !== 'function') throw new Error('fetchFn required');
  }

  _assertAddress(addr) {
    const clean = String(addr || '').trim();
    if (!isValidSolanaAddress(clean)) throw new Error(`Invalid Solana address: "${clean}"`);
    return clean;
  }

  getExplorerAddressUrl(addr) { return `${EXPLORER_ADDR_BASE}${encodeURIComponent(addr)}`; }
  getExplorerTxUrl(sig) { return `${EXPLORER_TX_BASE}${encodeURIComponent(sig)}`; }
  getSolscanTxUrl(sig) { return `${SOLSCAN_TX_BASE}${encodeURIComponent(sig)}`; }

  async rpcCall(method, params = []) {
    const payload = JSON.stringify({ jsonrpc: '2.0', id: this._nextId++, method, params });
    const errors = [];
    for (const endpoint of this.endpoints) {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), this.timeoutMs);
      try {
        const res = await this.fetchFn(endpoint, { method: 'POST', signal: controller.signal, headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, body: payload });
        if (!res.ok) { errors.push(`${endpoint} HTTP ${res.status}`); continue; }
        const json = await res.json();
        if (json.error) {
          throw new SolanaRpcError(`Solana RPC ${method} (${json.error.code}): ${json.error.message}`, { code: json.error.code, data: json.error.data || null, endpoint });
        }
        return { result: json.result, endpoint };
      } catch (err) {
        if (err instanceof SolanaRpcError && err.code !== -32005 && err.code !== 429) throw err;
        errors.push(`${endpoint} ${err.message}`);
      } finally { clearTimeout(timer); }
    }
    throw new Error(`All Solana RPC endpoints failed for ${method}: ${errors.join(' | ')}`);
  }

  async getHealth() { const { result, endpoint } = await this.rpcCall('getHealth'); return { healthy: result === 'ok', status: result, endpoint }; }
  async getSlot(commitment = this.commitment) { const { result, endpoint } = await this.rpcCall('getSlot', [{ commitment }]); return { slot: Number(result), endpoint }; }
  async getEpochInfo(commitment = this.commitment) { const { result, endpoint } = await this.rpcCall('getEpochInfo', [{ commitment }]); return { ...result, endpoint }; }

  async getBalance(address, commitment = this.commitment) {
    const clean = this._assertAddress(address);
    const { result, endpoint } = await this.rpcCall('getBalance', [clean, { commitment }]);
    const lamports = BigInt(result && result.value !== undefined ? result.value : 0);
    return { address: clean, lamports, sol: Number(lamports) / Number(LAMPORTS_PER_SOL), contextSlot: result && result.context ? Number(result.context.slot) : null, endpoint, explorerUrl: this.getExplorerAddressUrl(clean) };
  }

  async getAccountInfo(address, commitment = this.commitment) {
    const clean = this._assertAddress(address);
    const { result, endpoint } = await this.rpcCall('getAccountInfo', [clean, { encoding: 'base64', commitment }]);
    return { address: clean, contextSlot: result && result.context ? Number(result.context.slot) : null, value: result ? result.value : null, endpoint };
  }

  async getMinimumBalanceForRentExemption(dataLength = 0) {
    const { result, endpoint } = await this.rpcCall('getMinimumBalanceForRentExemption', [Number(dataLength)]);
    return { dataLength: Number(dataLength), lamports: BigInt(result), sol: Number(result) / Number(LAMPORTS_PER_SOL), endpoint };
  }

  async getLatestBlockhash(commitment = 'finalized') {
    const { result, endpoint } = await this.rpcCall('getLatestBlockhash', [{ commitment }]);
    const v = (result && result.value) || {};
    if (!v.blockhash) throw new Error('Empty blockhash from Solana RPC');
    return { blockhash: String(v.blockhash), lastValidBlockHeight: Number(v.lastValidBlockHeight || 0), contextSlot: result && result.context ? Number(result.context.slot) : null, endpoint };
  }

  async getFeeForMessage(messageBase64, commitment = this.commitment) {
    const { result, endpoint } = await this.rpcCall('getFeeForMessage', [String(messageBase64 || '').trim(), { commitment }]);
    return { lamports: result && result.value != null ? BigInt(result.value) : null, endpoint };
  }

  async getSignaturesForAddress(address, options = {}) {
    const clean = this._assertAddress(address);
    const params = { limit: Math.min(100, Math.max(1, Number(options.limit || 20))), commitment: options.commitment || this.commitment };
    if (options.before) params.before = String(options.before);
    const { result, endpoint } = await this.rpcCall('getSignaturesForAddress', [clean, params]);
    return {
      address: clean,
      endpoint,
      signatures: (Array.isArray(result) ? result : []).map((e) => ({
        signature: String(e.signature), slot: Number(e.slot || 0), blockTime: e.blockTime ? Number(e.blockTime) : null,
        confirmationStatus: e.confirmationStatus || null, err: e.err || null, memo: e.memo || null,
        explorerUrl: this.getExplorerTxUrl(e.signature), solscanUrl: this.getSolscanTxUrl(e.signature),
      })),
    };
  }

  async getTransaction(signature, commitment = 'confirmed') {
    const sig = String(signature || '').trim();
    const { result, endpoint } = await this.rpcCall('getTransaction', [sig, { encoding: 'jsonParsed', maxSupportedTransactionVersion: 0, commitment }]);
    return { signature: sig, transaction: result, endpoint };
  }

  async simulateTransaction(wireTxBase64, options = {}) {
    const { result, endpoint } = await this.rpcCall('simulateTransaction', [String(wireTxBase64 || '').trim(), { encoding: 'base64', sigVerify: options.sigVerify !== false, replaceRecentBlockhash: Boolean(options.replaceRecentBlockhash), commitment: options.commitment || this.commitment }]);
    const v = (result && result.value) || {};
    return { ok: v.err == null, err: v.err || null, logs: Array.isArray(v.logs) ? v.logs : [], unitsConsumed: v.unitsConsumed ?? null, endpoint };
  }

  async sendTransaction(wireTxBase64, options = {}) {
    const { result, endpoint } = await this.rpcCall('sendTransaction', [String(wireTxBase64 || '').trim(), { encoding: 'base64', skipPreflight: Boolean(options.skipPreflight), preflightCommitment: options.preflightCommitment || this.commitment, maxRetries: options.maxRetries ?? 3 }]);
    const signature = String(result);
    return { signature, endpoint, explorerUrl: this.getExplorerTxUrl(signature), solscanUrl: this.getSolscanTxUrl(signature) };
  }

  async getTokenAccountsByOwner(ownerAddress, programId = TOKEN_PROGRAM_ID) {
    const clean = this._assertAddress(ownerAddress);
    const { result, endpoint } = await this.rpcCall('getTokenAccountsByOwner', [clean, { programId }, { encoding: 'jsonParsed', commitment: this.commitment }]);
    const list = Array.isArray(result && result.value) ? result.value : [];
    return {
      owner: clean,
      endpoint,
      tokens: list.map((item) => {
        const info = item.account && item.account.data && item.account.data.parsed && item.account.data.parsed.info;
        return { pubkey: item.pubkey, mint: info ? info.mint : null, amount: info && info.tokenAmount ? info.tokenAmount.amount : '0', decimals: info && info.tokenAmount ? Number(info.tokenAmount.decimals) : 0, uiAmountString: info && info.tokenAmount ? String(info.tokenAmount.uiAmountString || '0') : '0' };
      }),
    };
  }
}

module.exports = { DEFAULT_SOLANA_ENDPOINTS, SolanaRpcError, SolanaRpcClient };
