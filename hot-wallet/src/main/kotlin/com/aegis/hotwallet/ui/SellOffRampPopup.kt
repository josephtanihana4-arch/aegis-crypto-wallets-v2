package com.aegis.hotwallet.ui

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CurrencyBitcoin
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aegis.hotwallet.network.LiveOffRampProvider
import com.aegis.hotwallet.network.OffRampCatalog
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors

private enum class SellChoiceMode {
    LIVE_FIAT_OFFRAMP,
    PAYMEGATE_CRYPTO_ORDER
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SellOffRampPopup(
    state: HotWalletUiState,
    onLaunchFiatOffRamp: (
        provider: LiveOffRampProvider,
        asset: CryptoAsset,
        cryptoAmount: String,
        fiatCurrency: String
    ) -> Unit,
    onCreatePayMeGateCryptoSellOrder: (
        fiatAmount: String,
        fiatCurrency: String,
        email: String,
        asset: CryptoAsset
    ) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val incomingSell = state.incomingColdOffRamp
    val coldReq = incomingSell?.request
    val initialKey = state.preselectedOffRampProviderKey ?: coldReq?.preferredProviderKey

    var sellMode by remember(initialKey, coldReq) {
        mutableStateOf(
            if (initialKey == "paymegate_crypto" || coldReq?.offRampMode.equals("PAYMEGATE_CRYPTO_ORDER", ignoreCase = true)) {
                SellChoiceMode.PAYMEGATE_CRYPTO_ORDER
            } else {
                SellChoiceMode.LIVE_FIAT_OFFRAMP
            }
        )
    }
    var selectedProviderKey by remember(initialKey, coldReq) {
        val candidate = initialKey?.takeIf { it.isNotBlank() && it != "paymegate_crypto" } ?: "transak"
        mutableStateOf(OffRampCatalog.findProvider(candidate).key)
    }
    var sellAsset by remember(coldReq) {
        mutableStateOf(if (coldReq?.sellAsset.equals("SOL", ignoreCase = true)) CryptoAsset.SOL else CryptoAsset.BTC)
    }
    var fiatCurrency by remember(coldReq) {
        mutableStateOf(coldReq?.fiatCurrency?.takeIf { it.isNotBlank() } ?: "USD")
    }
    var cryptoAmountText by remember(coldReq) {
        mutableStateOf(coldReq?.sellAmountCrypto.orEmpty())
    }
    var fiatAmountText by remember(coldReq) {
        mutableStateOf(coldReq?.fiatAmountTarget?.takeIf { it.isNotBlank() } ?: "100.00")
    }
    var receiptEmail by remember(state.settings.payMeGateCustomerEmail) {
        mutableStateOf(state.settings.payMeGateCustomerEmail)
    }
    var localError by remember { mutableStateOf<String?>(null) }

    val selectedProvider = remember(selectedProviderKey) { OffRampCatalog.findProvider(selectedProviderKey) }
    val hasPayMeGateKey = state.settings.payMeGateApiKey.isNotBlank()

    val btcPrice = state.prices?.btcUsd ?: 0.0
    val solPrice = state.prices?.solUsd ?: 0.0
    val cryptoNum = cryptoAmountText.trim().toDoubleOrNull() ?: 0.0
    val estUsd = if (cryptoNum > 0.0) cryptoNum * (if (sellAsset == CryptoAsset.BTC) btcPrice else solPrice) else 0.0

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .heightIn(max = 730.dp),
            shape = RoundedCornerShape(20.dp),
            color = AegisColors.SurfaceDark,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.isColdVaultOffRampSource) "Cold Vault Off-Ramp (Sell)" else "Choose How to Sell Crypto",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "Sell Bitcoin (BTC) or Solana (SOL) to Bank / Card / PayPal or PayMeGate Crypto Checkout",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = AegisColors.TextSecondary)
                    }
                }

                // Cold Vault Sell Banner when triggered from Cold Vault QR or Cold Watch-Only Mode
                if (state.isColdVaultOffRampSource) {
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
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill("AIR-GAPPED COLD VAULT SELL", AegisColors.ColdCyan)
                            if (incomingSell?.signatureVerified == true) {
                                StatusPill("ED25519 VERIFIED", AegisColors.SuccessGreen)
                            }
                        }
                        Text(
                            text = "After getting the deposit address inside the Off-Ramp WebView, tap 'Send from Wallet' to build an unsigned PSBT / Solana TX and sign offline in Cold Vault.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                }

                // 2 Primary Sell Choice Cards
                SellModeCard(
                    title = "Sell Crypto → Bank / Card / PayPal (Live Off-Ramp WebView)",
                    subtitle = "Choose Transak, MoonPay, Banxa, Ramp, Guardarian, or Paybis for real fiat payout",
                    icon = Icons.Default.AccountBalance,
                    accent = AegisColors.BitcoinOrange,
                    selected = sellMode == SellChoiceMode.LIVE_FIAT_OFFRAMP,
                    onClick = { sellMode = SellChoiceMode.LIVE_FIAT_OFFRAMP; localError = null }
                )
                SellModeCard(
                    title = "PayMeGate API Crypto Sell / Settlement Checkout",
                    subtitle = "Creates a live PayMeGate POST /v1/orders crypto checkout (30-min locked BTC/SOL rate & status tracking)",
                    icon = Icons.Default.CurrencyBitcoin,
                    accent = AegisColors.SolanaPurple,
                    selected = sellMode == SellChoiceMode.PAYMEGATE_CRYPTO_ORDER,
                    onClick = { sellMode = SellChoiceMode.PAYMEGATE_CRYPTO_ORDER; localError = null }
                )

                // Asset selector + live wallet balance
                HorizontalDivider(color = AegisColors.BorderSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Asset to Sell", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                    Text(
                        text = if (sellAsset == CryptoAsset.BTC) "Bal: ${Formatters.formatBtc(state.btcTotalSats)}" else "Bal: ${Formatters.formatSol(state.solLamports)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = AegisColors.SolanaMint
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SellChip(
                        label = "Bitcoin (BTC)",
                        selected = sellAsset == CryptoAsset.BTC,
                        accent = AegisColors.BitcoinOrange,
                        onClick = { sellAsset = CryptoAsset.BTC },
                        modifier = Modifier.weight(1f)
                    )
                    SellChip(
                        label = "Solana (SOL)",
                        selected = sellAsset == CryptoAsset.SOL,
                        accent = AegisColors.SolanaMint,
                        onClick = { sellAsset = CryptoAsset.SOL },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Provider Picker (when Live Fiat Off-Ramp selected)
                if (sellMode == SellChoiceMode.LIVE_FIAT_OFFRAMP) {
                    Text("Choose Live Off-Ramp Provider", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.BitcoinOrange)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OffRampCatalog.providers.forEach { provider ->
                            SellChip(
                                label = provider.displayName,
                                selected = selectedProviderKey == provider.key,
                                accent = AegisColors.BitcoinOrange,
                                onClick = { selectedProviderKey = provider.key }
                            )
                        }
                    }
                    Text(
                        text = "${selectedProvider.displayName} • Payouts: ${selectedProvider.payoutRails}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AegisColors.SolanaMint
                    )
                }

                // Target Fiat Currency
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("USD", "EUR", "GBP", "CAD").forEach { cur ->
                        SellChip(
                            label = cur,
                            selected = fiatCurrency == cur,
                            accent = AegisColors.ColdCyan,
                            onClick = { fiatCurrency = cur },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (sellMode == SellChoiceMode.LIVE_FIAT_OFFRAMP) {
                    OutlinedTextField(
                        value = cryptoAmountText,
                        onValueChange = { cryptoAmountText = it; localError = null },
                        label = { Text("Amount to Sell in ${sellAsset.name} (optional — or set inside WebView)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (estUsd > 0.0) {
                        Text(
                            text = "≈ ${Formatters.formatUsd(estUsd)} USD at live spot rate",
                            style = MaterialTheme.typography.labelMedium,
                            color = AegisColors.SolanaMint
                        )
                    }
                    Text(
                        text = "Note: PayMeGate's REST API handles Card-to-Crypto On-Ramp & Crypto Checkout (not bank payouts). Choosing a live Off-Ramp provider above opens their real Sell WebView directly to cash out BTC/SOL to your bank or card.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AegisColors.TextMuted
                    )
                } else {
                    if (!hasPayMeGateKey) {
                        Text(
                            text = "PayMeGate X-API-Key is not configured yet. Tap below to add your key in Vault → Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.WarningAmber
                        )
                        OutlinedButton(
                            onClick = { onDismiss(); onOpenSettings() },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Configure PayMeGate API Key in Settings") }
                    }
                    OutlinedTextField(
                        value = fiatAmountText,
                        onValueChange = { fiatAmountText = it; localError = null },
                        label = { Text("PayMeGate Order Amount ($fiatCurrency, e.g. 100.00)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("25.00", "50.00", "100.00", "250.00").forEach { preset ->
                            OutlinedButton(
                                onClick = { fiatAmountText = preset; localError = null },
                                modifier = Modifier.weight(1f)
                            ) { Text(preset.substringBefore("."), style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    OutlinedTextField(
                        value = receiptEmail,
                        onValueChange = { receiptEmail = it; localError = null },
                        label = { Text("Email for PayMeGate Receipt (required)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                localError?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = AegisColors.DangerRed, fontWeight = FontWeight.SemiBold)
                }

                Button(
                    onClick = {
                        if (sellMode == SellChoiceMode.LIVE_FIAT_OFFRAMP) {
                            val cleanAmt = cryptoAmountText.trim()
                            if (cleanAmt.isNotEmpty() && (cleanAmt.toDoubleOrNull() ?: 0.0) <= 0.0) {
                                localError = "Enter a valid positive ${sellAsset.name} amount (or leave blank)."
                                return@Button
                            }
                            onLaunchFiatOffRamp(selectedProvider, sellAsset, cleanAmt, fiatCurrency)
                        } else {
                            if (!hasPayMeGateKey) {
                                localError = "Add your PayMeGate X-API-Key in Vault → Settings first."
                                return@Button
                            }
                            val amtVal = fiatAmountText.trim().toDoubleOrNull()
                            if (amtVal == null || amtVal <= 0.0) {
                                localError = "Enter a valid positive amount (e.g. 100.00)."
                                return@Button
                            }
                            val cleanEmail = receiptEmail.trim()
                            if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
                                localError = "Enter a valid email address for the PayMeGate checkout receipt."
                                return@Button
                            }
                            onCreatePayMeGateCryptoSellOrder(fiatAmountText.trim(), fiatCurrency, cleanEmail, sellAsset)
                        }
                    },
                    enabled = !state.isLoadingPayMeGate,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (sellMode == SellChoiceMode.LIVE_FIAT_OFFRAMP) AegisColors.BitcoinOrange else AegisColors.SolanaPurple,
                        contentColor = if (sellMode == SellChoiceMode.LIVE_FIAT_OFFRAMP) Color(0xFF1F0E00) else Color.White
                    )
                ) {
                    if (state.isLoadingPayMeGate) {
                        CircularProgressIndicator(modifier = Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Opening Live Checkout...")
                    } else {
                        Text(
                            text = if (sellMode == SellChoiceMode.LIVE_FIAT_OFFRAMP) {
                                "Open ${selectedProvider.displayName} WebView (${sellAsset.name} → $fiatCurrency)"
                            } else {
                                "Open PayMeGate Crypto WebView ($fiatAmountText $fiatCurrency)"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SellModeCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) accent.copy(alpha = 0.16f) else AegisColors.CardDark)
            .border(1.5.dp, if (selected) accent else AegisColors.BorderSubtle, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) accent else AegisColors.TextSecondary)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) AegisColors.TextPrimary else AegisColors.TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                if (selected) StatusPill("SELECTED", accent)
            }
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = AegisColors.TextSecondary)
        }
    }
}

@Composable
private fun SellChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.24f) else AegisColors.CardElevated)
            .border(1.dp, if (selected) accent else AegisColors.BorderSubtle, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) AegisColors.TextPrimary else AegisColors.TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
