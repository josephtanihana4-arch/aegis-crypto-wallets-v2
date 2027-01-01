# Aegis Crossmint Expo App (Google Pay + Apple Pay + Card Onramp)

Native React Native / Expo SDK 58 mobile application powered by `@crossmint/client-sdk-react-native-ui` with **Android Google Pay** configured via Crossmint's Expo config plugin (`enableGooglePay: true`).

## What Is Configured

1. **Dependencies installed** (exact Crossmint SDK stack):
   - `expo` (~58.1.5)
   - `@crossmint/client-sdk-react-native-ui` (^2.3.0)
   - `expo-constants`, `expo-device`, `expo-secure-store`, `expo-web-browser`
   - `react-native-get-random-values` (imported first in `index.ts`)
   - `react-native-webview`, `react-native-safe-area-context`
2. **Expo Google Pay Plugin (`app.json`)**:
   ```json
   "plugins": [
     [
       "@crossmint/client-sdk-react-native-ui",
       {
         "enableGooglePay": true
       }
     ],
     "expo-secure-store",
     "expo-web-browser"
   ]
   ```
   Running `npx expo prebuild --platform android` injects:
   - `<meta-data android:name="com.google.android.gms.wallet.api.enabled" android:value="true" />`
   - `<queries>` for `org.chromium.intent.action.PAY`, `org.chromium.intent.action.IS_READY_TO_PAY`, and `org.chromium.intent.action.UPDATE_PAYMENT_DETAILS`.
3. **Embedded Checkout (`screens/OnrampScreen.tsx`)**:
   - Enables `googlePay: true`, `applePay: true`, and `card: true` inside `payment.fiat.allowedMethods`.
   - Subscribes to `useCrossmintCheckout()` so async Google Pay declines (`order.payment.failureReason`) and completions are always surfaced immediately after the Google Pay sheet closes.
4. **Order Backend (`server/createOrder.mjs`)**:
   - Zero-dependency Node.js server calling Crossmint's real `/api/2022-06-09/orders` (Onramp) and `/api/unstable/offramp-sessions` (Offramp) APIs.

## Quickstart

```bash
cd expo-crossmint-app
cp .env.example .env.local
# Fill in EXPO_PUBLIC_CROSSMINT_CLIENT_SIDE_API_KEY and CROSSMINT_SERVER_SIDE_API_KEY

# 1. Start the real Crossmint Order API backend
CROSSMINT_SERVER_SIDE_API_KEY=sk_staging_... npm run order-server

# 2. Rebuild & run native Android (required so Google Pay manifest permissions are applied)
npx expo run:android
# Or with bare React Native CLI after prebuild:
npx react-native run-android
```

## Google Pay Production Approval Checklist (Crossmint Docs)

Google Pay works immediately in **staging** (`ck_staging_...` / `sk_staging_...`) on Android devices with Google Play Services `25.18.30+` and Android System WebView `137+`. To enable Google Pay in **production**:
1. Create a Merchant profile in the [Google Pay & Wallet Console](https://pay.google.com/business/console) and enable the Google Pay API.
2. Under **Google Pay API → Integrations → Integrate with your Android app**, submit screenshots of your staging integration (item selection, payment options, Google Pay sheet, and receipt).
3. Sign the production APK/AAB with your **release keystore** (debug signatures are blocked by Google Pay in production) and switch to `ck_production_...` / `sk_production_...` keys.
