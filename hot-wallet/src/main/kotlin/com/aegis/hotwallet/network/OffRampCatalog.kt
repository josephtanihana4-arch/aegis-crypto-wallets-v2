package com.aegis.hotwallet.network

import java.net.URLEncoder

data class LiveOffRampProvider(
    val key: String,
    val displayName: String,
    val payoutRails: String,
    val supportedAssets: String,
    val badge: String
)

/**
 * Real, live, zero-simulation Crypto-to-Fiat Off-Ramp provider deep links for selling
 * Bitcoin (BTC) and Solana (SOL) directly to Bank Transfer, SEPA, Faster Payments,
 * Visa/Mastercard, Apple Pay, or PayPal inside the in-app WebView.
 */
object OffRampCatalog {
    val providers: List<LiveOffRampProvider> = listOf(
        LiveOffRampProvider(
            key = "transak",
            displayName = "Transak Sell",
            payoutRails = "Bank Transfer • SEPA • Card",
            supportedAssets = "BTC, SOL",
            badge = "GLOBAL"
        ),
        LiveOffRampProvider(
            key = "moonpay",
            displayName = "MoonPay Sell",
            payoutRails = "Visa/MC • Bank • PayPal • Venmo",
            supportedAssets = "BTC, SOL",
            badge = "POPULAR"
        ),
        LiveOffRampProvider(
            key = "banxa",
            displayName = "Banxa Sell",
            payoutRails = "Bank • SEPA • Faster Pay • Interac",
            supportedAssets = "BTC, SOL",
            badge = "BANK"
        ),
        LiveOffRampProvider(
            key = "ramp",
            displayName = "Ramp Network Sell",
            payoutRails = "Instant Bank • Card Payout",
            supportedAssets = "BTC, SOL",
            badge = "FAST"
        ),
        LiveOffRampProvider(
            key = "guardarian",
            displayName = "Guardarian Sell",
            payoutRails = "SEPA • SWIFT • Visa/Mastercard",
            supportedAssets = "BTC, SOL",
            badge = "NO CUSTODY"
        ),
        LiveOffRampProvider(
            key = "paybis",
            displayName = "Paybis Sell",
            payoutRails = "Card • Bank • Skrill • Neteller",
            supportedAssets = "BTC, SOL",
            badge = "DIRECT"
        )
    )

    fun findProvider(key: String): LiveOffRampProvider {
        return providers.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) } ?: providers.first()
    }

    /**
     * Builds the real production off-ramp URL for the selected provider, asset, fiat currency,
     * optional sell amount, and refund wallet address (Hot Wallet or Cold Vault).
     */
    fun buildSellUrl(
        providerKey: String,
        assetCode: String, // "BTC" or "SOL"
        fiatCurrency: String,
        cryptoAmount: String?,
        refundWalletAddress: String?
    ): String {
        val asset = assetCode.trim().uppercase()
        val fiat = fiatCurrency.trim().uppercase().ifBlank { "USD" }
        val amt = cryptoAmount?.trim()?.takeIf { it.toDoubleOrNull()?.let { d -> d > 0.0 } == true }
        val refund = refundWalletAddress?.trim()?.takeIf { it.isNotEmpty() }
        fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

        return when (providerKey.trim().lowercase()) {
            "transak" -> buildString {
                val net = if (asset == "BTC") "mainnet" else "solana"
                append("https://global.transak.com/?productsAvailed=SELL")
                append("&cryptoCurrencyCode=").append(enc(asset))
                append("&network=").append(net)
                append("&fiatCurrency=").append(enc(fiat))
                if (amt != null) append("&defaultCryptoAmount=").append(enc(amt))
            }
            "moonpay" -> buildString {
                val base = asset.lowercase()
                append("https://sell.moonpay.com/?baseCurrencyCode=").append(enc(base))
                append("&quoteCurrencyCode=").append(enc(fiat.lowercase()))
                if (amt != null) append("&baseCurrencyAmount=").append(enc(amt))
                if (refund != null) append("&refundWalletAddress=").append(enc(refund))
            }
            "banxa" -> buildString {
                val chain = if (asset == "BTC") "BTC" else "SOL"
                append("https://checkout.banxa.com/?orderType=SELL")
                append("&coinType=").append(enc(asset))
                append("&blockchain=").append(chain)
                append("&fiatType=").append(enc(fiat))
                if (amt != null) append("&coinAmount=").append(enc(amt))
            }
            "ramp" -> buildString {
                val swapAsset = if (asset == "BTC") "BTC_BTC" else "SOLANA_SOL"
                append("https://app.ramp.network/?defaultFlow=OFFRAMP")
                append("&enabledFlows=OFFRAMP,ONRAMP")
                append("&swapAsset=").append(swapAsset)
                append("&fiatCurrency=").append(enc(fiat))
                if (refund != null) append("&userAddress=").append(enc(refund))
            }
            "guardarian" -> buildString {
                append("https://guardarian.com/?default_side=sell_crypto")
                append("&default_from_currency=").append(enc(asset))
                append("&default_to_currency=").append(enc(fiat))
                if (amt != null) append("&default_from_amount=").append(enc(amt))
            }
            "paybis" -> {
                if (asset == "BTC") "https://paybis.com/sell-bitcoin/" else "https://paybis.com/sell-solana/"
            }
            else -> buildSellUrl("transak", asset, fiat, amt, refund)
        }
    }
}
