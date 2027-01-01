'use strict';

const crypto = require('crypto');

const BASE58_ALPHABET = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz';
const BASE58_MAP = (() => {
  const m = new Int16Array(128).fill(-1);
  for (let i = 0; i < BASE58_ALPHABET.length; i += 1) m[BASE58_ALPHABET.charCodeAt(i)] = i;
  return m;
})();

const RL = [
  0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 7, 4, 13, 1, 10, 6, 15, 3, 12, 0, 9, 5, 2, 14, 11, 8,
  3, 10, 14, 4, 9, 15, 8, 1, 2, 7, 0, 6, 13, 11, 5, 12, 1, 9, 11, 10, 0, 8, 12, 4, 13, 3, 7, 15, 14, 5, 6, 2,
  4, 0, 5, 9, 7, 12, 2, 10, 14, 1, 3, 8, 11, 6, 15, 13,
];
const RR = [
  5, 14, 7, 0, 9, 2, 11, 4, 13, 6, 15, 8, 1, 10, 3, 12, 6, 11, 3, 7, 0, 13, 5, 10, 14, 15, 8, 12, 4, 9, 1, 2,
  15, 5, 1, 3, 7, 14, 6, 9, 11, 8, 12, 2, 10, 0, 4, 13, 8, 6, 4, 1, 3, 11, 15, 0, 5, 12, 2, 13, 9, 7, 10, 14,
  12, 15, 10, 4, 1, 5, 8, 7, 6, 2, 13, 14, 0, 3, 9, 11,
];
const SL = [
  11, 14, 15, 12, 5, 8, 7, 9, 11, 13, 14, 15, 6, 7, 9, 8, 7, 6, 8, 13, 11, 9, 7, 15, 7, 12, 15, 9, 11, 7, 13, 12,
  11, 13, 6, 7, 14, 9, 13, 15, 14, 8, 13, 6, 5, 12, 7, 5, 11, 12, 14, 15, 14, 15, 9, 8, 9, 14, 5, 6, 8, 6, 5, 12,
  9, 15, 5, 11, 6, 8, 13, 12, 5, 12, 13, 14, 11, 8, 5, 6,
];
const SR = [
  8, 9, 9, 11, 13, 15, 15, 5, 7, 7, 8, 11, 14, 14, 12, 6, 9, 13, 15, 7, 12, 8, 9, 11, 7, 7, 12, 7, 6, 15, 13, 11,
  9, 7, 15, 11, 8, 6, 6, 14, 12, 13, 5, 14, 13, 13, 7, 5, 15, 5, 8, 11, 14, 14, 6, 14, 6, 9, 12, 9, 12, 5, 15, 8,
  8, 5, 12, 9, 12, 5, 14, 6, 8, 13, 6, 5, 15, 13, 11, 11,
];
const KECCAK_RC = [
  0x0000000000000001n, 0x0000000000008082n, 0x800000000000808an, 0x8000000080008000n,
  0x000000000000808bn, 0x0000000080000001n, 0x8000000080008081n, 0x8000000000008009n,
  0x000000000000008an, 0x0000000000000088n, 0x0000000080008009n, 0x000000008000000an,
  0x000000008000808bn, 0x800000000000008bn, 0x8000000000008089n, 0x8000000000008003n,
  0x8000000000008002n, 0x8000000000000080n, 0x000000000000800an, 0x800000008000000an,
  0x8000000080008081n, 0x8000000000008080n, 0x0000000080000001n, 0x8000000080008008n,
];
const KECCAK_ROTC = [1, 3, 6, 10, 15, 21, 28, 36, 45, 55, 2, 14, 27, 41, 56, 8, 25, 43, 62, 18, 39, 61, 20, 44];
const KECCAK_PILN = [10, 7, 11, 17, 18, 3, 5, 16, 8, 21, 24, 4, 15, 23, 19, 13, 12, 2, 20, 14, 22, 9, 6, 1];
const MASK_64 = 0xffffffffffffffffn;
const CRC32_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let i = 0; i < 256; i += 1) {
    let c = i;
    for (let k = 0; k < 8; k += 1) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    t[i] = c >>> 0;
  }
  return t;
})();
const TAGGED_HASH_CACHE = new Map();

function toBuffer(input, encoding = 'utf8') {
  if (Buffer.isBuffer(input)) return input;
  if (input instanceof Uint8Array) return Buffer.from(input.buffer, input.byteOffset, input.byteLength);
  if (typeof input === 'string') return Buffer.from(input, encoding);
  throw new TypeError('Expected Buffer, Uint8Array, or string');
}

const rotl32 = (v, s) => ((v << s) | (v >>> (32 - s))) >>> 0;
const rotl64 = (v, s) => ((v << BigInt(s)) | (v >> (64n - BigInt(s)))) & MASK_64;
const rmdF = (j, x, y, z) => (j < 16 ? (x ^ y ^ z) : j < 32 ? ((x & y) | (~x & z)) : j < 48 ? ((x | ~y) ^ z) : j < 64 ? ((x & z) | (y & ~z)) : (x ^ (y | ~z))) >>> 0;
const KL = [0x00000000, 0x5a827999, 0x6ed9eba1, 0x8f1bbcdc, 0xa953fd4e];
const KR = [0x50a28be6, 0x5c4dd124, 0x6d703ef3, 0x7a6d76e9, 0x00000000];

