package com.aegis.wallet.ui.payments

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Real Crossmint Onramp (Google Pay + Apple Pay + Card) + Live Solana Mainnet USDC (SPL) Client.
 * Zero simulation: queries live Solana Mainnet RPC for USDC (`EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v`),
 * calls live Crossmint Orders API (`POST /api/2022-06-09/orders`), and constructs the official
 * Crossmint Embedded Checkout URL with `googlePay: true`, `applePay: true`, and `card: true`.
 */
object CrossmintGoogleApplePayPlugin {

    const val PRODUCTION_API_BASE = "https://www.crossmint.com/api"
    const val STAGING_API_BASE = "https://staging.crossmint.com/api"

    const val SOLANA_USDC_MINT_MAINNET = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    const val SOLANA_MAINNET_USDC = "solana:$SOLANA_USDC_MINT_MAINNET"
    const val SOLANA_DEVNET_USDC = "solana:4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"
    const val BASE_MAINNET_USDC = "base:0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913"
    const val BASE_SEPOLIA_USDC = "base-sepolia:0x036CbD53842c5426634e7929541eC2318f3dCF7e"

    private const val PREFS_NAME = "aegis_crossmint_prefs"
    private const val KEY_CLIENT_API = "crossmint_client_api_key"
    private const val KEY_SERVER_API = "crossmint_server_api_key"

    private val SOLANA_RPC_ENDPOINTS = listOf(
        "https://api.mainnet-beta.solana.com",
        "https://solana-rpc.publicnode.com"
    )

    data class CrossmintOrderResult(
        val orderId: String,
        val clientSecret: String,
        val checkoutUrl: String,
        val environment: String
    )

    data class SolanaUsdcBalance(
        val ownerAddress: String,
        val usdcUiAmount: Double,
        val tokenAccountCount: Int,
        val rpcConnected: Boolean
    )

