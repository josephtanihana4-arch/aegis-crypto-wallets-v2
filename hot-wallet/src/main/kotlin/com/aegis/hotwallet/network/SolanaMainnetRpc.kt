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

data class SolanaSplTokenHolding(
    val mint: String,
    val symbol: String,
    val uiAmountString: String,
    val decimals: Int
)

data class SolanaAddressScanResult(
    val address: String,
    val lamports: Long,
    val accountExistsOnChain: Boolean,
    val ownerProgram: String,
    val executable: Boolean,
    val dataSpaceBytes: Long,
    val slot: Long,
    val splTokens: List<SolanaSplTokenHolding>,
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

    private val knownSplSymbols = mapOf(
        "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v" to "USDC",
        "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB" to "USDT",
        "So11111111111111111111111111111111111111112" to "wSOL",
        "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN" to "JUP",
        "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263" to "BONK",
        "mSoLzYCxHdYgdzU16g5QSh3i5K3z3KZK7ytfqcJm7So" to "mSOL",
        "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn" to "JitoSOL",
        "HZ1JovNiVvGrGNiiYvEozEVgZ58xaU3RKwX8eACQBCt3" to "PYTH"
    )

    private fun endpoints(customRpcUrl: String?): List<String> {
        val custom = customRpcUrl?.trim()?.takeIf { it.startsWith("https://") }
        return if (custom != null) listOf(custom) + defaultEndpoints else defaultEndpoints
    }

    /**
     * Full live Solana Mainnet-Beta address scanner: balance, account metadata, SPL tokens, and recent signatures.
     */
    suspend fun scanAddress(rawAddress: String, customRpcUrl: String? = null): SolanaAddressScanResult =
        withContext(Dispatchers.IO) {
            val addr = rawAddress.trim()
            require(SolanaKeypair.isValidSolanaAddress(addr)) {
                "Invalid Solana Mainnet-Beta Base58 address"
            }

            val (acctResult, endpointUsed) = rpcCall(
                method = "getAccountInfo",
                params = buildJsonArray {
                    add(JsonPrimitive(addr))
                    add(buildJsonObject {
                        put("encoding", "jsonParsed")
                        put("commitment", "confirmed")
                    })
                },
                customRpcUrl = customRpcUrl
            )
            val slot = acctResult.jsonObject["context"]?.jsonObject?.get("slot")?.jsonPrimitive?.longOrNull ?: 0L
            val valueEl = acctResult.jsonObject["value"]
            val valueObj = valueEl as? JsonObject

            val lamports = valueObj?.get("lamports")?.jsonPrimitive?.longOrNull
                ?: getBalance(addr, customRpcUrl)
            val owner = valueObj?.get("owner")?.jsonPrimitive?.content ?: "Unfunded / System"
            val executable = valueObj?.get("executable")?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
            val space = valueObj?.get("space")?.jsonPrimitive?.longOrNull ?: 0L

            // Fetch live SPL Token accounts (Token Program + Token-2022 Program)
            val tokens = mutableListOf<SolanaSplTokenHolding>()
            val tokenPrograms = listOf(
                "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
                "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
            )
            for (progId in tokenPrograms) {
                runCatching {
                    val (tokResult, _) = rpcCall(
                        method = "getTokenAccountsByOwner",
                        params = buildJsonArray {
                            add(JsonPrimitive(addr))
                            add(buildJsonObject { put("programId", progId) })
                            add(buildJsonObject {
                                put("encoding", "jsonParsed")
                                put("commitment", "confirmed")
                            })
                        },
                        customRpcUrl = customRpcUrl
                    )
                    val arr = tokResult.jsonObject["value"]?.jsonArray ?: return@runCatching
                    for (item in arr.take(30)) {
                        val info = item.jsonObject["account"]?.jsonObject
                            ?.get("data")?.jsonObject
                            ?.get("parsed")?.jsonObject
                            ?.get("info")?.jsonObject ?: continue
                        val mint = info["mint"]?.jsonPrimitive?.content ?: continue
                        val tokAmt = info["tokenAmount"]?.jsonObject ?: continue
                        val uiStr = tokAmt["uiAmountString"]?.jsonPrimitive?.content ?: "0"
                        val rawAmt = tokAmt["amount"]?.jsonPrimitive?.content ?: "0"
                        val decimals = tokAmt["decimals"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                        if (rawAmt != "0") {
                            tokens.add(
                                SolanaSplTokenHolding(
                                    mint = mint,
                                    symbol = knownSplSymbols[mint] ?: "SPL",
                                    uiAmountString = uiStr,
                                    decimals = decimals
                                )
                            )
                        }
                    }
                }
            }

            val sigs = runCatching {
                val (sigResult, _) = rpcCall(
                    method = "getSignaturesForAddress",
                    params = buildJsonArray {
                        add(JsonPrimitive(addr))
                        add(buildJsonObject { put("limit", 20) })
                    },
                    customRpcUrl = customRpcUrl
                )
                sigResult.jsonArray.mapNotNull { el ->
                    val obj = el.jsonObject
                    val sig = obj["signature"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val sSlot = obj["slot"]?.jsonPrimitive?.longOrNull ?: 0L
                    val blockTime = obj["blockTime"]?.jsonPrimitive?.longOrNull
                    val err = obj["err"]
                    val succeeded = err == null || err.toString() == "null"
                    val status = obj["confirmationStatus"]?.jsonPrimitive?.content ?: "confirmed"
                    SolanaSignatureRecord(sig, sSlot, blockTime, succeeded, status)
                }
            }.getOrDefault(emptyList())

            SolanaAddressScanResult(
                address = addr,
                lamports = lamports,
                accountExistsOnChain = valueObj != null,
                ownerProgram = owner,
                executable = executable,
                dataSpaceBytes = space,
                slot = slot,
                splTokens = tokens,
                recentSignatures = sigs,
                rpcEndpointUsed = endpointUsed
            )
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
