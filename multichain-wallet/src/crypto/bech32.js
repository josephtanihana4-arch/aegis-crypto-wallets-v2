'use strict';

const CHARSET = 'qpzry9x8gf2tvdw0s3jn54khce6mua7l';
const CHARSET_MAP = (() => {
  const m = new Int8Array(128).fill(-1);
  for (let i = 0; i < CHARSET.length; i += 1) m[CHARSET.charCodeAt(i)] = i;
  return m;
})();
const GENERATOR = [0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3];
const ENCODING_CONSTANTS = Object.freeze({ bech32: 1, bech32m: 0x2bc830a3 });
const SUPPORTED_HRPS = new Set(['bc', 'tb', 'bcrt']);

function polymod(values) {
  let chk = 1;
  for (let i = 0; i < values.length; i += 1) {
    const top = chk >>> 25;
    chk = ((chk & 0x1ffffff) << 5) ^ values[i];
    for (let b = 0; b < 5; b += 1) if ((top >>> b) & 1) chk ^= GENERATOR[b];
  }
  return chk >>> 0;
}

function hrpExpand(hrp) {
  const out = new Array(hrp.length * 2 + 1);
  for (let i = 0; i < hrp.length; i += 1) {
    out[i] = hrp.charCodeAt(i) >>> 5;
    out[hrp.length + 1 + i] = hrp.charCodeAt(i) & 31;
  }
  out[hrp.length] = 0;
  return out;
}

function convertBits(data, fromBits, toBits, pad = true) {
  let acc = 0;
  let bits = 0;
  const maxv = (1 << toBits) - 1;
  const maxAcc = (1 << (fromBits + toBits - 1)) - 1;
  const out = [];
  for (let i = 0; i < data.length; i += 1) {
    const v = data[i];
    if (v < 0 || (v >>> fromBits) !== 0) throw new Error(`Invalid ${fromBits}-bit value ${v}`);
    acc = ((acc << fromBits) | v) & maxAcc;
    bits += fromBits;
    while (bits >= toBits) { bits -= toBits; out.push((acc >>> bits) & maxv); }
  }
  if (pad) { if (bits > 0) out.push((acc << (toBits - bits)) & maxv); }
  else if (bits >= fromBits || ((acc << (toBits - bits)) & maxv) !== 0) throw new Error('Invalid Bech32 padding bits');
  return out;
}

function encode(hrp, words, encoding = 'bech32', limit = 90) {
  const constant = ENCODING_CONSTANTS[encoding];
  if (constant === undefined) throw new Error(`Unsupported Bech32 spec: ${encoding}`);
  const lowered = String(hrp || '').toLowerCase();
  if (!lowered || lowered.length + 1 + words.length + 6 > limit) throw new Error('Invalid HRP or Bech32 length');
  const mod = polymod(hrpExpand(lowered).concat(words, [0, 0, 0, 0, 0, 0])) ^ constant;
  const chk = Array.from({ length: 6 }, (_, i) => (mod >>> (5 * (5 - i))) & 31);
  return `${lowered}1${words.concat(chk).map((w) => CHARSET[w]).join('')}`;
}

function decode(encoded, limit = 90) {
  const str = String(encoded || '').trim();
  if (str.length < 8 || str.length > limit) throw new Error('Bech32 string length out of bounds');
  let lower = false;
  let upper = false;
  for (let i = 0; i < str.length; i += 1) {
    const c = str.charCodeAt(i);
    if (c < 33 || c > 126) throw new Error('Invalid ASCII character in Bech32 string');
    if (c >= 97 && c <= 122) lower = true;
    if (c >= 65 && c <= 90) upper = true;
  }
  if (lower && upper) throw new Error('Mixed case strings forbidden by BIP-173/BIP-350');
  const lowered = str.toLowerCase();
  const sep = lowered.lastIndexOf('1');
  if (sep < 1 || sep + 7 > lowered.length) throw new Error('Invalid Bech32 separator position');
  const hrp = lowered.slice(0, sep);
  const data = [];
  for (let i = sep + 1; i < lowered.length; i += 1) {
    const c = lowered.charCodeAt(i);
    const v = c < 128 ? CHARSET_MAP[c] : -1;
    if (v === -1) throw new Error(`Invalid Bech32 character "${lowered[i]}"`);
    data.push(v);
  }
  const residue = polymod(hrpExpand(hrp).concat(data));
  const encoding = residue === ENCODING_CONSTANTS.bech32 ? 'bech32' : (residue === ENCODING_CONSTANTS.bech32m ? 'bech32m' : null);
  if (!encoding) throw new Error('Invalid Bech32/Bech32m checksum');
  return { hrp, words: data.slice(0, -6), encoding };
}

