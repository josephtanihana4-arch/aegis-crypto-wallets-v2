'use strict';

const { isValidMainnetAddress } = require('../bitcoin/address');
const { isValidSolanaAddress } = require('../solana/transaction');

const DEFAULT_PAYMEGATE_RELAY_URL = 'https://aegis-paymegate-relay.aegis-wallet-relay.workers.dev';
const CHANGENOW_API_BASE = 'https://api.changenow.io/v1';

const PAYMEGATE_20_METHODS = Object.freeze([
  ['crypto', 'Crypto (BTC / SOL)', 'crypto', '5.00'], ['stripe', 'Stripe', 'fiat', '10.00'],
  ['creditcard', 'Credit Card', 'fiat', '15.00'], ['transak', 'Transak', 'fiat', '15.00'],
  ['coinbase', 'Coinbase', 'fiat', '10.00'], ['skrill', 'Skrill', 'fiat', '10.00'],
  ['paypal', 'PayPal', 'fiat', '10.00'], ['robinhood', 'Robinhood', 'fiat', '10.00'],
  ['revolut', 'Revolut', 'fiat', '10.00'], ['topper', 'Topper', 'fiat', '10.00'],
  ['googlepay', 'Google Pay', 'fiat', '10.00'], ['applepay', 'Apple Pay', 'fiat', '10.00'],
  ['binance', 'Binance', 'fiat', '15.00'], ['banxa', 'Banxa', 'fiat', '20.00'],
  ['blockchaincom', 'Blockchain.com', 'fiat', '15.00'], ['particle', 'Particle', 'fiat', '15.00'],
  ['cashapp', 'Cash App', 'fiat', '10.00'], ['venmo', 'Venmo', 'fiat', '10.00'],
  ['sardine', 'Sardine', 'fiat', '15.00'], ['interac', 'Interac', 'fiat', '15.00'],
].map(([key, displayName, category, defaultMinUsd]) => Object.freeze({ key, displayName, category, defaultMinUsd })));

const VALID_METHODS = new Set(PAYMEGATE_20_METHODS.map((m) => m.key));
const UUID_RE = /^[a-zA-Z0-9_-]{4,80}$/;

function validateAddr(asset, addr) {
  const s = String(addr || '').trim();
  if (!s) return null;
  if (asset === 'BTC' && !isValidMainnetAddress(s)) throw new Error(`Invalid Bitcoin Mainnet address: "${s}"`);
  if (asset === 'SOL' && !isValidSolanaAddress(s)) throw new Error(`Invalid Solana address: "${s}"`);
  return s;
}

function buildMoonPayBuyUrl({ currencyCode = 'btc', walletAddress = '', baseCurrencyCode = 'usd', baseCurrencyAmount = '', theme = 'dark', colorCode = '#22d3ee', apiKey = '' } = {}) {
  const code = String(currencyCode).trim().toLowerCase();
  if (code !== 'btc' && code !== 'sol') throw new Error(`Unsupported MoonPay currency "${currencyCode}"`);
  const addr = validateAddr(code.toUpperCase(), walletAddress);
  const url = new URL('https://buy.moonpay.com');
  url.searchParams.set('currencyCode', code);
  url.searchParams.set('baseCurrencyCode', String(baseCurrencyCode).trim().toLowerCase());
  if (addr) url.searchParams.set('walletAddress', addr);
  if (String(baseCurrencyAmount).trim()) { if (!(Number(baseCurrencyAmount) > 0)) throw new Error('Invalid amount'); url.searchParams.set('baseCurrencyAmount', String(baseCurrencyAmount).trim()); }
  if (theme) url.searchParams.set('theme', theme);
  if (colorCode) url.searchParams.set('colorCode', colorCode);
  if (String(apiKey).trim()) url.searchParams.set('apiKey', String(apiKey).trim());
  return url.toString();
}

function buildMoonPaySellUrl({ baseCurrencyCode = 'btc', quoteCurrencyCode = 'usd', baseCurrencyAmount = '', refundWalletAddress = '', theme = 'dark', colorCode = '#f59e0b', apiKey = '' } = {}) {
  const code = String(baseCurrencyCode).trim().toLowerCase();
  if (code !== 'btc' && code !== 'sol') throw new Error(`Unsupported MoonPay sell currency "${baseCurrencyCode}"`);
  const addr = validateAddr(code.toUpperCase(), refundWalletAddress);
  const url = new URL('https://sell.moonpay.com');
  url.searchParams.set('baseCurrencyCode', code);
  url.searchParams.set('quoteCurrencyCode', String(quoteCurrencyCode).trim().toLowerCase());
  if (addr) url.searchParams.set('refundWalletAddress', addr);
  if (String(baseCurrencyAmount).trim()) { if (!(Number(baseCurrencyAmount) > 0)) throw new Error('Invalid amount'); url.searchParams.set('baseCurrencyAmount', String(baseCurrencyAmount).trim()); }
  if (theme) url.searchParams.set('theme', theme);
  if (colorCode) url.searchParams.set('colorCode', colorCode);
  if (String(apiKey).trim()) url.searchParams.set('apiKey', String(apiKey).trim());
  return url.toString();
}

