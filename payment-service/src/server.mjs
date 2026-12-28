import http from "node:http";
import { PaymentSqlDb } from "./db.mjs";
import { PayMeGateLiveClient } from "./paymegate.mjs";
import { BackgroundPaymentWorker } from "./worker.mjs";

const PORT = Number(process.env.PORT || 8080);
const HOST = process.env.HOST || "0.0.0.0";
const APP_ACCESS_TOKEN = (process.env.PAYMENT_SERVICE_TOKEN || "").trim();

export async function createPaymentServiceApp({ db, paymegate, worker } = {}) {
  const sqlDb = db || (await new PaymentSqlDb().init());
  const pmg = paymegate || new PayMeGateLiveClient();
  const bgWorker = worker || new BackgroundPaymentWorker({ db: sqlDb, paymegate: pmg });

  const server = http.createServer(async (req, res) => {
    setCorsHeaders(res);
    if (req.method === "OPTIONS") {
      res.writeHead(204);
      res.end();
      return;
    }

    const url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
    const pathname = url.pathname.replace(/\/+$/, "") || "/";

    try {
      // Optional shared app bearer token check for non-health/non-webhook routes if configured
      if (
        APP_ACCESS_TOKEN &&
        pathname !== "/" &&
        !pathname.endsWith("/health") &&
        !pathname.endsWith("/webhooks/paymegate")
      ) {
        const provided =
          req.headers["x-aegis-service-token"] ||
          (req.headers.authorization || "").replace(/^Bearer\s+/i, "");
        if (provided !== APP_ACCESS_TOKEN) {
          return sendJson(res, 401, { error: { message: "Unauthorized service token" } });
        }
      }

      // Live SQL Status Dashboard
      if (req.method === "GET" && pathname === "/") {
        const stats = await sqlDb.getStats();
        const methods = await sqlDb.listPaymentMethods();
        const orders = await sqlDb.listOrders(null, 20);
        return sendHtml(res, 200, renderDashboardHtml(stats, methods, orders, pmg.isConfigured));
      }

      // Health (supports both /v1/health and /api/v1/health)
      if (req.method === "GET" && (pathname === "/v1/health" || pathname === "/api/v1/health")) {
        const liveOk = await pmg.checkHealth().catch(() => false);
        const stats = await sqlDb.getStats();
        return sendJson(res, 200, {
          status: liveOk ? "ok" : "degraded",
          paymegateLive: liveOk,
          apiKeyConfiguredOnServer: pmg.isConfigured,
          ...stats,
        });
      }

      // Stats
      if (req.method === "GET" && pathname === "/api/v1/stats") {
        const stats = await sqlDb.getStats();
        return sendJson(res, 200, { data: stats });
      }

      // Trigger manual background sync
      if (req.method === "POST" && pathname === "/api/v1/sync") {
        const run = await bgWorker.runOnce();
        return sendJson(res, 200, { data: run });
      }

      // Payment Methods (live from PayMeGate + cached in SQL)
      if (
        req.method === "GET" &&
        (pathname === "/v1/payment-methods" || pathname === "/api/v1/payment-methods")
      ) {
        const forceFetch = url.searchParams.get("forceFetch") === "true";
        let methods = forceFetch ? [] : await sqlDb.listPaymentMethods();
        if (forceFetch || methods.length === 0) {
          const live = await pmg.listPaymentMethods(forceFetch);
          await sqlDb.upsertPaymentMethods(live);
          methods = await sqlDb.listPaymentMethods();
        }
        return sendJson(res, 200, { data: { paymentMethods: methods } });
      }

      // Wallet Config GET / PUT
      if (pathname === "/v1/wallet" || pathname === "/api/v1/wallet") {
        if (req.method === "GET") {
          const liveWallet = await pmg.getWallet();
          await sqlDb.saveWalletConfig(liveWallet);
          return sendJson(res, 200, { data: liveWallet });
        }
        if (req.method === "PUT") {
          const body = await readJsonBody(req);
          const updated = await pmg.updateWallet(body);
          await sqlDb.saveWalletConfig(updated);
          return sendJson(res, 200, { data: updated });
        }
      }

      // Orders List / Create (On-Ramp & Off-Ramp)
      if (
        pathname === "/v1/orders" ||
        pathname === "/api/v1/orders" ||
        pathname === "/api/v1/orders/onramp" ||
        pathname === "/api/v1/orders/offramp"
      ) {
        if (req.method === "GET") {
          const flow =
            pathname.endsWith("/onramp")
              ? "ONRAMP"
              : pathname.endsWith("/offramp")
                ? "OFFRAMP"
                : url.searchParams.get("flow");
          const orders = await sqlDb.listOrders(flow, url.searchParams.get("limit") || 50);
          return sendJson(res, 200, { data: { items: orders } });
        }
        if (req.method === "POST") {
          const body = await readJsonBody(req);
          const flowType =
            pathname.endsWith("/offramp") ||
            String(body.flowType || "").toUpperCase() === "OFFRAMP" ||
            String(body.description || "").toLowerCase().includes("sell")
              ? "OFFRAMP"
              : "ONRAMP";

          // Strip service-only metadata fields before calling live PayMeGate /v1/orders
          const {
            flowType: _f,
            targetAsset = "",
            targetAddress = "",
            ...paymegatePayload
          } = body;

          const liveOrder = await pmg.createOrder(paymegatePayload);
          await sqlDb.upsertOrder(liveOrder, {
            flowType,
            targetAsset,
            targetAddress,
            amount: paymegatePayload.amount,
            currency: paymegatePayload.currency,
            paymentMethodsKeys: paymegatePayload.paymentMethodsKeys,
            description: paymegatePayload.description,
            customerEmail: paymegatePayload.customerEmail,
          });
          return sendJson(res, 200, { data: liveOrder });
        }
      }

      // Single Order GET / Cancel
      const orderCancelMatch = pathname.match(/^\/(?:api\/)?v1\/orders\/([^/]+)\/cancel$/);
      if (req.method === "POST" && orderCancelMatch) {
        const orderUUID = decodeURIComponent(orderCancelMatch[1]);
        const liveOrder = await pmg.cancelOrder(orderUUID);
        await sqlDb.upsertOrder(liveOrder, { eventType: "CANCELLED" });
        return sendJson(res, 200, { data: liveOrder });
      }

      const orderGetMatch = pathname.match(/^\/(?:api\/)?v1\/orders\/([^/]+)$/);
      if (req.method === "GET" && orderGetMatch) {
        const orderUUID = decodeURIComponent(orderGetMatch[1]);
        const liveOrder = await pmg.getOrder(orderUUID);
        await sqlDb.upsertOrder(liveOrder, { eventType: "CLIENT_REFRESH" });
        return sendJson(res, 200, { data: liveOrder });
      }

      // Hosted BTC / SOL Payment Pages (Products)
      if (
        pathname === "/v1/products" ||
        pathname === "/api/v1/products" ||
        pathname === "/api/v1/pages"
      ) {
        if (req.method === "GET") {
          const livePages = await pmg.listProducts();
          await sqlDb.upsertHostedPages(livePages);
          return sendJson(res, 200, { data: { items: livePages } });
        }
        if (req.method === "POST") {
          const body = await readJsonBody(req);
          const created = await pmg.createProduct(body);
          await sqlDb.upsertHostedPage(created);
          return sendJson(res, 200, { data: created });
        }
      }

      const pagePatchMatch = pathname.match(/^\/(?:api\/)?v1\/(?:products|pages)\/([^/]+)$/);
      if (req.method === "PATCH" && pagePatchMatch) {
        const productUUID = decodeURIComponent(pagePatchMatch[1]);
        const body = await readJsonBody(req);
        const updated = await pmg.patchProduct(productUUID, body);
        await sqlDb.upsertHostedPage(updated);
        return sendJson(res, 200, { data: updated });
      }

      // Live PayMeGate Webhook receiver -> persists updates directly to SQL
      if (req.method === "POST" && pathname === "/api/v1/webhooks/paymegate") {
        const payload = await readJsonBody(req);
        const orderObj = payload?.data || payload?.order || payload;
        if (orderObj?.orderUUID || orderObj?.uuid) {
          await sqlDb.upsertOrder(orderObj, { eventType: "WEBHOOK" });
        }
        return sendJson(res, 200, { received: true });
      }

      sendJson(res, 404, { error: { message: `Not found: ${req.method} ${pathname}` } });
    } catch (err) {
      const code = err.statusCode && err.statusCode >= 400 && err.statusCode < 600 ? err.statusCode : 500;
      sendJson(res, code, {
        error: {
          message: err.message || "Internal Payment Service error",
          statusCode: code,
        },
      });
    }
  });

  return { server, db: sqlDb, paymegate: pmg, worker: bgWorker };
}

