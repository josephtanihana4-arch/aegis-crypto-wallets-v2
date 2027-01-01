'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');

const hash = require('../src/crypto/hash');
const bech32 = require('../src/crypto/bech32');
const secp256k1 = require('../src/crypto/secp256k1');
const bip39 = require('../src/crypto/bip39');
const bip32 = require('../src/crypto/bip32');
const keystore = require('../src/crypto/keystore');

const ABANDON = 'abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about';

test('RIPEMD-160 and Keccak-256 match official vectors', () => {
  assert.equal(hash.ripemd160('').toString('hex'), '9c1185a5c5e9fc54612808977ee8f548b2258d31');
  assert.equal(hash.ripemd160('abc').toString('hex'), '8eb208f7e05d987a9b044a8e98c6b087f15a0bfc');
  assert.equal(hash.ripemd160('message digest').toString('hex'), '5d0689ef49d2fae572b881b123a85ffa21595f36');
  assert.equal(hash.keccak256('').toString('hex'), 'c5d2460186f7233c927e7db2dcc703c0e500b653ca82273b7bfad8045d85a470');
  assert.equal(hash.keccak256('abc').toString('hex'), '4e03657aea45a94fc7d47ba826c8d667c0d1e6e33a64a036ec44f58fa12d6c45');
  assert.equal(hash.keccak256('testing').toString('hex'), '5f16f4c7f149ac4f9510d9cf8cf384038ad348b3bcdc01915f95de12df9d1b02');
});

test('Hash160, Base58Check, CRC32, and BIP-340 tagged hash', () => {
  const pub = Buffer.from('0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798', 'hex');
  assert.equal(hash.hash160(pub).toString('hex'), '751e76e8199196d454941c45d1b3a323f1433bd6');
  const payload = Buffer.concat([Buffer.from([0x00]), hash.hash160(pub)]);
  assert.equal(hash.base58CheckEncode(payload), '1BgGZ9tcN4rm9KBzDn7KprQz87SZ26SAMH');
  assert.deepEqual(hash.base58CheckDecode('1BgGZ9tcN4rm9KBzDn7KprQz87SZ26SAMH'), payload);
  assert.throws(() => hash.base58CheckDecode('1BgGZ9tcN4rm9KBzDn7KprQz87SZ26SAMJ'), /checksum/i);
  assert.equal(hash.crc32Hex('123456789'), 'cbf43926');
  const th = hash.sha256('TapTweak');
  assert.deepEqual(hash.taggedHash('TapTweak', 'aegis'), hash.sha256(Buffer.concat([th, th, Buffer.from('aegis')])));
});

test('Bech32 (BIP-173) and Bech32m (BIP-350) official vectors', () => {
  const v0 = 'bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4';
  const d0 = bech32.decodeSegwitAddress(v0, 'bc');
  assert.equal(d0.version, 0);
  assert.equal(d0.encoding, 'bech32');
  assert.equal(bech32.encodeSegwitAddress('bc', 0, d0.program), v0);
  assert.equal(bech32.isValidSegwitV0(v0, 'bc'), true);

  const tr = 'bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0';
  const d1 = bech32.decodeSegwitAddress(tr, 'bc');
  assert.equal(d1.version, 1);
  assert.equal(d1.encoding, 'bech32m');
  assert.equal(bech32.encodeSegwitAddress('bc', 1, d1.program), tr);
  assert.equal(bech32.isValidTaproot(tr, 'bc'), true);

  assert.throws(() => bech32.decodeSegwitAddress('Bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4'), /Mixed case/i);
  assert.throws(() => bech32.decodeSegwitAddress('bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t5'), /checksum/i);
  const badV0 = bech32.encode('bc', [0].concat(bech32.convertBits(d0.program, 8, 5, true)), 'bech32m');
  assert.throws(() => bech32.decodeSegwitAddress(badV0, 'bc'), /Bech32 encoding/i);
});

test('secp256k1 arithmetic, RFC 6979 low-S ECDSA, DER, and BIP-340 Schnorr', () => {
  const p1 = Buffer.from('0000000000000000000000000000000000000000000000000000000000000001', 'hex');
  const p2 = Buffer.from('0000000000000000000000000000000000000000000000000000000000000002', 'hex');
  const pub1 = secp256k1.getPublicKey(p1, true);
  assert.equal(pub1.toString('hex'), '0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798');
  assert.deepEqual(secp256k1.compressPublicKey(secp256k1.decompressPublicKey(pub1)), pub1);
  assert.deepEqual(secp256k1.pointToBytes(secp256k1.G_POINT.add(secp256k1.G_POINT), true), secp256k1.getPublicKey(p2, true));

  const priv = hash.sha256('aegis-secp256k1-test-key');
  const pub = secp256k1.getPublicKey(priv, true);
  const msg = hash.sha256('Aegis Bitcoin SegWit v0 sighash');
  const sig = secp256k1.signEcdsa(msg, priv, { lowS: true });
  assert.deepEqual(sig.der, secp256k1.signEcdsa(msg, priv, { lowS: true }).der);
  assert.ok(sig.s <= secp256k1.HALF_N);
  assert.equal(secp256k1.verifyEcdsa(msg, sig.der, pub, { strictLowS: true }), true);
  assert.equal(secp256k1.derToSignature(sig.der).r, sig.r);

  const badMsg = Buffer.from(msg);
  badMsg[0] ^= 0xff;
  assert.equal(secp256k1.verifyEcdsa(badMsg, sig.der, pub), false);

  const sSig = secp256k1.signSchnorr(msg, priv, Buffer.alloc(32, 0x42));
  const xOnly = secp256k1.getXOnlyPublicKey(priv);
  assert.equal(secp256k1.verifySchnorr(msg, sSig, xOnly), true);
  assert.equal(secp256k1.verifySchnorr(badMsg, sSig, xOnly), false);
  assert.deepEqual(secp256k1.getXOnlyPublicKey(secp256k1.taprootTweakPrivateKey(priv)), secp256k1.taprootTweakPublicKey(pub).outputKey);
});

