'use strict';

const crypto = require('crypto');
const { keccak256, sha256, constantTimeEqual, hexToBuffer, base64UrlEncode, base64UrlDecode, toBuffer } = require('./hash');

const DEFAULT_SCRYPT_PARAMS = Object.freeze({ n: 4096, r: 8, p: 6, dklen: 32 });
const DEFAULT_PBKDF2_PARAMS = Object.freeze({ c: 262144, dklen: 32, prf: 'hmac-sha256' });
const PASSKEY_ENVELOPE_VERSION = 1;
const PASSKEY_HKDF_INFO = Buffer.from('aegis-passkey-vault-v1', 'utf8');

function deriveKdfKey(password, kdf, kdfparams) {
  const passBuf = Buffer.from(String(password), 'utf8');
  const salt = hexToBuffer(kdfparams.salt);
  const dklen = Number(kdfparams.dklen || 32);
  const alg = String(kdf || '').toLowerCase();

  if (alg === 'scrypt') {
    const N = Number(kdfparams.n || DEFAULT_SCRYPT_PARAMS.n);
    const r = Number(kdfparams.r || DEFAULT_SCRYPT_PARAMS.r);
    const p = Number(kdfparams.p || DEFAULT_SCRYPT_PARAMS.p);
    if (!Number.isInteger(N) || N < 2 || (N & (N - 1)) !== 0) throw new Error(`Invalid scrypt n: ${N}`);
    return crypto.scryptSync(passBuf, salt, dklen, { N, r, p, maxmem: Math.max(64 * 1024 * 1024, 256 * N * r) });
  }
  if (alg === 'pbkdf2') {
    const c = Number(kdfparams.c || DEFAULT_PBKDF2_PARAMS.c);
    const prf = String(kdfparams.prf || 'hmac-sha256').toLowerCase();
    const digest = prf === 'hmac-sha512' ? 'sha512' : (prf === 'hmac-sha256' ? 'sha256' : null);
    if (!digest || c < 1000) throw new Error(`Invalid PBKDF2 params (prf=${prf}, c=${c})`);
    return crypto.pbkdf2Sync(passBuf, salt, c, dklen, digest);
  }
  throw new Error(`Unsupported KDF: ${kdf}`);
}

const computeCtrMac = (macKey, ciphertext, alg = 'keccak256') => (alg === 'sha256' ? sha256 : keccak256)(Buffer.concat([macKey, ciphertext]));

function encryptTrustWalletV3(secretPlaintext, password, options = {}) {
  const clean = String(secretPlaintext || '').trim();
  if (!clean) throw new Error('Plaintext secret cannot be empty');
  if (typeof password !== 'string' || !password.length) throw new Error('Password required');

  const cipherName = String(options.cipher || 'aes-128-ctr').toLowerCase();
  if (cipherName !== 'aes-128-ctr' && cipherName !== 'aes-256-gcm') throw new Error(`Unsupported cipher "${cipherName}"`);
  const kdfName = String(options.kdf || 'scrypt').toLowerCase();
  const salt = crypto.randomBytes(32).toString('hex');
  const kdfparams = kdfName === 'scrypt'
    ? { dklen: Number(options.dklen || 32), n: Number(options.n || 4096), p: Number(options.p || 6), r: Number(options.r || 8), salt }
    : (kdfName === 'pbkdf2'
      ? { c: Number(options.c || 262144), dklen: Number(options.dklen || 32), prf: String(options.prf || 'hmac-sha256').toLowerCase(), salt }
      : (() => { throw new Error(`Unsupported KDF "${kdfName}"`); })());

  const dk = deriveKdfKey(password, kdfName, kdfparams);
  const plainBuf = Buffer.from(clean, 'utf8');
  const activeAccounts = Array.isArray(options.activeAccounts) && options.activeAccounts.length
    ? options.activeAccounts.map((a) => ({ address: String(a.address || ''), coin: Number(a.coin || 0), derivationPath: String(a.derivationPath || ''), publicKey: String(a.publicKey || '') }))
    : [
      ...(options.btcAddress ? [{ address: String(options.btcAddress), coin: 0, derivationPath: "m/84'/0'/0'/0/0", publicKey: String(options.btcPublicKey || '') }] : []),
      ...(options.solAddress ? [{ address: String(options.solAddress), coin: 501, derivationPath: "m/44'/501'/0'/0'", publicKey: String(options.solPublicKey || '') }] : []),
    ];

  let cryptoSection;
  if (cipherName === 'aes-128-ctr') {
    const iv = crypto.randomBytes(16);
    const c = crypto.createCipheriv('aes-128-ctr', dk.subarray(0, 16), iv);
    const ciphertext = Buffer.concat([c.update(plainBuf), c.final()]);
    cryptoSection = { cipher: 'aes-128-ctr', cipherparams: { iv: iv.toString('hex') }, ciphertext: ciphertext.toString('hex'), kdf: kdfName, kdfparams, mac: computeCtrMac(dk.subarray(16, 32), ciphertext).toString('hex') };
  } else {
    const iv = crypto.randomBytes(12);
    const c = crypto.createCipheriv('aes-256-gcm', dk.subarray(0, 32), iv);
    const ciphertext = Buffer.concat([c.update(plainBuf), c.final()]);
    const tag = c.getAuthTag();
    cryptoSection = { cipher: 'aes-256-gcm', cipherparams: { iv: iv.toString('hex'), tag: tag.toString('hex') }, ciphertext: ciphertext.toString('hex'), kdf: kdfName, kdfparams, mac: sha256(Buffer.concat([tag, ciphertext])).toString('hex') };
  }

  return { activeAccounts, crypto: cryptoSection, id: options.id || crypto.randomUUID(), name: options.walletName || 'Main_Wallet_1', type: options.type || 'mnemonic', version: 3 };
}

