package com.aegis.hotwallet.ui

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.CurrencyBitcoin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.hotwallet.network.PayMeGateOrderRecord
import com.aegis.hotwallet.network.PayMeGatePaymentMethod
import com.aegis.hotwallet.network.PayMeGateProductPage
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.KeyValueRow
import com.aegis.wallet.ui.components.SectionCard
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.qr.StaticQrImage
import com.aegis.wallet.ui.theme.AegisColors

enum class BuySubTab {
    ON_RAMP_SERVICES,
    OFF_RAMP_SELL,
    PAYMENT_PAGES
}

private enum class PagePaymentPreset {
    BTC_SOL_CRYPTO,
    BTC_SOL_AND_FIAT,
    FIAT_ON_RAMP_ONLY
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BuyOnRampTab(
    state: HotWalletUiState,
    activeSubTab: BuySubTab,
    onSelectSubTab: (BuySubTab) -> Unit,
    onRefreshPayMeGate: (Boolean) -> Unit,
    onSyncMyWallets: () -> Unit,
    onScanColdOnRampQr: () -> Unit,
    onClearColdOnRamp: () -> Unit,
    onClearColdOffRamp: () -> Unit,
    onOpenPaymentChoicePopup: (String?) -> Unit,
    onOpenSellOffRampPopup: (String?) -> Unit,
    onOpenInAppCheckout: (String, String, String, String?, PayMeGateOrderRecord?) -> Unit,
    onCreatePaymentPage: (
        name: String,
        description: String,
        amount: String,
        currency: String,
        keys: List<String>,
        allowPriceOverride: Boolean,
        acceptedNetworksLabel: String,
        autoSyncBtcAndSol: Boolean
    ) -> Unit,
    onTogglePageActive: (PayMeGateProductPage) -> Unit,
    onRefreshOrder: (PayMeGateOrderRecord) -> Unit,
    onCancelOrder: (PayMeGateOrderRecord) -> Unit,
    onDismissActiveOrder: () -> Unit,
    onOpenSettings: () -> Unit,
    onCopy: (String, String) -> Unit
) {
    val serviceReady = state.isPaymentServiceReady
    val fiatMethods = state.fiatOnRampMethods
    val btcConfigured = !state.payMeGateWallet?.btcWallet.isNullOrBlank()
    val solConfigured = !state.payMeGateWallet?.solanaWallet.isNullOrBlank()

    LaunchedEffect(serviceReady) {
        if (serviceReady && state.payMeGateMethods.isEmpty() && !state.isLoadingPayMeGate) {
            onRefreshPayMeGate(false)
        }
    }

    // ---- Top PayMeGate On-Ramp & Off-Ramp Status & Quick Launcher Card ----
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
                        text = "Live On-Ramp, Off-Ramp & Swap Terminals (Zero Simulation)",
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
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh Payment Service", tint = AegisColors.SolanaMint)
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
                        else -> "SYNCING..."
                    },
                    color = when {
                        !serviceReady -> AegisColors.WarningAmber
                        state.payMeGateHealthy == true -> AegisColors.SuccessGreen
                        state.payMeGateHealthy == false -> AegisColors.DangerRed
                        else -> AegisColors.WarningAmber
                    }
                )
                val totalLiveCount = state.payMeGateMethods.size.takeIf { it > 0 } ?: PAYMEGATE_20_LIVE_METHODS.size
                StatusPill("$totalLiveCount PAYMEGATE METHODS", AegisColors.BitcoinOrange)
                if (serviceReady) {
                    StatusPill("ON-RAMP + OFF-RAMP", AegisColors.SolanaMint)
                }
            }

            if (!serviceReady) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Public Open-Source APK (zero secrets embedded). Install the PrivateLive APK for zero-setup access, or enter your Cloudflare Worker Relay URL or PayMeGate key in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.WarningAmber
                    )
                    OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("Open Vault Settings", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Air-Gapped Cold Vault Destination / Source Banner
            if (state.isColdVaultOnRampTarget || state.isColdVaultOffRampSource) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AegisColors.ColdCyan.copy(alpha = 0.14f))
                        .border(1.dp, AegisColors.ColdCyan, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusPill("AIR-GAPPED COLD VAULT", AegisColors.ColdCyan)
                            if (state.incomingColdOnRamp?.signatureVerified == true || state.incomingColdOffRamp?.signatureVerified == true) {
                                StatusPill("ED25519 VERIFIED", AegisColors.SuccessGreen)
                            }
                        }
                        if (state.incomingColdOnRamp != null || state.incomingColdOffRamp != null) {
                            OutlinedButton(onClick = { onClearColdOnRamp(); onClearColdOffRamp() }) {
                                Text("Reset", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Text(
                        text = "Cold Vault: ${state.effectiveOnRampVaultLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    Text(
                        text = "BTC: ${Formatters.shortenAddress(state.effectiveOffRampBtcAddress, 10, 8)} • SOL: ${Formatters.shortenAddress(state.effectiveOffRampSolAddress, 8, 6)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = AegisColors.ColdCyan
                    )
                }
            }

            // Hero Action Bar: Buy / Crypto WebView + Sell / Off-Ramp Popup + Cold Vault QR Scanner
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (serviceReady) onOpenPaymentChoicePopup(null) else onOpenSettings()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.SolanaMint,
                        contentColor = Color(0xFF041A13)
                    )
                ) {
                    Icon(Icons.Default.CreditCard, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Buy / Crypto", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
                Button(
                    onClick = { onOpenSellOffRampPopup(null) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.BitcoinOrange,
                        contentColor = Color(0xFF1F0E00)
                    )
                ) {
                    Text("Sell / Off-Ramp", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
            }

            // Live ChangeNOW On-Ramp (Buy) + Off-Ramp (Sell) side-by-side with official ChangeNOW logo
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onOpenInAppCheckout(
                            "ChangeNOW On-Ramp (Buy Crypto)",
                            "Live Fiat-to-Crypto On-Ramp (BTC / SOL)",
                            com.aegis.hotwallet.BuildConfig.CHANGENOW_ONRAMP_URL,
                            null,
                            null
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Image(
                        painter = painterResource(id = UiSharedR.drawable.ic_provider_changenow),
                        contentDescription = "ChangeNOW",
                        modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ChangeNOW Buy", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = {
                        onOpenInAppCheckout(
                            "ChangeNOW Off-Ramp (Sell Crypto)",
                            "Live Crypto-to-Fiat Off-Ramp (BTC / SOL)",
                            com.aegis.hotwallet.BuildConfig.CHANGENOW_OFFRAMP_URL,
                            null,
                            null
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Image(
                        painter = painterResource(id = UiSharedR.drawable.ic_provider_changenow),
                        contentDescription = "ChangeNOW",
                        modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ChangeNOW Sell", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
            }

            // Live PayBox x MoonPay On-Ramp (Buy) + Off-Ramp (Sell) side-by-side with official MoonPay logo
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onOpenInAppCheckout(
                            "PayBox • MoonPay On-Ramp (Buy)",
                            "Live MoonPay Fiat-to-Crypto On-Ramp (BTC / SOL)",
                            com.aegis.hotwallet.BuildConfig.MOONPAY_ONRAMP_URL,
                            null,
                            null
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Image(
                        painter = painterResource(id = UiSharedR.drawable.ic_provider_moonpay),
                        contentDescription = "MoonPay",
                        modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("MoonPay Buy", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = {
                        onOpenInAppCheckout(
                            "PayBox • MoonPay Off-Ramp (Sell)",
                            "Live MoonPay Crypto-to-Fiat Off-Ramp (BTC / SOL)",
                            com.aegis.hotwallet.BuildConfig.MOONPAY_OFFRAMP_URL,
                            null,
                            null
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Image(
                        painter = painterResource(id = UiSharedR.drawable.ic_provider_moonpay),
                        contentDescription = "MoonPay",
                        modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("MoonPay Sell", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                }
            }

            // Missing BTC or SOL Payout Wallet Alert on PayMeGate
            if (serviceReady && state.payMeGateWallet != null && (!btcConfigured || !solConfigured)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AegisColors.WarningAmber.copy(alpha = 0.12f))
                        .border(1.dp, AegisColors.WarningAmber.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (!btcConfigured && !solConfigured) "BTC & SOL payouts not synced yet"
                            else if (!btcConfigured) "Bitcoin (BTC) payout address not set on PayMeGate"
                            else "Solana (SOL) payout address not set on PayMeGate",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.WarningAmber
                        )
                        Text(
                            text = "Tap Sync so BTC & SOL both appear in PayMeGate checkout.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onSyncMyWallets,
                        enabled = !state.isLoadingPayMeGate,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AegisColors.WarningAmber,
                            contentColor = Color(0xFF1F1400)
                        )
                    ) {
                        Text("Sync", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }

    // ---- 3-Tab Switcher: On-Ramp (Buy) | Off-Ramp (Sell) | BTC & SOL Pages ----
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BuySegmentTab(
            label = "On-Ramp",
            selected = activeSubTab == BuySubTab.ON_RAMP_SERVICES,
            accent = AegisColors.SolanaMint,
            onClick = { onSelectSubTab(BuySubTab.ON_RAMP_SERVICES) },
            modifier = Modifier.weight(1f)
        )
        BuySegmentTab(
            label = "Off-Ramp Sell",
            selected = activeSubTab == BuySubTab.OFF_RAMP_SELL,
            accent = AegisColors.BitcoinOrange,
            onClick = { onSelectSubTab(BuySubTab.OFF_RAMP_SELL) },
            modifier = Modifier.weight(1f)
        )
        BuySegmentTab(
            label = "Pages (${state.payMeGatePages.size})",
            selected = activeSubTab == BuySubTab.PAYMENT_PAGES,
            accent = AegisColors.SolanaPurple,
            onClick = { onSelectSubTab(BuySubTab.PAYMENT_PAGES) },
            modifier = Modifier.weight(1f)
        )
    }

    when (activeSubTab) {
        BuySubTab.ON_RAMP_SERVICES -> {
            if (!serviceReady) {
                SectionCard(borderColor = AegisColors.WarningAmber.copy(alpha = 0.6f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Private PayMeGate On-Ramp Service", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.WarningAmber)
                        Text("This is the Public Open-Source APK. Install the PrivateLive APK from your private repo for built-in background access, or configure your own PayMeGate key locally in Vault Settings.", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
                        Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                            Text("Open Vault Settings")
                        }
                    }
                }
            } else {
                OnRampServicesSection(
                    state = state,
                    fiatMethods = fiatMethods,
                    btcConfigured = btcConfigured,
                    solConfigured = solConfigured,
                    onRefreshPayMeGate = onRefreshPayMeGate,
                    onSyncMyWallets = onSyncMyWallets,
                    onOpenPaymentChoicePopup = onOpenPaymentChoicePopup,
                    onOpenInAppCheckout = onOpenInAppCheckout,
                    onRefreshOrder = onRefreshOrder,
                    onCancelOrder = onCancelOrder,
                    onDismissActiveOrder = onDismissActiveOrder,
                    onCopy = onCopy
                )
            }
        }
        BuySubTab.OFF_RAMP_SELL -> {
            OffRampSellSection(
                state = state,
                serviceReady = serviceReady,
                onOpenSellOffRampPopup = onOpenSellOffRampPopup,
                onScanColdOnRampQr = onScanColdOnRampQr,
                onOpenSettings = onOpenSettings
            )
        }
        BuySubTab.PAYMENT_PAGES -> {
            if (!serviceReady) {
                SectionCard(borderColor = AegisColors.WarningAmber.copy(alpha = 0.6f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Private PayMeGate Hosted Pages", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.WarningAmber)
                        Text("This is the Public Open-Source APK. Install the PrivateLive APK from your private repo for built-in background access, or configure your own PayMeGate key locally in Vault Settings.", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
                        Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                            Text("Open Vault Settings")
                        }
                    }
                }
            } else {
                BtcSolPaymentPagesSection(
                    state = state,
                    fiatMethods = fiatMethods,
                    btcConfigured = btcConfigured,
                    solConfigured = solConfigured,
                    onSyncMyWallets = onSyncMyWallets,
                    onCreatePaymentPage = onCreatePaymentPage,
                    onTogglePageActive = onTogglePageActive,
                    onOpenInAppCheckout = { title, subtitle, url ->
                        onOpenInAppCheckout(title, subtitle, url, null, null)
                    },
                    onCopy = onCopy
                )
            }
        }
    }
}

@Composable
private fun OnRampServicesSection(
    state: HotWalletUiState,
    fiatMethods: List<PayMeGatePaymentMethod>,
    btcConfigured: Boolean,
    solConfigured: Boolean,
    onRefreshPayMeGate: (Boolean) -> Unit,
    onSyncMyWallets: () -> Unit,
    onOpenPaymentChoicePopup: (String?) -> Unit,
    onOpenInAppCheckout: (String, String, String, String?, PayMeGateOrderRecord?) -> Unit,
    onRefreshOrder: (PayMeGateOrderRecord) -> Unit,
    onCancelOrder: (PayMeGateOrderRecord) -> Unit,
    onDismissActiveOrder: () -> Unit,
    onCopy: (String, String) -> Unit
) {
    val context = LocalContext.current

    // Active Checkout Card (when user returned from WebView or dismissed overlay)
    state.activeCheckoutOrder?.let { order ->
        val singleConcrete = order.paymentMethodsKeys.size == 1 && order.paymentMethodsKeys.first() != "*"
        val directUrl = if (singleConcrete && order.directPaymentLink.isNotBlank()) order.directPaymentLink else null
        SectionCard(borderColor = AegisColors.SuccessGreen, backgroundColor = AegisColors.SuccessGreen.copy(alpha = 0.08f)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill("LIVE ORDER: ${order.status}", if (order.status == "PAID") AegisColors.SuccessGreen else AegisColors.BitcoinOrange)
                    OutlinedButton(onClick = onDismissActiveOrder) { Text("Hide") }
                }
                Text(
                    text = "${order.amount} ${order.currency} → ${order.targetAsset.ifBlank { "Crypto" }}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                KeyValueRow("Order UUID", Formatters.shortenAddress(order.orderUUID, 10, 8), monospace = true)
                if (order.paymentMethodsKeys.isNotEmpty()) {
                    KeyValueRow("Enabled Methods", order.paymentMethodsKeys.joinToString(", "))
                }
                if (order.feePercent.isNotBlank()) {
                    KeyValueRow("PayMeGate Platform Fee", "${order.feePercent}% (${order.platformFeeAmount} ${order.currency})")
                }
                if (order.netAmount.isNotBlank()) {
                    KeyValueRow("Net Settlement", "${order.netAmount} ${order.currency}", valueColor = AegisColors.SolanaMint)
                }
                if (order.checkoutUrl.isNotBlank()) {
                    Button(
                        onClick = {
                            onOpenInAppCheckout(
                                "PayMeGate Live Checkout",
                                "${order.amount} ${order.currency} • ${order.targetAsset.ifBlank { "Crypto" }}",
                                order.checkoutUrl,
                                directUrl,
                                order
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = AegisColors.SuccessGreen, contentColor = Color(0xFF002116))
                    ) {
                        Text("Open Checkout Inside App", fontWeight = FontWeight.Bold)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { openExternalUrl(context, directUrl ?: order.checkoutUrl) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Browser")
                        }
                        OutlinedButton(
                            onClick = { onCopy("Checkout URL", order.checkoutUrl) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy")
                        }
                        OutlinedButton(
                            onClick = { onRefreshOrder(order) },
                            enabled = !state.isLoadingPayMeGate,
                            modifier = Modifier.weight(1f)
                        ) { Text("Status") }
                    }
                }
            }
        }
    }

    // ---- Immediately Visible Live Fiat On-Ramp Services Cards ----
    SectionCard(borderColor = AegisColors.SolanaMint.copy(alpha = 0.6f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Live Fiat On-Ramp Services",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.SolanaMint
                    )
                    Text(
                        text = "Tap any service below to open the Payment Choice popup and pay immediately with card, bank, or mobile wallet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.TextSecondary
                    )
                }
            }

            if (state.isLoadingPayMeGate && fiatMethods.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.height(20.dp).width(20.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Loading live on-ramp providers from PayMeGate...", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
                }
            } else if (fiatMethods.isEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Could not load live Fiat On-Ramp providers yet. Check internet connection and tap Retry.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.WarningAmber
                    )
                    Button(
                        onClick = { onRefreshPayMeGate(true) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Retry Loading On-Ramp Services") }
                }
            } else {
                // 1-tap "All Fiat On-Ramps" banner card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AegisColors.SolanaMint.copy(alpha = 0.14f))
                        .border(1.dp, AegisColors.SolanaMint, RoundedCornerShape(12.dp))
                        .clickable { onOpenPaymentChoicePopup(null) }
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "All ${fiatMethods.size} Fiat On-Ramps Combined",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "Stripe, Coinbase Pay, Apple Pay, Google Pay, PayPal, Cash App, Venmo, Transak & more",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                    StatusPill("BUY →", AegisColors.SolanaMint)
                }

                // 2-Column Live Provider Cards
                fiatMethods.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { method ->
                            OnRampServiceCard(
                                method = method,
                                onClick = { onOpenPaymentChoicePopup(method.key) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    // ---- Direct Crypto Payment Choice Card (Solana SOL & Bitcoin BTC) ----
    SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.65f)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.CurrencyBitcoin, contentDescription = null, tint = AegisColors.BitcoinOrange)
                    Column {
                        Text(
                            text = "Pay with Crypto (Bitcoin & Solana)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "Direct PayMeGate crypto checkout settling to your BTC & SOL addresses",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                }
            }
            state.payMeGateWallet?.let { w ->
                KeyValueRow(
                    "BTC Payout",
                    if (w.btcWallet.isNotBlank()) Formatters.shortenAddress(w.btcWallet) else "Not synced yet",
                    valueColor = if (btcConfigured) AegisColors.SuccessGreen else AegisColors.WarningAmber,
                    monospace = btcConfigured
                )
                KeyValueRow(
                    "SOL Payout",
                    if (w.solanaWallet.isNotBlank()) Formatters.shortenAddress(w.solanaWallet) else "Not synced yet",
                    valueColor = if (solConfigured) AegisColors.SuccessGreen else AegisColors.WarningAmber,
                    monospace = solConfigured
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onOpenPaymentChoicePopup("crypto") },
                    modifier = Modifier.weight(1.2f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.BitcoinOrange,
                        contentColor = Color(0xFF1F0E00)
                    )
                ) {
                    Text("Pay with BTC / SOL", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onSyncMyWallets,
                    enabled = !state.isLoadingPayMeGate,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Sync Wallets")
                }
            }
        }
    }

    // ---- Recent Live PayMeGate Orders ----
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Recent Live PayMeGate Orders (${state.payMeGateOrders.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary
            )
            if (state.payMeGateOrders.isEmpty()) {
                Text(
                    text = "No orders yet. Tap any Fiat On-Ramp card above or tap 'Choose Payment' to launch a live checkout.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.TextSecondary
                )
            } else {
                state.payMeGateOrders.forEach { order ->
                    val singleConcrete = order.paymentMethodsKeys.size == 1 && order.paymentMethodsKeys.first() != "*"
                    val directUrl = if (singleConcrete && order.directPaymentLink.isNotBlank()) order.directPaymentLink else null
                    SectionCard(backgroundColor = AegisColors.CardElevated) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${order.amount} ${order.currency} (${order.targetAsset.ifBlank { "Crypto" }})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = AegisColors.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusPill(
                                    text = order.status,
                                    color = when (order.status) {
                                        "PAID" -> AegisColors.SuccessGreen
                                        "CANCELLED", "FAILED", "EXPIRED" -> AegisColors.DangerRed
                                        else -> AegisColors.WarningAmber
                                    }
                                )
                            }
                            if (order.paymentMethodsKeys.isNotEmpty()) {
                                Text(
                                    text = "Methods: ${order.paymentMethodsKeys.joinToString(", ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AegisColors.SolanaMint
                                )
                            }
                            Text(
                                text = "ID: ${order.orderUUID}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = AegisColors.TextMuted
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (order.status == "UNPAID" && order.checkoutUrl.isNotBlank()) {
                                    Button(
                                        onClick = {
                                            onOpenInAppCheckout(
                                                "PayMeGate Checkout",
                                                "${order.amount} ${order.currency} • Order ${order.orderUUID.take(8)}…",
                                                order.checkoutUrl,
                                                directUrl,
                                                order
                                            )
                                        },
                                        modifier = Modifier.weight(1.2f)
                                    ) { Text("Pay Now") }
                                }
                                OutlinedButton(
                                    onClick = { onRefreshOrder(order) },
                                    enabled = !state.isLoadingPayMeGate,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Status") }
                                if (order.status == "UNPAID") {
                                    OutlinedButton(
                                        onClick = { onCancelOrder(order) },
                                        enabled = !state.isLoadingPayMeGate,
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AegisColors.DangerRed)
                                    ) { Text("Cancel") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BtcSolPaymentPagesSection(
    state: HotWalletUiState,
    fiatMethods: List<PayMeGatePaymentMethod>,
    btcConfigured: Boolean,
    solConfigured: Boolean,
    onSyncMyWallets: () -> Unit,
    onCreatePaymentPage: (
        name: String,
        description: String,
        amount: String,
        currency: String,
        keys: List<String>,
        allowPriceOverride: Boolean,
        acceptedNetworksLabel: String,
        autoSyncBtcAndSol: Boolean
    ) -> Unit,
    onTogglePageActive: (PayMeGateProductPage) -> Unit,
    onOpenInAppCheckout: (String, String, String) -> Unit,
    onCopy: (String, String) -> Unit
) {
    val context = LocalContext.current

    val coldReq = state.incomingColdOnRamp?.request
    var pageTitle by remember(coldReq) {
        mutableStateOf(
            coldReq?.pageTitle?.takeIf { it.isNotBlank() }
                ?: if (state.isColdVaultOnRampTarget) "${state.effectiveOnRampVaultLabel} BTC & SOL Page"
                else "Bitcoin & Solana Payment Page"
        )
    }
    var pageDescription by remember(coldReq) {
        mutableStateOf(
            if (state.isColdVaultOnRampTarget) "Pay with Solana (SOL), Bitcoin (BTC), or Fiat On-Ramp — settles to Air-Gapped Cold Vault"
            else "Pay with Solana (SOL), Bitcoin (BTC), or Fiat On-Ramp via PayMeGate"
        )
    }
    var amountText by remember(coldReq) { mutableStateOf(coldReq?.amountDecimal?.takeIf { it.isNotBlank() } ?: "25.00") }
    var currency by remember(coldReq) { mutableStateOf(coldReq?.currency?.takeIf { it.isNotBlank() } ?: "USD") }
    var allowCustomAmount by remember(coldReq) { mutableStateOf(coldReq?.allowCustomAmount ?: true) }
    var paymentPreset by remember { mutableStateOf(PagePaymentPreset.BTC_SOL_AND_FIAT) }
    val walletMismatch = state.isColdVaultOnRampTarget && (
        state.payMeGateWallet?.btcWallet != state.effectiveOnRampBtcAddress ||
            state.payMeGateWallet?.solanaWallet != state.effectiveOnRampSolAddress
        )
    var autoSyncBtcAndSol by remember(btcConfigured, solConfigured, walletMismatch) {
        mutableStateOf(!btcConfigured || !solConfigured || walletMismatch)
    }
    var localError by remember { mutableStateOf<String?>(null) }
    var expandedQrPageId by remember { mutableStateOf<String?>(null) }

    // ---- Create Live Hosted PayMeGate Payment Page Form (POST /v1/products) ----
    SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.7f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (state.isColdVaultOnRampTarget) "Create Cold Vault Page (Solana & BTC)" else "Create PayMeGate Page (Solana & BTC)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = AegisColors.TextPrimary
            )
            Text(
                text = "Creates a real reusable hosted page at paymegate.com/checkout/{id} connected to your live Bitcoin (BTC) & Solana (SOL) wallets.",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )

            // Wallet settlement summary
            SectionCard(backgroundColor = AegisColors.CardElevated) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (state.isColdVaultOnRampTarget) "Cold Vault Settlement Addresses (${state.effectiveOnRampVaultLabel})" else "Settlement Addresses for This Page",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (state.isColdVaultOnRampTarget) AegisColors.ColdCyan else AegisColors.SolanaMint
                    )
                    KeyValueRow(
                        if (state.isColdVaultOnRampTarget) "Cold BTC (bc1q)" else "Aegis BTC (bc1q)",
                        Formatters.shortenAddress(state.effectiveOnRampBtcAddress, 10, 8),
                        monospace = true
                    )
                    KeyValueRow(
                        if (state.isColdVaultOnRampTarget) "Cold SOL" else "Aegis SOL",
                        Formatters.shortenAddress(state.effectiveOnRampSolAddress, 10, 8),
                        monospace = true
                    )
                    KeyValueRow(
                        "PayMeGate Status",
                        when {
                            btcConfigured && solConfigured && !walletMismatch -> "BTC & SOL Live on PayMeGate"
                            walletMismatch -> "Will sync Cold Vault BTC & SOL on create"
                            solConfigured && !btcConfigured -> "SOL Live • BTC will sync on create"
                            btcConfigured && !solConfigured -> "BTC Live • SOL will sync on create"
                            else -> "Will sync BTC & SOL on create"
                        },
                        valueColor = if (btcConfigured && solConfigured && !walletMismatch) AegisColors.SuccessGreen else AegisColors.WarningAmber
                    )
                }
            }

            // Payment options offered on this hosted page
            Text("Accepted Payments on This Page", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BuySegmentTab(
                    label = "BTC & SOL\n+ Cards",
                    selected = paymentPreset == PagePaymentPreset.BTC_SOL_AND_FIAT,
                    accent = AegisColors.SolanaPurple,
                    onClick = { paymentPreset = PagePaymentPreset.BTC_SOL_AND_FIAT },
                    modifier = Modifier.weight(1f)
                )
                BuySegmentTab(
                    label = "BTC & SOL\nCrypto Only",
                    selected = paymentPreset == PagePaymentPreset.BTC_SOL_CRYPTO,
                    accent = AegisColors.BitcoinOrange,
                    onClick = { paymentPreset = PagePaymentPreset.BTC_SOL_CRYPTO },
                    modifier = Modifier.weight(1f)
                )
                BuySegmentTab(
                    label = "Fiat On-Ramp\nCards Only",
                    selected = paymentPreset == PagePaymentPreset.FIAT_ON_RAMP_ONLY,
                    accent = AegisColors.SolanaMint,
                    onClick = { paymentPreset = PagePaymentPreset.FIAT_ON_RAMP_ONLY },
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = pageTitle,
                onValueChange = { pageTitle = it; localError = null },
                label = { Text("Payment Page Title (shown to payers)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = pageDescription,
                onValueChange = { pageDescription = it },
                label = { Text("Description (optional)") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("USD", "EUR", "GBP", "CAD").forEach { cur ->
                    BuySegmentTab(
                        label = cur,
                        selected = currency == cur,
                        accent = AegisColors.ColdCyan,
                        onClick = { currency = cur },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it; localError = null },
                label = { Text("Default Price ($currency)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("10.00", "25.00", "50.00", "100.00").forEach { preset ->
                    OutlinedButton(
                        onClick = { amountText = preset; localError = null },
                        modifier = Modifier.weight(1f)
                    ) { Text(preset.substringBefore("."), style = MaterialTheme.typography.labelSmall) }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { allowCustomAmount = !allowCustomAmount },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = allowCustomAmount, onCheckedChange = { allowCustomAmount = it })
                Text(
                    text = "Allow payers to enter their own custom amount",
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.TextPrimary
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { autoSyncBtcAndSol = !autoSyncBtcAndSol },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = autoSyncBtcAndSol, onCheckedChange = { autoSyncBtcAndSol = it })
                Text(
                    text = "Sync my Aegis BTC & SOL addresses to PayMeGate when creating page",
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.TextPrimary
                )
            }

            localError?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = AegisColors.DangerRed, fontWeight = FontWeight.SemiBold)
            }

            Button(
                onClick = {
                    val cleanName = pageTitle.trim()
                    if (cleanName.isEmpty()) {
                        localError = "Enter a title for your PayMeGate payment page."
                        return@Button
                    }
                    val amtVal = amountText.trim().toDoubleOrNull()
                    if (amtVal == null || amtVal <= 0.0) {
                        localError = "Enter a valid default amount greater than 0."
                        return@Button
                    }
                    val keys = when (paymentPreset) {
                        PagePaymentPreset.BTC_SOL_CRYPTO -> listOf("crypto")
                        PagePaymentPreset.BTC_SOL_AND_FIAT -> listOf("*")
                        PagePaymentPreset.FIAT_ON_RAMP_ONLY -> {
                            if (fiatMethods.isNotEmpty()) fiatMethods.map { it.key }
                            else listOf("stripe", "coinbase", "applepay", "googlepay", "paypal", "cashapp", "venmo", "creditcard", "transak")
                        }
                    }
                    val networksLabel = when (paymentPreset) {
                        PagePaymentPreset.BTC_SOL_CRYPTO -> "BTC + SOL Crypto"
                        PagePaymentPreset.BTC_SOL_AND_FIAT -> "BTC + SOL + Fiat On-Ramp"
                        PagePaymentPreset.FIAT_ON_RAMP_ONLY -> "Fiat On-Ramp (BTC/SOL)"
                    }
                    onCreatePaymentPage(
                        cleanName,
                        pageDescription,
                        amountText.trim(),
                        currency,
                        keys,
                        allowCustomAmount,
                        networksLabel,
                        autoSyncBtcAndSol
                    )
                },
                enabled = !state.isLoadingPayMeGate,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AegisColors.BitcoinOrange,
                    contentColor = Color(0xFF1F0E00)
                )
            ) {
                if (state.isLoadingPayMeGate) {
                    CircularProgressIndicator(modifier = Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Creating Live Page...")
                } else {
                    Text("Create Live PayMeGate Page (BTC & SOL)", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // ---- List of Live Hosted PayMeGate Payment Pages (GET /v1/products) ----
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Your Live PayMeGate Pages (${state.payMeGatePages.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                OutlinedButton(onClick = onSyncMyWallets, enabled = !state.isLoadingPayMeGate) {
                    Icon(Icons.Default.Sync, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Sync BTC/SOL", style = MaterialTheme.typography.labelSmall)
                }
            }

            if (state.payMeGatePages.isEmpty()) {
                Text(
                    text = "No hosted PayMeGate payment pages yet. Use the form above to create a permanent paymegate.com payment page accepting Bitcoin (BTC), Solana (SOL), and Fiat On-Ramps!",
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.TextSecondary
                )
            } else {
                state.payMeGatePages.forEach { page ->
                    val showQr = expandedQrPageId == page.productUUID
                    SectionCard(
                        backgroundColor = AegisColors.CardElevated,
                        borderColor = if (page.active) AegisColors.SolanaMint.copy(alpha = 0.45f) else AegisColors.BorderSubtle
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = page.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = AegisColors.TextPrimary
                                    )
                                    Text(
                                        text = "${page.amount} ${page.currency}${if (page.allowPriceOverride) " • Custom amount allowed" else " • Fixed price"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AegisColors.SolanaMint
                                    )
                                }
                                StatusPill(
                                    text = if (page.active) "LIVE" else "PAUSED",
                                    color = if (page.active) AegisColors.SuccessGreen else AegisColors.WarningAmber
                                )
                            }
                            if (page.description.isNotBlank()) {
                                Text(page.description, style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
                            }
                            val methodsSummary = when {
                                page.paymentMethodsKeys == listOf("*") -> "All Methods (Fiat On-Ramp + BTC/SOL Crypto)"
                                page.paymentMethodsKeys == listOf("crypto") -> "Crypto Checkout (BTC & SOL)"
                                else -> page.paymentMethodsKeys.joinToString(", ")
                            }
                            Text("Accepts: $methodsSummary", style = MaterialTheme.typography.labelSmall, color = AegisColors.BitcoinOrange)
                            Text(
                                text = page.checkoutUrl,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = AegisColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (showQr && page.checkoutUrl.isNotBlank()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    StaticQrImage(content = page.checkoutUrl)
                                    Text(
                                        text = "Scan to open live PayMeGate payment page",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AegisColors.TextSecondary
                                    )
                                }
                            }

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = {
                                        onOpenInAppCheckout(
                                            page.name,
                                            "${page.amount} ${page.currency} • PayMeGate Page",
                                            page.checkoutUrl
                                        )
                                    },
                                    modifier = Modifier.weight(1.3f)
                                ) { Text("Open Page") }
                                OutlinedButton(
                                    onClick = { onCopy("Payment Page URL", page.checkoutUrl) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Copy")
                                }
                                OutlinedButton(
                                    onClick = { expandedQrPageId = if (showQr) null else page.productUUID }
                                ) {
                                    Icon(Icons.Default.QrCode2, contentDescription = "QR")
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { openExternalUrl(context, page.checkoutUrl) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Open in Browser", style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = { onTogglePageActive(page) },
                                    enabled = !state.isLoadingPayMeGate,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (page.active) "Pause Page" else "Activate", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnRampServiceCard(
    method: PayMeGatePaymentMethod,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(AegisColors.CardElevated)
            .border(1.dp, AegisColors.BorderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = method.displayName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "Pay →",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = AegisColors.SolanaMint
            )
        }
        Text(
            text = "Min ${method.minimumAmount} ${method.minimumCurrency}",
            style = MaterialTheme.typography.labelSmall,
            color = AegisColors.TextSecondary
        )
        if (method.fees.isNotBlank()) {
            Text(
                text = "Fee: ${method.fees}",
                style = MaterialTheme.typography.labelSmall,
                color = AegisColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OffRampSellSection(
    state: HotWalletUiState,
    serviceReady: Boolean,
    onOpenSellOffRampPopup: (String?) -> Unit,
    onScanColdOnRampQr: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val liveMethods = state.payMeGateMethods
    val displayMethods: List<Triple<String, String, String>> = remember(liveMethods) {
        if (liveMethods.isNotEmpty()) {
            liveMethods.map {
                Triple(
                    it.key,
                    it.displayName,
                    "Min ${it.minimumAmount} ${it.minimumCurrency} • ${it.fees}"
                )
            }
        } else {
            PAYMEGATE_20_LIVE_METHODS.map { (k, name) ->
                Triple(k, name, "PayMeGate Live API (v1)")
            }
        }
    }

    // 1. All 20 Live PayMeGate Payment Methods (POST /v1/orders WebView)
    SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.7f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PayMeGate ${displayMethods.size} Live Payment Methods",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = AegisColors.BitcoinOrange
                    )
                    Text(
                        text = "All ${displayMethods.size} live providers run directly in the app's PayMeGate background service (zero simulation, no user API key required). Tap any method to launch the live PayMeGate WebView.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.TextSecondary
                    )
                }
            }

            // 2-Column Grid of all 20 Live PayMeGate Payment Methods
            displayMethods.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { (key, displayName, meta) ->
                        PayMeGateSellMethodCard(
                            displayName = displayName,
                            meta = meta,
                            isCrypto = key == "crypto",
                            onClick = { onOpenSellOffRampPopup(key) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }

            if (serviceReady) {
                Button(
                    onClick = { onOpenSellOffRampPopup("*") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.BitcoinOrange,
                        contentColor = Color(0xFF1F0E00)
                    )
                ) {
                    Text("Open PayMeGate All-${displayMethods.size} Checkout WebView", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // 2. Air-Gapped Cold Vault Sell / Checkout Guide
    SectionCard(borderColor = AegisColors.ColdCyan.copy(alpha = 0.55f)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill("COLD VAULT AIR-GAPPED FLOW", AegisColors.ColdCyan)
            Text(
                text = "1. Build a Cold Sell / Checkout QR inside Aegis Cold Vault → On-Ramp → Sell / Off-Ramp (choosing any of the 20 PayMeGate methods).\n2. Scan it here to launch the live PayMeGate WebView.\n3. Tap 'Send BTC/SOL →' inside the WebView to build an unsigned PSBT / Solana TX, sign offline in Cold Vault, and broadcast to Mainnet!",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            OutlinedButton(
                onClick = onScanColdOnRampQr,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Scan Cold Vault Off-Ramp / Ramp QR")
            }
        }
    }
}

@Composable
private fun PayMeGateSellMethodCard(
    displayName: String,
    meta: String,
    isCrypto: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (isCrypto) AegisColors.SolanaMint else AegisColors.BitcoinOrange
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(AegisColors.CardElevated)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "Open →",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
        Text(
            text = meta,
            style = MaterialTheme.typography.labelSmall,
            color = AegisColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BuySegmentTab(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else AegisColors.CardDark)
            .border(1.2.dp, if (selected) accent else AegisColors.BorderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) accent else AegisColors.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold
        )
    }
}
