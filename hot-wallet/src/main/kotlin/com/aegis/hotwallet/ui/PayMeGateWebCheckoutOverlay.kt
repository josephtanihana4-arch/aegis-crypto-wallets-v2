package com.aegis.hotwallet.ui

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aegis.hotwallet.network.PayMeGateOrderRecord
import com.aegis.wallet.core.airgap.PaymentUriParser
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PayMeGateWebCheckoutOverlay(
    checkout: ActiveWebCheckout,
    btcWalletAddress: String,
    solWalletAddress: String,
    isColdVaultTarget: Boolean,
    isRefreshingStatus: Boolean,
    onRefreshOrderStatus: (PayMeGateOrderRecord) -> Unit,
    onQuickSendToWallet: (CryptoAsset, String?) -> Unit,
    onCopyText: (String, String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var currentUrl by remember(checkout.url) { mutableStateOf(checkout.url) }
    var progress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(AegisColors.ObsidianBg)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding(),
        color = AegisColors.ObsidianBg
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val config = androidx.compose.ui.platform.LocalConfiguration.current
            val isLandscape = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE || maxWidth > maxHeight
            val isTablet = maxWidth >= 600.dp
            val isCompactHeight = isLandscape || maxHeight < 520.dp
            Column(
                modifier = if (isTablet && !isLandscape) {
                    Modifier
                        .fillMaxSize()
                        .widthIn(max = 860.dp)
                        .padding(horizontal = 16.dp)
                } else {
                    Modifier.fillMaxSize()
                }
            ) {
                // Top Toolbar (ultra-compact on sideways tablet / when keyboard is open)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AegisColors.SurfaceDark)
                        .padding(
                            horizontal = if (isTablet) 10.dp else 6.dp,
                            vertical = if (isCompactHeight) 2.dp else 8.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close Checkout", tint = AegisColors.TextPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    if (!isCompactHeight) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(
                                text = checkout.modeBadge,
                                color = when (checkout.modeBadge) {
                                    "OFF-RAMP SELL" -> AegisColors.BitcoinOrange
                                    "CRYPTO PAY" -> AegisColors.SolanaPurple
                                    else -> AegisColors.SolanaMint
                                }
                            )
                            if (isColdVaultTarget) {
                                StatusPill("COLD", AegisColors.ColdCyan)
                            }
                        }
                    }
                    Text(
                        text = checkout.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!isCompactHeight) {
                        Text(
                            text = checkout.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = {
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                    webViewRef?.let { wv ->
                        wv.clearFocus()
                        imm?.hideSoftInputFromWindow(wv.windowToken, 0)
                    }
                }) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Default.KeyboardHide,
                        contentDescription = "Hide Keyboard",
                        tint = AegisColors.BitcoinOrange
                    )
                }
                IconButton(onClick = { webViewRef?.reload() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = AegisColors.TextSecondary)
                }
                IconButton(onClick = { onCopyText("Checkout Link", currentUrl) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy Link", tint = AegisColors.TextSecondary)
                }
                IconButton(onClick = { openExternalUrl(context, currentUrl) }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in Browser", tint = AegisColors.SolanaMint)
                }
            }

            // 1-Tap Wallet Address Quick-Copy Bar inside WebView (hidden when keyboard is open / compact landscape height)
            if (!isCompactHeight && (btcWalletAddress.isNotBlank() || solWalletAddress.isNotBlank())) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AegisColors.CardDark)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isColdVaultTarget) "Cold Addr:" else "My Addr:",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isColdVaultTarget) AegisColors.ColdCyan else AegisColors.TextMuted
                    )
                    if (btcWalletAddress.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onCopyText("BTC Address", btcWalletAddress) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Copy BTC", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (solWalletAddress.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onCopyText("SOL Address", solWalletAddress) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Copy SOL", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            if (isLoading && progress in 0..99) {
                LinearProgressIndicator(
                    progress = { (progress.coerceAtLeast(10)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = AegisColors.SolanaMint,
                    trackColor = AegisColors.SurfaceDark
                )
            }

            // Live Hosted On-Ramp / Crypto Payment / Off-Ramp Sell WebView
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#0B0E14"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(true)
                        settings.loadWithOverviewMode = false
                        settings.useWideViewPort = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.userAgentString = settings.userAgentString + " AegisHotWallet/1.5"

                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                isLoading = newProgress < 100
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: android.os.Message?
                            ): Boolean {
                                val popup = WebView(ctx).apply {
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                                            val popupUrl = req?.url?.toString()
                                            if (!popupUrl.isNullOrBlank()) {
                                                view?.loadUrl(popupUrl)
                                            }
                                            return true
                                        }
                                    }
                                }
                                (resultMsg?.obj as? WebView.WebViewTransport)?.webView = popup
                                resultMsg?.sendToTarget()
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                isLoading = true
                                if (!url.isNullOrBlank()) currentUrl = url
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isLoading = false
                                if (!url.isNullOrBlank()) currentUrl = url
                                // Ensure MoonPay / ChangeNOW / PayMeGate cards are always vertically scrollable on sideways tablets & when keyboard is open
                                view?.evaluateJavascript(
                                    """
                                    (function(){
                                      if(document.getElementById('aegis-scroll-fix')) return;
                                      var s = document.createElement('style');
                                      s.id = 'aegis-scroll-fix';
                                      s.textContent = 'html,body,#root,#__next{overflow-y:auto!important;height:auto!important;min-height:100%!important;-webkit-overflow-scrolling:touch!important;}';
                                      (document.head||document.documentElement).appendChild(s);
                                    })();
                                    """.trimIndent(),
                                    null
                                )
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val target = request?.url ?: return false
                                val scheme = target.scheme?.lowercase().orEmpty()
                                if (scheme == "https" || scheme == "http") {
                                    return false
                                }
                                // Intercept bitcoin: / solana: payment URIs right into Aegis Send Tab!
                                if (scheme == "bitcoin" || scheme == "solana") {
                                    val parsed = runCatching { PaymentUriParser.parse(target.toString()) }.getOrNull()
                                    if (parsed != null) {
                                        val asset = if (parsed.asset == PaymentUriParser.DetectedAsset.BTC) CryptoAsset.BTC else CryptoAsset.SOL
                                        onQuickSendToWallet(asset, parsed.address)
                                        return true
                                    }
                                }
                                // Hand off other external payment app deep links (cashapp:, venmo:, intent:, etc.)
                                runCatching {
                                    val intent = if (scheme == "intent") {
                                        Intent.parseUri(target.toString(), Intent.URI_INTENT_SCHEME)
                                    } else {
                                        Intent(Intent.ACTION_VIEW, target)
                                    }
                                    ctx.startActivity(intent)
                                }.onFailure {
                                    Toast.makeText(
                                        ctx,
                                        "No app installed for $scheme:// — tap Open in Browser",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                return true
                            }
                        }
                        loadUrl(checkout.url)
                        webViewRef = this
                    }
                },
                update = { view ->
                    webViewRef = view
                }
            )

            HorizontalDivider(color = AegisColors.BorderSubtle)

            // Bottom Action Bar (Quick Send from Wallet / Direct Provider / Live Status / Browser)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AegisColors.SurfaceDark)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                checkout.relatedOrder?.let { order ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            text = "ORDER: ${order.status}",
                            color = when (order.status) {
                                "PAID" -> AegisColors.SuccessGreen
                                "CANCELLED", "FAILED", "EXPIRED" -> AegisColors.DangerRed
                                else -> AegisColors.BitcoinOrange
                            }
                        )
                        OutlinedButton(
                            onClick = { onRefreshOrderStatus(order) },
                            enabled = !isRefreshingStatus
                        ) {
                            Text(if (isRefreshingStatus) "Checking..." else "Check Live Status", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (!isCompactHeight) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        checkout.quickSendAsset?.let { asset ->
                            Button(
                                onClick = {
                                    val clipText = readClipboardText(context)
                                    val parsed = clipText?.let { runCatching { PaymentUriParser.parse(it) }.getOrNull() }
                                    val detectedAsset = when (parsed?.asset) {
                                        PaymentUriParser.DetectedAsset.BTC -> CryptoAsset.BTC
                                        PaymentUriParser.DetectedAsset.SOL -> CryptoAsset.SOL
                                        null -> asset
                                    }
                                    onQuickSendToWallet(detectedAsset, parsed?.address)
                                },
                                modifier = Modifier.weight(1.25f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AegisColors.BitcoinOrange,
                                    contentColor = Color(0xFF1F0E00)
                                )
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Send ${asset.name} →", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (!checkout.directProviderUrl.isNullOrBlank() && currentUrl != checkout.directProviderUrl) {
                            Button(
                                onClick = {
                                    currentUrl = checkout.directProviderUrl
                                    webViewRef?.loadUrl(checkout.directProviderUrl)
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AegisColors.SolanaPurple,
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Direct Provider", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        OutlinedButton(
                            onClick = { openExternalUrl(context, currentUrl) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Browser", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
}

private fun readClipboardText(context: Context): String? {
    return runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
