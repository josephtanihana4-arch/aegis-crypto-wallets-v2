'use strict';

const { sha256, crc32Hex, base58Encode, toBuffer } = require('../crypto/hash');
const { addressToScriptPubKey, isValidMainnetAddress } = require('../bitcoin/address');
const { LAMPORTS_PER_SOL, RENT_EXEMPT_MINIMUM_LAMPORTS, isValidSolanaAddress, verifyEd25519Signature } = require('../solana/transaction');

const PREFIXES = Object.freeze({
  WATCH_PAIR: 'AEGIS-PAIR:', BTC_PSBT_UNSIGNED: 'AEGIS-PSBT-U:', BTC_PSBT_SIGNED: 'AEGIS-PSBT-S:',
  SOL_TX_UNSIGNED: 'AEGIS-SOL-U:', SOL_TX_SIGNED: 'AEGIS-SOL-S:', COLD_ONRAMP: 'AEGIS-ONRAMP:',
  COLD_OFFRAMP: 'AEGIS-OFFRAMP:', FRAME_V1: 'AEGISF:', FRAME_V2: 'AEGISF2:',
});
const APP_SERVICE_FEE_USD = 0.0001;

function encodeWatchPairing(p) {
  if (!p || !p.btcAccountZpub || !p.solanaAddress) throw new Error('Missing btcAccountZpub or solanaAddress');
  return `${PREFIXES.WATCH_PAIR}${JSON.stringify({
    version: p.version || 2, network: p.network || 'mainnet', label: p.label || 'Cold Vault',
    btcMasterFingerprint: String(p.btcMasterFingerprint || '').toLowerCase(), btcAccountZpub: String(p.btcAccountZpub),
    btcReceiveAddress0: String(p.btcReceiveAddress0 || ''), btcReceivePubKeyHex0: String(p.btcReceivePubKeyHex0 || ''),
    btcChangeAddress0: String(p.btcChangeAddress0 || ''), btcChangePubKeyHex0: String(p.btcChangePubKeyHex0 || ''),
    solanaAddress: String(p.solanaAddress), btcReceiveCount: Number(p.btcReceiveCount || 1),
    solanaAccounts: Array.isArray(p.solanaAccounts) && p.solanaAccounts.length ? p.solanaAccounts : [{ accountIndex: 0, address: String(p.solanaAddress), label: 'SOL Account #0' }],
  })}`;
}

const encodeUnsignedPsbt = (b) => `${PREFIXES.BTC_PSBT_UNSIGNED}${toBuffer(b).toString('base64')}`;
const encodeSignedPsbt = (b) => `${PREFIXES.BTC_PSBT_SIGNED}${toBuffer(b).toString('base64')}`;
const encodeColdOnRamp = (p) => `${PREFIXES.COLD_ONRAMP}${JSON.stringify(p)}`;
const encodeColdOffRamp = (p) => `${PREFIXES.COLD_OFFRAMP}${JSON.stringify(p)}`;
const encodeUnsignedSolana = (b, fp, note = '') => `${PREFIXES.SOL_TX_UNSIGNED}${JSON.stringify({ version: 1, network: 'mainnet-beta', signed: false, payloadBase64: toBuffer(b).toString('base64'), feePayerAddress: String(fp || ''), serviceFeeNote: String(note || '') })}`;
const encodeSignedSolana = (b, fp) => `${PREFIXES.SOL_TX_SIGNED}${JSON.stringify({ version: 1, network: 'mainnet-beta', signed: true, payloadBase64: toBuffer(b).toString('base64'), feePayerAddress: String(fp || ''), serviceFeeNote: '' })}`;

