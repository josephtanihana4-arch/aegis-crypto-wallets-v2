package com.aegis.coldwallet.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aegis.coldwallet.network.ColdPayMeGateOrder
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors

data class ColdWebCheckoutState(
    val title: String,
    val subtitle: String,
    val url: String,
    val modeBadge: String = "ON-RAMP",
    val order: ColdPayMeGateOrder? = null
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ColdWebCheckoutOverlay(
    checkout: ColdWebCheckoutState,
    btcAddress: String,
    solAddress: String,
    onCopyAddress: (String, String) -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    var currentUrl by remember(checkout.url) { mutableStateOf(checkout.url) }
    var progress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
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
                // Top bar (compact on sideways phone/tablet or when keyboard is open)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AegisColors.SurfaceDark)
                        .padding(
                            horizontal = if (isTablet) 10.dp else 6.dp,
                            vertical = if (isCompactHeight) 2.dp else 6.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                IconButton(onClick = {
                    if (canGoBack && webViewRef?.canGoBack() == true) webViewRef?.goBack() else onClose()
                }) {
                    Icon(
                        if (canGoBack) Icons.Default.ArrowBack else Icons.Default.Close,
                        contentDescription = "Back / Close",
                        tint = AegisColors.TextPrimary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!isCompactHeight) {
                            StatusPill(
                                text = checkout.modeBadge,
                                color = if (checkout.modeBadge.contains("SELL", true)) AegisColors.BitcoinOrange else AegisColors.SolanaMint
                            )
                        }
                        Text(
                            text = checkout.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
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
                    val imm = ctx.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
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
                    Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = AegisColors.SolanaMint)
                }
                IconButton(onClick = {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl))) }
                }) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = "Open in Browser", tint = AegisColors.TextSecondary)
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = AegisColors.DangerRed)
                }
            }

            // 1-tap Copy Cold BTC / SOL Address bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AegisColors.CardDark)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (btcAddress.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onCopyAddress("Cold BTC Address", btcAddress) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Copy BTC", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (solAddress.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onCopyAddress("Cold SOL Address", solAddress) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Copy SOL", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            if (isLoading && progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = AegisColors.SolanaMint
                )
            }
            HorizontalDivider(color = AegisColors.BorderSubtle)

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            webViewRef = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.setSupportMultipleWindows(true)
                            settings.loadsImagesAutomatically = true
                            settings.loadWithOverviewMode = false
                            settings.useWideViewPort = true
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.enableWebViewGooglePay(this)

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
                                    val popup = WebView(context).apply {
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
                                    canGoBack = view?.canGoBack() == true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    if (!url.isNullOrBlank()) currentUrl = url
                                    canGoBack = view?.canGoBack() == true
                                }

                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    if (target.startsWith("http://") || target.startsWith("https://")) {
                                        currentUrl = target
                                        return false
                                    }
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                                    return true
                                }
                            }
                            loadUrl(checkout.url)
                        }
                    }
                )
            }
        }
    }
}
}
