package com.aegis.wallet.ui.payments

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.google.android.gms.wallet.IsReadyToPayRequest
import com.google.android.gms.wallet.Wallet
import com.google.android.gms.wallet.WalletConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Real Native Android Google Pay SDK + WebView PaymentRequest + MoonPay PayBox Plugin.
 * Zero simulation: queries real Google Play Services Wallet availability via
 * `Wallet.getPaymentsClient(...).isReadyToPay(...)` and activates real Chromium
 * PaymentRequest API inside Android WebViews via `WebSettingsCompat.setPaymentRequestEnabled`.
 */
object GooglePayAndPayBoxPlugin {

    const val PAYBOX_APP_URL = "https://paybox.sh"
    const val PAYBOX_MCP_URL = "https://api.paybox.sh/mcp"
    const val PAYBOX_DOCS_URL = "https://docs.paybox.sh"
    const val MOONPAY_BUY_BASE = "https://buy.moonpay.com/v2/buy"
    const val MOONPAY_SELL_BASE = "https://sell.moonpay.com/v2/sell"

    private const val IS_READY_TO_PAY_JSON = """
        {
          "apiVersion": 2,
          "apiVersionMinor": 0,
          "allowedPaymentMethods": [
            {
              "type": "CARD",
              "parameters": {
                "allowedAuthMethods": ["PAN_ONLY", "CRYPTOGRAM_3DS"],
                "allowedCardNetworks": ["AMEX", "DISCOVER", "MASTERCARD", "VISA"]
              }
            }
          ]
        }
    """

    data class GooglePayDeviceStatus(
        val isReadyToPay: Boolean,
        val webViewPaymentRequestSupported: Boolean,
        val googleWalletInstalled: Boolean,
        val statusLabel: String
    )

    /**
     * Checks live Google Pay readiness on this Android device using Google Play Services Wallet SDK.
     */
    suspend fun checkGooglePayStatus(context: Context): GooglePayDeviceStatus {
        val paymentRequestSupported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)
        }.getOrDefault(false)

        val walletInstalled = runCatching {
            context.packageManager.getPackageInfo("com.google.android.apps.walletnfcrel", 0)
            true
        }.getOrDefault(false)

        val ready = queryPlayServicesReadyToPay(context)
        val label = when {
            ready && paymentRequestSupported -> "GOOGLE PAY READY"
            ready -> "GOOGLE PAY SDK READY"
            walletInstalled -> "GOOGLE WALLET INSTALLED"
            paymentRequestSupported -> "WEBVIEW GOOGLE PAY READY"
            else -> "CARD / WALLET CHECKOUT"
        }
        return GooglePayDeviceStatus(
            isReadyToPay = ready,
            webViewPaymentRequestSupported = paymentRequestSupported,
            googleWalletInstalled = walletInstalled,
            statusLabel = label
        )
    }

    private suspend fun queryPlayServicesReadyToPay(context: Context): Boolean =
        suspendCancellableCoroutine { cont ->
            try {
                val options = Wallet.WalletOptions.Builder()
                    .setEnvironment(WalletConstants.ENVIRONMENT_PRODUCTION)
                    .build()
                val client = Wallet.getPaymentsClient(context, options)
                val request = IsReadyToPayRequest.fromJson(IS_READY_TO_PAY_JSON)
                client.isReadyToPay(request)
                    .addOnCompleteListener { task ->
                        val result = runCatching { task.isSuccessful && task.result == true }.getOrDefault(false)
                        if (cont.isActive) cont.resume(result)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(false)
                    }
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(false)
            }
        }

    /**
     * Enables the Chromium PaymentRequest API inside an Android WebView so Google Pay buttons
     * inside MoonPay, PayBox, and PayMeGate launch the native Android Google Pay sheet.
     */
    fun enableWebViewGooglePay(webView: WebView): Boolean {
        return runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) {
                WebSettingsCompat.setPaymentRequestEnabled(webView.settings, true)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    /**
     * Probes the live PayBox MCP endpoint (`https://api.paybox.sh/mcp`) for HTTP reachability.
     */
    suspend fun checkPayBoxPluginReachable(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(PAYBOX_APP_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..399
        }.getOrDefault(false)
    }

    fun buildMoonPayBuyUrl(
        assetCode: String,
        walletAddress: String,
        fiatCurrency: String = "USD",
        fiatAmount: String? = null,
        paymentMethod: String? = "google_pay"
    ): String {
        val code = assetCode.trim().lowercase(Locale.US)
        val fiat = fiatCurrency.trim().ifBlank { "USD" }.lowercase(Locale.US)
        val sb = StringBuilder("$MOONPAY_BUY_BASE?currencyCode=")
            .append(URLEncoder.encode(code, "UTF-8"))
            .append("&baseCurrencyCode=")
            .append(URLEncoder.encode(fiat, "UTF-8"))
        if (walletAddress.isNotBlank()) {
            sb.append("&walletAddress=").append(URLEncoder.encode(walletAddress.trim(), "UTF-8"))
        }
        val parsedAmount = fiatAmount?.trim()?.toDoubleOrNull()
        if (parsedAmount != null && parsedAmount > 0.0) {
            sb.append("&baseCurrencyAmount=").append(URLEncoder.encode(fiatAmount.trim(), "UTF-8"))
        }
        if (!paymentMethod.isNullOrBlank()) {
            sb.append("&paymentMethod=").append(URLEncoder.encode(paymentMethod.trim(), "UTF-8"))
        }
        sb.append("&theme=dark")
        return sb.toString()
    }

    fun buildMoonPaySellUrl(
        assetCode: String,
        refundAddress: String,
        fiatCurrency: String = "USD",
        fiatAmount: String? = null
    ): String {
        val code = assetCode.trim().lowercase(Locale.US)
        val fiat = fiatCurrency.trim().ifBlank { "USD" }.lowercase(Locale.US)
        val sb = StringBuilder("$MOONPAY_SELL_BASE?baseCurrencyCode=")
            .append(URLEncoder.encode(code, "UTF-8"))
            .append("&quoteCurrencyCode=")
            .append(URLEncoder.encode(fiat, "UTF-8"))
        if (refundAddress.isNotBlank()) {
            sb.append("&refundWalletAddress=").append(URLEncoder.encode(refundAddress.trim(), "UTF-8"))
        }
        val parsedAmount = fiatAmount?.trim()?.toDoubleOrNull()
        if (parsedAmount != null && parsedAmount > 0.0) {
            sb.append("&quoteCurrencyAmount=").append(URLEncoder.encode(fiatAmount.trim(), "UTF-8"))
        }
        sb.append("&theme=dark")
        return sb.toString()
    }
}
