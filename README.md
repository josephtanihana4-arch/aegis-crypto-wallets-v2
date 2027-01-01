# 🛡️⚡ Aegis Crypto Wallets (`v1.57.0`)

**🔥 Aegis Hot Wallet** & **❄️ Aegis Cold Vault** — 100% Live Cross-Device Native Crypto Wallets for **Bitcoin (BTC)** & **Solana (SOL)** across **Android (`.apk`)**, **iPhone (iOS 16+ `.ipa`)**, **iPad (iPadOS 16+ `.ipa`)**, **Mac Universal (macOS 13+ Apple Silicon `arm64` + Intel `x86_64` `.dmg`/`.pkg` — zero `.zip`)**, **Windows (`.exe`)**, **Linux**, and **Web (`aegis-10f22.web.app`)** — with **installed PayBox Plugin (`paybox-plugin/` / `api.paybox.sh/mcp`)**, **Native Google Pay SDK (`play-services-wallet`)**, **Native Apple Pay (`PassKit`)**, PSBT, Solana Ed25519, Air-Gap QR, and Apple/Google Passkey parity. **Zero simulation.**

---

## 💳🍎🤖 Installed PayBox Plugin + Native Google Pay & Apple Pay Plugins

- **📦 Official MoonPay PayBox Plugin Installed ([`paybox-plugin/`](./paybox-plugin))**: Includes `.mcp.json` (`https://api.paybox.sh/mcp`), plugin manifest, and PayBox skills (`paybox-get-started`, `paybox-pay-and-swap`, `paybox-x402-services`), plus native PayBox connectors across **Android (Kotlin)**, **iPhone / iPad / Mac (Swift)**, **Windows / Linux Desktop (Go)**, and **Web / Multichain SDK (JavaScript)**.
- **🤖 Native Android Google Pay SDK + WebView PaymentRequest (`AegisHotWallet.apk` & `AegisColdVault.apk`)**:
  - Bundles Google's official `com.google.android.gms:play-services-wallet:19.4.0` (`Wallet.getPaymentsClient` + `IsReadyToPayRequest`) and `androidx.webkit:webkit:1.14.0` (`WebSettingsCompat.setPaymentRequestEnabled(settings, true)`) inside `GooglePayAndPayBoxPlugin.kt`.
  - Declares `<meta-data android:name="com.google.android.gms.wallet.api.enabled" android:value="true" />`, Chromium PaymentRequest `<queries>` (`org.chromium.intent.action.PAY`, `IS_READY_TO_PAY`, `UPDATE_PAYMENT_DETAILS`), and Google Wallet package visibility (`com.google.android.apps.walletnfcrel`).
  - 1-tap **Google Pay**, **Apple Pay**, **PayBox Plugin (`paybox.sh`)**, **MoonPay Buy/Sell**, **ChangeNOW**, and **PayMeGate (20 methods)** in both Hot Wallet and Cold Vault APKs.
- **🍎 Native Apple Pay (`PassKit`) across iPhone, iPad, & Universal Mac (`AegisWallet-iOS.ipa`, `AegisWallet-macOS.dmg`, `AegisWallet-macOS.pkg`)**:
  - Real `PassKit` integration in `AegisPayBoxAndApplePayPlugin.swift` (`PKPaymentAuthorizationController.canMakePayments()`, `PKPaymentRequest` builder, `api.paybox.sh/mcp` live probe, MoonPay `paymentMethod=apple_pay` & `paymentMethod=google_pay`).
  - Verified in Xcode 16 CI (`otool -L` `PassKit` + `nm -u` `PKPaymentAuthorizationController` on iPhone/iPad `arm64` and Universal Mac `arm64` + `x86_64`).
- **🌐 Web & Desktop**: Real browser `ApplePaySession.canMakePayments()` & W3C `PaymentRequest` (`https://google.com/pay`) detection in `hosting/public/js/ramp-controller.js`, `multichain-wallet/src/plugins/payboxPlugin.js` (**26/26 `node --test` PASS**), and `desktop-native/pkg/network/paybox_plugin.go` (**7/7 Go packages `go test -race` PASS**).

---

## 📊 Balanced Multi-Language Native Architecture

Every platform ships its own full, compiled, unit-tested native codebase — keeping **Kotlin under 50%** with zero simulation:

| Language | Platform / Stack | Verification |
| :--- | :--- | :--- |
| **Kotlin** | Android Hot Wallet & Cold Vault APKs + `crypto-core` + `GooglePayAndPayBoxPlugin` | Signed Release APKs (`play-services-wallet` + `androidx.webkit` verified) |
| **Go** | Windows `.exe`, Linux x64 & macOS Desktop (`pkg/network/paybox_plugin.go` + crypto/vault) | `go vet` + **7/7 packages `go test -race` PASS** |
| **Swift** | iPhone, iPad & Universal Mac `.app` (`AegisPayBoxAndApplePayPlugin.swift` + `PassKit`) | Compiled & `PassKit` verified on Xcode `macos-15` |
| **JavaScript** | `multichain-wallet` SDK (`payboxPlugin.js`) + `paymegate-relay` + WebAuthn/Ramp portal | **26/26 `node --test` PASS** |
| **HTML / CSS / Shell** | Firebase Hosting WebAuthn Portal (`aegis-10f22.web.app`) & tooling | Syntax & AASA verified |

