'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');

const aegis = require('../index');
const { BitcoinApiClient } = require('../src/network/bitcoinApi');
const { SolanaRpcClient, SolanaRpcError } = require('../src/network/solanaRpc');
const { PAYMEGATE_20_METHODS, RampApiClient, buildMoonPayBuyUrl, buildMoonPaySellUrl, buildChangeNowExchangeUrl } = require('../src/network/rampApi');
const auth = require('../src/auth/appleGoogleAuth');
const { base64UrlEncode } = require('../src/crypto/hash');

const jsonResp = (body, status = 200) => ({
  ok: status >= 200 && status < 300,
  status,
  json: async () => body,
  text: async () => (typeof body === 'string' ? body : JSON.stringify(body)),
});

test('BitcoinApiClient Mempool->Blockstream failover, UTXOs, fees, TXs, and broadcast', async () => {
  const btcAddr = 'bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu';
  const stubFetch = async (url, init = {}) => {
    if (url.startsWith('https://mempool.space/api/address/') && !url.endsWith('/utxo') && !url.endsWith('/txs')) return jsonResp('timeout', 503);
    if (url.startsWith('https://blockstream.info/api/address/') && !url.endsWith('/utxo') && !url.endsWith('/txs')) {
      return jsonResp({ chain_stats: { funded_txo_sum: 250000, spent_txo_sum: 50000, tx_count: 3 }, mempool_stats: { funded_txo_sum: 10000, spent_txo_sum: 0, tx_count: 1 } });
    }
    if (url.endsWith('/utxo')) return jsonResp([{ txid: 'aa'.repeat(32), vout: 0, value: 200000, status: { confirmed: true, block_height: 880123 } }]);
    if (url.endsWith('/v1/fees/recommended')) return jsonResp({ fastestFee: 18, halfHourFee: 12, hourFee: 8, economyFee: 4, minimumFee: 2 });
    if (url.endsWith('/txs')) return jsonResp([{ txid: 'bb'.repeat(32), fee: 450, weight: 564, status: { confirmed: true, block_height: 880120 }, vin: [], vout: [{ scriptpubkey_address: btcAddr, value: 100000 }] }]);
    if (url.endsWith('/tx') && init.method === 'POST') return jsonResp('cc'.repeat(32), 200);
    return jsonResp({}, 404);
  };
  const api = new BitcoinApiClient({ fetchFn: stubFetch });
  const sum = await api.getAddressSummary(btcAddr);
  assert.equal(sum.totalSats, 210000);
  assert.equal(sum.provider, 'https://blockstream.info/api');
  assert.equal((await api.getAddressUtxos(btcAddr)).utxos[0].blockHeight, 880123);
  assert.equal((await api.getRecommendedFeeRates()).fastestFee, 18);
  assert.equal((await api.getAddressTransactions(btcAddr)).transactions[0].netSats, 100000);
  assert.equal((await api.broadcastTransaction('02000000'.padEnd(200, '0'))).txid, 'cc'.repeat(32));
});

test('SolanaRpcClient JSON-RPC 2.0 balance, blockhash, send, and error handling', async () => {
  const solAddr = 'HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk';
  const rpc = new SolanaRpcClient({
    fetchFn: async (_u, init) => {
      const { id, method } = JSON.parse(init.body);
      if (method === 'getHealth') return jsonResp({ jsonrpc: '2.0', id, result: 'ok' });
      if (method === 'getBalance') return jsonResp({ jsonrpc: '2.0', id, result: { context: { slot: 310000001 }, value: 2500000000 } });
      if (method === 'getLatestBlockhash') return jsonResp({ jsonrpc: '2.0', id, result: { value: { blockhash: '11111111111111111111111111111111', lastValidBlockHeight: 290000000 } } });
      if (method === 'sendTransaction') return jsonResp({ jsonrpc: '2.0', id, result: '5VERv8NMvzbJMEkV8xnrLkEaWRtSz9CosKDYjCJjBRnbJLgp8uirBgmQpjKhoR4tjF3ZpRzrFmBV6UjKdiSZkQUW' });
      return jsonResp({ jsonrpc: '2.0', id, error: { code: -32002, message: 'Simulation failed' } });
    },
  });
  assert.equal((await rpc.getHealth()).healthy, true);
  assert.equal((await rpc.getBalance(solAddr)).sol, 2.5);
  assert.equal((await rpc.getLatestBlockhash()).lastValidBlockHeight, 290000000);
  assert.ok((await rpc.sendTransaction('AQIDBA==')).explorerUrl.includes('blockchain.com'));
  await assert.rejects(() => rpc.simulateTransaction('AQIDBA=='), SolanaRpcError);
});

