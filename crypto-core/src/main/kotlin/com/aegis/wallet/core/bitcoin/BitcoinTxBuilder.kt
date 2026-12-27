package com.aegis.wallet.core.bitcoin

import com.aegis.wallet.core.crypto.HashUtils.hexToBytes
import com.aegis.wallet.core.fee.FeePolicy
import kotlin.math.ceil

/**
 * Real Bitcoin Mainnet SegWit (P2WPKH) transaction builder with UTXO coin selection,
 * exact vByte weight calculation, $0.0001 USD app service fee integration,
 * and strict Bitcoin 294-sat P2WPKH dust threshold enforcement.
 */
object BitcoinTxBuilder {

    data class BuiltBitcoinPlan(
        val unsignedTx: UnsignedBitcoinTx,
        val estimatedVBytes: Int,
        val minerFeeSats: Long,
        val feeRateSatPerVByte: Long,
        val recipientAmountSats: Long,
        val changeAmountSats: Long,
        val serviceFeeQuote: FeePolicy.BitcoinServiceFeeQuote
    )

    /**
     * Estimates virtual size (vBytes) for P2WPKH inputs + arbitrary mainnet outputs.
     */
    fun estimateVBytes(inputCount: Int, outputTypes: List<BitcoinAddress.ScriptType>): Int {
        // SegWit overhead: 4 version + 0.5 marker/flag + 1 in_count + 1 out_count + 4 locktime = 10.5 vB
        // Each P2WPKH input = 68 vB (41 non-witness bytes + 108/4 witness bytes = 68 vB exact)
        val outputsVBytes = outputTypes.sumOf { it.outputVBytes }
        return ceil(10.5 + inputCount * 68.0 + outputsVBytes).toInt()
    }

    /**
     * Calculates the exact maximum satoshis sendable (full UTXO sweep, no change output)
     * after deducting real SegWit miner fee and optional on-chain app service fee.
     */
    fun estimateMaxSendableSats(
        utxos: List<BitcoinUtxo>,
        recipientAddress: String?,
        feeRateSatPerVByte: Long,
        btcUsdPrice: Double,
        treasuryAddress: String?
    ): Long {
        if (utxos.isEmpty()) return 0L
        val safeRate = feeRateSatPerVByte.coerceAtLeast(1L)
        val recipientType = recipientAddress?.trim()?.takeIf { it.isNotEmpty() }?.let {
            runCatching { BitcoinAddress.parseMainnetAddress(it).scriptType }.getOrNull()
        } ?: BitcoinAddress.ScriptType.P2WPKH

        val svcQuote = FeePolicy.calculateBitcoinServiceFee(btcUsdPrice, treasuryAddress)
        val outputTypes = mutableListOf(recipientType)
        var serviceSats = 0L
        if (svcQuote.appliedOnChain && !svcQuote.treasuryAddress.isNullOrBlank()) {
            outputTypes.add(BitcoinAddress.parseMainnetAddress(svcQuote.treasuryAddress).scriptType)
            serviceSats = svcQuote.onChainSats
        }

        val totalUtxoSats = utxos.sumOf { it.valueSats }
        val vBytes = estimateVBytes(utxos.size, outputTypes)
        val minerFee = vBytes * safeRate
        val maxSats = totalUtxoSats - minerFee - serviceSats
        return if (maxSats >= recipientType.dustLimitSats) maxSats else 0L
    }

