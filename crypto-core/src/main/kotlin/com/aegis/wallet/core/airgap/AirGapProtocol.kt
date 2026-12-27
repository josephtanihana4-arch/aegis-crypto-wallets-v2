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
    const val PREFIX_COLD_ONRAMP = "AEGIS-ONRAMP:"
    const val PREFIX_COLD_OFFRAMP = "AEGIS-OFFRAMP:"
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

    /**
     * Air-gapped Cold Vault On-Ramp & Payment Page Handoff Request.
     * Generated 100% offline inside Aegis Cold Vault (zero internet permission) and scanned
     * by Aegis Hot Wallet to launch real live PayMeGate Fiat On-Ramp services, Crypto Checkout
     * WebView, or Hosted BTC/SOL Payment Pages settling directly to the Cold Vault's verified addresses.
     */
    @Serializable
    data class ColdOnRampRequestPayload(
        val version: Int = 1,
        val vaultLabel: String = "Aegis Cold Vault",
        val btcMasterFingerprint: String = "",
        val btcAddress: String,
        val btcDerivationPath: String = "m/84'/0'/0'/0/0",
        val solanaAddress: String,
        val solanaDerivationPath: String = "m/44'/501'/0'/0'",
        val targetAsset: String = "SOL", // "BTC" or "SOL"
        val paymentMode: String = "FIAT_ON_RAMP", // "FIAT_ON_RAMP", "CRYPTO_BTC_SOL", "BOTH", "CREATE_PAGE"
        val preferredProviderKey: String = "", // "" (all fiat), "stripe", "coinbase", "applepay", "crypto", "*"
        val amountDecimal: String = "25.00",
        val currency: String = "USD",
        val pageTitle: String = "",
        val allowCustomAmount: Boolean = true,
        val ed25519ProofSignatureBase58: String = ""
    )

    /**
     * Air-gapped Cold Vault Off-Ramp (Sell Crypto) Handoff Request.
     * Generated 100% offline inside Aegis Cold Vault (zero internet permission) and scanned
     * by Aegis Hot Wallet to launch live Off-Ramp Sell WebViews (Transak, MoonPay, Banxa,
     * Ramp, Guardarian, Paybis) or PayMeGate Crypto Sell/Settlement Checkout.
     */
    @Serializable
    data class ColdOffRampRequestPayload(
        val version: Int = 1,
        val vaultLabel: String = "Aegis Cold Vault",
        val btcMasterFingerprint: String = "",
        val btcAddress: String,
        val btcDerivationPath: String = "m/84'/0'/0'/0/0",
        val solanaAddress: String,
        val solanaDerivationPath: String = "m/44'/501'/0'/0'",
        val sellAsset: String = "BTC", // "BTC" or "SOL"
        val sellAmountCrypto: String = "", // optional exact BTC or SOL amount
        val fiatCurrency: String = "USD",
        val fiatAmountTarget: String = "100.00",
        val offRampMode: String = "FIAT_OFFRAMP_PROVIDER", // "FIAT_OFFRAMP_PROVIDER" or "PAYMEGATE_CRYPTO_ORDER"
        val preferredProviderKey: String = "transak", // "transak", "moonpay", "banxa", "ramp", "guardarian", "paybis", "paymegate_crypto"
        val ed25519ProofSignatureBase58: String = ""
    )

    sealed class DecodedPayload {
        data class WatchPairing(val data: WatchOnlyPairingPayload) : DecodedPayload()
        data class UnsignedBitcoinPsbt(val psbtBytes: ByteArray) : DecodedPayload()
        data class SignedBitcoinPsbt(val psbtBytes: ByteArray) : DecodedPayload()
        data class UnsignedSolanaTx(val messageBytes: ByteArray, val meta: SolanaAirGapPayload) : DecodedPayload()
        data class SignedSolanaTx(val wireBytes: ByteArray, val meta: SolanaAirGapPayload) : DecodedPayload()
        data class ColdOnRampRequest(val data: ColdOnRampRequestPayload) : DecodedPayload()
        data class ColdOffRampRequest(val data: ColdOffRampRequestPayload) : DecodedPayload()
    }

    fun encodeWatchPairing(payload: WatchOnlyPairingPayload): String {
        return PREFIX_WATCH_PAIR + compactJson.encodeToString(payload)
    }

    fun encodeColdOnRamp(payload: ColdOnRampRequestPayload): String {
        return PREFIX_COLD_ONRAMP + compactJson.encodeToString(payload)
    }

    fun encodeColdOffRamp(payload: ColdOffRampRequestPayload): String {
        return PREFIX_COLD_OFFRAMP + compactJson.encodeToString(payload)
    }

    fun canonicalOnRampMessageBytes(payload: ColdOnRampRequestPayload): ByteArray {
        val canonical = listOf(
            "AEGIS_COLD_ONRAMP_V1",
            payload.btcMasterFingerprint.lowercase(),
            payload.btcAddress.trim(),
            payload.solanaAddress.trim(),
            payload.targetAsset.uppercase(),
            payload.paymentMode.uppercase(),
            payload.preferredProviderKey.lowercase(),
            payload.amountDecimal.trim(),
            payload.currency.uppercase(),
            payload.pageTitle.trim()
        ).joinToString("|")
        return canonical.toByteArray(Charsets.UTF_8)
    }

    fun canonicalOffRampMessageBytes(payload: ColdOffRampRequestPayload): ByteArray {
        val canonical = listOf(
            "AEGIS_COLD_OFFRAMP_V1",
            payload.btcMasterFingerprint.lowercase(),
            payload.btcAddress.trim(),
            payload.solanaAddress.trim(),
            payload.sellAsset.uppercase(),
            payload.sellAmountCrypto.trim(),
            payload.fiatCurrency.uppercase(),
            payload.fiatAmountTarget.trim(),
            payload.offRampMode.uppercase(),
            payload.preferredProviderKey.lowercase()
        ).joinToString("|")
        return canonical.toByteArray(Charsets.UTF_8)
    }

    /**
     * Verifies the optional offline Ed25519 Cold Vault ownership signature on a Cold On-Ramp Request.
     * Returns true ONLY when a valid cryptographic signature matching [ColdOnRampRequestPayload.solanaAddress] is present.
     */
    fun verifyColdOnRampProof(payload: ColdOnRampRequestPayload): Boolean {
        val sigText = payload.ed25519ProofSignatureBase58.trim()
        if (sigText.isEmpty()) return false
        return runCatching {
            val pubKey32 = com.aegis.wallet.core.solana.SolanaKeypair.decodePublicKey(payload.solanaAddress)
            val sig64 = com.aegis.wallet.core.crypto.Base58.decode(sigText)
            com.aegis.wallet.core.solana.SolanaKeypair.verifySignature(
                canonicalOnRampMessageBytes(payload),
                sig64,
                pubKey32
            )
        }.getOrDefault(false)
    }

    /**
     * Verifies the optional offline Ed25519 Cold Vault ownership signature on a Cold Off-Ramp Request.
     */
    fun verifyColdOffRampProof(payload: ColdOffRampRequestPayload): Boolean {
        val sigText = payload.ed25519ProofSignatureBase58.trim()
        if (sigText.isEmpty()) return false
        return runCatching {
            val pubKey32 = com.aegis.wallet.core.solana.SolanaKeypair.decodePublicKey(payload.solanaAddress)
            val sig64 = com.aegis.wallet.core.crypto.Base58.decode(sigText)
            com.aegis.wallet.core.solana.SolanaKeypair.verifySignature(
                canonicalOffRampMessageBytes(payload),
                sig64,
                pubKey32
            )
        }.getOrDefault(false)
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
     * JSON pairing file, JSON on-ramp/off-ramp handoff file, JSON Solana tx file, or AEGIS-* prefixed payloads).
     */
    fun decodeText(rawInput: String): DecodedPayload {
        val text = rawInput.trim()
        return when {
            text.startsWith(PREFIX_WATCH_PAIR) -> {
                val payload = json.decodeFromString<WatchOnlyPairingPayload>(text.removePrefix(PREFIX_WATCH_PAIR))
                DecodedPayload.WatchPairing(payload)
            }
            text.startsWith(PREFIX_COLD_ONRAMP) -> {
                val payload = json.decodeFromString<ColdOnRampRequestPayload>(text.removePrefix(PREFIX_COLD_ONRAMP))
                DecodedPayload.ColdOnRampRequest(payload)
            }
            text.startsWith(PREFIX_COLD_OFFRAMP) -> {
                val payload = json.decodeFromString<ColdOffRampRequestPayload>(text.removePrefix(PREFIX_COLD_OFFRAMP))
                DecodedPayload.ColdOffRampRequest(payload)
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
                when {
                    text.contains("btcAccountZpub") -> {
                        DecodedPayload.WatchPairing(json.decodeFromString(text))
                    }
                    text.contains("offRampMode") && text.contains("sellAsset") -> {
                        DecodedPayload.ColdOffRampRequest(json.decodeFromString(text))
                    }
                    text.contains("paymentMode") && text.contains("btcAddress") -> {
                        DecodedPayload.ColdOnRampRequest(json.decodeFromString(text))
                    }
                    else -> {
                        val meta = json.decodeFromString<SolanaAirGapPayload>(text)
                        val bytes = Base64.getDecoder().decode(meta.payloadBase64)
                        if (meta.signed) DecodedPayload.SignedSolanaTx(bytes, meta)
                        else DecodedPayload.UnsignedSolanaTx(bytes, meta)
                    }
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