function decryptTrustWalletV3(keystoreInput, password) {
  if (typeof password !== 'string' || !password.length) throw new Error('Password required');
  const parsed = typeof keystoreInput === 'string' ? JSON.parse(keystoreInput) : keystoreInput;
  const cObj = parsed && (parsed.crypto || parsed.Crypto);
  if (!cObj) throw new Error('Keystore missing crypto section');

  const cipherName = String(cObj.cipher || 'aes-128-ctr').toLowerCase();
  const ciphertext = hexToBuffer(cObj.ciphertext);
  const dk = deriveKdfKey(password, cObj.kdf || 'scrypt', cObj.kdfparams || {});
  const ivHex = cObj.cipherparams && (cObj.cipherparams.iv || cObj.cipherparams.nonce);
  if (!ivHex) throw new Error('Missing cipherparams.iv');

  let rawText;
  if (cipherName === 'aes-128-ctr') {
    const expectedMac = hexToBuffer(cObj.mac);
    const macKey = dk.subarray(16, 32);
    if (!constantTimeEqual(computeCtrMac(macKey, ciphertext, 'keccak256'), expectedMac) && !constantTimeEqual(computeCtrMac(macKey, ciphertext, 'sha256'), expectedMac)) {
      throw new Error('Keystore MAC mismatch: wrong password or corrupted file');
    }
    const d = crypto.createDecipheriv('aes-128-ctr', dk.subarray(0, 16), hexToBuffer(ivHex));
    rawText = Buffer.concat([d.update(ciphertext), d.final()]).toString('utf8').trim();
  } else if (cipherName === 'aes-256-gcm' || cipherName === 'aes-128-gcm') {
    const tagHex = cObj.cipherparams.tag || cObj.tag || '';
    const enc = tagHex ? ciphertext : ciphertext.subarray(0, ciphertext.length - 16);
    const tag = tagHex ? hexToBuffer(tagHex) : ciphertext.subarray(ciphertext.length - 16);
    const d = crypto.createDecipheriv(cipherName, dk.subarray(0, cipherName === 'aes-128-gcm' ? 16 : 32), hexToBuffer(ivHex));
    d.setAuthTag(tag);
    try { rawText = Buffer.concat([d.update(enc), d.final()]).toString('utf8').trim(); }
    catch { throw new Error('AES-GCM keystore authentication failed'); }
  } else {
    throw new Error(`Unsupported cipher: ${cipherName}`);
  }

  let mnemonic = rawText;
  if (rawText.startsWith('{')) {
    try { const inner = JSON.parse(rawText); mnemonic = String(inner.mnemonic || inner.seedPhrase || inner.phrase || rawText).trim(); } catch {}
  }
  if (!mnemonic) throw new Error('Decrypted secret is empty');
  return { id: String(parsed.id || ''), name: String(parsed.name || 'Main_Wallet_1'), version: Number(parsed.version || 3), type: String(parsed.type || 'mnemonic'), mnemonic, activeAccounts: Array.isArray(parsed.activeAccounts) ? parsed.activeAccounts : [] };
}

