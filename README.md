# 🛡️⚡ Aegis Crypto Wallets (`v1.41.0`)

**🔥 Aegis Hot Wallet** & **❄️ Aegis Cold Vault** — 100% Live Android Crypto Wallets for **Bitcoin (BTC)** & **Solana (SOL)** with **Trust Wallet V3** PIN + Password encryption, **Google Drive API v3** separate 3-tab UI (Drive / Create & Lock / Unlock File), **Blockchain.com Explorer**, and **MoonPay + ChangeNOW + PayMeGate** live terminals. **Zero simulation.**

---

## 📲✨ How to Install Both APKs (Emoji Guide)

| Step | Emoji | What to Do |
| :---: | :---: | :--- |
| **1** | ⬇️📱 | **Download the APKs** directly from the links below:<br>• 🔥 **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.41.0/releases/AegisHotWallet.apk)** *(Daily spend, send/receive, buy/sell)*<br>• ❄️ **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.41.0/releases/AegisColdVault.apk)** *(Offline cold storage & air-gapped signing)* |
| **2** | 📂👆 | **Tap the downloaded `.apk` file** in your Android **Downloads** or **Files** app. |
| **3** | 🔓⚙️ | If Android asks for permission, tap **Settings → Allow from this source** (Install unknown apps). |
| **4** | ✅🚀 | Tap **Install**, then **Open**! Both apps work on **Android Phones & Tablets** (vertical ⬆️ and sideways ↔️). |
| **5** | 🔐🌐 | Sign in with your **Google Account** to unlock your wallet and enable live **Google Drive** wallet sync. |

---

## ⚙️🧠 How It Works (Emoji Feature Map)

### 🔐 1. Google Sign-In Gate (`Firebase Auth`)
- 🚪🔑 **Sign In with Google** protects both **Hot Wallet** and **Cold Vault** before anyone can view or manage your wallet.

### ☁️📁 2. Trust Wallet V3 + Google Drive API v3
- 🔒🗝️ **Trust Wallet V3 Encryption**: Your wallet is encrypted with your PIN/password using `AES-128-CTR` + `scrypt`/`PBKDF2`.
- ⬆️☁️ **Send to Google Drive**: Automatically creates/finds your **`AegisWallet`** folder in Google Drive and uploads `Main_Wallet_1` (Hot) or `Main_Wallet_Cold_1` (Cold).
- 📋👀 **List Drive Files**: View all saved `Main_Wallet*` files in your Google Drive with timestamps.
- 📥🔄 **Import / Copy / Delete**: One-tap **Import** (decrypt & restore), **Copy** (`Main_Wallet_1_copy`), or **Delete** any Drive wallet file.
- 💾📱 **Save Local File**: Save your encrypted Trust Wallet V3 file directly to your phone's local storage or SD/USB.

### 💸🪙 3. Live Send, Receive & QR Scanner
- 📷🟩 **Square QR Scanner**: Scan any BTC or SOL address QR code cleanly to send funds.
- ⚖️✅ **Live Balance Check**: Detects real on-chain balances and verifies funds before sending.
- 🔍🌐 **Blockchain.com Explorer**: Tap any transaction or address to inspect live on-chain status on **Blockchain.com**.

### 💳🛒 4. Live Buy (On-Ramp) & Sell (Off-Ramp) Terminals
- 🟢💳 **On-Ramp (Buy Crypto)**: Buy **BTC** or **SOL** via **PayMeGate** (20+ payment methods) and **MoonPay** popup terminal.
- 🔴🏦 **Off-Ramp (Sell Crypto)**: Sell crypto to fiat via **MoonPay** and **ChangeNOW** directly in the app.
- ⌨️👇 **1-Tap Hide Keyboard**: Clear keyboard bar so buttons are never blocked on phone or tablet.

### ❄️🔥 5. Air-Gapped Cold Vault Workflow
- 🔥📱 **Hot Wallet** prepares unsigned transactions → 📷 **QR Code** → ❄️📱 **Cold Vault** signs offline → 📷 **Signed QR** → 🔥📱 **Hot Wallet** broadcasts live to the blockchain.

---

## 🛠️ Developer & Node.js Drive Tools
- 📦 `drive-tools/` includes official Node.js **`googleapis`** and **`google-auth-library`** helpers (`findOrCreateAegisFolder`, `uploadWalletFile`, `copyFile`) in [`drive-tools/drive_wallet.js`](drive-tools/drive_wallet.js).
- 🔒 **Public Repo Security**: Zero live private API keys are committed to this repository (`PUBLIC_REPO_SECRET_HITS: 0`).