test('BIP-39 official Trezor vector, checksum, and PBKDF2-HMAC-SHA512 seed', async () => {
  assert.equal(bip39.loadWordlist().length, 2048);
  const zero16 = Buffer.alloc(16, 0);
  assert.equal(bip39.entropyToMnemonic(zero16), ABANDON);
  assert.deepEqual(bip39.mnemonicToEntropy(ABANDON), zero16);
  assert.equal(bip39.validateMnemonic(ABANDON), true);
  assert.equal(bip39.validateMnemonic(ABANDON.replace('about', 'abandon')), false);

  const seed = bip39.mnemonicToSeedSync(ABANDON, 'TREZOR');
  assert.deepEqual(seed, await bip39.mnemonicToSeed(ABANDON, 'TREZOR'));
  assert.equal(seed.toString('hex'), 'c55257c360c07c72029aebc1b53c05ed0362ada38ead3e3e9efa3708e53495531f09a6987599d18264c1e1c92f2cf141630c7a3c4ab7c81b2f001698e7463b04');
  assert.equal(bip39.validateMnemonic(bip39.generateMnemonic(256)), true);
  assert.ok(bip39.suggestWords('aban').includes('abandon'));
});

test('BIP-32 Vector 1, BIP-84 Native SegWit, and SLIP-0010 Ed25519 Solana', () => {
  const m = bip32.HDKey.fromSeed(Buffer.from('000102030405060708090a0b0c0d0e0f', 'hex'));
  assert.equal(m.toExtendedPrivateKey('xprv'), 'xprv9s21ZrQH143K3QTDL4LXw2F7HEK3wJUD2nW2nRk4stbPy6cq3jPPqjiChkVvvNKmPGJxWUtg6LnF5kejMRNNU3TGtRBeJgk33yuGBxrMPHi');
  assert.equal(m.toExtendedPublicKey('xpub'), 'xpub661MyMwAqRbcFtXgS5sYJABqqG9YLmC4Q1Rdap9gSE8NqtwybGhePY2gZ29ESFjqJoCu1Rupje8YtGqsefD265TMg7usUDFdp6W1EGMcet8');
  assert.equal(m.derivePath("m/0'").toExtendedPublicKey('xpub'), 'xpub68Gmy5EdvgibQVfPdqkBBCHxA5htiqg55crXYuXoQRKfDBFA1WEjWgP6LHhwBZeNK1VTsfTFUHCdrfp1bgwQ9xv5ski8PX9rL2dZXvgGDnw');

  const acct = m.derivePath("m/84'/0'/0'");
  const xpub = bip32.HDKey.fromExtendedKey(acct.toExtendedPublicKey('xpub'));
  assert.deepEqual(acct.derivePath('m/0/7').publicKey, xpub.derivePath('m/0/7').publicKey);
  assert.throws(() => xpub.derivePath("m/0'"), /hardened/i);

  const b = bip32.deriveAegisAccountBundle(ABANDON, { network: 'mainnet' });
  assert.equal(b.bitcoin.receiveAddress, 'bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu');
  assert.equal(b.bitcoin.changeAddress, 'bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el');
  assert.equal(b.solana.address, 'HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk');
  assert.ok(b.ethereum.address.startsWith('0x') && b.ethereum.address.length === 42);
});

test('Trust Wallet V3 Keystore (CTR scrypt, GCM PBKDF2) & Passkey Envelope', () => {
  const pw = 'Aegis-Unit-Test-Passphrase-Only!';
  const ctr = keystore.encryptTrustWalletV3(ABANDON, pw, { walletName: 'TestVault', btcAddress: 'bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu', cipher: 'aes-128-ctr', kdf: 'scrypt', n: 1024, r: 8, p: 1 });
  assert.equal(keystore.inspectKeystore(ctr).kdf, 'scrypt');
  assert.equal(keystore.decryptTrustWalletV3(JSON.stringify(ctr), pw).mnemonic, ABANDON);
  assert.throws(() => keystore.decryptTrustWalletV3(ctr, 'wrong-pw'), /MAC mismatch/i);

  const gcm = keystore.encryptTrustWalletV3(ABANDON, pw, { cipher: 'aes-256-gcm', kdf: 'pbkdf2', c: 2048 });
  assert.equal(keystore.decryptTrustWalletV3(gcm, pw).mnemonic, ABANDON);
  assert.throws(() => keystore.decryptTrustWalletV3(gcm, 'wrong-pw'), /authentication failed/i);

  const secret = crypto.randomBytes(32);
  const env = keystore.encryptPasskeyVaultEnvelope({ mnemonic: ABANDON }, secret, { rpId: 'aegis-10f22.web.app', credentialId: 'cred-1', deviceLabel: 'iPhone' });
  assert.equal(keystore.decryptPasskeyVaultEnvelope(env, secret, { expectedRpId: 'aegis-10f22.web.app' }).payload.mnemonic, ABANDON);
  assert.throws(() => keystore.decryptPasskeyVaultEnvelope({ ...env, deviceLabel: 'Tampered' }, secret), /authentication failed/i);
});
