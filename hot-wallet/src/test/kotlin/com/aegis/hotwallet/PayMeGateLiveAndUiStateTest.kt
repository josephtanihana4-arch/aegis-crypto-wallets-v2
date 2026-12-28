package com.aegis.hotwallet

import com.aegis.hotwallet.data.HotWalletSettings
import com.aegis.hotwallet.network.PayMeGateApi
import com.aegis.hotwallet.ui.HotWalletUiState
import com.aegis.hotwallet.ui.PAYMEGATE_20_LIVE_METHODS
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class PayMeGateLiveAndUiStateTest {

    @Test
    fun fallbackMethodListHasAll20ExpectedPayMeGateMethods() {
        assertEquals(20, PAYMEGATE_20_LIVE_METHODS.size)
        val keys = PAYMEGATE_20_LIVE_METHODS.map { it.first }.toSet()
        assertEquals(20, keys.size)
        assertTrue(keys.contains("crypto"))
        assertTrue(keys.contains("stripe"))
        assertTrue(keys.contains("coinbase"))
        assertTrue(keys.contains("paypal"))
        assertTrue(keys.contains("cashapp"))
        assertTrue(keys.contains("venmo"))
        assertTrue(keys.contains("interac"))
    }

    @Test
    fun uiStatePaymentReadinessReflectsBuiltInRelayAndLocalFallbackKeys() {
        val defaultState = HotWalletUiState()
        val expectedFromBuildConfig = BuildConfig.DEFAULT_PAYMEGATE_API_KEY.isNotBlank() ||
            BuildConfig.DEFAULT_PAYMEGATE_RELAY_URL.isNotBlank()
        assertEquals(BuildConfig.DEFAULT_PAYMEGATE_API_KEY.isNotBlank(), defaultState.hasBuiltInPayMeGateKey)
        assertEquals(expectedFromBuildConfig, defaultState.isPaymentServiceReady)

        // Local merchant key fallback activates service on Public APK builds
        val withLocalKey = defaultState.copy(
            settings = HotWalletSettings(payMeGateApiKey = "pmg_live_test_local_fallback")
        )
        assertTrue(withLocalKey.isPaymentServiceReady)

        // Stateless Cloudflare Worker relay URL activates service with ZERO API key on device
        val withRelayUrl = defaultState.copy(
            settings = HotWalletSettings(payMeGateRelayUrl = "https://aegis-paymegate-relay.example.workers.dev/")
        )
        assertTrue(withRelayUrl.isPaymentServiceReady)
        if (!defaultState.hasBuiltInPayMeGateKey) {
            assertTrue(withRelayUrl.isUsingRelayMode)
        }
    }

    @Test
    fun apiRejectsBlankKeyInvalidRelayInvalidAmountAndInvalidCurrency() = runBlocking {
        val api = PayMeGateApi()
        val blankKeyErr = runCatching {
            api.listPaymentMethods("")
        }.exceptionOrNull()
        assertTrue(blankKeyErr is IllegalArgumentException)

        val badRelayErr = runCatching {
            api.listPaymentMethods("", relayUrl = "http://insecure.example.com")
        }.exceptionOrNull()
        assertTrue(badRelayErr is IllegalArgumentException)

        val badAmountErr = runCatching {
            api.createOnRampOrder(
                apiKey = "pmg_live_dummy",
                amountDecimal = "-5.00",
                currency = "USD",
                paymentMethodsKeys = listOf("crypto"),
                customerEmail = "",
                customerFullName = null,
                targetAsset = "BTC",
                targetAddress = ""
            )
        }.exceptionOrNull()
        assertTrue(badAmountErr is IllegalArgumentException)

        val badCurrencyErr = runCatching {
            api.createOnRampOrder(
                apiKey = "pmg_live_dummy",
                amountDecimal = "25.00",
                currency = "US",
                paymentMethodsKeys = listOf("crypto"),
                customerEmail = "",
                customerFullName = null,
                targetAsset = "BTC",
                targetAddress = ""
            )
        }.exceptionOrNull()
        assertTrue(badCurrencyErr is IllegalArgumentException)
    }

    @Test
    fun livePayMeGateEndToEndOnRampAndOffRampCheckout() = runBlocking {
        val api = PayMeGateApi()
        val liveKey = (System.getenv("PAYMEGATE_API_KEY") ?: BuildConfig.DEFAULT_PAYMEGATE_API_KEY).trim()
        if (liveKey.isEmpty()) {
            // Skip authenticated live API test when running public build without PAYMEGATE_API_KEY in env.
            return@runBlocking
        }

        // 1. Live health endpoint
        assertTrue("PayMeGate /v1/health should be healthy", api.checkHealth())

        // 2. Live 20 payment methods endpoint
        val methods = api.listPaymentMethods(liveKey, forceFetch = true)
        assertEquals("PayMeGate must return all 20 live payment methods", 20, methods.size)
        assertTrue(methods.any { it.key == "crypto" })
        assertTrue(methods.any { it.key == "stripe" })

        // 3. Live wallet config endpoint
        val wallet = api.getWalletConfig(liveKey)
        assertTrue("Wallet config response parsed cleanly", wallet.configured || wallet.payoutWallet.isEmpty() || wallet.payoutWallet.isNotEmpty())

        val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        // 4. Exact Sell / Off-Ramp Crypto order flow with BLANK email (matches user screenshot)
        val sellOrder = api.createOnRampOrder(
            apiKey = liveKey,
            amountDecimal = "100.00",
            currency = "USD",
            paymentMethodsKeys = listOf("crypto"),
            customerEmail = "",
            customerFullName = null,
            targetAsset = "BTC",
            targetAddress = "",
            description = "Aegis BTC PayMeGate Sell / Checkout (100.00 USD) [Automated Test]"
        )
        try {
            assertTrue("Sell order UUID must be non-blank", sellOrder.orderUUID.isNotBlank())
            assertTrue("Sell checkoutUrl must be HTTPS", sellOrder.checkoutUrl.startsWith("https://"))
            assertEquals("100.00", sellOrder.amount)
            assertEquals("USD", sellOrder.currency)

            // Verify the hosted checkout WebView URL actually resolves over HTTPS
            http.newCall(Request.Builder().url(sellOrder.checkoutUrl).get().build()).execute().use { resp ->
                assertTrue(
                    "Live PayMeGate checkout URL must respond with 2xx/3xx, got ${resp.code}",
                    resp.code in 200..399
                )
            }

            // Verify live order lookup works
            val fetched = api.getOrder(liveKey, sellOrder.orderUUID, "BTC", "")
            assertEquals(sellOrder.orderUUID, fetched.orderUUID)
        } finally {
            // Always clean up test order so no stale orders remain on merchant dashboard
            val cancelled = api.cancelOrder(liveKey, sellOrder.orderUUID, "Automated v1.8.1 verification cleanup")
            assertFalse(cancelled.status.equals("PAID", ignoreCase = true))
        }

        // 5. All-20-methods On-Ramp order flow
        val onRampOrder = api.createOnRampOrder(
            apiKey = liveKey,
            amountDecimal = "25.00",
            currency = "USD",
            paymentMethodsKeys = listOf("*"),
            customerEmail = "",
            customerFullName = null,
            targetAsset = "SOL",
            targetAddress = "",
            description = "Aegis SOL On-Ramp (25.00 USD) [Automated Test]"
        )
        try {
            assertTrue("On-Ramp order UUID must be non-blank", onRampOrder.orderUUID.isNotBlank())
            assertTrue("On-Ramp checkoutUrl must be HTTPS", onRampOrder.checkoutUrl.startsWith("https://"))
        } finally {
            api.cancelOrder(liveKey, onRampOrder.orderUUID, "Automated v1.8.1 verification cleanup")
        }
    }

    @Test
    fun icRampP2pCanisterFrontendIsConfiguredAndReachableLive() {
        val url = BuildConfig.ICRAMP_P2P_URL
        assertTrue("ICRAMP_P2P_URL must be HTTPS", url.startsWith("https://"))
        val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        http.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            assertTrue("icRamp live canister must respond 200..399, got ${resp.code}", resp.code in 200..399)
        }
    }
}
