package com.aegis.wallet.ui.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Real Gemini 4 Neon (`gemini-4-neon`) AI Assistant + Live Blockchain.com Incoming/Sent Detector.
 * Zero simulation:
 *  - Queries live Blockchain.com API (`https://blockchain.info/rawaddr/<btcAddress>?limit=10`)
 *    for real incoming (received) & outgoing (sent) BTC transactions and balances.
 *  - Calls live Gemini Interactions API (`POST https://generativelanguage.googleapis.com/v1/interactions`)
 *    using `model = "gemini-4-neon"` with stateful `previous_interaction_id`.
 */
object GeminiNeonBlockchainAssistant {

    const val MODEL_GEMINI_NEON = "gemini-4-neon"
    private const val INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1/interactions"
    private const val BLOCKCHAIN_COM_RAWADDR = "https://blockchain.info/rawaddr/"

    private const val PREFS_NAME = "aegis_gemini_neon_prefs"
    private const val KEY_GEMINI_API = "gemini_api_key"

    data class BlockchainTxSummary(
        val hash: String,
        val direction: String, // "INCOMING" or "SENT"
        val amountBtc: Double,
        val confirmed: Boolean,
        val timestampSec: Long
    )

    data class BlockchainAccountReport(
        val address: String,
        val totalReceivedBtc: Double,
        val totalSentBtc: Double,
        val finalBalanceBtc: Double,
        val txCount: Int,
        val recentTxs: List<BlockchainTxSummary>,
        val liveConnected: Boolean,
        val errorMessage: String? = null
    )

    data class GeminiReply(
        val interactionId: String,
        val text: String
    )

