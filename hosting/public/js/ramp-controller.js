(function initAegisRamp(global) {
  'use strict';

  const PAYMEGATE_RELAY_URL = 'https://aegis-paymegate-relay.aegis-wallet-relay.workers.dev';
  const PAYMEGATE_20_METHODS = [
    ['crypto', 'Crypto (BTC / SOL)', 'crypto'], ['stripe', 'Stripe', 'fiat'], ['creditcard', 'Credit Card', 'fiat'],
    ['transak', 'Transak', 'fiat'], ['coinbase', 'Coinbase', 'fiat'], ['skrill', 'Skrill', 'fiat'],
    ['paypal', 'PayPal', 'fiat'], ['robinhood', 'Robinhood', 'fiat'], ['revolut', 'Revolut', 'fiat'],
    ['topper', 'Topper', 'fiat'], ['googlepay', 'Google Pay', 'fiat'], ['applepay', 'Apple Pay', 'fiat'],
    ['binance', 'Binance', 'fiat'], ['banxa', 'Banxa', 'fiat'], ['blockchaincom', 'Blockchain.com', 'fiat'],
    ['particle', 'Particle', 'fiat'], ['cashapp', 'Cash App', 'fiat'], ['venmo', 'Venmo', 'fiat'],
    ['sardine', 'Sardine', 'fiat'], ['interac', 'Interac', 'fiat'],
  ].map(([key, displayName, category]) => ({ key, displayName, category }));

  const BTC_RE = /^(bc1[qpzry9x8gf2tvdw0s3jn54khce6mua7l]{38,87}|[13][1-9A-HJ-NP-Za-km-z]{25,34})$/i;
  const SOL_RE = /^[1-9A-HJ-NP-Za-km-z]{32,44}$/;
  const CRC32_TABLE = Uint32Array.from({ length: 256 }, (_, i) => {
    let c = i;
    for (let k = 0; k < 8; k += 1) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    return c >>> 0;
  });

  function crc32Hex(str) {
    let crc = 0xffffffff;
    for (const b of new TextEncoder().encode(str)) crc = CRC32_TABLE[(crc ^ b) & 0xff] ^ (crc >>> 8);
    return ((crc ^ 0xffffffff) >>> 0).toString(16).padStart(8, '0');
  }

  async function sha256Hex(str) {
    const d = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(str));
    return Array.from(new Uint8Array(d), (b) => b.toString(16).padStart(2, '0')).join('');
  }

  async function checkRelayHealth() {
    const res = await fetch(`${PAYMEGATE_RELAY_URL}/v1/health`, { headers: { Accept: 'application/json' } });
    const data = await res.json();
    return { ok: res.ok && Boolean(data.ok || data.status === 'ok' || (data.data && data.data.status === 'ok')), status: res.status, data };
  }

  async function fetchLivePaymentMethods() {
    const res = await fetch(`${PAYMEGATE_RELAY_URL}/v1/payment-methods`, { headers: { Accept: 'application/json' } });
    if (!res.ok) throw new Error(`Relay HTTP ${res.status}`);
    const j = await res.json();
    const list = (j && j.data && j.data.paymentMethods) || j.paymentMethods || [];
    return list.length ? list.map((m) => ({ key: String(m.key || '').toLowerCase(), displayName: String(m.displayName || m.name || m.key), category: String(m.key || '').toLowerCase() === 'crypto' ? 'crypto' : 'fiat' })) : PAYMEGATE_20_METHODS;
  }

  async function createPayMeGateOrder({ amount, currency, paymentMethodsKeys, description }) {
    if (!(Number(amount) > 0)) throw new Error('Enter a valid positive amount.');
    const keys = Array.isArray(paymentMethodsKeys) && paymentMethodsKeys.length ? paymentMethodsKeys : ['*'];
    const res = await fetch(`${PAYMEGATE_RELAY_URL}/v1/orders`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json; charset=utf-8', Accept: 'application/json' },
      body: JSON.stringify({ amount: Number(amount).toFixed(2), currency: String(currency || 'USD').toUpperCase(), paymentMethodsKeys: keys, description: description || 'Aegis Web Order' }),
    });
    const j = await res.json();
    if (!res.ok) throw new Error((j && j.error && j.error.message) || `Relay HTTP ${res.status}`);
    const d = j.data || j;
    return { orderUUID: d.orderUUID || d.id || '', status: d.status || 'PENDING', amount: d.amount || Number(amount).toFixed(2), currency: d.currency || currency, checkoutUrl: d.checkoutUrl || d.paymentUrl || '' };
  }

  function validAddr(asset, addr) {
    const s = String(addr || '').trim();
    if (!s) return '';
    if (asset === 'BTC' && !BTC_RE.test(s)) throw new Error('Invalid Bitcoin Mainnet address.');
    if (asset === 'SOL' && !SOL_RE.test(s)) throw new Error('Invalid Solana Mainnet-Beta address.');
    return s;
  }

  const PAYBOX_APP_URL = 'https://paybox.sh';
  const PAYBOX_MCP_URL = 'https://api.paybox.sh/mcp';

  async function detectWalletPayPlugins() {
    const applePaySupported = Boolean(global.ApplePaySession && typeof global.ApplePaySession.canMakePayments === 'function' && global.ApplePaySession.canMakePayments());
    let googlePaySupported = false;
    if (typeof global.PaymentRequest === 'function') {
      try {
        const req = new global.PaymentRequest(
          [{ supportedMethods: 'https://google.com/pay', data: { apiVersion: 2, apiVersionMinor: 0, allowedPaymentMethods: [{ type: 'CARD', parameters: { allowedAuthMethods: ['PAN_ONLY', 'CRYPTOGRAM_3DS'], allowedCardNetworks: ['VISA', 'MASTERCARD'] } }] } }],
          { total: { label: 'Check', amount: { currency: 'USD', value: '1.00' } } }
        );
        googlePaySupported = Boolean(await req.canMakePayment());
      } catch (_) {
        googlePaySupported = false;
      }
    }
    return { applePaySupported, googlePaySupported, payBoxUrl: PAYBOX_APP_URL, payBoxMcpUrl: PAYBOX_MCP_URL };
  }

  function buildMoonPayBuyUrl({ asset, walletAddress, amount, currency, paymentMethod }) {
    const a = String(asset || 'BTC').toUpperCase();
    const addr = validAddr(a, walletAddress);
    const u = new URL('https://buy.moonpay.com/v2/buy');
    u.searchParams.set('currencyCode', a.toLowerCase());
    u.searchParams.set('baseCurrencyCode', String(currency || 'USD').toLowerCase());
    if (Number(amount) > 0) u.searchParams.set('baseCurrencyAmount', String(amount));
    if (addr) u.searchParams.set('walletAddress', addr);
    if (paymentMethod) u.searchParams.set('paymentMethod', String(paymentMethod).trim().toLowerCase());
    u.searchParams.set('theme', 'dark');
    return u.toString();
  }

  function buildMoonPayGooglePayUrl(opts) {
    return buildMoonPayBuyUrl({ ...(opts || {}), paymentMethod: 'google_pay' });
  }

  function buildMoonPayApplePayUrl(opts) {
    return buildMoonPayBuyUrl({ ...(opts || {}), paymentMethod: 'apple_pay' });
  }

  function buildMoonPaySellUrl({ asset, walletAddress, amount, currency }) {
    const a = String(asset || 'BTC').toUpperCase();
    const addr = validAddr(a, walletAddress);
    const u = new URL('https://sell.moonpay.com/v2/sell');
    u.searchParams.set('baseCurrencyCode', a.toLowerCase());
    u.searchParams.set('quoteCurrencyCode', String(currency || 'USD').toLowerCase());
    if (addr) u.searchParams.set('refundWalletAddress', addr);
    if (Number(amount) > 0) u.searchParams.set('quoteCurrencyAmount', String(amount));
    u.searchParams.set('theme', 'dark');
    return u.toString();
  }

  async function fetchChangeNowQuote({ fromAsset, toAsset, amount }) {
    const from = String(fromAsset || 'btc').toLowerCase();
    const to = String(toAsset || (from === 'btc' ? 'sol' : 'btc')).toLowerCase();
    const res = await fetch(`https://api.changenow.io/v1/exchange-amount/${encodeURIComponent(amount)}/${from}_${to}`, { headers: { Accept: 'application/json' } });
    const d = await res.json();
    const web = new URL('https://changenow.io/exchange');
    web.searchParams.set('from', from);
    web.searchParams.set('to', to);
    web.searchParams.set('amount', String(amount));
    return { ok: res.ok, from, to, amount: Number(amount), estimatedAmount: d.estimatedAmount || null, speedForecast: d.transactionSpeedForecast || null, launchUrl: web.toString() };
  }

  function parsePaymentUri(raw) {
    const s = String(raw || '').trim();
    if (!s) throw new Error('Enter a payment URI or address.');
    if (/^(bitcoin|solana):/i.test(s)) {
      const isBtc = /^bitcoin:/i.test(s);
      const body = s.slice(isBtc ? 8 : 7);
      const q = body.indexOf('?');
      const address = (q >= 0 ? body.slice(0, q) : body).trim();
      if (!(isBtc ? BTC_RE : SOL_RE).test(address)) throw new Error(`Invalid ${isBtc ? 'Bitcoin' : 'Solana'} address.`);
      const p = new URLSearchParams(q >= 0 ? body.slice(q + 1) : '');
      return { valid: true, scheme: isBtc ? 'BIP-21' : 'Solana Pay', asset: isBtc ? 'BTC' : 'SOL', address, amount: p.get('amount') || null, label: p.get('label') || null, memo: p.get('memo') || p.get('message') || null };
    }
    if (BTC_RE.test(s)) return { valid: true, scheme: 'Raw Address', asset: 'BTC', address: s };
    if (SOL_RE.test(s)) return { valid: true, scheme: 'Raw Address', asset: 'SOL', address: s };
    throw new Error('Unrecognized BTC or SOL payment URI.');
  }

  async function encodeMultipartFramesV2(payload, chunkSize = 180) {
    const clean = String(payload || '').trim();
    const d16 = (await sha256Hex(clean)).slice(0, 16);
    const chunks = [];
    for (let i = 0; i < clean.length; i += chunkSize) chunks.push(clean.slice(i, i + chunkSize));
    return chunks.map((c, i) => `AEGISF2:${d16}:${i + 1}/${chunks.length}:${crc32Hex(c)}:${c}`);
  }

  async function verifyAirGapInput(raw) {
    const lines = String(raw || '').split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
    if (!lines.length) throw new Error('Paste an Air-Gap payload or Base64 PSBT.');
    let assembled = lines[0];
    let frameSummary = null;

    if (lines[0].startsWith('AEGISF2:')) {
      const map = new Map();
      let expDig = null;
      let total = 0;
      for (const l of lines) {
        const rest = l.slice(8);
        const c1 = rest.indexOf(':');
        const c2 = rest.indexOf(':', c1 + 1);
        const c3 = rest.indexOf(':', c2 + 1);
        const d16 = rest.slice(0, c1).toLowerCase();
        const [idx, tot] = rest.slice(c1 + 1, c2).split('/').map(Number);
        const expCrc = rest.slice(c2 + 1, c3).toLowerCase();
        const chunk = rest.slice(c3 + 1);
        if (crc32Hex(chunk) !== expCrc) throw new Error(`Frame ${idx}/${tot} CRC32 mismatch.`);
        expDig ||= d16;
        if (d16 !== expDig) throw new Error('Mixed AEGISF2 digests.');
        total = tot;
        map.set(idx, chunk);
      }
      if (map.size !== total) return { complete: false, receivedFrames: map.size, totalFrames: total, crc32Verified: true };
      assembled = Array.from({ length: total }, (_, i) => map.get(i + 1)).join('');
      const act = (await sha256Hex(assembled)).slice(0, 16);
      if (act !== expDig) throw new Error('Assembled SHA-256 mismatch.');
      frameSummary = { format: 'AEGISF2', frameCount: total, crc32Verified: true, sha256Prefix: act };
    } else if (lines[0].startsWith('AEGISF:')) {
      const map = new Map();
      let total = 0;
      for (const l of lines) {
        const rest = l.slice(7);
        const sep = rest.indexOf(':');
        const [idx, tot] = rest.slice(0, sep).split('/').map(Number);
        total = tot;
        map.set(idx, rest.slice(sep + 1));
      }
      if (map.size !== total) return { complete: false, receivedFrames: map.size, totalFrames: total };
      assembled = Array.from({ length: total }, (_, i) => map.get(i + 1)).join('');
      frameSummary = { format: 'AEGISF', frameCount: total };
    }

    const digest = await sha256Hex(assembled);
    for (const [p, kind] of [['AEGIS-PAIR:', 'WatchOnlyPairing'], ['AEGIS-ONRAMP:', 'ColdOnRampRequest'], ['AEGIS-OFFRAMP:', 'ColdOffRampRequest'], ['AEGIS-SOL-U:', 'UnsignedSolanaTx'], ['AEGIS-SOL-S:', 'SignedSolanaTx']]) {
      if (assembled.startsWith(p)) return { complete: true, kind, sha256: digest, frameSummary, payload: JSON.parse(assembled.slice(p.length)) };
    }
    if (assembled.startsWith('AEGIS-PSBT-U:') || assembled.startsWith('AEGIS-PSBT-S:') || assembled.startsWith('cHNidP')) {
      const b64 = assembled.startsWith('AEGIS-PSBT-') ? assembled.slice(13) : assembled;
      const bytes = Uint8Array.from(atob(b64.trim()), (c) => c.charCodeAt(0));
      if (bytes.length < 5 || bytes[0] !== 0x70 || bytes[1] !== 0x73 || bytes[2] !== 0x62 || bytes[3] !== 0x74 || bytes[4] !== 0xff) throw new Error('Invalid BIP-174 PSBT magic.');
      return { complete: true, kind: assembled.startsWith('AEGIS-PSBT-S:') ? 'SignedBitcoinPsbt' : 'UnsignedBitcoinPsbt', bip174MagicValid: true, psbtByteLength: bytes.length, sha256: digest, frameSummary };
    }
    throw new Error('Unrecognized Air-Gap payload prefix.');
  }

  function evaluateFeePolicy(btcUsd, solUsd) {
    const feeUsd = 0.0001;
    const btcSats = Math.max(1, Math.ceil((feeUsd / (Number(btcUsd) > 0 ? Number(btcUsd) : 95000)) * 1e8));
    const solLamports = Math.max(1, Math.ceil((feeUsd / (Number(solUsd) > 0 ? Number(solUsd) : 185)) * 1e9));
    return { appServiceFeeUsd: feeUsd, bitcoin: { theoreticalSats: btcSats, p2wpkhDustLimitSats: 294, appliedOnChain: btcSats >= 294, onChainSats: btcSats >= 294 ? btcSats : 0 }, solana: { calculatedLamports: solLamports, rentExemptMinimumLamports: 890880 } };
  }

  global.AegisRamp = { PAYMEGATE_RELAY_URL, PAYMEGATE_20_METHODS, PAYBOX_APP_URL, PAYBOX_MCP_URL, detectWalletPayPlugins, checkRelayHealth, fetchLivePaymentMethods, createPayMeGateOrder, buildMoonPayBuyUrl, buildMoonPayGooglePayUrl, buildMoonPayApplePayUrl, buildMoonPaySellUrl, fetchChangeNowQuote, parsePaymentUri, encodeMultipartFramesV2, verifyAirGapInput, evaluateFeePolicy };
})(window);
