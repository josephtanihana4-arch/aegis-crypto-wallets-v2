'use strict';

const crypto = require('crypto');
const { sha256, base64UrlEncode, base64UrlDecode, constantTimeEqual, toBuffer } = require('../crypto/hash');

const AEGIS_RELYING_PARTY = Object.freeze({
  rpId: 'aegis-10f22.web.app',
  rpName: 'Aegis Crypto Wallets',
  firebaseProjectId: 'aegis-10f22',
  authDomain: 'aegis-10f22.firebaseapp.com',
  unifiedAppleBundleId: 'com.aegis.wallet.apple',
  appleIssuer: 'https://appleid.apple.com',
  appleJwksUrl: 'https://appleid.apple.com/auth/keys',
  googleIdentityToolkitBase: 'https://identitytoolkit.googleapis.com/v1',
  allowedOrigins: Object.freeze(['https://aegis-10f22.web.app', 'https://aegis-10f22.firebaseapp.com']),
});

const NONCE_CHARS = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-._';

function generateAppleAuthNonce(length = 32) {
  if (!Number.isInteger(length) || length < 16 || length > 128) throw new RangeError('Nonce length must be 16..128');
  const maxValid = Math.floor(256 / NONCE_CHARS.length) * NONCE_CHARS.length;
  let rawNonce = '';
  while (rawNonce.length < length) {
    for (const b of crypto.randomBytes(length * 2)) {
      if (b < maxValid && rawNonce.length < length) rawNonce += NONCE_CHARS[b % NONCE_CHARS.length];
    }
  }
  return { rawNonce, sha256Nonce: sha256(Buffer.from(rawNonce, 'utf8')).toString('hex') };
}

function decodeJwt(jwt) {
  const p = String(jwt || '').trim().split('.');
  if (p.length !== 3 || p.some((s) => !s)) throw new Error('Invalid 3-part JWT');
  return { header: JSON.parse(base64UrlDecode(p[0]).toString('utf8')), payload: JSON.parse(base64UrlDecode(p[1]).toString('utf8')), signature: base64UrlDecode(p[2]), signingInput: Buffer.from(`${p[0]}.${p[1]}`, 'ascii') };
}

function validateAppleIdentityToken(jwt, opts = {}) {
  const expectedAud = opts.expectedAudience || AEGIS_RELYING_PARTY.unifiedAppleBundleId;
  const expectedIss = opts.expectedIssuer || AEGIS_RELYING_PARTY.appleIssuer;
  const now = opts.nowSec !== undefined ? Number(opts.nowSec) : Math.floor(Date.now() / 1000);
  const skew = Number(opts.maxSkewSec ?? 120);
  const errors = [];
  let d;
  try { d = decodeJwt(jwt); } catch (e) { return { valid: false, errors: [e.message], header: null, payload: null }; }

  const { header, payload, signature } = d;
  if (header.alg !== 'RS256') errors.push(`alg=${header.alg}`);
  if (!header.kid) errors.push('missing kid');
  if (signature.length < 128) errors.push('short RSA signature');
  if (payload.iss !== expectedIss) errors.push('issuer mismatch');
  if (!(Array.isArray(expectedAud) ? expectedAud : [expectedAud]).includes(payload.aud)) errors.push('audience mismatch');
  if (!payload.sub || String(payload.sub).length < 4) errors.push('missing sub');
  if (typeof payload.exp !== 'number' || payload.exp <= now - skew) errors.push('expired');
  if (typeof payload.iat !== 'number' || payload.iat > now + skew) errors.push('iat in future');

  const wantNonce = opts.rawNonce ? sha256(Buffer.from(String(opts.rawNonce), 'utf8')).toString('hex') : (opts.expectedNonceHash ? String(opts.expectedNonceHash).toLowerCase() : null);
  if (wantNonce && (typeof payload.nonce !== 'string' || !constantTimeEqual(payload.nonce.toLowerCase(), wantNonce))) errors.push('nonce mismatch');

  return { valid: errors.length === 0, errors, header, payload, appleUserId: payload.sub || null, email: payload.email || null, emailVerified: payload.email_verified === true || payload.email_verified === 'true', isPrivateEmail: payload.is_private_email === true || payload.is_private_email === 'true' };
}

