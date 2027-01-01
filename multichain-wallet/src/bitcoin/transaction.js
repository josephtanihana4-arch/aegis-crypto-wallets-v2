'use strict';

const { doubleSha256, hash160, hexToBuffer, toBuffer } = require('../crypto/hash');
const { getPublicKey, signEcdsa, verifyEcdsa } = require('../crypto/secp256k1');
const { DUST_LIMITS_SATS, addressToScriptPubKey, buildP2PKHScript, classifyScriptPubKey, scriptPubKeyToAddress } = require('./address');

const SIGHASH_ALL = 0x01;
const SIGHASH_NONE = 0x02;
const SIGHASH_SINGLE = 0x03;
const SIGHASH_ANYONECANPAY = 0x80;
const DEFAULT_RBF_SEQUENCE = 0xfffffffd;
const FINAL_SEQUENCE = 0xffffffff;
const INPUT_VBYTES = Object.freeze({ P2WPKH: 68, P2TR: 57.5, P2SH: 91, P2PKH: 148, P2WSH: 104.5 });
const OUTPUT_VBYTES = Object.freeze({ P2WPKH: 31, P2TR: 43, P2SH: 32, P2PKH: 34, P2WSH: 43, OP_RETURN: 40 });

function encodeVarInt(v) {
  const n = typeof v === 'bigint' ? v : BigInt(v);
  if (n < 0n || n > 0xffffffffffffffffn) throw new RangeError('VarInt out of range');
  if (n < 0xfdn) return Buffer.from([Number(n)]);
  if (n <= 0xffffn) { const b = Buffer.alloc(3); b[0] = 0xfd; b.writeUInt16LE(Number(n), 1); return b; }
  if (n <= 0xffffffffn) { const b = Buffer.alloc(5); b[0] = 0xfe; b.writeUInt32LE(Number(n), 1); return b; }
  const b = Buffer.alloc(9);
  b[0] = 0xff;
  b.writeBigUInt64LE(n, 1);
  return b;
}

function decodeVarInt(buf, off = 0) {
  if (off >= buf.length) throw new RangeError('EOF reading VarInt');
  const f = buf[off];
  if (f < 0xfd) return { value: f, bytesRead: 1 };
  if (f === 0xfd) { const v = buf.readUInt16LE(off + 1); if (v < 0xfd) throw new Error('Non-canonical VarInt'); return { value: v, bytesRead: 3 }; }
  if (f === 0xfe) { const v = buf.readUInt32LE(off + 1); if (v <= 0xffff) throw new Error('Non-canonical VarInt'); return { value: v, bytesRead: 5 }; }
  const big = buf.readBigUInt64LE(off + 1);
  if (big <= 0xffffffffn || big > BigInt(Number.MAX_SAFE_INTEGER)) throw new RangeError('Invalid 8B VarInt');
  return { value: Number(big), bytesRead: 9 };
}

const varIntSize = (v) => { const n = BigInt(v); return n < 0xfdn ? 1 : (n <= 0xffffn ? 3 : (n <= 0xffffffffn ? 5 : 9)); };
const uint32LE = (n) => { const b = Buffer.alloc(4); b.writeUInt32LE(n >>> 0, 0); return b; };
const int32LE = (n) => { const b = Buffer.alloc(4); b.writeInt32LE(n | 0, 0); return b; };
const uint64LE = (v) => { const b = Buffer.alloc(8); b.writeBigUInt64LE(BigInt(v), 0); return b; };
const txidToInternalBytes = (hex) => { const b = hexToBuffer(hex); if (b.length !== 32) throw new Error('Invalid txid'); return Buffer.from(b).reverse(); };
const internalBytesToTxid = (b32) => Buffer.from(toBuffer(b32)).reverse().toString('hex');

function estimateVBytes(inTypes, outTypes) {
  let vb = inTypes.some((t) => t !== 'P2PKH') ? 10.5 : 10;
  for (const t of inTypes) vb += INPUT_VBYTES[t] || 68;
  for (const t of outTypes) vb += OUTPUT_VBYTES[t] || 31;
  return Math.ceil(vb);
}

function estimateFeeSats(inTypes, outTypes, rate) {
  if (!(rate > 0)) throw new Error('Invalid fee rate');
  const vbytes = estimateVBytes(inTypes, outTypes);
  return { vbytes, feeSats: Math.ceil(vbytes * rate) };
}

