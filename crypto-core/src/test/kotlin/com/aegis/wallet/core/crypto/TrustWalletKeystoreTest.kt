package com.aegis.wallet.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustWalletKeystoreTest {

    @Test
    fun roundTripEncryptAndDecryptTrustWalletV3() {
        val mnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val password = "AegisStrongPassword2026!"
        val json = TrustWalletKeystore.encryptToTrustWalletJson(
            mnemonic = mnemonic,
            password = password,
            walletName = "Main_Wallet_1",
            btcAddress = "bc1qtestaddress",
            solAddress = "So11111111111111111111111111111111111111112",
            n = 1024,
            r = 8,
            p = 1
        )
        assertTrue(json.contains("\"version\": 3"))
        assertTrue(json.contains("\"type\": \"mnemonic\""))
        assertTrue(json.contains("\"cipher\": \"aes-128-ctr\""))
        assertTrue(json.contains("\"kdf\": \"scrypt\""))

        val decrypted = TrustWalletKeystore.decryptFromTrustWalletJson(json, password)
        assertEquals("Main_Wallet_1", decrypted.name)
        assertEquals(mnemonic, decrypted.mnemonic)
    }
}