function inspectKeystore(keystoreInput) {
  const p = typeof keystoreInput === 'string' ? JSON.parse(keystoreInput) : keystoreInput;
  const c = p && (p.crypto || p.Crypto);
  if (!c) throw new Error('Missing crypto section');
  return { version: Number(p.version || 3), id: String(p.id || ''), name: String(p.name || ''), type: String(p.type || 'mnemonic'), cipher: String(c.cipher || ''), kdf: String(c.kdf || ''), ciphertextBytes: c.ciphertext ? c.ciphertext.length / 2 : 0, accountCount: Array.isArray(p.activeAccounts) ? p.activeAccounts.length : 0, accounts: Array.isArray(p.activeAccounts) ? p.activeAccounts : [] };
}

const passkeyAad = (h) => Buffer.from(JSON.stringify({ version: h.version, rpId: h.rpId, credentialId: h.credentialId, deviceLabel: h.deviceLabel }), 'utf8');
function derivePasskeyWrapKey(secret, salt) {
  const ikm = toBuffer(secret);
  if (ikm.length < 16) throw new Error('Wrapping secret must be >= 16 bytes');
  return Buffer.from(crypto.hkdfSync('sha256', ikm, toBuffer(salt), PASSKEY_HKDF_INFO, 32));
}

function encryptPasskeyVaultEnvelope(vaultPayload, wrappingSecret, metadata = {}) {
  const credentialId = String(metadata.credentialId || '').trim();
  if (!credentialId) throw new Error('credentialId required');
  const header = { version: PASSKEY_ENVELOPE_VERSION, alg: 'HKDF-SHA256+AES-256-GCM', rpId: String(metadata.rpId || 'aegis-10f22.web.app').trim(), credentialId, deviceLabel: String(metadata.deviceLabel || 'Apple Ecosystem Device').trim(), createdAt: metadata.createdAt || new Date().toISOString() };
  const salt = crypto.randomBytes(32);
  const iv = crypto.randomBytes(12);
  const c = crypto.createCipheriv('aes-256-gcm', derivePasskeyWrapKey(wrappingSecret, salt), iv);
  c.setAAD(passkeyAad(header));
  const ct = Buffer.concat([c.update(Buffer.from(typeof vaultPayload === 'string' ? vaultPayload : JSON.stringify(vaultPayload), 'utf8')), c.final()]);
  return { format: 'aegis-passkey-envelope-v1', ...header, salt: base64UrlEncode(salt), iv: base64UrlEncode(iv), ciphertext: base64UrlEncode(ct), tag: base64UrlEncode(c.getAuthTag()) };
}

function decryptPasskeyVaultEnvelope(envelopeInput, wrappingSecret, options = {}) {
  const env = typeof envelopeInput === 'string' ? JSON.parse(envelopeInput) : envelopeInput;
  if (!env || env.format !== 'aegis-passkey-envelope-v1') throw new Error('Unrecognized Passkey envelope format');
  if (options.expectedRpId && env.rpId !== options.expectedRpId) throw new Error('RP ID mismatch');
  if (options.expectedCredentialId && env.credentialId !== options.expectedCredentialId) throw new Error('credentialId mismatch');

  const d = crypto.createDecipheriv('aes-256-gcm', derivePasskeyWrapKey(wrappingSecret, base64UrlDecode(env.salt)), base64UrlDecode(env.iv));
  d.setAAD(passkeyAad(env));
  d.setAuthTag(base64UrlDecode(env.tag));
  let raw;
  try { raw = Buffer.concat([d.update(base64UrlDecode(env.ciphertext)), d.final()]).toString('utf8'); }
  catch { throw new Error('Passkey vault envelope authentication failed'); }
  let payload = raw;
  if (raw.startsWith('{') || raw.startsWith('[')) { try { payload = JSON.parse(raw); } catch {} }
  return { rpId: env.rpId, credentialId: env.credentialId, deviceLabel: env.deviceLabel, createdAt: env.createdAt, payload };
}

module.exports = { DEFAULT_SCRYPT_PARAMS, DEFAULT_PBKDF2_PARAMS, PASSKEY_ENVELOPE_VERSION, encryptTrustWalletV3, decryptTrustWalletV3, inspectKeystore, encryptPasskeyVaultEnvelope, decryptPasskeyVaultEnvelope };