function selectUtxos({ utxos, targets, feeRateSatPerVb, changeType = 'P2WPKH', strategy = 'branch-and-bound', maxIterations = 25000 }) {
  if (!Array.isArray(utxos) || !utxos.length || !Array.isArray(targets) || !targets.length || !(feeRateSatPerVb > 0)) {
    throw new Error('Invalid coin selection arguments');
  }
  let targetTotal = 0n;
  const outTypes = targets.map((t) => {
    const val = BigInt(t.value);
    const type = t.type || (t.address ? addressToScriptPubKey(t.address).type : 'P2WPKH');
    const dust = BigInt(DUST_LIMITS_SATS[type] || 294);
    if (type !== 'OP_RETURN' && val < dust) throw new Error(`Target below ${type} dust (${dust} sats)`);
    targetTotal += val;
    return type;
  });

  const norm = utxos.map((u) => {
    const value = BigInt(u.value);
    const type = u.type || 'P2WPKH';
    return { ...u, value, type, effectiveValue: value - BigInt(Math.ceil((INPUT_VBYTES[type] || 68) * feeRateSatPerVb)) };
  });
  const chgDust = BigInt(DUST_LIMITS_SATS[changeType] || 294);
  const costOfChange = chgDust + BigInt(Math.ceil((OUTPUT_VBYTES[changeType] || 31) * feeRateSatPerVb));
  const baseFee = BigInt(Math.ceil(estimateVBytes([], outTypes) * feeRateSatPerVb));

  if (strategy === 'branch-and-bound') {
    const pos = norm.filter((u) => u.effectiveValue > 0n).sort((a, b) => (b.effectiveValue > a.effectiveValue ? 1 : -1));
    const goal = targetTotal + baseFee;
    const suf = new Array(pos.length + 1).fill(0n);
    for (let i = pos.length - 1; i >= 0; i -= 1) suf[i] = suf[i + 1] + pos[i].effectiveValue;
    let best = null;
    let bestEx = null;
    let it = 0;
    const cur = [];
    const dfs = (i, acc) => {
      if (++it > maxIterations) return;
      if (acc >= goal) { const ex = acc - goal; if (ex <= costOfChange && (bestEx === null || ex < bestEx)) { bestEx = ex; best = cur.slice(); } return; }
      if (i >= pos.length || acc + suf[i] < goal) return;
      cur.push(pos[i]); dfs(i + 1, acc + pos[i].effectiveValue); cur.pop(); dfs(i + 1, acc);
    };
    if (suf[0] >= goal) dfs(0, 0n);
    if (best) {
      const inputTotal = best.reduce((s, u) => s + u.value, 0n);
      const vbytes = estimateVBytes(best.map((u) => u.type), outTypes);
      const fee = inputTotal - targetTotal;
      return { strategyUsed: 'branch-and-bound', selectedUtxos: best, inputTotal, outputTotal: targetTotal, changeAmount: 0n, fee, vbytes, effectiveFeeRate: Number(fee) / vbytes };
    }
  }

  const ordered = norm.slice().sort((a, b) => (strategy === 'smallest-first' ? (a.value < b.value ? -1 : 1) : (b.value > a.value ? 1 : -1)));
  const selected = [];
  let inputTotal = 0n;
  for (const u of ordered) {
    selected.push(u);
    inputTotal += u.value;
    const inTypes = selected.map((x) => x.type);
    const vbC = estimateVBytes(inTypes, outTypes.concat([changeType]));
    const feeC = BigInt(Math.ceil(vbC * feeRateSatPerVb));
    if (inputTotal >= targetTotal + feeC + chgDust) {
      return { strategyUsed: strategy === 'smallest-first' ? 'smallest-first' : 'largest-first', selectedUtxos: selected, inputTotal, outputTotal: targetTotal, changeAmount: inputTotal - targetTotal - feeC, fee: feeC, vbytes: vbC, effectiveFeeRate: Number(feeC) / vbC };
    }
    const vb0 = estimateVBytes(inTypes, outTypes);
    const fee0 = BigInt(Math.ceil(vb0 * feeRateSatPerVb));
    if (inputTotal >= targetTotal + fee0 && inputTotal - targetTotal - fee0 < costOfChange) {
      const fee = inputTotal - targetTotal;
      return { strategyUsed: strategy === 'smallest-first' ? 'smallest-first' : 'largest-first', selectedUtxos: selected, inputTotal, outputTotal: targetTotal, changeAmount: 0n, fee, vbytes: vb0, effectiveFeeRate: Number(fee) / vb0 };
    }
  }
  throw new Error(`Insufficient funds (${inputTotal} sats)`);
}

