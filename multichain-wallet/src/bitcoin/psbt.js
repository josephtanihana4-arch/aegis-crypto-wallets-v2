'use strict';

const { hash160, hexToBuffer, toBuffer } = require('../crypto/hash');
const { getPublicKey, signEcdsa, verifyEcdsa } = require('../crypto/secp256k1');
const { parseDerivationPath } = require('../crypto/bip32');
const { buildP2PKHScript, buildP2WPKHScript, classifyScriptPubKey, scriptPubKeyToAddress } = require('./address');
const { SIGHASH_ALL, BitcoinTransaction, computeBip143Sighash, encodeVarInt, decodeVarInt, uint32LE, uint64LE } = require('./transaction');

const PSBT_MAGIC = Buffer.from([0x70, 0x73, 0x62, 0x74, 0xff]);
const GLOBAL_TYPES = Object.freeze({ UNSIGNED_TX: 0x00, XPUB: 0x01, VERSION: 0xfb });
const INPUT_TYPES = Object.freeze({ NON_WITNESS_UTXO: 0x00, WITNESS_UTXO: 0x01, PARTIAL_SIG: 0x02, SIGHASH_TYPE: 0x03, REDEEM_SCRIPT: 0x04, WITNESS_SCRIPT: 0x05, BIP32_DERIVATION: 0x06, FINAL_SCRIPTSIG: 0x07, FINAL_SCRIPTWITNESS: 0x08, TAP_KEY_SIG: 0x13, TAP_INTERNAL_KEY: 0x17 });
const OUTPUT_TYPES = Object.freeze({ REDEEM_SCRIPT: 0x00, WITNESS_SCRIPT: 0x01, BIP32_DERIVATION: 0x02, TAP_INTERNAL_KEY: 0x05 });

const INPUT_BUF_FIELDS = [[INPUT_TYPES.NON_WITNESS_UTXO, 'nonWitnessUtxo'], [INPUT_TYPES.REDEEM_SCRIPT, 'redeemScript'], [INPUT_TYPES.WITNESS_SCRIPT, 'witnessScript'], [INPUT_TYPES.FINAL_SCRIPTSIG, 'finalScriptSig'], [INPUT_TYPES.TAP_KEY_SIG, 'tapKeySig'], [INPUT_TYPES.TAP_INTERNAL_KEY, 'tapInternalKey']];
const OUTPUT_BUF_FIELDS = [[OUTPUT_TYPES.REDEEM_SCRIPT, 'redeemScript'], [OUTPUT_TYPES.WITNESS_SCRIPT, 'witnessScript'], [OUTPUT_TYPES.TAP_INTERNAL_KEY, 'tapInternalKey']];

const kv = (t, kd, v) => {
  const k = Buffer.concat([encodeVarInt(t), kd ? toBuffer(kd) : Buffer.alloc(0)]);
  const val = toBuffer(v);
  return Buffer.concat([encodeVarInt(k.length), k, encodeVarInt(val.length), val]);
};
const encodeMap = (entries) => Buffer.concat([...entries.map((e) => kv(e.keyType, e.keyData, e.value)), Buffer.from([0x00])]);

function decodeMap(buf, start) {
  let pos = start;
  const entries = [];
  const seen = new Set();
  while (pos < buf.length) {
    const kl = decodeVarInt(buf, pos);
    pos += kl.bytesRead;
    if (kl.value === 0) return { entries, nextOffset: pos };
    const rawKey = buf.subarray(pos, pos + kl.value);
    pos += kl.value;
    const hex = rawKey.toString('hex');
    if (seen.has(hex)) throw new Error(`Duplicate PSBT key 0x${hex}`);
    seen.add(hex);
    const kt = decodeVarInt(rawKey, 0);
    const vl = decodeVarInt(buf, pos);
    pos += vl.bytesRead;
    entries.push({ keyType: kt.value, keyData: Buffer.from(rawKey.subarray(kt.bytesRead)), value: Buffer.from(buf.subarray(pos, pos + vl.value)) });
    pos += vl.value;
  }
  throw new Error('Unterminated PSBT map');
}

