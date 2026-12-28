package com.aegis.hotwallet

import com.aegis.hotwallet.network.BlockchainExplorerClient
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockchainExplorerLiveTest {
    private val client = BlockchainExplorerClient()

    @Test
    fun blockchainExplorerLiveBtcAndSolEndpointsRespond() {
        val btc = client.getBtcAddress("bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh")
        assertTrue("BTC txCount should be > 0", btc.txCount > 0)

        val sol = client.getSolAddress("vines1vzrYbzLMRdu58ou5XTby4qAqVRLmqo36NKPTg", limit = 5)
        assertTrue("SOL balanceLamports should be >= 0", sol.balanceLamports >= 0)

        val tips = client.getNetworkTips()
        assertTrue("BTC height should be > 800000", tips.btcCurrentHeight > 800_000L)
        assertTrue("SOL slot should be > 250000000", tips.solCurrentSlot > 250_000_000L)
    }
}
