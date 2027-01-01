'use strict';

const hash = require('./src/crypto/hash');
const bech32 = require('./src/crypto/bech32');
const secp256k1 = require('./src/crypto/secp256k1');
const bip39 = require('./src/crypto/bip39');
const bip32 = require('./src/crypto/bip32');
const keystore = require('./src/crypto/keystore');
const bitcoinAddress = require('./src/bitcoin/address');
const bitcoinTx = require('./src/bitcoin/transaction');
const psbt = require('./src/bitcoin/psbt');
const solanaTx = require('./src/solana/transaction');
const airgap = require('./src/airgap/protocol');
const bitcoinApi = require('./src/network/bitcoinApi');
const solanaRpc = require('./src/network/solanaRpc');
const rampApi = require('./src/network/rampApi');
const appleGoogleAuth = require('./src/auth/appleGoogleAuth');
const payboxPlugin = require('./src/plugins/payboxPlugin');

function createReceiveWallet(network = 'bitcoin', options = {}) {
  return restoreReceiveWallet(bip39.generateMnemonic(options.strengthBits === 256 ? 256 : 128), network, options);
}

function restoreReceiveWallet(mnemonic, network = 'bitcoin', options = {}) {
  if (!bip39.validateMnemonic(mnemonic)) throw new Error('Invalid BIP-39 mnemonic phrase');
  const net = String(network || 'bitcoin').toLowerCase();
  const chainNet = options.testnet ? 'testnet' : 'mainnet';
  const bundle = bip32.deriveAegisAccountBundle(mnemonic, { passphrase: options.passphrase || '', network: chainNet, accountIndex: options.accountIndex || 0, addressIndex: options.addressIndex || 0 });

  if (net === 'bitcoin' || net === 'btc') {
    return { network: 'bitcoin', mnemonic, address: bundle.bitcoin.receiveAddress, changeAddress: bundle.bitcoin.changeAddress, publicKey: bundle.bitcoin.receivePublicKeyHex, privateKey: bundle.bitcoin.receivePrivateKey.toString('hex'), wif: bitcoinAddress.privateKeyToWif(bundle.bitcoin.receivePrivateKey, chainNet, true), derivationPath: bundle.bitcoin.receivePath, zpub: bundle.bitcoin.zpub, masterFingerprint: bundle.masterFingerprint };
  }
  if (net === 'solana' || net === 'sol') {
    return { network: 'solana', mnemonic, address: bundle.solana.address, publicKey: bundle.solana.publicKeyHex, privateKey: bundle.solana.secretKey.toString('hex'), seedHex: bundle.solana.seed.toString('hex'), derivationPath: bundle.solana.path };
  }
  if (net === 'ethereum' || net === 'eth') {
    return { network: 'ethereum', mnemonic, address: bundle.ethereum.address, publicKey: bundle.ethereum.publicKeyHex, privateKey: `0x${bundle.ethereum.privateKey.toString('hex')}`, derivationPath: bundle.ethereum.path };
  }
  throw new Error(`Unsupported wallet network "${network}"`);
}

async function getLiveBalance({ address, network = 'bitcoin', rpcUrl = null, testnet = false, fetchFn = null }) {
  const net = String(network || 'bitcoin').toLowerCase();
  if (net === 'bitcoin' || net === 'btc') return new bitcoinApi.BitcoinApiClient({ network: testnet ? 'testnet' : 'mainnet', fetchFn: fetchFn || globalThis.fetch }).getAddressSummary(address);
  if (net === 'solana' || net === 'sol') return new solanaRpc.SolanaRpcClient({ rpcUrl: rpcUrl || undefined, fetchFn: fetchFn || globalThis.fetch }).getBalance(address);
  throw new Error(`Unsupported balance network "${network}"`);
}

async function getLatestMainnetBlockhashes({ fetchFn = null } = {}) {
  const btcClient = new bitcoinApi.BitcoinApiClient({ fetchFn: fetchFn || globalThis.fetch });
  const solClient = new solanaRpc.SolanaRpcClient({ fetchFn: fetchFn || globalThis.fetch });
  const [btcTip, solBh, solSlot] = await Promise.all([btcClient.getLatestBlock(), solClient.getLatestBlockhash(), solClient.getSlot()]);
  return { btcHeight: btcTip.height, btcBlockhash: btcTip.hash, solSlot: solSlot.slot, solBlockhash: solBh.blockhash, solLastValidBlockHeight: solBh.lastValidBlockHeight };
}

module.exports = {
  createReceiveWallet, restoreReceiveWallet, deriveAegisAccountBundle: bip32.deriveAegisAccountBundle, getLiveBalance, getLatestMainnetBlockhashes,
  crypto: { hash, bech32, secp256k1, bip39, bip32, keystore },
  bitcoin: { address: bitcoinAddress, transaction: bitcoinTx, psbt },
  solana: { transaction: solanaTx },
  airgap,
  network: { bitcoinApi, solanaRpc, rampApi },
  auth: { appleGoogleAuth },
  plugins: { payboxPlugin },
  hash, bech32, secp256k1, bip39, bip32, keystore, bitcoinAddress, bitcoinTx, psbt, solanaTx, bitcoinApi, solanaRpc, rampApi, appleGoogleAuth, payboxPlugin,
};
