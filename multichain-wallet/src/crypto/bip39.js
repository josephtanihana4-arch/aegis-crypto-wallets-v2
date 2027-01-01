'use strict';

const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { sha256, pbkdf2Sha512, pbkdf2Sha512Sync, toBuffer } = require('./hash');

const VALID_ENTROPY_BITS = new Set([128, 160, 192, 224, 256]);
const VALID_WORD_COUNTS = new Set([12, 15, 18, 21, 24]);

let cachedWordlist = null;
let cachedWordIndex = null;

function loadWordlist(customPath = null) {
  if (!customPath && cachedWordlist) return cachedWordlist;
  const root = path.resolve(__dirname, '..', '..', '..');
  const candidates = customPath ? [customPath] : [
    path.join(root, 'ios-app', 'Resources', 'bip39_english.txt'),
    path.join(root, 'crypto-core', 'src', 'main', 'resources', 'bip39', 'english.txt'),
    path.resolve(__dirname, '..', '..', 'data', 'bip39_english.txt'),
  ];
  const found = candidates.find((p) => fs.existsSync(p));
  if (!found) throw new Error(`BIP-39 English wordlist not found in: ${candidates.join(', ')}`);
  const words = fs.readFileSync(found, 'utf8').split(/\r?\n/).map((w) => w.trim()).filter(Boolean);
  if (words.length !== 2048) throw new Error(`Invalid BIP-39 wordlist (${words.length} words)`);
  if (!customPath) {
    cachedWordlist = Object.freeze(words);
    cachedWordIndex = new Map(words.map((w, i) => [w, i]));
    return cachedWordlist;
  }
  return Object.freeze(words);
}

function getWordIndexMap(wordlist = null) {
  if (!wordlist) { if (!cachedWordIndex) loadWordlist(); return cachedWordIndex; }
  return new Map(wordlist.map((w, i) => [w, i]));
}

function normalizeMnemonic(mnemonic) {
  if (typeof mnemonic !== 'string') throw new TypeError('Mnemonic must be a string');
  return mnemonic.normalize('NFKD').trim().toLowerCase().replace(/\s+/g, ' ');
}

const bytesToBits = (buf) => Array.from(buf, (b) => b.toString(2).padStart(8, '0')).join('');
function bitsToBytes(bits) {
  const out = Buffer.alloc(bits.length / 8);
  for (let i = 0; i < out.length; i += 1) out[i] = parseInt(bits.slice(i * 8, i * 8 + 8), 2);
  return out;
}

function generateEntropy(strengthBits = 128) {
  if (!VALID_ENTROPY_BITS.has(strengthBits)) throw new RangeError(`Invalid entropy strength ${strengthBits}`);
  return crypto.randomBytes(strengthBits / 8);
}

function entropyToMnemonic(entropyInput, wordlist = null) {
  const entropy = typeof entropyInput === 'string' ? Buffer.from(entropyInput.trim().replace(/^0x/i, ''), 'hex') : toBuffer(entropyInput);
  if (!VALID_ENTROPY_BITS.has(entropy.length * 8)) throw new RangeError(`Invalid entropy length ${entropy.length}B`);
  const words = wordlist || loadWordlist();
  const bits = bytesToBits(entropy) + bytesToBits(sha256(entropy)).slice(0, (entropy.length * 8) / 32);
  const out = [];
  for (let i = 0; i < bits.length; i += 11) out.push(words[parseInt(bits.slice(i, i + 11), 2)]);
  return out.join(' ');
}

function mnemonicToEntropy(mnemonic, wordlist = null) {
  const tokens = normalizeMnemonic(mnemonic).split(' ').filter(Boolean);
  if (!VALID_WORD_COUNTS.has(tokens.length)) throw new Error(`Invalid word count ${tokens.length}`);
  const idxMap = getWordIndexMap(wordlist);
  let bits = '';
  for (let i = 0; i < tokens.length; i += 1) {
    const idx = idxMap.get(tokens[i]);
    if (idx === undefined) throw new Error(`Unknown BIP-39 word "${tokens[i]}"`);
    bits += idx.toString(2).padStart(11, '0');
  }
  const divider = Math.floor((bits.length * 32) / 33);
  const entropy = bitsToBytes(bits.slice(0, divider));
  const checksum = bits.slice(divider);
  if (checksum !== bytesToBits(sha256(entropy)).slice(0, checksum.length)) throw new Error('Invalid BIP-39 checksum');
  return entropy;
}

function validateMnemonic(mnemonic, wordlist = null) {
  try { mnemonicToEntropy(mnemonic, wordlist); return true; } catch { return false; }
}

function inspectMnemonic(mnemonic, wordlist = null) {
  try {
    const words = normalizeMnemonic(mnemonic).split(' ').filter(Boolean);
    const idxMap = getWordIndexMap(wordlist);
    const unknownWords = words.map((w, i) => (idxMap.has(w) ? null : { index: i + 1, word: w })).filter(Boolean);
    if (!VALID_WORD_COUNTS.has(words.length) || unknownWords.length) {
      return { valid: false, wordCount: words.length, unknownWords, checksumValid: false };
    }
    const entropy = mnemonicToEntropy(words.join(' '), wordlist);
    return { valid: true, wordCount: words.length, entropyBits: entropy.length * 8, checksumBits: (entropy.length * 8) / 32, entropyHex: entropy.toString('hex'), unknownWords: [], checksumValid: true };
  } catch (err) { return { valid: false, wordCount: 0, unknownWords: [], checksumValid: false, error: err.message }; }
}

const generateMnemonic = (strengthBits = 128, wordlist = null) => entropyToMnemonic(generateEntropy(strengthBits), wordlist);

function mnemonicToSeedSync(mnemonic, passphrase = '') {
  return pbkdf2Sha512Sync(Buffer.from(normalizeMnemonic(mnemonic), 'utf8'), Buffer.from(`mnemonic${String(passphrase || '').normalize('NFKD')}`, 'utf8'), 2048, 64);
}

async function mnemonicToSeed(mnemonic, passphrase = '') {
  return pbkdf2Sha512(Buffer.from(normalizeMnemonic(mnemonic), 'utf8'), Buffer.from(`mnemonic${String(passphrase || '').normalize('NFKD')}`, 'utf8'), 2048, 64);
}

function suggestWords(prefix, maxResults = 8, wordlist = null) {
  const p = String(prefix || '').trim().toLowerCase();
  if (!p) return [];
  return (wordlist || loadWordlist()).filter((w) => w.startsWith(p)).slice(0, maxResults);
}

function maskMnemonic(mnemonic) {
  const t = normalizeMnemonic(mnemonic).split(' ').filter(Boolean);
  return t.length <= 2 ? '***' : `${t[0]} ${'•••• '.repeat(t.length - 2).trim()} ${t[t.length - 1]}`;
}

module.exports = { VALID_ENTROPY_BITS, VALID_WORD_COUNTS, loadWordlist, normalizeMnemonic, generateEntropy, entropyToMnemonic, mnemonicToEntropy, validateMnemonic, inspectMnemonic, generateMnemonic, mnemonicToSeedSync, mnemonicToSeed, suggestWords, maskMnemonic };
