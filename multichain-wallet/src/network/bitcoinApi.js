'use strict';

const { isValidBitcoinAddress } = require('../bitcoin/address');

const DEFAULT_ENDPOINTS = Object.freeze({
  mainnet: Object.freeze({
    mempool: 'https://mempool.space/api',
    blockstream: 'https://blockstream.info/api',
    blockchainInfo: 'https://blockchain.info',
    blockchainGateway: 'https://api.blockchain.info/explorer-gateway-kt/btc/blocks',
    explorerTxBase: 'https://www.blockchain.com/explorer/transactions/btc/',
    explorerAddressBase: 'https://www.blockchain.com/explorer/addresses/btc/',
    mempoolTxBase: 'https://mempool.space/tx/',
  }),
  testnet: Object.freeze({
    mempool: 'https://mempool.space/testnet/api',
    blockstream: 'https://blockstream.info/testnet/api',
    blockchainInfo: null,
    blockchainGateway: null,
    explorerTxBase: 'https://mempool.space/testnet/tx/',
    explorerAddressBase: 'https://mempool.space/testnet/address/',
    mempoolTxBase: 'https://mempool.space/testnet/tx/',
  }),
});

class BitcoinApiClient {
  constructor(options = {}) {
    this.network = options.network === 'testnet' ? 'testnet' : 'mainnet';
    this.endpoints = { ...DEFAULT_ENDPOINTS[this.network], ...(options.endpoints || {}) };
    this.timeoutMs = Number(options.timeoutMs || 15000);
    this.fetchFn = options.fetchFn || globalThis.fetch;
    if (typeof this.fetchFn !== 'function') throw new Error('fetchFn required');
  }

