package com.aegis.coldwallet.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class ColdPayMeGateMethod(
    val key: String,
    val displayName: String,
    val minimumAmount: String = "2.00",
    val minimumCurrency: String = "USD",
    val fees: String = "",
    val status: String = "AVAILABLE"
)

@Serializable
data class ColdPayMeGateOrder(
    val orderUUID: String,
    val amount: String,
    val currency: String,
    val status: String,
    val checkoutUrl: String,
    val directPaymentLink: String = "",
    val paymentMethodsKeys: List<String> = emptyList(),
    val description: String = ""
)

/**
 * Direct Live PayMeGate v1 API client for Aegis Cold Vault's in-app On-Ramp & Off-Ramp WebView.
 * Runs in the background using the build-time PayMeGate key (zero simulation, zero user API key entry).
 */
class ColdPayMeGateApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    private val baseUrl = "https://api.paymegate.com"
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun checkHealth(relayUrl: String = ""): Boolean = withContext(Dispatchers.IO) {
        val targetBase = normalizeRelayOrDirectBase(relayUrl)
        val req = Request.Builder()
            .url("$targetBase/v1/health")
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            resp.isSuccessful && (resp.body?.string()?.contains("\"ok\"") == true)
        }
    }

    suspend fun listPaymentMethods(
        apiKey: String,
        forceFetch: Boolean = false,
        relayUrl: String = ""
    ): List<ColdPayMeGateMethod> =
        withContext(Dispatchers.IO) {
            val path = if (forceFetch) "/v1/payment-methods?forceFetch=true" else "/v1/payment-methods"
            val data = executeRequest(apiKey, "GET", path, null, relayUrl)
            val arr = data["paymentMethods"]?.jsonArray ?: return@withContext emptyList()
            arr.mapNotNull { el ->
                val obj = el.jsonObject
                val key = obj["key"]?.jsonPrimitive?.content ?: return@mapNotNull null
                ColdPayMeGateMethod(
                    key = key,
                    displayName = obj["displayName"]?.jsonPrimitive?.content ?: key,
                    minimumAmount = obj["minimumAmount"]?.jsonPrimitive?.content ?: "2.00",
                    minimumCurrency = obj["minimumCurrency"]?.jsonPrimitive?.content ?: "USD",
                    fees = obj["fees"]?.jsonPrimitive?.content ?: "",
                    status = obj["status"]?.jsonPrimitive?.content ?: "AVAILABLE"
                )
            }
        }

    suspend fun syncBtcAndSolWallets(
        apiKey: String,
        btcAddress: String?,
        solAddress: String?,
        relayUrl: String = ""
    ) =
        withContext(Dispatchers.IO) {
            val existingRaw = executeRequest(apiKey, "GET", "/v1/wallet", null, relayUrl)
            val existingCrypto = existingRaw["cryptoWallets"]?.jsonObject
            val cryptoWalletsJson = buildJsonObject {
                existingCrypto?.forEach { (k, v) ->
                    val str = runCatching { v.jsonPrimitive.content }.getOrDefault("")
                    if (str.isNotBlank()) put(k, str)
                }
                if (!btcAddress.isNullOrBlank()) put("btc", btcAddress.trim())
                if (!solAddress.isNullOrBlank()) put("solana", solAddress.trim())
            }
            val body = buildJsonObject {
                put("includeCrypto", true)
                put("cryptoWallets", cryptoWalletsJson)
            }.toString()
            executeRequest(apiKey, "PUT", "/v1/wallet", body, relayUrl)
        }

    suspend fun createOrder(
        apiKey: String,
        amountDecimal: String,
        currency: String,
        paymentMethodsKeys: List<String>,
        customerEmail: String,
        targetAsset: String,
        targetAddress: String,
        description: String,
        relayUrl: String = ""
    ): ColdPayMeGateOrder = withContext(Dispatchers.IO) {
        val cleanAmount = amountDecimal.trim()
        require(Regex("^[0-9]{1,18}(\\.[0-9]{1,2})?$").matches(cleanAmount) && (cleanAmount.toDoubleOrNull() ?: 0.0) > 0.0) {
            "Enter a valid positive decimal amount (e.g. 50.00)"
        }
        val cleanCurrency = currency.trim().uppercase().ifBlank { "USD" }
        val cleanEmail = customerEmail.trim().ifBlank { "checkout@aegiswallet.app" }
        val cleanKeys = paymentMethodsKeys.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
            .let { if (it.isEmpty() || "*" in it) listOf("*") else it }

        val extId = "aegis_cold_${targetAsset.lowercase()}_${System.currentTimeMillis() / 1000}"
        val body = buildJsonObject {
            put("externalId", extId)
            put("amount", cleanAmount)
            put("currency", cleanCurrency)
            put("paymentMethodsKeys", buildJsonArray { cleanKeys.forEach { add(JsonPrimitive(it)) } })
            put("customer", buildJsonObject { put("email", cleanEmail) })
            put("description", description)
            put("metadata", buildJsonObject {
                put("source", "AegisColdVault")
                put("targetAsset", targetAsset)
                put("targetAddress", targetAddress)
            })
        }.toString()

        val data = executeRequest(apiKey, "POST", "/v1/orders", body, relayUrl)
        parseOrder(data)
    }

    suspend fun getOrder(apiKey: String, orderUUID: String, relayUrl: String = ""): ColdPayMeGateOrder = withContext(Dispatchers.IO) {
        val data = executeRequest(apiKey, "GET", "/v1/orders/${orderUUID.trim()}", null, relayUrl)
        parseOrder(data)
    }

    suspend fun cancelOrder(
        apiKey: String,
        orderUUID: String,
        reason: String = "Cancelled in Aegis Cold Vault",
        relayUrl: String = ""
    ): ColdPayMeGateOrder = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("reason", reason) }.toString()
        val data = executeRequest(apiKey, "POST", "/v1/orders/${orderUUID.trim()}/cancel", body, relayUrl)
        val orderObj = (data["order"] as? JsonObject) ?: data
        parseOrder(orderObj)
    }

    private fun parseOrder(data: JsonObject): ColdPayMeGateOrder {
        fun str(key: String): String {
            val el = data[key] ?: return ""
            return if (el.toString() == "null") "" else runCatching { el.jsonPrimitive.content }.getOrDefault("")
        }
        val keys = data["paymentMethodsKeys"]?.jsonArray
            ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
            .orEmpty()
        return ColdPayMeGateOrder(
            orderUUID = str("orderUUID"),
            amount = str("amount"),
            currency = str("currency"),
            status = str("status"),
            checkoutUrl = str("checkoutUrl"),
            directPaymentLink = str("directPaymentLink"),
            paymentMethodsKeys = keys,
            description = str("description")
        )
    }

    private fun normalizeRelayOrDirectBase(relayUrl: String): String {
        val cleanRelay = relayUrl.trim().trimEnd('/')
        if (cleanRelay.isEmpty()) return baseUrl
        require(
            cleanRelay.startsWith("https://") ||
                cleanRelay.startsWith("http://127.0.0.1") ||
                cleanRelay.startsWith("http://localhost")
        ) {
            "PayMeGate Relay URL must start with https://"
        }
        return cleanRelay
    }

    private fun executeRequest(
        apiKey: String,
        method: String,
        path: String,
        jsonBody: String?,
        relayUrl: String = ""
    ): JsonObject {
        val cleanKey = apiKey.trim()
        val cleanRelay = relayUrl.trim().trimEnd('/')
        val useDirectKey = cleanKey.isNotEmpty()
        val targetBase = if (useDirectKey) {
            baseUrl
        } else {
            require(cleanRelay.isNotEmpty()) {
                "PayMeGate API key or Relay URL is not configured in this build."
            }
            normalizeRelayOrDirectBase(cleanRelay)
        }

        val builder = Request.Builder()
            .url("$targetBase$path")
            .header("Accept", "application/json")
            .header("User-Agent", "AegisColdVault/1.9.0")
        if (useDirectKey) {
            builder.header("X-API-Key", cleanKey)
        }

        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(jsonMediaType))
            "PUT" -> builder.put((jsonBody ?: "{}").toRequestBody(jsonMediaType))
            else -> throw IllegalArgumentException("Unsupported HTTP method $method")
        }

        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            if (!resp.isSuccessful) {
                val errMsg = root?.get("error")?.jsonObject?.get("message")?.jsonPrimitive?.content
                    ?: root?.get("message")?.jsonPrimitive?.content
                    ?: raw.take(260)
                throw IOException("PayMeGate API HTTP ${resp.code}: $errMsg")
            }
            return root?.get("data")?.jsonObject
                ?: throw IOException("Unexpected PayMeGate response: ${raw.take(200)}")
        }
    }
}