---

## 📲✨ How to Install Both Android APKs (Emoji Guide)

| Step | Emoji | What to Do |
| :---: | :---: | :--- |
| **1** | ⬇️📱 | **Download the Release-Signed APKs**:<br>• 🔥 **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.57.0/releases/AegisHotWallet.apk)** *(Daily spend, Google Pay SDK, Apple Pay, PayBox Plugin, MoonPay, ChangeNOW)*<br>• ❄️ **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.57.0/releases/AegisColdVault.apk)** *(Offline Cold Vault, air-gapped QR signing, Google Pay SDK, PayBox Plugin)* |
| **2** | 📂👆 | **Tap the downloaded `.apk` file** in your Android **Downloads** or **Files** app. |
| **3** | 🔓⚙️ | If Android asks for permission, tap **Settings → Allow from this source** (Install unknown apps). |
| **4** | ✅🚀 | Tap **Install**, then **Open**! Both apps work on **Android Phones & Tablets** (vertical ⬆️ and sideways ↔️). |
| **5** | 🔐🔑 | Unlock returning wallets directly with your **Passkey** (no Google Account re-login), or create a new **Passkey** on first launch. |

- 🔒 **Public Repo Security**: Zero live private API keys are committed to this repository (`PUBLIC_REPO_SECRET_HITS: 0`).

---

## 💻🍎🐧📱 All Native Platform Downloads (`v1.58.0`)

| Platform | Emoji | Native File | Highlights |
| :--- | :---: | :--- | :--- |
| **Android `com.company.appuser` (`.apk`)** | 🔗🤖 | **[AegisAppUser-com.company.appuser.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisAppUser-com.company.appuser.apk)** | Package `com.company.appuser` • Scheme `com.company.appuser://` • Google Pay SDK + PayBox Plugin |
| **iOS `com.company.appuser` (`.ipa`)** | 🔗🍎 | **[AegisAppUser-com.company.appuser.ipa](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisAppUser-com.company.appuser.ipa)** | Bundle ID `com.company.appuser` • iPhone (`1`) & iPad (`2`) • Apple Pay (`PassKit`) + PayBox Plugin |
| **Android Native Hot Wallet (`.apk`)** | 🔥🤖 | **[AegisHotWallet.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisHotWallet.apk)** | Native Google Pay SDK (`play-services-wallet`) + WebView PaymentRequest + PayBox Plugin + Passkey |
| **Android Native Cold Vault (`.apk`)** | ❄️🤖 | **[AegisColdVault.apk](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisColdVault.apk)** | Native Google Pay SDK + PayBox Plugin + Offline Air-Gap QR Signing |
| **iPhone & iPad Universal (`.ipa`)** | 🍎📱 | **[AegisWallet-iOS.ipa](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisWallet-iOS.ipa)** | Native Apple Pay (`PassKit`) + PayBox Plugin + iPhone (`1`) & iPad (`2`) + Apple Passkey |
| **Mac Universal `.app` Disk Image** | 🍎💻 | **[AegisWallet-macOS.dmg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisWallet-macOS.dmg)** | Native Apple Pay (`PassKit`) + PayBox Plugin + Apple Silicon & Intel (zero `.zip`) |
| **Mac Universal `.app` Installer** | 🍎📦 | **[AegisWallet-macOS.pkg](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisWallet-macOS.pkg)** | Native Apple Pay (`PassKit`) + PayBox Plugin + Apple Silicon & Intel (zero `.zip`) |
| **Windows (64-bit `.exe`)** | 🪟💻 | **[AegisWallet-windows-x64.exe](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisWallet-windows-x64.exe)** | Native PE32+ x86-64 + PayBox MCP Plugin + Google/Apple Pay MoonPay Ramp |
| **Linux (64-bit Native)** | 🐧💻 | **[AegisWallet-linux-x64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisWallet-linux-x64)** | Native x86-64 ELF + PayBox MCP Plugin |
| **macOS Desktop Binary (Apple Silicon)** | 🍎⚙️ | **[AegisWallet-macos-arm64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisWallet-macos-arm64)** | Native Go arm64 + PayBox MCP Plugin |
| **macOS Desktop Binary (Intel)** | 🍎⚙️ | **[AegisWallet-macos-x64](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/raw/v1.58.0/releases/AegisWallet-macos-x64)** | Native Go x86-64 + PayBox MCP Plugin |

---

## ✅ Across-Device Native Approval Test (Live GitHub Verification)

- 🔗 **[Live Across-Device Approval Test Run #53155924500 (ALL 5 JOBS PASSED — Google Pay SDK + Apple Pay PassKit + PayBox Plugin)](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/runs/53155924500)**
- 🔗 **[Across-Device Approval Workflow](https://github.com/josephtanihana4-arch/aegis-crypto-wallets-v2/actions/workflows/cross-device-approval.yml)**
