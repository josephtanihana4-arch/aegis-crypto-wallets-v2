'use strict';

const crypto = require('crypto');
const { hmacSha256, taggedHash, toBuffer } = require('./hash');

const P = 0xfffffffffffffffffffffffffffffffffffffffffffffffffffffffefffffc2fn;
const N = 0xfffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141n;
const HALF_N = N >> 1n;
const GX = 0x79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798n;
const GY = 0x483ada7726a3c4655da4fbfc0e1108a8fd17b448a68554199c47d08ffb10d4b8n;
const SQRT_EXP = (P + 1n) >> 2n;

const mod = (a, m = P) => { const r = a % m; return r >= 0n ? r : r + m; };

function modPow(base, exp, m = P) {
  let res = 1n;
  let b = mod(base, m);
  for (let e = exp; e > 0n; e >>= 1n) { if (e & 1n) res = (res * b) % m; b = (b * b) % m; }
  return res;
}

function modInv(a, m = P) {
  let [t, newT, r, newR] = [0n, 1n, m, mod(a, m)];
  if (newR === 0n) throw new Error('Zero is not invertible');
  while (newR !== 0n) { const q = r / newR; [t, newT, r, newR] = [newT, t - q * newT, newR, r - q * newR]; }
  if (r > 1n) throw new Error('Value not invertible');
  return t < 0n ? t + m : t;
}

const bytesToBigInt = (b) => { const buf = toBuffer(b); return buf.length ? BigInt(`0x${buf.toString('hex')}`) : 0n; };
function bigIntToBytes32(num) {
  if (num < 0n) throw new RangeError('Negative BigInt');
  const hex = num.toString(16).padStart(64, '0');
  if (hex.length > 64) throw new RangeError('BigInt > 32 bytes');
  return Buffer.from(hex, 'hex');
}

class JacobianPoint {
  constructor(x, y, z) { this.x = x; this.y = y; this.z = z; }
  static get ZERO() { return ZERO_POINT; }
  static fromAffine(x, y) { return (x === 0n && y === 0n) ? ZERO_POINT : new JacobianPoint(mod(x), mod(y), 1n); }
  isZero() { return this.z === 0n; }
  negate() { return this.isZero() ? ZERO_POINT : new JacobianPoint(this.x, mod(-this.y), this.z); }

  double() {
    if (this.isZero() || this.y === 0n) return ZERO_POINT;
    const { x: X1, y: Y1, z: Z1 } = this;
    const A = mod(X1 * X1); const B = mod(Y1 * Y1); const C = mod(B * B);
    const D = mod(2n * (mod((X1 + B) * (X1 + B)) - A - C));
    const E = mod(3n * A);
    const X3 = mod(E * E - 2n * D);
    return new JacobianPoint(X3, mod(E * (D - X3) - 8n * C), mod(2n * Y1 * Z1));
  }

  add(o) {
    if (this.isZero()) return o;
    if (o.isZero()) return this;
    const Z1Z1 = mod(this.z * this.z); const Z2Z2 = mod(o.z * o.z);
    const U1 = mod(this.x * Z2Z2); const U2 = mod(o.x * Z1Z1);
    const S1 = mod(this.y * o.z * Z2Z2); const S2 = mod(o.y * this.z * Z1Z1);
    const H = mod(U2 - U1); const R = mod(S2 - S1);
    if (H === 0n) return R === 0n ? this.double() : ZERO_POINT;
    const H2 = mod(H * H); const H3 = mod(H * H2); const U1H2 = mod(U1 * H2);
    const X3 = mod(R * R - H3 - 2n * U1H2);
    return new JacobianPoint(X3, mod(R * (U1H2 - X3) - S1 * H3), mod(H * this.z * o.z));
  }

  toAffine() {
    if (this.isZero()) return null;
    if (this.z === 1n) return { x: this.x, y: this.y };
    const zInv = modInv(this.z, P); const zInv2 = mod(zInv * zInv);
    return { x: mod(this.x * zInv2), y: mod(this.y * zInv2 * zInv) };
  }
}

const ZERO_POINT = new JacobianPoint(0n, 1n, 0n);
const G_POINT = JacobianPoint.fromAffine(GX, GY);
let G_POWERS = null;

function getGeneratorPowers() {
  if (!G_POWERS) { G_POWERS = new Array(256); let c = G_POINT; for (let i = 0; i < 256; i += 1) { G_POWERS[i] = c; c = c.double(); } }
  return G_POWERS;
}

