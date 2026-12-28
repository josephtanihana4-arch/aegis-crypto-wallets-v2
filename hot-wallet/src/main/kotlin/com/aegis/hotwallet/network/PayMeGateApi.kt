package com.aegis.hotwallet.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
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
data class PayMeGatePaymentMethod(
    val key: String,
    val displayName: String,
    val minimumAmount: String,
    val minimumCurrency: String,
    val fees: String = "",
    val status: String = "AVAILABLE"
) {
    val isCrypto: Boolean get() = key.equals("crypto", ignoreCase = true)
}

@Serializable
data class PayMeGateWalletConfig(
    val configured: Boolean = false,
    val payoutWallet: String = "",
    val btcWallet: String = "",
    val solanaWallet: String = "",
    val evmWallet: String = "",
    val configuredNetworks: List<String> = emptyList(),
    val includeCrypto: Boolean = true,
    val orderWalletOverrideEnabled: Boolean = false
)

@Serializable
data class PayMeGateOrderRecord(
    val orderUUID: String,
    val externalId: String = "",
    val amount: String,
    val currency: String,
    val status: String,
    val provisioningStatus: String = "",
    val checkoutUrl: String,
    val directPaymentLink: String = "",
    val paymentMethodsKeys: List<String> = emptyList(),
    val description: String = "",
    val feePercent: String = "",
    val platformFeeAmount: String = "",
    val netAmount: String = "",
    val transactionRef: String = "",
    val customerEmail: String = "",
    val targetAsset: String = "",
    val targetAddress: String = "",
    val createdAt: String = "",
    val expiresAt: String = ""
)

@Serializable
data class PayMeGateProductPage(
    val productUUID: String,
    val name: String,
    val description: String = "",
    val checkoutUrl: String,
    val active: Boolean = true,
    val allowPriceOverride: Boolean = true,
    val amount: String,
    val currency: String,
    val paymentMethodsKeys: List<String> = emptyList(),
    val acceptedNetworks: String = "",
    val createdAt: String = "",
    val updatedAt: String = ""
)

/**
 * Direct Live PayMeGate REST API v1 Client (https://api.paymegate.com).
 * Runs directly in the app's background payment service (zero Cloud SQL, zero external backend,
 * zero simulation, zero user API key input).
 */
