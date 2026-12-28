import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SQL_DIR = path.resolve(__dirname, "..", "sql");

const TERMINAL_ORDER_STATUSES = new Set([
  "COMPLETED",
  "PAID",
  "SETTLED",
  "CANCELLED",
  "CANCELED",
  "EXPIRED",
  "FAILED",
  "REFUNDED",
]);

export function isTerminalOrderStatus(status) {
  return TERMINAL_ORDER_STATUSES.has(String(status || "").trim().toUpperCase());
}

/**
 * Unified SQL Cloud Payment Database adapter.
 * - Uses PostgreSQL (pg) whenever DATABASE_URL is set (Render, Railway, Fly.io, Supabase, Neon, VPS).
 * - Automatically falls back to Node 22 built-in SQLite (node:sqlite) for zero-config SQL persistence.
 */
export class PaymentSqlDb {
  constructor() {
    this.engine = "sqlite";
    this.pgPool = null;
    this.sqlite = null;
  }

  async init() {
    const databaseUrl = (process.env.DATABASE_URL || "").trim();
    if (databaseUrl) {
      const { Pool } = await import("pg");
      const sslEnabled =
        process.env.PGSSLMODE !== "disable" &&
        !databaseUrl.includes("localhost") &&
        !databaseUrl.includes("127.0.0.1");
      this.pgPool = new Pool({
        connectionString: databaseUrl,
        ssl: sslEnabled ? { rejectUnauthorized: false } : false,
        max: 10,
      });
      this.engine = "postgres";
      const schemaSql = fs.readFileSync(path.join(SQL_DIR, "schema.postgres.sql"), "utf8");
      await this.pgPool.query(schemaSql);
      return this;
    }

    const { DatabaseSync } = await import("node:sqlite");
    const dbPath =
      (process.env.SQLITE_PATH || "").trim() ||
      path.resolve(__dirname, "..", "data", "aegis-payments.db");
    fs.mkdirSync(path.dirname(dbPath), { recursive: true });
    this.sqlite = new DatabaseSync(dbPath);
    this.sqlite.exec("PRAGMA journal_mode = WAL;");
    this.sqlite.exec("PRAGMA foreign_keys = ON;");
    const schemaSql = fs.readFileSync(path.join(SQL_DIR, "schema.sqlite.sql"), "utf8");
    this.sqlite.exec(schemaSql);
    this.engine = "sqlite";
    return this;
  }

  async close() {
    if (this.pgPool) await this.pgPool.end();
    if (this.sqlite) this.sqlite.close();
  }

  async upsertPaymentMethods(methods) {
    const nowIso = new Date().toISOString();
    if (this.engine === "postgres") {
      for (const m of methods) {
        await this.pgPool.query(
          `INSERT INTO payment_methods
            (method_key, display_name, minimum_amount, minimum_currency, fees, status, is_crypto, synced_at)
           VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
           ON CONFLICT (method_key) DO UPDATE SET
            display_name = EXCLUDED.display_name,
            minimum_amount = EXCLUDED.minimum_amount,
            minimum_currency = EXCLUDED.minimum_currency,
            fees = EXCLUDED.fees,
            status = EXCLUDED.status,
            is_crypto = EXCLUDED.is_crypto,
            synced_at = EXCLUDED.synced_at`,
          [
            String(m.key),
            String(m.displayName || m.key),
            String(m.minimumAmount ?? "2.00"),
            String(m.minimumCurrency || "USD"),
            String(m.fees || ""),
            String(m.status || "AVAILABLE"),
            String(m.key).toLowerCase() === "crypto",
            nowIso,
          ]
        );
      }
      return methods.length;
    }

    const stmt = this.sqlite.prepare(
      `INSERT INTO payment_methods
        (method_key, display_name, minimum_amount, minimum_currency, fees, status, is_crypto, synced_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(method_key) DO UPDATE SET
        display_name = excluded.display_name,
        minimum_amount = excluded.minimum_amount,
        minimum_currency = excluded.minimum_currency,
        fees = excluded.fees,
        status = excluded.status,
        is_crypto = excluded.is_crypto,
        synced_at = excluded.synced_at`
    );
    for (const m of methods) {
      stmt.run(
        String(m.key),
        String(m.displayName || m.key),
        String(m.minimumAmount ?? "2.00"),
        String(m.minimumCurrency || "USD"),
        String(m.fees || ""),
        String(m.status || "AVAILABLE"),
        String(m.key).toLowerCase() === "crypto" ? 1 : 0,
        nowIso
      );
    }
    return methods.length;
  }

