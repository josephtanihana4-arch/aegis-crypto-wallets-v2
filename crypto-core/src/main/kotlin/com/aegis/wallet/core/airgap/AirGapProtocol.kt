package com.aegis.wallet.core.airgap

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64

/**
 * Air-gapped QR code and offline file (.psbt / .soltx.json / .aegis-watch.json) interchange protocol
 * between the online Hot Wallet APK and the strictly offline Cold Vault APK.
 */
object AirGapProtocol {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val compactJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    const val PREFIX_WATCH_PAIR = "AEGIS-PAIR:"
    const val PREFIX_BTC_PSBT_UNSIGNED = "AEGIS-PSBT-U:"
    const val PREFIX_BTC_PSBT_SIGNED = "AEGIS-PSBT-S:"
    const val PREFIX_SOL_TX_UNSIGNED = "AEGIS-SOL-U:"
    const val PREFIX_SOL_TX_SIGNED = "AEGIS-SOL-S:"
    private const val FRAME_PREFIX = "AEGISF:"
    private const val MAX_SINGLE_QR_CHARS = 700
    private const val CHUNK_SIZE_CHARS = 520

    @Serializable
    data class SolanaPublicAccount(
        val accountIndex: Int,
        val address: String,
        val label: String = "SOL Account #$accountIndex"
    )

    @Serializable
    data class WatchOnlyPairingPayload(
        val version: Int = 2,
        val network: String = "mainnet",
        val label: String = "Cold Vault",
        val btcMasterFingerprint: String,
        val btcAccountZpub: String,
        val btcReceiveAddress0: String,
        val btcReceivePubKeyHex0: String,
        val btcChangeAddress0: String,
        val btcChangePubKeyHex0: String,
        val solanaAddress: String,
        val btcReceiveCount: Int = 1,
        val solanaAccounts: List<SolanaPublicAccount> = emptyList()
    ) {
        fun resolvedSolanaAccounts(): List<SolanaPublicAccount> {
            return if (solanaAccounts.isNotEmpty()) {
                solanaAccounts
            } else {
                listOf(SolanaPublicAccount(0, solanaAddress, "SOL Account #0"))
            }
        }
    }

    @Serializable
    data class SolanaAirGapPayload(
        val version: Int = 1,
        val network: String = "mainnet-beta",
        val signed: Boolean,
        val payloadBase64: String, // Unsigned: raw Solana Message bytes; Signed: full Solana wire tx bytes
        val feePayerAddress: String = "",
        val serviceFeeNote: String = ""
    )

    sealed class DecodedPayload {
        data class WatchPairing(val data: WatchOnlyPairingPayload) : DecodedPayload()
        data class UnsignedBitcoinPsbt(val psbtBytes: ByteArray) : DecodedPayload()
        data class SignedBitcoinPsbt(val psbtBytes: ByteArray) : DecodedPayload()
        data class UnsignedSolanaTx(val messageBytes: ByteArray, val meta: SolanaAirGapPayload) : DecodedPayload()
        data class SignedSolanaTx(val wireBytes: ByteArray, val meta: SolanaAirGapPayload) : DecodedPayload()
    }

    fun encodeWatchPairing(payload: WatchOnlyPairingPayload): String {
        return PREFIX_WATCH_PAIR + compactJson.encodeToString(payload)
    }

    fun encodeUnsignedPsbt(psbtBytes: ByteArray): String {
        return PREFIX_BTC_PSBT_UNSIGNED + Base64.getEncoder().encodeToString(psbtBytes)
    }

    fun encodeSignedPsbt(psbtBytes: ByteArray): String {
        return PREFIX_BTC_PSBT_SIGNED + Base64.getEncoder().encodeToString(psbtBytes)
    }

    fun encodeUnsignedSolana(messageBytes: ByteArray, feePayerAddress: String, serviceFeeNote: String = ""): String {
        val obj = SolanaAirGapPayload(
            signed = false,
            payloadBase64 = Base64.getEncoder().encodeToString(messageBytes),
            feePayerAddress = feePayerAddress,
            serviceFeeNote = serviceFeeNote
        )
        return PREFIX_SOL_TX_UNSIGNED + compactJson.encodeToString(obj)
    }

    fun encodeSignedSolana(wireBytes: ByteArray, feePayerAddress: String): String {
        val obj = SolanaAirGapPayload(
            signed = true,
            payloadBase64 = Base64.getEncoder().encodeToString(wireBytes),
            feePayerAddress = feePayerAddress
        )
        return PREFIX_SOL_TX_SIGNED + compactJson.encodeToString(obj)
    }