function computeBip143Sighash(tx, idx, scriptCode, valueSats, hashType = SIGHASH_ALL) {
  const base = hashType & 0x1f;
  const acp = (hashType & SIGHASH_ANYONECANPAY) !== 0;
  const zero = Buffer.alloc(32, 0);
  const hPrev = acp ? zero : doubleSha256(Buffer.concat(tx.inputs.flatMap((i) => [txidToInternalBytes(i.txid), uint32LE(i.vout)])));
  const hSeq = (acp || base === SIGHASH_SINGLE || base === SIGHASH_NONE) ? zero : doubleSha256(Buffer.concat(tx.inputs.map((i) => uint32LE(i.sequence))));
  const serOut = (o) => Buffer.concat([uint64LE(o.value), encodeVarInt(o.scriptPubKey.length), o.scriptPubKey]);
  const hOut = (base !== SIGHASH_SINGLE && base !== SIGHASH_NONE) ? doubleSha256(Buffer.concat(tx.outputs.map(serOut))) : (base === SIGHASH_SINGLE && idx < tx.outputs.length ? doubleSha256(serOut(tx.outputs[idx])) : zero);
  const inp = tx.inputs[idx];
  const sc = toBuffer(scriptCode);
  return doubleSha256(Buffer.concat([int32LE(tx.version), hPrev, hSeq, txidToInternalBytes(inp.txid), uint32LE(inp.vout), encodeVarInt(sc.length), sc, uint64LE(valueSats), uint32LE(inp.sequence), hOut, uint32LE(tx.locktime), uint32LE(hashType)]));
}

class BitcoinTransaction {
  constructor({ version = 2, locktime = 0, inputs = [], outputs = [] } = {}) {
    this.version = version;
    this.locktime = locktime >>> 0;
    this.inputs = [];
    this.outputs = [];
    inputs.forEach((i) => this.addInput(i));
    outputs.forEach((o) => this.addOutput(o));
  }

  addInput({ txid, vout, sequence = DEFAULT_RBF_SEQUENCE, scriptSig = Buffer.alloc(0), witness = [] }) {
    if (!/^[0-9a-fA-F]{64}$/.test(String(txid || '').trim()) || !Number.isInteger(vout) || vout < 0) throw new Error('Invalid tx input');
    this.inputs.push({ txid: txid.trim().toLowerCase(), vout, sequence: sequence >>> 0, scriptSig: Buffer.from(toBuffer(scriptSig)), witness: witness.map((w) => Buffer.from(toBuffer(w))) });
    return this;
  }

  addOutput({ address = null, scriptPubKey = null, value }) {
    const val = BigInt(value);
    if (val < 0n) throw new RangeError('Negative output value');
    this.outputs.push({ value: val, scriptPubKey: scriptPubKey ? Buffer.from(toBuffer(scriptPubKey)) : addressToScriptPubKey(address).scriptPubKey });
    return this;
  }

  hasWitness() { return this.inputs.some((i) => i.witness.length > 0); }
  sighashP2WPKH(idx, pubKey, valueSats, hashType = SIGHASH_ALL) { return computeBip143Sighash(this, idx, buildP2PKHScript(hash160(toBuffer(pubKey))), valueSats, hashType); }

  signP2WPKHInput(idx, privKey, valueSats, hashType = SIGHASH_ALL) {
    const pubKey = getPublicKey(privKey, true);
    const sighash = this.sighashP2WPKH(idx, pubKey, valueSats, hashType);
    const sig = Buffer.concat([signEcdsa(sighash, privKey, { lowS: true }).der, Buffer.from([hashType & 0xff])]);
    this.inputs[idx].scriptSig = Buffer.alloc(0);
    this.inputs[idx].witness = [sig, pubKey];
    return { sighash, signature: sig, publicKey: pubKey };
  }

  verifyP2WPKHInput(idx, valueSats, expectedSpk = null) {
    const inp = this.inputs[idx];
    if (!inp || inp.witness.length !== 2) return false;
    const [sigWithType, pubKey] = inp.witness;
    if (sigWithType.length < 9 || pubKey.length !== 33) return false;
    if (expectedSpk && !toBuffer(expectedSpk).equals(Buffer.concat([Buffer.from([0x00, 0x14]), hash160(pubKey)]))) return false;
    return verifyEcdsa(this.sighashP2WPKH(idx, pubKey, valueSats, sigWithType[sigWithType.length - 1]), sigWithType.subarray(0, -1), pubKey, { strictLowS: true });
  }

