# Aegis PayMeGate SQL Cloud Payment Service (Google-Free)

Standalone background Payment Service for **Aegis Hot Wallet** & **Aegis Cold Vault** — zero Google Cloud dependencies, zero simulation.

- **Real Live PayMeGate API v1** (`https://api.paymegate.com`): holds `PAYMEGATE_API_KEY` server-side so Android users **never** enter or see an API key.
- **Real SQL Database**: PostgreSQL (`DATABASE_URL` — Supabase, Neon, Render, Railway, Fly.io, Docker Postgres, or VPS) with automatic SQLite fallback (`SQLITE_PATH`).
- **Continuous Background Sync Worker**: automatically syncs all 20 live PayMeGate payment methods, payout wallets, hosted BTC/SOL pages, and active On-Ramp / Off-Ramp order statuses every 30 seconds into SQL tables (`payment_methods`, `payment_orders`, `hosted_pages`, `wallet_payout_config`, `order_status_events`, `background_sync_runs`).

## Quick Deploy (Zero Google Cloud)

### 1. Docker + PostgreSQL 16 (Any VPS / Local Server)
```bash
export PAYMEGATE_API_KEY="pmg_live_..."
export POSTGRES_PASSWORD="strong_db_password"
docker compose up -d --build
```

### 2. Render (Managed PostgreSQL)
Push this repo to GitHub and create a Blueprint from `payment-service/render.yaml`, setting `PAYMEGATE_API_KEY` in Render Environment Variables.

### 3. Railway / Fly.io
- **Fly.io**: `cd payment-service && fly launch && fly secrets set PAYMEGATE_API_KEY="pmg_live_..." DATABASE_URL="postgres://..."`
- **Railway**: Connect `payment-service/` with a PostgreSQL plugin and set `PAYMEGATE_API_KEY`.

### 4. Wire Your Deployed URL into Aegis Hot Wallet
Either paste the deployed HTTPS URL in **Aegis Hot Wallet → Vault → Settings → SQL Cloud Payment Service URL**, or bake it into the APK at build time:
```bash
PAYMENT_SERVICE_URL="https://your-service.onrender.com" gradle :hot-wallet:assembleRelease
```
