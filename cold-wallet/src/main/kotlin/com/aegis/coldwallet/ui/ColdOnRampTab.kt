package com.aegis.coldwallet.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.airgap.PaymentUriParser
import com.aegis.wallet.core.bitcoin.BitcoinSigner
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.KeyValueRow
import com.aegis.wallet.ui.components.SectionCard
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.qr.AnimatedAirGapQrDisplay
import com.aegis.wallet.ui.qr.StaticQrImage
import com.aegis.wallet.ui.theme.AegisColors

private val OFFLINE_ONRAMP_PROVIDERS = listOf(
    "" to "All Fiat On-Ramps",
    "stripe" to "Stripe",
    "coinbase" to "Coinbase Pay",
    "applepay" to "Apple Pay",
    "googlepay" to "Google Pay",
    "paypal" to "PayPal",
    "cashapp" to "Cash App",
    "venmo" to "Venmo",
    "creditcard" to "Credit Card",
    "transak" to "Transak",
    "topper" to "Topper",
    "banxa" to "Banxa",
    "revolut" to "Revolut"
)

private val OFFLINE_OFFRAMP_PROVIDERS = listOf(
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
    onGenerateColdOnRamp: (
        btcIndex: Int,
        solAccountIndex: Int,
        targetAsset: String,
        paymentMode: String,
        preferredProviderKey: String,
        amountDecimal: String,
        currency: String,
        pageTitle: String,
        allowCustomAmount: Boolean,
        pinOptional: String?
    ) -> Unit,
    onExportOnRampFile: (GeneratedColdOnRamp) -> Unit,
    onClearGeneratedOnRamp: () -> Unit,
    onGenerateColdOffRamp: (
        btcIndex: Int,
        solAccountIndex: Int,
        sellAsset: String,
        sellAmountCrypto: String,
        fiatCurrency: String,
        fiatAmountTarget: String,
        offRampMode: String,
        preferredProviderKey: String,
        pinOptional: String?
    ) -> Unit,
    onExportOffRampFile: (GeneratedColdOffRamp) -> Unit,
    onClearGeneratedOffRamp: () -> Unit,
    onCopy: (String, String) -> Unit
) {
    var subMode by remember { mutableStateOf("ON_RAMP") } // "ON_RAMP", "OFF_RAMP", "PAYMENT_QR"

    val btcAddresses = remember(pairing.btcAccountZpub, pairing.btcReceiveCount) {
        List(pairing.btcReceiveCount.coerceIn(1, 25)) { idx ->
            if (idx == 0) pairing.btcReceiveAddress0
            else BitcoinSigner.deriveWatchOnlyAddress(pairing.btcAccountZpub, 0, idx).first
        }
    }
    val solAccounts = remember(pairing.solanaAccounts, pairing.solanaAddress) {
        pairing.resolvedSolanaAccounts()
    }

    var selectedBtcIdx by remember(btcAddresses.size) { mutableIntStateOf(0) }
    var selectedSolListIdx by remember(solAccounts.size) { mutableIntStateOf(0) }
    val safeBtcIdx = selectedBtcIdx.coerceIn(0, btcAddresses.lastIndex)
    val safeSolAcct = solAccounts[selectedSolListIdx.coerceIn(0, solAccounts.lastIndex)]
    val activeBtcAddr = btcAddresses[safeBtcIdx]

    // Top explanation card (strictly zero-internet air-gapped handoff to Hot Wallet WebView!)
    SectionCard(borderColor = AegisColors.ColdCyan.copy(alpha = 0.7f)) {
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
                    Icon(Icons.Default.CreditCard, contentDescription = null, tint = AegisColors.ColdCyan)
                    Text(
                        text = "Cold On-Ramp & Off-Ramp",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = AegisColors.TextPrimary
                    )
                }
                StatusPill("ZERO INTERNET", AegisColors.ColdCyan)
            }
            Text(
                text = "Generate verified offline Buy (On-Ramp / Crypto Payment WebView) or Sell (Off-Ramp WebView) QR handoffs here, then scan in Aegis Hot Wallet to open the live WebView while keeping this Cold Vault strictly air-gapped.",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ColdChipButton(
                    label = "Buy / Crypto",
                    selected = subMode == "ON_RAMP",
                    accent = AegisColors.SolanaMint,
                    onClick = { subMode = "ON_RAMP" },
                    modifier = Modifier.weight(1f)
                )
                ColdChipButton(
                    label = "Sell / Off-Ramp",
                    selected = subMode == "OFF_RAMP",
                    accent = AegisColors.BitcoinOrange,
                    onClick = { subMode = "OFF_RAMP" },
                    modifier = Modifier.weight(1f)
                )
                ColdChipButton(
                    label = "BIP-21 / SolPay",
                    selected = subMode == "PAYMENT_QR",
                    accent = AegisColors.ColdCyan,
                    onClick = { subMode = "PAYMENT_QR" },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    when (subMode) {
        "ON_RAMP" -> {
            // If Cold On-Ramp QR is already generated, show it prominently at top!
            state.generatedOnRamp?.let { gen ->
                val p = gen.payload
                SectionCard(borderColor = AegisColors.SuccessGreen, backgroundColor = AegisColors.SuccessGreen.copy(alpha = 0.1f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(
                                text = if (gen.cryptographicallySigned) "ED25519 SIGNED COLD ON-RAMP" else "COLD ON-RAMP READY",
                                color = AegisColors.SuccessGreen
                            )
                            OutlinedButton(onClick = onClearGeneratedOnRamp) { Text("Edit") }
                        }
                        KeyValueRow("Mode", when (p.paymentMode) {
                            "FIAT_ON_RAMP" -> "Fiat On-Ramp${p.preferredProviderKey.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: " (All)"}"
                            "CRYPTO_BTC_SOL" -> "Crypto Payment WebView (BTC & SOL)"
                            "CREATE_PAGE" -> "Create Hosted BTC & SOL Page"
                            else -> "Fiat On-Ramp + BTC & SOL"
                        })
                        KeyValueRow("Amount", "${p.amountDecimal} ${p.currency} → ${p.targetAsset}", valueColor = AegisColors.SolanaMint)
                        KeyValueRow("Cold BTC Dest", Formatters.shortenAddress(p.btcAddress, 10, 8), monospace = true)
                        KeyValueRow("Cold SOL Dest", Formatters.shortenAddress(p.solanaAddress, 10, 8), monospace = true)
                        if (p.pageTitle.isNotBlank()) {
                            KeyValueRow("Page Title", p.pageTitle)
                        }
                    }
                }

                AnimatedAirGapQrDisplay(
                    payload = gen.qrPayload,
                    title = "Scan in Aegis Hot Wallet → Ramp",
                    subtitle = "Hot Wallet verifies these Cold Vault BTC & SOL addresses and opens the live PayMeGate On-Ramp / Crypto Payment WebView."
                )

                OutlinedButton(
                    onClick = { onExportOnRampFile(gen) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Or Export Offline File (${gen.suggestedFileName})")
                }

                Button(
                    onClick = onClearGeneratedOnRamp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Build Another Cold On-Ramp Request")
                }
                return
            }

            // ---- Air-Gapped Cold On-Ramp & Crypto Payment WebView Request Builder ----
            var targetAsset by remember { mutableStateOf("SOL") }
            var paymentMode by remember { mutableStateOf("CRYPTO_BTC_SOL") }
            var preferredProviderKey by remember { mutableStateOf("") }
            var currency by remember { mutableStateOf("USD") }
            var amountText by remember { mutableStateOf("25.00") }
            var pageTitle by remember { mutableStateOf("${pairing.label} BTC & SOL Page") }
            var allowCustomAmount by remember { mutableStateOf(true) }
            var signWithColdPin by remember { mutableStateOf(false) }
            var coldPin by remember { mutableStateOf("") }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "1. Cold Vault Settlement Addresses",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.ColdCyan
                    )
                    ColdAddressSelectorRows(
                        safeBtcIdx = safeBtcIdx,
                        activeBtcAddr = activeBtcAddr,
                        btcCount = btcAddresses.size,
                        onNextBtc = { selectedBtcIdx = (safeBtcIdx + 1) % btcAddresses.size },
                        safeSolAcct = safeSolAcct,
                        solCount = solAccounts.size,
                        onNextSol = { selectedSolListIdx = (selectedSolListIdx + 1) % solAccounts.size }
                    )

                    HorizontalDivider(color = AegisColors.BorderSubtle)
                    Text(
                        text = "2. Choose Payment WebView Mode (PayMeGate)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ColdChipButton(
                            label = "Crypto Pay\nWebView (BTC/SOL)",
                            selected = paymentMode == "CRYPTO_BTC_SOL",
                            accent = AegisColors.BitcoinOrange,
                            onClick = { paymentMode = "CRYPTO_BTC_SOL" },
                            modifier = Modifier.weight(1f)
                        )
                        ColdChipButton(
                            label = "Fiat On-Ramp\n(Cards/Apps)",
                            selected = paymentMode == "FIAT_ON_RAMP",
                            accent = AegisColors.SolanaMint,
                            onClick = { paymentMode = "FIAT_ON_RAMP" },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ColdChipButton(
                            label = "Create Hosted\nBTC/SOL Page",
                            selected = paymentMode == "CREATE_PAGE",
                            accent = AegisColors.ColdCyan,
                            onClick = { paymentMode = "CREATE_PAGE" },
                            modifier = Modifier.weight(1f)
                        )
                        ColdChipButton(
                            label = "All Methods\n(Fiat + Crypto)",
                            selected = paymentMode == "BOTH",
                            accent = AegisColors.SolanaPurple,
                            onClick = { paymentMode = "BOTH" },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (paymentMode == "FIAT_ON_RAMP") {
                        Text("Preferred Fiat On-Ramp Provider", style = MaterialTheme.typography.labelMedium, color = AegisColors.TextSecondary)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OFFLINE_ONRAMP_PROVIDERS.forEach { (key, label) ->
                                ColdChipButton(
                                    label = label,
                                    selected = preferredProviderKey == key,
                                    accent = AegisColors.SolanaMint,
                                    onClick = { preferredProviderKey = key }
                                )
                            }
                        }
                    }

                    if (paymentMode == "CREATE_PAGE") {
                        OutlinedTextField(
                            value = pageTitle,
                            onValueChange = { pageTitle = it },
                            label = { Text("Hosted PayMeGate Page Title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { allowCustomAmount = !allowCustomAmount },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = allowCustomAmount, onCheckedChange = { allowCustomAmount = it })
                            Text("Allow payers to enter a custom amount", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextPrimary)
                        }
                    }

                    HorizontalDivider(color = AegisColors.BorderSubtle)
                    Text(
                        text = "3. Asset, Currency & Amount",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColdChipButton(
                            label = "Bitcoin (BTC)",
                            selected = targetAsset == "BTC",
                            accent = AegisColors.BitcoinOrange,
                            onClick = { targetAsset = "BTC" },
                            modifier = Modifier.weight(1f)
                        )
                        ColdChipButton(
                            label = "Solana (SOL)",
                            selected = targetAsset == "SOL",
                            accent = AegisColors.SolanaMint,
                            onClick = { targetAsset = "SOL" },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("USD", "EUR", "GBP", "CAD").forEach { cur ->
                            ColdChipButton(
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
                        onValueChange = { amountText = it },
                        label = { Text("Amount ($currency)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("10.00", "25.00", "50.00", "100.00").forEach { preset ->
                            OutlinedButton(
                                onClick = { amountText = preset },
                                modifier = Modifier.weight(1f)
                            ) { Text(preset.substringBefore("."), style = MaterialTheme.typography.labelSmall) }
                        }
                    }

                    Ed25519ProofToggle(
                        checked = signWithColdPin,
                        onCheckedChange = { signWithColdPin = it },
                        pin = coldPin,
                        onPinChange = { coldPin = it },
                        subtitle = "Cryptographically proves to Hot Wallet that these Cold BTC & SOL addresses were not altered."
                    )

                    Button(
                        onClick = {
                            onGenerateColdOnRamp(
                                safeBtcIdx,
                                safeSolAcct.accountIndex,
                                targetAsset,
                                paymentMode,
                                if (paymentMode == "FIAT_ON_RAMP") preferredProviderKey else "",
                                amountText,
                                currency,
                                if (paymentMode == "CREATE_PAGE") pageTitle else "",
                                allowCustomAmount,
                                if (signWithColdPin) coldPin else null
                            )
                            coldPin = ""
                        },
                        enabled = !state.isBusy && amountText.isNotBlank() && (!signWithColdPin || coldPin.length >= 6),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AegisColors.SolanaMint,
                            contentColor = Color(0xFF041A13)
                        )
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Generate Cold On-Ramp QR for Hot WebView", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        "OFF_RAMP" -> {
            // If Cold Off-Ramp Sell QR is already generated, show it prominently at top!
            state.generatedOffRamp?.let { gen ->
                val p = gen.payload
                SectionCard(borderColor = AegisColors.BitcoinOrange, backgroundColor = AegisColors.BitcoinOrange.copy(alpha = 0.1f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(
                                text = if (gen.cryptographicallySigned) "ED25519 SIGNED COLD SELL" else "COLD OFF-RAMP READY",
                                color = AegisColors.BitcoinOrange
                            )
                            OutlinedButton(onClick = onClearGeneratedOffRamp) { Text("Edit") }
                        }
                        KeyValueRow("Sell Mode", if (p.offRampMode == "PAYMEGATE_CRYPTO_ORDER") "PayMeGate Crypto Sell Order" else "Fiat Off-Ramp (${p.preferredProviderKey.uppercase()})")
                        KeyValueRow("Selling", "${p.sellAmountCrypto.ifBlank { "Custom" }} ${p.sellAsset} → ${p.fiatCurrency} (${p.fiatAmountTarget})", valueColor = AegisColors.BitcoinOrange)
                        KeyValueRow("Cold Refund BTC", Formatters.shortenAddress(p.btcAddress, 10, 8), monospace = true)
                        KeyValueRow("Cold Refund SOL", Formatters.shortenAddress(p.solanaAddress, 10, 8), monospace = true)
                    }
                }

                AnimatedAirGapQrDisplay(
                    payload = gen.qrPayload,
                    title = "Scan in Aegis Hot Wallet → Ramp",
                    subtitle = "1) Opens live Off-Ramp Sell WebView in Hot Wallet. 2) Copy the provider's deposit address in Hot Wallet → build unsigned Cold TX → sign offline here in Sign TX!"
                )

                OutlinedButton(
                    onClick = { onExportOffRampFile(gen) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Or Export Offline Sell File (${gen.suggestedFileName})")
                }

                Button(
                    onClick = onClearGeneratedOffRamp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Build Another Cold Off-Ramp Sell QR")
                }
                return
            }

            // ---- Air-Gapped Cold Vault Off-Ramp (Sell Crypto) Request Builder ----
            var sellAsset by remember { mutableStateOf("BTC") }
            var offRampMode by remember { mutableStateOf("FIAT_OFFRAMP_PROVIDER") }
            var selectedProvider by remember { mutableStateOf("transak") }
            var sellCryptoAmount by remember { mutableStateOf("") }
            var fiatCurrency by remember { mutableStateOf("USD") }
            var fiatTarget by remember { mutableStateOf("100.00") }
            var signSellWithPin by remember { mutableStateOf(false) }
            var sellColdPin by remember { mutableStateOf("") }

            SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.65f)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Sell Crypto from Cold Vault (Off-Ramp)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = AegisColors.BitcoinOrange
                    )
                    Text(
                        text = "Choose how to cash out your Cold BTC or SOL: one of the 20 live PayMeGate payment methods (Crypto, Stripe, Card, Transak, Coinbase, Skrill, PayPal, Robinhood, Revolut, Topper, Google Pay, Apple Pay, Binance, Banxa, Blockchain.com, Particle, Cash App, Venmo, Sardine, Interac) via a real PayMeGate checkout. After getting the PayMeGate deposit address in Hot Wallet, sign the real Mainnet spend offline right here!",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.TextSecondary
                    )

                    ColdAddressSelectorRows(
                        safeBtcIdx = safeBtcIdx,
                        activeBtcAddr = activeBtcAddr,
                        btcCount = btcAddresses.size,
                        onNextBtc = { selectedBtcIdx = (safeBtcIdx + 1) % btcAddresses.size },
                        safeSolAcct = safeSolAcct,
                        solCount = solAccounts.size,
                        onNextSol = { selectedSolListIdx = (selectedSolListIdx + 1) % solAccounts.size }
                    )

                    HorizontalDivider(color = AegisColors.BorderSubtle)
                    Text("1. Crypto to Sell", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColdChipButton(
                            label = "Sell Bitcoin (BTC)",
                            selected = sellAsset == "BTC",
                            accent = AegisColors.BitcoinOrange,
                            onClick = { sellAsset = "BTC" },
                            modifier = Modifier.weight(1f)
                        )
                        ColdChipButton(
                            label = "Sell Solana (SOL)",
                            selected = sellAsset == "SOL",
                            accent = AegisColors.SolanaMint,
                            onClick = { sellAsset = "SOL" },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text("2. Choose Sell / Off-Ramp Channel", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColdChipButton(
                            label = "Fiat Bank/Card\nOff-Ramp WebView",
                            selected = offRampMode == "FIAT_OFFRAMP_PROVIDER",
                            accent = AegisColors.SolanaMint,
                            onClick = { offRampMode = "FIAT_OFFRAMP_PROVIDER" },
                            modifier = Modifier.weight(1f)
                        )
                        ColdChipButton(
                            label = "PayMeGate API\nCrypto Checkout",
                            selected = offRampMode == "PAYMEGATE_CRYPTO_ORDER",
                            accent = AegisColors.SolanaPurple,
                            onClick = { offRampMode = "PAYMEGATE_CRYPTO_ORDER" },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (offRampMode == "FIAT_OFFRAMP_PROVIDER") {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OFFLINE_OFFRAMP_PROVIDERS.forEach { (key, label) ->
                                ColdChipButton(
                                    label = label,
                                    selected = selectedProvider == key,
                                    accent = AegisColors.BitcoinOrange,
                                    onClick = { selectedProvider = key }
                                )
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("USD", "EUR", "GBP", "CAD").forEach { cur ->
                            ColdChipButton(
                                label = cur,
                                selected = fiatCurrency == cur,
                                accent = AegisColors.ColdCyan,
                                onClick = { fiatCurrency = cur },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (offRampMode == "FIAT_OFFRAMP_PROVIDER") {
                        OutlinedTextField(
                            value = sellCryptoAmount,
                            onValueChange = { sellCryptoAmount = it },
                            label = { Text("Crypto Amount to Sell in $sellAsset (optional, e.g. ${if (sellAsset == "BTC") "0.01" else "2.5"})") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        OutlinedTextField(
                            value = fiatTarget,
                            onValueChange = { fiatTarget = it },
                            label = { Text("PayMeGate Order Amount ($fiatCurrency, e.g. 100.00)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Ed25519ProofToggle(
                        checked = signSellWithPin,
                        onCheckedChange = { signSellWithPin = it },
                        pin = sellColdPin,
                        onPinChange = { sellColdPin = it },
                        subtitle = "Cryptographically signs this Off-Ramp Sell request & refund address with your Cold Vault Ed25519 key."
                    )

                    Button(
                        onClick = {
                            onGenerateColdOffRamp(
                                safeBtcIdx,
                                safeSolAcct.accountIndex,
                                sellAsset,
                                sellCryptoAmount,
                                fiatCurrency,
                                fiatTarget,
                                offRampMode,
                                if (offRampMode == "PAYMEGATE_CRYPTO_ORDER") "paymegate_crypto" else selectedProvider,
                                if (signSellWithPin) sellColdPin else null
                            )
                            sellColdPin = ""
                        },
                        enabled = !state.isBusy && (!signSellWithPin || sellColdPin.length >= 6),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AegisColors.BitcoinOrange,
                            contentColor = Color(0xFF1F0E00)
                        )
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Generate Cold Off-Ramp Sell QR", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        else -> {
            // ---- Sub-mode C: Universal Offline BIP-21 / Solana Pay Payment Request QR ----
            var uriAsset by remember { mutableStateOf("BTC") }
            var uriAmount by remember { mutableStateOf("") }
            var uriLabel by remember { mutableStateOf(pairing.label) }
            var uriMemo by remember { mutableStateOf("") }

            val targetAddr = if (uriAsset == "BTC") activeBtcAddr else safeSolAcct.address
            val builtUri = remember(uriAsset, targetAddr, uriAmount, uriLabel, uriMemo) {
                runCatching {
                    if (uriAsset == "BTC") {
                        PaymentUriParser.buildBitcoinPaymentUri(targetAddr, uriAmount, uriLabel, uriMemo)
                    } else {
                        PaymentUriParser.buildSolanaPayUri(targetAddr, uriAmount, uriLabel, uriMemo)
                    }
                }.getOrDefault(targetAddr)
            }

            SectionCard(borderColor = if (uriAsset == "BTC") AegisColors.BitcoinOrange else AegisColors.SolanaMint) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Offline Payment / Exchange Deposit Request QR",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    Text(
                        text = "Scan this standard BIP-21 or Solana Pay QR from any exchange, ATM, or external on-ramp app to deposit directly into your Cold Vault.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.TextSecondary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColdChipButton(
                            label = "Bitcoin BIP-21",
                            selected = uriAsset == "BTC",
                            accent = AegisColors.BitcoinOrange,
                            onClick = { uriAsset = "BTC" },
                            modifier = Modifier.weight(1f)
                        )
                        ColdChipButton(
                            label = "Solana Pay",
                            selected = uriAsset == "SOL",
                            accent = AegisColors.SolanaMint,
                            onClick = { uriAsset = "SOL" },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    StaticQrImage(content = builtUri)
                    Text(
                        text = builtUri,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = AegisColors.TextPrimary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onCopy("Cold $uriAsset Address", targetAddr) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy Addr", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { onCopy("$uriAsset Payment URI", builtUri) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy URI", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    OutlinedTextField(
                        value = uriAmount,
                        onValueChange = { uriAmount = it },
                        label = { Text("Request Amount in $uriAsset (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = uriLabel,
                        onValueChange = { uriLabel = it },
                        label = { Text("Label (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = uriMemo,
                        onValueChange = { uriMemo = it },
                        label = { Text("Memo / Note (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun ColdAddressSelectorRows(
    safeBtcIdx: Int,
    activeBtcAddr: String,
    btcCount: Int,
    onNextBtc: () -> Unit,
    safeSolAcct: AirGapProtocol.SolanaPublicAccount,
    solCount: Int,
    onNextSol: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Cold BTC #$safeBtcIdx (m/84'/0'/0'/0/$safeBtcIdx)", style = MaterialTheme.typography.labelSmall, color = AegisColors.BitcoinOrange)
            Text(Formatters.shortenAddress(activeBtcAddr, 12, 10), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
        }
        if (btcCount > 1) {
            OutlinedButton(onClick = onNextBtc) { Text("Switch", style = MaterialTheme.typography.labelSmall) }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Cold ${safeSolAcct.label} (m/44'/501'/${safeSolAcct.accountIndex}'/0')", style = MaterialTheme.typography.labelSmall, color = AegisColors.SolanaMint)
            Text(Formatters.shortenAddress(safeSolAcct.address, 12, 10), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
        }
        if (solCount > 1) {
            OutlinedButton(onClick = onNextSol) { Text("Switch", style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
private fun Ed25519ProofToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    pin: String,
    onPinChange: (String) -> Unit,
    subtitle: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(AegisColors.ColdCyan.copy(alpha = 0.1f))
            .border(1.dp, AegisColors.ColdCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = AegisColors.ColdCyan)
                Text("Sign with Cold Vault Key (Ed25519)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = AegisColors.ColdCyan)
            }
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = AegisColors.TextSecondary)
        }
    }
    if (checked) {
        OutlinedTextField(
            value = pin,
            onValueChange = { if (it.length <= 24) onPinChange(it) },
            label = { Text("Cold Vault PIN to Sign Proof") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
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
