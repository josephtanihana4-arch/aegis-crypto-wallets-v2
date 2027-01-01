# 🛡️⚡ Aegis Crypto Wallets (`v1.56.0`)

**🔥 Aegis Hot Wallet**, **❄️ Aegis Cold Vault**, & **💳 Aegis Crossmint Google Pay Onramp (Expo SDK 58)** — 100% Live Cross-Device Native Crypto Wallets for **Bitcoin (BTC)**, **Solana (SOL)**, & **USDC** across **Android (`.apk`)**, **iPhone (iOS 16+ `.ipa`)**, **iPad (iPadOS 16+ `.ipa`)**, **Mac Universal (macOS 13+ Apple Silicon `arm64` + Intel `x86_64` `.dmg`/`.pkg` — zero `.zip`)**, **Windows (`.exe`)**, **Linux**, and **Web (`aegis-10f22.web.app`)** — with full 1:1 native crypto, PSBT, Solana Ed25519, Air-Gap QR, Apple/Google Passkey, and live Crossmint Google Pay / Apple Pay / Card On-Ramp & Off-Ramp parity. **Zero simulation.**

---

## 💳🤖 Crossmint Google Pay Onramp (`expo-crossmint-app` + Native Android)

Built directly from the official **Crossmint Google Pay Onramp** & **React Native Quickstart** docs:

- **Expo SDK 58 + React Native 0.88 (`expo-crossmint-app/`)**: Installed `expo`, `@crossmint/client-sdk-react-native-ui` (`^2.3.0`), `expo-constants`, `expo-device`, `expo-secure-store`, `expo-web-browser`, `react-native-get-random-values`, `react-native-webview`, `react-native-safe-area-context`, and `@react-native-community/cli`.
- **Native Google Pay Plugin (`enableGooglePay: true`)**: Configured in `expo-crossmint-app/app.json` and compiled natively into **`releases/AegisCrossmintGooglePay.apk`** (25 MB, `arm64-v8a`, Release-signed v2/v3), injecting `com.google.android.gms.wallet.api.enabled=true` and Chromium PaymentRequest `<queries>` (`org.chromium.intent.action.PAY`, `IS_READY_TO_PAY`, `UPDATE_PAYMENT_DETAILS`).
- **Native Kotlin Android APKs Updated Too**: Both `hot-wallet/src/main/AndroidManifest.xml` and `cold-wallet/src/main/AndroidManifest.xml` include the exact Crossmint Android Native Google Pay `<queries>` intents and GMS Wallet metadata (verified via `aapt dump xmltree`).
- **Real Backend Order API (`expo-crossmint-app/server/createOrder.mjs`)**: Zero-dependency Node.js server calling Crossmint `/api/2022-06-09/orders` & `/api/unstable/offramp-sessions` (Staging & Production USDC locators, `3/3 node --test` PASS, `npx tsc --noEmit` 0 errors).

```bash
cd expo-crossmint-app
npm install
# Configure EXPO_PUBLIC_CROSSMINT_CLIENT_SIDE_API_KEY & CROSSMINT_SERVER_SIDE_API_KEY (.env.local)
CROSSMINT_SERVER_SIDE_API_KEY=sk_staging_... npm run order-server
npx expo run:android
# Or bare React Native CLI after prebuild:
npx react-native run-android
```

---

## 📊 Balanced Multi-Language Native Architecture (Live GitHub Languages API)

Every platform ships its own full, compiled, unit-tested native codebase — keeping **Kotlin under 50%** with zero fake code or simulation:

| Language | Platform / Stack | Verification |
| :--- | :--- | :--- |
| **Kotlin** | Android Hot Wallet & Cold Vault APKs + `crypto-core` | Signed Release APKs + Google Pay manifest verified |
| **Go** | Windows `.exe`, Linux x64 & macOS Desktop (25 files, stdlib-only) | `go vet` + **23/23 `go test -race` PASS** |
| **Swift** | iPhone, iPad & Universal Mac `.app` (19 files, pure Apple SDKs) | Compiled & verified on Xcode `macos-15` |
| **JavaScript / TypeScript** | `expo-crossmint-app` + `multichain-wallet` SDK + `paymegate-relay` + WebAuthn portal | `tsc --noEmit` + **26/26 `node --test` PASS** |
| **HTML / CSS / Shell** | Firebase Hosting WebAuthn Portal (`aegis-10f22.web.app`) & tooling | Syntax & AASA verified |

---

## 🍎🔑 Unified Apple Ecosystem Passkey Manager (iPhone + iPad + Mac)

