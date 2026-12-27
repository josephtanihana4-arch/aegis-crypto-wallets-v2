package com.aegis.wallet.core.airgap

import com.aegis.wallet.core.bitcoin.BitcoinAddress
import com.aegis.wallet.core.solana.SolanaKeypair
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Parses and constructs real Bitcoin BIP-21 (`bitcoin:bc1q...?amount=0.01&label=...`),
 * Solana Pay (`solana:<pubkey>?amount=0.5&label=...`), and raw Mainnet addresses.
 */
object PaymentUriParser {
    enum class DetectedAsset { BTC, SOL }

    data class ParsedPaymentRequest(
        val asset: DetectedAsset,
        val address: String,
        val amountDecimal: String? = null,
        val label: String? = null,
        val memo: String? = null
    )

    fun buildBitcoinPaymentUri(
        address: String,
        amountBtc: String? = null,
        label: String? = null,
        message: String? = null
    ): String {
        val cleanAddr = address.trim()
        require(BitcoinAddress.isValidMainnetAddress(cleanAddr)) {
            "Invalid Bitcoin Mainnet address for BIP-21 URI"
        }
        val params = mutableListOf<String>()
        val amt = amountBtc?.trim()?.takeIf { it.toDoubleOrNull()?.let { d -> d > 0.0 } == true }
        if (amt != null) params.add("amount=$amt")
        if (!label.isNullOrBlank()) params.add("label=${URLEncoder.encode(label.trim(), "UTF-8")}")
        if (!message.isNullOrBlank()) params.add("message=${URLEncoder.encode(message.trim(), "UTF-8")}")
        return if (params.isEmpty()) "bitcoin:$cleanAddr" else "bitcoin:$cleanAddr?${params.joinToString("&")}"
    }

    fun buildSolanaPayUri(
        address: String,
        amountSol: String? = null,
        label: String? = null,
        memo: String? = null
    ): String {
        val cleanAddr = address.trim()
        require(SolanaKeypair.isValidSolanaAddress(cleanAddr)) {
            "Invalid Solana Mainnet-Beta address for Solana Pay URI"
        }
        val params = mutableListOf<String>()
        val amt = amountSol?.trim()?.takeIf { it.toDoubleOrNull()?.let { d -> d > 0.0 } == true }
        if (amt != null) params.add("amount=$amt")
        if (!label.isNullOrBlank()) params.add("label=${URLEncoder.encode(label.trim(), "UTF-8")}")
        if (!memo.isNullOrBlank()) params.add("memo=${URLEncoder.encode(memo.trim(), "UTF-8")}")
        return if (params.isEmpty()) "solana:$cleanAddr" else "solana:$cleanAddr?${params.joinToString("&")}"
    }

    fun parse(rawInput: String): ParsedPaymentRequest {
        val text = rawInput.trim()
        require(text.isNotEmpty()) { "Empty address or QR payload" }

        if (text.startsWith("bitcoin:", ignoreCase = true)) {
            val body = text.substring(8)
            val address = body.substringBefore("?").trim()
            require(BitcoinAddress.isValidMainnetAddress(address)) {
                "Invalid Bitcoin Mainnet address in BIP-21 URI"
            }
            val params = parseQueryParams(body.substringAfter("?", ""))
            val amount = params["amount"]?.takeIf { it.toDoubleOrNull()?.let { d -> d > 0.0 } == true }
            return ParsedPaymentRequest(
                asset = DetectedAsset.BTC,
                address = address,
                amountDecimal = amount,
                label = params["label"],
                memo = params["message"]
            )
        }

        if (text.startsWith("solana:", ignoreCase = true)) {
            val body = text.substring(7)
            val address = body.substringBefore("?").trim()
            require(SolanaKeypair.isValidSolanaAddress(address)) {
                "Invalid Solana Mainnet-Beta address in Solana Pay URI"
            }
            val params = parseQueryParams(body.substringAfter("?", ""))
            val amount = params["amount"]?.takeIf { it.toDoubleOrNull()?.let { d -> d > 0.0 } == true }
            return ParsedPaymentRequest(
                asset = DetectedAsset.SOL,
                address = address,
                amountDecimal = amount,
                label = params["label"],
                memo = params["memo"] ?: params["message"]
            )
        }

        // Plain address detection
        if (BitcoinAddress.isValidMainnetAddress(text)) {
            return ParsedPaymentRequest(asset = DetectedAsset.BTC, address = text)
        }
        if (SolanaKeypair.isValidSolanaAddress(text)) {
            return ParsedPaymentRequest(asset = DetectedAsset.SOL, address = text)
        }

        throw IllegalArgumentException("Unrecognized Bitcoin Mainnet or Solana Mainnet-Beta address")
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val result = mutableMapOf<String, String>()
        query.split("&").forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val key = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }
                    .getOrDefault(pair.substring(0, eq)).lowercase()
                val value = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }
                    .getOrDefault(pair.substring(eq + 1))
                result[key] = value
            }
        }
        return result
    }
}
