# Aegis Crypto Wallets — Separate Hot Wallet & Air-Gapped Cold Vault APKs

Two separate, production-oriented Android applications built with shared, verified real-blockchain cryptography (zero simulation) for **Bitcoin Mainnet (BIP-84 Native SegWit)** and **Solana Mainnet-Beta (SLIP-0010 Ed25519)**.

## Separate Android Applications (Two Independent APKs)

| App | Package ID | Network Permission | Role |
|---|---|---|---|
| **Aegis Hot Wallet** | `com.aegis.hotwallet` | `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA` | Online Mainnet wallet (direct hot signing) **and** watch-only companion for the Cold Vault (builds unsigned BTC PSBTs & Solana messages, broadcasts after Cold Vault signs) |
| **Aegis Cold Vault** | `com.aegis.coldvault` | **NONE** (`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` explicitly stripped via `tools:node="remove"` + zero networking dependencies) | Strictly air-gapped offline key generator, dual-encrypted vault, human-readable transaction verifier, and offline QR / file signer |

## What's New in v1.1.0

- **Send Crypto Upgrades**: Inline BTC & SOL Address Book contact picker, BIP-21 (`bitcoin:...`) & Solana Pay (`solana:...`) QR auto-fill (address + amount), real `25%` / `50%` / `MAX` sweep buttons (subtracting exact live SegWit miner fees or Solana validator + `$0.0001 USD` service fees), live USD conversion, and an explicit pre-broadcast confirmation screen.
- **Add BTC & SOL Addresses (Address Book + Multi-Address HD Derivation)**:
  - **Saved Address Book (`Addresses` tab)**: Add named Bitcoin Mainnet (`bc1q…`, `bc1p…`, `1…`, `3…`) and Solana Mainnet-Beta (`Base58`) addresses via paste or QR scan, check live on-chain Mainnet balances directly on any saved address, and 1-tap **Send** to any contact.
  - **My Derived HD Addresses**: Derive and add additional real BIP-84 Bitcoin receive addresses (`m/84'/0'/0'/0/1`, `0/2`, …) and SLIP-0010 Solana accounts (`m/44'/501'/1'/0'`, `2'/0'`, …) in both Hot Wallet and Cold Vault, with automatic multi-address UTXO scanning and Cold Vault auto-match offline signing.

## Cryptographic Standards Implemented (`:crypto-core`)

- **BIP-39**: Cryptographically secure 12-word (128-bit) and 24-word (256-bit) mnemonic generation via `SecureRandom`, verified against the official 2048-word English wordlist (SHA-256 `2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda`), PBKDF2-HMAC-SHA512 (2048 rounds).
- **Bitcoin Mainnet (BIP-32 / BIP-84 / BIP-143 / BIP-173 / BIP-350 / BIP-174)**:
  - Native SegWit P2WPKH (`bc1q...`) receive (`m/84'/0'/0'/0/0`) and change (`m/84'/0'/0'/1/0`) keys, plus watch-only `zpub` derivation.
  - Sending supported to all Bitcoin Mainnet address types: P2WPKH (`bc1q...`), P2WSH (`bc1q...`), Taproot P2TR (`bc1p...`), Legacy P2PKH (`1...`), and P2SH (`3...`). Testnet addresses are rejected.
  - Real BIP-143 SegWit v0 sighash + RFC 6979 deterministic ECDSA with BIP-62 low-S canonical signatures (`secp256k1` via BouncyCastle).
  - Full binary BIP-174 PSBT creation, offline inspection (verifying all inputs belong to the Cold Vault and tagging change outputs returning to self), offline signing, and Hot Wallet finalization & signature verification.
- **Solana Mainnet-Beta (SLIP-0010 / RFC 8032 Ed25519)**:
  - Standard Phantom/Solflare/Ledger derivation path `m/44'/501'/0'/0'`.
  - Binary Solana Legacy Message serialization (compact-u16 shortvec, canonical account ordering, atomic multi-instruction `SystemProgram.transfer`), offline binary inspection in Cold Vault, Ed25519 signing, and wire verification before `sendTransaction`.
- **Vault Encryption at Rest**:
  - Dual-layer offline encryption: PIN-derived PBKDF2-HMAC-SHA256 (120,000 rounds) + AES-256-GCM wrapped in hardware-backed Android Keystore AES-256-GCM.
  - Private keys and seed byte arrays are zeroed from memory immediately after signing; `FLAG_SECURE` blocks screenshots/recording permanently in Cold Vault and on seed backup screens in Hot Wallet.

## Fee Architecture (`$0.0001 USD` / `0.01 cent USD` App Service Fee + Real Network Fees)

- **Real Network Fees**:
  - **Bitcoin Mainnet**: Live recommended fee rates (`minimumFee`, `economyFee`, `hourFee`, `fastestFee`) fetched from `mempool.space/api` (with `blockstream.info/api` failover and custom endpoint override), plus custom `sat/vB` input.
  - **Solana Mainnet-Beta**: Live validator fee queried via `getFeeForMessage` (base 5,000 lamports per signature) against `api.mainnet-beta.solana.com` (with `solana-rpc.publicnode.com` failover and custom RPC override).
- **`$0.0001 USD` (0.01 cent USD) App Service Fee**:
  - Priced dynamically from live BTC/USD and SOL/USD spot rates (Coinbase with Kraken/Binance fallback).
  - Paid to user-configurable Mainnet treasury addresses in Hot Wallet Settings (no hardcoded third-party addresses).
  - **Solana**: Included atomically as a second `SystemProgram.transfer` instruction inside the same single-signature transaction (zero extra signature fee!). Checks treasury balance first to guard against Solana's 890,880-lamport rent-exemption rule if the treasury has 0 SOL.
  - **Bitcoin**: Strictly enforces Bitcoin's **294-satoshi P2WPKH dust threshold** — when `$0.0001 USD` converts to fewer than 294 sats, the on-chain treasury output is automatically waived (and transparently shown in the breakdown) so Mainnet nodes never reject the transaction as dust.

## Air-Gapped Cold Signing Workflow (QR Code + Offline File Fallback)

1. Install **Aegis Cold Vault** APK on an offline/airplane-mode Android device and **Aegis Hot Wallet** APK on your online Android device.
2. In **Aegis Cold Vault**, generate (or import) a 12/24-word seed offline and open **Pair / Keys** to display the **Watch-Only Pairing QR** (or export `aegis_cold_watch_only.json`).
3. In **Aegis Hot Wallet**, scan the Pairing QR (or import the JSON file) to track real Mainnet BTC & SOL balances without storing private keys on the online phone.
4. To spend from the Cold Vault, initiate a BTC or SOL send in **Aegis Hot Wallet** — it fetches live UTXOs/blockhash and renders an **Unsigned QR** (automatically chunked/animated for large multi-input PSBTs) or saves an offline `.psbt` / `.soltx.json` file.
5. Scan the QR (or import the file) in **Aegis Cold Vault**, verify every recipient address, amount, change output, and fee offline, authorize with your Cold Vault PIN, and display the **Signed QR** (or save the signed file).
6. Scan the Signed QR (or import the signed file) back in **Aegis Hot Wallet** to verify signatures and broadcast directly to Bitcoin Mainnet or Solana Mainnet-Beta.

## Building from Source

```bash
gradle :crypto-core:test :hot-wallet:assembleRelease :cold-wallet:assembleRelease
```
