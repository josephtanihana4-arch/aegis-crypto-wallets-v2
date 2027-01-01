'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const bip39 = require('../src/crypto/bip39');
const hash = require('../src/crypto/hash');
const sol = require('../src/solana/transaction');

const ABANDON = 'abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about';
const BLOCKHASH = hash.base58Encode(hash.sha256('aegis-solana-blockhash'));

test('Solana compact-u16 boundary values', () => {
  for (const [val, hex] of [[0, '00'], [127, '7f'], [128, '8001'], [16383, 'ff7f'], [16384, '808001'], [65535, 'ffff03']]) {
    const enc = sol.encodeCompactU16(val);
    assert.equal(enc.toString('hex'), hex);
    assert.equal(sol.decodeCompactU16(enc, 0).value, val);
  }
  assert.throws(() => sol.encodeCompactU16(-1), RangeError);
  assert.throws(() => sol.encodeCompactU16(65536), RangeError);
});

test('SolanaKeypair SLIP-0010 derivation and Ed25519 signing', () => {
  const kp = sol.SolanaKeypair.fromBip39Seed(bip39.mnemonicToSeedSync(ABANDON));
  assert.equal(kp.address, 'HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk');
  assert.equal(sol.isValidSolanaAddress(kp.address), true);
  assert.equal(sol.isValidSolanaAddress('bad!key'), false);
  assert.equal(sol.SolanaKeypair.fromSecretKey(kp.secretKey).address, kp.address);
  const msg = Buffer.from('Aegis Cold Vault proof');
  const sig = kp.sign(msg);
  assert.equal(kp.verify(msg, sig), true);
  assert.equal(kp.verify(Buffer.from('tampered'), sig), false);
});

test('Solana SystemProgram Transfer + Memo + ComputeBudget wire round-trip', () => {
  const sender = sol.SolanaKeypair.fromSeed(hash.sha256('sol-sender'));
  const recipient = sol.SolanaKeypair.fromSeed(hash.sha256('sol-recipient'));
  const tx = new sol.SolanaTransaction({ feePayer: sender.publicKey, recentBlockhash: BLOCKHASH }).add(
    sol.createSetComputeUnitLimitInstruction(200_000),
    sol.createSetComputeUnitPriceInstruction(5_000n),
    sol.createSystemTransferInstruction(sender.publicKey, recipient.publicKey, 1_500_000_000n),
    sol.createMemoInstruction('Aegis Mainnet Transfer', [sender.publicKey]),
  ).sign(sender);

  const decoded = sol.SolanaTransaction.fromBase64(tx.toBase64());
  assert.equal(decoded.verifySignatures(), true);
  const info = decoded.inspect();
  assert.equal(info.instructions[2].lamports, '1500000000');
  assert.equal(info.instructions[3].memo, 'Aegis Mainnet Transfer');

  const raw = Buffer.from(tx.toBase64(), 'base64');
  raw[raw.length - 1] ^= 0x01;
  assert.equal(sol.SolanaTransaction.deserialize(raw).verifySignatures(), false);
});

test('Solana multi-signer canonical ordering and offline dual signing', () => {
  const payer = sol.SolanaKeypair.fromSeed(hash.sha256('sol-payer'));
  const co = sol.SolanaKeypair.fromSeed(hash.sha256('sol-cosigner'));
  const recv = sol.SolanaKeypair.fromSeed(hash.sha256('sol-receiver'));
  const tx = new sol.SolanaTransaction({ feePayer: payer.publicKey, recentBlockhash: BLOCKHASH }).add(
    sol.createSystemTransferInstruction(co.publicKey, recv.publicKey, 2_000_000n),
    sol.createMemoInstruction('Dual-signed transfer', [co.publicKey]),
  );
  const msg = tx.serializeMessage();
  tx.addSignature(payer.publicKey, payer.sign(msg));
  assert.equal(tx.verifySignatures(), false);
  tx.addSignature(co.publicKey, co.sign(msg));
  assert.equal(sol.SolanaTransaction.deserialize(tx.serialize()).verifySignatures(), true);
});