  async listPaymentMethods() {
    if (this.engine === "postgres") {
      const { rows } = await this.pgPool.query(
        `SELECT method_key, display_name, minimum_amount, minimum_currency, fees, status, is_crypto, synced_at
         FROM payment_methods ORDER BY is_crypto DESC, method_key ASC`
      );
      return rows.map(mapMethodRow);
    }
    const rows = this.sqlite
      .prepare(
        `SELECT method_key, display_name, minimum_amount, minimum_currency, fees, status, is_crypto, synced_at
         FROM payment_methods ORDER BY is_crypto DESC, method_key ASC`
      )
      .all();
    return rows.map(mapMethodRow);
  }

  async saveWalletConfig(rawWalletObj) {
    const cryptoWallets = rawWalletObj?.cryptoWallets || {};
    const networks = Array.isArray(rawWalletObj?.configuredNetworks)
      ? rawWalletObj.configuredNetworks
      : [];
    const nowIso = new Date().toISOString();
    const values = [
      rawWalletObj?.configured ? 1 : 0,
      String(rawWalletObj?.payoutWallet || ""),
      String(cryptoWallets.btc || ""),
      String(cryptoWallets.solana || ""),
      String(cryptoWallets.evm || ""),
      JSON.stringify(networks),
      rawWalletObj?.includeCrypto === false ? 0 : 1,
      rawWalletObj?.orderWalletOverrideEnabled ? 1 : 0,
      JSON.stringify(rawWalletObj || {}),
      nowIso,
    ];

    if (this.engine === "postgres") {
      await this.pgPool.query(
        `INSERT INTO wallet_payout_config
          (id, configured, payout_wallet, btc_wallet, solana_wallet, evm_wallet,
           configured_networks_json, include_crypto, order_wallet_override_enabled, raw_json, synced_at)
         VALUES (1, $1, $2, $3, $4, $5, $6, $7, $8, $9, $10)
         ON CONFLICT (id) DO UPDATE SET
          configured = EXCLUDED.configured,
          payout_wallet = EXCLUDED.payout_wallet,
          btc_wallet = EXCLUDED.btc_wallet,
          solana_wallet = EXCLUDED.solana_wallet,
          evm_wallet = EXCLUDED.evm_wallet,
          configured_networks_json = EXCLUDED.configured_networks_json,
          include_crypto = EXCLUDED.include_crypto,
          order_wallet_override_enabled = EXCLUDED.order_wallet_override_enabled,
          raw_json = EXCLUDED.raw_json,
          synced_at = EXCLUDED.synced_at`,
        [
          Boolean(values[0]),
          values[1],
          values[2],
          values[3],
          values[4],
          values[5],
          Boolean(values[6]),
          Boolean(values[7]),
          values[8],
          values[9],
        ]
      );
      return;
    }

    this.sqlite
      .prepare(
        `INSERT INTO wallet_payout_config
          (id, configured, payout_wallet, btc_wallet, solana_wallet, evm_wallet,
           configured_networks_json, include_crypto, order_wallet_override_enabled, raw_json, synced_at)
         VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(id) DO UPDATE SET
          configured = excluded.configured,
          payout_wallet = excluded.payout_wallet,
          btc_wallet = excluded.btc_wallet,
          solana_wallet = excluded.solana_wallet,
          evm_wallet = excluded.evm_wallet,
          configured_networks_json = excluded.configured_networks_json,
          include_crypto = excluded.include_crypto,
          order_wallet_override_enabled = excluded.order_wallet_override_enabled,
          raw_json = excluded.raw_json,
          synced_at = excluded.synced_at`
      )
      .run(...values);
  }

