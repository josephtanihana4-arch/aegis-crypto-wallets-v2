package com.aegis.hotwallet.ui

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
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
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
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PayMeGateWebCheckoutOverlay(
    checkout: ActiveWebCheckout,
    isRefreshingStatus: Boolean,
    onRefreshOrderStatus: (PayMeGateOrderRecord) -> Unit,
    onCopyUrl: (String, String) -> Unit,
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
        modifier = Modifier.fillMaxSize(),
        color = AegisColors.ObsidianBg
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AegisColors.SurfaceDark)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close Checkout", tint = AegisColors.TextPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = checkout.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = checkout.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = AegisColors.SolanaMint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { webViewRef?.reload() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = AegisColors.TextSecondary)
                }
                IconButton(onClick = { onCopyUrl("PayMeGate Checkout Link", currentUrl) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy Link", tint = AegisColors.TextSecondary)
                }
                IconButton(onClick = { openExternalUrl(context, currentUrl) }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in Browser", tint = AegisColors.SolanaMint)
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

            // Live PayMeGate Hosted Checkout / On-Ramp WebView
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#0B0E14"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(false)
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.userAgentString = settings.userAgentString + " AegisHotWallet/1.3"

                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                isLoading = newProgress < 100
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
                                // Hand off external wallet / payment app deep links (bitcoin:, solana:, cashapp:, intent:, etc.)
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
                                        "No app installed for $scheme:// link — try Open in Chrome",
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

            // Bottom Action Bar (Direct On-Ramp Provider / Live Order Status / Chrome Handoff)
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
                            Text("Direct On-Ramp Page", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    OutlinedButton(
                        onClick = { openExternalUrl(context, currentUrl) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open in Browser", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