const str = (v, fb = '') => String(v ?? fb).trim();
const canonicalOnRampMessageBytes = (p) => Buffer.from(['AEGIS_COLD_ONRAMP_V1', str(p.btcMasterFingerprint).toLowerCase(), str(p.btcAddress), str(p.solanaAddress), str(p.targetAsset, 'SOL').toUpperCase(), str(p.paymentMode, 'FIAT_ON_RAMP').toUpperCase(), str(p.preferredProviderKey).toLowerCase(), str(p.amountDecimal, '25.00'), str(p.currency, 'USD').toUpperCase(), str(p.pageTitle)].join('|'), 'utf8');
const canonicalOffRampMessageBytes = (p) => Buffer.from(['AEGIS_COLD_OFFRAMP_V1', str(p.btcMasterFingerprint).toLowerCase(), str(p.btcAddress), str(p.solanaAddress), str(p.sellAsset, 'BTC').toUpperCase(), str(p.sellAmountCrypto), str(p.fiatCurrency, 'USD').toUpperCase(), str(p.fiatAmountTarget, '100.00'), str(p.offRampMode, 'FIAT_OFFRAMP_PROVIDER').toUpperCase(), str(p.preferredProviderKey, 'crypto').toLowerCase()].join('|'), 'utf8');

function signColdOnRampProof(payload, kp) {
  const out = { version: 1, vaultLabel: 'Aegis Cold Vault', btcDerivationPath: "m/84'/0'/0'/0/0", solanaDerivationPath: "m/44'/501'/0'/0'", targetAsset: 'SOL', paymentMode: 'FIAT_ON_RAMP', preferredProviderKey: '', amountDecimal: '25.00', currency: 'USD', pageTitle: '', allowCustomAmount: true, ...payload, solanaAddress: payload.solanaAddress || kp.address };
  out.ed25519ProofSignatureBase58 = base58Encode(kp.sign(canonicalOnRampMessageBytes(out)));
  return out;
}

function signColdOffRampProof(payload, kp) {
  const out = { version: 1, vaultLabel: 'Aegis Cold Vault', btcDerivationPath: "m/84'/0'/0'/0/0", solanaDerivationPath: "m/44'/501'/0'/0'", sellAsset: 'BTC', sellAmountCrypto: '', fiatCurrency: 'USD', fiatAmountTarget: '100.00', offRampMode: 'FIAT_OFFRAMP_PROVIDER', preferredProviderKey: 'crypto', ...payload, solanaAddress: payload.solanaAddress || kp.address };
  out.ed25519ProofSignatureBase58 = base58Encode(kp.sign(canonicalOffRampMessageBytes(out)));
  return out;
}

const verifyColdOnRampProof = (p) => Boolean(p && p.ed25519ProofSignatureBase58 && p.solanaAddress) && verifyEd25519Signature(canonicalOnRampMessageBytes(p), p.ed25519ProofSignatureBase58.trim(), p.solanaAddress);
const verifyColdOffRampProof = (p) => Boolean(p && p.ed25519ProofSignatureBase58 && p.solanaAddress) && verifyEd25519Signature(canonicalOffRampMessageBytes(p), p.ed25519ProofSignatureBase58.trim(), p.solanaAddress);