function setCorsHeaders(res) {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Methods", "GET,POST,PUT,PATCH,DELETE,OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type,Authorization,X-Aegis-Service-Token");
}

function sendJson(res, status, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(body),
  });
  res.end(body);
}

function sendHtml(res, status, html) {
  res.writeHead(status, {
    "Content-Type": "text/html; charset=utf-8",
    "Content-Length": Buffer.byteLength(html),
  });
  res.end(html);
}

async function readJsonBody(req) {
  const chunks = [];
  let total = 0;
  for await (const chunk of req) {
    total += chunk.length;
    if (total > 1024 * 1024) throw Object.assign(new Error("Payload too large"), { statusCode: 413 });
    chunks.push(chunk);
  }
  const raw = Buffer.concat(chunks).toString("utf8").trim();
  if (!raw) return {};
  try {
    return JSON.parse(raw);
  } catch {
    throw Object.assign(new Error("Invalid JSON body"), { statusCode: 400 });
  }
}

function escapeHtml(s) {
  return String(s ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

function renderDashboardHtml(stats, methods, orders, keyReady) {
  const methodBadges = methods
    .map(
      (m) =>
        `<span style="display:inline-block;margin:3px;padding:4px 8px;border-radius:6px;background:#1e293b;border:1px solid #334155;font-size:12px;">${escapeHtml(
          m.displayName
        )} (${escapeHtml(m.key)})</span>`
    )
    .join("");
  const orderRows =
    orders.length === 0
      ? `<tr><td colspan="6" style="padding:10px;color:#94a3b8;">No orders persisted in SQL yet.</td></tr>`
      : orders
          .map(
            (o) =>
              `<tr><td style="padding:8px;border-top:1px solid #1e293b;">${escapeHtml(o.flowType)}</td><td style="padding:8px;border-top:1px solid #1e293b;"><code>${escapeHtml(
                o.orderUUID
              )}</code></td><td style="padding:8px;border-top:1px solid #1e293b;">${escapeHtml(o.amount)} ${escapeHtml(
                o.currency
              )}</td><td style="padding:8px;border-top:1px solid #1e293b;">${escapeHtml(o.status)}</td><td style="padding:8px;border-top:1px solid #1e293b;">${escapeHtml(
                o.targetAsset
              )}</td><td style="padding:8px;border-top:1px solid #1e293b;">${escapeHtml(o.updatedAt)}</td></tr>`
          )
          .join("");

  return `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><title>Aegis SQL Cloud Payment Service</title></head>
<body style="font-family:system-ui,sans-serif;background:#0b1120;color:#e2e8f0;margin:0;padding:24px;">
  <h1 style="margin:0 0 8px;">Aegis PayMeGate SQL Cloud Payment Service</h1>
  <p style="color:#94a3b8;margin:0 0 18px;">Google-free background On-Ramp &amp; Off-Ramp service · SQL Engine: <b>${escapeHtml(
    stats.sqlEngine
  )}</b> · PayMeGate Server Key: <b>${keyReady ? "CONFIGURED" : "MISSING"}</b></p>
  <div style="display:flex;gap:12px;flex-wrap:wrap;margin-bottom:20px;">
    <div style="background:#111827;padding:12px 16px;border-radius:10px;border:1px solid #1f2937;">Live Methods: <b>${stats.paymentMethodsCount}</b></div>
    <div style="background:#111827;padding:12px 16px;border-radius:10px;border:1px solid #1f2937;">On-Ramp Orders: <b>${stats.onRampOrdersCount}</b></div>
    <div style="background:#111827;padding:12px 16px;border-radius:10px;border:1px solid #1f2937;">Off-Ramp Orders: <b>${stats.offRampOrdersCount}</b></div>
    <div style="background:#111827;padding:12px 16px;border-radius:10px;border:1px solid #1f2937;">Hosted Pages: <b>${stats.hostedPagesCount}</b></div>
  </div>
  <h2 style="font-size:16px;">Synced Live PayMeGate Methods (${methods.length})</h2>
  <div style="margin-bottom:20px;">${methodBadges || "<i>None synced yet</i>"}</div>
  <h2 style="font-size:16px;">Recent SQL Payment Orders</h2>
  <table style="width:100%;border-collapse:collapse;background:#111827;border-radius:10px;overflow:hidden;font-size:13px;">
    <thead><tr style="text-align:left;background:#1e293b;"><th style="padding:8px;">Flow</th><th style="padding:8px;">Order UUID</th><th style="padding:8px;">Amount</th><th style="padding:8px;">Status</th><th style="padding:8px;">Asset</th><th style="padding:8px;">Updated</th></tr></thead>
    <tbody>${orderRows}</tbody>
  </table>
</body></html>`;
}

// Start server when executed directly
if (import.meta.url === `file://${process.argv[1]}`) {
  const { server, db, worker } = await createPaymentServiceApp();
  worker.start();
  server.listen(PORT, HOST, () => {
    console.log(
      `[aegis-payment-service] Live on http://${HOST}:${PORT} (SQL engine: ${db.engine}, zero Google Cloud)`
    );
  });
}
