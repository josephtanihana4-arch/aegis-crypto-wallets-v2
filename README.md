<p align="center">
  <img src="docs/aegis-logo.png" alt="Aegis Crypto Wallets Logo" width="140" />
</p>

# Aegis Crypto Wallets — Separate Hot Wallet & Air-Gapped Cold Vault APKs

Two separate, production-oriented Android applications built with shared, verified real-blockchain cryptography (zero simulation) for **Bitcoin Mainnet (BIP-84 Native SegWit)** and **Solana Mainnet-Beta (SLIP-0010 Ed25519)**, plus the **`multichain-crypto-wallet`** multi-chain receive/send module (`multichain-wallet/`).

### Direct APK Downloads & 2-Minute Video Guide
- **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets/raw/v1.20.0/releases/AegisHotWallet.apk)** — Online Mainnet Hot Wallet + PayMeGate (20 live methods + official logos) + ChangeNOW + Blockchain.com Explorer + Built-In 2-Minute Video Guide
- **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets/raw/v1.20.0/releases/AegisColdVault.apk)** — Air-Gapped Cold Vault + Offline Signer + PayMeGate & ChangeNOW Pay Terminals + Built-In 2-Minute Video Guide
- **[Watch 2-Minute Video Guide (aegis-wallet-guide.mp4)](https://github.com/josephtanihana4-arch/aegis-crypto-wallets/raw/v1.20.0/docs/aegis-wallet-guide.mp4)** — Step-by-step walkthrough (also built into both APKs offline)

## Separate Android Applications (Two Independent APKs)

| App | Package ID | Network Permission | Role |
|---|---|---|---|
| **Aegis Hot Wallet** | `com.aegis.hotwallet` | `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA` | Online Mainnet wallet (direct hot signing), live Blockchain.com Explorer, live PayMeGate (20 methods + official logos) & ChangeNOW On-Ramp/Off-Ramp, **and** watch-only companion for Cold Vault |
| **Aegis Cold Vault** | `com.aegis.coldvault` | `INTERNET`, `ACCESS_NETWORK_STATE` (PayMeGate & ChangeNOW WebView only), `CAMERA` | Dual-encrypted offline key generator, human-readable PSBT/Solana verifier & offline signer, plus direct in-app PayMeGate & ChangeNOW On-Ramp / Off-Ramp pay terminal WebView |

## What's New in v1.11.0

- **Tablet & Phone Responsive Pay Terminal Display (`PayMeGate` On-Ramp & Off-Ramp)**:
  - Fixed Android status bar overlap (top `ON-RAMP` / `OFF-RAMP SELL` pill) and 3-button/gesture navigation bar overlap (bottom `Direct Provider` / `Browser` / `Send` buttons) with full `statusBarsPadding()`, `displayCutoutPadding()`, `navigationBarsPadding()`, and `imePadding()` in both `Aegis Hot Wallet` and `Aegis Cold Vault`.
  - Added adaptive `BoxWithConstraints` tablet & phone layout (`widthIn(max = 860.dp)` centered on tablets `>= 600dp`, full-bleed on phones), `resizeableActivity="true"` + `configChanges` so rotating a tablet/phone never reloads an active checkout, and WebView viewport auto-sizing (`TEXT_AUTOSIZING`, pinch-to-zoom).
  - Removed `icRamp` (`ic2P2ramp`) so both APKs focus cleanly on the unified **PayMeGate On-Ramp & Off-Ramp Terminal** (all 20 live payment methods, zero simulation).

## What's New in v1.9.1

- **Live Cloudflare Worker Relay Built Into Public APKs (`RELAY LIVE` Zero-Setup Mode)**:
  - Both Public APKs (`AegisHotWallet.apk` & `AegisColdVault.apk`) now connect automatically out-of-the-box to the live stateless Cloudflare Worker relay at `https://aegis-paymegate-relay.aegis-wallet-relay.workers.dev` (**zero user API key prompt, zero embedded secrets in the public APK, zero Cloud SQL, zero simulation**).
  - The relay holds `PAYMEGATE_API_KEY` as an encrypted Cloudflare Worker secret and permanently blocks `PUT /v1/wallet` (HTTP 403) to protect payout addresses.
  - Private Live APKs (`v1.9.1-private`) continue to embed the merchant key directly for `PRIVATE LIVE` direct mode.

## What's New in v1.9.0

- **All 3 Zero-Secret-Leak PayMeGate Deployment Options Supported Together**:
  1. **Stateless Cloudflare Worker Relay (`paymegate-relay/` — Zero SQL, Zero Google Cloud, Zero Secrets in Public APKs)**:
     - Holds your `PAYMEGATE_API_KEY` exclusively as an encrypted Cloudflare Worker secret (`npx wrangler secret put PAYMEGATE_API_KEY`).
     - Lets **Public APK** users launch live PayMeGate On-Ramp & Off-Ramp (Sell) WebViews across all 20 live payment methods with **zero user API key prompt** while **permanently blocking `PUT /v1/wallet`** (HTTP 403) so nobody can hijack your BTC or SOL payout addresses.
     - Supported in BOTH apps via build-time `PAYMEGATE_RELAY_URL` (`BuildConfig.DEFAULT_PAYMEGATE_RELAY_URL`) OR device-local Settings in Public builds (`RELAY LIVE` status).
  2. **Ready-to-Install PrivateLive APKs (`aegis-crypto-wallets-private` & Project Resources)**:
     - Build with `PAYMEGATE_API_KEY` injected at build time for instant `PRIVATE LIVE` zero-setup background mode with zero server needed.
  3. **GitHub Actions Encrypted-Secrets CI/CD Workflow (`.github/workflows/build-apks.yml`)**:
     - Runs all relay + Android unit tests on every push/PR and supports manual `workflow_dispatch` builds for both **`public`** (verified 0 `pmg_live_` secrets, optional `vars.PAYMEGATE_RELAY_URL`) and **`private-live`** (using GitHub Encrypted Secrets `PAYMEGATE_API_KEY`, `HOT_KEYSTORE_BASE64`, `HOT_KEYSTORE_PASS`, `HOT_KEY_PASS`, `COLD_KEYSTORE_BASE64`, `COLD_KEYSTORE_PASS`, `COLD_KEY_PASS`).

## What's New in v1.8.1

- **Fixed PayMeGate UI & Checkout Popups in BOTH Apps (`Aegis Hot Wallet` & `Aegis Cold Vault`)**:
  - **Fixed crushed vertical `LIVE API` pill** (`StatusPill`) globally with single-line non-wrapping layout + `FlowRow` status badge groups and `weight(1f)` row titles across `SellOffRampPopup`, `PaymentChoicePopup`, `BuyOnRampTab`, `ColdOnRampTab`, `ColdWebCheckoutOverlay`, `HotWalletApp`, and `ColdWalletApp`.
  - **Fixed hidden live API errors inside popups**: `SellOffRampPopup` and `PaymentChoicePopup` now surface live PayMeGate API errors immediately inside the dialog, make Receipt Email consistently optional across all flows, and validate per-method minimums upfront.
  - **Removed residual On-Ramp QR code** from the active On-Ramp order card in `BuyOnRampTab` so On-Ramp & Off-Ramp stay 100% direct In-App WebView.
  - **Eliminated Public APK dead-end while keeping PrivateLive 100% zero-setup**:
    - **PrivateLive APK builds** (published in the private repo `aegis-crypto-wallets-private` with `PAYMEGATE_API_KEY` embedded at build time) run immediately in the background with **zero** key prompts or warning banners.
    - **Public Open-Source APK builds** (published in the public repo `aegis-crypto-wallets` with zero embedded secrets for GitHub safety) clearly identify themselves and include an optional device-local PayMeGate API key setting in **Vault → Settings** / **Security** so they are never a dead end.
  - **Added automated JUnit + live PayMeGate v1 API tests** (`PayMeGateLiveAndUiStateTest`, `ColdPayMeGateLiveAndUiStateTest`) covering health, all 20 live payment methods, wallet config, live On-Ramp & Off-Ramp order creation with blank email, checkout HTTPS verification, and order cancellation cleanup.

## What's New in v1.8.0

- **100% Private PayMeGate Background Mode (Removed All Public Key Prompts)** in BOTH apps (`Aegis Hot Wallet` & `Aegis Cold Vault`):
  - Removed all public key / user-entered API key UI and QR key scanners across both apps.
  - **On-Ramp Private + Off-Ramp (Sell) Private run together** in-app via live PayMeGate WebView across all 20 live payment methods, powered automatically in the background by `PAYMEGATE_API_KEY` injected at build time.
  - Zero QR codes for On-Ramp/Off-Ramp, zero file exports, zero Cloud SQL, zero simulation.

## What's New in v1.7.1

- **Dual-Mode PayMeGate Support in BOTH Apps (`Aegis Hot Wallet` & `Aegis Cold Vault`)**:
  - **Public Open-Source Build** (`PAYMEGATE_API_KEY=""`): Any user can paste their own PayMeGate `X-API-Key` once in **Vault → Settings** (Hot Wallet) or **Security** (Cold Vault) to activate live **On-Ramp & Off-Ramp (Sell) In-App WebView** across all 20 live payment methods.
  - **Built-In Background Build** (`PAYMEGATE_API_KEY="pmg_live_..."` at build time): Automatically runs your own PayMeGate API key in the background with **zero** user API key prompt shown.
- **No QR codes and no file exports** for On-Ramp / Off-Ramp payments — direct live In-App WebView in both apps, zero Cloud SQL, zero simulation.

## What's New in v1.7.0

- **Direct In-App PayMeGate On-Ramp & Off-Ramp (Sell) WebView in BOTH Apps** (`Aegis Hot Wallet` & `Aegis Cold Vault`):
  - **No QR codes and no file exports** are created for On-Ramp or Off-Ramp payments in either app.
  - Both apps open the live **PayMeGate In-App WebView** directly (`POST https://api.paymegate.com/v1/orders`) across all 20 live payment methods with 1-tap Copy BTC / Copy SOL address bars.
  - **PayMeGate API key runs in the background** — zero user API key entry, zero Cloud SQL, zero simulation.
  - Enabled R8 code & resource shrinking on both apps (~3.9 MB each).

## What's New in v1.6.1

- **Removed all Cloud SQL database & external backend server code**: zero Cloud SQL, zero Google Cloud, zero server for anyone to deploy or run.
- **Direct In-App Background PayMeGate Service (`PayMeGateBackgroundService`)**:
  - Runs directly inside **Aegis Hot Wallet** talking straight to live `https://api.paymegate.com` in the background (syncing all 20 live On-Ramp & Off-Ramp payment methods, payout wallets, hosted BTC/SOL pages, and pending order statuses — zero simulation).
  - **Zero user API key entry**: removed all user-facing "Enter / Paste PayMeGate API Key" screens and server URL settings from both apps.
  - Enabled R8 code & resource shrinking for smaller, faster APKs.
- **Aegis Cold Vault** remains strictly air-gapped (**zero `INTERNET` / network permissions**, `CAMERA` only).

## What's New in v1.5.1

- **Removed all non-working third-party Sell deep links** (the external Transak/MoonPay/Banxa/Ramp Network/Guardarian/Paybis sell URLs from v1.5.0 are gone from both apps).
- **Off-Ramp / Sell now runs only on PayMeGate's 20 live payment methods**, loaded in real time from `GET https://api.paymegate.com/v1/payment-methods`:
  `crypto`, `stripe`, `creditcard`, `transak`, `coinbase`, `skrill`, `paypal`, `robinhood`, `revolut`, `topper`, `googlepay`, `applepay`, `binance`, `banxa`, `blockchaincom`, `particle`, `cashapp`, `venmo`, `sardine`, `interac`.
  - **Aegis Hot Wallet**: the Sell popup and `Ramp → Off-Ramp Sell` grid let the user pick one method (or all 20), asset (BTC/SOL), amount, currency and email; the app creates a real `POST /v1/orders` order and opens the returned PayMeGate checkout inside the in-app WebView (with Copy BTC/SOL and `bitcoin:`/`solana:` deep-link → Send).
  - **Aegis Cold Vault** (still zero `INTERNET`): the offline `AEGIS-OFFRAMP:` Sell QR now picks from the same 20 PayMeGate method keys (default `crypto`).
- Note: PayMeGate's public API does not have a bank-payout endpoint. Sell is done through PayMeGate checkout orders using these 20 methods; there is no test or simulated mode.

## What's New in v1.5.0 (Sell providers superseded in v1.5.1)

- **Live Off-Ramp (Sell Crypto to Fiat or PayMeGate Crypto Checkout) in Both Apps**:
  - **Aegis Hot Wallet (`Ramp → Off-Ramp Sell` & Home `Sell / Off-Ramp` button)**: Interactive **Sell Choice Popup** where users choose **Live Fiat Off-Ramp WebView** (**Transak Sell**, **MoonPay Sell**, **Banxa Sell**, **Ramp Network Sell**, **Guardarian Sell**, **Paybis Sell** — cash out BTC or SOL to Bank/ACH/SEPA/Debit Card/PayPal) **or** **PayMeGate API Crypto Sell / Settlement Checkout** (`POST /v1/orders` with `["crypto"]`).
  - **Aegis Cold Vault (`On-Ramp → Sell / Off-Ramp` — STILL ZERO `INTERNET` permission!)**: Prepare offline **Air-Gapped Cold Off-Ramp Sell Requests (`AEGIS-OFFRAMP:` QR & `.offramp.json`)** for BTC or SOL targeting your preferred Fiat Off-Ramp provider or PayMeGate Crypto Checkout, with optional **Ed25519 Cold Vault proof signing**. Scan the QR in Hot Wallet to launch the live Sell WebView and sign the resulting deposit transaction back offline via PSBT/SOL QR!
- **Upgraded Crypto Payment & Off-Ramp In-App WebView (`PayMeGateWebCheckoutOverlay`)**:
  - Dedicated mode badges (`CRYPTO PAY`, `OFF-RAMP SELL`, `ON-RAMP`, `HOSTED PAGE`) + **1-tap Copy BTC / Copy SOL Address bar** right inside the WebView.
  - Automatic `bitcoin:` (BIP-21) & `solana:` (Solana Pay) deep-link interception directly into the Send screen, plus a **1-tap `Send BTC/SOL →` button** that detects any copied deposit address from clipboard and jumps straight to Send (auto-switching to Cold Vault Watch-Only PSBT/SOL signing when selling from Cold Vault!).
- **PayMeGate API Key Management in Both Apps (Zero Embedded Secrets in Public APKs)**:
  - **Aegis Cold Vault (`Security` tab)**: Store your personal PayMeGate `X-API-Key` & receipt email locally offline and optionally transfer it to Hot Wallet via a `FLAG_SECURE`-protected `AEGIS-PMGKEY:` Sync QR.
  - **Aegis Hot Wallet (`Vault → Settings`)**: Paste your PayMeGate `X-API-Key` directly or scan the `AEGIS-PMGKEY:` Sync QR from Cold Vault in 1 tap.

## What's New in v1.4.0

- **Air-Gapped Cold Vault On-Ramp Payment Services (`On-Ramp` tab in Aegis Cold Vault — STILL ZERO `INTERNET` permission!)**:
  - Build verified **Air-Gapped Cold On-Ramp QR (`AEGIS-ONRAMP:`) & `.onramp.json` File Handoffs** completely offline inside **Aegis Cold Vault** targeting your Cold Bitcoin (`bc1q…`) and Cold Solana addresses—supporting **PayMeGate Fiat On-Ramp Services** (Stripe, Coinbase Pay, Apple Pay, Google Pay, PayPal, Cash App, Venmo, Credit Card, Transak, Topper, Banxa, Revolut), **Pay with Crypto (BTC & SOL)**, **All Methods Combined**, and **Hosted Cold Vault BTC & SOL Payment Pages**, with optional **Ed25519 Cold Vault ownership proof signing**!
  - Generate standard offline **Bitcoin BIP-21 (`bitcoin:...`)** and **Solana Pay (`solana:...`)** payment/deposit request QRs scannable by any exchange, ATM, or external on-ramp app.
  - **Seamless Hot Wallet Cold On-Ramp Receiver**: Scan any Cold Vault `AEGIS-ONRAMP:` QR (or import `.onramp.json`) in **Aegis Hot Wallet** to verify the Ed25519 proof & Cold BTC/SOL addresses and launch live PayMeGate Fiat On-Ramp or Hosted Cold Vault BTC & SOL Payment Pages settling straight into air-gapped cold storage.
- **Cold Vault Offline Trusted Recipient Whitelist (`Keys → Tools`)**: Save trusted Bitcoin Mainnet & Solana Mainnet-Beta addresses offline inside Cold Vault; every unsigned PSBT and Solana TX review on the **Sign TX** tab automatically tags matching outputs as `TRUSTED WHITELIST` vs `UNLISTED EXTERNAL`.
- **Cold Vault Offline Proof-of-Ownership Signer (`Keys → Tools`)**: Cryptographically sign arbitrary ownership challenge messages completely offline using Bitcoin secp256k1 (`Bitcoin Signed Message`) or Solana Ed25519 keys for exchange/on-ramp whitelisting without exposing your seed online.
- **Public Release Zero-Secret Packaging**: Public APKs ship with **zero embedded API keys**—configure your own private PayMeGate `X-API-Key` locally inside **Hot Wallet → Vault → Settings** (stays only on your phone).

## What's New in v1.3.0

- **PayMeGate Payment Choice Popup**: Tap **Choose Payment** (from Home or the **On-Ramp** tab) or tap any individual Fiat On-Ramp card to pop up an explicit payment selector where users pick **Fiat On-Ramp Services** (Stripe, Coinbase Pay, Apple Pay, Google Pay, PayPal, Cash App, Venmo, Credit Card, Transak, Topper, Banxa, Revolut & more), **Pay with Crypto (Bitcoin BTC & Solana SOL)**, or **Both Combined**.
- **Immediately Visible Live Fiat On-Ramp Services (`On-Ramp` tab)**: Dedicated 2-column live provider cards fetched directly from `GET /v1/payment-methods` showing live minimums & fee tiers — separating Fiat On-Ramps cleanly from Crypto checkout so on-ramp services are never buried or hidden behind crypto.
- **Create Hosted PayMeGate Payment Pages for Solana & BTC (`BTC & SOL Pages`)**: Full live `POST /v1/products`, `GET /v1/products`, and `PATCH /v1/products/{productUUID}` integration creating permanent shareable hosted pages at `https://www.paymegate.com/checkout/{productUUID}` accepting Solana (SOL), Bitcoin (BTC), and/or Fiat On-Ramp cards, with optional custom payer amount, automatic 1-tap BTC & SOL payout wallet sync (`PUT /v1/wallet`), scannable QR codes, and Pause/Activate controls.
- **In-App Live PayMeGate Checkout WebView**: Newly created On-Ramp orders and BTC/SOL Payment Pages launch immediately inside a full-screen in-app Android WebView (with third-party cookies enabled, deep-link app handoff, direct provider link shortcut, Chrome fallback, and live order status check).

## What's New in v1.2.0

- **1-Tap Copy Address Everywhere**: Instant Copy buttons directly on Home BTC & SOL cards, Receive, Addresses, Scanner results, and Cold Vault public identity & address tabs.
- **Live Bitcoin Mempool & Solana Mainnet-Beta Scanner (`Scan` tab)**: Paste or QR-scan ANY Bitcoin Mainnet (`bc1q…`, `bc1p…`, `1…`, `3…`) or Solana Mainnet-Beta address (or tap **Check My BTC** / **Check My SOL**) to inspect real live confirmed & unconfirmed mempool balances, live block tip height, UTXOs, SPL & Token-2022 token balances, recent on-chain transactions/signatures, and 1-tap `mempool.space` / `solscan.io` links.
- **Real PayMeGate API & On-Ramp Services (`Buy` tab)**: Live OpenAPI 3.1.1 integration with `https://api.paymegate.com` (`GET /v1/health`, `GET/PUT /v1/wallet`, `GET /v1/payment-methods`, `POST /v1/orders`, `GET /v1/orders/{uuid}`, `POST /v1/orders/{uuid}/cancel`) supporting 20+ live fiat-to-crypto & crypto on-ramp providers (Stripe, Coinbase Pay, Apple Pay, Google Pay, PayPal, Cash App, Venmo, Transak, Topper, Banxa, Robinhood, Revolut, Card, Crypto), 1-tap BTC & SOL payout wallet sync, hosted checkout launcher + QR, and real-time order status tracking. Configure/rotate your `X-API-Key` anytime in **Vault → Settings**.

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
