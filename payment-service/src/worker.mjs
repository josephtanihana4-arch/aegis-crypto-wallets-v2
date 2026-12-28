/**
 * Background Payment Sync Worker.
 * Continuously syncs live PayMeGate payment methods, payout wallet config, hosted pages,
 * and active On-Ramp / Off-Ramp order statuses into the SQL database in the background.
 */
export class BackgroundPaymentWorker {
  constructor({ db, paymegate, intervalMs = Number(process.env.SYNC_INTERVAL_MS || 30000) }) {
    this.db = db;
    this.paymegate = paymegate;
    this.intervalMs = Math.max(intervalMs, 10000);
    this.timer = null;
    this.running = false;
    this.lastRun = null;
  }

  start() {
    if (this.timer) return;
    // Run immediately on startup, then every intervalMs in the background
    this.runOnce().catch((err) => {
      console.error("[worker] Initial background sync failed:", err.message);
    });
    this.timer = setInterval(() => {
      this.runOnce().catch((err) => {
        console.error("[worker] Periodic background sync failed:", err.message);
      });
    }, this.intervalMs);
    this.timer.unref?.();
  }

  stop() {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }

  async runOnce() {
    if (this.running) return this.lastRun;
    this.running = true;
    const startedAt = new Date().toISOString();
    let healthOk = false;
    let methodsSynced = 0;
    let pagesSynced = 0;
    let ordersRefreshed = 0;
    let errorMessage = "";

    try {
      healthOk = await this.paymegate.checkHealth();
      if (this.paymegate.isConfigured) {
        const methods = await this.paymegate.listPaymentMethods(false);
        if (methods.length > 0) {
          methodsSynced = await this.db.upsertPaymentMethods(methods);
        }

        const wallet = await this.paymegate.getWallet().catch(() => null);
        if (wallet) {
          await this.db.saveWalletConfig(wallet);
        }

        const pages = await this.paymegate.listProducts().catch(() => []);
        if (pages.length > 0) {
          pagesSynced = await this.db.upsertHostedPages(pages);
        }

        const pendingOrders = await this.db.listPendingOrders(25);
        for (const order of pendingOrders) {
          try {
            const liveOrder = await this.paymegate.getOrder(order.orderUUID);
            await this.db.upsertOrder(liveOrder, {
              flowType: order.flowType,
              eventType: "BACKGROUND_POLL",
            });
            ordersRefreshed += 1;
          } catch (orderErr) {
            console.warn(`[worker] Order ${order.orderUUID} poll skipped: ${orderErr.message}`);
          }
        }
      } else {
        errorMessage = "PAYMEGATE_API_KEY not set in server environment";
      }
    } catch (err) {
      errorMessage = err.message || String(err);
    } finally {
      const finishedAt = new Date().toISOString();
      this.lastRun = {
        startedAt,
        finishedAt,
        healthOk,
        methodsSynced,
        pagesSynced,
        ordersRefreshed,
        errorMessage,
      };
      try {
        await this.db.recordSyncRun(this.lastRun);
      } catch (dbErr) {
        console.error("[worker] Failed to record sync run in SQL:", dbErr.message);
      }
      this.running = false;
    }

    return this.lastRun;
  }
}