function decodeAirGapPayload(raw) {
  const t = str(raw);
  if (!t) throw new Error('Empty air-gap payload');
  if (t.startsWith(PREFIXES.WATCH_PAIR)) return { kind: 'WatchPairing', data: JSON.parse(t.slice(PREFIXES.WATCH_PAIR.length)) };
  if (t.startsWith(PREFIXES.COLD_ONRAMP)) { const data = JSON.parse(t.slice(PREFIXES.COLD_ONRAMP.length)); return { kind: 'ColdOnRampRequest', data, proofValid: verifyColdOnRampProof(data) }; }
  if (t.startsWith(PREFIXES.COLD_OFFRAMP)) { const data = JSON.parse(t.slice(PREFIXES.COLD_OFFRAMP.length)); return { kind: 'ColdOffRampRequest', data, proofValid: verifyColdOffRampProof(data) }; }
  if (t.startsWith(PREFIXES.BTC_PSBT_UNSIGNED)) return { kind: 'UnsignedBitcoinPsbt', psbtBytes: Buffer.from(t.slice(PREFIXES.BTC_PSBT_UNSIGNED.length).trim(), 'base64') };
  if (t.startsWith(PREFIXES.BTC_PSBT_SIGNED)) return { kind: 'SignedBitcoinPsbt', psbtBytes: Buffer.from(t.slice(PREFIXES.BTC_PSBT_SIGNED.length).trim(), 'base64') };
  if (t.startsWith(PREFIXES.SOL_TX_UNSIGNED)) { const meta = JSON.parse(t.slice(PREFIXES.SOL_TX_UNSIGNED.length)); return { kind: 'UnsignedSolanaTx', messageBytes: Buffer.from(meta.payloadBase64, 'base64'), meta }; }
  if (t.startsWith(PREFIXES.SOL_TX_SIGNED)) { const meta = JSON.parse(t.slice(PREFIXES.SOL_TX_SIGNED.length)); return { kind: 'SignedSolanaTx', wireBytes: Buffer.from(meta.payloadBase64, 'base64'), meta }; }
  if (t.startsWith('{')) {
    const p = JSON.parse(t);
    if (p.btcAccountZpub) return { kind: 'WatchPairing', data: p };
    if (p.offRampMode && p.sellAsset) return { kind: 'ColdOffRampRequest', data: p, proofValid: verifyColdOffRampProof(p) };
    if (p.paymentMode && p.btcAddress) return { kind: 'ColdOnRampRequest', data: p, proofValid: verifyColdOnRampProof(p) };
    if (p.payloadBase64) return p.signed ? { kind: 'SignedSolanaTx', wireBytes: Buffer.from(p.payloadBase64, 'base64'), meta: p } : { kind: 'UnsignedSolanaTx', messageBytes: Buffer.from(p.payloadBase64, 'base64'), meta: p };
  }
  if (t.startsWith('cHNidP')) return { kind: 'UnsignedBitcoinPsbt', psbtBytes: Buffer.from(t, 'base64') };
  throw new Error('Unrecognized air-gap payload');
}

function encodeMultipartQrFrames(payload, opts = {}) {
  if (typeof payload !== 'string' || !payload.length) throw new Error('Empty payload');
  if (!opts.forceMultipart && payload.length <= (opts.maxSingleChars || 700)) return [payload];
  const sz = opts.chunkSize || 520;
  const chunks = [];
  for (let i = 0; i < payload.length; i += sz) chunks.push(payload.slice(i, i + sz));
  if (chunks.length > 99) throw new Error('Exceeds 99 QR frames');
  if (opts.version === 1) return chunks.map((c, i) => `${PREFIXES.FRAME_V1}${i + 1}/${chunks.length}:${c}`);
  const d16 = sha256(Buffer.from(payload, 'utf8')).toString('hex').slice(0, 16);
  return chunks.map((c, i) => `${PREFIXES.FRAME_V2}${d16}:${i + 1}/${chunks.length}:${crc32Hex(Buffer.from(c, 'utf8'))}:${c}`);
}

class MultiFrameQrCollector {
  constructor() { this.reset(); }
  reset() { this.totalFrames = 0; this.expectedDigest16 = null; this.frames = new Map(); }

