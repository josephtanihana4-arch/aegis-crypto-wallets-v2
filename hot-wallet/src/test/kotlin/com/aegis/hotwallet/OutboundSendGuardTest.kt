package com.aegis.hotwallet

import com.aegis.hotwallet.network.OutboundSendGuard
import com.aegis.hotwallet.network.SendDecisionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboundSendGuardTest {
    @Test
    fun zeroBalanceIsDeniedForBtcAndSol() {
        val btcZero = OutboundSendGuard.evaluateBtcSend(availableSats = 0L, requestedSats = 10_000L, estimatedFeeSats = 500L)
        assertFalse(btcZero.approved)
        assertEquals(SendDecisionStatus.DENIED_ZERO_BALANCE, btcZero.status)

        val solZero = OutboundSendGuard.evaluateSolSend(availableLamports = 0L, requestedLamports = 100_000_000L, estimatedFeeLamports = 5_000L)
        assertFalse(solZero.approved)
        assertEquals(SendDecisionStatus.DENIED_ZERO_BALANCE, solZero.status)
    }

    @Test
    fun insufficientBalanceIsDeniedAndSufficientBalanceIsApproved() {
        val btcInsuff = OutboundSendGuard.evaluateBtcSend(availableSats = 5_000L, requestedSats = 5_000L, estimatedFeeSats = 500L)
        assertFalse(btcInsuff.approved)
        assertEquals(SendDecisionStatus.DENIED_INSUFFICIENT_BALANCE, btcInsuff.status)

        val btcOk = OutboundSendGuard.evaluateBtcSend(availableSats = 50_000L, requestedSats = 10_000L, estimatedFeeSats = 500L)
        assertTrue(btcOk.approved)
        assertEquals(SendDecisionStatus.APPROVED, btcOk.status)

        val solOk = OutboundSendGuard.evaluateSolSend(availableLamports = 500_000_000L, requestedLamports = 100_000_000L, estimatedFeeLamports = 5_000L)
        assertTrue(solOk.approved)
        assertEquals(SendDecisionStatus.APPROVED, solOk.status)
    }
}
