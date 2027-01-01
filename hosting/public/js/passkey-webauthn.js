(function initAegisPasskey(global) {
  'use strict';

  const STORAGE_KEY = 'aegis_webauthn_passkeys_v1';

  function bytesToBase64Url(input) {
    const bytes = input instanceof Uint8Array ? input : new Uint8Array(input);
    return btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
  }

  function base64UrlToBytes(str) {
    const norm = String(str || '').trim().replace(/-/g, '+').replace(/_/g, '/');
    const pad = norm.length % 4;
    return Uint8Array.from(atob(pad === 0 ? norm : norm + '='.repeat(4 - pad)), (ch) => ch.charCodeAt(0));
  }

  const bytesToHex = (bytes) => Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  const randomBytes = (len) => crypto.getRandomValues(new Uint8Array(len));
  const resolveRpId = (o) => String(o || '').trim() || (global.location && global.location.hostname) || 'aegis-10f22.web.app';

  async function detectCapabilities() {
    const hasWebAuthn = Boolean(global.PublicKeyCredential && navigator.credentials && typeof navigator.credentials.create === 'function');
    let platformAvailable = false;
    if (hasWebAuthn && typeof PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable === 'function') {
      try { platformAvailable = await PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable(); } catch {}
    }
    return { hasWebAuthn, hasSubtle: Boolean(global.crypto && global.crypto.subtle), platformAvailable, rpId: resolveRpId('') };
  }

  function parseAuthenticatorData(buffer) {
    const b = new Uint8Array(buffer);
    if (b.length < 37) throw new Error('Invalid authenticatorData');
    const flags = b[32];
    const signCount = new DataView(b.buffer, b.byteOffset, b.byteLength).getUint32(33, false);
    let aaguid = null;
    if ((flags & 0x40) && b.length >= 55) {
      const h = bytesToHex(b.subarray(37, 53));
      aaguid = `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
    }
    return { rpIdHashHex: bytesToHex(b.subarray(0, 32)), userPresent: Boolean(flags & 0x01), userVerified: Boolean(flags & 0x04), backupEligible: Boolean(flags & 0x08), backupState: Boolean(flags & 0x10), signCount, aaguid };
  }

  const loadRegistry = () => { try { const l = JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]'); return Array.isArray(l) ? l : []; } catch { return []; } };
  const saveRegistry = (e) => { try { localStorage.setItem(STORAGE_KEY, JSON.stringify(e.slice(0, 20))); } catch {} };
  const clearRegistry = () => { try { localStorage.removeItem(STORAGE_KEY); } catch {} };

  async function registerPasskey({ displayName, userName, rpId, deviceLabel }) {
    if (!global.PublicKeyCredential || !navigator.credentials) throw new Error('WebAuthn unavailable.');
    const cleanName = String(userName || '').trim() || `aegis-${Date.now().toString(36)}@aegis-10f22.web.app`;
    const cleanDisplay = String(displayName || '').trim() || cleanName;
    const effectiveRpId = resolveRpId(rpId);
    const existing = loadRegistry();

    const cred = await navigator.credentials.create({
      publicKey: {
        challenge: randomBytes(32),
        rp: { name: 'Aegis Crypto Wallets', id: effectiveRpId },
        user: { id: randomBytes(32), name: cleanName, displayName: cleanDisplay },
        pubKeyCredParams: [{ type: 'public-key', alg: -7 }, { type: 'public-key', alg: -257 }],
        timeout: 120000,
        attestation: 'none',
        authenticatorSelection: { residentKey: 'required', requireResidentKey: true, userVerification: 'required' },
        excludeCredentials: existing.filter((e) => e.rpId === effectiveRpId && e.credentialId).map((e) => ({ type: 'public-key', id: base64UrlToBytes(e.credentialId), transports: e.transports || ['internal', 'hybrid'] })),
      },
    });
    if (!cred || !cred.response) throw new Error('Passkey creation cancelled.');
    const clientData = JSON.parse(new TextDecoder().decode(cred.response.clientDataJSON));
    const authBuf = typeof cred.response.getAuthenticatorData === 'function' ? cred.response.getAuthenticatorData() : null;
    const authInfo = authBuf ? parseAuthenticatorData(authBuf) : null;
    const credentialId = cred.id || bytesToBase64Url(cred.rawId);
    const record = {
      credentialId, rpId: effectiveRpId, userName: cleanName, displayName: cleanDisplay,
      deviceLabel: deviceLabel || 'WebAuthn Device',
      pubKeyAlg: typeof cred.response.getPublicKeyAlgorithm === 'function' ? cred.response.getPublicKeyAlgorithm() : -7,
      transports: typeof cred.response.getTransports === 'function' ? cred.response.getTransports() : ['internal', 'hybrid'],
      backupState: authInfo ? authInfo.backupState : null, aaguid: authInfo ? authInfo.aaguid : null,
      origin: clientData.origin, createdAt: new Date().toISOString(),
    };
    saveRegistry([record, ...existing.filter((e) => e.credentialId !== credentialId)]);
    return { record, clientData, authInfo };
  }

  async function authenticatePasskey({ rpId, useStoredAllowList = true } = {}) {
    if (!global.PublicKeyCredential || !navigator.credentials) throw new Error('WebAuthn unavailable.');
    const effectiveRpId = resolveRpId(rpId);
    const challenge = randomBytes(32);
    const stored = loadRegistry().filter((e) => e.rpId === effectiveRpId);
    const publicKey = { challenge, rpId: effectiveRpId, timeout: 120000, userVerification: 'required' };
    if (useStoredAllowList && stored.length) {
      publicKey.allowCredentials = stored.map((e) => ({ type: 'public-key', id: base64UrlToBytes(e.credentialId), transports: e.transports || ['internal', 'hybrid'] }));
    }
    const assertion = await navigator.credentials.get({ publicKey });
    if (!assertion || !assertion.response) throw new Error('Passkey sign-in cancelled.');
    const clientData = JSON.parse(new TextDecoder().decode(assertion.response.clientDataJSON));
    return {
      credentialId: assertion.id || bytesToBase64Url(assertion.rawId),
      challengeMatches: clientData.challenge === bytesToBase64Url(challenge),
      origin: clientData.origin,
      authInfo: parseAuthenticatorData(assertion.response.authenticatorData),
      signatureBytes: assertion.response.signature.byteLength,
    };
  }

  async function deriveAesKey(passphrase, salt, iterations = 210000) {
    const base = await crypto.subtle.importKey('raw', new TextEncoder().encode(passphrase), 'PBKDF2', false, ['deriveKey']);
    return crypto.subtle.deriveKey({ name: 'PBKDF2', salt, iterations, hash: 'SHA-256' }, base, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
  }

  async function encryptLocalVault(plaintext, passphrase) {
    const clean = String(plaintext || '').trim();
    if (!clean || !passphrase || passphrase.length < 6) throw new Error('Payload and passphrase (>=6 chars) required.');
    const salt = randomBytes(16);
    const iv = randomBytes(12);
    const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, await deriveAesKey(passphrase, salt, 210000), new TextEncoder().encode(clean));
    return { format: 'aegis-webcrypto-vault-v1', cipher: 'AES-256-GCM', kdf: 'PBKDF2-HMAC-SHA256', iterations: 210000, rpId: resolveRpId(''), salt: bytesToBase64Url(salt), iv: bytesToBase64Url(iv), ciphertext: bytesToBase64Url(new Uint8Array(ct)), createdAt: new Date().toISOString() };
  }

  async function decryptLocalVault(envelopeInput, passphrase) {
    const env = typeof envelopeInput === 'string' ? JSON.parse(envelopeInput) : envelopeInput;
    if (!passphrase || !env || env.format !== 'aegis-webcrypto-vault-v1') throw new Error('Invalid vault envelope or passphrase.');
    const key = await deriveAesKey(passphrase, base64UrlToBytes(env.salt), Number(env.iterations || 210000));
    try { return new TextDecoder().decode(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: base64UrlToBytes(env.iv) }, key, base64UrlToBytes(env.ciphertext))); }
    catch { throw new Error('AES-256-GCM decryption failed.'); }
  }

  function inspectAppleJwt(jwtText) {
    const parts = String(jwtText || '').trim().split('.');
    if (parts.length !== 3) throw new Error('Invalid 3-part JWT.');
    const header = JSON.parse(new TextDecoder().decode(base64UrlToBytes(parts[0])));
    const payload = JSON.parse(new TextDecoder().decode(base64UrlToBytes(parts[1])));
    const warnings = [];
    if (header.alg !== 'RS256') warnings.push(`alg=${header.alg}`);
    if (payload.iss !== 'https://appleid.apple.com') warnings.push(`iss=${payload.iss}`);
    if (payload.aud !== 'com.aegis.wallet.apple') warnings.push(`aud=${payload.aud}`);
    if (typeof payload.exp === 'number' && payload.exp <= Math.floor(Date.now() / 1000)) warnings.push('expired');
    return { validClaims: warnings.length === 0, warnings, header, payload, expiresIso: payload.exp ? new Date(payload.exp * 1000).toISOString() : null };
  }

  global.AegisPasskey = { detectCapabilities, loadRegistry, clearRegistry, registerPasskey, authenticatePasskey, encryptLocalVault, decryptLocalVault, inspectAppleJwt, bytesToBase64Url, base64UrlToBytes, resolveRpId };
})(window);
