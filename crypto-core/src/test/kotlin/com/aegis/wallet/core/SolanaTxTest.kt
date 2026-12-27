package com.aegis.wallet.core

import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.fee.FeePolicy
import com.aegis.wallet.core.solana.SolanaKeypair
import com.aegis.wallet.core.solana.SolanaTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SolanaTxTest {

    private val testMnemonic =
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun `Solana atomic multi-instruction transfer with sub-cent treasury fee Cold inspect and sign verify wire`() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val senderKp = SolanaKeypair.deriveFromSeed(seed, 0)
        val recipientKp = SolanaKeypair.deriveFromSeed(seed, 1)
        val treasuryKp = SolanaKeypair.deriveFromSeed(seed, 2)

        // At $200/SOL, $0.0001 USD = 500 lamports!
        val feeQuote = FeePolicy.calculateSolanaServiceFee(
            solUsdPrice = 200.0,
            treasuryAddress = treasuryKp.addressBase58,
            treasuryCurrentLamports = 1_000_000L // pre-funded rent-exempt treasury
        )
        assertTrue(feeQuote.appliedOnChain)
        assertEquals(500L, feeQuote.onChainLamports)

        val dummyBlockhash = "4vJ9JU1bJJE96FWSJKvHsmmFADCg4gpZQff4P3bkLKi" // valid 32-byte Base58 blockhash
        val messageBytes = SolanaTransaction.buildTransferMessage(
            feePayerAddress = senderKp.addressBase58,
            recentBlockhashBase58 = dummyBlockhash,
            transfers = listOf(
                SolanaTransaction.TransferSpec(senderKp.addressBase58, recipientKp.addressBase58, 100_000_000L, "Recipient"),
                SolanaTransaction.TransferSpec(senderKp.addressBase58, treasuryKp.addressBase58, feeQuote.onChainLamports, "App Fee")
            )
        )

        // Cold Vault inspects raw binary Solana message offline
        val inspection = SolanaTransaction.inspectMessageForColdVault(messageBytes, senderKp.addressBase58)
        assertTrue(inspection.feePayerMatchesVault)
        assertFalse(inspection.hasUnknownProgramInstructions)
        assertEquals(2, inspection.transfers.size)
        assertEquals(100_000_000L, inspection.transfers[0].lamports)
        assertEquals(recipientKp.addressBase58, inspection.transfers[0].toAddress)
        assertEquals(500L, inspection.transfers[1].lamports)
        assertEquals(treasuryKp.addressBase58, inspection.transfers[1].toAddress)
        assertEquals(100_000_500L, inspection.totalOutflowLamports)
        assertEquals(5_000L, inspection.estimatedNetworkFeeLamports)

        // Cold Vault signs offline with Ed25519
        val signed = SolanaTransaction.signMessageToWireTx(messageBytes, seed, 0)
        assertTrue(signed.signatureBase58.length in 80..92)

        // Hot Wallet verifies complete wire transaction before broadcasting to Mainnet-Beta
        val (verifiedSig, verifiedMsg) = SolanaTransaction.verifySignedWireTx(signed.wireBytes)
        assertEquals(signed.signatureBase58, verifiedSig)
        assertEquals(1, verifiedMsg.numRequiredSignatures)
        assertEquals(2, verifiedMsg.instructions.size)

        senderKp.wipe()
        recipientKp.wipe()
        treasuryKp.wipe()
    }

    @Test
    fun `Solana service fee skips transfer when treasury has 0 SOL to prevent InsufficientFundsForRent`() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val treasuryAddr = SolanaKeypair.deriveAddressFromSeed(seed, 5)
        val quote = FeePolicy.calculateSolanaServiceFee(
            solUsdPrice = 200.0,
            treasuryAddress = treasuryAddr,
            treasuryCurrentLamports = 0L
        )
        assertFalse(quote.appliedOnChain)
        assertEquals(0L, quote.onChainLamports)
        assertEquals(500L, quote.calculatedLamports)
    }
}
