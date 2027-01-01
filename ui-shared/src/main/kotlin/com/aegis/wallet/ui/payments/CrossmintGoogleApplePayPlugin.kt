package com.aegis.wallet.ui.payments

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Real Crossmint Onramp (Google Pay + Apple Pay + Card) Client for Android Hot Wallet & Cold Vault.
 * Zero simulation: calls live Crossmint Orders API (`POST /api/2022-06-09/orders`) and constructs
 * the official Crossmint Embedded Checkout URL with `googlePay: true`, `applePay: true`, `card: true`.
 */
object CrossmintGoogleApplePayPlugin {

    const val PRODUCTION_API_BASE = "https://www.crossmint.com/api"
    const val STAGING_API_BASE = "https://staging.crossmint.com/api"

    const val SOLANA_MAINNET_USDC = "solana:EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    const val SOLANA_DEVNET_USDC = "solana:4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"
    const val BASE_MAINNET_USDC = "base:0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913"
    const val BASE_SEPOLIA_USDC = "base-sepolia:0x036CbD53842c5426634e7929541eC2318f3dCF7e"

    data class CrossmintOrderResult(
        val orderId: String,
        val clientSecret: String,
        val checkoutUrl: String,
        val environment: String
    )

    fun isProductionKey(apiKey: String): Boolean =
        apiKey.trim().startsWith("sk_production_") || apiKey.trim().startsWith("ck_production_")

    fun apiBaseForKey(apiKey: String): String =
        if (isProductionKey(apiKey)) PRODUCTION_API_BASE else STAGING_API_BASE

    fun webBaseForKey(apiKey: String): String =
        if (isProductionKey(apiKey)) "https://www.crossmint.com" else "https://staging.crossmint.com"

    /**
     * Creates a live Crossmint Onramp order on `www.crossmint.com` (production) or
     * `staging.crossmint.com` (staging) and returns the Embedded Checkout URL with
     * Google Pay, Apple Pay, and Card enabled.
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
                IllegalStateException("Crossmint API keys are not configured in this build.")
            )
        }
        val cleanAddr = walletAddress.trim()
        if (cleanAddr.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Recipient wallet address is required."))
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