const isOnCurve = (x, y) => x > 0n && x < P && y > 0n && y < P && mod(y * y) === mod(x * x * x + 7n);

function assertPriv(privKey) {
  const b = toBuffer(privKey);
  if (b.length !== 32) throw new Error('Expected 32-byte private key');
  const d = bytesToBigInt(b);
  if (d < 1n || d >= N) throw new Error('Private key out of range');
  return d;
}
const isValidPrivateKey = (k) => { try { assertPriv(k); return true; } catch { return false; } };

function multiplyG(scalar) {
  let k = mod(scalar, N);
  if (k === 0n) return ZERO_POINT;
  const powers = getGeneratorPowers();
  let acc = ZERO_POINT;
  for (let bit = 0; k > 0n; bit += 1, k >>= 1n) if (k & 1n) acc = acc.add(powers[bit]);
  return acc;
}

function multiplyPoint(pt, scalar) {
  let k = mod(scalar, N);
  if (k === 0n || pt.isZero()) return ZERO_POINT;
  let acc = ZERO_POINT;
  for (let addend = pt; k > 0n; k >>= 1n, addend = addend.double()) if (k & 1n) acc = acc.add(addend);
  return acc;
}

function liftX(x) {
  if (x < 0n || x >= P) throw new Error('X out of field');
  const ySq = mod(modPow(x, 3n, P) + 7n);
  const y = modPow(ySq, SQRT_EXP, P);
  if (mod(y * y) !== ySq) throw new Error('No secp256k1 point for X');
  return JacobianPoint.fromAffine(x, (y & 1n) === 0n ? y : P - y);
}

function pointFromBytes(pub) {
  const b = toBuffer(pub);
  if (b.length === 33 && (b[0] === 0x02 || b[0] === 0x03)) {
    const pt = liftX(bytesToBigInt(b.subarray(1))).toAffine();
    return JacobianPoint.fromAffine(pt.x, b[0] === 0x03 ? P - pt.y : pt.y);
  }
  if (b.length === 65 && b[0] === 0x04) {
    const [x, y] = [bytesToBigInt(b.subarray(1, 33)), bytesToBigInt(b.subarray(33, 65))];
    if (!isOnCurve(x, y)) throw new Error('Point not on secp256k1');
    return JacobianPoint.fromAffine(x, y);
  }
  if (b.length === 32) return liftX(bytesToBigInt(b));
  throw new Error(`Invalid pubkey length ${b.length}`);
}

function pointToBytes(pt, compressed = true) {
  const a = pt.toAffine();
  if (!a) throw new Error('Point at infinity');
  const xBuf = bigIntToBytes32(a.x);
  return compressed ? Buffer.concat([Buffer.from([(a.y & 1n) === 0n ? 0x02 : 0x03]), xBuf]) : Buffer.concat([Buffer.from([0x04]), xBuf, bigIntToBytes32(a.y)]);
}

const getPublicKey = (priv, c = true) => pointToBytes(multiplyG(assertPriv(priv)), c);
const getXOnlyPublicKey = (priv) => getPublicKey(priv, true).subarray(1, 33);
const compressPublicKey = (pub) => pointToBytes(pointFromBytes(pub), true);
const decompressPublicKey = (pub) => pointToBytes(pointFromBytes(pub), false);
const isValidPublicKey = (pub) => { try { const b = toBuffer(pub); return (b.length === 33 || b.length === 65) && Boolean(pointFromBytes(b)); } catch { return false; } };

function tweakPrivateKey(priv, tw) {
  const t = bytesToBigInt(toBuffer(tw));
  if (t >= N) throw new Error('Tweak >= N');
  const out = mod(assertPriv(priv) + t, N);
  if (out === 0n) throw new Error('Zero tweaked key');
  return bigIntToBytes32(out);
}

function tweakPublicKey(pub, tw, c = true) {
  const t = bytesToBigInt(toBuffer(tw));
  if (t >= N) throw new Error('Tweak >= N');
  return pointToBytes(pointFromBytes(pub).add(multiplyG(t)), c);
}

