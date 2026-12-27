package com.aegis.hotwallet.network

import com.aegis.wallet.core.solana.SolanaKeypair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SolanaSignatureRecord(
    val signature: String,
    val slot: Long,
    val blockTime: Long?,
    val succeeded: Boolean,
    val confirmationStatus: String
)

data class SolanaBlockhashResult(
    val blockhash: String,
    val lastValidBlockHeight: Long
)

data class SolanaPortfolioSnapshot(
    val lamports: Long,
    val recentSignatures: List<SolanaSignatureRecord>,
    val rpcEndpointUsed: String
)

/**
 * Live Solana Mainnet-Beta JSON-RPC 2.0 client with multi-endpoint failover and custom RPC override.
 */
class SolanaMainnetRpc(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val defaultEndpoints = listOf(
        "https://api.mainnet-beta.solana.com",
        "https://solana-rpc.publicnode.com"
    )

    private fun endpoints(customRpcUrl: String?): List<String> {
        val custom = customRpcUrl?.trim()?.takeIf { it.startsWith("https://") }
        return if (custom != null) listOf(custom) + defaultEndpoints else defaultEndpoints
    }

    suspend fun fetchPortfolio(address: String, customRpcUrl: String? = null): SolanaPortfolioSnapshot =
        withContext(Dispatchers.IO) {
            val (balResult, endpointUsed) = rpcCall(
                method = "getBalance",
                params = buildJsonArray {
                    add(JsonPrimitive(address))
                    add(buildJsonObject { put("commitment", "confirmed") })
                },
                customRpcUrl = customRpcUrl
            )
            val lamports = balResult.jsonObject["value"]?.jsonPrimitive?.longOrNull ?: 0L

            val sigs = runCatching {
                val (sigResult, _) = rpcCall(
                    method = "getSignaturesForAddress",
                    params = buildJsonArray {
                        add(JsonPrimitive(address))
                        add(buildJsonObject { put("limit", 15) })
                    },
                    customRpcUrl = customRpcUrl
                )
                sigResult.jsonArray.mapNotNull { el ->
                    val obj = el.jsonObject
                    val sig = obj["signature"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val slot = obj["slot"]?.jsonPrimitive?.longOrNull ?: 0L
                    val blockTime = obj["blockTime"]?.jsonPrimitive?.longOrNull
                    val err = obj["err"]
                    val succeeded = err == null || err.toString() == "null"
                    val status = obj["confirmationStatus"]?.jsonPrimitive?.content ?: "confirmed"
                    SolanaSignatureRecord(sig, slot, blockTime, succeeded, status)
                }
            }.getOrDefault(emptyList())

            SolanaPortfolioSnapshot(
                lamports = lamports,
                recentSignatures = sigs,
                rpcEndpointUsed = endpointUsed
            )
        }

    suspend fun getBalance(address: String, customRpcUrl: String? = null): Long = withContext(Dispatchers.IO) {
        val (result, _) = rpcCall(
            method = "getBalance",
            params = buildJsonArray {
                add(JsonPrimitive(address))
                add(buildJsonObject { put("commitment", "confirmed") })
            },
            customRpcUrl = customRpcUrl
        )
        result.jsonObject["value"]?.jsonPrimitive?.longOrNull ?: 0L
    }

    suspend fun getLatestBlockhash(customRpcUrl: String? = null): SolanaBlockhashResult = withContext(Dispatchers.IO) {
        val (result, _) = rpcCall(
            method = "getLatestBlockhash",
            params = buildJsonArray {
                add(buildJsonObject { put("commitment", "finalized") })
            },
            customRpcUrl = customRpcUrl
        )
        val value = result.jsonObject["value"]?.jsonObject
            ?: throw IOException("Missing blockhash value in Solana RPC response")
        val blockhash = value["blockhash"]?.jsonPrimitive?.content
            ?: throw IOException("Missing blockhash field")
        val height = value["lastValidBlockHeight"]?.jsonPrimitive?.longOrNull ?: 0L
        SolanaBlockhashResult(blockhash, height)
    }

    suspend fun getFeeForMessage(messageBase64: String, customRpcUrl: String? = null): Long = withContext(Dispatchers.IO) {
        runCatching {
            val (result, _) = rpcCall(
                method = "getFeeForMessage",
                params = buildJsonArray {
                    add(JsonPrimitive(messageBase64))
                    add(buildJsonObject { put("commitment", "confirmed") })
                },
                customRpcUrl = customRpcUrl
            )
            result.jsonObject["value"]?.jsonPrimitive?.longOrNull ?: SolanaKeypair.BASE_NETWORK_FEE_LAMPORTS
        }.getOrDefault(SolanaKeypair.BASE_NETWORK_FEE_LAMPORTS)
    }

    suspend fun sendTransaction(signedWireBase64: String, customRpcUrl: String? = null): String =
        withContext(Dispatchers.IO) {
            val (result, _) = rpcCall(
                method = "sendTransaction",
                params = buildJsonArray {
                    add(JsonPrimitive(signedWireBase64))
                    add(
                        buildJsonObject {
                            put("encoding", "base64")
                            put("skipPreflight", false)
                            put("preflightCommitment", "confirmed")
                            put("maxRetries", 3)
                        }
                    )
                },
                customRpcUrl = customRpcUrl
            )
            result.jsonPrimitive.content
        }

    private fun rpcCall(
        method: String,
        params: JsonArray,
        customRpcUrl: String?
    ): Pair<JsonElement, String> {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", method)
            put("params", params)
        }.toString()

        var lastError: Exception? = null
        for (url in endpoints(customRpcUrl)) {
            val req = Request.Builder()
                .url(url)
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        lastError = IOException("Solana RPC HTTP ${resp.code} from $url: $raw")
                        return@use
                    }
                    val root = json.parseToJsonElement(raw).jsonObject
                    val errorObj = root["error"] as? JsonObject
                    if (errorObj != null) {
                        val msg = errorObj["message"]?.jsonPrimitive?.content ?: errorObj.toString()
                        val code = errorObj["code"]?.jsonPrimitive?.content ?: ""
                        val rpcEx = IOException("Solana RPC error ($code): $msg")
                        // Transaction simulation / logic errors should be surfaced immediately rather than silently masked
                        if (method == "sendTransaction") throw rpcEx
                        lastError = rpcEx
                        return@use
                    }
                    val result = root["result"]
                        ?: throw IOException("Solana RPC returned null result for $method")
                    return result to url
                }
            } catch (e: IOException) {
                if (method == "sendTransaction" && e.message?.startsWith("Solana RPC error") == true) throw e
                lastError = e
            }
        }
        throw lastError ?: IOException("All Solana Mainnet-Beta RPC endpoints failed for $method")
    }
}
