'use strict';

const crypto = require('crypto');
const { base58Encode, base58Decode, toBuffer } = require('../crypto/hash');
const { ED25519_PKCS8_PREFIX, ED25519_SPKI_PREFIX, ed25519PublicKeyFromSeed, deriveEd25519Path } = require('../crypto/bip32');

const SYSTEM_PROGRAM_ID = '11111111111111111111111111111111';
const MEMO_PROGRAM_ID = 'MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr';
const COMPUTE_BUDGET_PROGRAM_ID = 'ComputeBudget111111111111111111111111111111';
const TOKEN_PROGRAM_ID = 'TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA';
const LAMPORTS_PER_SOL = 1_000_000_000n;
const RENT_EXEMPT_MINIMUM_LAMPORTS = 890_880n;
const DEFAULT_BASE_FEE_LAMPORTS = 5_000n;
const MAX_PACKET_DATA_SIZE = 1232;

function encodeCompactU16(v) {
  if (!Number.isInteger(v) || v < 0 || v > 0xffff) throw new RangeError('compact-u16 out of range');
  const out = [];
  let rem = v;
  do {
    const lo = rem & 0x7f;
    rem >>>= 7;
    out.push(rem ? (lo | 0x80) : lo);
  } while (rem > 0);
  return Buffer.from(out);
}

function decodeCompactU16(buf, off = 0) {
  let len = 0;
  let size = 0;
  for (;;) {
    if (off + size >= buf.length) throw new RangeError('EOF decoding compact-u16');
    const b = buf[off + size];
    len |= (b & 0x7f) << (size * 7);
    size += 1;
    if ((b & 0x80) === 0) break;
    if (size >= 3) throw new Error('compact-u16 > 3 bytes');
  }
  return { value: len, bytesRead: size };
}

class SolanaPublicKey {
  constructor(input) {
    if (input instanceof SolanaPublicKey) { this._bytes = Buffer.from(input._bytes); return; }
    const b = typeof input === 'string' ? base58Decode(input.trim()) : toBuffer(input);
    if (b.length !== 32) throw new Error(`Expected 32-byte Solana pubkey, got ${b.length}`);
    this._bytes = Buffer.from(b);
  }
  toBuffer() { return Buffer.from(this._bytes); }
  toBase58() { return base58Encode(this._bytes); }
  toString() { return this.toBase58(); }
  equals(other) { return this._bytes.equals((other instanceof SolanaPublicKey ? other : new SolanaPublicKey(other))._bytes); }
  static isValid(addr) {
    try { const t = String(addr).trim(); if (t.length < 32 || t.length > 44) return false; const d = base58Decode(t); return d.length === 32 && base58Encode(d) === t; } catch { return false; }
  }
}

const isValidSolanaAddress = (a) => SolanaPublicKey.isValid(a);

function verifyEd25519Signature(msg, sig64, pubKey) {
  try {
    const sig = typeof sig64 === 'string' ? base58Decode(sig64) : toBuffer(sig64);
    if (sig.length !== 64) return false;
    const keyObj = crypto.createPublicKey({ key: Buffer.concat([ED25519_SPKI_PREFIX, new SolanaPublicKey(pubKey).toBuffer()]), format: 'der', type: 'spki' });
    return crypto.verify(null, toBuffer(msg), keyObj, sig);
  } catch { return false; }
}

class SolanaKeypair {
  constructor(seed32) {
    const s = toBuffer(seed32);
    if (s.length !== 32) throw new Error('Expected 32-byte Ed25519 seed');
    this._seed = Buffer.from(s);
    this._priv = crypto.createPrivateKey({ key: Buffer.concat([ED25519_PKCS8_PREFIX, this._seed]), format: 'der', type: 'pkcs8' });
    this.publicKey = new SolanaPublicKey(ed25519PublicKeyFromSeed(this._seed));
  }
  get address() { return this.publicKey.toBase58(); }
  get seed() { return Buffer.from(this._seed); }
  get secretKey() { return Buffer.concat([this._seed, this.publicKey.toBuffer()]); }
  sign(msg) { return crypto.sign(null, toBuffer(msg), this._priv); }
  verify(msg, sig) { return verifyEd25519Signature(msg, sig, this.publicKey); }
  static generate() { return new SolanaKeypair(crypto.randomBytes(32)); }
  static fromSeed(s) { return new SolanaKeypair(s); }
  static fromSecretKey(sk64) {
    const b = toBuffer(sk64);
    if (b.length !== 64) throw new Error('Expected 64-byte Solana secretKey');
    const kp = new SolanaKeypair(b.subarray(0, 32));
    if (!kp.publicKey.toBuffer().equals(b.subarray(32, 64))) throw new Error('Pubkey mismatch');
    return kp;
  }
  static fromBip39Seed(seed, path = "m/44'/501'/0'/0'") { return new SolanaKeypair(deriveEd25519Path(seed, path).seed); }
}

