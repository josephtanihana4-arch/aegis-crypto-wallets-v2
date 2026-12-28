const assert = require('assert');
const { createReceiveWallet } = require('./index');

const btc = createReceiveWallet('bitcoin');
assert(btc.address && btc.address.length > 20, 'Expected real Bitcoin receive address');

const sol = createReceiveWallet('solana');
assert(sol.address && sol.address.length > 30, 'Expected real Solana receive address');

const eth = createReceiveWallet('ethereum');
assert(eth.address && eth.address.startsWith('0x'), 'Expected real Ethereum receive address');

console.log('MULTICHAIN_WALLET_OK', {
  btc: btc.address,
  sol: sol.address,
  eth: eth.address,
});