  feed(text) {
    const s = str(text);
    if (!s) throw new Error('Empty QR frame');
    const isV2 = s.startsWith(PREFIXES.FRAME_V2);
    const isV1 = !isV2 && s.startsWith(PREFIXES.FRAME_V1);
    if (!isV1 && !isV2) {
      this.reset();
      return { receivedCount: 1, totalCount: 1, complete: true, checksumVerified: false, sha256Prefix: sha256(Buffer.from(s, 'utf8')).toString('hex').slice(0, 16), completedPayload: s };
    }
    let digest16 = null;
    let index;
    let total;
    let chunk;
    if (isV2) {
      const r = s.slice(PREFIXES.FRAME_V2.length);
      const c1 = r.indexOf(':'); const c2 = r.indexOf(':', c1 + 1); const c3 = r.indexOf(':', c2 + 1);
      if (c1 <= 0 || c2 <= c1 || c3 <= c2) throw new Error('Malformed AEGISF2 header');
      digest16 = r.slice(0, c1).toLowerCase();
      [index, total] = r.slice(c1 + 1, c2).split('/').map(Number);
      const expCrc = r.slice(c2 + 1, c3).toLowerCase();
      chunk = r.slice(c3 + 1);
      if (!/^[0-9a-f]{16}$/.test(digest16) || !/^[0-9a-f]{8}$/.test(expCrc)) throw new Error('Invalid AEGISF2 header');
      const actCrc = crc32Hex(Buffer.from(chunk, 'utf8'));
      if (actCrc !== expCrc) throw new Error(`AEGISF2 CRC32 mismatch: ${actCrc} != ${expCrc}`);
    } else {
      const r = s.slice(PREFIXES.FRAME_V1.length);
      const sep = r.indexOf(':');
      if (sep <= 0) throw new Error('Malformed AEGISF header');
      [index, total] = r.slice(0, sep).split('/').map(Number);
      chunk = r.slice(sep + 1);
    }
    if (!Number.isInteger(index) || !Number.isInteger(total) || index < 1 || index > total || total > 99) throw new Error('Invalid frame bounds');
    if (this.totalFrames !== total || this.expectedDigest16 !== digest16) { this.reset(); this.totalFrames = total; this.expectedDigest16 = digest16; }
    this.frames.set(index, chunk);
    if (this.frames.size < total) return { receivedCount: this.frames.size, totalCount: total, complete: false, checksumVerified: isV2, sha256Prefix: digest16, completedPayload: null };

    const assembled = Array.from({ length: total }, (_, i) => this.frames.get(i + 1)).join('');
    const actDigest = sha256(Buffer.from(assembled, 'utf8')).toString('hex').slice(0, 16);
    if (isV2 && actDigest !== digest16) throw new Error('Assembled SHA-256 mismatch');
    return { receivedCount: total, totalCount: total, complete: true, checksumVerified: isV2, sha256Prefix: actDigest, completedPayload: assembled };
  }
}

function buildBitcoinPaymentUri({ address, amountBtc = null, label = null, message = null }) {
  const addr = str(address);
  if (!isValidMainnetAddress(addr)) throw new Error('Invalid Bitcoin address');
  const p = new URLSearchParams();
  if (str(amountBtc)) { if (!(Number(amountBtc) > 0)) throw new Error('Invalid BTC amount'); p.set('amount', str(amountBtc)); }
  if (str(label)) p.set('label', str(label));
  if (str(message)) p.set('message', str(message));
  return p.toString() ? `bitcoin:${addr}?${p}` : `bitcoin:${addr}`;
}

function buildSolanaPayUri({ address, amountSol = null, label = null, memo = null, splToken = null, reference = null }) {
  const addr = str(address);
  if (!isValidSolanaAddress(addr)) throw new Error('Invalid Solana address');
  const p = new URLSearchParams();
  if (str(amountSol)) { if (!(Number(amountSol) > 0)) throw new Error('Invalid SOL amount'); p.set('amount', str(amountSol)); }
  if (isValidSolanaAddress(str(splToken))) p.set('spl-token', str(splToken));
  if (isValidSolanaAddress(str(reference))) p.set('reference', str(reference));
  if (str(label)) p.set('label', str(label));
  if (str(memo)) p.set('memo', str(memo));
  return p.toString() ? `solana:${addr}?${p}` : `solana:${addr}`;
}