function createSystemTransferInstruction(from, to, lamports) {
  const amt = BigInt(lamports);
  if (amt <= 0n || amt > 0xffffffffffffffffn) throw new RangeError('Invalid lamports');
  const data = Buffer.alloc(12);
  data.writeUInt32LE(2, 0);
  data.writeBigUInt64LE(amt, 4);
  return { programId: new SolanaPublicKey(SYSTEM_PROGRAM_ID), keys: [{ pubkey: new SolanaPublicKey(from), isSigner: true, isWritable: true }, { pubkey: new SolanaPublicKey(to), isSigner: false, isWritable: true }], data };
}

function createMemoInstruction(memoText, signers = []) {
  const data = Buffer.from(String(memoText), 'utf8');
  if (!data.length || data.length > 566) throw new Error('Invalid memo length');
  return { programId: new SolanaPublicKey(MEMO_PROGRAM_ID), keys: signers.map((pk) => ({ pubkey: new SolanaPublicKey(pk), isSigner: true, isWritable: false })), data };
}

function createSetComputeUnitLimitInstruction(units) {
  const data = Buffer.alloc(5);
  data[0] = 2;
  data.writeUInt32LE(units >>> 0, 1);
  return { programId: new SolanaPublicKey(COMPUTE_BUDGET_PROGRAM_ID), keys: [], data };
}

function createSetComputeUnitPriceInstruction(microLamports) {
  const data = Buffer.alloc(9);
  data[0] = 3;
  data.writeBigUInt64LE(BigInt(microLamports), 1);
  return { programId: new SolanaPublicKey(COMPUTE_BUDGET_PROGRAM_ID), keys: [], data };
}

function compileSolanaMessage({ feePayer, recentBlockhash, instructions }) {
  const payer = new SolanaPublicKey(feePayer);
  const bhBytes = base58Decode(String(recentBlockhash).trim());
  if (bhBytes.length !== 32 || !instructions.length) throw new Error('Invalid Solana message args');

  const map = new Map();
  const upsert = (pkIn, isSigner, isWritable) => {
    const pk = new SolanaPublicKey(pkIn);
    const addr = pk.toBase58();
    const cur = map.get(addr);
    if (cur) { cur.isSigner ||= isSigner; cur.isWritable ||= isWritable; }
    else map.set(addr, { pubkey: pk, address: addr, isSigner, isWritable });
  };
  upsert(payer, true, true);
  for (const ix of instructions) {
    for (const k of ix.keys || []) upsert(k.pubkey, Boolean(k.isSigner), Boolean(k.isWritable));
    upsert(ix.programId, false, false);
  }
  const pAddr = payer.toBase58();
  const rest = Array.from(map.values()).filter((m) => m.address !== pAddr);
  const ws = [map.get(pAddr), ...rest.filter((m) => m.isSigner && m.isWritable)];
  const rs = rest.filter((m) => m.isSigner && !m.isWritable);
  const wu = rest.filter((m) => !m.isSigner && m.isWritable);
  const ru = rest.filter((m) => !m.isSigner && !m.isWritable);
  const ordered = [...ws, ...rs, ...wu, ...ru];
  const idx = new Map(ordered.map((e, i) => [e.address, i]));
  const header = { numRequiredSignatures: ws.length + rs.length, numReadonlySignedAccounts: rs.length, numReadonlyUnsignedAccounts: ru.length };
  const compiledIx = instructions.map((ix) => ({
    programIdIndex: idx.get(new SolanaPublicKey(ix.programId).toBase58()),
    accounts: (ix.keys || []).map((k) => idx.get(new SolanaPublicKey(k.pubkey).toBase58())),
    data: Buffer.from(toBuffer(ix.data || Buffer.alloc(0))),
  }));
  const parts = [Buffer.from([header.numRequiredSignatures, header.numReadonlySignedAccounts, header.numReadonlyUnsignedAccounts]), encodeCompactU16(ordered.length), ...ordered.map((a) => a.pubkey.toBuffer()), bhBytes, encodeCompactU16(compiledIx.length)];
  for (const c of compiledIx) parts.push(Buffer.from([c.programIdIndex]), encodeCompactU16(c.accounts.length), Buffer.from(c.accounts), encodeCompactU16(c.data.length), c.data);
  return { header, accountKeys: ordered.map((a) => a.pubkey), recentBlockhash: base58Encode(bhBytes), instructions: compiledIx, serialized: Buffer.concat(parts) };
}