function taprootTweakPublicKey(internalPubKey, merkleRoot = Buffer.alloc(0)) {
  const b = toBuffer(internalPubKey);
  const xOnly = b.length === 33 ? b.subarray(1, 33) : (b.length === 32 ? b : compressPublicKey(b).subarray(1, 33));
  const tweakHash = taggedHash('TapTweak', xOnly, toBuffer(merkleRoot));
  const t = bytesToBigInt(tweakHash);
  if (t >= N) throw new Error('Taproot tweak >= N');
  const a = liftX(bytesToBigInt(xOnly)).add(multiplyG(t)).toAffine();
  return { outputKey: bigIntToBytes32(a.x), parity: Number(a.y & 1n), tweakHash };
}

function taprootTweakPrivateKey(privKey, merkleRoot = Buffer.alloc(0)) {
  let d = assertPriv(privKey);
  const a = multiplyG(d).toAffine();
  if ((a.y & 1n) === 1n) d = N - d;
  const t = bytesToBigInt(taggedHash('TapTweak', bigIntToBytes32(a.x), toBuffer(merkleRoot)));
  if (t >= N) throw new Error('Taproot tweak >= N');
  return bigIntToBytes32(mod(d + t, N));
}

function rfc6979Nonce(privBuf, hashBuf, fn) {
  const z = bytesToBigInt(hashBuf);
  const bx = Buffer.concat([privBuf, bigIntToBytes32(z >= N ? z - N : z)]);
  let v = Buffer.alloc(32, 0x01);
  let k = Buffer.alloc(32, 0x00);
  k = hmacSha256(k, Buffer.concat([v, Buffer.from([0x00]), bx])); v = hmacSha256(k, v);
  k = hmacSha256(k, Buffer.concat([v, Buffer.from([0x01]), bx])); v = hmacSha256(k, v);
  for (let i = 0; i < 1000; i += 1) {
    v = hmacSha256(k, v);
    const cand = bytesToBigInt(v);
    if (cand >= 1n && cand < N) { const out = fn(cand); if (out) return out; }
    k = hmacSha256(k, Buffer.concat([v, Buffer.from([0x00])])); v = hmacSha256(k, v);
  }
  throw new Error('RFC 6979 exhausted');
}

function encodeDerInt(v) {
  let hex = v.toString(16);
  if (hex.length % 2) hex = `0${hex}`;
  let b = Buffer.from(hex, 'hex');
  if (b[0] & 0x80) b = Buffer.concat([Buffer.from([0x00]), b]);
  return Buffer.concat([Buffer.from([0x02, b.length]), b]);
}

function signatureToDer(r, s) {
  const re = encodeDerInt(typeof r === 'bigint' ? r : bytesToBigInt(r));
  const se = encodeDerInt(typeof s === 'bigint' ? s : bytesToBigInt(s));
  return Buffer.concat([Buffer.from([0x30, re.length + se.length]), re, se]);
}

function derToSignature(der) {
  const b = toBuffer(der);
  if (b.length < 8 || b.length > 73 || b[0] !== 0x30 || b[1] !== b.length - 2 || b[2] !== 0x02) throw new Error('Malformed DER');
  const rl = b[3]; const rs = b.subarray(4, 4 + rl);
  if (!rl || (rs[0] & 0x80) || (rl > 1 && rs[0] === 0 && !(rs[1] & 0x80))) throw new Error('Invalid DER r');
  const sp = 4 + rl; const sl = b[sp + 1]; const ss = b.subarray(sp + 2, sp + 2 + sl);
  if (b[sp] !== 0x02 || !sl || sp + 2 + sl !== b.length || (ss[0] & 0x80) || (sl > 1 && ss[0] === 0 && !(ss[1] & 0x80))) throw new Error('Invalid DER s');
  const [r, s] = [bytesToBigInt(rs), bytesToBigInt(ss)];
  if (r < 1n || r >= N || s < 1n || s >= N) throw new Error('DER out of range');
  return { r, s, compact: Buffer.concat([bigIntToBytes32(r), bigIntToBytes32(s)]) };
}

function signEcdsa(msgHash32, privKey, options = {}) {
  const lowS = options.lowS !== false;
  const d = assertPriv(privKey);
  const h = toBuffer(msgHash32);
  if (h.length !== 32) throw new Error('Expected 32-byte hash');
  const z = mod(bytesToBigInt(h), N);
  return rfc6979Nonce(bigIntToBytes32(d), h, (k) => {
    const R = multiplyG(k).toAffine();
    if (!R) return null;
    const r = mod(R.x, N);
    if (r === 0n) return null;
    let s = mod(modInv(k, N) * (z + r * d), N);
    if (s === 0n) return null;
    let recoveryId = Number(R.y & 1n) | (R.x >= N ? 2 : 0);
    if (lowS && s > HALF_N) { s = N - s; recoveryId ^= 1; }
    return { r, s, recoveryId, compact: Buffer.concat([bigIntToBytes32(r), bigIntToBytes32(s)]), der: signatureToDer(r, s) };
  });
}

