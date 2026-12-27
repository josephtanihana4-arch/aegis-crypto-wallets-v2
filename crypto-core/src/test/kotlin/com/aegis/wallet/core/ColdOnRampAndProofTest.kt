package com.aegis.wallet.core

import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.airgap.PaymentUriParser
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.crypto.Base58
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.solana.SolanaKeypair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColdOnRampAndProofTest {

    private val testMnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun coldOnRampPayloadEncodeDecodeAndEd25519ProofVerification() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val btc = BitcoinSigner.deriveAccountIdentity(seed)
        val solKp = SolanaKeypair.deriveFromSeed(seed, 0)

        val unsignedReq = AirGapProtocol.ColdOnRampRequestPayload(
            vaultLabel = "Aegis Cold Vault #1",
            btcMasterFingerprint = btc.masterFingerprintHex,
            btcAddress = btc.receiveAddress0,
            btcDerivationPath = "m/84'/0'/0'/0/0",
            solanaAddress = solKp.addressBase58,
            solanaDerivationPath = "m/44'/501'/0'/0'",
            targetAsset = "SOL",
            paymentMode = "FIAT_ON_RAMP",
            preferredProviderKey = "stripe",
            amountDecimal = "50.00",
            currency = "USD",
            pageTitle = "Cold Vault BTC & SOL Page",
            allowCustomAmount = true
        )

        val sigBytes = SolanaKeypair.signMessage(
            AirGapProtocol.canonicalOnRampMessageBytes(unsignedReq),
            solKp.privateSeed32
        )
        val signedReq = unsignedReq.copy(ed25519ProofSignatureBase58 = Base58.encode(sigBytes))

        assertTrue(AirGapProtocol.verifyColdOnRampProof(signedReq))

        // QR round-trip
        val qrText = AirGapProtocol.encodeColdOnRamp(signedReq)
        val decodedQr = AirGapProtocol.decodeText(qrText) as AirGapProtocol.DecodedPayload.ColdOnRampRequest
        assertEquals(signedReq, decodedQr.data)
        assertTrue(AirGapProtocol.verifyColdOnRampProof(decodedQr.data))

        // JSON file fallback round-trip
        val fileJson = AirGapProtocol.json.encodeToString(
            AirGapProtocol.ColdOnRampRequestPayload.serializer(),
            signedReq
        )
        val decodedFile = AirGapProtocol.decodeText(fileJson) as AirGapProtocol.DecodedPayload.ColdOnRampRequest
        assertEquals(signedReq, decodedFile.data)

        // Tamper detection: modifying BTC destination address invalidates Ed25519 proof
        val tampered = signedReq.copy(btcAddress = btc.changeAddress0)
        assertFalse(AirGapProtocol.verifyColdOnRampProof(tampered))
    }

    @Test
    fun bitcoinPersonalMessageProofSignAndVerifyOffline() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val challenge = "Aegis Cold Vault ownership proof for exchange whitelist #2026"
        val proof = BitcoinSigner.signPersonalMessage(challenge, seed, receiveIndex = 0)

        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", proof.address)
        assertTrue(BitcoinSigner.verifyPersonalMessage(challenge, proof.signatureDerHex, proof.publicKeyHex))
        assertFalse(BitcoinSigner.verifyPersonalMessage("tampered challenge", proof.signatureDerHex, proof.publicKeyHex))
    }

    @Test
    fun buildAndParseBip21AndSolanaPayPaymentRequestUris() {
        val btcAddr = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
        val solAddr = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"

        val btcUri = PaymentUriParser.buildBitcoinPaymentUri(btcAddr, "0.005", "Cold Vault", "Deposit")
        val parsedBtc = PaymentUriParser.parse(btcUri)
        assertEquals(PaymentUriParser.DetectedAsset.BTC, parsedBtc.asset)
        assertEquals(btcAddr, parsedBtc.address)
        assertEquals("0.005", parsedBtc.amountDecimal)
        assertEquals("Cold Vault", parsedBtc.label)
        assertEquals("Deposit", parsedBtc.memo)

        val solUri = PaymentUriParser.buildSolanaPayUri(solAddr, "1.25", "Cold SOL", "OnRamp")
        val parsedSol = PaymentUriParser.parse(solUri)
        assertEquals(PaymentUriParser.DetectedAsset.SOL, parsedSol.asset)
        assertEquals(solAddr, parsedSol.address)
        assertEquals("1.25", parsedSol.amountDecimal)
        assertEquals("Cold SOL", parsedSol.label)
        assertEquals("OnRamp", parsedSol.memo)
    }

    @Test
    fun coldOffRampPayloadEncodeDecodeAndEd25519ProofVerification() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val btc = BitcoinSigner.deriveAccountIdentity(seed)
        val solKp = SolanaKeypair.deriveFromSeed(seed, 0)

        val unsignedSell = AirGapProtocol.ColdOffRampRequestPayload(
            vaultLabel = "Aegis Cold Vault #1",
            btcMasterFingerprint = btc.masterFingerprintHex,
            btcAddress = btc.receiveAddress0,
            btcDerivationPath = "m/84'/0'/0'/0/0",
            solanaAddress = solKp.addressBase58,
            solanaDerivationPath = "m/44'/501'/0'/0'",
            sellAsset = "BTC",
            sellAmountCrypto = "0.01",
            fiatCurrency = "USD",
            fiatAmountTarget = "900.00",
            offRampMode = "FIAT_OFFRAMP_PROVIDER",
            preferredProviderKey = "transak"
        )
        val sig = SolanaKeypair.signMessage(
            AirGapProtocol.canonicalOffRampMessageBytes(unsignedSell),
            solKp.privateSeed32
        )
        val signedSell = unsignedSell.copy(ed25519ProofSignatureBase58 = Base58.encode(sig))
        assertTrue(AirGapProtocol.verifyColdOffRampProof(signedSell))

        val qr = AirGapProtocol.encodeColdOffRamp(signedSell)
        val decodedQr = AirGapProtocol.decodeText(qr) as AirGapProtocol.DecodedPayload.ColdOffRampRequest
        assertEquals(signedSell, decodedQr.data)
        assertTrue(AirGapProtocol.verifyColdOffRampProof(decodedQr.data))

        val fileJson = AirGapProtocol.json.encodeToString(
            AirGapProtocol.ColdOffRampRequestPayload.serializer(),
            signedSell
        )
        val decodedFile = AirGapProtocol.decodeText(fileJson) as AirGapProtocol.DecodedPayload.ColdOffRampRequest
        assertEquals(signedSell, decodedFile.data)

        // Tampering with sell amount invalidates proof
        assertFalse(AirGapProtocol.verifyColdOffRampProof(signedSell.copy(sellAmountCrypto = "9.99")))
    }
}