function deserializeSolanaMessage(buffer, start = 0) {
  const buf = toBuffer(buffer);
  let pos = start;
  const header = { numRequiredSignatures: buf[pos], numReadonlySignedAccounts: buf[pos + 1], numReadonlyUnsignedAccounts: buf[pos + 2] };
  pos += 3;
  const kc = decodeCompactU16(buf, pos);
  pos += kc.bytesRead;
  const accountKeys = [];
  for (let i = 0; i < kc.value; i += 1) { accountKeys.push(new SolanaPublicKey(buf.subarray(pos, pos + 32))); pos += 32; }
  const recentBlockhash = base58Encode(buf.subarray(pos, pos + 32));
  pos += 32;
  const ic = decodeCompactU16(buf, pos);
  pos += ic.bytesRead;
  const instructions = [];
  for (let i = 0; i < ic.value; i += 1) {
    const programIdIndex = buf[pos++];
    const ac = decodeCompactU16(buf, pos);
    pos += ac.bytesRead;
    const accounts = Array.from(buf.subarray(pos, pos + ac.value));
    pos += ac.value;
    const dl = decodeCompactU16(buf, pos);
    pos += dl.bytesRead;
    const data = Buffer.from(buf.subarray(pos, pos + dl.value));
    pos += dl.value;
    instructions.push({ programIdIndex, accounts, data });
  }
  return { header, accountKeys, recentBlockhash, instructions, serialized: Buffer.from(buf.subarray(start, pos)), bytesRead: pos - start };
}

class SolanaTransaction {
  constructor({ feePayer = null, recentBlockhash = null, instructions = [] } = {}) {
    this.feePayer = feePayer ? new SolanaPublicKey(feePayer) : null;
    this.recentBlockhash = recentBlockhash ? String(recentBlockhash).trim() : null;
    this.instructions = instructions.slice();
    this._compiled = null;
    this._sigs = new Map();
  }
  add(...ixs) { this.instructions.push(...ixs); this._compiled = null; return this; }
  compileMessage() { return (this._compiled ||= compileSolanaMessage({ feePayer: this.feePayer, recentBlockhash: this.recentBlockhash, instructions: this.instructions })); }
  serializeMessage() { return Buffer.from(this.compileMessage().serialized); }

  sign(...signers) {
    const list = signers.flat();
    if (!this.feePayer) this.feePayer = list[0].publicKey;
    const msg = this.compileMessage();
    const req = new Set(msg.accountKeys.slice(0, msg.header.numRequiredSignatures).map((k) => k.toBase58()));
    for (const s of list) {
      if (!req.has(s.address)) throw new Error(`${s.address} is not a required signer`);
      this._sigs.set(s.address, s.sign(msg.serialized));
    }
    return this;
  }

  addSignature(pubkey, sig64) {
    const pk = new SolanaPublicKey(pubkey);
    const sig = typeof sig64 === 'string' ? base58Decode(sig64) : toBuffer(sig64);
    const msg = this.compileMessage();
    if (!verifyEd25519Signature(msg.serialized, sig, pk)) throw new Error('Invalid Ed25519 signature');
    this._sigs.set(pk.toBase58(), Buffer.from(sig));
    return this;
  }

  verifySignatures() {
    const msg = this.compileMessage();
    return msg.accountKeys.slice(0, msg.header.numRequiredSignatures).every((pk) => {
      const s = this._sigs.get(pk.toBase58());
      return s && !s.every((b) => b === 0) && verifyEd25519Signature(msg.serialized, s, pk);
    });
  }