function buildChangeNowExchangeUrl({ from = 'btc', to = 'usdcsol', amount = '', recipientAddress = '' } = {}) {
  const url = new URL('https://changenow.io/exchange');
  url.searchParams.set('from', String(from).trim().toLowerCase());
  url.searchParams.set('to', String(to).trim().toLowerCase());
  if (String(amount).trim()) url.searchParams.set('amount', String(amount).trim());
  if (String(recipientAddress).trim()) url.searchParams.set('toAddress', String(recipientAddress).trim());
  return url.toString();
}

class RampApiClient {
  constructor(options = {}) {
    this.relayBaseUrl = String(options.relayBaseUrl || DEFAULT_PAYMEGATE_RELAY_URL).replace(/\/+$/, '');
    this.changeNowApiKey = options.changeNowApiKey ? String(options.changeNowApiKey).trim() : '';
    this.timeoutMs = Number(options.timeoutMs || 15000);
    this.fetchFn = options.fetchFn || globalThis.fetch;
    this.priceCacheTtlMs = Number(options.priceCacheTtlMs || 30000);
    this._priceCache = null;
  }

  async _json(url, init = {}) {
    const c = new AbortController();
    const t = setTimeout(() => c.abort(), this.timeoutMs);
    try {
      const res = await this.fetchFn(url, { ...init, signal: init.signal || c.signal, headers: { Accept: 'application/json', ...(init.headers || {}) } });
      const text = await res.text();
      let parsed = null;
      try { parsed = text ? JSON.parse(text) : null; } catch { parsed = { raw: text }; }
      if (!res.ok) throw new Error(`Ramp API (${res.status}): ${(parsed && parsed.error && parsed.error.message) || (parsed && parsed.message) || res.status}`);
      return parsed;
    } finally { clearTimeout(t); }
  }

  async checkRelayHealth() {
    const data = await this._json(`${this.relayBaseUrl}/v1/health`);
    return { ok: Boolean(data && (data.ok === true || data.status === 'ok' || (data.data && data.data.status === 'ok'))), relayBaseUrl: this.relayBaseUrl, raw: data };
  }

  async getPaymentMethods({ forceFetch = false, fallbackOnError = false } = {}) {
    try {
      const r = await this._json(`${this.relayBaseUrl}/v1/payment-methods${forceFetch ? '?forceFetch=true' : ''}`);
      const list = (r && r.data && r.data.paymentMethods) || r.paymentMethods || [];
      const methods = list.map((m) => ({ key: String(m.key || '').toLowerCase(), displayName: String(m.displayName || m.name || m.key), minimumAmount: String(m.minimumAmount || '10.00'), minimumCurrency: String(m.minimumCurrency || 'USD').toUpperCase(), status: String(m.status || 'AVAILABLE'), isCrypto: String(m.key || '').toLowerCase() === 'crypto' }));
      return { source: 'live-relay', count: methods.length, methods };
    } catch (err) {
      if (!fallbackOnError) throw err;
      return { source: 'catalog-fallback', count: PAYMEGATE_20_METHODS.length, methods: PAYMEGATE_20_METHODS.map((m) => ({ ...m, minimumAmount: m.defaultMinUsd, minimumCurrency: 'USD', status: 'AVAILABLE', isCrypto: m.category === 'crypto' })), error: err.message };
    }
  }

  async getRelayWalletConfig() {
    const d = ((await this._json(`${this.relayBaseUrl}/v1/wallet`)) || {}).data || {};
    const cw = d.cryptoWallets || {};
    return { configured: Boolean(d.configured || cw.btc || cw.solana || d.payoutWallet), payoutWallet: String(d.payoutWallet || ''), btcWallet: String(cw.btc || ''), solanaWallet: String(cw.solana || '') };
  }

  async createPayMeGateOrder({ amount, currency = 'USD', paymentMethodsKeys = ['*'], description = '', customerEmail = '', externalId = '' }) {
    const cleanAmt = String(amount ?? '').trim();
    if (!/^[0-9]{1,18}(\.[0-9]{1,2})?$/.test(cleanAmt) || !(Number(cleanAmt) > 0)) throw new Error('Invalid order amount');
    const cur = String(currency).trim().toUpperCase();
    if (!/^[A-Z]{3}$/.test(cur)) throw new Error('Invalid ISO currency');
    const keys = paymentMethodsKeys.map((k) => String(k).trim().toLowerCase()).filter(Boolean);
    if (!keys.length || keys.some((k) => k !== '*' && !VALID_METHODS.has(k))) throw new Error('Invalid paymentMethodsKeys');
    const body = { amount: cleanAmt, currency: cur, paymentMethodsKeys: keys };
    if (description) body.description = String(description).trim();
    if (customerEmail) body.customerEmail = String(customerEmail).trim();
    if (externalId) body.externalId = String(externalId).trim();
    const r = await this._json(`${this.relayBaseUrl}/v1/orders`, { method: 'POST', headers: { 'Content-Type': 'application/json; charset=utf-8' }, body: JSON.stringify(body) });
    const d = (r && r.data) || r;
    return { orderUUID: String(d.orderUUID || d.id || ''), amount: String(d.amount || cleanAmt), currency: String(d.currency || cur), status: String(d.status || 'PENDING'), checkoutUrl: String(d.checkoutUrl || d.paymentUrl || ''), paymentMethodsKeys: Array.isArray(d.paymentMethodsKeys) ? d.paymentMethodsKeys : keys, raw: d };
  }

