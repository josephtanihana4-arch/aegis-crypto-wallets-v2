/**
 * Aegis Crypto Wallets — Stateless PayMeGate v1 Relay (Cloudflare Worker)
 *
 * Zero database, zero Cloud SQL, zero Google Cloud, zero hardcoded secrets.
 * Holds your merchant `PAYMEGATE_API_KEY` solely as an encrypted Cloudflare Worker Secret,
 * allowing Public APK users to run live On-Ramp & Off-Ramp WebViews automatically without
 * creating a PayMeGate account or pasting an API key — while STRICTLY BLOCKING payout-wallet
 * mutations (`PUT /v1/wallet`) so nobody can ever hijack your BTC or SOL payout addresses.
 */

const PAYMEGATE_UPSTREAM = "https://api.paymegate.com";
const MAX_BODY_BYTES = 16 * 1024;
const UUID_SEGMENT_RE = /^[a-zA-Z0-9_-]{4,80}$/;

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, PATCH, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, Accept, X-Relay-Admin-Token",
  "X-Content-Type-Options": "nosniff",
  "Cache-Control": "no-store",
};

function jsonResponse(status, payload) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...CORS_HEADERS,
    },
  });
}

function isAuthorizedAdmin(request, env) {
  const expected = (env?.RELAY_ADMIN_TOKEN || "").trim();
  if (!expected) return false;
  const provided = (request.headers.get("X-Relay-Admin-Token") || "").trim();
  if (provided.length !== expected.length) return false;
  // Constant-time string comparison
  let diff = 0;
  for (let i = 0; i < expected.length; i++) {
    diff |= expected.charCodeAt(i) ^ provided.charCodeAt(i);
  }
  return diff === 0;
}

/**
 * Strict route allowlist. Every other HTTP method and path — especially PUT /v1/wallet —
 * is rejected with HTTP 403 before touching the upstream API.
 */
export function resolveAllowedUpstreamRoute(method, pathname, search, request, env) {
  const m = method.toUpperCase();

  // 1. Health check (public)
  if (m === "GET" && (pathname === "/v1/health" || pathname === "/health" || pathname === "/")) {
    return { allowed: true, requiresKey: false, upstreamPath: "/v1/health" };
  }

  // 2. Explicitly block ALL wallet mutations (payout hijacking protection)
  if (pathname === "/v1/wallet" || pathname.startsWith("/v1/wallet/")) {
    if (m === "GET" && (env?.ALLOW_PUBLIC_WALLET_READ ?? "true") !== "false") {
      return { allowed: true, requiresKey: true, upstreamPath: "/v1/wallet" };
    }
    return {
      allowed: false,
      code: "ENDPOINT_BLOCKED_BY_RELAY",
      message: "Wallet payout modifications (PUT /v1/wallet) are permanently blocked by the Aegis relay for security.",
    };
  }

  // 3. Payment methods (20 live PayMeGate methods)
  if (m === "GET" && pathname === "/v1/payment-methods") {
    const qs = search && search.includes("forceFetch=true") ? "?forceFetch=true" : "";
    return { allowed: true, requiresKey: true, upstreamPath: `/v1/payment-methods${qs}` };
  }

  // 4. Create live On-Ramp / Off-Ramp order
  if (m === "POST" && pathname === "/v1/orders") {
    return { allowed: true, requiresKey: true, upstreamPath: "/v1/orders", validateOrderBody: true };
  }

  // 5. Inspect live order status or cancel unpaid order
  if (pathname.startsWith("/v1/orders/")) {
    const parts = pathname.slice("/v1/orders/".length).split("/");
    if (m === "GET" && parts.length === 1 && UUID_SEGMENT_RE.test(parts[0])) {
      return { allowed: true, requiresKey: true, upstreamPath: `/v1/orders/${parts[0]}` };
    }
    if (m === "POST" && parts.length === 2 && parts[1] === "cancel" && UUID_SEGMENT_RE.test(parts[0])) {
      return { allowed: true, requiresKey: true, upstreamPath: `/v1/orders/${parts[0]}/cancel` };
    }
  }

  // 6. Hosted payment pages: read-only allowed publicly; mutations require X-Relay-Admin-Token
  if (pathname === "/v1/products") {
    if (m === "GET" && (env?.ALLOW_PUBLIC_PRODUCTS_READ ?? "true") !== "false") {
      return { allowed: true, requiresKey: true, upstreamPath: "/v1/products" };
    }
    if (m === "POST" && isAuthorizedAdmin(request, env)) {
      return { allowed: true, requiresKey: true, upstreamPath: "/v1/products" };
    }
    return {
      allowed: false,
      code: "ADMIN_TOKEN_REQUIRED",
      message: "Creating hosted payment pages via public relay requires X-Relay-Admin-Token.",
    };
  }

  if (pathname.startsWith("/v1/products/")) {
    const prodId = pathname.slice("/v1/products/".length);
    if (m === "PATCH" && UUID_SEGMENT_RE.test(prodId) && isAuthorizedAdmin(request, env)) {
      return { allowed: true, requiresKey: true, upstreamPath: `/v1/products/${prodId}` };
    }
    return {
      allowed: false,
      code: "ADMIN_TOKEN_REQUIRED",
      message: "Modifying hosted payment pages via public relay requires X-Relay-Admin-Token.",
    };
  }

  return {
    allowed: false,
    code: "ENDPOINT_BLOCKED_BY_RELAY",
    message: `Route ${m} ${pathname} is not permitted on the Aegis PayMeGate relay.`,
  };
}