function verifyAppleJwtWithJwk(jwt, jwk) {
  const d = decodeJwt(jwt);
  if (d.header.alg !== 'RS256') throw new Error('Expected RS256');
  if (jwk.kid && d.header.kid && jwk.kid !== d.header.kid) return false;
  return crypto.verify('RSA-SHA256', d.signingInput, crypto.createPublicKey({ key: jwk, format: 'jwk' }), d.signature);
}

async function identityToolkitPost(path, apiKey, body, timeoutMs = 15000, fetchFn = globalThis.fetch) {
  const key = String(apiKey || '').trim();
  if (!key) throw new Error('Runtime Google/Firebase API key required');
  const c = new AbortController();
  const t = setTimeout(() => c.abort(), timeoutMs);
  try {
    const res = await fetchFn(`${AEGIS_RELYING_PARTY.googleIdentityToolkitBase}/${path}?key=${encodeURIComponent(key)}`, {
      method: 'POST', signal: c.signal, headers: { 'Content-Type': 'application/json; charset=utf-8', Accept: 'application/json' }, body: JSON.stringify(body),
    });
    const json = await res.json();
    if (!res.ok) throw new Error(`Identity Toolkit ${path} failed: ${(json && json.error && json.error.message) || res.status}`);
    return json;
  } finally { clearTimeout(t); }
}

async function signInWithAppleViaGoogleIdentityToolkit({
  apiKey, idToken, rawNonce = '', requestUri = `https://${AEGIS_RELYING_PARTY.authDomain}/__/auth/handler`,
  autoCreate = true, returnIdpCredential = true, returnSecureToken = true, timeoutMs = 15000, fetchFn = globalThis.fetch,
}) {
  if (!String(idToken || '').trim()) throw new Error('Apple identityToken required');
  const p = new URLSearchParams({ id_token: String(idToken).trim(), providerId: 'apple.com' });
  if (String(rawNonce || '').trim()) p.set('nonce', String(rawNonce).trim());
  const b = await identityToolkitPost('accounts:signInWithIdp', apiKey, { postBody: p.toString(), requestUri, returnIdpCredential: Boolean(returnIdpCredential), returnSecureToken: Boolean(returnSecureToken), autoCreate: Boolean(autoCreate) }, timeoutMs, fetchFn);
  return { firebaseUid: String(b.localId || ''), email: b.email || null, emailVerified: Boolean(b.emailVerified), displayName: b.displayName || b.fullName || null, federatedId: b.federatedId || null, providerId: b.providerId || 'apple.com', idToken: b.idToken || null, refreshToken: b.refreshToken || null, expiresIn: b.expiresIn ? Number(b.expiresIn) : null, isNewUser: Boolean(b.isNewUser) };
}

async function lookupGoogleAccount({ apiKey, idToken, timeoutMs = 15000, fetchFn = globalThis.fetch }) {
  const b = await identityToolkitPost('accounts:lookup', apiKey, { idToken: String(idToken || '').trim() }, timeoutMs, fetchFn);
  return Array.isArray(b.users) && b.users.length ? b.users[0] : null;
}

function createPasskeyRegistrationOptions({ userId, userName, displayName, rpId = AEGIS_RELYING_PARTY.rpId, rpName = AEGIS_RELYING_PARTY.rpName, excludeCredentialIds = [], authenticatorAttachment = 'platform', timeoutMs = 120000, challengeBytes = null } = {}) {
  const cleanUser = String(userName || '').trim();
  if (!cleanUser) throw new Error('userName required');
  return {
    rp: { id: String(rpId).trim(), name: String(rpName).trim() },
    user: { id: base64UrlEncode(userId ? toBuffer(userId) : crypto.randomBytes(32)), name: cleanUser, displayName: String(displayName || cleanUser).trim() },
    challenge: base64UrlEncode(challengeBytes ? toBuffer(challengeBytes) : crypto.randomBytes(32)),
    pubKeyCredParams: [{ type: 'public-key', alg: -7 }, { type: 'public-key', alg: -257 }],
    timeout: Number(timeoutMs),
    attestation: 'none',
    authenticatorSelection: { authenticatorAttachment, residentKey: 'required', requireResidentKey: true, userVerification: 'required' },
    excludeCredentials: excludeCredentialIds.map((id) => ({ type: 'public-key', id: typeof id === 'string' ? id : base64UrlEncode(id), transports: ['internal', 'hybrid'] })),
  };
}