  async getWalletConfig() {
    let row = null;
    if (this.engine === "postgres") {
      const { rows } = await this.pgPool.query(`SELECT * FROM wallet_payout_config WHERE id = 1`);
      row = rows[0] || null;
    } else {
      row = this.sqlite.prepare(`SELECT * FROM wallet_payout_config WHERE id = 1`).get() || null;
    }
    if (!row) return null;
    try {
      return JSON.parse(row.raw_json);
    } catch {
      return {
        configured: Boolean(row.configured),
        payoutWallet: row.payout_wallet,
        cryptoWallets: {
          btc: row.btc_wallet,
          solana: row.solana_wallet,
          evm: row.evm_wallet,
        },
        configuredNetworks: safeJsonArray(row.configured_networks_json),
        includeCrypto: Boolean(row.include_crypto),
        orderWalletOverrideEnabled: Boolean(row.order_wallet_override_enabled),
      };
    }
  }

  async upsertOrder(orderObj, meta = {}) {
    const orderUUID = String(orderObj.orderUUID || orderObj.uuid || "");
    if (!orderUUID) throw new Error("Order response missing orderUUID");

    const existing = await this.getOrderByUuid(orderUUID);
    const flowType = normalizeFlowType(
      meta.flowType ||
        existing?.flowType ||
        (String(orderObj.description || "").toLowerCase().includes("sell") ||
        String(orderObj.description || "").toLowerCase().includes("off-ramp")
          ? "OFFRAMP"
          : "ONRAMP")
    );
    const prevStatus = existing?.status || "";
    const newStatus = String(orderObj.status || "PENDING");
    const methodsArr = Array.isArray(orderObj.paymentMethodsKeys)
      ? orderObj.paymentMethodsKeys
      : Array.isArray(meta.paymentMethodsKeys)
        ? meta.paymentMethodsKeys
        : existing?.paymentMethodsKeys || [];
    const nowIso = new Date().toISOString();

    const params = [
      orderUUID,
      flowType,
      String(orderObj.externalId || meta.externalId || existing?.externalId || ""),
      String(orderObj.amount ?? meta.amount ?? existing?.amount ?? "0.00"),
      String(orderObj.currency || meta.currency || existing?.currency || "USD"),
      newStatus,
      String(orderObj.provisioningStatus || ""),
      String(orderObj.checkoutUrl || existing?.checkoutUrl || ""),
      String(orderObj.directPaymentLink || existing?.directPaymentLink || ""),
      JSON.stringify(methodsArr),
      String(orderObj.description || meta.description || existing?.description || ""),
      String(orderObj.feePercent ?? ""),
      String(orderObj.platformFeeAmount ?? ""),
      String(orderObj.netAmount ?? ""),
      String(orderObj.transactionRef || ""),
      String(orderObj.customerEmail || meta.customerEmail || existing?.customerEmail || ""),
      String(meta.targetAsset || existing?.targetAsset || ""),
      String(meta.targetAddress || existing?.targetAddress || ""),
      JSON.stringify(orderObj),
      String(orderObj.createdAt || existing?.createdAt || nowIso),
      String(orderObj.expiresAt || existing?.expiresAt || ""),
      nowIso,
    ];

    if (this.engine === "postgres") {
      await this.pgPool.query(
        `INSERT INTO payment_orders
          (order_uuid, flow_type, external_id, amount, currency, status, provisioning_status,
           checkout_url, direct_payment_link, payment_methods_json, description, fee_percent,
           platform_fee_amount, net_amount, transaction_ref, customer_email, target_asset,
           target_address, raw_json, created_at, expires_at, updated_at)
         VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16,$17,$18,$19,$20,$21,$22)
         ON CONFLICT (order_uuid) DO UPDATE SET
          flow_type = EXCLUDED.flow_type,
          status = EXCLUDED.status,
          provisioning_status = EXCLUDED.provisioning_status,
          checkout_url = CASE WHEN EXCLUDED.checkout_url <> '' THEN EXCLUDED.checkout_url ELSE payment_orders.checkout_url END,
          direct_payment_link = CASE WHEN EXCLUDED.direct_payment_link <> '' THEN EXCLUDED.direct_payment_link ELSE payment_orders.direct_payment_link END,
          fee_percent = EXCLUDED.fee_percent,
          platform_fee_amount = EXCLUDED.platform_fee_amount,
          net_amount = EXCLUDED.net_amount,
          transaction_ref = EXCLUDED.transaction_ref,
          raw_json = EXCLUDED.raw_json,
          expires_at = EXCLUDED.expires_at,
          updated_at = EXCLUDED.updated_at`,
        params
      );
    } else {
      this.sqlite
        .prepare(
          `INSERT INTO payment_orders
            (order_uuid, flow_type, external_id, amount, currency, status, provisioning_status,
             checkout_url, direct_payment_link, payment_methods_json, description, fee_percent,
             platform_fee_amount, net_amount, transaction_ref, customer_email, target_asset,
             target_address, raw_json, created_at, expires_at, updated_at)
           VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
           ON CONFLICT(order_uuid) DO UPDATE SET
            flow_type = excluded.flow_type,
            status = excluded.status,
            provisioning_status = excluded.provisioning_status,
            checkout_url = CASE WHEN excluded.checkout_url <> '' THEN excluded.checkout_url ELSE payment_orders.checkout_url END,
            direct_payment_link = CASE WHEN excluded.direct_payment_link <> '' THEN excluded.direct_payment_link ELSE payment_orders.direct_payment_link END,
            fee_percent = excluded.fee_percent,
            platform_fee_amount = excluded.platform_fee_amount,
            net_amount = excluded.net_amount,
            transaction_ref = excluded.transaction_ref,
            raw_json = excluded.raw_json,
            expires_at = excluded.expires_at,
            updated_at = excluded.updated_at`
        )
        .run(...params);
    }

    if (!existing) {
      await this.recordOrderEvent(orderUUID, "ORDER_CREATED", "", newStatus, orderObj);
    } else if (prevStatus !== newStatus) {
      await this.recordOrderEvent(
        orderUUID,
        meta.eventType || "STATUS_CHANGED",
        prevStatus,
        newStatus,
        orderObj
      );
    }
    return this.getOrderByUuid(orderUUID);
  }

