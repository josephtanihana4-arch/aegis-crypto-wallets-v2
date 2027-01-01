'use strict';

const { sha256, hash160, base58CheckEncode, base58CheckDecode, toBuffer } = require('../crypto/hash');
const { encodeSegwitAddress, decodeSegwitAddress } = require('../crypto/bech32');
const { compressPublicKey, isValidPrivateKey, isValidPublicKey, taprootTweakPublicKey } = require('../crypto/secp256k1');

const NETWORKS = Object.freeze({
  mainnet: Object.freeze({ name: 'mainnet', p2pkhPrefix: 0x00, p2shPrefix: 0x05, wifPrefix: 0x80, bech32Hrp: 'bc' }),
  testnet: Object.freeze({ name: 'testnet', p2pkhPrefix: 0x6f, p2shPrefix: 0xc4, wifPrefix: 0xef, bech32Hrp: 'tb' }),
  regtest: Object.freeze({ name: 'regtest', p2pkhPrefix: 0x6f, p2shPrefix: 0xc4, wifPrefix: 0xef, bech32Hrp: 'bcrt' }),
});
const DUST_LIMITS_SATS = Object.freeze({ P2PKH: 546, P2SH: 540, P2WPKH: 294, P2WSH: 330, P2TR: 330 });

function resolveNetwork(network = 'mainnet') {
  if (network && typeof network === 'object' && network.bech32Hrp) return network;
  const key = String(network || 'mainnet').toLowerCase();
  if (key === 'signet' || key === 'testnet3' || key === 'testnet4') return NETWORKS.testnet;
  if (!NETWORKS[key]) throw new Error(`Unsupported Bitcoin network: ${network}`);
  return NETWORKS[key];
}

function buildP2PKHScript(h) {
  const b = toBuffer(h);
  if (b.length !== 20) throw new Error('P2PKH hash must be 20 bytes');
  return Buffer.concat([Buffer.from([0x76, 0xa9, 0x14]), b, Buffer.from([0x88, 0xac])]);
}

function buildP2SHScript(h) {
  const b = toBuffer(h);
  if (b.length !== 20) throw new Error('P2SH hash must be 20 bytes');
  return Buffer.concat([Buffer.from([0xa9, 0x14]), b, Buffer.from([0x87])]);
}

function buildP2WPKHScript(h) {
  const b = toBuffer(h);
  if (b.length !== 20) throw new Error('P2WPKH program must be 20 bytes');
  return Buffer.concat([Buffer.from([0x00, 0x14]), b]);
}

function buildP2WSHScript(h) {
  const b = toBuffer(h);
  if (b.length !== 32) throw new Error('P2WSH program must be 32 bytes');
  return Buffer.concat([Buffer.from([0x00, 0x20]), b]);
}

function buildP2TRScript(k) {
  const b = toBuffer(k);
  if (b.length !== 32) throw new Error('P2TR output key must be 32 bytes');
  return Buffer.concat([Buffer.from([0x51, 0x20]), b]);
}

function buildOpReturnScript(data) {
  const p = toBuffer(data);
  if (p.length > 80) throw new Error(`OP_RETURN payload (${p.length}B) exceeds 80B relay policy`);
  return p.length <= 75
    ? Buffer.concat([Buffer.from([0x6a, p.length]), p])
    : Buffer.concat([Buffer.from([0x6a, 0x4c, p.length]), p]);
}

function p2pkhAddress(pubKey, network = 'mainnet') {
  const pub = toBuffer(pubKey);
  if (!isValidPublicKey(pub)) throw new Error('Invalid secp256k1 public key');
  return base58CheckEncode(Buffer.concat([Buffer.from([resolveNetwork(network).p2pkhPrefix]), hash160(pub)]));
}

function p2shAddress(redeemScript, network = 'mainnet') {
  const s = toBuffer(redeemScript);
  if (!s.length) throw new Error('Redeem script cannot be empty');
  return base58CheckEncode(Buffer.concat([Buffer.from([resolveNetwork(network).p2shPrefix]), hash160(s)]));
}

