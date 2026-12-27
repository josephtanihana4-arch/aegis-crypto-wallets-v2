package com.aegis.hotwallet.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class LiveSpotPrices(
    val btcUsd: Double,
    val solUsd: Double,
    val source: String,
    val fetchedAtEpochSec: Long
)

/**
 * Live BTC/USD and SOL/USD spot price oracle (Coinbase primary, Kraken & Binance fallbacks)
 * used to convert the $0.0001 USD (0.01 cent USD) service fee and portfolio values accurately.
 */
class PriceOracleApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchSpotPrices(): LiveSpotPrices = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis() / 1000L

        // 1. Coinbase public spot API
        runCatching {
            val btc = fetchCoinbaseSpot("BTC-USD")
            val sol = fetchCoinbaseSpot("SOL-USD")
            return@withContext LiveSpotPrices(btc, sol, "Coinbase Live", now)
        }

        // 2. Kraken public ticker fallback
        runCatching {
            val req = Request.Builder()
                .url("https://api.kraken.com/0/public/Ticker?pair=XBTUSD,SOLUSD")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Kraken HTTP ${resp.code}")
                val result = json.parseToJsonElement(resp.body!!.string()).jsonObject["result"]!!.jsonObject
                val btc = result["XXBTZUSD"]!!.jsonObject["c"]!!.jsonArray[0].jsonPrimitive.content.toDouble()
                val sol = result["SOLUSD"]!!.jsonObject["c"]!!.jsonArray[0].jsonPrimitive.content.toDouble()
                return@withContext LiveSpotPrices(btc, sol, "Kraken Live", now)
            }
        }

        // 3. Binance public ticker fallback
        runCatching {
            val btc = fetchBinancePrice("BTCUSDT")
            val sol = fetchBinancePrice("SOLUSDT")
            return@withContext LiveSpotPrices(btc, sol, "Binance Live", now)
        }

        throw IllegalStateException("Unable to fetch live BTC/USD and SOL/USD spot prices from Coinbase, Kraken, or Binance")
    }

    private fun fetchCoinbaseSpot(pair: String): Double {
        val req = Request.Builder()
            .url("https://api.coinbase.com/v2/prices/$pair/spot")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Coinbase HTTP ${resp.code}")
            val root = json.parseToJsonElement(resp.body!!.string()).jsonObject
            return root["data"]!!.jsonObject["amount"]!!.jsonPrimitive.content.toDouble()
        }
    }

    private fun fetchBinancePrice(symbol: String): Double {
        val req = Request.Builder()
            .url("https://api.binance.com/api/v3/ticker/price?symbol=$symbol")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Binance HTTP ${resp.code}")
            val root = json.parseToJsonElement(resp.body!!.string()).jsonObject
            return root["price"]!!.jsonPrimitive.content.toDouble()
        }
    }
}
