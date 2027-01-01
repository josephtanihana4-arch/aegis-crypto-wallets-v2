import test from "node:test";
import assert from "node:assert/strict";
import {
  USDC_TOKEN_LOCATORS,
  getCrossmintApiBaseUrl,
  server,
} from "./createOrder.mjs";

test("Crossmint API base URL selects staging vs production by server key prefix", () => {
  assert.equal(
    getCrossmintApiBaseUrl("sk_staging_example"),
    "https://staging.crossmint.com/api"
  );
  assert.equal(
    getCrossmintApiBaseUrl("sk_production_example"),
    "https://www.crossmint.com/api"
  );
});

test("USDC token locators match official Crossmint staging and production locators", () => {
  assert.equal(
    USDC_TOKEN_LOCATORS.solanaDevnet,
    "solana:4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"
  );
  assert.equal(
    USDC_TOKEN_LOCATORS.solanaMainnet,
    "solana:EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
  );
  assert.equal(
    USDC_TOKEN_LOCATORS.baseSepolia,
    "base-sepolia:0x036CbD53842c5426634e7929541eC2318f3dCF7e"
  );
  assert.equal(
    USDC_TOKEN_LOCATORS.baseMainnet,
    "base:0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913"
  );
});

test("Order backend reports unconfigured status cleanly without simulating orders", async () => {
  const prevKey = process.env.CROSSMINT_SERVER_SIDE_API_KEY;
  delete process.env.CROSSMINT_SERVER_SIDE_API_KEY;

  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const address = server.address();
  const baseUrl = `http://127.0.0.1:${address.port}`;

  try {
    const healthRes = await fetch(`${baseUrl}/health`);
    assert.equal(healthRes.status, 200);
    const health = await healthRes.json();
    assert.equal(health.ok, true);
    assert.equal(health.configured, false);

    const orderRes = await fetch(`${baseUrl}/api/create-order`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        walletAddress: "So11111111111111111111111111111111111111112",
        receiptEmail: "buyer@example.com",
        amount: "10",
        chain: "solanaDevnet",
      }),
    });
    assert.equal(orderRes.status, 500);
    const errBody = await orderRes.json();
    assert.match(errBody.error, /CROSSMINT_SERVER_SIDE_API_KEY/);
  } finally {
    if (prevKey !== undefined) {
      process.env.CROSSMINT_SERVER_SIDE_API_KEY = prevKey;
    }
    await new Promise((resolve) => server.close(resolve));
  }
});
