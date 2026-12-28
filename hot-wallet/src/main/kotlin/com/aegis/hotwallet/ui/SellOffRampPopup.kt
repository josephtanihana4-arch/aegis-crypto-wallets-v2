package com.aegis.hotwallet.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aegis.wallet.ui.R as UiSharedR
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors
import java.net.URLEncoder
import java.util.Locale

/**
 * Exact 20 live PayMeGate payment methods verified from GET https://api.paymegate.com/v1/payment-methods.
 * Used by BuyOnRampTab as fallback display before the first live API fetch completes.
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
    onOpenMoonPayOffRamp: (url: String, asset: CryptoAsset, fiatCurrency: String) -> Unit,
    onOpenChangeNowOffRamp: (asset: CryptoAsset) -> Unit = {},
    onDismiss: () -> Unit
) {
    val incomingSell = state.incomingColdOffRamp
    val coldReq = incomingSell?.request

    var sellAsset by remember(coldReq) {
        mutableStateOf(if (coldReq?.sellAsset.equals("SOL", ignoreCase = true)) CryptoAsset.SOL else CryptoAsset.BTC)
    }
    var fiatCurrency by remember(coldReq) {
        mutableStateOf(coldReq?.fiatCurrency?.takeIf { it.isNotBlank() } ?: "USD")
    }
    var amountText by remember(coldReq) {
        mutableStateOf(coldReq?.fiatAmountTarget?.takeIf { it.isNotBlank() } ?: "100")
    }

    val btcBalance = (state.btcConfirmedSats + state.btcUnconfirmedSats) / 100_000_000.0
    val solBalance = state.solLamports / 1_000_000_000.0
    val btcPrice = state.prices?.btcUsd ?: 0.0
    val solPrice = state.prices?.solUsd ?: 0.0
    val selectedWalletAddr = if (sellAsset == CryptoAsset.BTC) {
        state.effectiveOffRampBtcAddress
    } else {
        state.effectiveOffRampSolAddress
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .clip(RoundedCornerShape(20.dp))
                .border(1.5.dp, AegisColors.SolanaPurple.copy(alpha = 0.75f), RoundedCornerShape(20.dp)),
            color = AegisColors.SurfaceDark,
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header with MoonPay & ChangeNOW logos (PayMeGate Off-Ramp removed)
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
                            painter = painterResource(id = UiSharedR.drawable.ic_provider_moonpay),
                            contentDescription = "MoonPay",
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
                            text = "MoonPay & ChangeNOW Off-Ramp",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "Pick your wallet & crypto to sell to fiat (zero simulation)",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = AegisColors.TextSecondary)
                    }
                }

                // 1. Select Wallet & Crypto to Sell (BTC or SOL)
                Text(
                    text = "1. Pick Crypto Wallet to Sell (BTC or SOL)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val btcSelected = sellAsset == CryptoAsset.BTC
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (btcSelected) AegisColors.BitcoinOrange.copy(alpha = 0.16f) else AegisColors.CardDark)
                            .border(1.5.dp, if (btcSelected) AegisColors.BitcoinOrange else AegisColors.BorderSubtle, RoundedCornerShape(12.dp))
                            .clickable { sellAsset = CryptoAsset.BTC }
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text("Bitcoin (BTC)", fontWeight = FontWeight.Bold, color = if (btcSelected) AegisColors.BitcoinOrange else AegisColors.TextPrimary, style = MaterialTheme.typography.labelLarge)
                        Text("${String.format(Locale.US, "%.8f", btcBalance)} BTC", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextSecondary)
                        Text(Formatters.formatUsd(btcBalance * btcPrice), style = MaterialTheme.typography.labelSmall, color = AegisColors.TextMuted)
                    }

                    val solSelected = sellAsset == CryptoAsset.SOL
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (solSelected) AegisColors.SolanaMint.copy(alpha = 0.16f) else AegisColors.CardDark)
                            .border(1.5.dp, if (solSelected) AegisColors.SolanaMint else AegisColors.BorderSubtle, RoundedCornerShape(12.dp))
                            .clickable { sellAsset = CryptoAsset.SOL }
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text("Solana (SOL)", fontWeight = FontWeight.Bold, color = if (solSelected) AegisColors.SolanaMint else AegisColors.TextPrimary, style = MaterialTheme.typography.labelLarge)
                        Text("${String.format(Locale.US, "%.6f", solBalance)} SOL", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextSecondary)
                        Text(Formatters.formatUsd(solBalance * solPrice), style = MaterialTheme.typography.labelSmall, color = AegisColors.TextMuted)
                    }
                }

                if (selectedWalletAddr.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AegisColors.CardDark)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Detected ${sellAsset.name} Wallet", style = MaterialTheme.typography.labelSmall, color = AegisColors.TextMuted)
                            Text(Formatters.shortenAddress(selectedWalletAddr, 12, 10), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = AegisColors.SolanaMint)
                        }
                        StatusPill("DETECTED", AegisColors.SuccessGreen)
                    }
                }

                // 2. Choose Payout Fiat Currency & Amount
                Text(
                    text = "2. Payout Fiat Currency & Amount",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("USD", "EUR", "GBP").forEach { cur ->
                        val sel = fiatCurrency == cur
                        OutlinedButton(
                            onClick = { fiatCurrency = cur }
                        ) {
                            Text(
                                text = cur,
                                fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.Normal,
                                color = if (sel) AegisColors.SolanaMint else AegisColors.TextSecondary
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Target Amount ($fiatCurrency)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )

                // 3. Launch MoonPay Live Off-Ramp (Primary) or ChangeNOW Live Off-Ramp
                Button(
                    onClick = {
                        val baseCode = if (sellAsset == CryptoAsset.BTC) "btc" else "sol"
                        val quoteCode = fiatCurrency.lowercase(Locale.US)
                        val refundParam = if (selectedWalletAddr.isNotBlank()) {
                            "&refundWalletAddress=${URLEncoder.encode(selectedWalletAddr, "UTF-8")}"
                        } else ""
                        val moonPayUrl = "${com.aegis.hotwallet.BuildConfig.MOONPAY_OFFRAMP_URL}?baseCurrencyCode=$baseCode&quoteCurrencyCode=$quoteCode$refundParam"
                        onOpenMoonPayOffRamp(moonPayUrl, sellAsset, fiatCurrency)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.SolanaPurple,
                        contentColor = Color.White
                    )
                ) {
                    Image(
                        painter = painterResource(id = UiSharedR.drawable.ic_provider_moonpay),
                        contentDescription = "MoonPay",
                        modifier = Modifier.size(20.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sell ${sellAsset.name} via MoonPay Off-Ramp", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { onOpenChangeNowOffRamp(sellAsset) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Image(
                        painter = painterResource(id = UiSharedR.drawable.ic_provider_changenow),
                        contentDescription = "ChangeNOW",
                        modifier = Modifier.size(20.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sell ${sellAsset.name} via ChangeNOW Off-Ramp", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
