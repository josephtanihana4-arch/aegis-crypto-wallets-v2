# 🛡️⚡ Aegis Crypto Wallets (`v1.53.0`)

**🔥 Aegis Hot Wallet** & **❄️ Aegis Cold Vault** — 100% Live Cross-Device Native Crypto Wallets for **Bitcoin (BTC)** & **Solana (SOL)** across **Android (`.apk`)**, **iPhone & iPad (`.ipa`)**, **macOS Native (`.app` via `.dmg` / `.pkg` — zero `.zip`)**, **Windows (`.exe`)**, and **Linux** with **Native Sign in with Apple + Google API Key (`aegis-10f22`)**, **Apple Ecosystem Passkey Manager (Apple Passwords / iCloud Keychain across Mac, iPhone & iPad)**, **Android Credential Manager Passkey**, **Blockchain.com Explorer**, and **MoonPay + ChangeNOW + PayMeGate (20 payment methods)** live terminals. **Zero simulation.**

---

## 🍎🔑 Apple Ecosystem Account Sign-In + Google API Key + Passkey Manager (Mac • iPhone • iPad)

- ** Sign in with Apple + Google API Key (`aegis-10f22`)**: Uses `ASAuthorizationAppleIDProvider` with a real 32-byte cryptographic SHA-256 nonce and exchanges Apple's real `identityToken` JWT directly against **Google Identity Toolkit** (`https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=<GOOGLE_API_KEY>`) using the bundled `GoogleService-Info.plist`.
- **🔑 Apple Passkey Manager (`ASAuthorizationPlatformPublicKeyCredentialProvider`)**: Create and sign in with real WebAuthn Passkeys stored in **Apple Passwords & iCloud Keychain** (synced automatically across your **Mac, iPhone, and iPad** under your Apple Account via `aegis-10f22.web.app` Associated Domains + `/.well-known/apple-app-site-association`).
- **🔐 Face ID / Touch ID + iCloud Keychain Vault**: Real hardware biometric unlock (`LocalAuthentication`) synced to Apple iCloud Keychain (`kSecAttrSynchronizable = true`) so your unique BTC/SOL wallet survives app deletion & reinstall.

---

## 📲✨ How to Install Both APKs (Emoji Guide)

| Step | Emoji | What to Do |
| :---: | :---: | :--- |
| **1** | ⬇️📱 | **Download the APKs** directly from the links below:<br>• 🔥 **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisHotWallet.apk)** *(5.1 MB — Daily spend, send/receive, buy/sell)*<br>• ❄️ **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisColdVault.apk)** *(4.9 MB — Offline cold storage & air-gapped signing)* |
| **2** | 📂👆 | **Tap the downloaded `.apk` file** in your Android **Downloads** or **Files** app. |
| **3** | 🔓⚙️ | If Android asks for permission, tap **Settings → Allow from this source** (Install unknown apps). |
| **4** | ✅🚀 | Tap **Install**, then **Open**! Both apps work on **Android Phones & Tablets** (vertical ⬆️ and sideways ↔️). |
| **5** | 🔐🔑 | Unlock returning wallets directly with your **Passkey** (no Google Account re-login), or create a new **Passkey** on first launch. Zero PIN/password, zero local file management! |

---

## ⚙️🧠 Full 5-Tab APK Feature Parity Across Every Native Device

1. 🏠 **Home**: Real live **Bitcoin (`bc1q...`)** & **Solana (Ed25519)** balances + live USD prices + direct **Blockchain.com Explorer** links.
2. 💸 **Send**: Live on-chain balance approval/denial before sending + **Cold Vault QR** air-gapped signing payload + square QR scanner on mobile.
3. 📥 **Receive**: Instant native square QR code generator (`CoreImage` on Apple, ZXing on Android) + 1-tap address copy.
4. 💳 **Ramp (On-Ramp & Off-Ramp)**: **20 payment method chips** + live **PayMeGate**, **MoonPay** (Buy & Sell), **ChangeNOW** (Sell), and **Blockchain.com** terminals directly inside native app views (`WKWebView` on iOS/macOS, WebView on Android).
5. 🔐 **Vault**: Real **BIP-39 2048-word** wallet generation, **Hot / Cold Vault** mode toggle, **Native Sign in with Apple + Google API Key (`aegis-10f22`)**, **Apple Passwords Passkey Manager** (Mac/iPhone/iPad), **Android Credential Manager Passkey**, plus live **Across-Device Approval** links.