const encWitnessUtxo = ({ value, scriptPubKey }) => { const s = toBuffer(scriptPubKey); return Buffer.concat([uint64LE(value), encodeVarInt(s.length), s]); };
function decWitnessUtxo(buf) {
  const value = buf.readBigUInt64LE(0);
  const l = decodeVarInt(buf, 8);
  const s = 8 + l.bytesRead;
  if (s + l.value !== buf.length) throw new Error('Malformed WITNESS_UTXO');
  return { value, scriptPubKey: Buffer.from(buf.subarray(s, s + l.value)) };
}

const encBip32 = (fpHex, path) => Buffer.concat([hexToBuffer(fpHex), ...parseDerivationPath(path).map((s) => uint32LE(s.index))]);
function decBip32(buf) {
  if (buf.length < 4 || (buf.length - 4) % 4) throw new Error('Malformed BIP32_DERIVATION');
  const segs = ['m'];
  for (let p = 4; p < buf.length; p += 4) { const i = buf.readUInt32LE(p); segs.push(i >= 0x80000000 ? `${(i - 0x80000000) >>> 0}'` : String(i)); }
  return { masterFingerprint: buf.subarray(0, 4).toString('hex'), path: segs.join('/') };
}

const encWitness = (stack) => Buffer.concat([encodeVarInt(stack.length), ...stack.flatMap((i) => { const b = toBuffer(i); return [encodeVarInt(b.length), b]; })]);
function decWitness(buf) {
  let pos = 0;
  const cnt = decodeVarInt(buf, pos);
  pos += cnt.bytesRead;
  const stack = [];
  for (let i = 0; i < cnt.value; i += 1) { const l = decodeVarInt(buf, pos); pos += l.bytesRead; stack.push(Buffer.from(buf.subarray(pos, pos + l.value))); pos += l.value; }
  if (pos !== buf.length) throw new Error('Trailing witness bytes');
  return stack;
}

const emptyInput = () => ({ nonWitnessUtxo: null, witnessUtxo: null, partialSigs: new Map(), sighashType: null, redeemScript: null, witnessScript: null, bip32Derivation: new Map(), finalScriptSig: null, finalScriptWitness: null, tapKeySig: null, tapInternalKey: null, unknown: [] });
const emptyOutput = () => ({ redeemScript: null, witnessScript: null, bip32Derivation: new Map(), tapInternalKey: null, unknown: [] });
const mergeMap = (dst, src, clone) => { for (const [k, v] of src.entries()) if (!dst.has(k)) dst.set(k, clone(v)); };

function applyFields(dst, data) {
  for (const f of ['nonWitnessUtxo', 'redeemScript', 'witnessScript', 'tapInternalKey']) if (data[f] !== undefined && f in dst) dst[f] = Buffer.from(toBuffer(data[f]));
  for (const d of data.bip32Derivation || []) dst.bip32Derivation.set(toBuffer(d.pubkey).toString('hex'), { masterFingerprint: String(d.masterFingerprint).toLowerCase(), path: String(d.path) });
}

class Psbt {
  constructor(unsignedTx, options = {}) {
    if (!(unsignedTx instanceof BitcoinTransaction)) throw new TypeError('Psbt requires BitcoinTransaction');
    this.tx = unsignedTx.cloneUnsigned();
    this.version = options.version ?? 0;
    this.globalXpubs = new Map();
    this.globalUnknown = [];
    this.inputs = this.tx.inputs.map(emptyInput);
    this.outputs = this.tx.outputs.map(emptyOutput);
  }
  static fromTransaction(tx) { return new Psbt(tx); }

  updateInput(index, data = {}) {
    const m = this.inputs[index];
    if (!m) throw new RangeError(`Input ${index} out of range`);
    applyFields(m, data);
    if (data.witnessUtxo) m.witnessUtxo = { value: BigInt(data.witnessUtxo.value), scriptPubKey: Buffer.from(toBuffer(data.witnessUtxo.scriptPubKey)) };
    if (data.sighashType !== undefined) m.sighashType = Number(data.sighashType) >>> 0;
    return this;
  }

  updateOutput(index, data = {}) {
    const m = this.outputs[index];
    if (!m) throw new RangeError(`Output ${index} out of range`);
    applyFields(m, data);
    return this;
  }