    /**
     * Decodes a QR string or offline file text (supports raw Base64 PSBT, binary PSBT magic,
     * JSON pairing file, JSON Solana tx file, or AEGIS-* prefixed payloads).
     */
    fun decodeText(rawInput: String): DecodedPayload {
        val text = rawInput.trim()
        return when {
            text.startsWith(PREFIX_WATCH_PAIR) -> {
                val payload = json.decodeFromString<WatchOnlyPairingPayload>(text.removePrefix(PREFIX_WATCH_PAIR))
                DecodedPayload.WatchPairing(payload)
            }
            text.startsWith(PREFIX_BTC_PSBT_UNSIGNED) -> {
                val bytes = Base64.getDecoder().decode(text.removePrefix(PREFIX_BTC_PSBT_UNSIGNED).trim())
                DecodedPayload.UnsignedBitcoinPsbt(bytes)
            }
            text.startsWith(PREFIX_BTC_PSBT_SIGNED) -> {
                val bytes = Base64.getDecoder().decode(text.removePrefix(PREFIX_BTC_PSBT_SIGNED).trim())
                DecodedPayload.SignedBitcoinPsbt(bytes)
            }
            text.startsWith(PREFIX_SOL_TX_UNSIGNED) -> {
                val meta = json.decodeFromString<SolanaAirGapPayload>(text.removePrefix(PREFIX_SOL_TX_UNSIGNED))
                DecodedPayload.UnsignedSolanaTx(Base64.getDecoder().decode(meta.payloadBase64), meta)
            }
            text.startsWith(PREFIX_SOL_TX_SIGNED) -> {
                val meta = json.decodeFromString<SolanaAirGapPayload>(text.removePrefix(PREFIX_SOL_TX_SIGNED))
                DecodedPayload.SignedSolanaTx(Base64.getDecoder().decode(meta.payloadBase64), meta)
            }
            text.startsWith("{") -> {
                // Plain JSON file fallback (.json)
                if (text.contains("btcAccountZpub")) {
                    DecodedPayload.WatchPairing(json.decodeFromString(text))
                } else {
                    val meta = json.decodeFromString<SolanaAirGapPayload>(text)
                    val bytes = Base64.getDecoder().decode(meta.payloadBase64)
                    if (meta.signed) DecodedPayload.SignedSolanaTx(bytes, meta)
                    else DecodedPayload.UnsignedSolanaTx(bytes, meta)
                }
            }
            text.startsWith("cHNidP") -> {
                // Standard Base64-encoded BIP-174 PSBT ("psbt\xff" in base64 starts with "cHNidP")
                val bytes = Base64.getDecoder().decode(text)
                DecodedPayload.UnsignedBitcoinPsbt(bytes)
            }
            else -> throw IllegalArgumentException("Unrecognized air-gap payload format")
        }
    }

    /**
     * Splits large payloads (e.g., multi-input PSBTs) into animated multi-frame QR chunks.
     * Small payloads return a single-element list with zero wrapper overhead.
     */
    fun toQrFrames(payload: String): List<String> {
        if (payload.length <= MAX_SINGLE_QR_CHARS) return listOf(payload)
        val chunks = payload.chunked(CHUNK_SIZE_CHARS)
        val total = chunks.size
        return chunks.mapIndexed { idx, chunk ->
            "$FRAME_PREFIX${idx + 1}/$total:$chunk"
        }
    }

    /**
     * Stateful collector for scanning single-frame or multi-frame animated QR codes in any order.
     */
    class MultiFrameQrCollector {
        private var totalFrames: Int = 0
        private val collected = mutableMapOf<Int, String>()

        data class Progress(
            val receivedCount: Int,
            val totalCount: Int,
            val completedPayload: String?
        )

        fun reset() {
            totalFrames = 0
            collected.clear()
        }

        fun feed(scannedText: String): Progress {
            val trimmed = scannedText.trim()
            if (!trimmed.startsWith(FRAME_PREFIX)) {
                reset()
                return Progress(1, 1, trimmed)
            }
            val rest = trimmed.removePrefix(FRAME_PREFIX)
            val colonIdx = rest.indexOf(':')
            require(colonIdx > 0) { "Malformed multi-frame QR header" }
            val header = rest.substring(0, colonIdx)
            val body = rest.substring(colonIdx + 1)
            val parts = header.split('/')
            require(parts.size == 2) { "Malformed multi-frame QR index" }
            val index = parts[0].toInt()
            val total = parts[1].toInt()
            require(index in 1..total && total in 2..99) { "Invalid multi-frame QR bounds: $index/$total" }

            if (totalFrames != total) {
                reset()
                totalFrames = total
            }
            collected[index] = body

            return if (collected.size == totalFrames) {
                val assembled = (1..totalFrames).joinToString("") { collected.getValue(it) }
                Progress(totalFrames, totalFrames, assembled)
            } else {
                Progress(collected.size, totalFrames, null)
            }
        }
    }
}
