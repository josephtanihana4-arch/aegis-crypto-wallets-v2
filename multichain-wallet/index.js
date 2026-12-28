const multichainWallet = require('multichain-crypto-wallet');

/**
 * Real multi-chain Receive & Send module powered by `multichain-crypto-wallet` (zero simulation).
 * Supports Bitcoin (bitcoin), Solana (solana), Ethereum (ethereum), and EVM networks.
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

module.exports = {
  createReceiveWallet,
  restoreReceiveWallet,
  getLiveBalance,
  sendCrypto,
};