    fun saveApiKey(context: Context, apiKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GEMINI_API, apiKey.trim())
            .apply()
    }

    fun loadApiKey(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GEMINI_API, "")
            .orEmpty()
            .trim()

    /**
     * Queries live Blockchain.com API for real BTC incoming (received) & sent transactions.
     */
    suspend fun fetchBlockchainComReport(btcAddress: String): BlockchainAccountReport =
        withContext(Dispatchers.IO) {
            val addr = btcAddress.trim()
            if (addr.isEmpty()) {
                return@withContext BlockchainAccountReport(
                    address = "",
                    totalReceivedBtc = 0.0,
                    totalSentBtc = 0.0,
                    finalBalanceBtc = 0.0,
                    txCount = 0,
                    recentTxs = emptyList(),
                    liveConnected = false,
                    errorMessage = "No Bitcoin address available yet."
                )
            }
            runCatching {
                val conn = (URL("${BLOCKCHAIN_COM_RAWADDR}$addr?limit=10").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "AegisCryptoWallet/1.64")
                }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                conn.disconnect()

                if (code !in 200..299) {
                    return@runCatching BlockchainAccountReport(
                        address = addr,
                        totalReceivedBtc = 0.0,
                        totalSentBtc = 0.0,
                        finalBalanceBtc = 0.0,
                        txCount = 0,
                        recentTxs = emptyList(),
                        liveConnected = false,
                        errorMessage = "Blockchain.com HTTP $code"
                    )
                }

                val root = JSONObject(body)
                val totalReceived = root.optLong("total_received", 0L) / 1e8
                val totalSent = root.optLong("total_sent", 0L) / 1e8
                val finalBalance = root.optLong("final_balance", 0L) / 1e8
                val txCount = root.optInt("n_tx", 0)
                val txsArr = root.optJSONArray("txs")
                val list = mutableListOf<BlockchainTxSummary>()
                if (txsArr != null) {
                    for (i in 0 until txsArr.length()) {
                        val tx = txsArr.optJSONObject(i) ?: continue
                        val resultSats = tx.optLong("result", 0L)
                        val dir = if (resultSats >= 0L) "INCOMING" else "SENT"
                        val btcAmt = kotlin.math.abs(resultSats) / 1e8
                        val blockHeight = tx.optLong("block_height", -1L)
                        list.add(
                            BlockchainTxSummary(
                                hash = tx.optString("hash", ""),
                                direction = dir,
                                amountBtc = btcAmt,
                                confirmed = blockHeight > 0L,
                                timestampSec = tx.optLong("time", 0L)
                            )
                        )
                    }
                }
                BlockchainAccountReport(
                    address = addr,
                    totalReceivedBtc = totalReceived,
                    totalSentBtc = totalSent,
                    finalBalanceBtc = finalBalance,
                    txCount = txCount,
                    recentTxs = list,
                    liveConnected = true
                )
            }.getOrElse { err ->
                BlockchainAccountReport(
                    address = addr,
                    totalReceivedBtc = 0.0,
                    totalSentBtc = 0.0,
                    finalBalanceBtc = 0.0,
                    txCount = 0,
                    recentTxs = emptyList(),
                    liveConnected = false,
                    errorMessage = err.message ?: "Blockchain.com network error"
                )
            }
        }

    /**
     * Sends a real message to Gemini 4 Neon (`gemini-4-neon`) via the Gemini Interactions API (`v1`).
     */
    suspend fun sendMessage(
        apiKey: String,
        userMessage: String,
        btcAddress: String,
        solAddress: String,
        blockchainReport: BlockchainAccountReport?,
        previousInteractionId: String? = null
    ): Result<GeminiReply> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter your Gemini API key (from aistudio.google.com) to chat with Gemini 4 Neon.")
            )
        }

        val liveContext = buildString {
            append("You are Aegis AI Assistant powered by Gemini 4 Neon inside Aegis Crypto Wallet. ")
            append("Help the user clearly and concisely with sending, receiving, QR scanning, Air-Gap Cold Vault, Google Pay / Apple Pay / PayBox / MoonPay / PayMeGate On-Ramp & Off-Ramp, and Blockchain.com transaction detection. ")
            append("Never invent or simulate transactions or balances. ")
            if (btcAddress.isNotBlank()) append("User BTC address: $btcAddress. ")
            if (solAddress.isNotBlank()) append("User SOL address: $solAddress. ")
            if (blockchainReport != null && blockchainReport.liveConnected) {
                append(
                    String.format(
                        Locale.US,
                        "Live Blockchain.com data: balance=%.8f BTC, total_received=%.8f BTC, total_sent=%.8f BTC, tx_count=%d. ",
                        blockchainReport.finalBalanceBtc,
                        blockchainReport.totalReceivedBtc,
                        blockchainReport.totalSentBtc,
                        blockchainReport.txCount
                    )
                )
                if (blockchainReport.recentTxs.isNotEmpty()) {
                    append("Recent Blockchain.com txs: ")
                    blockchainReport.recentTxs.take(5).forEach { tx ->
                        append("${tx.direction} ${String.format(Locale.US, "%.8f", tx.amountBtc)} BTC (${if (tx.confirmed) "confirmed" else "pending"}, tx=${tx.hash.take(10)}...); ")
                    }
                }
            }
        }

        runCatching {
            val payload = JSONObject().apply {
                put("model", MODEL_GEMINI_NEON)
                put("input", userMessage.trim())
                put("system_instruction", liveContext)
                if (!previousInteractionId.isNullOrBlank()) {
                    put("previous_interaction_id", previousInteractionId)
                }
            }

            val conn = (URL(INTERACTIONS_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-goog-api-key", key)
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            conn.disconnect()

            if (code !in 200..299) {
                throw IllegalStateException("Gemini 4 Neon HTTP $code: ${body.take(240)}")
            }

            val root = JSONObject(body)
            val interactionId = root.optString("id", "")
            val textParts = mutableListOf<String>()
            val steps = root.optJSONArray("steps")
            if (steps != null) {
                for (i in 0 until steps.length()) {
                    val step = steps.optJSONObject(i) ?: continue
                    if (step.optString("type") == "model_output") {
                        val content = step.optJSONArray("content") ?: continue
                        for (j in 0 until content.length()) {
                            val item = content.optJSONObject(j) ?: continue
                            if (item.optString("type") == "text") {
                                val t = item.optString("text", "")
                                if (t.isNotBlank()) textParts.add(t)
                            }
                        }
                    }
                }
            }
            val finalText = textParts.joinToString("\n").ifBlank {
                root.optString("output_text", "").ifBlank { "No text response returned from Gemini 4 Neon." }
            }
            GeminiReply(interactionId = interactionId, text = finalText)
        }
    }
}