function p2shP2wpkhAddress(pubKey, network = 'mainnet') {
  return p2shAddress(buildP2WPKHScript(hash160(compressPublicKey(pubKey))), network);
}

function p2wpkhAddress(pubKey, network = 'mainnet') {
  return encodeSegwitAddress(resolveNetwork(network).bech32Hrp, 0, hash160(compressPublicKey(pubKey)));
}

function p2wshAddress(witnessScript, network = 'mainnet') {
  const s = toBuffer(witnessScript);
  if (!s.length) throw new Error('Witness script cannot be empty');
  return encodeSegwitAddress(resolveNetwork(network).bech32Hrp, 0, sha256(s));
}

function p2trAddress(pubKeyOrOutputKey, network = 'mainnet', options = {}) {
  const k = toBuffer(pubKeyOrOutputKey);
  const outputKey = options.tweak !== false
    ? taprootTweakPublicKey(k, options.merkleRoot || Buffer.alloc(0)).outputKey
    : (k.length === 32 ? k : k.subarray(1, 33));
  return encodeSegwitAddress(resolveNetwork(network).bech32Hrp, 1, outputKey);
}

function addressToScriptPubKey(address, expectedNetwork = null) {
  const clean = String(address || '').trim();
  if (!clean) throw new Error('Bitcoin address must be non-empty');
  const lowered = clean.toLowerCase();

  if (lowered.startsWith('bc1') || lowered.startsWith('tb1') || lowered.startsWith('bcrt1')) {
    const expHrp = expectedNetwork ? resolveNetwork(expectedNetwork).bech32Hrp : null;
    const dec = decodeSegwitAddress(clean, expHrp);
    const network = dec.hrp === 'bc' ? 'mainnet' : (dec.hrp === 'tb' ? 'testnet' : 'regtest');
    const scriptPubKey = dec.version === 0
      ? (dec.program.length === 20 ? buildP2WPKHScript(dec.program) : buildP2WSHScript(dec.program))
      : (dec.version === 1 ? buildP2TRScript(dec.program) : Buffer.concat([Buffer.from([0x50 + dec.version, dec.program.length]), dec.program]));
    return { address: lowered, network, type: dec.type, witnessVersion: dec.version, hash: dec.program, scriptPubKey, dustLimitSats: DUST_LIMITS_SATS[dec.type] || 330 };
  }

  const raw = base58CheckDecode(clean);
  if (raw.length !== 21) throw new Error(`Invalid Base58Check address length ${raw.length}`);
  const hash = Buffer.from(raw.subarray(1, 21));
  const map = {
    [NETWORKS.mainnet.p2pkhPrefix]: ['mainnet', 'P2PKH', buildP2PKHScript(hash)],
    [NETWORKS.mainnet.p2shPrefix]: ['mainnet', 'P2SH', buildP2SHScript(hash)],
    [NETWORKS.testnet.p2pkhPrefix]: ['testnet', 'P2PKH', buildP2PKHScript(hash)],
    [NETWORKS.testnet.p2shPrefix]: ['testnet', 'P2SH', buildP2SHScript(hash)],
  };
  const hit = map[raw[0]];
  if (!hit) throw new Error(`Unrecognized Base58Check prefix 0x${raw[0].toString(16)}`);
  const [network, type, scriptPubKey] = hit;
  if (expectedNetwork) {
    const req = resolveNetwork(expectedNetwork).name;
    if (req !== network && !(req === 'regtest' && network === 'testnet')) {
      throw new Error(`Address network "${network}" != expected "${req}"`);
    }
  }
  return { address: clean, network, type, witnessVersion: null, hash, scriptPubKey, dustLimitSats: DUST_LIMITS_SATS[type] };
}

