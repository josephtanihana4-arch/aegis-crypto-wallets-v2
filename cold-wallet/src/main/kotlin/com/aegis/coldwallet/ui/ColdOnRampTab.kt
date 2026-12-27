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
import androidx.compose.ui.platform.LocalContext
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
    onCopy: (String, String) -> Unit
) {
    var subMode by remember { mutableStateOf("PAYMEGATE") } // "PAYMEGATE" or "PAYMENT_QR"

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

    // Top explanation card (explicitly clarifies true air-gap + real live settlement!)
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
                        text = "Cold Vault On-Ramp Services",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = AegisColors.TextPrimary
                    )
                }
                StatusPill("100% OFFLINE", AegisColors.ColdCyan)
            }
            Text(
                text = "Fund your air-gapped Cold Vault directly via PayMeGate Fiat On-Ramp (Card, Apple/Google Pay, PayPal, Stripe, Coinbase, Transak) or Hosted BTC/SOL Payment Pages—without ever adding internet permission to your Cold Vault.",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ColdChipButton(
                    label = "PayMeGate Bridge QR",
                    selected = subMode == "PAYMEGATE",
                    accent = AegisColors.SolanaMint,
                    onClick = { subMode = "PAYMEGATE" },
                    modifier = Modifier.weight(1f)
                )
                ColdChipButton(
                    label = "BIP-21 / SolPay QR",
                    selected = subMode == "PAYMENT_QR",
                    accent = AegisColors.BitcoinOrange,
                    onClick = { subMode = "PAYMENT_QR" },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (subMode == "PAYMEGATE") {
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
                        "CRYPTO_BTC_SOL" -> "Pay with Crypto (BTC & SOL)"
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
                title = "Scan in Aegis Hot Wallet → On-Ramp",
                subtitle = "Hot Wallet verifies these exact Cold Vault BTC & SOL addresses and opens live PayMeGate checkout settling straight to your Cold Vault."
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

        // ---- Air-Gapped Cold On-Ramp Request Builder ----
        var targetAsset by remember { mutableStateOf("SOL") }
        var paymentMode by remember { mutableStateOf("FIAT_ON_RAMP") }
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Cold BTC #$safeBtcIdx (m/84'/0'/0'/0/$safeBtcIdx)", style = MaterialTheme.typography.labelSmall, color = AegisColors.BitcoinOrange)
                        Text(Formatters.shortenAddress(activeBtcAddr, 12, 10), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                    }
                    if (btcAddresses.size > 1) {
                        OutlinedButton(onClick = { selectedBtcIdx = (safeBtcIdx + 1) % btcAddresses.size }) {
                            Text("Switch", style = MaterialTheme.typography.labelSmall)
                        }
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
                    if (solAccounts.size > 1) {
                        OutlinedButton(onClick = { selectedSolListIdx = (selectedSolListIdx + 1) % solAccounts.size }) {
                            Text("Switch", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                HorizontalDivider(color = AegisColors.BorderSubtle)
                Text(
                    text = "2. Choose On-Ramp / Payment Service Mode",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ColdChipButton(
                        label = "Fiat On-Ramp\n(Cards/Apps)",
                        selected = paymentMode == "FIAT_ON_RAMP",
                        accent = AegisColors.SolanaMint,
                        onClick = { paymentMode = "FIAT_ON_RAMP" },
                        modifier = Modifier.weight(1f)
                    )
                    ColdChipButton(
                        label = "Pay Crypto\n(BTC & SOL)",
                        selected = paymentMode == "CRYPTO_BTC_SOL",
                        accent = AegisColors.BitcoinOrange,
                        onClick = { paymentMode = "CRYPTO_BTC_SOL" },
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

                // Optional Ed25519 Cold Vault ownership proof signature
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AegisColors.ColdCyan.copy(alpha = 0.1f))
                        .border(1.dp, AegisColors.ColdCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .clickable { signWithColdPin = !signWithColdPin }
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = signWithColdPin, onCheckedChange = { signWithColdPin = it })
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = AegisColors.ColdCyan)
                            Text("Sign Request with Cold Vault Key (Ed25519)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = AegisColors.ColdCyan)
                        }
                        Text("Cryptographically proves to Hot Wallet that these Cold BTC & SOL addresses were not altered.", style = MaterialTheme.typography.labelSmall, color = AegisColors.TextSecondary)
                    }
                }

                if (signWithColdPin) {
                    OutlinedTextField(
                        value = coldPin,
                        onValueChange = { if (it.length <= 24) coldPin = it },
                        label = { Text("Cold Vault PIN to Sign On-Ramp Proof") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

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
                        containerColor = AegisColors.ColdCyan,
                        contentColor = Color(0xFF031922)
                    )
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Generate Air-Gapped Cold On-Ramp QR", fontWeight = FontWeight.Bold)
                }
            }
        }
    } else {
        // ---- Sub-mode B: Universal Offline BIP-21 / Solana Pay Payment Request QR ----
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