function parsePaymentUri(raw) {
  const t = str(raw);
  if (!t) throw new Error('Empty URI');
  if (/^(bitcoin|solana):/i.test(t)) {
    const isBtc = /^bitcoin:/i.test(t);
    const body = t.slice(isBtc ? 8 : 7);
    const q = body.indexOf('?');
    const address = (q >= 0 ? body.slice(0, q) : body).trim();
    if (!(isBtc ? isValidMainnetAddress : isValidSolanaAddress)(address)) throw new Error(`Invalid ${isBtc ? 'Bitcoin' : 'Solana'} address`);
    const p = new URLSearchParams(q >= 0 ? body.slice(q + 1) : '');
    const amt = p.get('amount');
    return { asset: isBtc ? 'BTC' : 'SOL', scheme: isBtc ? 'bitcoin' : 'solana', address, amountDecimal: amt && Number(amt) > 0 ? amt : null, label: p.get('label') || null, memo: p.get('memo') || p.get('message') || null, ...(isBtc ? {} : { splToken: p.get('spl-token') || null, reference: p.get('reference') || null }) };
  }
  if (isValidMainnetAddress(t)) return { asset: 'BTC', scheme: 'raw', address: t, amountDecimal: null, label: null, memo: null };
  if (isValidSolanaAddress(t)) return { asset: 'SOL', scheme: 'raw', address: t, amountDecimal: null, label: null, memo: null };
  throw new Error('Unrecognized BTC or SOL payment URI');
}

function calculateBitcoinServiceFee(btcUsdPrice, treasuryAddress = null) {
  const safePrice = btcUsdPrice > 0 ? btcUsdPrice : 90000;
  const theoreticalSats = Math.max(1, Math.ceil((APP_SERVICE_FEE_USD / safePrice) * 1e8));
  const t = str(treasuryAddress);
  if (!t || !isValidMainnetAddress(t)) return { targetUsd: APP_SERVICE_FEE_USD, btcUsdPrice: safePrice, theoreticalSats, onChainSats: 0, appliedOnChain: false, treasuryAddress: null, dustLimitSats: 294 };
  const dust = addressToScriptPubKey(t, 'mainnet').dustLimitSats;
  const applied = theoreticalSats >= dust;
  return { targetUsd: APP_SERVICE_FEE_USD, btcUsdPrice: safePrice, theoreticalSats, onChainSats: applied ? theoreticalSats : 0, appliedOnChain: applied, treasuryAddress: t, dustLimitSats: dust };
}

function calculateSolanaServiceFee(solUsdPrice, treasuryAddress = null, treasuryLamports = null) {
  const safePrice = solUsdPrice > 0 ? solUsdPrice : 180;
  const calculatedLamports = Math.max(1, Math.ceil((APP_SERVICE_FEE_USD / safePrice) * Number(LAMPORTS_PER_SOL)));
  const t = str(treasuryAddress);
  if (!t || !isValidSolanaAddress(t)) return { targetUsd: APP_SERVICE_FEE_USD, solUsdPrice: safePrice, calculatedLamports, onChainLamports: 0, appliedOnChain: false, treasuryAddress: null, rentExemptMinimumLamports: Number(RENT_EXEMPT_MINIMUM_LAMPORTS) };
  const rentBlocked = treasuryLamports != null && BigInt(treasuryLamports) === 0n && BigInt(calculatedLamports) < RENT_EXEMPT_MINIMUM_LAMPORTS;
  return { targetUsd: APP_SERVICE_FEE_USD, solUsdPrice: safePrice, calculatedLamports, onChainLamports: rentBlocked ? 0 : calculatedLamports, appliedOnChain: !rentBlocked, treasuryAddress: t, rentExemptMinimumLamports: Number(RENT_EXEMPT_MINIMUM_LAMPORTS) };
}

module.exports = {
  PREFIXES, APP_SERVICE_FEE_USD, encodeWatchPairing, encodeUnsignedPsbt, encodeSignedPsbt, encodeUnsignedSolana,
  encodeSignedSolana, canonicalOnRampMessageBytes, canonicalOffRampMessageBytes, signColdOnRampProof, verifyColdOnRampProof,
  signColdOffRampProof, verifyColdOffRampProof, encodeColdOnRamp, encodeColdOffRamp, decodeAirGapPayload,
  encodeMultipartQrFrames, MultiFrameQrCollector, buildBitcoinPaymentUri, buildSolanaPayUri, parsePaymentUri,
  calculateBitcoinServiceFee, calculateSolanaServiceFee,
};