- **📱 iPhone (`UIDeviceFamily=1`) + 📱 iPad (`UIDeviceFamily=2`) + 💻 Mac (Universal `arm64` Apple Silicon & `x86_64` Intel)**: All three Apple devices share one unified Bundle Identifier (**`com.aegis.wallet.apple`**), one shared WebCredentials Relying Party (**`aegis-10f22.web.app`**), and Apple iCloud Keychain sync.
- **🔑 Create & Sign In with Apple Passkey (`ASAuthorizationPlatformPublicKeyCredentialProvider`)** + ** Sign in with Apple + Google API Key (`aegis-10f22`)**.

---

## 📲✨ How to Install Android APKs (Emoji Guide)

| Step | Emoji | What to Do |
| :---: | :---: | :--- |
| **1** | ⬇️📱 | **Download the Release-Signed APKs**:<br>• 💳 **[AegisCrossmintGooglePay.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisCrossmintGooglePay.apk)** *(25 MB — Expo SDK 58 Crossmint Google Pay + Card USDC Onramp)*<br>• 🔥 **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisHotWallet.apk)** *(5.1 MB — Native Kotlin Hot Wallet + Google Pay WebView intents)*<br>• ❄️ **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisColdVault.apk)** *(4.9 MB — Offline Cold Vault & air-gapped signing)* |
| **2** | 📂👆 | **Tap the downloaded `.apk` file** in your Android **Downloads** or **Files** app. |
| **3** | 🔓⚙️ | If Android asks for permission, tap **Settings → Allow from this source** (Install unknown apps). |
| **4** | ✅🚀 | Tap **Install**, then **Open**! Works on **Android Phones & Tablets** (vertical ⬆️ and sideways ↔️). |
| **5** | 🔐🔑 | Enter your Crossmint Client-Side API Key (`ck_staging_...` / `ck_production_...`) & Order API URL in **API Keys**, or unlock Hot/Cold Wallets directly with your **Passkey**. |

- 🔒 **Public Repo Security**: Zero live private API keys are committed to this repository (`PUBLIC_REPO_SECRET_HITS: 0`).

---

## 💻🍎🐧📱 All Native Platform Downloads (`v1.56.0`)

| Platform | Emoji | Native File | Real Size |
| :--- | :---: | :--- | :---: |
| **Android Crossmint Google Pay (Expo SDK 58 `.apk`)** | 💳🤖 | **[AegisCrossmintGooglePay.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisCrossmintGooglePay.apk)** *(Release-signed `arm64-v8a`, `enableGooglePay: true`)* | **25 MB** |
| **Android Native Hot Wallet (`.apk`)** | 🔥🤖 | **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisHotWallet.apk)** *(Google Pay intents + Passkey)* | **5.1 MB** |
| **Android Native Cold Vault (`.apk`)** | ❄️🤖 | **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisColdVault.apk)** *(Google Pay intents + Air-Gap QR)* | **4.9 MB** |
| **iPhone & iPad Universal (`.ipa`)** | 🍎📱 | **[AegisWallet-iOS.ipa](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisWallet-iOS.ipa)** *(iPhone `1` + iPad `2`)* | **2.7 MB** |
| **Mac Universal `.app` Disk Image** | 🍎💻 | **[AegisWallet-macOS.dmg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisWallet-macOS.dmg)** *(Apple Silicon + Intel, zero `.zip`)* | **3.0 MB** |
| **Mac Universal `.app` Installer** | 🍎📦 | **[AegisWallet-macOS.pkg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisWallet-macOS.pkg)** *(Apple Silicon + Intel, zero `.zip`)* | **2.5 MB** |
| **Windows (64-bit `.exe`)** | 🪟💻 | **[AegisWallet-windows-x64.exe](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisWallet-windows-x64.exe)** | **6.7 MB** |
| **Linux (64-bit Native)** | 🐧💻 | **[AegisWallet-linux-x64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisWallet-linux-x64)** | **7.3 MB** |
| **macOS Desktop Binary (Apple Silicon)** | 🍎⚙️ | **[AegisWallet-macos-arm64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisWallet-macos-arm64)** | **7.0 MB** |
| **macOS Desktop Binary (Intel)** | 🍎⚙️ | **[AegisWallet-macos-x64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.56.0/releases/AegisWallet-macos-x64)** | **7.5 MB** |

---

## ✅ Across-Device Native Approval Test (Live GitHub Verification)

- 🔗 **[Live Expo Crossmint Google Pay + Across-Device Approval Run #53152376591](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/runs/53152376591)**
- 🔗 **[Across-Device Approval Workflow](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/workflows/cross-device-approval.yml)**
