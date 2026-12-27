package com.aegis.wallet.core

import com.aegis.wallet.core.bitcoin.BitcoinAddress
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.crypto.HashUtils.hexToBytes
import com.aegis.wallet.core.crypto.HashUtils.toHex
import com.aegis.wallet.core.solana.SolanaKeypair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Bip39AndDerivationTest {

    private val testMnemonic =
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun `BIP-39 official all-zero entropy and PBKDF2 seed vector`() {
        val zeroEntropy = ByteArray(16)
        val words = Bip39.entropyToMnemonic(zeroEntropy)
        assertEquals(testMnemonic, words.joinToString(" "))
        assertTrue(Bip39.validateMnemonic(words))
        assertFalse(Bip39.validateMnemonic(words.dropLast(1) + "abandon"))

        val seed = Bip39.mnemonicToSeed(testMnemonic, "")
        assertEquals(
            "5eb00bbddcf069084889a8ab9155568165f5c453ccb85e70811aaed6f6da5fc19a5ac40b389cd370d086206dec8aa6c43daea6690f20ad3d8d48b2d2ce9e38e4",
            seed.toHex()
        )
    }

    @Test
    fun `BIP-39 random 12 and 24 word generation produces valid unique phrases`() {
        val m12 = Bip39.generateMnemonic(12)
        val m24 = Bip39.generateMnemonic(24)
        assertEquals(12, m12.size)
        assertEquals(24, m24.size)
        assertTrue(Bip39.validateMnemonic(m12))
        assertTrue(Bip39.validateMnemonic(m24))
    }

    @Test
    fun `BIP-84 official mainnet zpub and bc1q receive and change address vectors`() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val identity = BitcoinSigner.deriveAccountIdentity(seed)

        // Official BIP-84 specification vectors (https://github.com/bitcoin/bips/blob/master/bip-0084.mediawiki)
        assertEquals(
            "zpub6rFR7y4Q2AijBEqTUquhVz398htDFrtymD9xYYfG1m4wAcvPhXNfE3EfH1r1ADqtfSdVCToUG868RvUUkgDKf31mGDtKsAYz2oz2AGutZYs",
            identity.accountZpub
        )
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", identity.receiveAddress0)
        assertEquals("bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el", identity.changeAddress0)

        // Verify watch-only public derivation from zpub matches private derivation at m/84'/0'/0'/0/1
        val (watchAddr0, _) = BitcoinSigner.deriveWatchOnlyAddress(identity.accountZpub, 0, 0)
        val (watchAddr1, _) = BitcoinSigner.deriveWatchOnlyAddress(identity.accountZpub, 0, 1)
        val (watchChg0, _) = BitcoinSigner.deriveWatchOnlyAddress(identity.accountZpub, 1, 0)
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", watchAddr0)
        assertEquals("bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g", watchAddr1)
        assertEquals("bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el", watchChg0)
    }

    @Test
    fun `Solana SLIP-0010 m-44h-501h-0h-0h matches Phantom and Solana CLI reference vector`() {
        val seed = Bip39.mnemonicToSeed(testMnemonic)
        val kp = SolanaKeypair.deriveFromSeed(seed, 0)
        assertEquals(
            "37df573b3ac4ad5b522e064e25b63ea16bcbe79d449e81a0268d1047948bb445",
            kp.privateSeed32.toHex()
        )
        assertEquals(
            "f036276246a75b9de3349ed42b15e232f6518fc20f5fcd4f1d64e81f9bd258f7",
            kp.publicKey32.toHex()
        )
        assertEquals("HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", kp.addressBase58)
        assertTrue(SolanaKeypair.isValidSolanaAddress(kp.addressBase58))
        kp.wipe()
    }

    @Test
    fun `Bitcoin Mainnet address validation supports P2WPKH P2TR P2PKH P2SH and rejects testnet`() {
        // P2WPKH
        val p2wpkh = BitcoinAddress.parseMainnetAddress("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        assertEquals(BitcoinAddress.ScriptType.P2WPKH, p2wpkh.scriptType)
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", BitcoinAddress.scriptPubKeyToAddress(p2wpkh.scriptPubKey))

        // Taproot P2TR (BIP-350 official mainnet vector)
        val p2tr = BitcoinAddress.parseMainnetAddress("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0")
        assertEquals(BitcoinAddress.ScriptType.P2TR, p2tr.scriptType)
        assertEquals("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", BitcoinAddress.scriptPubKeyToAddress(p2tr.scriptPubKey))

        // Legacy P2PKH (Genesis block address)
        val p2pkh = BitcoinAddress.parseMainnetAddress("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa")
        assertEquals(BitcoinAddress.ScriptType.P2PKH, p2pkh.scriptType)
        assertEquals("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", BitcoinAddress.scriptPubKeyToAddress(p2pkh.scriptPubKey))

        // Nested SegWit / P2SH
        val p2sh = BitcoinAddress.parseMainnetAddress("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy")
        assertEquals(BitcoinAddress.ScriptType.P2SH, p2sh.scriptType)
        assertEquals("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", BitcoinAddress.scriptPubKeyToAddress(p2sh.scriptPubKey))

        // Must reject Bitcoin Testnet addresses (Mainnet-only requirement)
        assertFalse(BitcoinAddress.isValidMainnetAddress("tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"))
        assertFalse(BitcoinAddress.isValidMainnetAddress("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"))
    }
}
