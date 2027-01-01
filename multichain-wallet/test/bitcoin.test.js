'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const hash = require('../src/crypto/hash');
const secp256k1 = require('../src/crypto/secp256k1');
const bip32 = require('../src/crypto/bip32');
const btcAddr = require('../src/bitcoin/address');
const btcTx = require('../src/bitcoin/transaction');
const { Psbt } = require('../src/bitcoin/psbt');

const ABANDON = 'abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about';

test('Bitcoin Mainnet/Testnet P2PKH, P2SH, P2WPKH, P2WSH, P2TR & WIF codecs', () => {
  const priv = hash.sha256('aegis-btc-address-key');
  const pub = secp256k1.getPublicKey(priv, true);
  const cases = [
    [btcAddr.p2pkhAddress(pub, 'mainnet'), 'P2PKH'],
    [btcAddr.p2shP2wpkhAddress(pub, 'mainnet'), 'P2SH'],
    [btcAddr.p2wpkhAddress(pub, 'mainnet'), 'P2WPKH'],
    [btcAddr.p2wshAddress(btcAddr.buildP2PKHScript(hash.hash160(pub)), 'mainnet'), 'P2WSH'],
    [btcAddr.p2trAddress(pub, 'mainnet'), 'P2TR'],
  ];
  for (const [addr, type] of cases) {
    const parsed = btcAddr.addressToScriptPubKey(addr, 'mainnet');
    assert.equal(parsed.type, type);
    assert.equal(btcAddr.scriptPubKeyToAddress(parsed.scriptPubKey, 'mainnet'), addr);
    assert.equal(btcAddr.isValidMainnetAddress(addr), true);
  }
  const tbTr = btcAddr.p2trAddress(pub, 'testnet');
  assert.ok(tbTr.startsWith('tb1p'));
  assert.equal(btcAddr.isValidBitcoinAddress(tbTr, 'testnet'), true);
  assert.equal(btcAddr.isValidMainnetAddress(tbTr), false);
  assert.deepEqual(btcAddr.wifToPrivateKey(btcAddr.privateKeyToWif(priv, 'mainnet', true)).privateKey, priv);
  assert.equal(btcAddr.classifyScriptPubKey(btcAddr.buildOpReturnScript('AEGIS')), 'OP_RETURN');
});

test('Bitcoin VarInt, fee estimator, and UTXO coin selection', () => {
  for (const n of [0, 252, 253, 65535, 65536, 0x12345678]) {
    const enc = btcTx.encodeVarInt(n);
    assert.equal(btcTx.decodeVarInt(enc, 0).value, n);
  }
  const est = btcTx.estimateFeeSats(['P2WPKH', 'P2WPKH'], ['P2WPKH', 'P2WPKH'], 12);
  assert.equal(est.feeSats, est.vbytes * 12);

  const targetAddr = 'bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu';
  const utxos = [
    { txid: '11'.repeat(32), vout: 0, value: 100000, type: 'P2WPKH' },
    { txid: '22'.repeat(32), vout: 1, value: 51100, type: 'P2WPKH' },
    { txid: '33'.repeat(32), vout: 0, value: 25000, type: 'P2WPKH' },
  ];
  const bnb = btcTx.selectUtxos({ utxos, targets: [{ address: targetAddr, value: 50000 }], feeRateSatPerVb: 10 });
  assert.equal(bnb.strategyUsed, 'branch-and-bound');
  assert.equal(bnb.changeAmount, 0n);

  const chg = btcTx.selectUtxos({ utxos, targets: [{ address: targetAddr, value: 60000 }], feeRateSatPerVb: 5, strategy: 'largest-first' });
  assert.ok(chg.changeAmount > 294n);
  assert.equal(chg.inputTotal, chg.outputTotal + chg.changeAmount + chg.fee);
  assert.throws(() => btcTx.selectUtxos({ utxos, targets: [{ address: targetAddr, value: 100 }], feeRateSatPerVb: 5 }), /dust/i);
  assert.throws(() => btcTx.selectUtxos({ utxos, targets: [{ address: targetAddr, value: 9999999 }], feeRateSatPerVb: 5 }), /Insufficient funds/i);
});

