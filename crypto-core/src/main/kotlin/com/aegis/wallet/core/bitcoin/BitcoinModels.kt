package com.aegis.wallet.core.bitcoin

import kotlinx.serialization.Serializable

@Serializable
data class BitcoinUtxo(
    val txid: String,
    val vout: Int,
    val valueSats: Long,
    val confirmed: Boolean = true,
    val derivationChain: Int = 0, // 0 = external receive, 1 = internal change
    val derivationIndex: Int = 0,
    val address: String = ""
)

@Serializable
data class BitcoinRecommendedFees(
    val fastestFee: Long,
    val halfHourFee: Long,
    val hourFee: Long,
    val economyFee: Long,
    val minimumFee: Long
)

data class BitcoinTxInput(
    val txidHex: String,         // Display big-endian txid
    val vout: Int,
    val sequence: Long = 0xFFFFFFFDL, // RBF enabled (BIP-125)
    val valueSats: Long,
    val scriptPubKey: ByteArray,
    val compressedPubKey: ByteArray? = null,
    val masterFingerprint: ByteArray? = null,
    val derivationPath: List<Long>? = null
)

data class BitcoinTxOutput(
    val valueSats: Long,
    val scriptPubKey: ByteArray,
    val label: String = "",
    val changePubKey: ByteArray? = null,
    val changeMasterFingerprint: ByteArray? = null,
    val changeDerivationPath: List<Long>? = null
)

data class UnsignedBitcoinTx(
    val version: Int = 2,
    val inputs: List<BitcoinTxInput>,
    val outputs: List<BitcoinTxOutput>,
    val lockTime: Long = 0L
)

data class SignedBitcoinTx(
    val txid: String,
    val rawHex: String,
    val vsize: Int,
    val weight: Int,
    val feeSats: Long
)

data class BitcoinAccountIdentity(
    val masterFingerprintHex: String,
    val accountZpub: String,
    val receiveAddress0: String,
    val receivePubKeyHex0: String,
    val changeAddress0: String,
    val changePubKeyHex0: String
)
