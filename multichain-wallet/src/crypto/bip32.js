'use strict';

const crypto = require('crypto');
const { hmacSha512, hash160, keccak256, base58Encode, base58CheckEncode, base58CheckDecode, toBuffer } = require('./hash');
const { N, mod, bytesToBigInt, bigIntToBytes32, getPublicKey, decompressPublicKey, isValidPrivateKey, isValidPublicKey, tweakPublicKey } = require('./secp256k1');
const { encodeSegwitAddress } = require('./bech32');
const { mnemonicToSeedSync } = require('./bip39');

const HARDENED_OFFSET = 0x80000000;
const BITCOIN_SEED_KEY = Buffer.from('Bitcoin seed', 'utf8');
const ED25519_SEED_KEY = Buffer.from('ed25519 seed', 'utf8');
const ED25519_PKCS8_PREFIX = Buffer.from('302e020100300506032b657004220420', 'hex');
const ED25519_SPKI_PREFIX = Buffer.from('302a300506032b6570032100', 'hex');

const EXTENDED_KEY_VERSIONS = Object.freeze({
  xprv: { version: 0x0488ade4, isPrivate: true, network: 'mainnet', pubCounterpart: 'xpub' },
  xpub: { version: 0x0488b21e, isPrivate: false, network: 'mainnet', privCounterpart: 'xprv' },
  yprv: { version: 0x049d7878, isPrivate: true, network: 'mainnet', pubCounterpart: 'ypub' },
  ypub: { version: 0x049d7cb2, isPrivate: false, network: 'mainnet', privCounterpart: 'yprv' },
  zprv: { version: 0x04b2430c, isPrivate: true, network: 'mainnet', pubCounterpart: 'zpub' },
  zpub: { version: 0x04b24746, isPrivate: false, network: 'mainnet', privCounterpart: 'zprv' },
  tprv: { version: 0x04358394, isPrivate: true, network: 'testnet', pubCounterpart: 'tpub' },
  tpub: { version: 0x043587cf, isPrivate: false, network: 'testnet', privCounterpart: 'tprv' },
  vprv: { version: 0x045f18bc, isPrivate: true, network: 'testnet', pubCounterpart: 'vpub' },
  vpub: { version: 0x045f1cf6, isPrivate: false, network: 'testnet', privCounterpart: 'vprv' },
});
const VERSION_TO_NAME = new Map(Object.entries(EXTENDED_KEY_VERSIONS).map(([n, i]) => [i.version, n]));