  async _fetch(url, init = {}) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), this.timeoutMs);
    try { return await this.fetchFn(url, { ...init, signal: init.signal || controller.signal, headers: { Accept: 'application/json', ...(init.headers || {}) } }); }
    finally { clearTimeout(timer); }
  }

  async _esplora(path, asText = false) {
    const errors = [];
    for (const base of [this.endpoints.mempool, this.endpoints.blockstream].filter(Boolean)) {
      try {
        const res = await this._fetch(`${base.replace(/\/+$/, '')}${path}`, asText ? { headers: { Accept: 'text/plain' } } : {});
        if (!res.ok) { errors.push(`${base} HTTP ${res.status}`); continue; }
        return { data: asText ? (await res.text()).trim() : await res.json(), provider: base };
      } catch (err) { errors.push(`${base} ${err.message}`); }
    }
    throw new Error(`Bitcoin Esplora providers failed for ${path}: ${errors.join(' | ')}`);
  }

  _assertAddress(address) {
    const clean = String(address || '').trim();
    if (!isValidBitcoinAddress(clean, this.network)) throw new Error(`Invalid Bitcoin ${this.network} address: "${clean}"`);
    return clean;
  }

  getExplorerAddressUrl(addr) { return `${this.endpoints.explorerAddressBase}${encodeURIComponent(addr)}`; }
  getExplorerTxUrl(txid) { return `${this.endpoints.explorerTxBase}${encodeURIComponent(txid)}`; }

  async getAddressSummary(address) {
    const clean = this._assertAddress(address);
    try {
      const { data, provider } = await this._esplora(`/address/${encodeURIComponent(clean)}`);
      const c = data.chain_stats || {};
      const m = data.mempool_stats || {};
      const confirmedSats = Number(c.funded_txo_sum || 0) - Number(c.spent_txo_sum || 0);
      const unconfirmedSats = Number(m.funded_txo_sum || 0) - Number(m.spent_txo_sum || 0);
      const totalSats = confirmedSats + unconfirmedSats;
      return { address: clean, network: this.network, provider, confirmedSats, unconfirmedSats, totalSats, btcBalance: totalSats / 1e8, txCount: Number(c.tx_count || 0) + Number(m.tx_count || 0), explorerUrl: this.getExplorerAddressUrl(clean) };
    } catch (err) {
      if (!this.endpoints.blockchainInfo) throw err;
      const res = await this._fetch(`${this.endpoints.blockchainInfo}/rawaddr/${encodeURIComponent(clean)}?limit=0`);
      if (!res.ok) throw new Error(`${err.message} | Blockchain.info HTTP ${res.status}`);
      const d = await res.json();
      const totalSats = Number(d.final_balance || 0);
      return { address: clean, network: this.network, provider: this.endpoints.blockchainInfo, confirmedSats: totalSats, unconfirmedSats: 0, totalSats, btcBalance: totalSats / 1e8, txCount: Number(d.n_tx || 0), explorerUrl: this.getExplorerAddressUrl(clean) };
    }
  }

  async getAddressUtxos(address) {
    const clean = this._assertAddress(address);
    const { data, provider } = await this._esplora(`/address/${encodeURIComponent(clean)}/utxo`);
    return {
      address: clean,
      provider,
      utxos: (Array.isArray(data) ? data : []).map((u) => ({
        txid: String(u.txid),
        vout: Number(u.vout),
        value: Number(u.value),
        confirmed: Boolean(u.status && u.status.confirmed),
        blockHeight: u.status && u.status.block_height ? Number(u.status.block_height) : null,
        blockHash: (u.status && u.status.block_hash) || null,
        blockTime: u.status && u.status.block_time ? Number(u.status.block_time) : null,
      })),
    };
  }

  async getRecommendedFeeRates() {
    if (this.endpoints.mempool) {
      try {
        const res = await this._fetch(`${this.endpoints.mempool.replace(/\/+$/, '')}/v1/fees/recommended`);
        if (res.ok) {
          const d = await res.json();
          return { provider: this.endpoints.mempool, fastestFee: Number(d.fastestFee || 1), halfHourFee: Number(d.halfHourFee || 1), hourFee: Number(d.hourFee || 1), economyFee: Number(d.economyFee || 1), minimumFee: Number(d.minimumFee || 1) };
        }
      } catch {}
    }
    const { data, provider } = await this._esplora('/fee-estimates');
    const pick = (b, fb) => Math.max(1, Math.ceil(Number(data[String(b)] || fb)));
    return { provider, fastestFee: pick(1, 15), halfHourFee: pick(3, 10), hourFee: pick(6, 6), economyFee: pick(24, 3), minimumFee: pick(144, 1) };
  }

  async getAddressTransactions(address, limit = 25) {
    const clean = this._assertAddress(address);
    const { data, provider } = await this._esplora(`/address/${encodeURIComponent(clean)}/txs`);
    const targetLower = clean.toLowerCase();
    const transactions = (Array.isArray(data) ? data.slice(0, Math.max(1, Number(limit) || 25)) : []).map((tx) => {
      const spentSats = (tx.vin || []).reduce((s, v) => s + (v.prevout && v.prevout.scriptpubkey_address && v.prevout.scriptpubkey_address.toLowerCase() === targetLower ? Number(v.prevout.value || 0) : 0), 0);
      const receivedSats = (tx.vout || []).reduce((s, o) => s + (o.scriptpubkey_address && o.scriptpubkey_address.toLowerCase() === targetLower ? Number(o.value || 0) : 0), 0);
      const netSats = receivedSats - spentSats;
      return { txid: String(tx.txid), confirmed: Boolean(tx.status && tx.status.confirmed), blockHeight: tx.status && tx.status.block_height ? Number(tx.status.block_height) : null, blockTime: tx.status && tx.status.block_time ? Number(tx.status.block_time) : null, feeSats: Number(tx.fee || 0), weight: Number(tx.weight || 0), vsize: tx.weight ? Math.ceil(Number(tx.weight) / 4) : Number(tx.size || 0), receivedSats, spentSats, netSats, direction: netSats >= 0 ? 'IN' : 'OUT', explorerUrl: this.getExplorerTxUrl(tx.txid), mempoolUrl: `${this.endpoints.mempoolTxBase}${encodeURIComponent(tx.txid)}` };
    });
    return { address: clean, provider, transactions };
  }

  async getLatestBlock() {
    try {
      const [h, hash] = await Promise.all([this._esplora('/blocks/tip/height', true), this._esplora('/blocks/tip/hash', true)]);
      return { network: this.network, provider: h.provider, height: Number(h.data), hash: hash.data };
    } catch (err) {
      if (!this.endpoints.blockchainGateway) throw err;
      const res = await this._fetch(this.endpoints.blockchainGateway, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ network: 'BTC', limit: 1 }) });
      if (!res.ok) throw new Error(`${err.message} | Blockchain.com Gateway HTTP ${res.status}`);
      const json = await res.json();
      return { network: this.network, provider: this.endpoints.blockchainGateway, height: Number(json.currentHeight || 0), hash: (json.blocks && json.blocks[0] && json.blocks[0].hash) || null };
    }
  }

  async getRawTransaction(txid) {
    const clean = String(txid || '').trim().toLowerCase();
    if (!/^[0-9a-f]{64}$/.test(clean)) throw new Error(`Invalid txid: "${txid}"`);
    const { data, provider } = await this._esplora(`/tx/${clean}/hex`, true);
    return { txid: clean, rawHex: data, provider };
  }

  async broadcastTransaction(rawTxHex) {
    const hex = String(rawTxHex || '').trim().replace(/^0x/i, '');
    if (hex.length < 120 || hex.length % 2 !== 0 || !/^[0-9a-fA-F]+$/.test(hex)) throw new Error('Invalid raw Bitcoin transaction hex');
    const errors = [];
    for (const base of [this.endpoints.mempool, this.endpoints.blockstream].filter(Boolean)) {
      try {
        const res = await this._fetch(`${base.replace(/\/+$/, '')}/tx`, { method: 'POST', headers: { 'Content-Type': 'text/plain', Accept: 'text/plain' }, body: hex });
        const body = (await res.text()).trim();
        if (!res.ok || !/^[0-9a-fA-F]{64}$/.test(body)) { errors.push(`${base} HTTP ${res.status}: ${body.slice(0, 120)}`); continue; }
        const txid = body.toLowerCase();
        return { txid, provider: base, explorerUrl: this.getExplorerTxUrl(txid), mempoolUrl: `${this.endpoints.mempoolTxBase}${txid}` };
      } catch (err) { errors.push(`${base} ${err.message}`); }
    }
    throw new Error(`Broadcast rejected: ${errors.join(' | ')}`);
  }
}

module.exports = { DEFAULT_ENDPOINTS, BitcoinApiClient };
