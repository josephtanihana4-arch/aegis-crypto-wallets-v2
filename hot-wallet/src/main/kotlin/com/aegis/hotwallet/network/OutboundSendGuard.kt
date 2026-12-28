package com.aegis.hotwallet.network

import java.util.Locale

/**
 * Live outbound crypto send approval/denial guard (zero simulation).
 * Evaluates real mainnet wallet balances before any BTC or SOL outbound transaction is signed or broadcast:
 * - 0 balance -> DENIED
 * - Insufficient balance (amount + network fee > available) -> DENIED
 * - Sufficient balance -> APPROVED
 */
enum class SendDecisionStatus {
    APPROVED,
    DENIED_ZERO_BALANCE,
    DENIED_INSUFFICIENT_BALANCE,
    DENIED_INVALID_AMOUNT
}

data class SendApprovalResult(
    val approved: Boolean,
    val status: SendDecisionStatus,
    val message: String
)

object OutboundSendGuard {
    fun evaluateBtcSend(
        availableSats: Long,
        requestedSats: Long,
        estimatedFeeSats: Long
    ): SendApprovalResult {
        if (requestedSats <= 0L) {
            return SendApprovalResult(
                approved = false,
                status = SendDecisionStatus.DENIED_INVALID_AMOUNT,
                message = "SEND DENIED: BTC amount must be greater than 0."
            )
        }
        if (availableSats <= 0L) {
            return SendApprovalResult(
                approved = false,
                status = SendDecisionStatus.DENIED_ZERO_BALANCE,
                message = "SEND DENIED: 0 BTC balance in wallet — receive BTC before sending outbound."
            )
        }
        val totalNeeded = requestedSats + estimatedFeeSats.coerceAtLeast(0L)
        if (totalNeeded > availableSats) {
            val needBtc = String.format(Locale.US, "%.8f", totalNeeded / 100_000_000.0)
            val availBtc = String.format(Locale.US, "%.8f", availableSats / 100_000_000.0)
            return SendApprovalResult(
                approved = false,
                status = SendDecisionStatus.DENIED_INSUFFICIENT_BALANCE,
                message = "SEND DENIED: Insufficient BTC balance (need $needBtc BTC incl. fee, available $availBtc BTC)."
            )
        }
        return SendApprovalResult(
            approved = true,
            status = SendDecisionStatus.APPROVED,
            message = "SEND APPROVED: Live BTC balance verified."
        )
    }

    fun evaluateSolSend(
        availableLamports: Long,
        requestedLamports: Long,
        estimatedFeeLamports: Long
    ): SendApprovalResult {
        if (requestedLamports <= 0L) {
            return SendApprovalResult(
                approved = false,
                status = SendDecisionStatus.DENIED_INVALID_AMOUNT,
                message = "SEND DENIED: SOL amount must be greater than 0."
            )
        }
        if (availableLamports <= 0L) {
            return SendApprovalResult(
                approved = false,
                status = SendDecisionStatus.DENIED_ZERO_BALANCE,
                message = "SEND DENIED: 0 SOL balance in wallet — receive SOL before sending outbound."
            )
        }
        val totalNeeded = requestedLamports + estimatedFeeLamports.coerceAtLeast(0L)
        if (totalNeeded > availableLamports) {
            val needSol = String.format(Locale.US, "%.6f", totalNeeded / 1_000_000_000.0)
            val availSol = String.format(Locale.US, "%.6f", availableLamports / 1_000_000_000.0)
            return SendApprovalResult(
                approved = false,
                status = SendDecisionStatus.DENIED_INSUFFICIENT_BALANCE,
                message = "SEND DENIED: Insufficient SOL balance (need $needSol SOL incl. fee, available $availSol SOL)."
            )
        }
        return SendApprovalResult(
            approved = true,
            status = SendDecisionStatus.APPROVED,
            message = "SEND APPROVED: Live SOL balance verified."
        )
    }
}