test('Bitcoin SegWit v0 transaction signing, BIP-143 verify, and hex round-trip', () => {
  const b = bip32.deriveAegisAccountBundle(ABANDON, { network: 'mainnet' });
  const spk = btcAddr.addressToScriptPubKey(b.bitcoin.receiveAddress).scriptPubKey;
  const tx = new btcTx.BitcoinTransaction({ version: 2, locktime: 850000 })
    .addInput({ txid: 'a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90', vout: 0 })
    .addOutput({ address: 'bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4', value: 75000n })
    .addOutput({ address: b.bitcoin.changeAddress, value: 23500n });

  tx.signP2WPKHInput(0, b.bitcoin.receivePrivateKey, 100000n);
  assert.equal(tx.verifyP2WPKHInput(0, 100000n, spk), true);
  assert.equal(tx.verifyP2WPKHInput(0, 99999n, spk), false);

  const parsed = btcTx.BitcoinTransaction.fromHex(tx.toHex(true));
  assert.equal(parsed.txid(), tx.txid());
  assert.notEqual(parsed.txid(), parsed.wtxid());
  assert.equal(parsed.verifyP2WPKHInput(0, 100000n, spk), true);
});

test('BIP-174 PSBT multi-input sign, combine, finalize, and extractTransaction', () => {
  const b0 = bip32.deriveAegisAccountBundle(ABANDON, { network: 'mainnet', addressIndex: 0 });
  const b1 = bip32.deriveAegisAccountBundle(ABANDON, { network: 'mainnet', addressIndex: 1 });
  const spk0 = btcAddr.addressToScriptPubKey(b0.bitcoin.receiveAddress).scriptPubKey;
  const spk1 = btcAddr.addressToScriptPubKey(b1.bitcoin.receiveAddress).scriptPubKey;

  const unsigned = new btcTx.BitcoinTransaction()
    .addInput({ txid: 'aa'.repeat(32), vout: 0 })
    .addInput({ txid: 'bb'.repeat(32), vout: 2 })
    .addOutput({ address: 'bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0', value: 180000n })
    .addOutput({ address: b0.bitcoin.changeAddress, value: 17500n });

  const b64 = Psbt.fromTransaction(unsigned)
    .updateInput(0, { witnessUtxo: { value: 120000n, scriptPubKey: spk0 }, bip32Derivation: [{ pubkey: Buffer.from(b0.bitcoin.receivePublicKeyHex, 'hex'), masterFingerprint: b0.masterFingerprint, path: b0.bitcoin.receivePath }] })
    .updateInput(1, { witnessUtxo: { value: 80000n, scriptPubKey: spk1 }, bip32Derivation: [{ pubkey: Buffer.from(b1.bitcoin.receivePublicKeyHex, 'hex'), masterFingerprint: b1.masterFingerprint, path: b1.bitcoin.receivePath }] })
    .toBase64();
  assert.ok(b64.startsWith('cHNidP'));

  const pA = Psbt.fromBase64(b64).signInput(0, b0.bitcoin.receivePrivateKey);
  const pB = Psbt.fromBase64(b64).signInput(1, b1.bitcoin.receivePrivateKey);
  const combined = Psbt.fromBase64(pA.toBase64()).combine(Psbt.fromBase64(pB.toBase64()));
  assert.equal(combined.validateSignaturesOfAllInputs(), true);
  assert.equal(combined.inspect('mainnet').feeSats, '2500');

  combined.finalizeAllInputs();
  const extracted = Psbt.fromBase64(combined.toBase64()).extractTransaction();
  assert.equal(extracted.verifyP2WPKHInput(0, 120000n, spk0), true);
  assert.equal(extracted.verifyP2WPKHInput(1, 80000n, spk1), true);
  assert.equal(extracted.txid(), unsigned.txid());
});
