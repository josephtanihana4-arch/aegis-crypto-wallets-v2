/**
 * Real Crossmint Onramp & Offramp Order API Server (zero third-party runtime dependencies).
 * Runs natively on Node.js 20/22/24+ (`node server/createOrder.mjs`).
 *
 * Requires CROSSMINT_SERVER_SIDE_API_KEY in the environment (sk_staging_... or sk_production_...)
 * with `orders.create` and `orders.read` scopes (plus `payment-methods.create` for offramp).
 */
import http from "node:http";
import { fileURLToPath } from "node:url";

const PORT = Number(process.env.PORT || 3000);

export const USDC_TOKEN_LOCATORS = {
  solanaDevnet: "solana:4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU",
  baseSepolia: "base-sepolia:0x036CbD53842c5426634e7929541eC2318f3dCF7e",
  stellarTestnet: "stellar:CBIELTK6YBZJU5UP2WWQEUCYKLPU6AUNZ2BQ4WWFEIE3USCIHMXQDAMA",
  solanaMainnet: "solana:EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
  baseMainnet: "base:0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913",
  polygonMainnet: "polygon:0x3c499c542cef5e3811e1192ce70d8cc03d5c3359",
};

export function getCrossmintApiBaseUrl(serverApiKey) {
  return serverApiKey.startsWith("sk_production_")
    ? "https://www.crossmint.com/api"
    : "https://staging.crossmint.com/api";
}

function sendJson(res, statusCode, body) {
  res.writeHead(statusCode, {
    "Content-Type": "application/json",
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization",
  });
  res.end(JSON.stringify(body));
}

async function readJsonBody(req) {
  const chunks = [];
  for await (const chunk of req) {
    chunks.push(typeof chunk === "string" ? Buffer.from(chunk) : chunk);
  }
  const raw = Buffer.concat(chunks).toString("utf8").trim();
  if (!raw) return {};
  return JSON.parse(raw);
}

function extractClientIp(req) {
  const forwardedFor = req.headers["x-forwarded-for"];
  if (typeof forwardedFor === "string" && forwardedFor.trim().length > 0) {
    return forwardedFor.split(",")[0].trim();
  }
  const remote = req.socket.remoteAddress?.replace(/^::ffff:/, "") ?? null;
  if (!remote || remote === "127.0.0.1" || remote === "::1") {
    return null;
  }
  return remote;
}

export const server = http.createServer(async (req, res) => {
  if (req.method === "OPTIONS") {
    res.writeHead(204, {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type, Authorization",
    });
    res.end();
    return;
  }

  const url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);

  if (req.method === "GET" && url.pathname === "/health") {
    const serverApiKey = process.env.CROSSMINT_SERVER_SIDE_API_KEY || "";
    sendJson(res, 200, {
      ok: true,
      configured: serverApiKey.length > 0,
      environment: serverApiKey.startsWith("sk_production_") ? "production" : "staging",
    });
    return;
  }

  const serverApiKey = process.env.CROSSMINT_SERVER_SIDE_API_KEY?.trim();
  if (!serverApiKey) {
    sendJson(res, 500, {
      error: "CROSSMINT_SERVER_SIDE_API_KEY is not configured in the server environment.",
    });
    return;
  }

  const apiBase = getCrossmintApiBaseUrl(serverApiKey);

  try {
    if (req.method === "POST" && url.pathname === "/api/create-order") {
      const body = await readJsonBody(req);
      const walletAddress = String(body.walletAddress || "").trim();
      const receiptEmail = String(body.receiptEmail || "").trim();
      const amount = String(body.amount || "").trim();
      const chain = String(body.chain || "solanaDevnet").trim();
      const tokenLocator =
        (typeof body.tokenLocator === "string" && body.tokenLocator.trim()) ||
        USDC_TOKEN_LOCATORS[chain];

      if (!walletAddress || !receiptEmail || !amount || !tokenLocator) {
        sendJson(res, 400, {
          error: "walletAddress, receiptEmail, amount, and valid chain/tokenLocator are required.",
        });
        return;
      }

      const headers = {
        "Content-Type": "application/json",
        "x-api-key": serverApiKey,
      };
      const clientIp = extractClientIp(req);
      if (clientIp) {
        headers["Forwarded"] = `for="${clientIp}"`;
      }

      const upstream = await fetch(`${apiBase}/2022-06-09/orders`, {
        method: "POST",
        headers,
        body: JSON.stringify({
          lineItems: [
            {
              tokenLocator,
              executionParameters: {
                mode: "exact-in",
                amount,
              },
            },
          ],
          payment: {
            method: "card",
            currency: "usd",
            receiptEmail,
          },
          recipient: {
            walletAddress,
          },
        }),
      });

      const data = await upstream.json().catch(() => ({ error: upstream.statusText }));
      sendJson(res, upstream.status, data);
      return;
    }

    if (req.method === "GET" && url.pathname.startsWith("/api/orders/")) {
      const orderId = encodeURIComponent(url.pathname.slice("/api/orders/".length));
      const upstream = await fetch(`${apiBase}/2022-06-09/orders/${orderId}`, {
        method: "GET",
        headers: {
          "x-api-key": serverApiKey,
        },
      });
      const data = await upstream.json().catch(() => ({ error: upstream.statusText }));
      sendJson(res, upstream.status, data);
      return;
    }

    if (req.method === "POST" && url.pathname === "/api/offramp-session") {
      const body = await readJsonBody(req);
      const upstream = await fetch(`${apiBase}/unstable/offramp-sessions`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-api-key": serverApiKey,
        },
        body: JSON.stringify(body),
      });
      const data = await upstream.json().catch(() => ({ error: upstream.statusText }));
      sendJson(res, upstream.status, data);
      return;
    }

    sendJson(res, 404, { error: "Not found" });
  } catch (err) {
    sendJson(res, 500, {
      error: err instanceof Error ? err.message : "Internal server error",
    });
  }
});

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  server.listen(PORT, "0.0.0.0", () => {
    console.log(`Crossmint order backend listening on http://0.0.0.0:${PORT}`);
  });
}
