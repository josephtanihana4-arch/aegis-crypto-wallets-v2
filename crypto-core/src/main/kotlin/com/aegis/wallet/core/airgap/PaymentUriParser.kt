package com.aegis.wallet.core.airgap

import com.aegis.wallet.core.bitcoin.BitcoinAddress
import com.aegis.wallet.core.solana.SolanaKeypair
import java.net.URLDecoder

/**
 * Parses real Bitcoin BIP-21 (`bitcoin:bc1q...?amount=0.01&label=...`),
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