  async recordOrderEvent(orderUUID, eventType, prevStatus, newStatus, payload) {
    const payloadJson = JSON.stringify(payload || {});
    if (this.engine === "postgres") {
      await this.pgPool.query(
        `INSERT INTO order_status_events (order_uuid, event_type, previous_status, new_status, payload_json)
         VALUES ($1, $2, $3, $4, $5)`,
        [orderUUID, eventType, prevStatus, newStatus, payloadJson]
      );
      return;
    }
    this.sqlite
      .prepare(
        `INSERT INTO order_status_events (order_uuid, event_type, previous_status, new_status, payload_json)
         VALUES (?, ?, ?, ?, ?)`
      )
      .run(orderUUID, eventType, prevStatus, newStatus, payloadJson);
  }

  async getOrderByUuid(orderUUID) {
    let row = null;
    if (this.engine === "postgres") {
      const { rows } = await this.pgPool.query(
        `SELECT * FROM payment_orders WHERE order_uuid = $1`,
        [orderUUID]
      );
      row = rows[0] || null;
    } else {
      row =
        this.sqlite.prepare(`SELECT * FROM payment_orders WHERE order_uuid = ?`).get(orderUUID) ||
        null;
    }
    return row ? mapOrderRow(row) : null;
  }

  async listOrders(flowFilter = null, limit = 50) {
    const safeLimit = Math.min(Math.max(Number(limit) || 50, 1), 200);
    const normalizedFlow = flowFilter ? normalizeFlowType(flowFilter) : null;
    if (this.engine === "postgres") {
      const { rows } = normalizedFlow
        ? await this.pgPool.query(
            `SELECT * FROM payment_orders WHERE flow_type = $1 ORDER BY updated_at DESC LIMIT $2`,
            [normalizedFlow, safeLimit]
          )
        : await this.pgPool.query(
            `SELECT * FROM payment_orders ORDER BY updated_at DESC LIMIT $1`,
            [safeLimit]
          );
      return rows.map(mapOrderRow);
    }
    const rows = normalizedFlow
      ? this.sqlite
          .prepare(
            `SELECT * FROM payment_orders WHERE flow_type = ? ORDER BY updated_at DESC LIMIT ?`
          )
          .all(normalizedFlow, safeLimit)
      : this.sqlite
          .prepare(`SELECT * FROM payment_orders ORDER BY updated_at DESC LIMIT ?`)
          .all(safeLimit);
    return rows.map(mapOrderRow);
  }