function validateAndSanitizeOrderBody(rawBody) {
  let parsed;
  try {
    parsed = JSON.parse(rawBody);
  } catch {
    return { ok: false, message: "Order request body must be valid JSON." };
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    return { ok: false, message: "Order payload must be a JSON object." };
  }
  const amount = String(parsed.amount ?? "").trim();
  if (!/^[0-9]{1,18}(\.[0-9]{1,2})?$/.test(amount) || Number(amount) <= 0) {
    return { ok: false, message: "Enter a valid positive decimal amount (e.g. 25.00)." };
  }
  const currency = String(parsed.currency ?? "").trim().toUpperCase();
  if (!/^[A-Z]{3}$/.test(currency)) {
    return { ok: false, message: "Currency must be a 3-letter ISO code (e.g. USD)." };
  }
  if (!Array.isArray(parsed.paymentMethodsKeys) || parsed.paymentMethodsKeys.length === 0) {
    return { ok: false, message: "paymentMethodsKeys must be a non-empty array." };
  }
  // Strip any unexpected wallet override fields so callers can never divert merchant settlement
  delete parsed.payoutWallet;
  delete parsed.cryptoWallets;
  delete parsed.walletOverride;
  delete parsed.settlementWallet;
  parsed.amount = amount;
  parsed.currency = currency;
  return { ok: true, body: JSON.stringify(parsed) };
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    const url = new URL(request.url);
    const route = resolveAllowedUpstreamRoute(request.method, url.pathname, url.search, request, env);
    if (!route.allowed) {
      return jsonResponse(403, {
        error: {
          code: route.code,
          message: route.message,
        },
      });
    }

    const apiKey = (env?.PAYMEGATE_API_KEY || "").trim();
    if (route.requiresKey && !apiKey) {
      return jsonResponse(503, {
        error: {
          code: "RELAY_KEY_NOT_CONFIGURED",
          message: "Set PAYMEGATE_API_KEY using `npx wrangler secret put PAYMEGATE_API_KEY`.",
        },
      });
    }

    let outboundBody;
    if (request.method === "POST" || request.method === "PATCH") {
      const rawText = await request.text();
      if (new TextEncoder().encode(rawText).byteLength > MAX_BODY_BYTES) {
        return jsonResponse(413, {
          error: { code: "PAYLOAD_TOO_LARGE", message: "Request body exceeds 16 KB limit." },
        });
      }
      if (route.validateOrderBody) {
        const checked = validateAndSanitizeOrderBody(rawText);
        if (!checked.ok) {
          return jsonResponse(400, {
            error: { code: "INVALID_ORDER_PAYLOAD", message: checked.message },
          });
        }
        outboundBody = checked.body;
      } else {
        outboundBody = rawText || "{}";
      }
    }

    const upstreamBase = (env?.PAYMEGATE_UPSTREAM_URL || PAYMEGATE_UPSTREAM).replace(/\/+$/, "");
    const headers = new Headers({
      Accept: "application/json",
      "User-Agent": "AegisPayMeGateRelay/1.9.0",
    });
    if (route.requiresKey) {
      headers.set("X-API-Key", apiKey);
    }
    if (outboundBody !== undefined) {
      headers.set("Content-Type", "application/json; charset=utf-8");
    }

    const upstreamResp = await fetch(`${upstreamBase}${route.upstreamPath}`, {
      method: request.method,
      headers,
      body: outboundBody,
    });

    const respText = await upstreamResp.text();
    return new Response(respText, {
      status: upstreamResp.status,
      headers: {
        "Content-Type": upstreamResp.headers.get("Content-Type") || "application/json; charset=utf-8",
        ...CORS_HEADERS,
      },
    });
  },
};