function scriptPubKeyToAddress(scriptPubKey, network = 'mainnet') {
  const net = resolveNetwork(network);
  const s = toBuffer(scriptPubKey);
  if (s.length === 22 && s[0] === 0x00 && s[1] === 0x14) return encodeSegwitAddress(net.bech32Hrp, 0, s.subarray(2, 22));
  if (s.length === 34 && s[0] === 0x00 && s[1] === 0x20) return encodeSegwitAddress(net.bech32Hrp, 0, s.subarray(2, 34));
  if (s.length === 34 && s[0] === 0x51 && s[1] === 0x20) return encodeSegwitAddress(net.bech32Hrp, 1, s.subarray(2, 34));
  if (s.length === 25 && s[0] === 0x76 && s[1] === 0xa9 && s[2] === 0x14 && s[23] === 0x88 && s[24] === 0xac) {
    return base58CheckEncode(Buffer.concat([Buffer.from([net.p2pkhPrefix]), s.subarray(3, 23)]));
  }
  if (s.length === 23 && s[0] === 0xa9 && s[1] === 0x14 && s[22] === 0x87) {
    return base58CheckEncode(Buffer.concat([Buffer.from([net.p2shPrefix]), s.subarray(2, 22)]));
  }
  return null;
}

function classifyScriptPubKey(scriptPubKey) {
  const s = toBuffer(scriptPubKey);
  if (s.length === 22 && s[0] === 0x00 && s[1] === 0x14) return 'P2WPKH';
  if (s.length === 34 && s[0] === 0x00 && s[1] === 0x20) return 'P2WSH';
  if (s.length === 34 && s[0] === 0x51 && s[1] === 0x20) return 'P2TR';
  if (s.length === 25 && s[0] === 0x76 && s[1] === 0xa9 && s[2] === 0x14 && s[23] === 0x88 && s[24] === 0xac) return 'P2PKH';
  if (s.length === 23 && s[0] === 0xa9 && s[1] === 0x14 && s[22] === 0x87) return 'P2SH';
  return (s.length >= 1 && s[0] === 0x6a) ? 'OP_RETURN' : 'NONSTANDARD';
}

function isValidBitcoinAddress(address, network = null) {
  try { addressToScriptPubKey(address, network); return true; } catch { return false; }
}
const isValidMainnetAddress = (address) => isValidBitcoinAddress(address, 'mainnet');

function privateKeyToWif(privateKey, network = 'mainnet', compressed = true) {
  const priv = toBuffer(privateKey);
  if (!isValidPrivateKey(priv)) throw new Error('Invalid private key for WIF');
  const parts = [Buffer.from([resolveNetwork(network).wifPrefix]), priv];
  if (compressed) parts.push(Buffer.from([0x01]));
  return base58CheckEncode(Buffer.concat(parts));
}

function wifToPrivateKey(wif) {
  const d = base58CheckDecode(wif);
  if (d.length !== 33 && d.length !== 34) throw new Error('Invalid WIF length');
  const network = d[0] === NETWORKS.mainnet.wifPrefix ? 'mainnet' : (d[0] === NETWORKS.testnet.wifPrefix ? 'testnet' : null);
  if (!network) throw new Error(`Unsupported WIF prefix 0x${d[0].toString(16)}`);
  const compressed = d.length === 34;
  if (compressed && d[33] !== 0x01) throw new Error('Invalid WIF compression flag');
  const privateKey = Buffer.from(d.subarray(1, 33));
  if (!isValidPrivateKey(privateKey)) throw new Error('WIF private key scalar out of range');
  return { privateKey, network, compressed };
}

module.exports = {
  NETWORKS, DUST_LIMITS_SATS, resolveNetwork, buildP2PKHScript, buildP2SHScript, buildP2WPKHScript,
  buildP2WSHScript, buildP2TRScript, buildOpReturnScript, p2pkhAddress, p2shAddress, p2shP2wpkhAddress,
  p2wpkhAddress, p2wshAddress, p2trAddress, addressToScriptPubKey, scriptPubKeyToAddress,
  classifyScriptPubKey, isValidBitcoinAddress, isValidMainnetAddress, privateKeyToWif, wifToPrivateKey,
};