  async listPendingOrders(limit = 25) {
    const all = await this.listOrders(null, 100);
    return all.filter((o) => !isTerminalOrderStatus(o.status)).slice(0, limit);
  }

  async upsertHostedPages(pages) {
    for (const p of pages) {
      await this.upsertHostedPage(p);
    }
    return pages.length;
  }

  async upsertHostedPage(p) {
    const productUUID = String(p.productUUID || p.uuid || "");
    if (!productUUID) return null;
    const methodsArr = Array.isArray(p.paymentMethodsKeys) ? p.paymentMethodsKeys : [];
    const params = [
      productUUID,
      String(p.name || "Aegis Payment Page"),
      String(p.description || ""),
      String(p.checkoutUrl || `https://www.paymegate.com/checkout/${productUUID}`),
      p.active === false ? 0 : 1,
      p.allowPriceOverride === false ? 0 : 1,
      String(p.amount ?? "0.00"),
      String(p.currency || "USD"),
      JSON.stringify(methodsArr),
      String(p.metadata?.acceptedNetworks || p.acceptedNetworks || ""),
      JSON.stringify(p),
      String(p.createdAt || ""),
      String(p.updatedAt || new Date().toISOString()),
    ];

    if (this.engine === "postgres") {
      await this.pgPool.query(
        `INSERT INTO hosted_pages
          (product_uuid, name, description, checkout_url, active, allow_price_override,
           amount, currency, payment_methods_json, accepted_networks, raw_json, created_at, updated_at)
         VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13)
         ON CONFLICT (product_uuid) DO UPDATE SET
          name = EXCLUDED.name,
          description = EXCLUDED.description,
          checkout_url = EXCLUDED.checkout_url,
          active = EXCLUDED.active,
          allow_price_override = EXCLUDED.allow_price_override,
          amount = EXCLUDED.amount,
          currency = EXCLUDED.currency,
          payment_methods_json = EXCLUDED.payment_methods_json,
          accepted_networks = EXCLUDED.accepted_networks,
          raw_json = EXCLUDED.raw_json,
          updated_at = EXCLUDED.updated_at`,
        [
          params[0],
          params[1],
          params[2],
          params[3],
          Boolean(params[4]),
          Boolean(params[5]),
          params[6],
          params[7],
          params[8],
          params[9],
          params[10],
          params[11],
          params[12],
        ]
      );
      return;
    }

    this.sqlite
      .prepare(
        `INSERT INTO hosted_pages
          (product_uuid, name, description, checkout_url, active, allow_price_override,
           amount, currency, payment_methods_json, accepted_networks, raw_json, created_at, updated_at)
         VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
         ON CONFLICT(product_uuid) DO UPDATE SET
          name = excluded.name,
          description = excluded.description,
          checkout_url = excluded.checkout_url,
          active = excluded.active,
          allow_price_override = excluded.allow_price_override,
          amount = excluded.amount,
          currency = excluded.currency,
          payment_methods_json = excluded.payment_methods_json,
          accepted_networks = excluded.accepted_networks,
          raw_json = excluded.raw_json,
          updated_at = excluded.updated_at`
      )
      .run(...params);
  }

  async listHostedPages() {
    if (this.engine === "postgres") {
      const { rows } = await this.pgPool.query(
        `SELECT * FROM hosted_pages ORDER BY updated_at DESC`
      );
      return rows.map(mapPageRow);
    }
    const rows = this.sqlite
      .prepare(`SELECT * FROM hosted_pages ORDER BY updated_at DESC`)
      .all();
    return rows.map(mapPageRow);
  }

