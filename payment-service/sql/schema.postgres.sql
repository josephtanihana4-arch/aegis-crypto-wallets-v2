-- Aegis PayMeGate SQL Cloud Payment Service Schema (PostgreSQL 14+)
-- Zero simulation: stores live PayMeGate v1 API state, On-Ramp/Off-Ramp orders,
-- hosted BTC/SOL pages, payout wallet config, and background sync history.

CREATE TABLE IF NOT EXISTS payment_methods (
    method_key TEXT PRIMARY KEY,
    display_name TEXT NOT NULL,
    minimum_amount TEXT NOT NULL DEFAULT '2.00',
    minimum_currency TEXT NOT NULL DEFAULT 'USD',
    fees TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'AVAILABLE',
    is_crypto BOOLEAN NOT NULL DEFAULT FALSE,
    synced_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS wallet_payout_config (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    configured BOOLEAN NOT NULL DEFAULT FALSE,
    payout_wallet TEXT NOT NULL DEFAULT '',
    btc_wallet TEXT NOT NULL DEFAULT '',
    solana_wallet TEXT NOT NULL DEFAULT '',
    evm_wallet TEXT NOT NULL DEFAULT '',
    configured_networks_json TEXT NOT NULL DEFAULT '[]',
    include_crypto BOOLEAN NOT NULL DEFAULT TRUE,
    order_wallet_override_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    raw_json TEXT NOT NULL DEFAULT '{}',
    synced_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS payment_orders (
    order_uuid TEXT PRIMARY KEY,
    flow_type TEXT NOT NULL CHECK (flow_type IN ('ONRAMP', 'OFFRAMP')),
    external_id TEXT NOT NULL DEFAULT '',
    amount TEXT NOT NULL,
    currency TEXT NOT NULL DEFAULT 'USD',
    status TEXT NOT NULL DEFAULT 'PENDING',
    provisioning_status TEXT NOT NULL DEFAULT '',
    checkout_url TEXT NOT NULL DEFAULT '',
    direct_payment_link TEXT NOT NULL DEFAULT '',
    payment_methods_json TEXT NOT NULL DEFAULT '[]',
    description TEXT NOT NULL DEFAULT '',
    fee_percent TEXT NOT NULL DEFAULT '',
    platform_fee_amount TEXT NOT NULL DEFAULT '',
    net_amount TEXT NOT NULL DEFAULT '',
    transaction_ref TEXT NOT NULL DEFAULT '',
    customer_email TEXT NOT NULL DEFAULT '',
    target_asset TEXT NOT NULL DEFAULT '',
    target_address TEXT NOT NULL DEFAULT '',
    raw_json TEXT NOT NULL DEFAULT '{}',
    created_at TEXT NOT NULL DEFAULT '',
    expires_at TEXT NOT NULL DEFAULT '',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_payment_orders_flow_updated
    ON payment_orders (flow_type, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_payment_orders_status
    ON payment_orders (status);

CREATE TABLE IF NOT EXISTS hosted_pages (
    product_uuid TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    checkout_url TEXT NOT NULL DEFAULT '',
    active BOOLEAN NOT NULL DEFAULT TRUE,
    allow_price_override BOOLEAN NOT NULL DEFAULT TRUE,
    amount TEXT NOT NULL DEFAULT '0.00',
    currency TEXT NOT NULL DEFAULT 'USD',
    payment_methods_json TEXT NOT NULL DEFAULT '[]',
    accepted_networks TEXT NOT NULL DEFAULT '',
    raw_json TEXT NOT NULL DEFAULT '{}',
    created_at TEXT NOT NULL DEFAULT '',
    updated_at TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS order_status_events (
    id BIGSERIAL PRIMARY KEY,
    order_uuid TEXT NOT NULL,
    event_type TEXT NOT NULL,
    previous_status TEXT NOT NULL DEFAULT '',
    new_status TEXT NOT NULL DEFAULT '',
    payload_json TEXT NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_order_status_events_uuid
    ON order_status_events (order_uuid, created_at DESC);

CREATE TABLE IF NOT EXISTS background_sync_runs (
    id BIGSERIAL PRIMARY KEY,
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    finished_at TIMESTAMPTZ,
    health_ok BOOLEAN NOT NULL DEFAULT FALSE,
    methods_synced INTEGER NOT NULL DEFAULT 0,
    pages_synced INTEGER NOT NULL DEFAULT 0,
    orders_refreshed INTEGER NOT NULL DEFAULT 0,
    error_message TEXT NOT NULL DEFAULT ''
);