function createPasskeyAuthenticationOptions({ rpId = AEGIS_RELYING_PARTY.rpId, allowCredentialIds = [], userVerification = 'required', timeoutMs = 120000, challengeBytes = null } = {}) {
  const opts = { rpId: String(rpId).trim(), challenge: base64UrlEncode(challengeBytes ? toBuffer(challengeBytes) : crypto.randomBytes(32)), timeout: Number(timeoutMs), userVerification };
  if (Array.isArray(allowCredentialIds) && allowCredentialIds.length) {
    opts.allowCredentials = allowCredentialIds.map((id) => ({ type: 'public-key', id: typeof id === 'string' ? id : base64UrlEncode(id), transports: ['internal', 'hybrid'] }));
  }
  return opts;
}

const parseClientDataJSON = (x) => JSON.parse((typeof x === 'string' ? base64UrlDecode(x) : toBuffer(x)).toString('utf8'));

function verifyClientData({ clientDataJSON, expectedType, expectedChallenge, expectedOrigins = AEGIS_RELYING_PARTY.allowedOrigins }) {
  const clientData = parseClientDataJSON(clientDataJSON);
  const errors = [];
  if (clientData.type !== expectedType) errors.push('type mismatch');
  if (!constantTimeEqual(String(clientData.challenge || ''), String(expectedChallenge || ''))) errors.push('challenge mismatch');
  if (!(Array.isArray(expectedOrigins) ? expectedOrigins : [expectedOrigins]).includes(clientData.origin)) errors.push('origin mismatch');
  return { valid: errors.length === 0, errors, clientData };
}

function parseAuthenticatorData(input, expectedRpId = null) {
  const buf = typeof input === 'string' ? base64UrlDecode(input) : toBuffer(input);
  if (buf.length < 37) throw new Error('authenticatorData too short');
  const rpIdHash = Buffer.from(buf.subarray(0, 32));
  const f = buf[32];
  const flags = { userPresent: Boolean(f & 1), userVerified: Boolean(f & 4), backupEligible: Boolean(f & 8), backupState: Boolean(f & 16), attestedCredentialData: Boolean(f & 64), extensionData: Boolean(f & 128) };
  const rpIdHashValid = expectedRpId ? constantTimeEqual(rpIdHash, sha256(Buffer.from(String(expectedRpId).trim(), 'utf8'))) : null;
  let attestedCredentialData = null;
  if (flags.attestedCredentialData && buf.length >= 55) {
    const h = buf.subarray(37, 53).toString('hex');
    const len = buf.readUInt16BE(53);
    if (55 + len <= buf.length) attestedCredentialData = { aaguid: `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`, credentialIdBase64Url: base64UrlEncode(buf.subarray(55, 55 + len)), credentialIdLength: len, cosePublicKeyLength: buf.length - (55 + len) };
  }
  return { rpIdHashHex: rpIdHash.toString('hex'), rpIdHashValid, flagsByte: f, flags, signCount: buf.readUInt32BE(33), attestedCredentialData };
}

module.exports = {
  AEGIS_RELYING_PARTY, generateAppleAuthNonce, decodeJwt, validateAppleIdentityToken, verifyAppleJwtWithJwk,
  signInWithAppleViaGoogleIdentityToolkit, lookupGoogleAccount, createPasskeyRegistrationOptions,
  createPasskeyAuthenticationOptions, parseClientDataJSON, verifyClientData, parseAuthenticatorData,
};