  _utxo(i) {
    const m = this.inputs[i];
    if (m.witnessUtxo) return m.witnessUtxo;
    if (m.nonWitnessUtxo) return BitcoinTransaction.fromBuffer(m.nonWitnessUtxo).outputs[this.tx.inputs[i].vout];
    throw new Error(`PSBT input ${i} missing UTXO`);
  }

  signInput(index, privKey, options = {}) {
    const m = this.inputs[index];
    if (!m || m.finalScriptWitness || m.finalScriptSig) throw new Error(`Cannot sign input ${index}`);
    const u = this._utxo(index);
    const pub = getPublicKey(privKey, true);
    const pkh = hash160(pub);
    const ht = options.sighashType ?? m.sighashType ?? SIGHASH_ALL;
    const type = classifyScriptPubKey(u.scriptPubKey);
    if (type === 'P2WPKH' && !u.scriptPubKey.equals(buildP2WPKHScript(pkh))) throw new Error('Key mismatch');
    if (type === 'P2SH' && (!m.redeemScript || !m.redeemScript.equals(buildP2WPKHScript(pkh)))) throw new Error('RedeemScript key mismatch');
    if (type !== 'P2WPKH' && type !== 'P2SH') throw new Error(`Unsupported PSBT script ${type}`);
    const sighash = computeBip143Sighash(this.tx, index, buildP2PKHScript(pkh), u.value, ht);
    m.partialSigs.set(pub.toString('hex'), Buffer.concat([signEcdsa(sighash, privKey, { lowS: true }).der, Buffer.from([ht & 0xff])]));
    return this;
  }

  signAllInputs(kp) { this.inputs.forEach((m, i) => { const k = typeof kp === 'function' ? kp(i, m) : kp; if (k) this.signInput(i, k); }); return this; }

  validateSignaturesOfInput(i) {
    const m = this.inputs[i];
    if (!m || !m.partialSigs.size) return false;
    const u = this._utxo(i);
    for (const [pkHex, sig] of m.partialSigs) {
      const pk = hexToBuffer(pkHex);
      if (!verifyEcdsa(computeBip143Sighash(this.tx, i, buildP2PKHScript(hash160(pk)), u.value, sig[sig.length - 1]), sig.subarray(0, -1), pk, { strictLowS: true })) return false;
    }
    return true;
  }

  validateSignaturesOfAllInputs() { return this.inputs.length > 0 && this.inputs.every((_, i) => this.validateSignaturesOfInput(i)); }

  combine(...others) {
    const baseHex = this.tx.serialize(false).toString('hex');
    for (const o of others) {
      if (!(o instanceof Psbt) || o.tx.serialize(false).toString('hex') !== baseHex) throw new Error('Incompatible PSBTs');
      mergeMap(this.globalXpubs, o.globalXpubs, (v) => ({ ...v }));
      this.inputs.forEach((d, i) => {
        const s = o.inputs[i];
        if (!d.witnessUtxo && s.witnessUtxo) d.witnessUtxo = { value: s.witnessUtxo.value, scriptPubKey: Buffer.from(s.witnessUtxo.scriptPubKey) };
        for (const [, f] of INPUT_BUF_FIELDS) if (!d[f] && s[f]) d[f] = Buffer.from(s[f]);
        if (d.sighashType === null && s.sighashType !== null) d.sighashType = s.sighashType;
        if (!d.finalScriptWitness && s.finalScriptWitness) d.finalScriptWitness = s.finalScriptWitness.map((w) => Buffer.from(w));
        mergeMap(d.partialSigs, s.partialSigs, (v) => Buffer.from(v));
        mergeMap(d.bip32Derivation, s.bip32Derivation, (v) => ({ ...v }));
      });
      this.outputs.forEach((d, i) => {
        const s = o.outputs[i];
        for (const [, f] of OUTPUT_BUF_FIELDS) if (!d[f] && s[f]) d[f] = Buffer.from(s[f]);
        mergeMap(d.bip32Derivation, s.bip32Derivation, (v) => ({ ...v }));
      });
    }
    return this;
  }

