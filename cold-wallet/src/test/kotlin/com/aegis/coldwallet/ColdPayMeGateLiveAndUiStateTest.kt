package com.aegis.coldwallet

import com.aegis.coldwallet.data.ColdPayMeGatePrefs
import com.aegis.coldwallet.network.ColdPayMeGateApi
import com.aegis.coldwallet.ui.COLD_PAYMEGATE_20_METHODS
import com.aegis.coldwallet.ui.ColdWalletUiState
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class ColdPayMeGateLiveAndUiStateTest {

    @Test
    fun coldMethodListMatchesAll20PayMeGateProviders() {
        assertEquals(20, COLD_PAYMEGATE_20_METHODS.size)
        val keys = COLD_PAYMEGATE_20_METHODS.map { it.first }.toSet()
        assertEquals(20, keys.size)
        assertTrue(keys.contains("crypto"))
        assertTrue(keys.contains("stripe"))
        assertTrue(keys.contains("applepay"))
        assertTrue(keys.contains("googlepay"))
    }

    @Test
    fun coldUiStateReadinessSupportsBuiltInRelayAndLocalFallbackKeys() {
        val defaultState = ColdWalletUiState()
        val expectedBuiltIn = BuildConfig.DEFAULT_PAYMEGATE_API_KEY.isNotBlank() ||
            BuildConfig.DEFAULT_PAYMEGATE_RELAY_URL.isNotBlank()
        assertEquals(BuildConfig.DEFAULT_PAYMEGATE_API_KEY.isNotBlank(), defaultState.hasBuiltInPayMeGateKey)
        assertEquals(expectedBuiltIn, defaultState.isPayMeGateReady)

        val withLocalKey = defaultState.copy(
            payMeGatePrefs = ColdPayMeGatePrefs(apiKey = "pmg_live_test_cold_fallback")
        )
        assertTrue(withLocalKey.isPayMeGateReady)

        val withRelay = defaultState.copy(
            payMeGatePrefs = ColdPayMeGatePrefs(relayUrl = "https://aegis-paymegate-relay.example.workers.dev/")
        )
        assertTrue(withRelay.isPayMeGateReady)
        if (!defaultState.hasBuiltInPayMeGateKey) {
            assertTrue(withRelay.isUsingRelayMode)
        }
    }

    @Test
    fun coldApiRejectsBlankKeyInvalidRelayAndInvalidAmount() = runBlocking {
        val api = ColdPayMeGateApi()
        val blankErr = runCatching { api.listPaymentMethods("") }.exceptionOrNull()
        assertTrue(blankErr is IllegalArgumentException)

        val badRelayErr = runCatching {
            api.listPaymentMethods("", relayUrl = "http://insecure.example.com")
        }.exceptionOrNull()
        assertTrue(badRelayErr is IllegalArgumentException)

        val badAmtErr = runCatching {
            api.createOrder(
                apiKey = "pmg_live_dummy",
                amountDecimal = "0",
                currency = "USD",
                paymentMethodsKeys = listOf("*"),
                customerEmail = "",
                targetAsset = "BTC",
                targetAddress = "",
                description = "Test"
            )
        }.exceptionOrNull()
        assertTrue(badAmtErr is IllegalArgumentException)
    }

    @Test
    fun liveColdPayMeGateEndToEndOnRampAndOffRampWebViewUrls() = runBlocking {
        val api = ColdPayMeGateApi()
        val liveKey = (System.getenv("PAYMEGATE_API_KEY") ?: BuildConfig.DEFAULT_PAYMEGATE_API_KEY).trim()
        if (liveKey.isEmpty()) {
            return@runBlocking
        }

        assertTrue("PayMeGate health should be ok", api.checkHealth())
        val methods = api.listPaymentMethods(liveKey, forceFetch = true)
        assertEquals(20, methods.size)

        val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        // Test live Cold Vault Off-Ramp Sell WebView order with blank email
        val order = api.createOrder(
            apiKey = liveKey,
            amountDecimal = "50.00",
            currency = "USD",
            paymentMethodsKeys = listOf("crypto"),
            customerEmail = "",
            targetAsset = "SOL",
            targetAddress = "",
            description = "Aegis Cold Vault SOL Sell / Off-Ramp (50.00 USD) [Automated Test]"
        )
        try {
            assertTrue(order.orderUUID.isNotBlank())
            assertTrue(order.checkoutUrl.startsWith("https://"))
            http.newCall(Request.Builder().url(order.checkoutUrl).get().build()).execute().use { resp ->
                assertTrue("Cold Vault checkoutUrl should load (2xx/3xx), got ${resp.code}", resp.code in 200..399)
            }
            val fetched = api.getOrder(liveKey, order.orderUUID)
            assertEquals(order.orderUUID, fetched.orderUUID)
        } finally {
            api.cancelOrder(liveKey, order.orderUUID, "Automated Cold Vault v1.8.1 verification cleanup")
        }
    }
}