function encodeSegwitAddress(hrp, witnessVersion, witnessProgram) {
  const prog = Buffer.isBuffer(witnessProgram) ? witnessProgram : Buffer.from(witnessProgram);
  if (!Number.isInteger(witnessVersion) || witnessVersion < 0 || witnessVersion > 16) throw new Error('Invalid witness version');
  if (prog.length < 2 || prog.length > 40) throw new Error('Invalid witness program length');
  if (witnessVersion === 0 && prog.length !== 20 && prog.length !== 32) throw new Error('SegWit v0 requires 20 or 32 bytes');
  if (witnessVersion === 1 && prog.length !== 32) throw new Error('Taproot v1 requires 32 bytes');
  return encode(hrp, [witnessVersion].concat(convertBits(prog, 8, 5, true)), witnessVersion === 0 ? 'bech32' : 'bech32m', 90);
}

function decodeSegwitAddress(address, expectedHrp = null) {
  const { hrp, words, encoding } = decode(address, 90);
  if (expectedHrp !== null && hrp !== expectedHrp.toLowerCase()) throw new Error(`Unexpected HRP "${hrp}"`);
  if (expectedHrp === null && !SUPPORTED_HRPS.has(hrp)) throw new Error(`Unsupported HRP "${hrp}"`);
  const version = words[0];
  if (version === undefined || version > 16) throw new Error('Invalid witness version');
  if (version === 0 && encoding !== 'bech32') throw new Error('SegWit v0 requires BIP-173 Bech32 encoding');
  if (version > 0 && encoding !== 'bech32m') throw new Error('SegWit v1+ requires BIP-350 Bech32m encoding');
  const program = Buffer.from(convertBits(words.slice(1), 5, 8, false));
  if (program.length < 2 || program.length > 40) throw new Error('Invalid witness program length');
  if (version === 0 && program.length !== 20 && program.length !== 32) throw new Error('SegWit v0 program must be 20 or 32 bytes');
  if (version === 1 && program.length !== 32) throw new Error('Taproot v1 program must be 32 bytes');
  const type = version === 0 ? (program.length === 20 ? 'P2WPKH' : 'P2WSH') : (version === 1 ? 'P2TR' : `SEGWIT_V${version}`);
  return { hrp, version, program, encoding, type };
}

function isValidSegwitV0(addr, hrp = 'bc') { try { const d = decodeSegwitAddress(addr, hrp); return d.version === 0 && d.encoding === 'bech32'; } catch { return false; } }
function isValidTaproot(addr, hrp = 'bc') { try { const d = decodeSegwitAddress(addr, hrp); return d.version === 1 && d.encoding === 'bech32m' && d.program.length === 32; } catch { return false; } }
function inspectBech32Address(addr) {
  try {
    const d = decodeSegwitAddress(addr, null);
    return { valid: true, network: d.hrp === 'bc' ? 'mainnet' : (d.hrp === 'tb' ? 'testnet' : 'regtest'), hrp: d.hrp, version: d.version, encoding: d.encoding, type: d.type, programHex: d.program.toString('hex') };
  } catch (err) { return { valid: false, error: err.message }; }
}

module.exports = { CHARSET, ENCODING_CONSTANTS, polymod, hrpExpand, convertBits, encode, decode, encodeSegwitAddress, decodeSegwitAddress, isValidSegwitV0, isValidTaproot, inspectBech32Address };
