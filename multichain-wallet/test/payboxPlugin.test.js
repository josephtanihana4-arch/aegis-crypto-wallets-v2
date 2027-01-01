'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {
  PAYBOX_APP_URL,
  PAYBOX_MCP_URL,
  getInstalledPayBoxManifest,
  buildGooglePayBuyUrl,
  buildApplePayBuyUrl,
  buildMoonPaySellUrl,
  callPayBoxMcpTool,
} = require('../src/plugins/payboxPlugin');

test('PayBox manifest matches official moonpay/paybox-plugin MCP server and rails', () => {
  const manifest = getInstalledPayBoxManifest();
  assert.equal(manifest.name, 'moonpay/paybox-plugin');
  assert.equal(manifest.appUrl, PAYBOX_APP_URL);
  assert.equal(manifest.mcpServer.url, PAYBOX_MCP_URL);
  assert.ok(manifest.paymentMethods.includes('google_pay'));
  assert.ok(manifest.paymentMethods.includes('apple_pay'));
  assert.ok(manifest.tools.includes('get_buy_link'));
});

test('Google Pay, Apple Pay, and MoonPay Sell URLs encode official query params', () => {
  const gpay = buildGooglePayBuyUrl({
    asset: 'BTC',
    walletAddress: 'bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4',
    fiatCurrency: 'USD',
    fiatAmount: '100',
  });
  assert.match(gpay, /currencyCode=btc/);
  assert.match(gpay, /paymentMethod=google_pay/);
  assert.match(gpay, /baseCurrencyAmount=100/);

  const apay = buildApplePayBuyUrl({
    asset: 'SOL',
    walletAddress: '11111111111111111111111111111111',
    fiatCurrency: 'GBP',
    fiatAmount: '75',
  });
  assert.match(apay, /currencyCode=sol/);
  assert.match(apay, /paymentMethod=apple_pay/);
  assert.match(apay, /baseCurrencyCode=gbp/);

  const sell = buildMoonPaySellUrl({
    asset: 'BTC',
    refundAddress: 'bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4',
    fiatCurrency: 'USD',
    fiatAmount: '250',
  });
  assert.match(sell, /^https:\/\/sell\.moonpay\.com\/v2\/sell\?/);
  assert.match(sell, /quoteCurrencyAmount=250/);
});

test('callPayBoxMcpTool fails closed without bearer token and parses live JSON-RPC response', async () => {
  await assert.rejects(
    () => callPayBoxMcpTool({ bearerToken: '', toolName: 'get_portfolio' }),
    /bearerToken is required/
  );

  const mockFetch = async (url, init) => {
    assert.equal(url, PAYBOX_MCP_URL);
    assert.equal(init.headers.Authorization, 'Bearer live-token');
    return {
      ok: true,
      status: 200,
      text: async () => JSON.stringify({ jsonrpc: '2.0', id: 1, result: { ok: true } }),
    };
  };

  const res = await callPayBoxMcpTool({
    bearerToken: 'live-token',
    toolName: 'get_portfolio',
    fetchImpl: mockFetch,
  });
  assert.equal(res.result.ok, true);
});
