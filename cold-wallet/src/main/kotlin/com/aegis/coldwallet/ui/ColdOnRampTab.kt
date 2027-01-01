package com.aegis.coldwallet.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import com.aegis.wallet.ui.R as UiSharedR
import com.aegis.wallet.ui.components.ProviderLogoIcon
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.SectionCard
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors
import kotlinx.coroutines.launch

val COLD_PAYMEGATE_20_METHODS: List<Pair<String, String>> = listOf(
    "crypto" to "Crypto (BTC / SOL)",
    "stripe" to "Stripe",
    "creditcard" to "Credit Card",
    "transak" to "Transak",
    "coinbase" to "Coinbase",
    "skrill" to "Skrill",
    "paypal" to "PayPal",
    "robinhood" to "Robinhood",
    "revolut" to "Revolut",
    "topper" to "Topper",
    "googlepay" to "Google Pay",
    "applepay" to "Apple Pay",
    "binance" to "Binance",
    "banxa" to "Banxa",
    "blockchaincom" to "Blockchain.com",
    "particle" to "Particle",
    "cashapp" to "Cash App",
    "venmo" to "Venmo",
    "sardine" to "Sardine",
    "interac" to "Interac"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColdOnRampTab(
    state: ColdWalletUiState,
    pairing: AirGapProtocol.WatchOnlyPairingPayload,
    onRefreshPayMeGate: (Boolean) -> Unit,
    onLaunchWebViewCheckout: (
        isSellOffRamp: Boolean,
        asset: String,
        methodKeys: List<String>,
        amountDecimal: String,
        currency: String,
        email: String
    ) -> Unit,
    onOpenChangeNowTerminal: (Boolean) -> Unit = {},
    onOpenMoonPayTerminal: (Boolean) -> Unit = {},
    onOpenPayBoxPlugin: (title: String, subtitle: String, url: String, modeBadge: String) -> Unit = { _, _, _, _ -> },
    onOpenSettings: () -> Unit,
    onCopy: (String, String) -> Unit
) {
    var activeFlow by remember { mutableStateOf("ONRAMP") } // "ONRAMP" or "OFFRAMP"
    var selectedAsset by remember { mutableStateOf("BTC") } // "BTC" or "SOL"
    var selectedMethodKey by remember { mutableStateOf("*") } // "*" or any of the 20 keys
    var amountText by remember { mutableStateOf("50.00") }
    var currency by remember { mutableStateOf("USD") }
    var email by remember(state.payMeGatePrefs.receiptEmail) { mutableStateOf(state.payMeGatePrefs.receiptEmail) }
    var localError by remember { mutableStateOf<String?>(null) }

    val serviceReady = state.isPayMeGateReady
    val liveMethods = state.payMeGateMethods
    val displayMethods = remember(liveMethods) {
        if (liveMethods.isNotEmpty()) liveMethods.map { it.key to it.displayName } else COLD_PAYMEGATE_20_METHODS
    }

    LaunchedEffect(serviceReady) {
        if (serviceReady && liveMethods.isEmpty() && !state.isLoadingPayMeGate) {
            onRefreshPayMeGate(false)
        }
    }

    // Header Card
    SectionCard(borderColor = AegisColors.SolanaPurple.copy(alpha = 0.7f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = UiSharedR.drawable.ic_provider_paymegate),
                    contentDescription = "PayMeGate",
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PayMeGate & ChangeNOW Pay Terminals",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = AegisColors.TextPrimary
                    )
                    Text(
                        text = "Private PayMeGate On-Ramp & Off-Ramp together in-app (zero QR codes, zero files, zero simulation).",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.TextSecondary
                    )
                }
                IconButton(
                    onClick = { onRefreshPayMeGate(true) },
                    enabled = serviceReady && !state.isLoadingPayMeGate
                ) {
                    if (state.isLoadingPayMeGate) {
                        CircularProgressIndicator(modifier = Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = AegisColors.SolanaMint)
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusPill(
                    text = when {
                        !serviceReady -> "PUBLIC BUILD • KEY OR RELAY NEEDED"
                        state.payMeGateHealthy == true && state.isUsingRelayMode -> "RELAY LIVE"
                        state.payMeGateHealthy == true -> "PRIVATE LIVE"
                        state.payMeGateHealthy == false -> "RECONNECTING"
                        else -> "READY"
                    },
                    color = when {
                        !serviceReady -> AegisColors.WarningAmber
                        state.payMeGateHealthy == true -> AegisColors.SuccessGreen
                        state.payMeGateHealthy == false -> AegisColors.DangerRed
                        else -> AegisColors.SolanaMint
                    }
                )
                StatusPill("${displayMethods.size} LIVE METHODS", AegisColors.BitcoinOrange)
                StatusPill("ON-RAMP + OFF-RAMP", AegisColors.ColdCyan)
            }

            if (!serviceReady) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Public Open-Source APK (zero secrets embedded). Install the PrivateLive APK for zero-setup access, or enter your Cloudflare Worker Relay URL or PayMeGate key in Cold Vault Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.WarningAmber
                    )
                    OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("Open Cold Vault Settings", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Cold BTC & SOL destination addresses with 1-tap Copy
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onCopy("Cold BTC Address", pairing.btcReceiveAddress0) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("BTC: ${Formatters.shortenAddress(pairing.btcReceiveAddress0, 6, 4)}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
                OutlinedButton(
                    onClick = { onCopy("Cold SOL Address", pairing.solanaAddress) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("SOL: ${Formatters.shortenAddress(pairing.solanaAddress, 5, 4)}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    // Buy (On-Ramp) vs Sell (Off-Ramp) Toggle
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val isOnRamp = activeFlow == "ONRAMP"
        Button(
            onClick = { activeFlow = "ONRAMP"; localError = null },
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isOnRamp) AegisColors.SolanaMint else AegisColors.CardDark,
                contentColor = if (isOnRamp) Color(0xFF041A13) else AegisColors.TextSecondary
            )
        ) {
            Text("Buy / On-Ramp", fontWeight = FontWeight.Bold)
        }
        Button(
            onClick = { activeFlow = "OFFRAMP"; localError = null },
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (!isOnRamp) AegisColors.BitcoinOrange else AegisColors.CardDark,
                contentColor = if (!isOnRamp) Color(0xFF1F0E00) else AegisColors.TextSecondary
            )
        ) {
            Text("Sell / Off-Ramp", fontWeight = FontWeight.Bold)
        }
    }

    // Order Form & 20 Live Payment Methods
    SectionCard(borderColor = if (activeFlow == "OFFRAMP") AegisColors.BitcoinOrange.copy(alpha = 0.7f) else AegisColors.SolanaMint.copy(alpha = 0.7f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (activeFlow == "OFFRAMP") "Sell Crypto / Off-Ramp WebView" else "Buy Crypto / On-Ramp WebView",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (activeFlow == "OFFRAMP") AegisColors.BitcoinOrange else AegisColors.SolanaMint
            )

            // Asset selector (BTC / SOL)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("BTC" to "Bitcoin (BTC)", "SOL" to "Solana (SOL)").forEach { (code, label) ->
                    val sel = selectedAsset == code
                    val accent = if (code == "BTC") AegisColors.BitcoinOrange else AegisColors.SolanaMint
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) accent.copy(alpha = 0.18f) else AegisColors.CardDark)
                            .border(1.2.dp, if (sel) accent else AegisColors.BorderSubtle, RoundedCornerShape(10.dp))
                            .clickable { selectedAsset = code; localError = null }
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = if (sel) accent else AegisColors.TextPrimary)
                    }
                }
            }

            // Amount + Currency
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it; localError = null },
                    label = { Text("Amount") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1.4f)
                )
                OutlinedTextField(
                    value = currency,
                    onValueChange = { if (it.length <= 3) currency = it.uppercase() },
                    label = { Text("Currency") },
                    singleLine = true,
                    modifier = Modifier.weight(0.8f)
                )
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it; localError = null },
                label = { Text("Receipt Email (optional)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // 20 Live PayMeGate Methods + All 20
            Text(
                text = "Select Payment Method (${displayMethods.size} Live PayMeGate Methods)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val allSel = selectedMethodKey == "*"
                Text(
                    text = "All ${displayMethods.size} Methods",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (allSel) Color(0xFF041A13) else AegisColors.TextPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (allSel) AegisColors.SolanaMint else AegisColors.CardDark)
                        .border(1.dp, if (allSel) AegisColors.SolanaMint else AegisColors.BorderSubtle, RoundedCornerShape(8.dp))
                        .clickable { selectedMethodKey = "*"; localError = null }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
                displayMethods.forEach { (key, label) ->
                    val sel = selectedMethodKey == key
                    val accent = if (key == "crypto") AegisColors.BitcoinOrange else AegisColors.SolanaPurple
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) accent else AegisColors.CardDark)
                            .border(1.dp, if (sel) accent else AegisColors.BorderSubtle, RoundedCornerShape(8.dp))
                            .clickable { selectedMethodKey = key; localError = null }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ProviderLogoIcon(key = key, contentDescription = label, sizeDp = 16)
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                            color = if (sel) Color.White else AegisColors.TextPrimary
                        )
                    }
                }
            }

            localError?.let { err ->
                Text(err, color = AegisColors.DangerRed, style = MaterialTheme.typography.labelSmall)
            }

            Button(
                onClick = {
                    if (!serviceReady) {
                        onOpenSettings()
                        return@Button
                    }
                    val amt = amountText.trim().toDoubleOrNull()
                    if (amt == null || amt <= 0.0) {
                        localError = "Enter a valid positive amount (e.g. 50.00)."
                        return@Button
                    }
                    val cleanEmail = email.trim()
                    if (cleanEmail.isNotEmpty() && (!cleanEmail.contains("@") || !cleanEmail.contains("."))) {
                        localError = "Enter a valid email address or leave blank."
                        return@Button
                    }
                    val keys = if (selectedMethodKey == "*") listOf("*") else listOf(selectedMethodKey)
                    onLaunchWebViewCheckout(
                        activeFlow == "OFFRAMP",
                        selectedAsset,
                        keys,
                        amountText.trim(),
                        currency.trim().ifBlank { "USD" },
                        cleanEmail
                    )
                },
                enabled = !state.isLoadingPayMeGate,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (activeFlow == "OFFRAMP") AegisColors.BitcoinOrange else AegisColors.SolanaMint,
                    contentColor = Color(0xFF0B1117)
                )
            ) {
                if (state.isLoadingPayMeGate) {
                    CircularProgressIndicator(modifier = Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.CreditCard, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (!serviceReady) {
                            "Configure Key in Settings"
                        } else if (activeFlow == "OFFRAMP") {
                            "Open Private Sell / Off-Ramp WebView"
                        } else {
                            "Open Private Buy / On-Ramp WebView"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    // Live ChangeNOW On-Ramp, Off-Ramp & Swap Pay Terminal
    SectionCard(borderColor = AegisColors.SolanaMint.copy(alpha = 0.7f)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = UiSharedR.drawable.ic_provider_changenow),
                    contentDescription = "ChangeNOW",
                    modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp))
                )
                Text(
                    text = "ChangeNOW Pay Terminal",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.SolanaMint,
                    modifier = Modifier.weight(1f)
                )
                StatusPill("LIVE TERMINAL", AegisColors.SolanaMint)
            }
            Text(
                text = "Live fiat On-Ramp (Buy), Off-Ramp (Sell), and BTC ↔ SOL instant swap powered by ChangeNOW (zero simulation).",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onOpenChangeNowTerminal(false) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("ChangeNOW Buy", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { onOpenChangeNowTerminal(true) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("ChangeNOW Sell", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

    // Live PayBox Plugin • Google Pay • Apple Pay • MoonPay On-Ramp & Off-Ramp
    val coldCtx = androidx.compose.ui.platform.LocalContext.current
    var coldGpayStatus by remember {
        mutableStateOf<com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.GooglePayDeviceStatus?>(null)
    }
    LaunchedEffect(coldCtx) {
        coldGpayStatus = com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.checkGooglePayStatus(coldCtx)
    }
    SectionCard(borderColor = AegisColors.SolanaPurple.copy(alpha = 0.7f)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = UiSharedR.drawable.ic_provider_moonpay),
                    contentDescription = "PayBox MoonPay Plugin",
                    modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp))
                )
                Text(
                    text = "PayBox • Google Pay • Apple Pay Plugin",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.SolanaPurple,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    text = coldGpayStatus?.statusLabel ?: "PAYBOX LIVE",
                    color = if (coldGpayStatus?.isReadyToPay == true) AegisColors.SuccessGreen else AegisColors.SolanaPurple
                )
            }
            Text(
                text = "Installed PayBox Plugin (paybox.sh) with native Google Pay SDK, WebView PaymentRequest, Apple Pay, and MoonPay BTC/SOL On-Ramp & Off-Ramp (zero simulation).",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            val targetAddr = if (selectedAsset == "SOL") pairing.solanaAddress else pairing.btcReceiveAddress0
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val url = com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.buildMoonPayBuyUrl(
                            assetCode = selectedAsset,
                            walletAddress = targetAddr,
                            fiatCurrency = currency,
                            fiatAmount = amountText,
                            paymentMethod = "google_pay"
                        )
                        onOpenPayBoxPlugin("Google Pay • MoonPay ($selectedAsset)", "Native Android Google Pay On-Ramp", url, "GOOGLE PAY")
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1A73E8), contentColor = Color.White)
                ) {
                    ProviderLogoIcon(key = "googlepay", contentDescription = "Google Pay", sizeDp = 16)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Google Pay", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
                Button(
                    onClick = {
                        val url = com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.buildMoonPayBuyUrl(
                            assetCode = selectedAsset,
                            walletAddress = targetAddr,
                            fiatCurrency = currency,
                            fiatAmount = amountText,
                            paymentMethod = "apple_pay"
                        )
                        onOpenPayBoxPlugin("Apple Pay • MoonPay ($selectedAsset)", "Apple Pay On-Ramp Checkout", url, "APPLE PAY")
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF111827), contentColor = Color.White)
                ) {
                    ProviderLogoIcon(key = "applepay", contentDescription = "Apple Pay", sizeDp = 16)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Apple Pay", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onOpenPayBoxPlugin(
                            "PayBox Plugin (paybox.sh)",
                            "Official MoonPay PayBox Non-Custodial Wallet & MCP Plugin",
                            com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.PAYBOX_APP_URL,
                            "PAYBOX"
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("PayBox Plugin", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { onOpenMoonPayTerminal(true) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("MoonPay Sell", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
            }
            val coldCmScope = androidx.compose.runtime.rememberCoroutineScope()
            val coldCmCtx = androidx.compose.ui.platform.LocalContext.current
            var isCreatingColdCrossmint by remember { mutableStateOf(false) }
            var showColdCmKeys by remember { mutableStateOf(false) }
            var coldCmClientKey by remember {
                mutableStateOf(
                    com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.loadClientApiKey(
                        coldCmCtx,
                        com.aegis.coldwallet.BuildConfig.DEFAULT_CROSSMINT_CLIENT_KEY
                    )
                )
            }
            var coldCmServerKey by remember {
                mutableStateOf(
                    com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.loadServerApiKey(
                        coldCmCtx,
                        com.aegis.coldwallet.BuildConfig.DEFAULT_CROSSMINT_SERVER_KEY
                    )
                )
            }
            var coldSolanaUsdcBalance by remember { mutableStateOf<String?>(null) }
            var coldCrossmintError by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(pairing.solanaAddress) {
                if (pairing.solanaAddress.isNotBlank()) {
                    val bal = com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin
                        .fetchSolanaUsdcBalance(pairing.solanaAddress)
                    coldSolanaUsdcBalance = String.format(java.util.Locale.US, "%.2f", bal.usdcUiAmount)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF059669).copy(alpha = 0.08f))
                    .border(1.dp, Color(0xFF059669).copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Crossmint • Solana USDC (SPL)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF10B981)
                        )
                        Text(
                            text = "USDC Balance: ${coldSolanaUsdcBalance ?: "0.00"} USDC • Solana Mainnet",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                    OutlinedButton(
                        onClick = { showColdCmKeys = !showColdCmKeys },
                        modifier = Modifier.height(30.dp)
                    ) {
                        Text(
                            text = if (showColdCmKeys) "Hide Keys" else "API Keys",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }

                if (showColdCmKeys) {
                    OutlinedTextField(
                        value = coldCmClientKey,
                        onValueChange = { coldCmClientKey = it },
                        label = { Text("Crossmint Client Key (ck_...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = coldCmServerKey,
                        onValueChange = { coldCmServerKey = it },
                        label = { Text("Crossmint Server Key (sk_... with orders.create)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.saveApiKeys(
                                coldCmCtx,
                                coldCmClientKey,
                                coldCmServerKey
                            )
                            coldCrossmintError = null
                            showColdCmKeys = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save Crossmint Keys", style = MaterialTheme.typography.labelSmall)
                    }
                }

                if (coldCrossmintError != null) {
                    Text(
                        text = coldCrossmintError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.DangerRed
                    )
                }

                Button(
                    onClick = {
                        localError = null
                        coldCrossmintError = null
                        val sk = coldCmServerKey.trim()
                        val ck = coldCmClientKey.trim()
                        if (sk.isBlank() || ck.isBlank()) {
                            showColdCmKeys = true
                            coldCrossmintError = "Enter your Crossmint Server Key (sk_... with orders.create) and Client Key (ck_...) above."
                            return@Button
                        }
                        if (pairing.solanaAddress.isBlank()) {
                            coldCrossmintError = "Pair your Cold Vault Solana address first."
                            return@Button
                        }
                        isCreatingColdCrossmint = true
                        coldCmScope.launch {
                            val res = com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.createOnrampOrder(
                                serverApiKey = sk,
                                clientApiKey = ck,
                                walletAddress = pairing.solanaAddress,
                                receiptEmail = email.ifBlank { "buyer@aegiswallet.app" },
                                amountUsd = amountText.ifBlank { "10" }
                            )
                            isCreatingColdCrossmint = false
                            res.onSuccess { order ->
                                onOpenPayBoxPlugin(
                                    "Crossmint Google Pay & Apple Pay",
                                    "Live Crossmint Embedded Checkout (Solana USDC)",
                                    order.checkoutUrl,
                                    "CROSSMINT"
                                )
                            }.onFailure { err ->
                                coldCrossmintError = err.message ?: "Crossmint order creation failed."
                            }
                        }
                    },
                    enabled = !isCreatingColdCrossmint,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669), contentColor = Color.White)
                ) {
                    Text(
                        text = if (isCreatingColdCrossmint) "Connecting Crossmint (Solana USDC)..." else "Crossmint Google Pay & Apple Pay (Solana USDC)",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
internal fun ColdChipButton(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else AegisColors.CardElevated)
            .border(1.dp, if (selected) accent else AegisColors.BorderSubtle, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) accent else AegisColors.TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