    fun saveApiKeys(context: Context, clientKey: String, serverKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CLIENT_API, clientKey.trim())
            .putString(KEY_SERVER_API, serverKey.trim())
            .apply()
    }

    fun loadClientApiKey(context: Context, buildDefault: String): String {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CLIENT_API, "")
            .orEmpty()
            .trim()
        return saved.ifEmpty { buildDefault.trim() }
    }

    fun loadServerApiKey(context: Context, buildDefault: String): String {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SERVER_API, "")
            .orEmpty()
            .trim()
        return saved.ifEmpty { buildDefault.trim() }
    }

    fun isProductionKey(apiKey: String): Boolean =
        apiKey.trim().startsWith("sk_production_") || apiKey.trim().startsWith("ck_production_")

    fun apiBaseForKey(apiKey: String): String =
        if (isProductionKey(apiKey)) PRODUCTION_API_BASE else STAGING_API_BASE

    fun webBaseForKey(apiKey: String): String =
        if (isProductionKey(apiKey)) "https://www.crossmint.com" else "https://staging.crossmint.com"

    /**
     * Queries live Solana Mainnet-Beta JSON-RPC (`getTokenAccountsByOwner`) for the user's real
     * SPL USDC (`EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v`) balance.
     */
    suspend fun fetchSolanaUsdcBalance(solanaAddress: String): SolanaUsdcBalance =
        withContext(Dispatchers.IO) {
            val addr = solanaAddress.trim()
            if (addr.isEmpty()) {
                return@withContext SolanaUsdcBalance("", 0.0, 0, false)
            }
            val rpcPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", "getTokenAccountsByOwner")
                put(
                    "params",
                    JSONArray()
                        .put(addr)
                        .put(JSONObject().put("mint", SOLANA_USDC_MINT_MAINNET))
                        .put(JSONObject().put("encoding", "jsonParsed"))
                )
            }.toString()

            for (endpoint in SOLANA_RPC_ENDPOINTS) {
                val res = runCatching {
                    val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 8000
                        readTimeout = 8000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                    }
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(rpcPayload) }
                    val code = conn.responseCode
                    val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                        ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    conn.disconnect()
                    if (code !in 200..299) error("RPC HTTP $code")
                    val root = JSONObject(body)
                    val values = root.optJSONObject("result")?.optJSONArray("value") ?: JSONArray()
                    var totalUsdc = 0.0
                    for (i in 0 until values.length()) {
                        val uiAmt = values.optJSONObject(i)
                            ?.optJSONObject("account")
                            ?.optJSONObject("data")
                            ?.optJSONObject("parsed")
                            ?.optJSONObject("info")
                            ?.optJSONObject("tokenAmount")
                            ?.optDouble("uiAmount", 0.0) ?: 0.0
                        totalUsdc += uiAmt
                    }
                    SolanaUsdcBalance(
                        ownerAddress = addr,
                        usdcUiAmount = totalUsdc,
                        tokenAccountCount = values.length(),
                        rpcConnected = true
                    )
                }.getOrNull()
                if (res != null) return@withContext res
            }
            SolanaUsdcBalance(addr, 0.0, 0, false)
        }

    /**
     * Creates a live Crossmint Onramp order on `www.crossmint.com` (production) or
     * `staging.crossmint.com` (staging) for Solana USDC and returns the Embedded Checkout URL
     * with Google Pay, Apple Pay, and Card enabled.
     */
    suspend fun createOnrampOrder(
        serverApiKey: String,
        clientApiKey: String,
        walletAddress: String,
        receiptEmail: String,
        amountUsd: String,
        tokenLocator: String? = null
    ): Result<CrossmintOrderResult> = withContext(Dispatchers.IO) {
        val sk = serverApiKey.trim()
        val ck = clientApiKey.trim()
        if (sk.isEmpty() || ck.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("Enter your Crossmint Server Key (sk_...) and Client Key (ck_...) above to connect.")
            )
        }
        val cleanAddr = walletAddress.trim()
        if (cleanAddr.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Solana wallet address is required for Solana USDC onramp."))
        }
        val cleanEmail = receiptEmail.trim().ifEmpty { "buyer@aegiswallet.app" }
        val cleanAmount = amountUsd.trim().ifEmpty { "10" }
        val isProd = isProductionKey(sk)
        val locator = tokenLocator?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (isProd) SOLANA_MAINNET_USDC else SOLANA_DEVNET_USDC

        runCatching {
            val endpoint = "${apiBaseForKey(sk)}/2022-06-09/orders"
            val payload = JSONObject().apply {
                put(
                    "lineItems",
                    JSONArray().put(
                        JSONObject().apply {
                            put("tokenLocator", locator)
                            put(
                                "executionParameters",
                                JSONObject().apply {
                                    put("mode", "exact-in")
                                    put("amount", cleanAmount)
                                }
                            )
                        }
                    )
                )
                put(
                    "payment",
                    JSONObject().apply {
                        put("method", "card")
                        put("currency", "usd")
                        put("receiptEmail", cleanEmail)
                    }
                )
                put(
                    "recipient",
                    JSONObject().apply {
                        put("walletAddress", cleanAddr)
                    }
                )
            }

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("x-api-key", sk)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            conn.disconnect()

            if (code !in 200..299) {
                val errMsg = runCatching { JSONObject(body).optString("message", body) }.getOrDefault(body)
                if (code == 403 && errMsg.contains("orders.create", ignoreCase = true)) {
                    throw IllegalStateException(
                        "Crossmint HTTP 403: Your API key is missing the 'orders.create' scope. Enable 'orders.create' & 'orders.read' in Crossmint Console -> Integrate -> API Keys."
                    )
                }
                throw IllegalStateException("Crossmint API HTTP $code: $errMsg")
            }

            val json = JSONObject(body)
            val orderObj = json.optJSONObject("order")
            val orderId = orderObj?.optString("orderId").orEmpty().ifEmpty { json.optString("orderId") }
            val clientSecret = json.optString("clientSecret")
            if (orderId.isEmpty() || clientSecret.isEmpty()) {
                throw IllegalStateException("Crossmint response missing orderId or clientSecret.")
            }

            val checkoutUrl = buildEmbeddedCheckoutUrl(
                clientApiKey = ck,
                orderId = orderId,
                clientSecret = clientSecret,
                receiptEmail = cleanEmail
            )

            CrossmintOrderResult(
                orderId = orderId,
                clientSecret = clientSecret,
                checkoutUrl = checkoutUrl,
                environment = if (isProd) "production" else "staging"
            )
        }
    }

    /**
     * Builds the official Crossmint Embedded Checkout WebView URL with Google Pay, Apple Pay,
     * and Credit/Debit Card enabled.
     */
    fun buildEmbeddedCheckoutUrl(
        clientApiKey: String,
        orderId: String,
        clientSecret: String,
        receiptEmail: String = ""
    ): String {
        val base = webBaseForKey(clientApiKey)
        val paymentJson = JSONObject().apply {
            if (receiptEmail.isNotBlank()) put("receiptEmail", receiptEmail.trim())
            put("crypto", JSONObject().put("enabled", false))
            put(
                "fiat",
                JSONObject().apply {
                    put("enabled", true)
                    put(
                        "allowedMethods",
                        JSONObject().apply {
                            put("card", true)
                            put("applePay", true)
                            put("googlePay", true)
                        }
                    )
                }
            )
            put("defaultMethod", "fiat")
        }
        return "$base/sdk/2024-03-05/embedded-checkout" +
            "?orderId=${URLEncoder.encode(orderId, "UTF-8")}" +
            "&clientSecret=${URLEncoder.encode(clientSecret, "UTF-8")}" +
            "&apiKey=${URLEncoder.encode(clientApiKey.trim(), "UTF-8")}" +
            "&payment=${URLEncoder.encode(paymentJson.toString(), "UTF-8")}"
    }
}