function verifyEcdsa(msgHash32, sig, pub, opts = {}) {
  try {
    const h = toBuffer(msgHash32);
    if (h.length !== 32) return false;
    let r; let s;
    if (sig && !Buffer.isBuffer(sig) && !(sig instanceof Uint8Array)) {
      if (sig.r !== undefined && sig.s !== undefined) { r = BigInt(sig.r); s = BigInt(sig.s); }
      else if (sig.der) ({ r, s } = derToSignature(sig.der));
      else { const c = toBuffer(sig.compact); r = bytesToBigInt(c.subarray(0, 32)); s = bytesToBigInt(c.subarray(32, 64)); }
    } else {
      const b = toBuffer(sig);
      if (b.length === 64) { r = bytesToBigInt(b.subarray(0, 32)); s = bytesToBigInt(b.subarray(32, 64)); }
      else ({ r, s } = derToSignature(b));
    }
    if (r < 1n || r >= N || s < 1n || s >= N || (opts.strictLowS && s > HALF_N)) return false;
    const w = modInv(s, N);
    const R = multiplyG(mod(bytesToBigInt(h) * w, N)).add(multiplyPoint(pointFromBytes(pub), mod(r * w, N))).toAffine();
    return Boolean(R) && mod(R.x, N) === r;
  } catch { return false; }
}

function signSchnorr(msg32, privKey, auxRand = null) {
  const m = toBuffer(msg32);
  let d = assertPriv(privKey);
  const Ppt = multiplyG(d).toAffine();
  if ((Ppt.y & 1n) === 1n) d = N - d;
  const px = bigIntToBytes32(Ppt.x);
  const auxHash = taggedHash('BIP0340/aux', auxRand ? toBuffer(auxRand) : crypto.randomBytes(32));
  const dB = bigIntToBytes32(d);
  const t = Buffer.alloc(32);
  for (let i = 0; i < 32; i += 1) t[i] = dB[i] ^ auxHash[i];
  let k = mod(bytesToBigInt(taggedHash('BIP0340/nonce', t, px, m)), N);
  const R = multiplyG(k).toAffine();
  if ((R.y & 1n) === 1n) k = N - k;
  const rx = bigIntToBytes32(R.x);
  const e = mod(bytesToBigInt(taggedHash('BIP0340/challenge', rx, px, m)), N);
  return Buffer.concat([rx, bigIntToBytes32(mod(k + e * d, N))]);
}

function verifySchnorr(msg32, sig64, xOnlyPub32) {
  try {
    const [m, sig, px] = [toBuffer(msg32), toBuffer(sig64), toBuffer(xOnlyPub32)];
    if (m.length !== 32 || sig.length !== 64 || px.length !== 32) return false;
    const [r, s] = [bytesToBigInt(sig.subarray(0, 32)), bytesToBigInt(sig.subarray(32, 64))];
    if (r >= P || s >= N) return false;
    const e = mod(bytesToBigInt(taggedHash('BIP0340/challenge', sig.subarray(0, 32), px, m)), N);
    const R = multiplyG(s).add(multiplyPoint(liftX(bytesToBigInt(px)), e).negate()).toAffine();
    return Boolean(R) && (R.y & 1n) === 0n && R.x === r;
  } catch { return false; }
}

module.exports = {
  P, N, HALF_N, GX, GY, G_POINT, JacobianPoint, mod, modPow, modInv, bytesToBigInt, bigIntToBytes32,
  isOnCurve, isValidPrivateKey, isValidPublicKey, multiplyG, multiplyPoint, liftX, pointFromBytes, pointToBytes,
  getPublicKey, getXOnlyPublicKey, compressPublicKey, decompressPublicKey, tweakPrivateKey, tweakPublicKey,
  taprootTweakPublicKey, taprootTweakPrivateKey, signatureToDer, derToSignature, signEcdsa, verifyEcdsa, signSchnorr, verifySchnorr,
};