  serialize(includeWitness = true) {
    const segwit = includeWitness && this.hasWitness();
    const parts = [int32LE(this.version), ...(segwit ? [Buffer.from([0x00, 0x01])] : []), encodeVarInt(this.inputs.length)];
    for (const i of this.inputs) parts.push(txidToInternalBytes(i.txid), uint32LE(i.vout), encodeVarInt(i.scriptSig.length), i.scriptSig, uint32LE(i.sequence));
    parts.push(encodeVarInt(this.outputs.length));
    for (const o of this.outputs) parts.push(uint64LE(o.value), encodeVarInt(o.scriptPubKey.length), o.scriptPubKey);
    if (segwit) {
      for (const i of this.inputs) {
        parts.push(encodeVarInt(i.witness.length));
        for (const w of i.witness) parts.push(encodeVarInt(w.length), w);
      }
    }
    parts.push(uint32LE(this.locktime));
    return Buffer.concat(parts);
  }

  toHex(w = true) { return this.serialize(w).toString('hex'); }
  txid() { return internalBytesToTxid(doubleSha256(this.serialize(false))); }
  wtxid() { return internalBytesToTxid(doubleSha256(this.serialize(true))); }
  weight() { return this.serialize(false).length * 3 + this.serialize(true).length; }
  vsize() { return Math.ceil(this.weight() / 4); }
  cloneUnsigned() { return new BitcoinTransaction({ version: this.version, locktime: this.locktime, inputs: this.inputs.map((i) => ({ txid: i.txid, vout: i.vout, sequence: i.sequence })), outputs: this.outputs.map((o) => ({ value: o.value, scriptPubKey: o.scriptPubKey })) }); }
  inspect(net = 'mainnet') { return { version: this.version, locktime: this.locktime, txid: this.txid(), wtxid: this.wtxid(), segwit: this.hasWitness(), weight: this.weight(), vsize: this.vsize(), outputs: this.outputs.map((o, i) => ({ index: i, valueSats: o.value.toString(), type: classifyScriptPubKey(o.scriptPubKey), address: scriptPubKeyToAddress(o.scriptPubKey, net) })) }; }

  static fromBuffer(buffer) {
    const buf = toBuffer(buffer);
    let pos = 0;
    const version = buf.readInt32LE(pos);
    pos += 4;
    const segwit = buf[pos] === 0x00 && buf[pos + 1] === 0x01;
    if (segwit) pos += 2;
    const inCnt = decodeVarInt(buf, pos);
    pos += inCnt.bytesRead;
    const inputs = [];
    for (let i = 0; i < inCnt.value; i += 1) {
      const txid = internalBytesToTxid(buf.subarray(pos, pos + 32));
      pos += 32;
      const vout = buf.readUInt32LE(pos);
      pos += 4;
      const sl = decodeVarInt(buf, pos);
      pos += sl.bytesRead;
      const scriptSig = Buffer.from(buf.subarray(pos, pos + sl.value));
      pos += sl.value;
      const sequence = buf.readUInt32LE(pos);
      pos += 4;
      inputs.push({ txid, vout, scriptSig, sequence, witness: [] });
    }
    const outCnt = decodeVarInt(buf, pos);
    pos += outCnt.bytesRead;
    const outputs = [];
    for (let i = 0; i < outCnt.value; i += 1) {
      const value = buf.readBigUInt64LE(pos);
      pos += 8;
      const sl = decodeVarInt(buf, pos);
      pos += sl.bytesRead;
      const scriptPubKey = Buffer.from(buf.subarray(pos, pos + sl.value));
      pos += sl.value;
      outputs.push({ value, scriptPubKey });
    }
    if (segwit) {
      for (const inp of inputs) {
        const cnt = decodeVarInt(buf, pos);
        pos += cnt.bytesRead;
        for (let j = 0; j < cnt.value; j += 1) {
          const l = decodeVarInt(buf, pos);
          pos += l.bytesRead;
          inp.witness.push(Buffer.from(buf.subarray(pos, pos + l.value)));
          pos += l.value;
        }
      }
    }
    if (pos + 4 !== buf.length) throw new Error('Malformed Bitcoin tx length');
    return new BitcoinTransaction({ version, locktime: buf.readUInt32LE(pos), inputs, outputs });
  }

  static fromHex(hex) { return BitcoinTransaction.fromBuffer(hexToBuffer(hex)); }
}

module.exports = {
  SIGHASH_ALL, SIGHASH_NONE, SIGHASH_SINGLE, SIGHASH_ANYONECANPAY, DEFAULT_RBF_SEQUENCE, FINAL_SEQUENCE,
  INPUT_VBYTES, OUTPUT_VBYTES, encodeVarInt, decodeVarInt, varIntSize, uint32LE, int32LE, uint64LE,
  txidToInternalBytes, internalBytesToTxid, estimateVBytes, estimateFeeSats, selectUtxos, computeBip143Sighash, BitcoinTransaction,
};