  async recordSyncRun({ startedAt, finishedAt, healthOk, methodsSynced, pagesSynced, ordersRefreshed, errorMessage }) {
    if (this.engine === "postgres") {
      await this.pgPool.query(
        `INSERT INTO background_sync_runs
          (started_at, finished_at, health_ok, methods_synced, pages_synced, orders_refreshed, error_message)
         VALUES ($1, $2, $3, $4, $5, $6, $7)`,
        [
          startedAt,
          finishedAt,
          Boolean(healthOk),
          Number(methodsSynced) || 0,
          Number(pagesSynced) || 0,
          Number(ordersRefreshed) || 0,
          String(errorMessage || ""),
        ]
      );
      return;
    }
    this.sqlite
      .prepare(
        `INSERT INTO background_sync_runs
          (started_at, finished_at, health_ok, methods_synced, pages_synced, orders_refreshed, error_message)
         VALUES (?, ?, ?, ?, ?, ?, ?)`
      )
      .run(
        startedAt,
        finishedAt,
        healthOk ? 1 : 0,
        Number(methodsSynced) || 0,
        Number(pagesSynced) || 0,
        Number(ordersRefreshed) || 0,
        String(errorMessage || "")
      );
  }

  async getStats() {
    const methods = await this.listPaymentMethods();
    const orders = await this.listOrders(null, 200);
    const pages = await this.listHostedPages();
    let lastSync = null;
    if (this.engine === "postgres") {
      const { rows } = await this.pgPool.query(
        `SELECT * FROM background_sync_runs ORDER BY id DESC LIMIT 1`
      );
      lastSync = rows[0] || null;
    } else {
      lastSync =
        this.sqlite.prepare(`SELECT * FROM background_sync_runs ORDER BY id DESC LIMIT 1`).get() ||
        null;
    }
    return {
      sqlEngine: this.engine,
      paymentMethodsCount: methods.length,
      onRampOrdersCount: orders.filter((o) => o.flowType === "ONRAMP").length,
      offRampOrdersCount: orders.filter((o) => o.flowType === "OFFRAMP").length,
      totalOrdersCount: orders.length,
      hostedPagesCount: pages.length,
      lastBackgroundSync: lastSync
        ? {
            startedAt: lastSync.started_at,
            finishedAt: lastSync.finished_at,
            healthOk: Boolean(lastSync.health_ok),
            methodsSynced: Number(lastSync.methods_synced),
            pagesSynced: Number(lastSync.pages_synced),
            ordersRefreshed: Number(lastSync.orders_refreshed),
            errorMessage: lastSync.error_message || "",
          }
        : null,
    };
  }
}

function normalizeFlowType(value) {
  return String(value || "").trim().toUpperCase() === "OFFRAMP" ? "OFFRAMP" : "ONRAMP";
}

function safeJsonArray(str) {
  try {
    const v = JSON.parse(str || "[]");
    return Array.isArray(v) ? v : [];
  } catch {
    return [];
  }
}

function mapMethodRow(row) {
  return {
    key: row.method_key,
    displayName: row.display_name,
    minimumAmount: row.minimum_amount,
    minimumCurrency: row.minimum_currency,
    fees: row.fees || "",
    status: row.status || "AVAILABLE",
    syncedAt: row.synced_at,
  };
}

function mapOrderRow(row) {
  return {
    orderUUID: row.order_uuid,
    flowType: row.flow_type,
    externalId: row.external_id || "",
    amount: row.amount,
    currency: row.currency,
    status: row.status,
    provisioningStatus: row.provisioning_status || "",
    checkoutUrl: row.checkout_url || "",
    directPaymentLink: row.direct_payment_link || "",
    paymentMethodsKeys: safeJsonArray(row.payment_methods_json),
    description: row.description || "",
    feePercent: row.fee_percent || "",
    platformFeeAmount: row.platform_fee_amount || "",
    netAmount: row.net_amount || "",
    transactionRef: row.transaction_ref || "",
    customerEmail: row.customer_email || "",
    targetAsset: row.target_asset || "",
    targetAddress: row.target_address || "",
    createdAt: row.created_at || "",
    expiresAt: row.expires_at || "",
    updatedAt: row.updated_at || "",
  };
}

function mapPageRow(row) {
  return {
    productUUID: row.product_uuid,
    name: row.name,
    description: row.description || "",
    checkoutUrl: row.checkout_url || "",
    active: Boolean(row.active),
    allowPriceOverride: Boolean(row.allow_price_override),
    amount: row.amount,
    currency: row.currency,
    paymentMethodsKeys: safeJsonArray(row.payment_methods_json),
    metadata: { acceptedNetworks: row.accepted_networks || "" },
    createdAt: row.created_at || "",
    updatedAt: row.updated_at || "",
  };
}
