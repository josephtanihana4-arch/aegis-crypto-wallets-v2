/**
 * Real Live PayMeGate v1 API Client (https://api.paymegate.com).
 * Zero simulation: every request executes against the live PayMeGate production API
 * using the server-side PAYMEGATE_API_KEY environment variable.
 */
export class PayMeGateLiveClient {
  constructor({ apiKey = process.env.PAYMEGATE_API_KEY || "", baseUrl = process.env.PAYMEGATE_BASE_URL || "https://api.paymegate.com" } = {}) {
    this.apiKey = apiKey.trim();
    this.baseUrl = baseUrl.replace(/\/+$/, "");
  }

  get isConfigured() {
    return this.apiKey.length > 0;
  }

  assertConfigured() {
    if (!this.isConfigured) {
      throw new Error("Server PAYMEGATE_API_KEY environment variable is not configured.");
    }
  }

  async checkHealth() {
    const resp = await fetch(`${this.baseUrl}/v1/health`, {
      method: "GET",
      headers: { Accept: "application/json" },
      signal: AbortSignal.timeout(12000),
    });
    const text = await resp.text();
    return resp.ok && text.includes('"ok"');
  }

  async request(method, apiPath, bodyObj = null) {
    this.assertConfigured();
    const headers = {
      Accept: "application/json",
      "X-API-Key": this.apiKey,
    };
    const init = {
      method,
      headers,
      signal: AbortSignal.timeout(25000),
    };
    if (bodyObj !== null && bodyObj !== undefined) {
      headers["Content-Type"] = "application/json";
      init.body = JSON.stringify(bodyObj);
    }

    const resp = await fetch(`${this.baseUrl}${apiPath}`, init);
    const rawText = await resp.text();
    let parsed = {};
    try {
      parsed = rawText ? JSON.parse(rawText) : {};
    } catch {
      parsed = { raw: rawText };
    }

    if (!resp.ok) {
      const msg = parsed?.error?.message || parsed?.message || rawText.slice(0, 240) || `HTTP ${resp.status}`;
      const err = new Error(`PayMeGate API error (${resp.status}): ${msg}`);
      err.statusCode = resp.status;
      err.payload = parsed;
      throw err;
    }

    return parsed?.data ?? parsed;
  }

  async listPaymentMethods(forceFetch = false) {
    const p = forceFetch ? "/v1/payment-methods?forceFetch=true" : "/v1/payment-methods";
    const data = await this.request("GET", p);
    return Array.isArray(data?.paymentMethods) ? data.paymentMethods : [];
  }

  async getWallet() {
    return this.request("GET", "/v1/wallet");
  }

  async updateWallet(payload) {
    return this.request("PUT", "/v1/wallet", payload);
  }

  async createOrder(payload) {
    return this.request("POST", "/v1/orders", payload);
  }

  async getOrder(orderUUID) {
    return this.request("GET", `/v1/orders/${encodeURIComponent(orderUUID)}`);
  }

  async cancelOrder(orderUUID) {
    return this.request("POST", `/v1/orders/${encodeURIComponent(orderUUID)}/cancel`, {});
  }

  async listProducts() {
    const data = await this.request("GET", "/v1/products");
    return Array.isArray(data?.items) ? data.items : [];
  }

  async createProduct(payload) {
    return this.request("POST", "/v1/products", payload);
  }

  async patchProduct(productUUID, payload) {
    return this.request("PATCH", `/v1/products/${encodeURIComponent(productUUID)}`, payload);
  }
}