  serialize({ requireAllSignatures = true } = {}) {
    const msg = this.compileMessage();
    const sigs = msg.accountKeys.slice(0, msg.header.numRequiredSignatures).map((pk) => {
      const s = this._sigs.get(pk.toBase58());
      if (!s && requireAllSignatures) throw new Error(`Missing signature for ${pk.toBase58()}`);
      return s || Buffer.alloc(64, 0);
    });
    const wire = Buffer.concat([encodeCompactU16(sigs.length), ...sigs, msg.serialized]);
    if (wire.length > MAX_PACKET_DATA_SIZE) throw new Error('Solana wire tx exceeds 1232B');
    return wire;
  }

  toBase64(o) { return this.serialize(o).toString('base64'); }
  getSignature() { const s = this._sigs.get(this.compileMessage().accountKeys[0].toBase58()); return s ? base58Encode(s) : null; }

  inspect() {
    const m = this.compileMessage();
    return {
      feePayer: m.accountKeys[0].toBase58(),
      recentBlockhash: m.recentBlockhash,
      numRequiredSignatures: m.header.numRequiredSignatures,
      signature: this.getSignature(),
      signaturesValid: this.verifySignatures(),
      instructions: m.instructions.map((ix, index) => {
        const programId = m.accountKeys[ix.programIdIndex].toBase58();
        const accounts = ix.accounts.map((i) => m.accountKeys[i].toBase58());
        if (programId === SYSTEM_PROGRAM_ID && ix.data.length === 12 && ix.data.readUInt32LE(0) === 2) {
          return { index, programId, kind: 'SystemProgram.Transfer', from: accounts[0], to: accounts[1], lamports: ix.data.readBigUInt64LE(4).toString() };
        }
        if (programId === MEMO_PROGRAM_ID) return { index, programId, kind: 'Memo', memo: ix.data.toString('utf8') };
        if (programId === COMPUTE_BUDGET_PROGRAM_ID && ix.data.length >= 5) {
          return { index, programId, kind: ix.data[0] === 2 ? 'ComputeBudget.SetComputeUnitLimit' : 'ComputeBudget.SetComputeUnitPrice' };
        }
        return { index, programId, kind: 'ProgramInstruction', accounts, dataHex: ix.data.toString('hex') };
      }),
    };
  }

  static deserialize(wireBuffer) {
    const buf = toBuffer(wireBuffer);
    let pos = 0;
    const sc = decodeCompactU16(buf, pos);
    pos += sc.bytesRead;
    const sigs = [];
    for (let i = 0; i < sc.value; i += 1) { sigs.push(Buffer.from(buf.subarray(pos, pos + 64))); pos += 64; }
    const msg = deserializeSolanaMessage(buf, pos);
    if (pos + msg.bytesRead !== buf.length || sc.value !== msg.header.numRequiredSignatures) throw new Error('Malformed Solana wire tx');
    const tx = new SolanaTransaction({ feePayer: msg.accountKeys[0], recentBlockhash: msg.recentBlockhash });
    tx._compiled = msg;
    sigs.forEach((s, i) => { if (!s.every((b) => b === 0)) tx._sigs.set(msg.accountKeys[i].toBase58(), s); });
    return tx;
  }

  static fromBase64(b64) { return SolanaTransaction.deserialize(Buffer.from(String(b64).trim(), 'base64')); }
}

module.exports = {
  SYSTEM_PROGRAM_ID, MEMO_PROGRAM_ID, COMPUTE_BUDGET_PROGRAM_ID, TOKEN_PROGRAM_ID, LAMPORTS_PER_SOL,
  RENT_EXEMPT_MINIMUM_LAMPORTS, DEFAULT_BASE_FEE_LAMPORTS, MAX_PACKET_DATA_SIZE, encodeCompactU16, decodeCompactU16,
  SolanaPublicKey, SolanaKeypair, isValidSolanaAddress, verifyEd25519Signature, createSystemTransferInstruction,
  createMemoInstruction, createSetComputeUnitLimitInstruction, createSetComputeUnitPriceInstruction,
  compileSolanaMessage, deserializeSolanaMessage, SolanaTransaction,
};
