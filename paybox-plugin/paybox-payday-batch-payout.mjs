#!/usr/bin/env node
/**
 * Aegis PayBox Payday & Batch Payout Runner (Zero Simulation)
 * Connects directly to MoonPay PayBox MCP endpoint (`https://api.paybox.sh/mcp`)
 * using your personal `pbx_live_*` bearer key (`PAYBOX_API_KEY`).
 *
 * Commands:
 *   node paybox-payday-batch-payout.mjs portfolio
 *   node paybox-payday-batch-payout.mjs payday <credentialId> <chain> <toAddress> <token> <amount>
 *   node paybox-payday-batch-payout.mjs batch <payouts.json>
 */

import fs from "node:fs";
import path from "node:path";

const PAYBOX_MCP_URL = "https://api.paybox.sh/mcp";
const API_KEY = (process.env.PAYBOX_API_KEY || "").trim();

function requireApiKey() {
  if (!API_KEY) {
    console.error(
      "ERROR: PAYBOX_API_KEY is not set. Generate a pbx_live_* key at https://app.paybox.sh -> Clients and set PAYBOX_API_KEY."
    );
    process.exit(1);
  }
}

async function callPayBoxMcp(toolName, args = {}) {
  requireApiKey();
  const payload = {
    jsonrpc: "2.0",
    id: Date.now(),
    method: "tools/call",
    params: {
      name: toolName,
      arguments: args,
    },
  };

  const res = await fetch(PAYBOX_MCP_URL, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Accept: "application/json, text/event-stream",
      Authorization: `Bearer ${API_KEY}`,
    },
    body: JSON.stringify(payload),
  });

  const text = await res.text();
  if (!res.ok) {
    throw new Error(`PayBox MCP HTTP ${res.status}: ${text.slice(0, 300)}`);
  }

  try {
    return JSON.parse(text);
  } catch {
    return { raw: text };
  }
}

function validateRecipient(item, index) {
  if (!item || typeof item !== "object") {
    throw new Error(`Payout #${index + 1}: invalid object`);
  }
  const { credentialId, chain, to, token, amount } = item;
  if (!credentialId || !chain || !to || !token) {
    throw new Error(
      `Payout #${index + 1}: missing required fields (credentialId, chain, to, token, amount)`
    );
  }
  const num = Number(amount);
  if (!Number.isFinite(num) || num <= 0) {
    throw new Error(`Payout #${index + 1}: amount must be > 0 (got ${amount})`);
  }
  return {
    credential_id: String(credentialId),
    chain: String(chain),
    to: String(to).trim(),
    token: String(token).trim(),
    amount: String(amount).trim(),
  };
}

async function runPortfolio() {
  const creds = await callPayBoxMcp("list_credentials", {});
  const portfolio = await callPayBoxMcp("get_portfolio", {});
  console.log(JSON.stringify({ credentials: creds, portfolio }, null, 2));
}

async function runPayday(credentialId, chain, to, token, amount) {
  const params = validateRecipient({ credentialId, chain, to, token, amount }, 0);
  const result = await callPayBoxMcp("request_transfer", params);
  console.log(JSON.stringify({ mode: "payday", request: params, result }, null, 2));
}

async function runBatch(filePath) {
  const abs = path.resolve(filePath);
  const raw = JSON.parse(fs.readFileSync(abs, "utf8"));
  if (!Array.isArray(raw) || raw.length === 0) {
    throw new Error("Batch file must be a non-empty JSON array of payout objects.");
  }
  const validated = raw.map((item, i) => validateRecipient(item, i));
  const results = [];
  for (let i = 0; i < validated.length; i++) {
    const req = validated[i];
    try {
      const res = await callPayBoxMcp("request_transfer", req);
      results.push({ index: i + 1, status: "submitted", request: req, result: res });
    } catch (err) {
      results.push({ index: i + 1, status: "failed", request: req, error: err.message });
    }
  }
  console.log(JSON.stringify({ mode: "batch_payout", count: results.length, results }, null, 2));
}

const [, , cmd, ...args] = process.argv;

(async () => {
  try {
    if (cmd === "portfolio") {
      await runPortfolio();
    } else if (cmd === "payday" && args.length >= 5) {
      await runPayday(args[0], args[1], args[2], args[3], args[4]);
    } else if (cmd === "batch" && args.length >= 1) {
      await runBatch(args[0]);
    } else {
      console.log("Aegis PayBox Payday & Batch Payout CLI (https://api.paybox.sh/mcp)");
      console.log("Usage:");
      console.log("  PAYBOX_API_KEY=pbx_live_... node paybox-payday-batch-payout.mjs portfolio");
      console.log("  PAYBOX_API_KEY=pbx_live_... node paybox-payday-batch-payout.mjs payday <credentialId> <chain> <toAddress> <token> <amount>");
      console.log("  PAYBOX_API_KEY=pbx_live_... node paybox-payday-batch-payout.mjs batch <payouts.json>");
    }
  } catch (err) {
    console.error("PayBox Error:", err.message);
    process.exit(1);
  }
})();
