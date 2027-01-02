#!/usr/bin/env node
/**
 * Aegis Solana Gas-Fee Monitor & Non-Staking SOL Rent Reclaimer (Zero Simulation)
 * Adapted from open-source Solana rent-reclaim patterns (zero staking, zero middleman fee):
 *  - `scan <solanaPublicKey>`: Queries live Solana Mainnet-Beta RPC for:
 *      1. Live SOL balance (`getBalance`)
 *      2. Live network priority gas fees (`getRecentPrioritizationFees`)
 *      3. All empty (0-balance) SPL token accounts & exact reclaimable SOL rent
 *  - `reclaim <keypairJsonPath>`: Builds, signs, and broadcasts real `CloseAccount`
 *      transactions (`@solana/spl-token`) to reclaim 100% of locked SOL rent directly
 *      into your personal Solana wallet (zero staking, zero protocol fee).
 */

import fs from "node:fs";
import path from "node:path";
import {
  Connection,
  Keypair,
  LAMPORTS_PER_SOL,
  PublicKey,
  Transaction,
  sendAndConfirmTransaction,
} from "@solana/web3.js";
import {
  TOKEN_PROGRAM_ID,
  createCloseAccountInstruction,
} from "@solana/spl-token";

const RPC_URL =
  process.env.SOLANA_RPC_URL || "https://api.mainnet-beta.solana.com";

async function scanWallet(ownerPubkeyStr) {
  const owner = new PublicKey(ownerPubkeyStr.trim());
  const conn = new Connection(RPC_URL, "confirmed");

  const [balanceLamports, recentFees, tokenAccounts] = await Promise.all([
    conn.getBalance(owner),
    conn.getRecentPrioritizationFees(),
    conn.getParsedTokenAccountsByOwner(owner, { programId: TOKEN_PROGRAM_ID }),
  ]);

  const nonZeroFees = recentFees
    .map((f) => f.prioritizationFee)
    .filter((v) => v > 0)
    .sort((a, b) => a - b);

  const medianFeeMicroLamports = nonZeroFees.length
    ? nonZeroFees[Math.floor(nonZeroFees.length / 2)]
    : 0;
  const maxFeeMicroLamports = nonZeroFees.length
    ? nonZeroFees[nonZeroFees.length - 1]
    : 0;

  const emptyAccounts = [];
  let reclaimableLamports = 0;

  for (const { pubkey, account } of tokenAccounts.value) {
    const info = account.data?.parsed?.info;
    const rawAmount = info?.tokenAmount?.amount;
    if (rawAmount === "0") {
      reclaimableLamports += account.lamports;
      emptyAccounts.push({
        tokenAccount: pubkey.toBase58(),
        mint: info?.mint || "unknown",
        reclaimableSol: +(account.lamports / LAMPORTS_PER_SOL).toFixed(8),
      });
    }
  }

  return {
    rpc: RPC_URL,
    owner: owner.toBase58(),
    balanceSol: +(balanceLamports / LAMPORTS_PER_SOL).toFixed(8),
    networkGasFees: {
      baseSignatureFeeLamports: 5000,
      medianPriorityFeeMicroLamports: medianFeeMicroLamports,
      maxPriorityFeeMicroLamports: maxFeeMicroLamports,
      samples: recentFees.length,
    },
    totalTokenAccounts: tokenAccounts.value.length,
    emptyReclaimableAccounts: emptyAccounts.length,
    totalReclaimableSol: +(reclaimableLamports / LAMPORTS_PER_SOL).toFixed(8),
    emptyAccounts,
  };
}

async function reclaimRent(keypairPath) {
  const abs = path.resolve(keypairPath);
  const secret = Uint8Array.from(JSON.parse(fs.readFileSync(abs, "utf8")));
  const payer = Keypair.fromSecretKey(secret);
  const conn = new Connection(RPC_URL, "confirmed");

  const scan = await scanWallet(payer.publicKey.toBase58());
  if (scan.emptyAccounts.length === 0) {
    console.log(
      JSON.stringify(
        {
          owner: payer.publicKey.toBase58(),
          status: "no_empty_accounts",
          reclaimedSol: 0,
        },
        null,
        2
      )
    );
    return;
  }

  // Batch up to 12 CloseAccount instructions per transaction
  const BATCH_SIZE = 12;
  const signatures = [];
  for (let i = 0; i < scan.emptyAccounts.length; i += BATCH_SIZE) {
    const chunk = scan.emptyAccounts.slice(i, i + BATCH_SIZE);
    const tx = new Transaction();
    for (const acc of chunk) {
      tx.add(
        createCloseAccountInstruction(
          new PublicKey(acc.tokenAccount),
          payer.publicKey,
          payer.publicKey,
          [],
          TOKEN_PROGRAM_ID
        )
      );
    }
    const sig = await sendAndConfirmTransaction(conn, tx, [payer]);
    signatures.push({ closedCount: chunk.length, signature: sig });
  }

  console.log(
    JSON.stringify(
      {
        owner: payer.publicKey.toBase58(),
        status: "reclaimed",
        closedAccounts: scan.emptyAccounts.length,
        reclaimedSol: scan.totalReclaimableSol,
        transactions: signatures,
      },
      null,
      2
    )
  );
}

const [, , cmd, arg] = process.argv;

(async () => {
  try {
    if (cmd === "scan" && arg) {
      const report = await scanWallet(arg);
      console.log(JSON.stringify(report, null, 2));
    } else if (cmd === "reclaim" && arg) {
      await reclaimRent(arg);
    } else {
      console.log(
        "Aegis Solana Gas-Fee Monitor & Non-Staking Rent Reclaimer (Mainnet-Beta)"
      );
      console.log("Usage:");
      console.log("  node solana-earn-gas-fee.mjs scan <solanaWalletAddress>");
      console.log("  node solana-earn-gas-fee.mjs reclaim <keypair.json>");
    }
  } catch (err) {
    console.error("Solana Error:", err.message);
    process.exit(1);
  }
})();
