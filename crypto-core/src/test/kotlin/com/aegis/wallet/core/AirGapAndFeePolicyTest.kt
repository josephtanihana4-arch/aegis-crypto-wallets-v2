package com.aegis.wallet.core

import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.crypto.AesVaultCrypto
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.solana.SolanaKeypair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirGapAndFeePolicyTest {

    @Test
    fun `Multi-frame QR chunking and out-of-order reassembly round-trip`() {
        val largePayload = "AEGIS-PSBT-U:" + "A".repeat(1850)
        val frames = AirGapProtocol.toQrFrames(largePayload)
        assertTrue(frames.size >= 4)

        val collector = AirGapProtocol.MultiFrameQrCollector()
        // Feed frames in reverse order to simulate scanning animated QR mid-loop
        val reversed = frames.reversed()
        for (i in 0 until reversed.size - 1) {
            val progress = collector.feed(reversed[i])
            assertNull(progress.completedPayload)
            assertEquals(i + 1, progress.receivedCount)
            assertEquals(frames.size, progress.totalCount)
        }
        val done = collector.feed(reversed.last())
        assertEquals(largePayload, done.completedPayload)
    }

    @Test
    fun `Watch-only Cold Vault pairing payload encodes and decodes cleanly`() {
        val seed = Bip39.mnemonicToSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about")
        val btc = BitcoinSigner.deriveAccountIdentity(seed)
        val sol = SolanaKeypair.deriveAddressFromSeed(seed)
        val pairing = AirGapProtocol.WatchOnlyPairingPayload(
            label = "My Offline Vault",
            btcMasterFingerprint = btc.masterFingerprintHex,
            btcAccountZpub = btc.accountZpub,
            btcReceiveAddress0 = btc.receiveAddress0,
            btcReceivePubKeyHex0 = btc.receivePubKeyHex0,
            btcChangeAddress0 = btc.changeAddress0,
            btcChangePubKeyHex0 = btc.changePubKeyHex0,
            solanaAddress = sol
        )
        val encoded = AirGapProtocol.encodeWatchPairing(pairing)
        val decoded = AirGapProtocol.decodeText(encoded) as AirGapProtocol.DecodedPayload.WatchPairing
        assertEquals(pairing, decoded.data)
    }

    @Test
    fun `AES-256-GCM vault encrypts and decrypts with PIN and rejects wrong PIN`() {
        val secret = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
            .toByteArray(Charsets.UTF_8)
        val encrypted = AesVaultCrypto.encrypt(secret, "847291", iterations = 10_000)
        val decrypted = AesVaultCrypto.decrypt(encrypted, "847291")
        assertEquals(String(secret), String(decrypted))

        var failed = false
        try {
            AesVaultCrypto.decrypt(encrypted, "000000")
        } catch (_: SecurityException) {
            failed = true
        }
        assertTrue("Wrong PIN must throw SecurityException", failed)
    }
}
