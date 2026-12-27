package com.aegis.wallet.core

import com.aegis.wallet.core.airgap.PaymentUriParser
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.bitcoin.BitcoinTxBuilder
import com.aegis.wallet.core.bitcoin.BitcoinUtxo
import com.aegis.wallet.core.bitcoin.Psbt
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.solana.SolanaKeypair
import com.aegis.wallet.core.solana.SolanaTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiAddressAndPaymentUriTest {

    private val testMnemonic =
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun `BIP-21 Bitcoin and Solana Pay URI parsing auto-extracts address amount and label`() {
        val btc = PaymentUriParser.parse("bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.0025&label=Alice%20BTC")
        assertEquals(PaymentUriParser.DetectedAsset.BTC, btc.asset)
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", btc.address)
        assertEquals("0.0025", btc.amountDecimal)
        assertEquals("Alice BTC", btc.label)

        val sol = PaymentUriParser.parse("solana:HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk?amount=1.5&label=Bob%20SOL")
        assertEquals(PaymentUriParser.DetectedAsset.SOL, sol.asset)
        assertEquals("HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", sol.address)
        assertEquals("1.5", sol.amountDecimal)
        assertEquals("Bob SOL", sol.label)

        val plainBtc = PaymentUriParser.parse("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0")
        assertEquals(PaymentUriParser.DetectedAsset.BTC, plainBtc.asset)
    }

    @Test
    fun `Bitcoin MAX sweep spends UTXOs across multiple derived BIP-84 indices and Cold Vault signs both`() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val identity = BitcoinSigner.deriveAccountIdentity(seed)
        val (addr0, _) = BitcoinSigner.deriveWatchOnlyAddress(identity.accountZpub, 0, 0)
        val (addr3, _) = BitcoinSigner.deriveWatchOnlyAddress(identity.accountZpub, 0, 3)

        val utxos = listOf(
            BitcoinUtxo(
                txid = "1111111111111111111111111111111111111111111111111111111111111111",
                vout = 0,
                valueSats = 150_000L,
                confirmed = true,
                derivationChain = 0,
                derivationIndex = 0,
                address = addr0
            ),
            BitcoinUtxo(
                txid = "2222222222222222222222222222222222222222222222222222222222222222",
                vout = 1,
                valueSats = 250_000L,
                confirmed = true,
                derivationChain = 0,
                derivationIndex = 3,
                address = addr3
            )
        )

        val recipient = "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"
        val maxSats = BitcoinTxBuilder.estimateMaxSendableSats(
            utxos = utxos,
            recipientAddress = recipient,
            feeRateSatPerVByte = 5L,
            btcUsdPrice = 90_000.0,
            treasuryAddress = null
        )
        assertTrue(maxSats in 398_000L..399_999L)

        val plan = BitcoinTxBuilder.buildTransaction(
            utxos = utxos,
            accountIdentity = identity,
            recipientAddress = recipient,
            amountSats = maxSats,
            feeRateSatPerVByte = 5L,
            btcUsdPrice = 90_000.0,
            treasuryAddress = null
        )
        assertEquals(2, plan.unsignedTx.inputs.size)
        assertEquals(1, plan.unsignedTx.outputs.size) // Clean sweep: zero change output!
        assertEquals(0L, plan.changeAmountSats)

        val unsignedPsbt = Psbt.createUnsignedPsbt(plan.unsignedTx)
        val inspected = Psbt.inspectForColdVault(unsignedPsbt, identity)
        assertTrue(inspected.allInputsBelongToVault)
        assertEquals(2, inspected.inputCount)

        val signedPsbt = Psbt.signPsbtOffline(unsignedPsbt, seed)
        val finalized = Psbt.finalizeToRawTx(signedPsbt)
        assertEquals(400_000L - maxSats, finalized.feeSats)
    }

    @Test
    fun `Solana multi-account derivation and Cold Vault auto-match signing for account index 2`() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val acct0 = SolanaKeypair.deriveAddressFromSeed(seed, 0)
        val acct2 = SolanaKeypair.deriveAddressFromSeed(seed, 2)
        val recipient = SolanaKeypair.deriveAddressFromSeed(seed, 5)
        assertTrue(acct0 != acct2)

        val msg = SolanaTransaction.buildTransferMessage(
            feePayerAddress = acct2,
            recentBlockhashBase58 = "4vJ9JU1bJJE96FWSJKvHsmmFADCg4gpZQff4P3bkLKi",
            transfers = listOf(SolanaTransaction.TransferSpec(acct2, recipient, 50_000_000L))
        )

        val inspection = SolanaTransaction.inspectMessageForColdVault(
            msg,
            mapOf(0 to acct0, 2 to acct2)
        )
        assertTrue(inspection.feePayerMatchesVault)
        assertEquals(2, inspection.matchedAccountIndex)

        val signed = SolanaTransaction.signMessageAutoMatchAccount(msg, seed, preferredIndex = inspection.matchedAccountIndex)
        val (sig, parsed) = SolanaTransaction.verifySignedWireTx(signed.wireBytes)
        assertEquals(signed.signatureBase58, sig)
        assertEquals(1, parsed.instructions.size)
    }
}