class PayMeGateApi(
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

    suspend fun getWalletConfig(apiKey: String, relayUrl: String = ""): PayMeGateWalletConfig = withContext(Dispatchers.IO) {
        val data = executeRequest(apiKey, "GET", "/v1/wallet", null, relayUrl)
        parseWalletConfig(data)
    }

    suspend fun syncBtcAndSolWallets(
        apiKey: String,
        btcAddress: String?,
        solanaAddress: String?,
        relayUrl: String = ""
    ): PayMeGateWalletConfig = withContext(Dispatchers.IO) {
        val existingRaw = executeRequest(apiKey, "GET", "/v1/wallet", null, relayUrl)
        val existingCrypto = existingRaw["cryptoWallets"]?.jsonObject

        val cryptoWalletsJson = buildJsonObject {
            existingCrypto?.forEach { (k, v) ->
                val str = runCatching { v.jsonPrimitive.content }.getOrDefault("")
                if (str.isNotBlank()) put(k, str)
            }
            if (!btcAddress.isNullOrBlank()) put("btc", btcAddress.trim())
            if (!solanaAddress.isNullOrBlank()) put("solana", solanaAddress.trim())
        }

        val body = buildJsonObject {
            put("includeCrypto", true)
            put("cryptoWallets", cryptoWalletsJson)
        }.toString()

        val updated = executeRequest(apiKey, "PUT", "/v1/wallet", body, relayUrl)
        parseWalletConfig(updated)
    }

    suspend fun listPaymentMethods(
        apiKey: String,
        forceFetch: Boolean = false,
        relayUrl: String = ""
    ): List<PayMeGatePaymentMethod> =
        withContext(Dispatchers.IO) {
            val path = if (forceFetch) "/v1/payment-methods?forceFetch=true" else "/v1/payment-methods"
            val data = executeRequest(apiKey, "GET", path, null, relayUrl)
            val arr = data["paymentMethods"]?.jsonArray ?: return@withContext emptyList()
            arr.mapNotNull { el ->
                val obj = el.jsonObject
                val key = obj["key"]?.jsonPrimitive?.content ?: return@mapNotNull null
                PayMeGatePaymentMethod(
                    key = key,
                    displayName = obj["displayName"]?.jsonPrimitive?.content ?: key,
                    minimumAmount = obj["minimumAmount"]?.jsonPrimitive?.content ?: "2.00",
                    minimumCurrency = obj["minimumCurrency"]?.jsonPrimitive?.content ?: "USD",
                    fees = obj["fees"]?.jsonPrimitive?.content ?: "",
                    status = obj["status"]?.jsonPrimitive?.content ?: "AVAILABLE"
                )
            }
        }

    suspend fun listProductPages(apiKey: String, relayUrl: String = ""): List<PayMeGateProductPage> = withContext(Dispatchers.IO) {
        val data = executeRequest(apiKey, "GET", "/v1/products", null, relayUrl)
        val items = data["items"]?.jsonArray ?: return@withContext emptyList()
        items.mapNotNull { el ->
            runCatching { parseProductPage(el.jsonObject) }.getOrNull()
        }
    }

    suspend fun createProductPage(
        apiKey: String,
        name: String,
        description: String?,
        amountDecimal: String,
        currency: String,
        paymentMethodsKeys: List<String>,
        allowPriceOverride: Boolean,
        btcAddress: String?,
        solAddress: String?,
        acceptedNetworksLabel: String,
        relayUrl: String = ""
    ): PayMeGateProductPage = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 120) {
            "Enter a payment page title (1–120 characters)"
        }
        val cleanAmount = normalizeAmount(amountDecimal)
        val cleanCurrency = normalizeCurrency(currency)
        val cleanKeys = normalizeMethodKeys(paymentMethodsKeys)
        val cleanDesc = description?.trim()?.takeIf { it.isNotEmpty() }?.take(512)

        val body = buildJsonObject {
            put("name", cleanName)
            if (cleanDesc != null) {
                put("description", cleanDesc)
            }
            put("active", true)
            put("allowPriceOverride", allowPriceOverride)
            put("orderTemplate", buildJsonObject {
                put("amount", cleanAmount)
                put("currency", cleanCurrency)
                put("paymentMethodsKeys", buildJsonArray {
                    cleanKeys.forEach { add(JsonPrimitive(it)) }
                })
                put("metadata", buildJsonObject {
                    put("source", "AegisHotWallet")
                    put("acceptedNetworks", acceptedNetworksLabel)
                    if (!btcAddress.isNullOrBlank()) put("btcWallet", btcAddress.trim())
                    if (!solAddress.isNullOrBlank()) put("solanaWallet", solAddress.trim())
                })
            })
        }.toString()

        val data = executeRequest(apiKey, "POST", "/v1/products", body, relayUrl)
        parseProductPage(data)
    }

    suspend fun setProductPageActive(
        apiKey: String,
        productUUID: String,
        active: Boolean,
        relayUrl: String = ""
    ): PayMeGateProductPage = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("active", active) }.toString()
        val data = executeRequest(apiKey, "PATCH", "/v1/products/${productUUID.trim()}", body, relayUrl)
        parseProductPage(data)
    }

    suspend fun createOnRampOrder(
        apiKey: String,
        amountDecimal: String,
        currency: String,
        paymentMethodsKeys: List<String>,
        customerEmail: String,
        customerFullName: String?,
        targetAsset: String,
        targetAddress: String,
        description: String? = null,
        relayUrl: String = ""
    ): PayMeGateOrderRecord = withContext(Dispatchers.IO) {
        val cleanAmount = normalizeAmount(amountDecimal)
        val cleanCurrency = normalizeCurrency(currency)
        val cleanEmail = customerEmail.trim().ifBlank { "checkout@aegiswallet.app" }
        require(cleanEmail.contains("@") && cleanEmail.contains(".")) {
            "Enter a valid email address for the checkout receipt"
        }
        val cleanKeys = normalizeMethodKeys(paymentMethodsKeys)

        val extId = "aegis_${targetAsset.lowercase().replace("+", "_")}_${System.currentTimeMillis() / 1000}"
        val body = buildJsonObject {
            put("externalId", extId)
            put("amount", cleanAmount)
            put("currency", cleanCurrency)
            put("paymentMethodsKeys", buildJsonArray {
                cleanKeys.forEach { add(JsonPrimitive(it)) }
            })
            put("customer", buildJsonObject {
                put("email", cleanEmail)
                if (!customerFullName.isNullOrBlank()) {
                    put("fullName", customerFullName.trim())
                }
            })
            put(
                "description",
                description?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "Aegis Wallet $targetAsset Checkout ($cleanAmount $cleanCurrency)"
            )
            put("metadata", buildJsonObject {
                put("source", "AegisHotWallet")
                put("targetAsset", targetAsset)
                put("targetAddress", targetAddress)
            })
        }.toString()

        val data = executeRequest(apiKey, "POST", "/v1/orders", body, relayUrl)
        parseOrder(data, targetAsset, targetAddress)
    }

    suspend fun getOrder(
        apiKey: String,
        orderUUID: String,
        fallbackAsset: String = "",
        fallbackAddress: String = "",
        relayUrl: String = ""
    ): PayMeGateOrderRecord = withContext(Dispatchers.IO) {
        val data = executeRequest(apiKey, "GET", "/v1/orders/${orderUUID.trim()}", null, relayUrl)
        parseOrder(data, fallbackAsset, fallbackAddress)
    }

    suspend fun cancelOrder(
        apiKey: String,
        orderUUID: String,
        reason: String = "Cancelled in Aegis Wallet",
        relayUrl: String = ""
    ): PayMeGateOrderRecord = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("reason", reason) }.toString()
        val data = executeRequest(apiKey, "POST", "/v1/orders/${orderUUID.trim()}/cancel", body, relayUrl)
        val orderObj = (data["order"] as? JsonObject) ?: data
        parseOrder(orderObj, "", "")
    }

    private fun normalizeAmount(raw: String): String {
        val clean = raw.trim()
        require(Regex("^[0-9]{1,18}(\\.[0-9]{1,2})?$").matches(clean) && (clean.toDoubleOrNull() ?: 0.0) > 0.0) {
            "Enter a valid positive decimal amount (e.g. 20.00)"
        }
        return clean
    }

    private fun normalizeCurrency(raw: String): String {
        val clean = raw.trim().uppercase()
        require(Regex("^[A-Z]{3}$").matches(clean)) { "Currency must be a 3-letter ISO code (e.g. USD)" }
        return clean
    }

    private fun normalizeMethodKeys(keys: List<String>): List<String> {
        val cleaned = keys.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        require(cleaned.isNotEmpty()) { "Select at least one payment method" }
        return if ("*" in cleaned) listOf("*") else cleaned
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
            .header("User-Agent", "AegisHotWallet/1.9.0")
        if (useDirectKey) {
            builder.header("X-API-Key", cleanKey)
        }

        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(jsonMediaType))
            "PUT" -> builder.put((jsonBody ?: "{}").toRequestBody(jsonMediaType))
            "PATCH" -> builder.patch((jsonBody ?: "{}").toRequestBody(jsonMediaType))
            else -> throw IllegalArgumentException("Unsupported HTTP method $method")
        }

        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            if (!resp.isSuccessful) {
                val errMsg = root?.get("error")?.jsonObject?.get("message")?.jsonPrimitive?.content
                    ?: root?.get("message")?.jsonPrimitive?.content
                    ?: raw.take(280)
                throw IOException("PayMeGate API HTTP ${resp.code}: $errMsg")
            }
            val data = root?.get("data")?.jsonObject
                ?: throw IOException("Unexpected PayMeGate response: ${raw.take(200)}")
            return data
        }
    }

    private fun parseWalletConfig(data: JsonObject): PayMeGateWalletConfig {
        val cw = data["cryptoWallets"]?.jsonObject
        val networks = data["configuredCryptoNetworks"]?.jsonArray
            ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
            .orEmpty()
        return PayMeGateWalletConfig(
            configured = data["configured"]?.jsonPrimitive?.booleanOrNull ?: false,
            payoutWallet = data["payoutWallet"]?.jsonPrimitive?.content ?: "",
            btcWallet = cw?.get("btc")?.let { runCatching { it.jsonPrimitive.content }.getOrDefault("") } ?: "",
            solanaWallet = cw?.get("solana")?.let { runCatching { it.jsonPrimitive.content }.getOrDefault("") } ?: "",
            evmWallet = cw?.get("evm")?.let { runCatching { it.jsonPrimitive.content }.getOrDefault("") } ?: "",
            configuredNetworks = networks,
            includeCrypto = data["includeCrypto"]?.jsonPrimitive?.booleanOrNull ?: true,
            orderWalletOverrideEnabled = data["orderWalletOverrideEnabled"]?.jsonPrimitive?.booleanOrNull ?: false
        )
    }

    private fun parseProductPage(data: JsonObject): PayMeGateProductPage {
        fun str(obj: JsonObject?, key: String): String {
            val el = obj?.get(key) ?: return ""
            return if (el.toString() == "null") "" else runCatching { el.jsonPrimitive.content }.getOrDefault("")
        }
        val tpl = data["orderTemplate"] as? JsonObject
        val keys = tpl?.get("paymentMethodsKeys")?.jsonArray
            ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
            .orEmpty()
        val meta = tpl?.get("metadata") as? JsonObject
        val networks = str(meta, "acceptedNetworks")
        return PayMeGateProductPage(
            productUUID = str(data, "productUUID"),
            name = str(data, "name"),
            description = str(data, "description"),
            checkoutUrl = str(data, "checkoutUrl"),
            active = data["active"]?.jsonPrimitive?.booleanOrNull ?: true,
            allowPriceOverride = data["allowPriceOverride"]?.jsonPrimitive?.booleanOrNull ?: true,
            amount = str(tpl, "amount"),
            currency = str(tpl, "currency"),
            paymentMethodsKeys = keys,
            acceptedNetworks = networks,
            createdAt = str(data, "createdAt"),
            updatedAt = str(data, "updatedAt")
        )
    }

    private fun parseOrder(data: JsonObject, fallbackAsset: String, fallbackAddress: String): PayMeGateOrderRecord {
        fun str(key: String): String {
            val el = data[key] ?: return ""
            return if (el.toString() == "null") "" else runCatching { el.jsonPrimitive.content }.getOrDefault("")
        }
        val meta = data["metadata"] as? JsonObject
        val metaAsset = meta?.get("targetAsset")?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        val metaAddr = meta?.get("targetAddress")?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        val keys = data["paymentMethodsKeys"]?.jsonArray
            ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
            .orEmpty()
        return PayMeGateOrderRecord(
            orderUUID = str("orderUUID"),
            externalId = str("externalId"),
            amount = str("amount"),
            currency = str("currency"),
            status = str("status"),
            provisioningStatus = str("provisioningStatus"),
            checkoutUrl = str("checkoutUrl"),
            directPaymentLink = str("directPaymentLink"),
            paymentMethodsKeys = keys,
            description = str("description"),
            feePercent = str("feePercent"),
            platformFeeAmount = str("platformFeeAmount"),
            netAmount = str("netAmount"),
            transactionRef = str("transactionRef"),
            customerEmail = str("customerEmail"),
            targetAsset = metaAsset ?: fallbackAsset,
            targetAddress = metaAddr ?: fallbackAddress,
            createdAt = str("createdAt"),
            expiresAt = str("expiresAt")
        )
    }
}