---

- 🔒 **Public Repo Security**: Zero live private API keys are committed to this repository (`PUBLIC_REPO_SECRET_HITS: 0`).

---

## 💻🍎🐧📱 All Native Platform Downloads (`v1.53.0`)

| Platform | Emoji | Native File | Real Size |
| :--- | :---: | :--- | :---: |
| **Android (Hot Wallet)** | 🔥🤖 | **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisHotWallet.apk)** | **5.1 MB** |
| **Android (Cold Vault)** | ❄️🤖 | **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisColdVault.apk)** | **4.9 MB** |
| **iPhone & iPad (`.ipa`)** | 🍎📱 | **[AegisWallet-iOS.ipa](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-iOS.ipa)** | **2.3 MB** |
| **macOS Native `.app` Disk Image** | 🍎💻 | **[AegisWallet-macOS.dmg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-macOS.dmg)** *(zero `.zip`)* | **1.7 MB** |
| **macOS Native `.app` Installer** | 🍎📦 | **[AegisWallet-macOS.pkg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-macOS.pkg)** *(zero `.zip`)* | **1.4 MB** |
| **Windows (64-bit `.exe`)** | 🪟💻 | **[AegisWallet-windows-x64.exe](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-windows-x64.exe)** | **5.8 MB** |
| **Linux (64-bit Native)** | 🐧💻 | **[AegisWallet-linux-x64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-linux-x64)** | **6.4 MB** |
| **macOS Desktop Binary (Apple Silicon)** | 🍎⚙️ | **[AegisWallet-macos-arm64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-macos-arm64)** | **6.2 MB** |
| **macOS Desktop Binary (Intel)** | 🍎⚙️ | **[AegisWallet-macos-x64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-macos-x64)** | **6.5 MB** |

---

## ✅ Across-Device Native Approval Test (Live GitHub Verification)

- 🔗 **[Live Across-Device Approval Test Run #53085172725 (ALL 5 JOBS PASSED)](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/runs/53085172725)**
- 🔗 **[Across-Device Approval Workflow](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/workflows/cross-device-approval.yml)**

| Platform | Native File | Apple / OS Native Sign-In & Passkey Verification | Approval |
| :--- | :--- | :--- | :---: |
| **iPhone & iPad (`.ipa`)** | **[AegisWallet-iOS.ipa](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-iOS.ipa)** *(2.3 MB)* | **Sign in with Apple + Google API Key (`aegis-10f22`)**, **Apple Passwords Passkey Manager** (`AuthenticationServices`), `LocalAuthentication`, `GoogleService-Info.plist`, `WebKit` | ✅ APPROVED |
| **macOS Native (`.app` via `.dmg` / `.pkg`)** | **[AegisWallet-macOS.dmg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-macOS.dmg)** *(1.7 MB)* / **[AegisWallet-macOS.pkg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-macOS.pkg)** *(1.4 MB, zero `.zip`)* | **Sign in with Apple + Google API Key (`aegis-10f22`)**, **Apple Passwords Passkey Manager** (`AuthenticationServices`), `LocalAuthentication`, `hdiutil verify`, `xar -tf` | ✅ APPROVED |
| **Windows Native (`.exe`)** | **[AegisWallet-windows-x64.exe](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisWallet-windows-x64.exe)** *(5.8 MB)* | Verified PE32+ x86-64 on `windows-latest`, full 5-tab APK parity | ✅ APPROVED |
| **Android Hot & Cold (`.apk`)** | **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisHotWallet.apk)** *(5.1 MB)* / **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.53.0/releases/AegisColdVault.apk)** *(4.9 MB)* | Signed Android Release + Google Credential Manager Passkey + Live Terminals | ✅ APPROVED |
