const multichainWallet = require('multichain-crypto-wallet');
const blockhash = require('blockhash-core');
const bitcoin = require('bitcoinjs-lib');
const solanaWeb3 = require('@solana/web3.js');

/**
 * Real multi-chain Receive, Send & Blockhash module powered by
 * `multichain-crypto-wallet` + `blockhash-core` + live Blockchain.com Explorer API (zero simulation).
 */

function createReceiveWallet(network = 'bitcoin') {
  return multichainWallet.createWallet({ network });
}

function restoreReceiveWallet(mnemonic, network = 'bitcoin') {
  return multichainWallet.generateWalletFromMnemonic({ mnemonic, network });
}

async function getLiveBalance({ address, network = 'solana', rpcUrl }) {
  return multichainWallet.getBalance({ address, network, rpcUrl });
}

async function sendCrypto({ recipientAddress, amount, network = 'solana', privateKey, rpcUrl, gasPrice }) {
  return multichainWallet.transfer({
    recipientAddress,
    amount,
    network,
    privateKey,
    rpcUrl,
    gasPrice,
  });
}

async function getLatestMainnetBlockhashes() {
  const [btcRes, solRes] = await Promise.all([
    fetch('https://api.blockchain.info/explorer-gateway-kt/btc/blocks', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ network: 'BTC', limit: 1 }),
    }).then((r) => r.json()),
    fetch('https://api.blockchain.info/explorer-gateway-kt/sol/blocks', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ network: 'SOL', limit: 1 }),
    }).then((r) => r.json()),
  ]);
  return {
    btcHeight: btcRes.currentHeight,
    btcBlockhash: btcRes.blocks?.[0]?.hash || null,
    solSlot: solRes.currentBlockId,
    solBlockhash: solRes.blocks?.[0]?.hash || null,
  };
}

module.exports = {
  createReceiveWallet,
  restoreReceiveWallet,
  getLiveBalance,
  sendCrypto,
  getLatestMainnetBlockhashes,
  blockhash,
  bitcoin,
  solanaWeb3,
};
