package ui

import (
	"encoding/base64"
	"fmt"
	"runtime"
)

// RenderDashboardHTML builds the self-contained 5-tab native desktop web interface (zero external CDNs).
func RenderDashboardHTML(logoPNG []byte, version string) string {
	logoB64 := base64.StdEncoding.EncodeToString(logoPNG)
	platform := runtime.GOOS + "/" + runtime.GOARCH
	return fmt.Sprintf(`<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>Aegis Crypto Wallet — Native Desktop Parity (v%s)</title>
<style>
  :root{--bg:#0B0F17;--card:#131A26;--card2:#0F1520;--bdr:#223147;--mint:#3AF2A1;--btc:#F7931A;--sol:#9945FF;--txt:#E6EDF3;--mut:#8B949E;--err:#FF5C72}
  *{box-sizing:border-box}
  body{margin:0;font-family:-apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif;background:var(--bg);color:var(--txt);padding:18px}
  .wrap{max-width:980px;margin:0 auto}
  .hdr{display:flex;align-items:center;justify-content:space-between;gap:14px;margin-bottom:16px;flex-wrap:wrap}
  .hdr-l{display:flex;align-items:center;gap:14px}
  .hdr img{width:54px;height:54px;border-radius:12px;border:1px solid var(--mint)}
  .pill{display:inline-block;padding:5px 11px;border-radius:999px;font-size:12px;font-weight:700;background:#102A22;color:var(--mint);border:1px solid #1E5D46}
  .pill.cold{background:#231636;color:#C49BFF;border-color:#5E3AA3}
  .tabs{display:flex;gap:8px;flex-wrap:wrap;margin-bottom:16px}
  .tab{padding:10px 15px;border-radius:10px;border:1px solid var(--bdr);background:var(--card);color:var(--txt);cursor:pointer;font-weight:700;font-size:13px}
  .tab.active{background:var(--mint);color:#042214;border-color:var(--mint)}
  .pane{display:none}.pane.active{display:block}
  .grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(290px,1fr));gap:14px}
  .card{background:var(--card);border:1px solid var(--bdr);border-radius:16px;padding:18px;margin-bottom:14px}
  .card h3{margin:0 0 10px;font-size:15px;color:var(--mint)}
  label{display:block;font-size:12px;color:var(--mut);margin-top:8px}
  input,select,textarea{width:100%%;padding:10px;border-radius:10px;border:1px solid var(--bdr);background:var(--bg);color:var(--txt);margin:5px 0 8px;font-size:13px;font-family:inherit}
  textarea{min-height:84px;font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-size:12px}
  button,.btn{display:inline-block;padding:9px 14px;border-radius:10px;border:none;font-weight:700;cursor:pointer;text-decoration:none;font-size:13px;margin:4px 6px 4px 0}
  .primary{background:var(--mint);color:#042214}
  .secondary{background:#1B2638;color:var(--txt);border:1px solid #2F435E}
  .purple{background:var(--sol);color:#fff}
  .orange{background:var(--btc);color:#1A0D00}
  .danger{background:#3A1620;color:#FF8B9A;border:1px solid #6E2738}
  .out{background:var(--card2);border:1px solid var(--bdr);border-radius:10px;padding:11px;margin-top:8px;font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-size:12px;white-space:pre-wrap;word-break:break-all}
  .chips{display:flex;flex-wrap:wrap;gap:6px;margin:10px 0}
  .chip{padding:5px 10px;border-radius:8px;background:#1A2434;font-size:11px;color:#B2C4D8;border:1px solid #2B3C55;cursor:pointer}
  .chip.sel{background:#113629;color:var(--mint);border-color:var(--mint)}
  .qrbox{display:inline-flex;flex-direction:column;align-items:center;background:#fff;padding:10px;border-radius:12px;margin-top:10px}
  .row{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
  .stat{background:var(--card2);border:1px solid var(--bdr);border-radius:12px;padding:14px}
  .stat .v{font-size:20px;font-weight:800;margin-top:4px;font-family:ui-monospace,monospace}
</style>
</head>
<body>
<div class="wrap">
  <div class="hdr">
    <div class="hdr-l">
      <img src="data:image/png;base64,%s" alt="Aegis Wallet"/>
      <div>
        <h2 style="margin:0;color:var(--mint)">Aegis Crypto Wallet v%s — Native Desktop</h2>
        <div style="color:var(--mut);font-size:12px">BIP-39 • BIP-84 SegWit • BIP-174 PSBT • SLIP-0010 Ed25519 • Air-Gap QR • %s</div>
      </div>
    </div>
    <div><span id="modePill" class="pill">HOT WALLET</span></div>
  </div>

  <div class="tabs">
    <button class="tab active" onclick="showTab('home',this)">Home &amp; Portfolio</button>
    <button class="tab" onclick="showTab('send',this)">Send &amp; Sign</button>
    <button class="tab" onclick="showTab('receive',this)">Receive &amp; Air-Gap QR</button>
    <button class="tab" onclick="showTab('ramp',this)">Ramp Terminals (20)</button>
    <button class="tab" onclick="showTab('vault',this)">Vault, Keystore &amp; Approvals</button>
  </div>

  <div id="home" class="pane active">
    <div class="grid">
      <div class="stat">
        <div style="color:var(--btc);font-weight:700;font-size:13px">Bitcoin (BTC — BIP-84 Native SegWit)</div>
        <div id="btcBalNum" class="v">0.00000000 BTC</div>
        <div id="btcUsdNum" style="color:var(--mut);font-size:12px">$0.00 USD</div>
      </div>
      <div class="stat">
        <div style="color:var(--sol);font-weight:700;font-size:13px">Solana (SOL — SLIP-0010 Ed25519)</div>
        <div id="solBalNum" class="v">0.000000 SOL</div>
        <div id="solUsdNum" style="color:var(--mut);font-size:12px">$0.00 USD</div>
      </div>
    </div>
    <div class="card" style="margin-top:14px">
      <h3>Active Mainnet HD Identity &amp; Multi-Account Derivation</h3>
      <div id="walletInfo" class="out">Loading wallet state...</div>
      <div class="row" style="margin-top:8px">
        <button class="primary" onclick="refreshBalances()">Refresh Live Mainnet Balances</button>
        <button class="secondary" onclick="deriveNext('BTC')">+ Derive Next BTC (BIP-84)</button>
        <button class="secondary" onclick="deriveNext('SOL')">+ Derive Next SOL (SLIP-0010)</button>
        <button class="secondary" onclick="openExplorer('btc')">Blockchain.com BTC</button>
        <button class="secondary" onclick="openExplorer('sol')">Blockchain.com SOL</button>
      </div>
      <div id="balOut" class="out">Ready for live Mainnet query.</div>
    </div>
    <div class="card">
      <h3>Live Mainnet Explorer Scanner (BTC Mempool &amp; Solana RPC)</h3>
      <div class="row">
        <input id="scanAddr" style="flex:1;margin:0" placeholder="Enter any BTC (bc1q/bc1p/1.../3...) or SOL Base58 address"/>
        <button class="primary" onclick="scanExplorer()">Scan Live Mainnet</button>
      </div>
      <div id="scanOut" class="out">Inspect live UTXOs, mempool stats, SPL tokens, or recent signatures.</div>
    </div>
  </div>

  <div id="send" class="pane">
    <div class="card">
      <h3>Live Balance-Verified Outbound Send (OutboundSendGuard)</h3>
      <div class="grid">
        <div>
          <label>Asset</label>
          <select id="sendCoin"><option value="BTC">Bitcoin (BTC — SegWit v0 / PSBT)</option><option value="SOL">Solana (SOL — Legacy Ed25519)</option></select>
        </div>
        <div>
          <label>Bitcoin Fee Policy Tier</label>
          <select id="feeTier"><option value="NORMAL">Normal (Half-Hour)</option><option value="FAST">Fast (Next Block)</option><option value="SLOW">Slow (Economy)</option><option value="CUSTOM">Custom sat/vB</option></select>
        </div>
      </div>
      <label>Recipient Address or BIP-21 / Solana Pay URI</label>
      <input id="sendTo" placeholder="bc1q... / bc1p... / SOL Base58 / bitcoin:... / solana:..."/>
      <div class="grid">
        <div><label>Amount (BTC or SOL)</label><input id="sendAmt" placeholder="0.001"/></div>
        <div><label>Custom sat/vB or SOL Memo</label><input id="sendExtra" placeholder="Optional sat/vB (BTC) or SPL Memo (SOL)"/></div>
      </div>
      <div class="row">
        <button class="primary" onclick="verifySend()">Verify Live Balance (Approve / Deny)</button>
        <button class="orange" onclick="buildPSBT(false)">Build Unsigned BIP-174 PSBT</button>
        <button class="purple" onclick="buildSolTx(true)">Build &amp; Sign Solana Wire TX</button>
      </div>
      <div id="sendOut" class="out">0 balance is automatically DENIED by OutboundSendGuard.</div>
      <div id="sendQrBox"></div>
    </div>
  </div>

  <div id="receive" class="pane">
    <div class="grid">
      <div class="card">
        <h3>Receive Crypto — Offline Square Scannable QR</h3>
        <select id="recvCoin" onchange="renderRecvQR()"><option value="BTC">Bitcoin (BIP-21 URI)</option><option value="SOL">Solana Pay URI</option></select>
        <input id="recvAmt" placeholder="Optional request amount (e.g. 0.01)" oninput="renderRecvQR()"/>
        <input id="recvMemo" placeholder="Optional label / memo" oninput="renderRecvQR()"/>
        <div id="recvAddr" class="out"></div>
        <div class="row">
          <button class="primary" onclick="copyText('recvAddr')">Copy Address / URI</button>
          <button class="secondary" onclick="showWatchPairingQR()">Export Cold Vault Pairing QR</button>
        </div>
        <div id="recvQrHost"></div>
      </div>
      <div class="card">
        <h3>Air-Gap Cold Vault PSBT / QR Inspector &amp; Signer</h3>
        <label>Paste Air-Gap Payload, Multipart Frames (one per line), or Base64 PSBT</label>
        <textarea id="airgapIn" placeholder="AEGIS-PSBT-U:... or AEGISF:1/2:... or cHNidP..."></textarea>
        <div class="row">
          <button class="primary" onclick="decodeAirGap()">Decode &amp; Verify Integrity</button>
          <button class="purple" onclick="signPSBTOffline()">Cold Sign PSBT Offline</button>
          <button class="orange" onclick="finalizePSBT()">Finalize Signed PSBT</button>
        </div>
        <div id="airgapOut" class="out">Supports AEGIS-PAIR, AEGIS-PSBT-U/S, aegis:psbt/sol/signed, CRC32/SHA-256 multipart QR.</div>
        <div id="airgapQrHost"></div>
      </div>
    </div>
  </div>

  <div id="ramp" class="pane">
    <div class="card">
      <h3>PayMeGate Live 20 Payment Methods (Public Cloudflare Relay)</h3>
      <div id="pmChips" class="chips"></div>
      <div class="grid">
        <div><label>Target Asset</label><select id="rampAsset"><option value="BTC">Bitcoin (BTC)</option><option value="SOL">Solana (SOL)</option></select></div>
        <div><label>Fiat Amount (USD)</label><input id="rampAmt" value="50.00"/></div>
        <div><label>Receipt Email</label><input id="rampEmail" value="checkout@aegiswallet.app"/></div>
      </div>
      <div class="row">
        <button class="primary" onclick="createPayMeGateOrder()">Create Live PayMeGate Checkout Order</button>
        <button class="secondary" onclick="fetchRampQuote()">Refresh Live ChangeNOW &amp; Ramp Quotes</button>
      </div>
      <div id="rampOut" class="out">Zero embedded private API keys — routes through public Cloudflare relay.</div>
    </div>
    <div class="card">
      <h3>MoonPay Buy / Sell &amp; ChangeNOW Live Off-Ramp</h3>
      <div class="row">
        <a id="mpBuyBtc" class="btn primary" href="https://buy.moonpay.com/v2/buy" target="_blank">MoonPay Buy BTC</a>
        <a id="mpBuySol" class="btn purple" href="https://buy.moonpay.com/v2/buy" target="_blank">MoonPay Buy SOL</a>
        <a id="mpSellBtc" class="btn orange" href="https://sell.moonpay.com/v2/sell" target="_blank">MoonPay Sell BTC</a>
        <a id="mpSellSol" class="btn secondary" href="https://sell.moonpay.com/v2/sell" target="_blank">MoonPay Sell SOL</a>
        <a id="cnWidget" class="btn secondary" href="https://changenow.io" target="_blank">ChangeNOW Off-Ramp / Swap</a>
      </div>
      <div id="quoteOut" class="out">Click Refresh for live ChangeNOW quote &amp; CoinGecko rates.</div>
    </div>
  </div>

  <div id="vault" class="pane">
    <div class="grid">
      <div class="card">
        <h3>Wallet Mode, BIP-39 &amp; PIN AES-256-GCM Lock</h3>
        <div class="row">
          <button class="primary" onclick="setMode('HOT WALLET')">Switch to Hot Wallet</button>
          <button class="purple" onclick="setMode('COLD VAULT')">Switch to Air-Gap Cold Vault</button>
          <button class="secondary" onclick="createNewWallet(12)">Generate New 12-Word</button>
          <button class="secondary" onclick="createNewWallet(24)">Generate New 24-Word</button>
        </div>
        <label>Import BIP-39 Mnemonic (12–24 words)</label>
        <input id="impMnem" placeholder="word1 word2 ... word12"/>
        <button class="secondary" onclick="importMnemonic()">Import Mnemonic</button>
        <label>Vault PIN (>= 6 chars — AES-256-GCM + PBKDF2-HMAC-SHA256)</label>
        <div class="row">
          <input id="vaultPin" type="password" style="flex:1;margin:0" placeholder="Enter 6+ char PIN"/>
          <button class="danger" onclick="lockVault()">Lock</button>
          <button class="primary" onclick="unlockVault()">Unlock</button>
        </div>
        <div id="vaultOut" class="out">Vault status ready.</div>
      </div>
      <div class="card">
        <h3>Trust Wallet V3 Keystore Export &amp; Import</h3>
        <div class="grid">
          <div><label>Cipher</label><select id="ksCipher"><option value="aes-256-gcm">AES-256-GCM + PBKDF2</option><option value="aes-128-ctr">AES-128-CTR + Scrypt (Trust Wallet)</option></select></div>
          <div><label>Keystore Password</label><input id="ksPass" type="password" placeholder="Strong backup password"/></div>
        </div>
        <button class="primary" onclick="exportKeystore()">Export Trust Wallet V3 JSON</button>
        <button class="secondary" onclick="importKeystore()">Import Keystore JSON Below</button>
        <textarea id="ksJson" placeholder="Encrypted Trust Wallet V3 JSON appears here..."></textarea>
      </div>
    </div>
    <div class="card">
      <h3>Address Book &amp; Across-Device Native Approvals</h3>
      <div class="row">
        <input id="abLabel" style="flex:1" placeholder="Contact label"/>
        <input id="abAddr" style="flex:2" placeholder="BTC Mainnet or SOL Base58 address"/>
        <button class="primary" onclick="addContact()">Save Contact</button>
      </div>
      <div id="abList" class="out">No contacts saved yet.</div>
      <div class="out">Native Platform Parity Matrix (v%s):
- Windows x64 (.exe)       — APPROVED (Full 5-Tab Native Go Binary, Zero External Deps)
- Linux x64 (ELF)          — APPROVED (Full 5-Tab Native Go Binary, Zero External Deps)
- macOS arm64 &amp; x64        — APPROVED (Full 5-Tab Native Go Binary, Zero External Deps)
- Android (.apk)           — APPROVED (Hot Wallet + Offline Cold Vault)
- iOS / iPadOS (.ipa)      — APPROVED (Full 5-Tab SwiftUI Native)</div>
    </div>
  </div>
</div>
<script>
let STATE = null, BAL = {btc:0, sol:0, btcSats:0, solLamports:0}, SEL_METHOD = 'applepay';
function showTab(id, el){
  document.querySelectorAll('.pane').forEach(p=>p.classList.remove('active'));
  document.querySelectorAll('.tab').forEach(t=>t.classList.remove('active'));
  document.getElementById(id).classList.add('active');
  el.classList.add('active');
  if(id==='receive') renderRecvQR();
  if(id==='ramp') fetchRampQuote();
}
async function api(url, opts){
  const r = await fetch(url, opts);
  const d = await r.json();
  if(!r.ok) throw new Error(d.error || ('HTTP '+r.status));
  return d;
}
async function loadState(){
  STATE = await api('/api/state');
  const w = STATE.wallet;
  const pill = document.getElementById('modePill');
  pill.textContent = w.mode + (w.locked ? ' (LOCKED)' : w.watchOnly ? ' (WATCH-ONLY)' : '');
  pill.className = 'pill' + (w.mode === 'COLD VAULT' ? ' cold' : '');
  const lines = [
    'Wallet: ' + w.walletName + ' | Mode: ' + w.mode + ' | PIN: ' + (w.pinProtected?'ENABLED':'OFF') + ' | Passkey: ' + (w.passkeyEnabled?'SEALED':'UNSET'),
    'BTC (m/84\'/0\'/0\'/0/0): ' + w.btcAddress,
    'SOL (m/44\'/501\'/0\'/0\'): ' + w.solAddress
  ];
  if(w.btcIdentity && w.btcIdentity.masterFingerprintHex){
    lines.push('Master Fingerprint: ' + w.btcIdentity.masterFingerprintHex + ' | zpub: ' + w.btcIdentity.accountZpub.slice(0,28) + '...');
  }
  if(w.derivedAccounts && w.derivedAccounts.length){
    lines.push('\nDerived Accounts ('+w.derivedAccounts.length+'):');
    w.derivedAccounts.forEach(a=>lines.push('  ['+a.chain+'] '+a.derivationPath+' -> '+a.address+' ('+a.label+')'));
  }
  document.getElementById('walletInfo').textContent = lines.join('\n');
  document.getElementById('mpBuyBtc').href = STATE.moonPayBuyUrl;
  document.getElementById('mpSellBtc').href = STATE.moonPaySellUrl;
  document.getElementById('cnWidget').href = STATE.changeNowUrl;
  renderPaymentChips(STATE.paymentMethods || []);
  renderAddressBook(w.addressBook || []);
  renderRecvQR();
}
function renderPaymentChips(list){
  const el = document.getElementById('pmChips');
  el.innerHTML = '';
  list.forEach(m=>{
    const s = document.createElement('span');
    s.className = 'chip' + (m.key === SEL_METHOD ? ' sel' : '');
    s.textContent = m.displayName;
    s.onclick = ()=>{ SEL_METHOD = m.key; renderPaymentChips(list); };
    el.appendChild(s);
  });
}
function renderAddressBook(list){
  const el = document.getElementById('abList');
  if(!list.length){ el.textContent = 'No contacts saved yet.'; return; }
  el.textContent = list.map(c=>'['+c.chain+'] '+c.label+': '+c.address).join('\n');
}
async function refreshBalances(){
  document.getElementById('balOut').textContent = 'Querying Mempool.space, Blockchain.com, Solana Mainnet-Beta RPC, and CoinGecko...';
  try{
    const d = await api('/api/balances');
    BAL = d;
    if(d.offline){
      document.getElementById('balOut').textContent = d.message;
      return;
    }
    document.getElementById('btcBalNum').textContent = d.btc.toFixed(8)+' BTC';
    document.getElementById('btcUsdNum').textContent = '$'+d.btcValueUsd.toFixed(2)+' USD ($'+d.btcUsd.toFixed(2)+'/BTC)';
    document.getElementById('solBalNum').textContent = d.sol.toFixed(6)+' SOL';
    document.getElementById('solUsdNum').textContent = '$'+d.solValueUsd.toFixed(2)+' USD ($'+d.solUsd.toFixed(2)+'/SOL)';
    document.getElementById('balOut').textContent =
      'Total Portfolio: $'+d.totalUsd.toFixed(2)+' USD\n'+
      'BTC Fees (sat/vB): Fast='+((d.recommendedFees&&d.recommendedFees.fastestFee)||'-')+' | Normal='+((d.recommendedFees&&d.recommendedFees.halfHourFee)||'-')+' | Slow='+((d.recommendedFees&&d.recommendedFees.economyFee)||'-')+'\n'+
      'Sources: '+JSON.stringify(d.sources);
  }catch(e){ document.getElementById('balOut').textContent = 'Error: '+e.message; }
}
async function deriveNext(chain){
  try{
    await api('/api/wallet/derive',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({chain})});
    await loadState();
  }catch(e){ alert(e.message); }
}
function openExplorer(c){
  if(!STATE) return;
  window.open(c==='btc'?STATE.btcExplorerUrl:STATE.solExplorerUrl,'_blank');
}
async function scanExplorer(){
  const a = document.getElementById('scanAddr').value.trim();
  document.getElementById('scanOut').textContent = 'Scanning live Mainnet...';
  try{
    const d = await api('/api/explorer?address='+encodeURIComponent(a));
    document.getElementById('scanOut').textContent = JSON.stringify(d, null, 2);
  }catch(e){ document.getElementById('scanOut').textContent = 'Error: '+e.message; }
}
async function verifySend(){
  const body = {
    asset: document.getElementById('sendCoin').value,
    recipient: document.getElementById('sendTo').value.trim(),
    amountDecimal: document.getElementById('sendAmt').value.trim(),
    feeTier: document.getElementById('feeTier').value,
    customSatPerVb: parseInt(document.getElementById('sendExtra').value||'0',10)||0
  };
  try{
    const d = await api('/api/send/verify',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
    document.getElementById('sendOut').textContent = (d.approved?'APPROVED: ':'DENIED: ')+d.message+'\n'+JSON.stringify(d,null,2);
  }catch(e){ document.getElementById('sendOut').textContent = 'Error: '+e.message; }
}
async function buildPSBT(signDirect){
  const sats = Math.round(parseFloat(document.getElementById('sendAmt').value||'0') * 1e8);
  const body = {
    recipient: document.getElementById('sendTo').value.trim(),
    amountSats: sats,
    feeTier: document.getElementById('feeTier').value,
    signDirect: signDirect
  };
  try{
    const d = await api('/api/psbt/build',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
    document.getElementById('sendOut').textContent = 'PSBT Built ('+d.qrFrames.length+' QR frame(s)):\n'+d.psbtBase64;
    document.getElementById('sendQrBox').innerHTML = '<div class="qrbox">'+d.firstQrSvg+'</div>';
  }catch(e){ document.getElementById('sendOut').textContent = 'PSBT Error: '+e.message; }
}
async function buildSolTx(sign){
  const body = {
    recipient: document.getElementById('sendTo').value.trim(),
    amountSol: document.getElementById('sendAmt').value.trim(),
    memo: document.getElementById('sendExtra').value.trim(),
    sign: sign
  };
  try{
    const d = await api('/api/solana/build',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
    document.getElementById('sendOut').textContent = JSON.stringify(d, null, 2);
    document.getElementById('sendQrBox').innerHTML = '<div class="qrbox">'+d.firstQrSvg+'</div>';
  }catch(e){ document.getElementById('sendOut').textContent = 'SOL TX Error: '+e.message; }
}
async function renderRecvQR(){
  if(!STATE) return;
  const c = document.getElementById('recvCoin').value;
  const type = c==='BTC'?'bip21':'solana_pay';
  const body = {type, amount: document.getElementById('recvAmt').value.trim(), memo: document.getElementById('recvMemo').value.trim(), qrPixelSize: 220};
  try{
    const d = await api('/api/airgap/encode',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
    document.getElementById('recvAddr').textContent = d.payload;
    document.getElementById('recvQrHost').innerHTML = '<div class="qrbox">'+d.qrSvgs[0]+'</div>';
  }catch(e){ document.getElementById('recvAddr').textContent = e.message; }
}
async function showWatchPairingQR(){
  try{
    const d = await api('/api/airgap/encode',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'watch_pairing',qrPixelSize:230})});
    document.getElementById('recvAddr').textContent = d.payload;
    document.getElementById('recvQrHost').innerHTML = '<div class="qrbox">'+d.qrSvgs[0]+'</div>';
  }catch(e){ document.getElementById('recvAddr').textContent = e.message; }
}
async function decodeAirGap(){
  const raw = document.getElementById('airgapIn').value.trim();
  const frames = raw.split(/\r?\n/).map(s=>s.trim()).filter(Boolean);
  try{
    const d = await api('/api/airgap/decode',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({frames})});
    document.getElementById('airgapOut').textContent = JSON.stringify(d, null, 2);
  }catch(e){ document.getElementById('airgapOut').textContent = 'Decode Error: '+e.message; }
}
async function signPSBTOffline(){
  const psbt = document.getElementById('airgapIn').value.trim();
  try{
    const d = await api('/api/psbt/sign',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({psbt})});
    document.getElementById('airgapOut').textContent = 'SIGNED PSBT:\n'+d.signedPsbtBase64;
    document.getElementById('airgapQrHost').innerHTML = '<div class="qrbox">'+d.firstQrSvg+'</div>';
  }catch(e){ document.getElementById('airgapOut').textContent = 'Sign Error: '+e.message; }
}
async function finalizePSBT(){
  const psbt = document.getElementById('airgapIn').value.trim();
  try{
    const d = await api('/api/psbt/finalize',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({psbt,broadcast:false})});
    document.getElementById('airgapOut').textContent = JSON.stringify(d, null, 2);
  }catch(e){ document.getElementById('airgapOut').textContent = 'Finalize Error: '+e.message; }
}
async function fetchRampQuote(){
  try{
    const d = await api('/api/ramp/quote?from=btc&to=sol&amount=0.01');
    if(d.payMeGateMethods) renderPaymentChips(d.payMeGateMethods);
    document.getElementById('mpBuyBtc').href = d.moonPayBuyBtcUrl;
    document.getElementById('mpBuySol').href = d.moonPayBuySolUrl;
    document.getElementById('mpSellBtc').href = d.moonPaySellBtcUrl;
    document.getElementById('mpSellSol').href = d.moonPaySellSolUrl;
    document.getElementById('cnWidget').href = d.changeNowQuote.widgetUrl;
    document.getElementById('quoteOut').textContent = JSON.stringify(d.changeNowQuote, null, 2);
  }catch(e){ document.getElementById('quoteOut').textContent = e.message; }
}
async function createPayMeGateOrder(){
  const body = {
    amountDecimal: document.getElementById('rampAmt').value.trim(),
    currency: 'USD',
    paymentMethodsKeys: [SEL_METHOD],
    customerEmail: document.getElementById('rampEmail').value.trim(),
    targetAsset: document.getElementById('rampAsset').value
  };
  try{
    const d = await api('/api/ramp/order',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
    document.getElementById('rampOut').textContent = JSON.stringify(d, null, 2);
    if(d.checkoutUrl) window.open(d.checkoutUrl,'_blank');
  }catch(e){ document.getElementById('rampOut').textContent = 'Order Error: '+e.message; }
}
async function setMode(mode){
  try{ await api('/api/wallet/mode',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({mode})}); await loadState(); }catch(e){ alert(e.message); }
}
async function createNewWallet(wordCount){
  try{
    const d = await api('/api/wallet/create',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({wordCount})});
    document.getElementById('vaultOut').textContent = 'NEW BACKUP PHRASE (write offline):\n'+d.mnemonic;
    await loadState();
  }catch(e){ document.getElementById('vaultOut').textContent = e.message; }
}
async function importMnemonic(){
  try{
    await api('/api/wallet/import',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({mnemonic:document.getElementById('impMnem').value})});
    document.getElementById('vaultOut').textContent = 'BIP-39 mnemonic imported successfully.';
    await loadState();
  }catch(e){ document.getElementById('vaultOut').textContent = e.message; }
}
async function lockVault(){
  try{
    await api('/api/wallet/lock',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({pin:document.getElementById('vaultPin').value})});
    document.getElementById('vaultOut').textContent = 'Vault locked and seed wiped from RAM.';
    await loadState();
  }catch(e){ document.getElementById('vaultOut').textContent = e.message; }
}
async function unlockVault(){
  try{
    await api('/api/wallet/unlock',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({pin:document.getElementById('vaultPin').value})});
    document.getElementById('vaultOut').textContent = 'Vault unlocked.';
    await loadState();
  }catch(e){ document.getElementById('vaultOut').textContent = e.message; }
}
async function exportKeystore(){
  const cipher = document.getElementById('ksCipher').value;
  const kdf = cipher==='aes-128-ctr'?'scrypt':'pbkdf2';
  try{
    const d = await api('/api/keystore/export',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({password:document.getElementById('ksPass').value,cipher,kdf})});
    document.getElementById('ksJson').value = d.keystoreJson;
  }catch(e){ alert(e.message); }
}
async function importKeystore(){
  try{
    await api('/api/keystore/import',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({keystoreJson:document.getElementById('ksJson').value,password:document.getElementById('ksPass').value})});
    document.getElementById('vaultOut').textContent = 'Trust Wallet V3 Keystore imported.';
    await loadState();
  }catch(e){ alert(e.message); }
}
async function addContact(){
  try{
    await api('/api/addressbook',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({label:document.getElementById('abLabel').value,address:document.getElementById('abAddr').value})});
    await loadState();
  }catch(e){ alert(e.message); }
}
function copyText(id){ navigator.clipboard.writeText(document.getElementById(id).textContent); }
loadState().then(refreshBalances);
</script>
</body>
</html>`, version, logoB64, version, platform, version)
}