function ripemd160(input) {
  const msg = toBuffer(input);
  const padZero = (55 - (msg.length % 64) + 64) % 64;
  const padded = Buffer.alloc(msg.length + 1 + padZero + 8);
  msg.copy(padded, 0);
  padded[msg.length] = 0x80;
  padded.writeBigUInt64LE(BigInt(msg.length) * 8n, padded.length - 8);

  let [h0, h1, h2, h3, h4] = [0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476, 0xc3d2e1f0];
  const w = new Uint32Array(16);
  for (let off = 0; off < padded.length; off += 64) {
    for (let i = 0; i < 16; i += 1) w[i] = padded.readUInt32LE(off + i * 4);
    let [al, bl, cl, dl, el, ar, br, cr, dr, er] = [h0, h1, h2, h3, h4, h0, h1, h2, h3, h4];
    for (let j = 0; j < 80; j += 1) {
      const kIdx = j >> 4;
      const tl = (rotl32((al + rmdF(j, bl, cl, dl) + w[RL[j]] + KL[kIdx]) >>> 0, SL[j]) + el) >>> 0;
      [al, el, dl, cl, bl] = [el, dl, rotl32(cl, 10), bl, tl];
      const tr = (rotl32((ar + rmdF(79 - j, br, cr, dr) + w[RR[j]] + KR[kIdx]) >>> 0, SR[j]) + er) >>> 0;
      [ar, er, dr, cr, br] = [er, dr, rotl32(cr, 10), br, tr];
    }
    const t = (h1 + cl + dr) >>> 0;
    [h1, h2, h3, h4, h0] = [(h2 + dl + er) >>> 0, (h3 + el + ar) >>> 0, (h4 + al + br) >>> 0, (h0 + bl + cr) >>> 0, t];
  }
  const out = Buffer.alloc(20);
  [h0, h1, h2, h3, h4].forEach((v, i) => out.writeUInt32LE(v, i * 4));
  return out;
}

function keccak256(input) {
  const msg = toBuffer(input);
  const rate = 136;
  const st = new Array(25).fill(0n);
  const bc = new Array(5);
  const padded = Buffer.alloc((Math.floor(msg.length / rate) + 1) * rate);
  msg.copy(padded, 0);
  padded[msg.length] ^= 0x01;
  padded[padded.length - 1] ^= 0x80;

  for (let off = 0; off < padded.length; off += rate) {
    for (let i = 0; i < 17; i += 1) st[i] ^= padded.readBigUInt64LE(off + i * 8);
    for (let r = 0; r < 24; r += 1) {
      for (let i = 0; i < 5; i += 1) bc[i] = st[i] ^ st[i + 5] ^ st[i + 10] ^ st[i + 15] ^ st[i + 20];
      for (let i = 0; i < 5; i += 1) {
        const t = bc[(i + 4) % 5] ^ rotl64(bc[(i + 1) % 5], 1);
        for (let j = 0; j < 25; j += 5) st[j + i] ^= t;
      }
      let cur = st[1];
      for (let i = 0; i < 24; i += 1) { const j = KECCAK_PILN[i]; bc[0] = st[j]; st[j] = rotl64(cur, KECCAK_ROTC[i]); cur = bc[0]; }
      for (let j = 0; j < 25; j += 5) {
        for (let i = 0; i < 5; i += 1) bc[i] = st[j + i];
        for (let i = 0; i < 5; i += 1) st[j + i] ^= (~bc[(i + 1) % 5]) & bc[(i + 2) % 5] & MASK_64;
      }
      st[0] ^= KECCAK_RC[r];
    }
  }
  const out = Buffer.alloc(32);
  for (let i = 0; i < 4; i += 1) out.writeBigUInt64LE(st[i], i * 8);
  return out;
}

const sha256 = (x) => crypto.createHash('sha256').update(toBuffer(x)).digest();
const sha512 = (x) => crypto.createHash('sha512').update(toBuffer(x)).digest();
const doubleSha256 = (x) => sha256(sha256(x));
const hash160 = (x) => ripemd160(sha256(x));
const hmacSha256 = (k, d) => crypto.createHmac('sha256', toBuffer(k)).update(toBuffer(d)).digest();
const hmacSha512 = (k, d) => crypto.createHmac('sha512', toBuffer(k)).update(toBuffer(d)).digest();
const pbkdf2Sha512Sync = (p, s, iter = 2048, len = 64) => crypto.pbkdf2Sync(toBuffer(p), toBuffer(s), iter, len, 'sha512');
const pbkdf2Sha512 = (p, s, iter = 2048, len = 64) => new Promise((res, rej) => crypto.pbkdf2(toBuffer(p), toBuffer(s), iter, len, 'sha512', (e, dk) => (e ? rej(e) : res(dk))));
const pbkdf2Sha256Sync = (p, s, iter = 262144, len = 32) => crypto.pbkdf2Sync(toBuffer(p), toBuffer(s), iter, len, 'sha256');

