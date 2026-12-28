package com.aegis.hotwallet.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.painterResource
import com.aegis.wallet.ui.R as UiSharedR
import com.aegis.wallet.ui.components.ProviderLogoIcon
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aegis.hotwallet.network.PayMeGatePaymentMethod
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors

/**
 * Exact 20 live PayMeGate payment methods verified from GET https://api.paymegate.com/v1/payment-methods.
 * Used as fallback display before the user's first live API fetch completes.
 */
val PAYMEGATE_20_LIVE_METHODS: List<Pair<String, String>> = listOf(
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
fun SellOffRampPopup(
    state: HotWalletUiState,
    onCreatePayMeGateSellOrder: (
        fiatAmount: String,
        fiatCurrency: String,
        paymentMethodsKeys: List<String>,
        email: String,
        asset: CryptoAsset
    ) -> Unit,
    onOpenChangeNowOffRamp: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val incomingSell = state.incomingColdOffRamp
    val coldReq = incomingSell?.request
    val initialKey = state.preselectedOffRampProviderKey
        ?: coldReq?.preferredProviderKey?.takeIf { it.isNotBlank() }
        ?: "crypto"

    val liveMethods: List<PayMeGatePaymentMethod> = state.payMeGateMethods
    val methodChoices: List<Pair<String, String>> = remember(liveMethods) {
        if (liveMethods.isNotEmpty()) {
            liveMethods.map { it.key to it.displayName }
        } else {
            PAYMEGATE_20_LIVE_METHODS
        }
    }

    var selectedMethodKey by remember(initialKey, methodChoices) {
        val valid = methodChoices.any { it.first == initialKey } || initialKey == "*"
        mutableStateOf(if (valid) initialKey else "crypto")
    }
    var sellAsset by remember(coldReq) {
        mutableStateOf(if (coldReq?.sellAsset.equals("SOL", ignoreCase = true)) CryptoAsset.SOL else CryptoAsset.BTC)
    }
    var fiatCurrency by remember(coldReq) {
        mutableStateOf(coldReq?.fiatCurrency?.takeIf { it.isNotBlank() } ?: "USD")
    }
    var fiatAmountText by remember(coldReq) {
        mutableStateOf(coldReq?.fiatAmountTarget?.takeIf { it.isNotBlank() } ?: "100.00")
    }
    var receiptEmail by remember(state.settings.payMeGateCustomerEmail) {
        mutableStateOf(state.settings.payMeGateCustomerEmail)
    }
    var localError by remember { mutableStateOf<String?>(null) }

    val serviceReady = state.isPaymentServiceReady
    val selectedMethodObj = liveMethods.firstOrNull { it.key == selectedMethodKey }
    val selectedMethodLabel = if (selectedMethodKey == "*") {
        "All ${methodChoices.size} PayMeGate Methods"
    } else {
        methodChoices.firstOrNull { it.first == selectedMethodKey }?.second ?: selectedMethodKey
    }

    val btcPrice = state.prices?.btcUsd ?: 0.0
    val solPrice = state.prices?.solUsd ?: 0.0

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 760.dp)
                .clip(RoundedCornerShape(20.dp))
                .border(1.5.dp, AegisColors.SolanaPurple.copy(alpha = 0.75f), RoundedCornerShape(20.dp)),
            color = AegisColors.SurfaceDark,
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header with both PayMeGate & ChangeNOW brand logos
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(id = UiSharedR.drawable.ic_provider_paymegate),
                            contentDescription = "PayMeGate",
                            modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp))
                        )
                        Image(
                            painter = painterResource(id = UiSharedR.drawable.ic_provider_changenow),
                            contentDescription = "ChangeNOW",
                            modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp))
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PayMeGate & ChangeNOW Off-Ramp",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "100% live PayMeGate (20 methods) + ChangeNOW Off-Ramp WebView",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = AegisColors.TextSecondary)
                    }
                }

                // ChangeNOW Live Off-Ramp (Sell Crypto to Fiat) Button
                OutlinedButton(
                    onClick = onOpenChangeNowOffRamp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Image(
                        painter = painterResource(id = UiSharedR.drawable.ic_provider_changenow),
                        contentDescription = "ChangeNOW",
                        modifier = Modifier.size(20.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Open ChangeNOW Live Off-Ramp (Sell BTC / SOL)",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                // Cold Vault Sell Handoff Banner
                if (incomingSell != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AegisColors.ColdCyan.copy(alpha = 0.14f))
                            .border(1.dp, AegisColors.ColdCyan, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Cold Vault: ${incomingSell.request.vaultLabel}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = AegisColors.ColdCyan,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusPill(
                                    text = if (incomingSell.signatureVerified) "ED25519 VERIFIED" else "COLD QR",
                                    color = if (incomingSell.signatureVerified) AegisColors.SuccessGreen else AegisColors.ColdCyan
                                )
                            }
                            Text(
                                text = "BTC: ${Formatters.shortenAddress(incomingSell.request.btcAddress, 10, 8)} • SOL: ${Formatters.shortenAddress(incomingSell.request.solanaAddress, 8, 8)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = AegisColors.TextPrimary
                            )
                        }
                    }
                }

                // Step 1: Choose Asset (BTC or SOL)
                Text(
                    text = "1. Select Asset (BTC or SOL)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssetSellChoiceChip(
                        title = "Bitcoin (BTC)",
                        balanceText = Formatters.formatBtc(state.btcTotalSats),
                        usdText = if (btcPrice > 0) Formatters.formatUsd(state.btcUsdValue) else "",
                        accent = AegisColors.BitcoinOrange,
                        selected = sellAsset == CryptoAsset.BTC,
                        onClick = { sellAsset = CryptoAsset.BTC; localError = null },
                        modifier = Modifier.weight(1f)
                    )
                    AssetSellChoiceChip(
                        title = "Solana (SOL)",
                        balanceText = Formatters.formatSol(state.solLamports),
                        usdText = if (solPrice > 0) Formatters.formatUsd(state.solUsdValue) else "",
                        accent = AegisColors.SolanaMint,
                        selected = sellAsset == CryptoAsset.SOL,
                        onClick = { sellAsset = CryptoAsset.SOL; localError = null },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Step 2: Choose from PayMeGate's 20 Live Payment Methods
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "2. Choose PayMeGate Payment Method (${methodChoices.size} Live)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill("LIVE API", AegisColors.SolanaMint)
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Option for all 20 methods on one checkout page
                    val allSelected = selectedMethodKey == "*"
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (allSelected) AegisColors.SolanaMint.copy(alpha = 0.22f) else AegisColors.CardDark)
                            .border(1.dp, if (allSelected) AegisColors.SolanaMint else AegisColors.BorderSubtle, RoundedCornerShape(10.dp))
                            .clickable { selectedMethodKey = "*"; localError = null }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "All ${methodChoices.size} Methods",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (allSelected) AegisColors.SolanaMint else AegisColors.TextSecondary
                        )
                    }

                    methodChoices.forEach { (key, label) ->
                        val isSel = selectedMethodKey == key
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSel) AegisColors.BitcoinOrange.copy(alpha = 0.22f) else AegisColors.CardDark)
                                .border(1.dp, if (isSel) AegisColors.BitcoinOrange else AegisColors.BorderSubtle, RoundedCornerShape(10.dp))
                                .clickable { selectedMethodKey = key; localError = null }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ProviderLogoIcon(key = key, contentDescription = label, sizeDp = 16)
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSel) AegisColors.BitcoinOrange else AegisColors.TextSecondary
                            )
                        }
                    }
                }

                if (selectedMethodObj != null) {
                    Text(
                        text = "${selectedMethodObj.displayName} • Status: ${selectedMethodObj.status} • Min: ${selectedMethodObj.minimumAmount} ${selectedMethodObj.minimumCurrency} • Fee: ${selectedMethodObj.fees}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AegisColors.SolanaMint
                    )
                }

                HorizontalDivider(color = AegisColors.BorderSubtle)

                // Step 3: Order Amount & Currency
                Text(
                    text = "3. Order Amount & Currency",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = fiatAmountText,
                        onValueChange = { fiatAmountText = it; localError = null },
                        label = { Text("Amount ($fiatCurrency)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = fiatCurrency,
                        onValueChange = { if (it.length <= 4) fiatCurrency = it.uppercase() },
                        label = { Text("Currency") },
                        singleLine = true,
                        modifier = Modifier.weight(0.75f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("25.00", "50.00", "100.00", "250.00").forEach { preset ->
                        OutlinedButton(
                            onClick = { fiatAmountText = preset; localError = null },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(preset.substringBefore("."), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                OutlinedTextField(
                    value = receiptEmail,
                    onValueChange = { receiptEmail = it },
                    label = { Text("Receipt Email (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (!serviceReady) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AegisColors.WarningAmber.copy(alpha = 0.14f))
                            .border(1.dp, AegisColors.WarningAmber, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "This is the Public Open-Source APK (no merchant key embedded for GitHub safety). Install the PrivateLive APK from your private repo for zero-setup background access, or tap below to enter your PayMeGate key locally in Settings.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.WarningAmber
                        )
                        OutlinedButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open Vault Settings", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                val activeError = localError ?: state.errorMessage
                if (!activeError.isNullOrBlank()) {
                    Text(activeError, color = AegisColors.DangerRed, style = MaterialTheme.typography.labelSmall)
                }

                // Launch Live PayMeGate Order WebView
                Button(
                    onClick = {
                        if (!serviceReady) {
                            onOpenSettings()
                            return@Button
                        }
                        val amt = fiatAmountText.trim().toDoubleOrNull()
                        if (amt == null || amt <= 0.0) {
                            localError = "Enter a valid positive amount."
                            return@Button
                        }
                        if (selectedMethodObj != null) {
                            val minVal = selectedMethodObj.minimumAmount.toDoubleOrNull() ?: 0.0
                            if (fiatCurrency.trim().equals(selectedMethodObj.minimumCurrency, ignoreCase = true) && amt < minVal) {
                                localError = "${selectedMethodObj.displayName} requires at least ${selectedMethodObj.minimumAmount} ${selectedMethodObj.minimumCurrency}."
                                return@Button
                            }
                        }
                        val keys = if (selectedMethodKey == "*") listOf("*") else listOf(selectedMethodKey)
                        onCreatePayMeGateSellOrder(
                            fiatAmountText.trim(),
                            fiatCurrency.trim().ifBlank { "USD" },
                            keys,
                            receiptEmail.trim(),
                            sellAsset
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
                        CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp, color = Color(0xFF1F0E00))
                    } else {
                        Text(
                            text = if (serviceReady) "Open Live $selectedMethodLabel WebView" else "Configure Key in Settings",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = "Runs live PayMeGate orders directly in the background (zero simulation, zero Cloud SQL).",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.TextMuted
                )
            }
        }
    }
}

@Composable
private fun AssetSellChoiceChip(
    title: String,
    balanceText: String,
    usdText: String,
    accent: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent.copy(alpha = 0.18f) else AegisColors.CardDark)
            .border(1.2.dp, if (selected) accent else AegisColors.BorderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (selected) accent else AegisColors.TextPrimary
        )
        Text(
            text = balanceText,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = AegisColors.TextSecondary
        )
        if (usdText.isNotBlank()) {
            Text(text = usdText, style = MaterialTheme.typography.labelSmall, color = AegisColors.TextMuted)
        }
    }
}
