# 🛡️⚡ Aegis Crypto Wallets (`v1.54.0`)

**🔥 Aegis Hot Wallet** & **❄️ Aegis Cold Vault** — 100% Live Cross-Device Native Crypto Wallets for **Bitcoin (BTC)** & **Solana (SOL)** across **iPhone (iOS 16+ `.ipa`)**, **iPad (iPadOS 16+ `.ipa`)**, **Mac Universal (macOS 13+ Apple Silicon `arm64` + Intel `x86_64` `.dmg`/`.pkg` — zero `.zip`)**, **Android (`.apk`)**, **Windows (`.exe`)**, and **Linux** with **Unified Apple Ecosystem Passkey Creation & Sync across iPhone, iPad & Mac**, **Native Sign in with Apple + Google API Key (`aegis-10f22`)**, **Android Credential Manager Passkey**, **Blockchain.com Explorer**, and **MoonPay + ChangeNOW + PayMeGate (20 payment methods)** live terminals. **Zero simulation.**

---

## 🍎🔑 Unified Apple Ecosystem Passkey Manager (iPhone + iPad + Mac — NOT Only macOS)

- **📱 iPhone (`UIDeviceFamily=1`) + 📱 iPad (`UIDeviceFamily=2`) + 💻 Mac (Universal `arm64` Apple Silicon & `x86_64` Intel)**: All three Apple devices share one unified Bundle Identifier (**`com.aegis.wallet.apple`**), one shared WebCredentials Relying Party (**`aegis-10f22.web.app`**), and Apple iCloud Keychain sync — so a Passkey created on **iPhone**, **iPad**, OR **Mac** works across your entire Apple Account ecosystem!
- **🔑 Create & Sign In with Apple Passkey (`ASAuthorizationPlatformPublicKeyCredentialProvider`)**: Real native WebAuthn Passkey creation (`createCredentialRegistrationRequest`) and one-tap Face ID / Touch ID sign-in (`createCredentialAssertionRequest`) stored in **Apple Passwords & iCloud Keychain** on iPhone, iPad, and Mac.
- ** Sign in with Apple + Google API Key (`aegis-10f22`)**: Real `ASAuthorizationAppleIDProvider` with a 32-byte cryptographic SHA-256 nonce exchanging Apple's `identityToken` JWT directly against **Google Identity Toolkit** (`https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=<GOOGLE_API_KEY>`) via bundled `GoogleService-Info.plist`.
- **🔐 Face ID / Touch ID + iCloud Keychain Vault**: Real hardware biometric unlock (`LocalAuthentication`) synced to Apple iCloud Keychain (`kSecAttrSynchronizable = true`) across iPhone, iPad, and Mac.

---

## 📲✨ How to Install Both APKs (Emoji Guide)

| Step | Emoji | What to Do |
| :---: | :---: | :--- |
| **1** | ⬇️📱 | **Download the APKs** directly from the links below:<br>• 🔥 **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisHotWallet.apk)** *(5.1 MB — Daily spend, send/receive, buy/sell)*<br>• ❄️ **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisColdVault.apk)** *(4.9 MB — Offline cold storage & air-gapped signing)* |
| **2** | 📂👆 | **Tap the downloaded `.apk` file** in your Android **Downloads** or **Files** app. |
| **3** | 🔓⚙️ | If Android asks for permission, tap **Settings → Allow from this source** (Install unknown apps). |
| **4** | ✅🚀 | Tap **Install**, then **Open**! Both apps work on **Android Phones & Tablets** (vertical ⬆️ and sideways ↔️). |
| **5** | 🔐🔑 | Unlock returning wallets directly with your **Passkey** (no Google Account re-login), or create a new **Passkey** on first launch. Zero PIN/password, zero local file management! |

---

## ⚙️🧠 Full 5-Tab APK Feature Parity Across Every Native Device

1. 🏠 **Home**: Real live **Bitcoin (`bc1q...`)** & **Solana (Ed25519)** balances + live USD prices + direct **Blockchain.com Explorer** links.
2. 💸 **Send**: Live on-chain balance approval/denial before sending + **Cold Vault QR** air-gapped signing payload + square QR scanner on mobile.
3. 📥 **Receive**: Instant native square QR code generator (`CoreImage` on Apple, ZXing on Android) + 1-tap address copy.
4. 💳 **Ramp (On-Ramp & Off-Ramp)**: **20 payment method chips** + live **PayMeGate**, **MoonPay** (Buy & Sell), **ChangeNOW** (Sell), and **Blockchain.com** terminals directly inside native app views (`WKWebView` on iOS/iPadOS/macOS, WebView on Android).
5. 🔐 **Vault**: Real **BIP-39 2048-word** wallet generation, **Hot / Cold Vault** mode toggle, **Unified Apple Ecosystem Passkey Manager (iPhone • iPad • Mac)**, **Sign in with Apple + Google API Key (`aegis-10f22`)**, **Android Credential Manager Passkey**, plus live **Across-Device Approval** links.