function taggedHash(tag, ...chunks) {
  let th = TAGGED_HASH_CACHE.get(tag);
  if (!th) { th = sha256(Buffer.from(tag, 'utf8')); TAGGED_HASH_CACHE.set(tag, th); }
  const h = crypto.createHash('sha256').update(th).update(th);
  for (const c of chunks) h.update(toBuffer(c));
  return h.digest();
}

function crc32(input) {
  const buf = toBuffer(input);
  let crc = 0xffffffff;
  for (let i = 0; i < buf.length; i += 1) crc = CRC32_TABLE[(crc ^ buf[i]) & 0xff] ^ (crc >>> 8);
  return (crc ^ 0xffffffff) >>> 0;
}
const crc32Hex = (input) => crc32(input).toString(16).padStart(8, '0');

function base58Encode(input) {
  const bytes = toBuffer(input);
  if (!bytes.length) return '';
  let zeros = 0;
  while (zeros < bytes.length && bytes[zeros] === 0) zeros += 1;
  const size = Math.ceil((bytes.length - zeros) * 138 / 100) + 1;
  const digits = new Uint8Array(size);
  let len = 0;
  for (let i = zeros; i < bytes.length; i += 1) {
    let carry = bytes[i];
    let j = 0;
    for (let k = size - 1; (carry !== 0 || j < len) && k >= 0; k -= 1, j += 1) {
      carry += 256 * digits[k];
      digits[k] = carry % 58;
      carry = Math.floor(carry / 58);
    }
    len = j;
  }
  let start = size - len;
  while (start < size && digits[start] === 0) start += 1;
  let out = '1'.repeat(zeros);
  for (let i = start; i < size; i += 1) out += BASE58_ALPHABET[digits[i]];
  return out;
}

function base58Decode(encoded) {
  const str = String(encoded || '').trim();
  if (!str) return Buffer.alloc(0);
  let ones = 0;
  while (ones < str.length && str[ones] === '1') ones += 1;
  const size = Math.ceil((str.length - ones) * 733 / 1000) + 1;
  const bytes = new Uint8Array(size);
  let len = 0;
  for (let i = ones; i < str.length; i += 1) {
    const code = str.charCodeAt(i);
    const val = code < 128 ? BASE58_MAP[code] : -1;
    if (val === -1) throw new Error(`Invalid Base58 char "${str[i]}"`);
    let carry = val;
    let j = 0;
    for (let k = size - 1; (carry !== 0 || j < len) && k >= 0; k -= 1, j += 1) {
      carry += 58 * bytes[k];
      bytes[k] = carry & 0xff;
      carry >>>= 8;
    }
    len = j;
  }
  let start = size - len;
  while (start < size && bytes[start] === 0) start += 1;
  const out = Buffer.alloc(ones + (size - start));
  for (let i = start, p = ones; i < size; i += 1, p += 1) out[p] = bytes[i];
  return out;
}

function base58CheckEncode(payload) {
  const b = toBuffer(payload);
  return base58Encode(Buffer.concat([b, doubleSha256(b).subarray(0, 4)]));
}

function base58CheckDecode(encoded) {
  const dec = base58Decode(encoded);
  if (dec.length < 5) throw new Error('Base58Check payload too short');
  const payload = dec.subarray(0, -4);
  if (!crypto.timingSafeEqual(dec.subarray(-4), doubleSha256(payload).subarray(0, 4))) {
    throw new Error('Invalid Base58Check checksum');
  }
  return Buffer.from(payload);
}

function constantTimeEqual(a, b) {
  const ba = toBuffer(a);
  const bb = toBuffer(b);
  return ba.length === bb.length && crypto.timingSafeEqual(ba, bb);
}

function hexToBuffer(hex) {
  const clean = String(hex || '').trim().replace(/^0x/i, '');
  if (clean.length % 2 !== 0 || !/^[0-9a-fA-F]*$/.test(clean)) throw new Error('Invalid hex string');
  return Buffer.from(clean, 'hex');
}

const bufferToHex = (b) => toBuffer(b).toString('hex');
const base64UrlEncode = (x) => toBuffer(x).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
function base64UrlDecode(str) {
  const norm = String(str || '').trim().replace(/-/g, '+').replace(/_/g, '/');
  const pad = norm.length % 4;
  if (pad === 1) throw new Error('Invalid Base64URL length');
  return Buffer.from(pad === 0 ? norm : norm + '='.repeat(4 - pad), 'base64');
}

module.exports = {
  BASE58_ALPHABET, toBuffer, ripemd160, keccak256, sha256, sha512, doubleSha256, hash160,
  hmacSha256, hmacSha512, pbkdf2Sha512Sync, pbkdf2Sha512, pbkdf2Sha256Sync, taggedHash,
  crc32, crc32Hex, base58Encode, base58Decode, base58CheckEncode, base58CheckDecode,
  constantTimeEqual, hexToBuffer, bufferToHex, base64UrlEncode, base64UrlDecode,
};
