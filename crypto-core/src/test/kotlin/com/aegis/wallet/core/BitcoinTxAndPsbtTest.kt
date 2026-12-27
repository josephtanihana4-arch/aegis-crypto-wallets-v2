package com.aegis.wallet.core

import com.aegis.wallet.core.bitcoin.BitcoinAddress
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.bitcoin.BitcoinTxBuilder
import com.aegis.wallet.core.bitcoin.BitcoinTxInput
import com.aegis.wallet.core.bitcoin.BitcoinTxOutput
import com.aegis.wallet.core.bitcoin.BitcoinUtxo
import com.aegis.wallet.core.bitcoin.Psbt
import com.aegis.wallet.core.bitcoin.UnsignedBitcoinTx
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.crypto.HashUtils.hexToBytes
import com.aegis.wallet.core.crypto.HashUtils.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BitcoinTxAndPsbtTest {

    private val testMnemonic =
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun `BIP-143 official Native SegWit P2WPKH sighash specification test vector`() {
        // Official BIP-143 Native P2WPKH vector (https://github.com/bitcoin/bips/blob/master/bip-0143.mediawiki)
        // Raw wire outpoint hashes reversed to display big-endian txids:
        val txid0Display = "fff7f7881a8099afa6940d42d1e7f6362bec38171ea3edf433541db4e4ad969f".hexToBytes().reversedArray().toHex()
        val txid1Display = "ef51e1b804cc89d182d279655c3aa89e815b1b309fe287d9b2b55d57b90ec68a".hexToBytes().reversedArray().toHex()

        val tx = UnsignedBitcoinTx(
            version = 1,
            inputs = listOf(
                BitcoinTxInput(
                    txidHex = txid0Display,
                    vout = 0,
                    sequence = 0xFFFFFFEEL,
                    valueSats = 625_000_000L,
                    scriptPubKey = ByteArray(0)
                ),
                BitcoinTxInput(
                    txidHex = txid1Display,
                    vout = 1,
                    sequence = 0xFFFFFFFFL,
                    valueSats = 600_000_000L,
                    scriptPubKey = ByteArray(0)
                )
            ),
            outputs = listOf(
                BitcoinTxOutput(
                    valueSats = 112_340_000L,
                    scriptPubKey = "76a9148280b37df378db99f66f85c95a783a76ac7a6d5988ac".hexToBytes()
                ),
                BitcoinTxOutput(
                    valueSats = 223_450_000L,
                    scriptPubKey = "76a9143bde42dbee7e4dbe6a21b2d50ce2f0167faa815988ac".hexToBytes()
                )
            ),
            lockTime = 0x11L
        )

        val pubKeyHash = "1d0f172a0ecb48aee1be1f2687d2963ae33f71a1".hexToBytes()
        val sighash = BitcoinSigner.bip143SighashP2WPKH(tx, 1, pubKeyHash, BitcoinSigner.SIGHASH_ALL)
        assertEquals(
            "c37af31116d1b27caf68aae9e3ac82f1477929014d5b917657d0eb49478cb670",
            sighash.toHex()
        )

        // Also assert exact RFC 6979 low-S DER + SIGHASH_ALL signature from BIP-143!
        val privKey = "619c335025c7f4012e556c2a58b2506e30b8511b53ade95ea316fd8c3286feb9".hexToBytes()
        val pubKey = "025476c2e83188368da1ff3e292e7acafcdb3566bb0ad253f62fc70f07aeee6357".hexToBytes()
        val sig = BitcoinSigner.signEcdsaDerWithSighash(sighash, privKey, BitcoinSigner.SIGHASH_ALL)
        assertEquals(
            "304402203609e17b84f6a7d30c80bfa610b5b4542f32a8a0d5447a12fb1366d7f01cc44a0220573a954c4518331561406f90300e8f3358f51928d43c212a8caed02de67eebee01",
            sig.toHex()
        )
        assertTrue(BitcoinSigner.verifyEcdsaDerWithSighash(sighash, sig, pubKey))
    }

    @Test
    fun `Air-gapped PSBT end-to-end Hot build to Cold inspect and sign to Hot finalize`() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val identity = BitcoinSigner.deriveAccountIdentity(seed)

        val utxos = listOf(
            BitcoinUtxo(
                txid = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90",
                vout = 0,
                valueSats = 500_000L,
                confirmed = true,
                derivationChain = 0,
                derivationIndex = 0,
                address = identity.receiveAddress0
            )
        )

        val recipient = "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0"
        val treasury = "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"

        // At $95,000 BTC, $0.0001 USD is ~1 sat (< 294-sat dust limit) -> must be waived on-chain!
        val plan = BitcoinTxBuilder.buildTransaction(
            utxos = utxos,
            accountIdentity = identity,
            recipientAddress = recipient,
            amountSats = 100_000L,
            feeRateSatPerVByte = 10L,
            btcUsdPrice = 95_000.0,
            treasuryAddress = treasury
        )
        assertFalse(plan.serviceFeeQuote.appliedOnChain)
        assertEquals(0L, plan.serviceFeeQuote.onChainSats)
        assertEquals(2, plan.unsignedTx.outputs.size) // Recipient + Change (no dust treasury output)

        // Step 1 (Hot Wallet): create binary BIP-174 PSBT
        val unsignedPsbt = Psbt.createUnsignedPsbt(plan.unsignedTx)
        assertTrue(Psbt.toBase64(unsignedPsbt).startsWith("cHNidP"))

        // Step 2 (Cold Vault offline): inspect binary PSBT directly
        val inspection = Psbt.inspectForColdVault(unsignedPsbt, identity)
        assertEquals(1, inspection.inputCount)
        assertEquals(500_000L, inspection.totalInputSats)
        assertEquals(plan.minerFeeSats, inspection.minerFeeSats)
        assertTrue(inspection.allInputsBelongToVault)
        assertEquals(1, inspection.outputs.count { !it.isChangeToSelf })
        assertEquals(1, inspection.outputs.count { it.isChangeToSelf })
        assertEquals(recipient, inspection.outputs.first { !it.isChangeToSelf }.address)
        assertEquals(identity.changeAddress0, inspection.outputs.first { it.isChangeToSelf }.address)

        // Step 3 (Cold Vault offline): sign PSBT with decrypted seed
        val signedPsbt = Psbt.signPsbtOffline(unsignedPsbt, seed)

        // Step 4 (Hot Wallet): finalize & verify signature into raw SegWit tx hex
        val finalized = Psbt.finalizeToRawTx(signedPsbt)
        assertEquals(64, finalized.txid.length)
        assertTrue(finalized.rawHex.startsWith("020000000001")) // version 2 + segwit marker 00 + flag 01
        assertEquals(plan.minerFeeSats, finalized.feeSats)

        // Direct Hot Wallet signing must produce identical deterministic txid & raw hex (RFC 6979)!
        val directSigned = BitcoinSigner.signTransactionDirect(plan.unsignedTx, seed)
        assertEquals(finalized.txid, directSigned.txid)
        assertEquals(finalized.rawHex, directSigned.rawHex)
    }
}
