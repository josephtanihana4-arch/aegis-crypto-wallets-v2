import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { PaymentSqlDb } from "../src/db.mjs";

test("PaymentSqlDb SQLite CRUD for methods, On-Ramp/Off-Ramp orders, pages, and sync runs", async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "aegis-sql-test-"));
  const origDbUrl = process.env.DATABASE_URL;
  const origSqlite = process.env.SQLITE_PATH;
  delete process.env.DATABASE_URL;
  process.env.SQLITE_PATH = path.join(tmpDir, "test.db");

  const db = await new PaymentSqlDb().init();
  try {
    assert.equal(db.engine, "sqlite");

    await db.upsertPaymentMethods([
      { key: "crypto", displayName: "Crypto", minimumAmount: "2.00", minimumCurrency: "USD", fees: "1%", status: "AVAILABLE" },
      { key: "stripe", displayName: "Stripe", minimumAmount: "5.00", minimumCurrency: "USD", fees: "2.9%", status: "AVAILABLE" },
    ]);
    const methods = await db.listPaymentMethods();
    assert.equal(methods.length, 2);
    assert.equal(methods[0].key, "crypto");

    await db.upsertOrder(
      {
        orderUUID: "ord-onramp-1",
        amount: "50.00",
        currency: "USD",
        status: "PENDING",
        checkoutUrl: "https://www.paymegate.com/checkout/ord-onramp-1",
        paymentMethodsKeys: ["stripe"],
        description: "Aegis BTC Buy",
      },
      { flowType: "ONRAMP", targetAsset: "BTC", targetAddress: "bc1qtest" }
    );
    await db.upsertOrder(
      {
        orderUUID: "ord-offramp-1",
        amount: "100.00",
        currency: "USD",
        status: "CREATED",
        checkoutUrl: "https://www.paymegate.com/checkout/ord-offramp-1",
        paymentMethodsKeys: ["crypto"],
        description: "Aegis SOL PayMeGate Sell / Checkout",
      },
      { flowType: "OFFRAMP", targetAsset: "SOL", targetAddress: "SolTestAddr" }
    );

    const onRampOrders = await db.listOrders("ONRAMP");
    const offRampOrders = await db.listOrders("OFFRAMP");
    assert.equal(onRampOrders.length, 1);
    assert.equal(offRampOrders.length, 1);
    assert.equal(onRampOrders[0].flowType, "ONRAMP");
    assert.equal(offRampOrders[0].flowType, "OFFRAMP");

    await db.recordSyncRun({
      startedAt: new Date().toISOString(),
      finishedAt: new Date().toISOString(),
      healthOk: true,
      methodsSynced: 2,
      pagesSynced: 0,
      ordersRefreshed: 2,
      errorMessage: "",
    });
    const stats = await db.getStats();
    assert.equal(stats.paymentMethodsCount, 2);
    assert.equal(stats.onRampOrdersCount, 1);
    assert.equal(stats.offRampOrdersCount, 1);
    assert.equal(stats.lastBackgroundSync.healthOk, true);
  } finally {
    await db.close();
    fs.rmSync(tmpDir, { recursive: true, force: true });
    if (origDbUrl !== undefined) process.env.DATABASE_URL = origDbUrl;
    if (origSqlite !== undefined) process.env.SQLITE_PATH = origSqlite;
    else delete process.env.SQLITE_PATH;
  }
});
