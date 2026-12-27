package com.aegis.wallet.core.fee

import com.aegis.wallet.core.bitcoin.BitcoinAddress
import com.aegis.wallet.core.solana.SolanaKeypair
import kotlin.math.ceil
import kotlin.math.max

/**
 * Transparent $0.0001 USD (0.01 cent USD) app service fee policy applied on top of real Mainnet
 * network fees, strictly enforcing Bitcoin's 294-sat P2WPKH dust threshold and Solana's rent-exemption rule
 * so real Mainnet transactions are never rejected by nodes.
 */
object FeePolicy {
    const val APP_SERVICE_FEE_USD: Double = 0.0001 // 0.01 cent USD

    data class BitcoinServiceFeeQuote(
        val targetUsd: Double = APP_SERVICE_FEE_USD,
        val btcUsdPrice: Double,
        val theoreticalSats: Long,
        val onChainSats: Long,
        val appliedOnChain: Boolean,
        val treasuryAddress: String?,
        val explanation: String
    )

    data class SolanaServiceFeeQuote(
        val targetUsd: Double = APP_SERVICE_FEE_USD,
        val solUsdPrice: Double,
        val calculatedLamports: Long,
        val onChainLamports: Long,
        val appliedOnChain: Boolean,
        val treasuryAddress: String?,
        val explanation: String
    )

    fun calculateBitcoinServiceFee(
        btcUsdPrice: Double,
        treasuryAddress: String?
    ): BitcoinServiceFeeQuote {
        val safePrice = if (btcUsdPrice > 0.0) btcUsdPrice else 90_000.0
        val exactSats = (APP_SERVICE_FEE_USD / safePrice) * 100_000_000.0
        val theoreticalSats = max(1L, ceil(exactSats).toLong())

        val validTreasury = treasuryAddress?.trim()?.takeIf {
            it.isNotEmpty() && BitcoinAddress.isValidMainnetAddress(it)
        }

        if (validTreasury == null) {
            return BitcoinServiceFeeQuote(
                btcUsdPrice = safePrice,
                theoreticalSats = theoreticalSats,
                onChainSats = 0L,
                appliedOnChain = false,
                treasuryAddress = null,
                explanation = "\$0.0001 USD (~$theoreticalSats sat) — configure a BTC treasury address in Settings (also subject to Bitcoin's 294-sat dust rule)"
            )
        }

        val treasuryDust = BitcoinAddress.parseMainnetAddress(validTreasury).scriptType.dustLimitSats
        return if (theoreticalSats >= treasuryDust) {
            BitcoinServiceFeeQuote(
                btcUsdPrice = safePrice,
                theoreticalSats = theoreticalSats,
                onChainSats = theoreticalSats,
                appliedOnChain = true,
                treasuryAddress = validTreasury,
                explanation = "\$0.0001 USD ($theoreticalSats sats) sent to treasury on-chain"
            )
        } else {
            // Strictly enforce Bitcoin's 294-sat dust rule so Mainnet nodes never reject the tx
            BitcoinServiceFeeQuote(
                btcUsdPrice = safePrice,
                theoreticalSats = theoreticalSats,
                onChainSats = 0L,
                appliedOnChain = false,
                treasuryAddress = validTreasury,
                explanation = "\$0.0001 USD (~$theoreticalSats sat) waived on-chain — below Bitcoin's $treasuryDust-sat dust limit (real miner fee still applies)"
            )
        }
    }

    fun calculateSolanaServiceFee(
        solUsdPrice: Double,
        treasuryAddress: String?,
        treasuryCurrentLamports: Long? = null
    ): SolanaServiceFeeQuote {
        val safePrice = if (solUsdPrice > 0.0) solUsdPrice else 180.0
        val exactLamports = (APP_SERVICE_FEE_USD / safePrice) * SolanaKeypair.LAMPORTS_PER_SOL.toDouble()
        val calculatedLamports = max(1L, ceil(exactLamports).toLong())

        val validTreasury = treasuryAddress?.trim()?.takeIf {
            it.isNotEmpty() && SolanaKeypair.isValidSolanaAddress(it)
        }

        if (validTreasury == null) {
            return SolanaServiceFeeQuote(
                solUsdPrice = safePrice,
                calculatedLamports = calculatedLamports,
                onChainLamports = 0L,
                appliedOnChain = false,
                treasuryAddress = null,
                explanation = "\$0.0001 USD ($calculatedLamports lamports) — configure a SOL treasury address in Settings to collect on-chain"
            )
        }

        // If we checked treasury on-chain and it holds 0 SOL, transferring < 890,880 lamports fails with InsufficientFundsForRent.
        if (treasuryCurrentLamports != null &&
            treasuryCurrentLamports == 0L &&
            calculatedLamports < SolanaKeypair.RENT_EXEMPT_MINIMUM_LAMPORTS
        ) {
            return SolanaServiceFeeQuote(
                solUsdPrice = safePrice,
                calculatedLamports = calculatedLamports,
                onChainLamports = 0L,
                appliedOnChain = false,
                treasuryAddress = validTreasury,
                explanation = "\$0.0001 USD ($calculatedLamports lamports) skipped — fund treasury with >= 0.000891 SOL once for Solana rent-exemption"
            )
        }

        return SolanaServiceFeeQuote(
            solUsdPrice = safePrice,
            calculatedLamports = calculatedLamports,
            onChainLamports = calculatedLamports,
            appliedOnChain = true,
            treasuryAddress = validTreasury,
            explanation = "\$0.0001 USD ($calculatedLamports lamports) included atomically in Solana transaction"
        )
    }
}