test('RampApiClient 20 PayMeGate methods, MoonPay Buy/Sell, ChangeNOW, and CoinGecko', async () => {
  assert.equal(PAYMEGATE_20_METHODS.length, 20);
  const btcAddr = 'bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu';
  const solAddr = 'HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk';
  assert.ok(buildMoonPayBuyUrl({ currencyCode: 'btc', walletAddress: btcAddr, baseCurrencyAmount: '75' }).includes(`walletAddress=${btcAddr}`));
  assert.throws(() => buildMoonPayBuyUrl({ currencyCode: 'btc', walletAddress: 'bad-addr' }), /Invalid Bitcoin/i);
  assert.ok(buildMoonPaySellUrl({ baseCurrencyCode: 'sol', refundWalletAddress: solAddr }).includes(`refundWalletAddress=${solAddr}`));
  assert.ok(buildChangeNowExchangeUrl({ from: 'btc', to: 'sol', amount: '0.01' }).includes('changenow.io/exchange'));

  const ramp = new RampApiClient({
    fetchFn: async (url, init = {}) => {
      if (url.endsWith('/v1/health')) return jsonResp({ ok: true });
      if (url.includes('/v1/payment-methods')) return jsonResp({ data: { paymentMethods: PAYMEGATE_20_METHODS } });
      if (url.endsWith('/v1/orders') && init.method === 'POST') {
        const b = JSON.parse(init.body);
        return jsonResp({ data: { orderUUID: 'ord_test_123', amount: b.amount, currency: b.currency, status: 'PENDING', checkoutUrl: 'https://checkout.paymegate.com/ord_test_123', paymentMethodsKeys: b.paymentMethodsKeys } });
      }
      if (url.includes('api.changenow.io')) return jsonResp({ estimatedAmount: 4.82, transactionSpeedForecast: '10-20' });
      if (url.includes('api.coingecko.com')) return jsonResp({ bitcoin: { usd: 96500, usd_24h_change: 2.4 }, solana: { usd: 205.5, usd_24h_change: 4.1 } });
      return jsonResp({}, 404);
    },
  });
  assert.equal((await ramp.checkRelayHealth()).ok, true);
  assert.equal((await ramp.getPaymentMethods()).count, 20);
  assert.equal((await ramp.createPayMeGateOrder({ amount: '50.00', currency: 'USD', paymentMethodsKeys: ['applepay', 'stripe'] })).orderUUID, 'ord_test_123');
  assert.equal((await ramp.getChangeNowEstimatedAmount({ fromCurrency: 'btc', toCurrency: 'sol', amount: 0.01 })).estimatedAmount, 4.82);
  assert.equal((await ramp.getLiveCryptoPrices()).btc.usd, 96500);
});

test('Apple JWT + RSA JWK, SHA-256 nonce, Google Identity Toolkit, WebAuthn Passkey, and index facade', async () => {
  const { rawNonce, sha256Nonce } = auth.generateAppleAuthNonce(32);
  const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const pubJwk = { ...publicKey.export({ format: 'jwk' }), kid: 'kid-1', alg: 'RS256' };
  const nowSec = Math.floor(Date.now() / 1000);
  const h = base64UrlEncode(JSON.stringify({ alg: 'RS256', kid: 'kid-1' }));
  const p = base64UrlEncode(JSON.stringify({ iss: 'https://appleid.apple.com', aud: 'com.aegis.wallet.apple', sub: '001234.abc.1234', nonce: sha256Nonce, iat: nowSec - 10, exp: nowSec + 600 }));
  const jwt = `${h}.${p}.${base64UrlEncode(crypto.sign('RSA-SHA256', Buffer.from(`${h}.${p}`, 'ascii'), privateKey))}`;

  assert.equal(auth.validateAppleIdentityToken(jwt, { rawNonce, nowSec }).valid, true);
  assert.equal(auth.validateAppleIdentityToken(jwt, { rawNonce: 'wrong-nonce-value-1234', nowSec }).valid, false);
  assert.equal(auth.verifyAppleJwtWithJwk(jwt, pubJwk), true);

  const idp = await auth.signInWithAppleViaGoogleIdentityToolkit({
    apiKey: 'ephemeral-unit-test-key',
    idToken: jwt,
    rawNonce,
    fetchFn: async () => jsonResp({ localId: 'uid_apple_01', providerId: 'apple.com', idToken: 'fb_tok', expiresIn: '3600' }),
  });
  assert.equal(idp.firebaseUid, 'uid_apple_01');

  const reg = auth.createPasskeyRegistrationOptions({ userName: 'alex@aegis.example', displayName: 'Alex' });
  assert.equal(reg.rp.id, 'aegis-10f22.web.app');
  assert.equal(auth.verifyClientData({ clientDataJSON: base64UrlEncode(JSON.stringify({ type: 'webauthn.create', challenge: reg.challenge, origin: 'https://aegis-10f22.web.app' })), expectedType: 'webauthn.create', expectedChallenge: reg.challenge }).valid, true);

  const credId = Buffer.from('aegis-cred-01');
  const credLen = Buffer.alloc(2);
  credLen.writeUInt16BE(credId.length, 0);
  const authData = Buffer.concat([crypto.createHash('sha256').update('aegis-10f22.web.app').digest(), Buffer.from([0x5d, 0, 0, 0, 5]), Buffer.alloc(16, 0xaa), credLen, credId, Buffer.from([0xa5, 1, 2])]);
  const parsed = auth.parseAuthenticatorData(authData, 'aegis-10f22.web.app');
  assert.equal(parsed.rpIdHashValid, true);
  assert.equal(parsed.signCount, 5);
  assert.equal(parsed.flags.userVerified, true);

  assert.ok(aegis.createReceiveWallet('bitcoin').address.startsWith('bc1q'));
  assert.ok(aegis.createReceiveWallet('solana').address.length >= 32);
  assert.ok(aegis.createReceiveWallet('ethereum').address.startsWith('0x'));
});
