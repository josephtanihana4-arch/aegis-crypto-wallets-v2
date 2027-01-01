'use strict';

/**
 * Official MoonPay PayBox Plugin + Google Pay + Apple Pay Connector for Aegis Multichain SDK.
 * Mirrors https://github.com/moonpay/paybox-plugin (`https://api.paybox.sh/mcp`) with zero simulation.
 */

const PAYBOX_APP_URL = 'https://paybox.sh';
const PAYBOX_MCP_URL = 'https://api.paybox.sh/mcp';
const PAYBOX_DOCS_URL = 'https://docs.paybox.sh';
const MOONPAY_BUY_BASE = 'https://buy.moonpay.com/v2/buy';
const MOONPAY_SELL_BASE = 'https://sell.moonpay.com/v2/sell';

const SUPPORTED_PAYMENT_METHODS = Object.freeze([
  'google_pay',
  'apple_pay',
  'credit_debit_card',
  'paybox_wallet',
]);

const PAYBOX_MCP_TOOLS = Object.freeze([
  'list_credentials',
  'get_portfolio',
  'request_swap',
  'request_transfer',
  'request_payment',
  'request_wallet_sign',
  'request_secret',
  'get_buy_link',
  'discover_services',
  'pay_x402',
  'use_service',
  'discover_plugins',
  'use_plugin',
  'get_request',
]);

function getInstalledPayBoxManifest() {
  return {
    name: 'moonpay/paybox-plugin',
    appUrl: PAYBOX_APP_URL,
    mcpServer: {
      type: 'http',
      url: PAYBOX_MCP_URL,
    },
    docsUrl: PAYBOX_DOCS_URL,
    paymentMethods: [...SUPPORTED_PAYMENT_METHODS],
    tools: [...PAYBOX_MCP_TOOLS],
  };
}

function buildMoonPayPaymentUrl({
  asset = 'btc',
  walletAddress = '',
  fiatCurrency = 'usd',
  fiatAmount = '',
  paymentMethod = 'google_pay',
} = {}) {
  const code = String(asset).trim().toLowerCase();
  if (code !== 'btc' && code !== 'sol') {
    throw new Error(`Unsupported asset "${asset}". Expected "btc" or "sol".`);
  }
  const method = String(paymentMethod || '').trim().toLowerCase();
  if (method && !['google_pay', 'apple_pay', 'credit_debit_card'].includes(method)) {
    throw new Error(`Unsupported MoonPay paymentMethod "${paymentMethod}".`);
  }
  const u = new URL(MOONPAY_BUY_BASE);
  u.searchParams.set('currencyCode', code);
  u.searchParams.set('baseCurrencyCode', String(fiatCurrency || 'usd').trim().toLowerCase());
  if (walletAddress && String(walletAddress).trim()) {
    u.searchParams.set('walletAddress', String(walletAddress).trim());
  }
  if (Number(fiatAmount) > 0) {
    u.searchParams.set('baseCurrencyAmount', String(fiatAmount).trim());
  }
  if (method) {
    u.searchParams.set('paymentMethod', method);
  }
  u.searchParams.set('theme', 'dark');
  return u.toString();
}

function buildGooglePayBuyUrl(opts = {}) {
  return buildMoonPayPaymentUrl({ ...opts, paymentMethod: 'google_pay' });
}

function buildApplePayBuyUrl(opts = {}) {
  return buildMoonPayPaymentUrl({ ...opts, paymentMethod: 'apple_pay' });
}

function buildMoonPaySellUrl({
  asset = 'btc',
  refundAddress = '',
  fiatCurrency = 'usd',
  fiatAmount = '',
} = {}) {
  const code = String(asset).trim().toLowerCase();
  if (code !== 'btc' && code !== 'sol') {
    throw new Error(`Unsupported asset "${asset}". Expected "btc" or "sol".`);
  }
  const u = new URL(MOONPAY_SELL_BASE);
  u.searchParams.set('baseCurrencyCode', code);
  u.searchParams.set('quoteCurrencyCode', String(fiatCurrency || 'usd').trim().toLowerCase());
  if (refundAddress && String(refundAddress).trim()) {
    u.searchParams.set('refundWalletAddress', String(refundAddress).trim());
  }
  if (Number(fiatAmount) > 0) {
    u.searchParams.set('quoteCurrencyAmount', String(fiatAmount).trim());
  }
  u.searchParams.set('theme', 'dark');
  return u.toString();
}

async function callPayBoxMcpTool({
  bearerToken,
  toolName,
  arguments: args = {},
  endpoint = PAYBOX_MCP_URL,
  fetchImpl = globalThis.fetch,
} = {}) {
  const token = String(bearerToken || '').trim();
  if (!token) {
    throw new Error('PayBox OAuth bearerToken is required (zero simulation).');
  }
  if (!toolName || !String(toolName).trim()) {
    throw new Error('PayBox MCP toolName is required.');
  }
  const res = await fetchImpl(endpoint, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'application/json, text/event-stream',
      Authorization: `Bearer ${token}`,
    },
    body: JSON.stringify({
      jsonrpc: '2.0',
      id: 1,
      method: 'tools/call',
      params: {
        name: String(toolName).trim(),
        arguments: args,
      },
    }),
  });
  const text = await res.text();
  if (!res.ok) {
    throw new Error(`PayBox MCP HTTP ${res.status}: ${text}`);
  }
  return JSON.parse(text);
}

module.exports = {
  PAYBOX_APP_URL,
  PAYBOX_MCP_URL,
  PAYBOX_DOCS_URL,
  SUPPORTED_PAYMENT_METHODS,
  PAYBOX_MCP_TOOLS,
  getInstalledPayBoxManifest,
  buildMoonPayPaymentUrl,
  buildGooglePayBuyUrl,
  buildApplePayBuyUrl,
  buildMoonPaySellUrl,
  callPayBoxMcpTool,
};
