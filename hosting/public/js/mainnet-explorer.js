(function initAegisExplorer(global) {
  'use strict';

  const MEMPOOL_API = 'https://mempool.space/api';
  const BLOCKSTREAM_API = 'https://blockstream.info/api';
  const SOLANA_RPCS = ['https://api.mainnet-beta.solana.com', 'https://solana-rpc.publicnode.com'];
  const COINGECKO_URL = 'https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,solana&vs_currencies=usd,eur&include_24hr_change=true';
  const BTC_RE = /^(bc1[qpzry9x8gf2tvdw0s3jn54khce6mua7l]{38,87}|[13][1-9A-HJ-NP-Za-km-z]{25,34})$/i;
  const SOL_RE = /^[1-9A-HJ-NP-Za-km-z]{32,44}$/;

  let latestPrices = { btcUsd: null, solUsd: null, btcChange24h: null, solChange24h: null };

  function detectAddressChain(address) {
    const s = String(address || '').trim();
    if (BTC_RE.test(s)) return 'btc';
    if (SOL_RE.test(s)) return 'sol';
    return null;
  }

  async function req(url, opts, asText) {
    const c = new AbortController();
    const t = setTimeout(() => c.abort(), 14000);
    try {
      const res = await fetch(url, { ...(opts || {}), signal: c.signal });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      return asText ? (await res.text()).trim() : await res.json();
    } finally { clearTimeout(t); }
  }

  async function fetchLivePrices() {
    try {
      const d = await req(COINGECKO_URL);
      latestPrices = {
        btcUsd: d.bitcoin ? Number(d.bitcoin.usd) : null,
        solUsd: d.solana ? Number(d.solana.usd) : null,
        btcChange24h: d.bitcoin ? Number(d.bitcoin.usd_24h_change) : null,
        solChange24h: d.solana ? Number(d.solana.usd_24h_change) : null,
        source: 'CoinGecko',
      };
    } catch {
      const t = await req('https://blockchain.info/ticker');
      latestPrices = { btcUsd: t.USD ? Number(t.USD.last) : null, solUsd: latestPrices.solUsd, btcChange24h: null, solChange24h: null, source: 'Blockchain.info' };
    }
    return latestPrices;
  }

  async function fetchBitcoinNetworkStats() {
    const [fees, tipHeight] = await Promise.all([
      req(`${MEMPOOL_API}/v1/fees/recommended`).catch(async () => {
        const e = await req(`${BLOCKSTREAM_API}/fee-estimates`);
        return { fastestFee: Math.ceil(Number(e['1'] || 12)), halfHourFee: Math.ceil(Number(e['3'] || 8)), economyFee: Math.ceil(Number(e['24'] || 3)) };
      }),
      req(`${MEMPOOL_API}/blocks/tip/height`, null, true).catch(() => req(`${BLOCKSTREAM_API}/blocks/tip/height`, null, true)),
    ]);
    return { fastestFee: Number(fees.fastestFee || 1), halfHourFee: Number(fees.halfHourFee || 1), economyFee: Number(fees.economyFee || 1), tipHeight: Number(tipHeight || 0) };
  }

  async function solanaRpc(method, params) {
    const body = JSON.stringify({ jsonrpc: '2.0', id: Date.now(), method, params: params || [] });
    let lastErr;
    for (const url of SOLANA_RPCS) {
      try {
        const j = await req(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body });
        if (j.error) throw new Error(j.error.message || 'Solana RPC error');
        return { result: j.result, endpoint: url };
      } catch (e) { lastErr = e; }
    }
    throw lastErr || new Error('Solana RPC unreachable');
  }

  async function fetchSolanaSlot() { return Number((await solanaRpc('getSlot', [{ commitment: 'confirmed' }])).result || 0); }

  async function lookupBitcoinAddress(address) {
    const clean = String(address || '').trim();
    const enc = encodeURIComponent(clean);
    let provider = 'Mempool.space';
    let summary;
    let txs;
    try {
      [summary, txs] = await Promise.all([req(`${MEMPOOL_API}/address/${enc}`), req(`${MEMPOOL_API}/address/${enc}/txs`)]);
    } catch {
      provider = 'Blockstream.info';
      [summary, txs] = await Promise.all([req(`${BLOCKSTREAM_API}/address/${enc}`), req(`${BLOCKSTREAM_API}/address/${enc}/txs`)]);
    }
    const cs = summary.chain_stats || {};
    const ms = summary.mempool_stats || {};
    const conf = Number(cs.funded_txo_sum || 0) - Number(cs.spent_txo_sum || 0);
    const unconf = Number(ms.funded_txo_sum || 0) - Number(ms.spent_txo_sum || 0);
    const total = conf + unconf;
    const btc = total / 1e8;
    const lower = clean.toLowerCase();

    return {
      chain: 'BTC',
      address: clean,
      provider,
      balanceDisplay: `${btc.toFixed(8)} BTC`,
      rawUnitDisplay: `${total.toLocaleString()} sats (confirmed ${conf.toLocaleString()}, mempool ${unconf.toLocaleString()})`,
      usdValue: latestPrices.btcUsd ? btc * latestPrices.btcUsd : null,
      txCount: Number(cs.tx_count || 0) + Number(ms.tx_count || 0),
      explorerUrl: `https://www.blockchain.com/explorer/addresses/btc/${enc}`,
      secondaryExplorerUrl: `https://mempool.space/address/${enc}`,
      transactions: (Array.isArray(txs) ? txs.slice(0, 12) : []).map((tx) => {
        const spent = (tx.vin || []).reduce((s, v) => s + (v.prevout && v.prevout.scriptpubkey_address && v.prevout.scriptpubkey_address.toLowerCase() === lower ? Number(v.prevout.value || 0) : 0), 0);
        const rec = (tx.vout || []).reduce((s, o) => s + (o.scriptpubkey_address && o.scriptpubkey_address.toLowerCase() === lower ? Number(o.value || 0) : 0), 0);
        const net = rec - spent;
        return { id: tx.txid, confirmed: Boolean(tx.status && tx.status.confirmed), heightOrSlot: (tx.status && tx.status.block_height) || 'Mempool', time: tx.status && tx.status.block_time ? new Date(tx.status.block_time * 1000).toLocaleString() : 'Pending', deltaDisplay: `${net >= 0 ? '+' : ''}${(net / 1e8).toFixed(8)} BTC`, direction: net >= 0 ? 'IN' : 'OUT', explorerUrl: `https://www.blockchain.com/explorer/transactions/btc/${encodeURIComponent(tx.txid)}` };
      }),
    };
  }

  async function lookupSolanaAddress(address) {
    const clean = String(address || '').trim();
    const [bal, sigs] = await Promise.all([
      solanaRpc('getBalance', [clean, { commitment: 'confirmed' }]),
      solanaRpc('getSignaturesForAddress', [clean, { limit: 12, commitment: 'confirmed' }]),
    ]);
    const lamports = Number((bal.result && bal.result.value) || 0);
    const sol = lamports / 1e9;
    const list = Array.isArray(sigs.result) ? sigs.result : [];
    return {
      chain: 'SOL',
      address: clean,
      provider: bal.endpoint,
      balanceDisplay: `${sol.toFixed(6)} SOL`,
      rawUnitDisplay: `${lamports.toLocaleString()} lamports`,
      usdValue: latestPrices.solUsd ? sol * latestPrices.solUsd : null,
      txCount: list.length,
      explorerUrl: `https://www.blockchain.com/explorer/addresses/sol/${encodeURIComponent(clean)}`,
      secondaryExplorerUrl: `https://solscan.io/account/${encodeURIComponent(clean)}`,
      transactions: list.map((e) => ({ id: e.signature, confirmed: !e.err, heightOrSlot: `Slot ${e.slot}`, time: e.blockTime ? new Date(e.blockTime * 1000).toLocaleString() : 'Confirmed', deltaDisplay: e.err ? 'Failed' : (e.confirmationStatus || 'confirmed'), direction: e.err ? 'OUT' : 'IN', explorerUrl: `https://www.blockchain.com/explorer/transactions/sol/${encodeURIComponent(e.signature)}` })),
    };
  }

  async function lookupAddress(address, chainHint) {
    const detected = chainHint && chainHint !== 'auto' ? chainHint : detectAddressChain(address);
    if (!detected) throw new Error('Unrecognized Bitcoin Mainnet or Solana Mainnet-Beta address.');
    return detected === 'btc' ? lookupBitcoinAddress(address) : lookupSolanaAddress(address);
  }

  global.AegisExplorer = { detectAddressChain, fetchLivePrices, fetchBitcoinNetworkStats, fetchSolanaSlot, lookupAddress, getCachedPrices: () => latestPrices };
})(window);
