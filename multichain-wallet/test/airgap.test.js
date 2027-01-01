'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const bip32 = require('../src/crypto/bip32');
const hash = require('../src/crypto/hash');
const btcAddr = require('../src/bitcoin/address');
const btcTx = require('../src/bitcoin/transaction');
const { Psbt } = require('../src/bitcoin/psbt');
const sol = require('../src/solana/transaction');
const airgap = require('../src/airgap/protocol');

const ABANDON = 'abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about';

test('Air-Gap Watch Pairing, PSBT, and Solana payloads round-trip', () => {
  const b = bip32.deriveAegisAccountBundle(ABANDON, { network: 'mainnet' });
  const watchQr = airgap.encodeWatchPairing({ label: 'Cold Vault', btcMasterFingerprint: b.masterFingerprint, btcAccountZpub: b.bitcoin.zpub, btcReceiveAddress0: b.bitcoin.receiveAddress, solanaAddress: b.solana.address });
  assert.equal(airgap.decodeAirGapPayload(watchQr).data.btcAccountZpub, b.bitcoin.zpub);

  const tx = new btcTx.BitcoinTransaction().addInput({ txid: 'cc'.repeat(32), vout: 0 }).addOutput({ address: b.bitcoin.receiveAddress, value: 50000n });
  const psbtBytes = Psbt.fromTransaction(tx).updateInput(0, { witnessUtxo: { value: 52000n, scriptPubKey: btcAddr.addressToScriptPubKey(b.bitcoin.receiveAddress).scriptPubKey } }).toBuffer();
  assert.deepEqual(airgap.decodeAirGapPayload(airgap.encodeUnsignedPsbt(psbtBytes)).psbtBytes, psbtBytes);
  assert.deepEqual(airgap.decodeAirGapPayload(psbtBytes.toString('base64')).psbtBytes, psbtBytes);

  const kp = sol.SolanaKeypair.fromSeed(b.solana.seed);
  const dest = sol.SolanaKeypair.fromSeed(hash.sha256('aegis-sol-dest'));
  const solTx = new sol.SolanaTransaction({ feePayer: kp.publicKey, recentBlockhash: hash.base58Encode(hash.sha256('bh')) })
    .add(sol.createSystemTransferInstruction(kp.publicKey, dest.publicKey, 1_000_000n));
  assert.deepEqual(airgap.decodeAirGapPayload(airgap.encodeUnsignedSolana(solTx.serializeMessage(), kp.address)).messageBytes, solTx.serializeMessage());
  solTx.sign(kp);
  const decSigned = airgap.decodeAirGapPayload(airgap.encodeSignedSolana(solTx.serialize(), kp.address));
  assert.equal(sol.SolanaTransaction.deserialize(decSigned.wireBytes).verifySignatures(), true);
});

test('Offline Cold Vault On-Ramp & Off-Ramp Ed25519 proofs verify and reject tampering', () => {
  const b = bip32.deriveAegisAccountBundle(ABANDON, { network: 'mainnet' });
  const kp = sol.SolanaKeypair.fromSeed(b.solana.seed);

  const on = airgap.signColdOnRampProof({ btcMasterFingerprint: b.masterFingerprint, btcAddress: b.bitcoin.receiveAddress, solanaAddress: kp.address, targetAsset: 'BTC', preferredProviderKey: 'applepay', amountDecimal: '50.00' }, kp);
  assert.equal(airgap.decodeAirGapPayload(airgap.encodeColdOnRamp(on)).proofValid, true);
  assert.equal(airgap.verifyColdOnRampProof({ ...on, amountDecimal: '5000.00' }), false);

  const off = airgap.signColdOffRampProof({ btcMasterFingerprint: b.masterFingerprint, btcAddress: b.bitcoin.receiveAddress, solanaAddress: kp.address, sellAsset: 'SOL', fiatAmountTarget: '450.00', preferredProviderKey: 'paypal' }, kp);
  assert.equal(airgap.decodeAirGapPayload(airgap.encodeColdOffRamp(off)).proofValid, true);
  assert.equal(airgap.verifyColdOffRampProof({ ...off, preferredProviderKey: 'stripe' }), false);
});

test('Multipart QR AEGISF2 (CRC32+SHA-256) and AEGISF v1 reassemble out-of-order', () => {
  const big = `AEGIS-PSBT-U:${'AegisAirGapFramePayload0123456789'.repeat(40)}`;
  const f2 = airgap.encodeMultipartQrFrames(big, { version: 2, chunkSize: 280 });
  assert.ok(f2.length >= 4 && f2[0].startsWith('AEGISF2:'));

  const col = new airgap.MultiFrameQrCollector();
  let last = null;
  for (const frame of [f2[2], f2[0], f2[2], ...f2.slice(3), f2[1]]) last = col.feed(frame);
  assert.equal(last.checksumVerified, true);
  assert.equal(last.completedPayload, big);
  assert.throws(() => new airgap.MultiFrameQrCollector().feed(`${f2[0].slice(0, -2)}XX`), /CRC32 mismatch/i);

  const f1 = airgap.encodeMultipartQrFrames(big, { version: 1, chunkSize: 380 });
  const c1 = new airgap.MultiFrameQrCollector();
  let last1 = null;
  for (const frame of f1.slice().reverse()) last1 = c1.feed(frame);
  assert.equal(last1.completedPayload, big);
});

test('BIP-21, Solana Pay URIs, and $0.0001 USD Fee Policy dust/rent rules', () => {
  const btc = 'bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu';
  const solAddr = 'HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk';
  const pBtc = airgap.parsePaymentUri(airgap.buildBitcoinPaymentUri({ address: btc, amountBtc: '0.025', label: 'Aegis', message: 'Inv42' }));
  assert.equal(pBtc.asset, 'BTC');
  assert.equal(pBtc.amountDecimal, '0.025');
  assert.equal(pBtc.memo, 'Inv42');

  const pSol = airgap.parsePaymentUri(airgap.buildSolanaPayUri({ address: solAddr, amountSol: '1.75', memo: 'Ord99' }));
  assert.equal(pSol.asset, 'SOL');
  assert.equal(pSol.amountDecimal, '1.75');
  assert.equal(pSol.memo, 'Ord99');
  assert.throws(() => airgap.parsePaymentUri('invalid:address'), /Unrecognized/i);

  const btcFee = airgap.calculateBitcoinServiceFee(95000, btc);
  assert.equal(btcFee.appliedOnChain, false);
  assert.equal(btcFee.dustLimitSats, 294);
  assert.equal(airgap.calculateSolanaServiceFee(180, solAddr, 0n).appliedOnChain, false);
  assert.equal(airgap.calculateSolanaServiceFee(180, solAddr, 2_000_000n).appliedOnChain, true);
});
