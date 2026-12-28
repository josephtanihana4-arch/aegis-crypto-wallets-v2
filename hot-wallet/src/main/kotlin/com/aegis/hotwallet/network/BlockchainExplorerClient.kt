package com.aegis.hotwallet.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 100% Live Blockchain.com Explorer Gateway API client (zero simulation).
 * Spec: https://api.blockchain.info/explorer-gateway-kt
 * Supports Bitcoin (BTC) & Solana (SOL) live addresses, transactions, and latest blocks.
 */
data class BlockchainBtcAddressInfo(
    val address: String,
    val confirmedSats: Long,
    val unconfirmedSats: Long,
    val utxoCount: Int,
    val txCount: Int,
    val totalReceivedSats: Long
) {
    val totalBtc: Double get() = (confirmedSats + unconfirmedSats) / 100_000_000.0
}

data class BlockchainSolAddressInfo(
    val address: String,
    val balanceLamports: Long,
    val recentTxCount: Int,
    val latestTxId: String?
) {
    val balanceSol: Double get() = balanceLamports / 1_000_000_000.0
}

data class BlockchainNetworkTip(
    val btcCurrentHeight: Long,
    val btcLatestBlockHash: String,
    val solCurrentSlot: Long,
    val solLatestBlockHash: String
)

class BlockchainExplorerClient(
    private val baseUrl: String = "https://api.blockchain.info/explorer-gateway-kt",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val json = Json { ignoreUnknownKeys = true }

    private fun postJson(path: String, payloadJson: String): JsonObject {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}$path")
            .post(payloadJson.toRequestBody(jsonMedia))
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Blockchain.com Explorer HTTP ${resp.code} on $path: ${body.take(200)}")
            }
            return json.parseToJsonElement(body).jsonObject
        }
    }

    fun getBtcAddress(address: String): BlockchainBtcAddressInfo {
        val clean = address.trim()
        val obj = postJson("/btc/address", """{"network":"BTC","address":"$clean"}""")
        return BlockchainBtcAddressInfo(
            address = obj["address"]?.jsonPrimitive?.content ?: clean,
            confirmedSats = obj["confirmed"]?.jsonPrimitive?.longOrNull ?: 0L,
            unconfirmedSats = obj["unconfirmed"]?.jsonPrimitive?.longOrNull ?: 0L,
            utxoCount = obj["utxo"]?.jsonPrimitive?.intOrNull ?: 0,
            txCount = obj["txCount"]?.jsonPrimitive?.intOrNull ?: 0,
            totalReceivedSats = obj["received"]?.jsonPrimitive?.longOrNull ?: 0L
        )
    }

    fun getSolAddress(address: String, limit: Int = 10): BlockchainSolAddressInfo {
        val clean = address.trim()
        val obj = postJson("/sol/address", """{"network":"SOL","address":"$clean","limit":$limit}""")
        val txs = obj["transactions"]?.jsonArray
        val firstTxId = txs?.firstOrNull()?.jsonObject?.get("txId")?.jsonPrimitive?.content
        return BlockchainSolAddressInfo(
            address = obj["address"]?.jsonPrimitive?.content ?: clean,
            balanceLamports = obj["balance"]?.jsonPrimitive?.longOrNull ?: 0L,
            recentTxCount = txs?.size ?: 0,
            latestTxId = firstTxId
        )
    }

    fun getNetworkTips(): BlockchainNetworkTip {
        val btcObj = postJson("/btc/blocks", """{"network":"BTC","limit":1}""")
        val btcHeight = btcObj["currentHeight"]?.jsonPrimitive?.longOrNull ?: 0L
        val btcHash = btcObj["blocks"]?.jsonArray?.firstOrNull()?.jsonObject?.get("hash")?.jsonPrimitive?.content.orEmpty()

        val solObj = postJson("/sol/blocks", """{"network":"SOL","limit":1}""")
        val solSlot = solObj["currentBlockId"]?.jsonPrimitive?.longOrNull ?: 0L
        val solHash = solObj["blocks"]?.jsonArray?.firstOrNull()?.jsonObject?.get("hash")?.jsonPrimitive?.content.orEmpty()

        return BlockchainNetworkTip(
            btcCurrentHeight = btcHeight,
            btcLatestBlockHash = btcHash,
            solCurrentSlot = solSlot,
            solLatestBlockHash = solHash
        )
    }
}