  finalizeInput(i) {
    const m = this.inputs[i];
    if (!m || m.finalScriptWitness || m.finalScriptSig) return this;
    const type = classifyScriptPubKey(this._utxo(i).scriptPubKey);
    if (m.partialSigs.size !== 1 || !this.validateSignaturesOfInput(i)) throw new Error(`Invalid signatures on input ${i}`);
    const [[pkHex, sig]] = Array.from(m.partialSigs);
    m.finalScriptWitness = [Buffer.from(sig), hexToBuffer(pkHex)];
    if (type === 'P2SH' && m.redeemScript) m.finalScriptSig = Buffer.concat([Buffer.from([m.redeemScript.length]), m.redeemScript]);
    m.partialSigs.clear(); m.bip32Derivation.clear(); m.sighashType = m.redeemScript = m.witnessScript = null;
    return this;
  }

  finalizeAllInputs() { this.inputs.forEach((_, i) => this.finalizeInput(i)); return this; }

  extractTransaction() {
    const tx = this.tx.cloneUnsigned();
    this.inputs.forEach((m, i) => {
      if (!m.finalScriptWitness && !m.finalScriptSig) throw new Error(`Input ${i} not finalized`);
      if (m.finalScriptSig) tx.inputs[i].scriptSig = Buffer.from(m.finalScriptSig);
      if (m.finalScriptWitness) tx.inputs[i].witness = m.finalScriptWitness.map((w) => Buffer.from(w));
    });
    return tx;
  }

  toBuffer() {
    const g = [{ keyType: GLOBAL_TYPES.UNSIGNED_TX, keyData: null, value: this.tx.serialize(false) }];
    for (const [x, d] of this.globalXpubs) g.push({ keyType: GLOBAL_TYPES.XPUB, keyData: hexToBuffer(x), value: encBip32(d.masterFingerprint, d.path) });
    if (this.version > 0) g.push({ keyType: GLOBAL_TYPES.VERSION, keyData: null, value: uint32LE(this.version) });

    const inMaps = this.inputs.map((m) => {
      const e = [];
      for (const [t, f] of INPUT_BUF_FIELDS) if (m[f]) e.push({ keyType: t, keyData: null, value: m[f] });
      if (m.witnessUtxo) e.push({ keyType: INPUT_TYPES.WITNESS_UTXO, keyData: null, value: encWitnessUtxo(m.witnessUtxo) });
      for (const [pk, s] of m.partialSigs) e.push({ keyType: INPUT_TYPES.PARTIAL_SIG, keyData: hexToBuffer(pk), value: s });
      if (m.sighashType !== null) e.push({ keyType: INPUT_TYPES.SIGHASH_TYPE, keyData: null, value: uint32LE(m.sighashType) });
      for (const [pk, d] of m.bip32Derivation) e.push({ keyType: INPUT_TYPES.BIP32_DERIVATION, keyData: hexToBuffer(pk), value: encBip32(d.masterFingerprint, d.path) });
      if (m.finalScriptWitness) e.push({ keyType: INPUT_TYPES.FINAL_SCRIPTWITNESS, keyData: null, value: encWitness(m.finalScriptWitness) });
      return encodeMap(e.concat(m.unknown));
    });

    const outMaps = this.outputs.map((m) => {
      const e = [];
      for (const [t, f] of OUTPUT_BUF_FIELDS) if (m[f]) e.push({ keyType: t, keyData: null, value: m[f] });
      for (const [pk, d] of m.bip32Derivation) e.push({ keyType: OUTPUT_TYPES.BIP32_DERIVATION, keyData: hexToBuffer(pk), value: encBip32(d.masterFingerprint, d.path) });
      return encodeMap(e.concat(m.unknown));
    });
    return Buffer.concat([PSBT_MAGIC, encodeMap(g.concat(this.globalUnknown)), ...inMaps, ...outMaps]);
  }

  toBase64() { return this.toBuffer().toString('base64'); }
  toHex() { return this.toBuffer().toString('hex'); }