  async getPayMeGateOrderStatus(id) {
    if (!UUID_RE.test(String(id || ''))) throw new Error('Invalid orderUUID');
    const r = await this._json(`${this.relayBaseUrl}/v1/orders/${encodeURIComponent(id)}`);
    return (r && r.data) || r;
  }

  async cancelPayMeGateOrder(id) {
    if (!UUID_RE.test(String(id || ''))) throw new Error('Invalid orderUUID');
    const r = await this._json(`${this.relayBaseUrl}/v1/orders/${encodeURIComponent(id)}/cancel`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
    return (r && r.data) || r;
  }

  async listPayMeGateProducts() {
    const r = await this._json(`${this.relayBaseUrl}/v1/products`);
    const d = (r && r.data) || r;
    return Array.isArray(d) ? d : (Array.isArray(d.products) ? d.products : []);
  }

  async getChangeNowCurrencies({ activeOnly = true } = {}) {
    const list = await this._json(`${CHANGENOW_API_BASE}/currencies${activeOnly ? '?active=true' : ''}`);
    return Array.isArray(list) ? list.map((c) => ({ ticker: String(c.ticker || '').toLowerCase(), name: String(c.name || ''), isFiat: Boolean(c.isFiat), featured: Boolean(c.featured) })) : [];
  }

  async getChangeNowMinAmount(from, to) {
    const qs = this.changeNowApiKey ? `?api_key=${encodeURIComponent(this.changeNowApiKey)}` : '';
    const d = await this._json(`${CHANGENOW_API_BASE}/min-amount/${encodeURIComponent(from.toLowerCase())}_${encodeURIComponent(to.toLowerCase())}${qs}`);
    return { from: from.toLowerCase(), to: to.toLowerCase(), minAmount: Number(d.minAmount || 0) };
  }

  async getChangeNowEstimatedAmount({ fromCurrency, toCurrency, amount }) {
    if (!(Number(amount) > 0)) throw new Error('Invalid ChangeNOW amount');
    const from = fromCurrency.toLowerCase();
    const to = toCurrency.toLowerCase();
    const qs = this.changeNowApiKey ? `?api_key=${encodeURIComponent(this.changeNowApiKey)}` : '';
    const d = await this._json(`${CHANGENOW_API_BASE}/exchange-amount/${encodeURIComponent(String(amount))}/${encodeURIComponent(from)}_${encodeURIComponent(to)}${qs}`);
    return { from, to, fromAmount: Number(amount), estimatedAmount: Number(d.estimatedAmount || 0), transactionSpeedForecast: String(d.transactionSpeedForecast || '') };
  }

  async getLiveCryptoPrices({ vsCurrencies = ['usd', 'eur', 'gbp'], forceRefresh = false } = {}) {
    const now = Date.now();
    if (!forceRefresh && this._priceCache && now - this._priceCache.fetchedAt < this.priceCacheTtlMs) return this._priceCache.data;
    try {
      const d = await this._json(`https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,solana&vs_currencies=${encodeURIComponent(vsCurrencies.join(','))}&include_24hr_change=true`);
      const map = (c = {}) => ({ usd: Number(c.usd || 0), eur: c.eur ?? null, gbp: c.gbp ?? null, change24hPct: c.usd_24h_change ?? null });
      const out = { provider: 'coingecko', fetchedAt: new Date(now).toISOString(), btc: map(d.bitcoin), sol: map(d.solana) };
      this._priceCache = { fetchedAt: now, data: out };
      return out;
    } catch (err) {
      const t = await this._json('https://blockchain.info/ticker');
      const out = { provider: 'blockchain.info-fallback', fetchedAt: new Date(now).toISOString(), warning: err.message, btc: { usd: Number((t.USD && t.USD.last) || 0), eur: (t.EUR && t.EUR.last) || null, gbp: (t.GBP && t.GBP.last) || null, change24hPct: null }, sol: { usd: null, eur: null, gbp: null, change24hPct: null } };
      this._priceCache = { fetchedAt: now, data: out };
      return out;
    }
  }
}

module.exports = { DEFAULT_PAYMEGATE_RELAY_URL, PAYMEGATE_20_METHODS, buildMoonPayBuyUrl, buildMoonPaySellUrl, buildChangeNowExchangeUrl, RampApiClient };
