package com.aegis.hotwallet.network

import com.aegis.wallet.core.bitcoin.BitcoinAccountIdentity
import com.aegis.wallet.core.bitcoin.BitcoinRecommendedFees
import com.aegis.wallet.core.bitcoin.BitcoinUtxo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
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
import kotlin.math.ceil

data class BitcoinTxRecord(
    val txid: String,
    val netSats: Long,
    val feeSats: Long,
    val confirmed: Boolean,
    val blockTime: Long?,
    val blockHeight: Long?
)

data class BitcoinPortfolioSnapshot(
    val confirmedSats: Long,
    val unconfirmedSats: Long,
    val utxos: List<BitcoinUtxo>,
    val recentTxs: List<BitcoinTxRecord>,
    val recommendedFees: BitcoinRecommendedFees
)

data class BitcoinMempoolScanResult(
    val address: String,
    val scriptTypeName: String,
    val confirmedSats: Long,
    val unconfirmedMempoolSats: Long,
    val totalReceivedSats: Long,
    val totalSentSats: Long,
    val confirmedTxCount: Long,
    val mempoolTxCount: Long,
    val utxos: List<BitcoinUtxo>,
    val recentTxs: List<BitcoinTxRecord>,
    val tipBlockHeight: Long?,
    val recommendedFees: BitcoinRecommendedFees
)

/**
 * Live Bitcoin Mainnet Esplora/Mempool REST API client (mempool.space primary + blockstream.info failover).
 */
class BitcoinMainnetApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val defaultBases = listOf(
        "https://mempool.space/api",
        "https://blockstream.info/api"
    )

    private fun baseUrls(customBaseUrl: String?): List<String> {
        val custom = customBaseUrl?.trim()?.trimEnd('/')?.takeIf { it.startsWith("https://") }
        return if (custom != null) listOf(custom) + defaultBases else defaultBases
    }

    suspend fun fetchSingleAddressBalanceSats(
        address: String,
        customBaseUrl: String? = null
    ): Long = withContext(Dispatchers.IO) {
        val raw = getWithFailover("/address/${address.trim()}/utxo", customBaseUrl)
        val arr = json.parseToJsonElement(raw).jsonArray
        arr.sumOf { el -> el.jsonObject["value"]?.jsonPrimitive?.longOrNull ?: 0L }
    }

    /**
     * Full live Bitcoin Mainnet Mempool scanner for ANY valid Bitcoin Mainnet address.
     */
    suspend fun scanAddressMempool(
        rawAddress: String,
        customBaseUrl: String? = null
    ): BitcoinMempoolScanResult = withContext(Dispatchers.IO) {
        val parsed = com.aegis.wallet.core.bitcoin.BitcoinAddress.parseMainnetAddress(rawAddress)
        val addr = parsed.address

        val statsRaw = getWithFailover("/address/$addr", customBaseUrl)
        val statsObj = json.parseToJsonElement(statsRaw).jsonObject
        val chain = statsObj["chain_stats"]?.jsonObject
        val mempool = statsObj["mempool_stats"]?.jsonObject

        val chainFunded = chain?.get("funded_txo_sum")?.jsonPrimitive?.longOrNull ?: 0L
        val chainSpent = chain?.get("spent_txo_sum")?.jsonPrimitive?.longOrNull ?: 0L
        val chainTxCount = chain?.get("tx_count")?.jsonPrimitive?.longOrNull ?: 0L

        val memFunded = mempool?.get("funded_txo_sum")?.jsonPrimitive?.longOrNull ?: 0L
        val memSpent = mempool?.get("spent_txo_sum")?.jsonPrimitive?.longOrNull ?: 0L
        val memTxCount = mempool?.get("tx_count")?.jsonPrimitive?.longOrNull ?: 0L

        val utxos = runCatching {
            val utxoRaw = getWithFailover("/address/$addr/utxo", customBaseUrl)
            json.parseToJsonElement(utxoRaw).jsonArray.take(30).mapNotNull { el ->
                val obj = el.jsonObject
                val txid = obj["txid"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val vout = obj["vout"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                val value = obj["value"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val confirmed = obj["status"]?.jsonObject?.get("confirmed")?.jsonPrimitive?.booleanOrNull ?: false
                BitcoinUtxo(txid = txid, vout = vout, valueSats = value, confirmed = confirmed, address = addr)
            }
        }.getOrDefault(emptyList())

        val ownSet = setOf(addr)
        val recentTxs = runCatching {
            val txsRaw = getWithFailover("/address/$addr/txs", customBaseUrl)
            json.parseToJsonElement(txsRaw).jsonArray.take(20).map { txEl ->
                parseTxRecord(txEl.jsonObject, ownSet)
            }
        }.getOrDefault(emptyList())

        val tipHeight = runCatching {
            getWithFailover("/blocks/tip/height", customBaseUrl).trim().toLongOrNull()
        }.getOrNull()

        val fees = fetchRecommendedFees(customBaseUrl)

        BitcoinMempoolScanResult(
            address = addr,
            scriptTypeName = parsed.scriptType.name,
            confirmedSats = chainFunded - chainSpent,
            unconfirmedMempoolSats = memFunded - memSpent,
            totalReceivedSats = chainFunded + memFunded,
            totalSentSats = chainSpent + memSpent,
            confirmedTxCount = chainTxCount,
            mempoolTxCount = memTxCount,
            utxos = utxos,
            recentTxs = recentTxs,
            tipBlockHeight = tipHeight,
            recommendedFees = fees
        )
    }

    suspend fun fetchPortfolio(
        identity: BitcoinAccountIdentity,
        receiveCount: Int = 1,
        customBaseUrl: String? = null
    ): BitcoinPortfolioSnapshot = withContext(Dispatchers.IO) {
        val count = receiveCount.coerceIn(1, 25)
        val addresses = mutableListOf<Triple<String, Int, Int>>()
        for (idx in 0 until count) {
            val addr = if (idx == 0) {
                identity.receiveAddress0
            } else {
                com.aegis.wallet.core.bitcoin.BitcoinSigner.deriveWatchOnlyAddress(identity.accountZpub, 0, idx).first
            }
            addresses.add(Triple(addr, 0, idx))
        }
        addresses.add(Triple(identity.changeAddress0, 1, 0))
        val ownAddressSet = addresses.map { it.first }.toSet()

        val allUtxos = mutableListOf<BitcoinUtxo>()
        val txMap = linkedMapOf<String, BitcoinTxRecord>()
        var confirmedSats = 0L
        var unconfirmedSats = 0L

        for ((addr, chain, idx) in addresses) {
            val utxoJson = getWithFailover("/address/$addr/utxo", customBaseUrl)
            val arr = json.parseToJsonElement(utxoJson).jsonArray
            for (el in arr) {
                val obj = el.jsonObject
                val txid = obj["txid"]?.jsonPrimitive?.content ?: continue
                val vout = obj["vout"]?.jsonPrimitive?.intOrNull ?: continue
                val value = obj["value"]?.jsonPrimitive?.longOrNull ?: continue
                val confirmed = obj["status"]?.jsonObject?.get("confirmed")?.jsonPrimitive?.booleanOrNull ?: false
                if (confirmed) confirmedSats += value else unconfirmedSats += value
                allUtxos.add(
                    BitcoinUtxo(
                        txid = txid,
                        vout = vout,
                        valueSats = value,
                        confirmed = confirmed,
                        derivationChain = chain,
                        derivationIndex = idx,
                        address = addr
                    )
                )
            }

            // Recent tx history for this address
            runCatching {
                val txsRaw = getWithFailover("/address/$addr/txs", customBaseUrl)
                val txArr = json.parseToJsonElement(txsRaw).jsonArray
                for (txEl in txArr.take(15)) {
                    val txObj = txEl.jsonObject
                    val txid = txObj["txid"]?.jsonPrimitive?.content ?: continue
                    if (txMap.containsKey(txid)) continue
                    val record = parseTxRecord(txObj, ownAddressSet)
                    txMap[txid] = record
                }
            }
        }

        val fees = fetchRecommendedFees(customBaseUrl)
        BitcoinPortfolioSnapshot(
            confirmedSats = confirmedSats,
            unconfirmedSats = unconfirmedSats,
            utxos = allUtxos,
            recentTxs = txMap.values.sortedByDescending { it.blockTime ?: Long.MAX_VALUE }.take(20),
            recommendedFees = fees
        )
    }

    suspend fun fetchRecommendedFees(customBaseUrl: String? = null): BitcoinRecommendedFees = withContext(Dispatchers.IO) {
        // Try mempool.space /v1/fees/recommended first
        val mempoolAttempt = runCatching {
            val raw = getWithFailover("/v1/fees/recommended", customBaseUrl)
            val obj = json.parseToJsonElement(raw).jsonObject
            BitcoinRecommendedFees(
                fastestFee = (obj["fastestFee"]?.jsonPrimitive?.longOrNull ?: 15L).coerceAtLeast(1L),
                halfHourFee = (obj["halfHourFee"]?.jsonPrimitive?.longOrNull ?: 10L).coerceAtLeast(1L),
                hourFee = (obj["hourFee"]?.jsonPrimitive?.longOrNull ?: 6L).coerceAtLeast(1L),
                economyFee = (obj["economyFee"]?.jsonPrimitive?.longOrNull ?: 3L).coerceAtLeast(1L),
                minimumFee = (obj["minimumFee"]?.jsonPrimitive?.longOrNull ?: 1L).coerceAtLeast(1L)
            )
        }
        if (mempoolAttempt.isSuccess) return@withContext mempoolAttempt.getOrThrow()

        // Fallback to Esplora /fee-estimates
        val esploraAttempt = runCatching {
            val raw = getWithFailover("/fee-estimates", customBaseUrl)
            val obj = json.parseToJsonElement(raw).jsonObject
            fun rate(target: String, fallback: Long): Long {
                val v = obj[target]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return fallback
                return ceil(v).toLong().coerceAtLeast(1L)
            }
            BitcoinRecommendedFees(
                fastestFee = rate("1", 15L),
                halfHourFee = rate("3", 10L),
                hourFee = rate("6", 6L),
                economyFee = rate("25", 3L),
                minimumFee = rate("144", 1L)
            )
        }
        esploraAttempt.getOrElse {
            BitcoinRecommendedFees(fastestFee = 15L, halfHourFee = 10L, hourFee = 6L, economyFee = 3L, minimumFee = 1L)
        }
    }

    suspend fun broadcastTransaction(rawTxHex: String, customBaseUrl: String? = null): String = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        val mediaType = "text/plain; charset=utf-8".toMediaType()
        for (base in baseUrls(customBaseUrl)) {
            val request = Request.Builder()
                .url("$base/tx")
                .post(rawTxHex.trim().toRequestBody(mediaType))
                .build()
            try {
                client.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty().trim()
                    if (resp.isSuccessful && body.length == 64) {
                        return@withContext body
                    }
                    lastError = IOException("Bitcoin Mainnet broadcast rejected by $base (${resp.code}): $body")
                    // If the node explicitly rejected the transaction (400), surface the exact Bitcoin Core error immediately
                    if (resp.code == 400) throw lastError!!
                }
            } catch (e: IOException) {
                if (e === lastError) throw e
                lastError = e
            }
        }
        throw lastError ?: IOException("Failed to broadcast Bitcoin transaction to Mainnet")
    }

    private fun getWithFailover(path: String, customBaseUrl: String?): String {
        var lastError: Exception? = null
        for (base in baseUrls(customBaseUrl)) {
            val req = Request.Builder().url("$base$path").get().build()
            try {
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) return body
                    lastError = IOException("HTTP ${resp.code} from $base$path: $body")
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IOException("All Bitcoin Mainnet APIs failed for $path")
    }

    private fun parseTxRecord(txObj: JsonObject, ownAddresses: Set<String>): BitcoinTxRecord {
        val txid = txObj["txid"]?.jsonPrimitive?.content.orEmpty()
        val fee = txObj["fee"]?.jsonPrimitive?.longOrNull ?: 0L
        val status = txObj["status"]?.jsonObject
        val confirmed = status?.get("confirmed")?.jsonPrimitive?.booleanOrNull ?: false
        val blockTime = status?.get("block_time")?.jsonPrimitive?.longOrNull
        val blockHeight = status?.get("block_height")?.jsonPrimitive?.longOrNull

        var spentFromSelf = 0L
        val vins = txObj["vin"] as? JsonArray
        vins?.forEach { vinEl ->
            val prevout = vinEl.jsonObject["prevout"]?.jsonObject
            val addr = prevout?.get("scriptpubkey_address")?.jsonPrimitive?.content
            val valSats = prevout?.get("value")?.jsonPrimitive?.longOrNull ?: 0L
            if (addr != null && addr in ownAddresses) {
                spentFromSelf += valSats
            }
        }

        var receivedToSelf = 0L
        val vouts = txObj["vout"] as? JsonArray
        vouts?.forEach { voutEl ->
            val obj = voutEl.jsonObject
            val addr = obj["scriptpubkey_address"]?.jsonPrimitive?.content
            val valSats = obj["value"]?.jsonPrimitive?.longOrNull ?: 0L
            if (addr != null && addr in ownAddresses) {
                receivedToSelf += valSats
            }
        }

        return BitcoinTxRecord(
            txid = txid,
            netSats = receivedToSelf - spentFromSelf,
            feeSats = fee,
            confirmed = confirmed,
            blockTime = blockTime,
            blockHeight = blockHeight
        )
    }
}