  inspect(net = 'mainnet') {
    let totalIn = 0n;
    let known = true;
    const inputs = this.inputs.map((m, i) => {
      let u = null;
      try { u = this._utxo(i); totalIn += u.value; } catch { known = false; }
      return { index: i, txid: this.tx.inputs[i].txid, vout: this.tx.inputs[i].vout, valueSats: u ? u.value.toString() : null, scriptType: u ? classifyScriptPubKey(u.scriptPubKey) : null, address: u ? scriptPubKeyToAddress(u.scriptPubKey, net) : null, partialSigCount: m.partialSigs.size, finalized: Boolean(m.finalScriptWitness || m.finalScriptSig) };
    });
    const totalOut = this.tx.outputs.reduce((s, o) => s + o.value, 0n);
    return { psbtVersion: this.version, unsignedTxId: this.tx.txid(), inputCount: this.inputs.length, outputCount: this.tx.outputs.length, totalInputSats: known ? totalIn.toString() : null, totalOutputSats: totalOut.toString(), feeSats: known ? (totalIn - totalOut).toString() : null, allFinalized: inputs.every((x) => x.finalized), inputs, outputs: this.tx.outputs.map((o, i) => ({ index: i, valueSats: o.value.toString(), scriptType: classifyScriptPubKey(o.scriptPubKey), address: scriptPubKeyToAddress(o.scriptPubKey, net) })) };
  }

  static fromBuffer(buffer) {
    const buf = toBuffer(buffer);
    if (buf.length < 6 || !buf.subarray(0, 5).equals(PSBT_MAGIC)) throw new Error('Invalid PSBT magic');
    let { entries: gEntries, nextOffset: pos } = decodeMap(buf, 5);
    let tx = null;
    let version = 0;
    const xpubs = new Map();
    const gUnk = [];
    for (const e of gEntries) {
      if (e.keyType === GLOBAL_TYPES.UNSIGNED_TX && !e.keyData.length) tx = BitcoinTransaction.fromBuffer(e.value);
      else if (e.keyType === GLOBAL_TYPES.XPUB) xpubs.set(e.keyData.toString('hex'), decBip32(e.value));
      else if (e.keyType === GLOBAL_TYPES.VERSION && !e.keyData.length) version = e.value.readUInt32LE(0);
      else gUnk.push(e);
    }
    if (!tx || tx.hasWitness() || tx.inputs.some((i) => i.scriptSig.length)) throw new Error('Invalid PSBT unsigned tx');
    const psbt = new Psbt(tx, { version });
    psbt.globalXpubs = xpubs;
    psbt.globalUnknown = gUnk;
    const inBufMap = new Map(INPUT_BUF_FIELDS);
    const outBufMap = new Map(OUTPUT_BUF_FIELDS);

    for (let i = 0; i < tx.inputs.length; i += 1) {
      const m = decodeMap(buf, pos);
      pos = m.nextOffset;
      const d = psbt.inputs[i];
      for (const e of m.entries) {
        if (inBufMap.has(e.keyType)) d[inBufMap.get(e.keyType)] = e.value;
        else if (e.keyType === INPUT_TYPES.WITNESS_UTXO) d.witnessUtxo = decWitnessUtxo(e.value);
        else if (e.keyType === INPUT_TYPES.PARTIAL_SIG) d.partialSigs.set(e.keyData.toString('hex'), e.value);
        else if (e.keyType === INPUT_TYPES.SIGHASH_TYPE) d.sighashType = e.value.readUInt32LE(0);
        else if (e.keyType === INPUT_TYPES.BIP32_DERIVATION) d.bip32Derivation.set(e.keyData.toString('hex'), decBip32(e.value));
        else if (e.keyType === INPUT_TYPES.FINAL_SCRIPTWITNESS) d.finalScriptWitness = decWitness(e.value);
        else d.unknown.push(e);
      }
    }
    for (let i = 0; i < tx.outputs.length; i += 1) {
      const m = decodeMap(buf, pos);
      pos = m.nextOffset;
      const d = psbt.outputs[i];
      for (const e of m.entries) {
        if (outBufMap.has(e.keyType)) d[outBufMap.get(e.keyType)] = e.value;
        else if (e.keyType === OUTPUT_TYPES.BIP32_DERIVATION) d.bip32Derivation.set(e.keyData.toString('hex'), decBip32(e.value));
        else d.unknown.push(e);
      }
    }
    if (pos !== buf.length) throw new Error('Trailing PSBT bytes');
    return psbt;
  }

  static fromBase64(b64) { return Psbt.fromBuffer(Buffer.from(String(b64).trim(), 'base64')); }
  static fromHex(hex) { return Psbt.fromBuffer(hexToBuffer(hex)); }
}

module.exports = { PSBT_MAGIC, GLOBAL_TYPES, INPUT_TYPES, OUTPUT_TYPES, Psbt };