---

- 🔒 **Public Repo Security**: Zero live private API keys are committed to this repository (`PUBLIC_REPO_SECRET_HITS: 0`).

---

## 💻🍎🐧📱 All Native Platform Downloads (`v1.54.0`)

| Platform | Emoji | Native File | Real Size |
| :--- | :---: | :--- | :---: |
| **iPhone & iPad Universal (`.ipa`)** | 🍎📱 | **[AegisWallet-iOS.ipa](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-iOS.ipa)** *(iPhone `1` + iPad `2`)* | **2.3 MB** |
| **Mac Universal `.app` Disk Image** | 🍎💻 | **[AegisWallet-macOS.dmg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-macOS.dmg)** *(Apple Silicon + Intel, zero `.zip`)* | **1.9 MB** |
| **Mac Universal `.app` Installer** | 🍎📦 | **[AegisWallet-macOS.pkg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-macOS.pkg)** *(Apple Silicon + Intel, zero `.zip`)* | **1.6 MB** |
| **Android (Hot Wallet)** | 🔥🤖 | **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisHotWallet.apk)** | **5.1 MB** |
| **Android (Cold Vault)** | ❄️🤖 | **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisColdVault.apk)** | **4.9 MB** |
| **Windows (64-bit `.exe`)** | 🪟💻 | **[AegisWallet-windows-x64.exe](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-windows-x64.exe)** | **5.8 MB** |
| **Linux (64-bit Native)** | 🐧💻 | **[AegisWallet-linux-x64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-linux-x64)** | **6.4 MB** |
| **macOS Desktop Binary (Apple Silicon)** | 🍎⚙️ | **[AegisWallet-macos-arm64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-macos-arm64)** | **6.2 MB** |
| **macOS Desktop Binary (Intel)** | 🍎⚙️ | **[AegisWallet-macos-x64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-macos-x64)** | **6.5 MB** |

---

## ✅ Across-Device Native Approval Test (Live GitHub Verification)

- 🔗 **[Live Across-Device Approval Test Run #53087371940 (ALL 5 JOBS PASSED)](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/runs/53087371940)**
- 🔗 **[Across-Device Approval Workflow](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/workflows/cross-device-approval.yml)**

| Platform | Native File | Apple / OS Native Sign-In & Passkey Verification | Approval |
| :--- | :--- | :--- | :---: |
| **iPhone (iOS 16+) & iPad (iPadOS 16+)** | **[AegisWallet-iOS.ipa](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-iOS.ipa)** *(2.3 MB)* | Verified `UIDeviceFamily=[1,2]`, `com.aegis.wallet.apple`, `nm -u` `ASAuthorizationPlatformPublicKeyCredentialProvider` + `ASAuthorizationAppleIDProvider`, `GoogleService-Info.plist` (`aegis-10f22`) | ✅ APPROVED |
| **Mac Universal (Apple Silicon `arm64` + Intel `x86_64`)** | **[AegisWallet-macOS.dmg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-macOS.dmg)** *(1.9 MB)* / **[AegisWallet-macOS.pkg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-macOS.pkg)** *(1.6 MB, zero `.zip`)* | Verified `lipo` (`arm64` + `x86_64`), `com.aegis.wallet.apple`, `nm -u` Passkey & Apple Sign-In symbols on BOTH arches, `hdiutil verify`, `xar -tf` | ✅ APPROVED |
| **Windows Native (`.exe`)** | **[AegisWallet-windows-x64.exe](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisWallet-windows-x64.exe)** *(5.8 MB)* | Verified PE32+ x86-64 on `windows-latest`, full 5-tab APK parity | ✅ APPROVED |
| **Android Hot & Cold (`.apk`)** | **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisHotWallet.apk)** *(5.1 MB)* / **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.54.0/releases/AegisColdVault.apk)** *(4.9 MB)* | Signed Android Release + Google Credential Manager Passkey + Live Terminals | ✅ APPROVED |
