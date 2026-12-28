# Aegis Stateless PayMeGate Relay (Cloudflare Worker)

Zero database, zero Cloud SQL, zero Google Cloud, zero hardcoded secrets.

This tiny Cloudflare Worker lets **Public APK builds** of **Aegis Hot Wallet** and **Aegis Cold Vault** run live PayMeGate On-Ramp & Off-Ramp (Sell) WebViews automatically in the background **without** requiring users to create a PayMeGate account or enter an API key — while keeping your `pmg_live_…` merchant secret strictly server-side and **permanently blocking `PUT /v1/wallet`** so nobody can hijack your BTC or SOL payout addresses.

## Security Guarantees
- **Allowed safely for public APK users:**
  - `GET /v1/health`
  - `GET /v1/payment-methods` (all 20 live PayMeGate methods)
  - `GET /v1/wallet` (read-only)
  - `GET /v1/products` (read-only)
  - `POST /v1/orders` (strips any wallet-override fields before forwarding)
  - `GET /v1/orders/{orderUUID}`
  - `POST /v1/orders/{orderUUID}/cancel`
- **Permanently blocked (HTTP 403):**
  - `PUT /v1/wallet` (payout wallet changes are impossible from the public relay)
  - `POST /v1/products` & `PATCH /v1/products/{id}` (blocked unless `X-Relay-Admin-Token` matches your optional `RELAY_ADMIN_TOKEN` secret)
  - Any other path or HTTP method

## Deploy in 3 Commands (Free Cloudflare Workers Tier)

```bash
cd paymegate-relay
npx wrangler login
npx wrangler secret put PAYMEGATE_API_KEY   # paste your pmg_live_... key here
npx wrangler deploy
```

Wrangler prints your live URL, e.g.:
`https://aegis-paymegate-relay.<your-subdomain>.workers.dev`

## Connect to Aegis Public APKs (Zero Secrets in the APK!)
1. **Option A — Bake the public relay URL into Public APKs at build time** (100% safe to publish in a public GitHub repo — the APK contains only the public Worker URL, zero secrets!):
   ```bash
   PAYMEGATE_RELAY_URL="https://aegis-paymegate-relay.<your-subdomain>.workers.dev" \
   gradle :hot-wallet:assembleRelease :cold-wallet:assembleRelease
   ```
   Or set `PAYMEGATE_RELAY_URL` as a GitHub Actions Repository Variable (`Settings → Secrets and variables → Actions → Variables`) and trigger the **Build Aegis APKs** workflow!
2. **Option B — Enter the relay URL in the already-built Public APK:**
   Open **Vault → Settings** (Hot Wallet) or **Security** (Cold Vault), paste your `https://...workers.dev` relay URL, and tap **Save PayMeGate Settings**.

## Run Automated Tests Locally
```bash
npm test
```
To include the live end-to-end PayMeGate API verification (creates a real order via the relay and immediately cancels it):
```bash
PAYMEGATE_API_KEY="pmg_live_..." npm test
```