    fun buildTransaction(
        utxos: List<BitcoinUtxo>,
        accountIdentity: BitcoinAccountIdentity,
        recipientAddress: String,
        amountSats: Long,
        feeRateSatPerVByte: Long,
        btcUsdPrice: Double,
        treasuryAddress: String?
    ): BuiltBitcoinPlan {
        require(utxos.isNotEmpty()) { "No confirmed or spendable Bitcoin UTXOs available" }
        require(feeRateSatPerVByte >= 1L) { "Bitcoin mainnet fee rate must be at least 1 sat/vB" }

        val recipientParsed = BitcoinAddress.parseMainnetAddress(recipientAddress)
        require(amountSats >= recipientParsed.scriptType.dustLimitSats) {
            "Amount ($amountSats sats) is below Bitcoin dust limit (${recipientParsed.scriptType.dustLimitSats} sats for ${recipientParsed.scriptType.name})"
        }

        val serviceFeeQuote = FeePolicy.calculateBitcoinServiceFee(
            btcUsdPrice = btcUsdPrice,
            treasuryAddress = treasuryAddress
        )
        val treasuryParsed = if (serviceFeeQuote.appliedOnChain && !treasuryAddress.isNullOrBlank()) {
            BitcoinAddress.parseMainnetAddress(treasuryAddress)
        } else null

        val serviceFeeSats = if (treasuryParsed != null) serviceFeeQuote.onChainSats else 0L

        // Sort UTXOs descending (largest-first minimizes input count and fees)
        val sortedUtxos = utxos.sortedByDescending { it.valueSats }
        val selected = mutableListOf<BitcoinUtxo>()
        var selectedTotal = 0L

        val baseOutputTypes = mutableListOf(recipientParsed.scriptType)
        if (treasuryParsed != null) baseOutputTypes.add(treasuryParsed.scriptType)

        var finalFee = 0L
        var finalVBytes = 0
        var changeSats = 0L
        var hasChange = false

        for (utxo in sortedUtxos) {
            selected.add(utxo)
            selectedTotal += utxo.valueSats

            // First try with a P2WPKH change output
            val vBytesWithChange = estimateVBytes(selected.size, baseOutputTypes + BitcoinAddress.ScriptType.P2WPKH)
            val feeWithChange = vBytesWithChange * feeRateSatPerVByte
            val remainingWithChange = selectedTotal - amountSats - serviceFeeSats - feeWithChange

            if (remainingWithChange >= BitcoinAddress.DUST_P2WPKH_SATS) {
                finalVBytes = vBytesWithChange
                finalFee = feeWithChange
                changeSats = remainingWithChange
                hasChange = true
                break
            }

            // Otherwise check if exact / dust-absorbed without change output covers tx
            val vBytesNoChange = estimateVBytes(selected.size, baseOutputTypes)
            val feeNoChange = vBytesNoChange * feeRateSatPerVByte
            val remainingNoChange = selectedTotal - amountSats - serviceFeeSats - feeNoChange
            if (remainingNoChange >= 0L) {
                finalVBytes = vBytesNoChange
                // Any leftover < 294 sats is absorbed into miner fee (avoids rejected dust output)
                finalFee = feeNoChange + remainingNoChange
                changeSats = 0L
                hasChange = false
                break
            }
        }

        val totalNeeded = amountSats + serviceFeeSats + finalFee
        require(selectedTotal >= totalNeeded && finalFee > 0L) {
            val avail = sortedUtxos.sumOf { it.valueSats }
            val minVBytes = estimateVBytes(sortedUtxos.size, baseOutputTypes)
            val estFee = minVBytes * feeRateSatPerVByte
            "Insufficient BTC balance: available $avail sats, need at least ${amountSats + serviceFeeSats + estFee} sats (including ~$estFee sats miner fee at $feeRateSatPerVByte sat/vB)"
        }

        val masterFp = accountIdentity.masterFingerprintHex.hexToBytes()
        val txInputs = selected.map { utxo ->
            val (_, pubKey) = BitcoinSigner.deriveWatchOnlyAddress(
                accountIdentity.accountZpub,
                utxo.derivationChain,
                utxo.derivationIndex
            )
            BitcoinTxInput(
                txidHex = utxo.txid,
                vout = utxo.vout,
                sequence = 0xFFFFFFFDL,
                valueSats = utxo.valueSats,
                scriptPubKey = BitcoinAddress.p2wpkhScriptPubKeyFromPubKey(pubKey),
                compressedPubKey = pubKey,
                masterFingerprint = masterFp,
                derivationPath = BitcoinSigner.bip84PathElements(utxo.derivationChain, utxo.derivationIndex)
            )
        }

        val txOutputs = mutableListOf<BitcoinTxOutput>()
        txOutputs.add(
            BitcoinTxOutput(
                valueSats = amountSats,
                scriptPubKey = recipientParsed.scriptPubKey,
                label = "Recipient"
            )
        )
        if (treasuryParsed != null && serviceFeeSats >= treasuryParsed.scriptType.dustLimitSats) {
            txOutputs.add(
                BitcoinTxOutput(
                    valueSats = serviceFeeSats,
                    scriptPubKey = treasuryParsed.scriptPubKey,
                    label = "App Service Fee (\$0.0001 USD)"
                )
            )
        }
        if (hasChange && changeSats >= BitcoinAddress.DUST_P2WPKH_SATS) {
            val changePubKey = accountIdentity.changePubKeyHex0.hexToBytes()
            txOutputs.add(
                BitcoinTxOutput(
                    valueSats = changeSats,
                    scriptPubKey = BitcoinAddress.p2wpkhScriptPubKeyFromPubKey(changePubKey),
                    label = "Change (Your Wallet)",
                    changePubKey = changePubKey,
                    changeMasterFingerprint = masterFp,
                    changeDerivationPath = BitcoinSigner.bip84PathElements(1, 0)
                )
            )
        }

        return BuiltBitcoinPlan(
            unsignedTx = UnsignedBitcoinTx(version = 2, inputs = txInputs, outputs = txOutputs, lockTime = 0L),
            estimatedVBytes = finalVBytes,
            minerFeeSats = finalFee,
            feeRateSatPerVByte = feeRateSatPerVByte,
            recipientAmountSats = amountSats,
            changeAmountSats = changeSats,
            serviceFeeQuote = serviceFeeQuote
        )
    }
}
