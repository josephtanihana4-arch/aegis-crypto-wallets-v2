(function initAegisPortalApp(global) {
  'use strict';

  const RELEASE_BASE = 'https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/';
  const DOWNLOADS = [
    [['iphone', 'ipad'], 'iPhone & iPad (.ipa)', 'iOS/iPadOS 16+ · Unified com.aegis.wallet.apple + Passkey', 'AegisWallet-iOS.ipa', '2.3 MB', 'iPhone + iPad'],
    [['mac'], 'Mac Universal (.dmg)', 'macOS 13+ Apple Silicon + Intel · Zero .zip', 'AegisWallet-macOS.dmg', '1.9 MB', 'macOS DMG'],
    [['mac'], 'Mac Universal (.pkg)', 'Apple Silicon + Intel .app installer', 'AegisWallet-macOS.pkg', '1.6 MB', 'macOS PKG'],
    [['android'], 'Android Hot (.apk)', 'BTC/SOL spend, Passkey, 20-Method Ramp', 'AegisHotWallet.apk', '5.1 MB', 'Android Hot'],
    [['android'], 'Android Cold (.apk)', 'Zero-internet offline PSBT & SOL signer', 'AegisColdVault.apk', '4.9 MB', 'Android Cold'],
    [['windows'], 'Windows 64-bit (.exe)', 'PE32+ x86_64 native desktop wallet', 'AegisWallet-windows-x64.exe', '5.8 MB', 'Windows x64'],
    [['linux'], 'Linux 64-bit Native', 'Standalone ELF x86_64 desktop binary', 'AegisWallet-linux-x64', '6.4 MB', 'Linux x64'],
    [['mac'], 'macOS Binary (arm64)', 'Apple Silicon native binary', 'AegisWallet-macos-arm64', '6.2 MB', 'Apple Silicon'],
    [['mac'], 'macOS Binary (x86_64)', 'Intel Mac native binary', 'AegisWallet-macos-x64', '6.5 MB', 'Intel Mac'],
  ];

  const selectedMethods = new Set(['applepay', 'stripe', 'crypto']);
  let device = { id: 'desktop', label: 'Desktop Browser' };
  const $ = (id) => document.getElementById(id);

  function el(tag, attrs, ...children) {
    const n = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (k === 'className') n.className = v;
      else if (k === 'style') Object.assign(n.style, v);
      else if (k.startsWith('on') && typeof v === 'function') n.addEventListener(k.slice(2).toLowerCase(), v);
      else n.setAttribute(k, v);
    }
    for (const ch of children.flat()) if (ch != null) n.appendChild(typeof ch === 'string' ? document.createTextNode(ch) : ch);
    return n;
  }

  function detectDevice() {
    const ua = navigator.userAgent || '';
    const plat = (navigator.userAgentData && navigator.userAgentData.platform) || navigator.platform || '';
    const orient = global.innerWidth > global.innerHeight ? 'Landscape' : 'Portrait';
    if (/iPhone/i.test(ua)) return { id: 'iphone', label: `iPhone (iOS · ${orient})` };
    if (/iPad/i.test(ua) || (/Mac/i.test(plat) && (navigator.maxTouchPoints || 0) > 1)) return { id: 'ipad', label: `iPad (iPadOS · ${orient})` };
    if (/Macintosh|MacIntel|Mac OS X/i.test(ua) || /Mac/i.test(plat)) return { id: 'mac', label: 'Mac (macOS Universal)' };
    if (/Android/i.test(ua)) return { id: 'android', label: `Android ${Math.min(global.innerWidth, global.innerHeight) >= 600 ? 'Tablet' : 'Phone'} (${orient})` };
    if (/Windows/i.test(ua) || /Win/i.test(plat)) return { id: 'windows', label: 'Windows 64-bit' };
    if (/Linux/i.test(ua) || /Linux/i.test(plat)) return { id: 'linux', label: 'Linux Desktop' };
    return { id: 'desktop', label: 'Desktop Browser' };
  }

  function setStatus(node, text, cls) {
    if (!node) return;
    node.textContent = text;
    node.className = `status-box${cls ? ` ${cls}` : ''}`;
  }

  function switchTab(id) {
    document.querySelectorAll('.tab-btn').forEach((b) => { const on = b.dataset.tab === id; b.classList.toggle('active', on); b.setAttribute('aria-selected', String(on)); });
    document.querySelectorAll('.panel').forEach((p) => { const on = p.id === `panel-${id}`; p.hidden = !on; p.classList.toggle('active', on); });
    if (global.history && global.history.replaceState) global.history.replaceState(null, '', `#${id}`);
  }

  function renderRegistry() {
    const list = $('pk-registry-list');
    list.textContent = '';
    const entries = global.AegisPasskey.loadRegistry();
    if (!entries.length) { list.appendChild(el('p', { className: 'muted small' }, 'No passkeys stored in this browser yet.')); return; }
    for (const item of entries) {
      list.appendChild(el('div', { className: 'registry-item' },
        el('div', {}, el('strong', {}, item.displayName || item.userName), el('div', { className: 'muted small mono' }, `${String(item.credentialId).slice(0, 26)}… · ${item.rpId}`)),
        el('div', { className: 'muted small' }, `${item.deviceLabel || 'Device'} · ${item.backupState ? 'iCloud' : 'Platform'}`),
      ));
    }
  }

  function renderMethods(methods) {
    const grid = $('payment-methods-grid');
    grid.textContent = '';
    for (const m of methods) {
      const btn = el('button', {
        type: 'button',
        className: `method-chip ${m.category === 'crypto' ? 'crypto' : ''} ${selectedMethods.has(m.key) ? 'selected' : ''}`,
        onClick: () => {
          if (selectedMethods.has(m.key)) { if (selectedMethods.size > 1) selectedMethods.delete(m.key); } else selectedMethods.add(m.key);
          btn.classList.toggle('selected', selectedMethods.has(m.key));
        },
      }, m.displayName);
      grid.appendChild(btn);
    }
  }

  function renderDownloads() {
    const grid = $('downloads-grid');
    grid.textContent = '';
    let recTitle = null;
    for (const [match, title, sub, file, size, badge] of DOWNLOADS) {
      const rec = match.includes(device.id);
      if (rec && !recTitle) recTitle = title;
      grid.appendChild(el('article', { className: `dl-card${rec ? ' recommended' : ''}` },
        el('div', {},
          el('div', { className: 'dl-meta' }, el('span', { className: `status-badge${rec ? ' ok' : ''}` }, rec ? `Recommended · ${badge}` : badge), el('span', {}, size)),
          el('h3', { style: { marginTop: '8px' } }, title),
          el('p', { className: 'muted small' }, sub),
        ),
        el('a', { className: `btn ${rec ? 'btn-primary' : 'btn-secondary'}`, href: `${RELEASE_BASE}${file}`, target: '_blank', rel: 'noopener', style: { textAlign: 'center' } }, `Download ${file}`),
      ));
    }
    $('recommended-build-badge').textContent = recTitle ? `${device.label} → ${recTitle}` : '9 Native Builds';
  }

  function renderExplorer(res) {
    const host = $('explorer-result');
    host.hidden = false;
    host.textContent = '';
    const usd = res.usdValue !== null ? ` (~$${res.usdValue.toLocaleString(undefined, { maximumFractionDigits: 2 })})` : '';
    host.appendChild(el('div', { className: 'balance-banner' },
      el('div', {}, el('strong', { style: { fontSize: '1.25rem' } }, res.balanceDisplay), el('div', { className: 'muted small mono' }, `${res.rawUnitDisplay}${usd} · ${res.provider}`)),
      el('div', { className: 'btn-group' },
        el('a', { className: 'btn btn-secondary', href: res.explorerUrl, target: '_blank', rel: 'noopener' }, 'Blockchain.com'),
        el('a', { className: 'btn btn-ghost', href: res.secondaryExplorerUrl, target: '_blank', rel: 'noopener' }, res.chain === 'BTC' ? 'Mempool.space' : 'Solscan'),
      ),
    ));
    const rows = res.transactions.length
      ? res.transactions.map((tx) => el('tr', {}, el('td', { className: 'mono' }, `${tx.id.slice(0, 14)}…${tx.id.slice(-6)}`), el('td', {}, String(tx.heightOrSlot)), el('td', {}, tx.time), el('td', { className: `${tx.direction === 'IN' ? 'dir-in' : 'dir-out'} mono` }, tx.deltaDisplay), el('td', {}, el('a', { href: tx.explorerUrl, target: '_blank', rel: 'noopener' }, 'View'))))
      : [el('tr', {}, el('td', { colspan: '5', className: 'muted' }, 'No recent transactions.'))];
    host.appendChild(el('div', { className: 'tx-table-wrap' }, el('table', { className: 'tx-table' }, el('thead', {}, el('tr', {}, ['TX / Sig', 'Block', 'Time', 'Delta', 'Link'].map((h) => el('th', {}, h)))), el('tbody', {}, rows))));
  }

  async function refreshNetwork() {
    try {
      const p = await global.AegisExplorer.fetchLivePrices();
      if (p.btcUsd) { const s = `$${p.btcUsd.toLocaleString(undefined, { maximumFractionDigits: 0 })}`; $('ticker-btc').textContent = $('stat-btc-usd').textContent = s; $('fee-btc-price').value = String(Math.round(p.btcUsd)); }
      if (p.btcChange24h !== null) $('stat-btc-chg').textContent = `${p.btcChange24h >= 0 ? '+' : ''}${p.btcChange24h.toFixed(2)}%`;
      if (p.solUsd) { const s = `$${p.solUsd.toLocaleString(undefined, { maximumFractionDigits: 2 })}`; $('ticker-sol').textContent = $('stat-sol-usd').textContent = s; $('fee-sol-price').value = p.solUsd.toFixed(2); }
      if (p.solChange24h !== null) $('stat-sol-chg').textContent = `${p.solChange24h >= 0 ? '+' : ''}${p.solChange24h.toFixed(2)}%`;
    } catch { $('ticker-btc').textContent = $('ticker-sol').textContent = 'Offline'; }
    try { const b = await global.AegisExplorer.fetchBitcoinNetworkStats(); $('stat-btc-fees').textContent = `${b.fastestFee}/${b.economyFee} sat/vB`; $('stat-btc-height').textContent = `#${b.tipHeight.toLocaleString()}`; } catch { $('stat-btc-fees').textContent = '--'; }
    try { $('stat-sol-slot').textContent = (await global.AegisExplorer.fetchSolanaSlot()).toLocaleString(); } catch { $('stat-sol-slot').textContent = '--'; }
  }

  function wireControls() {
    const pkSt = $('pk-status');
    $('btn-pk-register').onclick = async () => {
      try {
        setStatus(pkSt, 'Prompting authenticator…');
        const r = await global.AegisPasskey.registerPasskey({ displayName: $('pk-display-name').value, userName: $('pk-username').value, rpId: $('pk-rp-id').value, deviceLabel: device.label });
        setStatus(pkSt, `Created Passkey ${r.record.credentialId.slice(0, 26)}… (${r.record.rpId})`, 'ok');
        renderRegistry();
      } catch (e) { setStatus(pkSt, e.message, 'err'); }
    };
    $('btn-pk-authenticate').onclick = async () => {
      try {
        const r = await global.AegisPasskey.authenticatePasskey({ rpId: $('pk-rp-id').value });
        setStatus(pkSt, `Verified! Challenge: ${r.challengeMatches} · UV: ${r.authInfo.userVerified} · SignCount: ${r.authInfo.signCount}`, 'ok');
      } catch (e) { setStatus(pkSt, e.message, 'err'); }
    };
    $('btn-pk-clear').onclick = () => { global.AegisPasskey.clearRegistry(); renderRegistry(); setStatus(pkSt, 'Registry cleared.'); };
    $('btn-vault-encrypt').onclick = async () => { try { $('vault-envelope-output').value = JSON.stringify(await global.AegisPasskey.encryptLocalVault($('vault-secret-input').value, $('vault-pass-input').value), null, 2); } catch (e) { $('vault-envelope-output').value = e.message; } };
    $('btn-vault-decrypt').onclick = async () => { try { $('vault-secret-input').value = await global.AegisPasskey.decryptLocalVault($('vault-envelope-output').value, $('vault-pass-input').value); } catch (e) { $('vault-secret-input').value = e.message; } };
    $('btn-inspect-jwt').onclick = () => { try { $('apple-jwt-output').textContent = JSON.stringify(global.AegisPasskey.inspectAppleJwt($('apple-jwt-input').value), null, 2); } catch (e) { $('apple-jwt-output').textContent = e.message; } };

    const expSt = $('explorer-status');
    const lookup = async (addr, chain) => {
      try { setStatus(expSt, `Querying ${addr}…`); const res = await global.AegisExplorer.lookupAddress(addr, chain); setStatus(expSt, `${res.chain} via ${res.provider} (${res.txCount} tx)`, 'ok'); renderExplorer(res); }
      catch (e) { setStatus(expSt, e.message, 'err'); }
    };
    $('explorer-form').onsubmit = (e) => { e.preventDefault(); lookup($('explorer-address').value, $('explorer-chain').value); };
    document.querySelectorAll('[data-sample-addr]').forEach((b) => { b.onclick = () => { $('explorer-address').value = b.dataset.sampleAddr; $('explorer-chain').value = 'auto'; lookup(b.dataset.sampleAddr, 'auto'); }; });
    $('btn-refresh-network').onclick = refreshNetwork;

    const rampOut = $('ramp-output');
    const rBadge = $('relay-health-badge');
    renderMethods(global.AegisRamp.PAYMEGATE_20_METHODS);

    $('btn-relay-health').onclick = async () => {
      try { const h = await global.AegisRamp.checkRelayHealth(); rBadge.textContent = h.ok ? 'Online' : 'Degraded'; rBadge.className = `status-badge ${h.ok ? 'ok' : 'warn'}`; setStatus(rampOut, JSON.stringify(h.data), h.ok ? 'ok' : 'err'); }
      catch (e) { rBadge.textContent = 'Offline'; rBadge.className = 'status-badge warn'; setStatus(rampOut, e.message, 'err'); }
    };
    $('btn-relay-methods').onclick = async () => {
      try { const m = await global.AegisRamp.fetchLivePaymentMethods(); renderMethods(m); setStatus(rampOut, `Synced ${m.length} PayMeGate methods.`, 'ok'); }
      catch (e) { setStatus(rampOut, `Using 20 default methods (${e.message}).`, 'err'); }
    };
    $('btn-paymegate-order').onclick = async () => {
      try {
        const o = await global.AegisRamp.createPayMeGateOrder({ amount: $('ramp-amount').value, currency: $('ramp-currency').value, paymentMethodsKeys: Array.from(selectedMethods), description: `Aegis ${$('ramp-asset').value}` });
        rampOut.textContent = ''; rampOut.className = 'status-box ok';
        rampOut.appendChild(document.createTextNode(`Order ${o.orderUUID} (${o.amount} ${o.currency}): `));
        if (o.checkoutUrl) rampOut.appendChild(el('a', { href: o.checkoutUrl, target: '_blank', rel: 'noopener' }, o.checkoutUrl));
      } catch (e) { setStatus(rampOut, e.message, 'err'); }
    };
    const openMoonPay = (fn, label) => () => {
      try { const u = fn({ asset: $('ramp-asset').value, walletAddress: $('ramp-wallet-address').value, amount: $('ramp-amount').value, currency: $('ramp-currency').value }); global.open(u, '_blank', 'noopener'); setStatus(rampOut, `${label}: ${u}`, 'ok'); }
      catch (e) { setStatus(rampOut, e.message, 'err'); }
    };
    $('btn-moonpay-buy').onclick = openMoonPay(global.AegisRamp.buildMoonPayBuyUrl, 'MoonPay Buy');
    $('btn-moonpay-sell').onclick = openMoonPay(global.AegisRamp.buildMoonPaySellUrl, 'MoonPay Sell');
    $('btn-changenow-quote').onclick = async () => {
      try {
        const from = $('ramp-asset').value.toLowerCase();
        const q = await global.AegisRamp.fetchChangeNowQuote({ fromAsset: from, toAsset: from === 'btc' ? 'sol' : 'btc', amount: from === 'btc' ? '0.01' : '1.0' });
        rampOut.textContent = ''; rampOut.className = 'status-box ok';
        rampOut.appendChild(document.createTextNode(q.estimatedAmount ? `${q.amount} ${q.from.toUpperCase()} ≈ ${q.estimatedAmount} ${q.to.toUpperCase()} — ` : 'ChangeNOW — '));
        rampOut.appendChild(el('a', { href: q.launchUrl, target: '_blank', rel: 'noopener' }, 'Open Swap'));
      } catch (e) { setStatus(rampOut, e.message, 'err'); }
    };

    $('btn-airgap-verify').onclick = async () => { try { $('airgap-output').textContent = JSON.stringify(await global.AegisRamp.verifyAirGapInput($('airgap-input').value), null, 2); } catch (e) { $('airgap-output').textContent = e.message; } };
    $('btn-airgap-frame-test').onclick = async () => {
      const sample = `AEGIS-PAIR:${JSON.stringify({ version: 2, network: 'mainnet', label: 'Aegis Cold Vault', btcMasterFingerprint: '73c5da0a', btcReceiveAddress0: 'bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu', solanaAddress: 'HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk' })}`;
      $('airgap-input').value = (await global.AegisRamp.encodeMultipartFramesV2(sample, 100)).join('\n');
      $('airgap-output').textContent = JSON.stringify(await global.AegisRamp.verifyAirGapInput($('airgap-input').value), null, 2);
    };
    $('btn-uri-parse').onclick = () => { try { $('uri-output').textContent = JSON.stringify(global.AegisRamp.parsePaymentUri($('uri-input').value), null, 2); } catch (e) { $('uri-output').textContent = e.message; } };
    $('btn-fee-calc').onclick = () => { $('fee-output').textContent = JSON.stringify(global.AegisRamp.evaluateFeePolicy($('fee-btc-price').value, $('fee-sol-price').value), null, 2); };
  }

  async function bootstrap() {
    device = detectDevice();
    $('device-pill').textContent = device.label;
    $('rp-host-badge').textContent = $('pk-rp-id').value = global.AegisPasskey.resolveRpId('');
    document.querySelectorAll('.tab-btn').forEach((b) => { b.onclick = () => switchTab(b.dataset.tab); });
    const h = (global.location.hash || '').replace(/^#/, '');
    if (['passkey', 'explorer', 'ramp', 'airgap', 'downloads'].includes(h)) switchTab(h);
    const caps = await global.AegisPasskey.detectCapabilities();
    const b = $('webauthn-support-badge');
    b.textContent = caps.hasWebAuthn && caps.platformAvailable ? 'Platform Passkeys Ready' : (caps.hasWebAuthn ? 'WebAuthn Ready' : 'Unavailable');
    b.className = `status-badge ${caps.hasWebAuthn && caps.platformAvailable ? 'ok' : (caps.hasWebAuthn ? '' : 'warn')}`;
    renderRegistry();
    renderDownloads();
    wireControls();
    refreshNetwork();
    global.addEventListener('resize', () => { device = detectDevice(); $('device-pill').textContent = device.label; });
  }

  document.addEventListener('DOMContentLoaded', bootstrap);
})(window);