function parseDerivationPath(pathStr) {
  const segs = String(pathStr || '').trim().split('/');
  if (segs[0] !== 'm' && segs[0] !== 'M') throw new Error(`Path must start with "m": "${pathStr}"`);
  return segs.slice(1).map((seg) => {
    const hardened = /['hH]$/.test(seg);
    const rawNum = hardened ? seg.slice(0, -1) : seg;
    if (!/^\d+$/.test(rawNum)) throw new Error(`Invalid path index "${seg}"`);
    const num = Number(rawNum);
    if (!Number.isSafeInteger(num) || num < 0 || num >= HARDENED_OFFSET) throw new RangeError(`Index out of range: ${num}`);
    return { index: hardened ? (num + HARDENED_OFFSET) >>> 0 : num, hardened, raw: num };
  });
}

class HDKey {
  constructor({ privateKey = null, publicKey = null, chainCode, depth = 0, index = 0, parentFingerprint = 0, version = EXTENDED_KEY_VERSIONS.xprv.version }) {
    if (!chainCode || toBuffer(chainCode).length !== 32) throw new Error('HDKey requires 32-byte chainCode');
    this.chainCode = Buffer.from(toBuffer(chainCode));
    this.depth = depth;
    this.index = index >>> 0;
    this.parentFingerprint = parentFingerprint >>> 0;
    this.version = version >>> 0;
    if (privateKey !== null) {
      const priv = Buffer.from(toBuffer(privateKey));
      if (!isValidPrivateKey(priv)) throw new Error('Invalid secp256k1 private key');
      this.privateKey = priv;
      this.publicKey = getPublicKey(priv, true);
    } else if (publicKey !== null) {
      const pub = Buffer.from(toBuffer(publicKey));
      if (pub.length !== 33 || !isValidPublicKey(pub)) throw new Error('Invalid 33-byte compressed publicKey');
      this.privateKey = null;
      this.publicKey = pub;
    } else {
      throw new Error('HDKey requires privateKey or publicKey');
    }
  }

  static fromSeed(seed, versionName = 'xprv') {
    const buf = toBuffer(seed);
    if (buf.length < 16 || buf.length > 64) throw new Error(`Invalid BIP-32 seed length ${buf.length}`);
    const info = EXTENDED_KEY_VERSIONS[versionName];
    if (!info || !info.isPrivate) throw new Error(`Invalid master version: ${versionName}`);
    const I = hmacSha512(BITCOIN_SEED_KEY, buf);
    const IL = I.subarray(0, 32);
    if (!isValidPrivateKey(IL)) throw new Error('Invalid derived master key');
    return new HDKey({ privateKey: IL, chainCode: I.subarray(32, 64), version: info.version });
  }

  static fromExtendedKey(encoded) {
    const raw = base58CheckDecode(encoded);
    if (raw.length !== 78) throw new Error(`Invalid extended key length ${raw.length}`);
    const version = raw.readUInt32BE(0);
    const name = VERSION_TO_NAME.get(version);
    if (!name) throw new Error(`Unknown extended key version 0x${version.toString(16)}`);
    const depth = raw[4];
    const parentFingerprint = raw.readUInt32BE(5);
    const index = raw.readUInt32BE(9);
    const chainCode = raw.subarray(13, 45);
    const keyData = raw.subarray(45, 78);
    if (depth === 0 && (parentFingerprint !== 0 || index !== 0)) throw new Error('Malformed depth-0 extended key');
    if (EXTENDED_KEY_VERSIONS[name].isPrivate) {
      if (keyData[0] !== 0x00) throw new Error('Private key data must start with 0x00');
      return new HDKey({ privateKey: keyData.subarray(1, 33), chainCode, depth, index, parentFingerprint, version });
    }
    return new HDKey({ publicKey: keyData, chainCode, depth, index, parentFingerprint, version });
  }

  get identifier() { return hash160(this.publicKey); }
  get fingerprint() { return this.identifier.readUInt32BE(0); }
  get fingerprintHex() { return this.identifier.subarray(0, 4).toString('hex'); }
  isNeutered() { return this.privateKey === null; }

  neutered() {
    const info = EXTENDED_KEY_VERSIONS[VERSION_TO_NAME.get(this.version)];
    const version = info && info.isPrivate ? EXTENDED_KEY_VERSIONS[info.pubCounterpart].version : this.version;
    return new HDKey({ publicKey: this.publicKey, chainCode: this.chainCode, depth: this.depth, index: this.index, parentFingerprint: this.parentFingerprint, version });
  }

  deriveChild(index) {
    const idx = index >>> 0;
    const idxBuf = Buffer.alloc(4);
    idxBuf.writeUInt32BE(idx, 0);
    let data;
    if (idx >= HARDENED_OFFSET) {
      if (!this.privateKey) throw new Error('Cannot derive hardened child from neutered HDKey');
      data = Buffer.concat([Buffer.from([0x00]), this.privateKey, idxBuf]);
    } else {
      data = Buffer.concat([this.publicKey, idxBuf]);
    }
    const I = hmacSha512(this.chainCode, data);
    const IL = I.subarray(0, 32);
    const IR = I.subarray(32, 64);
    const ilNum = bytesToBigInt(IL);
    if (ilNum >= N) throw new Error('BIP-32 IL >= curve order N');

    if (this.privateKey) {
      const ki = mod(ilNum + bytesToBigInt(this.privateKey), N);
      if (ki === 0n) throw new Error('Derived child private key is zero');
      return new HDKey({ privateKey: bigIntToBytes32(ki), chainCode: IR, depth: this.depth + 1, index: idx, parentFingerprint: this.fingerprint, version: this.version });
    }
    return new HDKey({ publicKey: tweakPublicKey(this.publicKey, IL, true), chainCode: IR, depth: this.depth + 1, index: idx, parentFingerprint: this.fingerprint, version: this.version });
  }

  deriveHardened(index) { return this.deriveChild((index + HARDENED_OFFSET) >>> 0); }
  derivePath(pathStr) { return parseDerivationPath(pathStr).reduce((node, s) => node.deriveChild(s.index), this); }

  serialize(versionOverride = null) {
    let targetVersion = this.version;
    let isPriv = this.privateKey !== null;
    if (versionOverride !== null) {
      const info = typeof versionOverride === 'string' ? EXTENDED_KEY_VERSIONS[versionOverride] : EXTENDED_KEY_VERSIONS[VERSION_TO_NAME.get(versionOverride)];
      if (!info) throw new Error(`Unknown version: ${versionOverride}`);
      if (info.isPrivate && !this.privateKey) throw new Error('Cannot serialize neutered key as private');
      targetVersion = info.version;
      isPriv = info.isPrivate;
    }
    const buf = Buffer.alloc(78);
    buf.writeUInt32BE(targetVersion >>> 0, 0);
    buf[4] = this.depth & 0xff;
    buf.writeUInt32BE(this.parentFingerprint >>> 0, 5);
    buf.writeUInt32BE(this.index >>> 0, 9);
    this.chainCode.copy(buf, 13);
    if (isPriv) { buf[45] = 0x00; this.privateKey.copy(buf, 46); }
    else this.publicKey.copy(buf, 45);
    return base58CheckEncode(buf);
  }

  toExtendedPrivateKey(v = 'xprv') { return this.serialize(v); }
  toExtendedPublicKey(v = 'xpub') { return this.neutered().serialize(v); }
}

function ed25519PublicKeyFromSeed(seed32) {
  const b = toBuffer(seed32);
  if (b.length !== 32) throw new Error(`Expected 32-byte Ed25519 seed, got ${b.length}`);
  const priv = crypto.createPrivateKey({ key: Buffer.concat([ED25519_PKCS8_PREFIX, b]), format: 'der', type: 'pkcs8' });
  const spki = crypto.createPublicKey(priv).export({ format: 'der', type: 'spki' });
  return Buffer.from(spki.subarray(spki.length - 32));
}

function deriveEd25519MasterKey(seed) {
  const b = toBuffer(seed);
  if (b.length < 16 || b.length > 64) throw new Error(`Invalid SLIP-0010 seed length ${b.length}`);
  const I = hmacSha512(ED25519_SEED_KEY, b);
  return { key: Buffer.from(I.subarray(0, 32)), chainCode: Buffer.from(I.subarray(32, 64)) };
}

function deriveEd25519Child(parent, index) {
  const idx = index >>> 0;
  if (idx < HARDENED_OFFSET) throw new Error('SLIP-0010 Ed25519 requires hardened indices');
  const idxBuf = Buffer.alloc(4);
  idxBuf.writeUInt32BE(idx, 0);
  const I = hmacSha512(parent.chainCode, Buffer.concat([Buffer.from([0x00]), toBuffer(parent.key), idxBuf]));
  return { key: Buffer.from(I.subarray(0, 32)), chainCode: Buffer.from(I.subarray(32, 64)) };
}

function deriveEd25519Path(seed, pathStr = "m/44'/501'/0'/0'") {
  const steps = parseDerivationPath(pathStr);
  let node = deriveEd25519MasterKey(seed);
  for (const s of steps) {
    if (!s.hardened) throw new Error(`SLIP-0010 path "${pathStr}" must be hardened`);
    node = deriveEd25519Child(node, s.index);
  }
  const publicKey = ed25519PublicKeyFromSeed(node.key);
  return { path: pathStr, seed: node.key, chainCode: node.chainCode, publicKey, secretKey: Buffer.concat([node.key, publicKey]), address: base58Encode(publicKey) };
}

function toEip55Address(pubKey) {
  const hex = keccak256(decompressPublicKey(pubKey).subarray(1)).subarray(12).toString('hex');
  const chk = keccak256(Buffer.from(hex, 'utf8')).toString('hex');
  let out = '0x';
  for (let i = 0; i < hex.length; i += 1) out += (hex[i] >= 'a' && parseInt(chk[i], 16) >= 8) ? hex[i].toUpperCase() : hex[i];
  return out;
}

function deriveAegisAccountBundle(mnemonic, options = {}) {
  const network = options.network === 'testnet' ? 'testnet' : 'mainnet';
  const accountIndex = Number.isInteger(options.accountIndex) ? options.accountIndex : 0;
  const addressIndex = Number.isInteger(options.addressIndex) ? options.addressIndex : 0;
  const seed = mnemonicToSeedSync(mnemonic, options.passphrase || '');
  const master = HDKey.fromSeed(seed, network === 'mainnet' ? 'xprv' : 'tprv');

  const coinType = network === 'mainnet' ? 0 : 1;
  const btcAccountPath = `m/84'/${coinType}'/${accountIndex}'`;
  const btcAccount = master.derivePath(btcAccountPath);
  const btcRecv = btcAccount.deriveChild(0).deriveChild(addressIndex);
  const btcChg = btcAccount.deriveChild(1).deriveChild(addressIndex);
  const hrp = network === 'mainnet' ? 'bc' : 'tb';
  const sol = deriveEd25519Path(seed, `m/44'/501'/${accountIndex}'/0'`);
  const ethPath = `m/44'/60'/${accountIndex}'/0/${addressIndex}`;
  const ethNode = master.derivePath(ethPath);

  return {
    network,
    masterFingerprint: master.fingerprintHex,
    bitcoin: {
      accountPath: btcAccountPath,
      xpub: btcAccount.toExtendedPublicKey(network === 'mainnet' ? 'xpub' : 'tpub'),
      zpub: btcAccount.toExtendedPublicKey(network === 'mainnet' ? 'zpub' : 'vpub'),
      receivePath: `${btcAccountPath}/0/${addressIndex}`,
      receiveAddress: encodeSegwitAddress(hrp, 0, hash160(btcRecv.publicKey)),
      receivePublicKeyHex: btcRecv.publicKey.toString('hex'),
      receivePrivateKey: btcRecv.privateKey,
      changePath: `${btcAccountPath}/1/${addressIndex}`,
      changeAddress: encodeSegwitAddress(hrp, 0, hash160(btcChg.publicKey)),
      changePublicKeyHex: btcChg.publicKey.toString('hex'),
      changePrivateKey: btcChg.privateKey,
    },
    solana: { path: sol.path, address: sol.address, publicKeyHex: sol.publicKey.toString('hex'), seed: sol.seed, secretKey: sol.secretKey },
    ethereum: { path: ethPath, address: toEip55Address(ethNode.publicKey), publicKeyHex: ethNode.publicKey.toString('hex'), privateKey: ethNode.privateKey },
  };
}

module.exports = {
  HARDENED_OFFSET, EXTENDED_KEY_VERSIONS, ED25519_PKCS8_PREFIX, ED25519_SPKI_PREFIX,
  parseDerivationPath, HDKey, ed25519PublicKeyFromSeed, deriveEd25519MasterKey,
  deriveEd25519Child, deriveEd25519Path, toEip55Address, deriveAegisAccountBundle,
};
