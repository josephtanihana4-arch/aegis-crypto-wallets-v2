import test from "node:test";
import assert from "node:assert/strict";
import worker, { resolveAllowedUpstreamRoute } from "../src/worker.js";

test("strictly blocks PUT /v1/wallet to prevent payout hijacking", async () => {
  const req = new Request("https://relay.example.workers.dev/v1/wallet", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ cryptoWallets: { btc: "bc1qattacker" } }),
  });
  const resp = await worker.fetch(req, { PAYMEGATE_API_KEY: "pmg_live_dummy" });
  assert.equal(resp.status, 403);
  const body = await resp.json();
  assert.equal(body.error.code, "ENDPOINT_BLOCKED_BY_RELAY");
});

test("blocks POST /v1/products and PATCH /v1/products/:id without admin token", async () => {
  const postReq = new Request("https://relay.example.workers.dev/v1/products", {
    method: "POST",
    body: JSON.stringify({ name: "Unauthorized Page" }),
  });
  const postResp = await worker.fetch(postReq, { PAYMEGATE_API_KEY: "pmg_live_dummy" });
  assert.equal(postResp.status, 403);

  const patchReq = new Request("https://relay.example.workers.dev/v1/products/prod-123", {
    method: "PATCH",
    body: JSON.stringify({ active: false }),
  });
  const patchResp = await worker.fetch(patchReq, { PAYMEGATE_API_KEY: "pmg_live_dummy" });
  assert.equal(patchResp.status, 403);
});

test("rejects unknown paths and invalid order payloads before calling upstream", async () => {
  const badPath = await worker.fetch(
    new Request("https://relay.example.workers.dev/v1/admin/keys", { method: "GET" }),
    { PAYMEGATE_API_KEY: "pmg_live_dummy" }
  );
  assert.equal(badPath.status, 403);

  const badOrder = await worker.fetch(
    new Request("https://relay.example.workers.dev/v1/orders", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ amount: "-10", currency: "USD", paymentMethodsKeys: ["crypto"] }),
    }),
    { PAYMEGATE_API_KEY: "pmg_live_dummy" }
  );
  assert.equal(badOrder.status, 400);
});

test("returns 503 when PAYMEGATE_API_KEY secret is not configured", async () => {
  const resp = await worker.fetch(
    new Request("https://relay.example.workers.dev/v1/payment-methods", { method: "GET" }),
    {}
  );
  assert.equal(resp.status, 503);
  const body = await resp.json();
  assert.equal(body.error.code, "RELAY_KEY_NOT_CONFIGURED");
});

test("route allowlist accepts safe On-Ramp/Off-Ramp endpoints", () => {
  const env = { ALLOW_PUBLIC_WALLET_READ: "true", ALLOW_PUBLIC_PRODUCTS_READ: "true" };
  assert.equal(resolveAllowedUpstreamRoute("GET", "/v1/health", "", new Request("https://r/v1/health"), env).allowed, true);
  assert.equal(resolveAllowedUpstreamRoute("GET", "/v1/payment-methods", "?forceFetch=true", new Request("https://r/v1/payment-methods"), env).upstreamPath, "/v1/payment-methods?forceFetch=true");
  assert.equal(resolveAllowedUpstreamRoute("POST", "/v1/orders", "", new Request("https://r/v1/orders"), env).allowed, true);
  assert.equal(resolveAllowedUpstreamRoute("GET", "/v1/orders/ord_12345", "", new Request("https://r/v1/orders/ord_12345"), env).allowed, true);
  assert.equal(resolveAllowedUpstreamRoute("POST", "/v1/orders/ord_12345/cancel", "", new Request("https://r/v1/orders/ord_12345/cancel"), env).allowed, true);
});

test("LIVE end-to-end relay test against https://api.paymegate.com when PAYMEGATE_API_KEY is set", async (t) => {
  const apiKey = (process.env.PAYMEGATE_API_KEY || "").trim();
  if (!apiKey) {
    t.skip("PAYMEGATE_API_KEY not set in environment");
    return;
  }
  const env = { PAYMEGATE_API_KEY: apiKey };

  // 1. Live /v1/health
  const healthResp = await worker.fetch(new Request("https://relay.local/v1/health"), env);
  assert.equal(healthResp.status, 200);
  const healthText = await healthResp.text();
  assert.ok(healthText.includes('"ok"'));

  // 2. Live 20 payment methods via relay
  const methodsResp = await worker.fetch(new Request("https://relay.local/v1/payment-methods"), env);
  assert.equal(methodsResp.status, 200);
  const methodsJson = await methodsResp.json();
  assert.equal(methodsJson.data.paymentMethods.length, 20);

  // 3. Live order creation + wallet-override stripping + immediate cancel cleanup
  const orderResp = await worker.fetch(
    new Request("https://relay.local/v1/orders", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        externalId: `aegis_relay_test_${Math.floor(Date.now() / 1000)}`,
        amount: "25.00",
        currency: "USD",
        paymentMethodsKeys: ["crypto"],
        customer: { email: "checkout@aegiswallet.app" },
        description: "Aegis Relay Automated Verification Test",
        payoutWallet: "bc1q_should_be_stripped",
      }),
    }),
    env
  );
  assert.equal(orderResp.status, 201);
  const orderJson = await orderResp.json();
  const orderUUID = orderJson.data.orderUUID;
  assert.ok(orderUUID);
  assert.ok(orderJson.data.checkoutUrl.startsWith("https://"));

  // 4. Live order status via relay
  const getResp = await worker.fetch(new Request(`https://relay.local/v1/orders/${orderUUID}`), env);
  assert.equal(getResp.status, 200);

  // 5. Cleanup via cancel
  const cancelResp = await worker.fetch(
    new Request(`https://relay.local/v1/orders/${orderUUID}/cancel`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ reason: "Relay automated test cleanup" }),
    }),
    env
  );
  assert.equal(cancelResp.status, 200);
});
