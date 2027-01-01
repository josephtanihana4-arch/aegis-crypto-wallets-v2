package com.aegis.hotwallet.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.CurrencyBitcoin
import androidx.compose.material.icons.filled.Layers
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
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors
import kotlinx.coroutines.launch

private enum class PaymentChoiceMode {
    FIAT_ON_RAMP,
    CRYPTO_BTC_SOL,
    BOTH_FIAT_AND_CRYPTO
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaymentChoicePopup(
    state: HotWalletUiState,
    onCreateOrder: (
        amount: String,
        currency: String,
        methodKeys: List<String>,
        email: String,
        fullName: String,
        targetAsset: CryptoAsset,
        autoSyncBtcAndSol: Boolean,
        customDescription: String?
    ) -> Unit,
    onSwitchToCreatePage: () -> Unit,
    onOpenChangeNowOnRamp: () -> Unit = {},
    onOpenMoonPayOnRamp: (url: String, asset: CryptoAsset) -> Unit = { _, _ -> },
    onOpenSettings: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val serviceReady = state.isPaymentServiceReady
    val fiatMethods = state.fiatOnRampMethods
    val incomingCold = state.incomingColdOnRamp
    val coldReq = incomingCold?.request
    val initialKey = state.preselectedProviderKey ?: coldReq?.preferredProviderKey?.takeIf { it.isNotBlank() }

    var choiceMode by remember(initialKey, coldReq) {
        mutableStateOf(
            when {
                coldReq?.paymentMode.equals("CRYPTO_BTC_SOL", ignoreCase = true) || initialKey.equals("crypto", ignoreCase = true) ->
                    PaymentChoiceMode.CRYPTO_BTC_SOL
                coldReq?.paymentMode.equals("BOTH", ignoreCase = true) || initialKey == "*" ->
                    PaymentChoiceMode.BOTH_FIAT_AND_CRYPTO
                else -> PaymentChoiceMode.FIAT_ON_RAMP
            }
        )
    }
    var selectedFiatKey by remember(initialKey, coldReq) {
        mutableStateOf(
            if (!initialKey.isNullOrBlank() && initialKey != "crypto" && initialKey != "*") {
                initialKey
            } else {
                "ALL_FIAT"
            }
        )
    }
    val initialMethodObj = remember(fiatMethods, selectedFiatKey) {
        fiatMethods.firstOrNull { it.key == selectedFiatKey }
    }

    var targetAsset by remember(coldReq) {
        mutableStateOf(if (coldReq?.targetAsset.equals("BTC", ignoreCase = true)) CryptoAsset.BTC else CryptoAsset.SOL)
    }
    var currency by remember(initialKey, coldReq) {
        mutableStateOf(coldReq?.currency?.takeIf { it.isNotBlank() } ?: initialMethodObj?.minimumCurrency ?: "USD")
    }
    var amountText by remember(initialKey, coldReq) {
        val minVal = initialMethodObj?.minimumAmount?.toDoubleOrNull() ?: 20.0
        val defaultAmt = coldReq?.amountDecimal?.takeIf { it.isNotBlank() }
            ?: if (minVal > 20.0) initialMethodObj!!.minimumAmount else "20.00"
        mutableStateOf(defaultAmt)
    }
    var customerEmail by remember(state.settings.payMeGateCustomerEmail) {
        mutableStateOf(state.settings.payMeGateCustomerEmail)
    }
    var customerName by remember { mutableStateOf("") }
    var localValidationError by remember { mutableStateOf<String?>(null) }

    val btcMissingOnPayMeGate = state.payMeGateWallet?.btcWallet.isNullOrBlank()
    val solMissingOnPayMeGate = state.payMeGateWallet?.solanaWallet.isNullOrBlank()
    val coldWalletMismatch = state.isColdVaultOnRampTarget && (
        state.payMeGateWallet?.btcWallet != state.effectiveOnRampBtcAddress ||
            state.payMeGateWallet?.solanaWallet != state.effectiveOnRampSolAddress
        )
    var autoSyncWallets by remember(btcMissingOnPayMeGate, solMissingOnPayMeGate, coldWalletMismatch) {
        mutableStateOf(btcMissingOnPayMeGate || solMissingOnPayMeGate || coldWalletMismatch)
    }

    val selectedFiatObj = remember(fiatMethods, selectedFiatKey) {
        fiatMethods.firstOrNull { it.key == selectedFiatKey }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .heightIn(max = 720.dp),
            shape = RoundedCornerShape(20.dp),
            color = AegisColors.SurfaceDark,
            tonalElevation = 8.dp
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
                            modifier = Modifier.size(26.dp).clip(RoundedCornerShape(6.dp))
                        )
                        Image(
                            painter = painterResource(id = UiSharedR.drawable.ic_provider_moonpay),
                            contentDescription = "MoonPay",
                            modifier = Modifier.size(26.dp).clip(RoundedCornerShape(6.dp))
                        )
                        Image(
                            painter = painterResource(id = UiSharedR.drawable.ic_provider_changenow),
                            contentDescription = "ChangeNOW",
                            modifier = Modifier.size(26.dp).clip(RoundedCornerShape(6.dp))
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.isColdVaultOnRampTarget) "Cold Vault On-Ramp Terminal" else "PayMeGate • MoonPay • ChangeNOW",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "Live PayMeGate (20 methods) + PayBox MoonPay + ChangeNOW",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = AegisColors.TextSecondary)
                    }
                }

                // Live Native Google Pay SDK & PayBox Plugin Status + Quick Launchers
                val popupContext = androidx.compose.ui.platform.LocalContext.current
                var gpayStatus by remember {
                    mutableStateOf<com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.GooglePayDeviceStatus?>(null)
                }
                androidx.compose.runtime.LaunchedEffect(popupContext) {
                    gpayStatus = com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.checkGooglePayStatus(popupContext)
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill(
                        text = gpayStatus?.statusLabel ?: "CHECKING GOOGLE PAY...",
                        color = if (gpayStatus?.isReadyToPay == true || gpayStatus?.webViewPaymentRequestSupported == true) {
                            AegisColors.SuccessGreen
                        } else {
                            AegisColors.SolanaMint
                        }
                    )
                    StatusPill("APPLE PAY PLUGIN", AegisColors.ColdCyan)
                    StatusPill("PAYBOX PLUGIN", AegisColors.SolanaPurple)
                }

                // 1-Tap Google Pay • Apple Pay • PayBox Plugin • ChangeNOW Live On-Ramp Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val code = if (targetAsset == CryptoAsset.BTC) "btc" else "sol"
                            val addr = if (targetAsset == CryptoAsset.BTC) {
                                state.effectiveOnRampBtcAddress
                            } else {
                                state.effectiveOnRampSolAddress
                            }
                            val url = com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.buildMoonPayBuyUrl(
                                assetCode = code,
                                walletAddress = addr,
                                fiatCurrency = currency,
                                fiatAmount = amountText,
                                paymentMethod = "google_pay"
                            )
                            onOpenMoonPayOnRamp(url, targetAsset)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF1A73E8),
                            contentColor = Color.White
                        )
                    ) {
                        ProviderLogoIcon(key = "googlepay", contentDescription = "Google Pay", sizeDp = 18)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Google Pay ${targetAsset.name}",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Button(
                        onClick = {
                            val code = if (targetAsset == CryptoAsset.BTC) "btc" else "sol"
                            val addr = if (targetAsset == CryptoAsset.BTC) {
                                state.effectiveOnRampBtcAddress
                            } else {
                                state.effectiveOnRampSolAddress
                            }
                            val url = com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.buildMoonPayBuyUrl(
                                assetCode = code,
                                walletAddress = addr,
                                fiatCurrency = currency,
                                fiatAmount = amountText,
                                paymentMethod = "apple_pay"
                            )
                            onOpenMoonPayOnRamp(url, targetAsset)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF111827),
                            contentColor = Color.White
                        )
                    ) {
                        ProviderLogoIcon(key = "applepay", contentDescription = "Apple Pay", sizeDp = 18)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Apple Pay ${targetAsset.name}",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onOpenMoonPayOnRamp(
                                com.aegis.wallet.ui.payments.GooglePayAndPayBoxPlugin.PAYBOX_APP_URL,
                                targetAsset
                            )
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF7D00FF),
                            contentColor = Color.White
                        )
                    ) {
                        Image(
                            painter = painterResource(id = UiSharedR.drawable.ic_provider_moonpay),
                            contentDescription = "PayBox Plugin",
                            modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "PayBox Plugin",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenChangeNowOnRamp,
                        modifier = Modifier.weight(1f)
                    ) {
                        Image(
                            painter = painterResource(id = UiSharedR.drawable.ic_provider_changenow),
                            contentDescription = "ChangeNOW",
                            modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "ChangeNOW Buy",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                // Crossmint Solana USDC (SPL) Live Connection + Google Pay & Apple Pay Onramp
                val cmScope = androidx.compose.runtime.rememberCoroutineScope()
                var isCreatingCrossmint by remember { mutableStateOf(false) }
                var showCrossmintKeys by remember { mutableStateOf(false) }
                var cmClientKey by remember(popupContext) {
                    mutableStateOf(
                        com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.loadClientApiKey(
                            popupContext,
                            com.aegis.hotwallet.BuildConfig.DEFAULT_CROSSMINT_CLIENT_KEY
                        )
                    )
                }
                var cmServerKey by remember(popupContext) {
                    mutableStateOf(
                        com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.loadServerApiKey(
                            popupContext,
                            com.aegis.hotwallet.BuildConfig.DEFAULT_CROSSMINT_SERVER_KEY
                        )
                    )
                }
                var solanaUsdc by remember {
                    mutableStateOf<com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.SolanaUsdcBalance?>(null)
                }
                androidx.compose.runtime.LaunchedEffect(state.effectiveOnRampSolAddress) {
                    if (state.effectiveOnRampSolAddress.isNotBlank()) {
                        solanaUsdc = com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.fetchSolanaUsdcBalance(
                            state.effectiveOnRampSolAddress
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF064E3B).copy(alpha = 0.25f))
                        .border(1.dp, Color(0xFF10B981).copy(alpha = 0.6f), RoundedCornerShape(12.dp))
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
                                text = "Crossmint Solana USDC (SPL)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF34D399)
                            )
                            Text(
                                text = if (solanaUsdc?.rpcConnected == true) {
                                    "Solana Mainnet USDC: ${String.format(java.util.Locale.US, "%.2f", solanaUsdc!!.usdcUiAmount)} USDC"
                                } else {
                                    "Solana USDC: ${Formatters.shortenAddress(state.effectiveOnRampSolAddress, 8, 6)}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = AegisColors.TextSecondary
                            )
                        }
                        OutlinedButton(onClick = { showCrossmintKeys = !showCrossmintKeys }) {
                            Text(if (showCrossmintKeys) "Hide Keys" else "API Keys", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    if (showCrossmintKeys || cmClientKey.isBlank() || cmServerKey.isBlank()) {
                        OutlinedTextField(
                            value = cmClientKey,
                            onValueChange = { cmClientKey = it },
                            label = { Text("Crossmint Client Key (ck_...)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = cmServerKey,
                            onValueChange = { cmServerKey = it },
                            label = { Text("Crossmint Server Key (sk_... with orders.create)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = {
                                com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.saveApiKeys(
                                    popupContext,
                                    cmClientKey,
                                    cmServerKey
                                )
                                showCrossmintKeys = false
                                localValidationError = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Save Crossmint Keys", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    Button(
                        onClick = {
                            localValidationError = null
                            val sk = cmServerKey.trim()
                            val ck = cmClientKey.trim()
                            if (sk.isBlank() || ck.isBlank()) {
                                showCrossmintKeys = true
                                localValidationError = "Enter your Crossmint Client Key (ck_...) and Server Key (sk_... with orders.create) above."
                                return@Button
                            }
                            com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.saveApiKeys(popupContext, ck, sk)
                            val solAddr = state.effectiveOnRampSolAddress
                            isCreatingCrossmint = true
                            cmScope.launch {
                                val res = com.aegis.wallet.ui.payments.CrossmintGoogleApplePayPlugin.createOnrampOrder(
                                    serverApiKey = sk,
                                    clientApiKey = ck,
                                    walletAddress = solAddr,
                                    receiptEmail = customerEmail.ifBlank { "buyer@aegiswallet.app" },
                                    amountUsd = amountText.ifBlank { "10" }
                                )
                                isCreatingCrossmint = false
                                res.onSuccess { order ->
                                    onOpenMoonPayOnRamp(order.checkoutUrl, CryptoAsset.SOL)
                                }.onFailure { err ->
                                    localValidationError = err.message ?: "Crossmint order creation failed."
                                }
                            }
                        },
                        enabled = !isCreatingCrossmint,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF059669),
                            contentColor = Color.White
                        )
                    ) {
                        if (isCreatingCrossmint) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Connecting Crossmint Solana USDC...", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        } else {
                            Text(
                                text = "Crossmint Google Pay & Apple Pay (Solana USDC)",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }

                // Cold Vault Settlement Banner when settling straight into Air-Gapped Cold Storage
                if (state.isColdVaultOnRampTarget) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AegisColors.ColdCyan.copy(alpha = 0.14f))
                            .border(1.dp, AegisColors.ColdCyan, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusPill("AIR-GAPPED COLD VAULT DEST", AegisColors.ColdCyan)
                            if (incomingCold?.signatureVerified == true) {
                                StatusPill("ED25519 VERIFIED", AegisColors.SuccessGreen)
                            }
                        }
                        Text(
                            text = "Vault: ${state.effectiveOnRampVaultLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "BTC: ${Formatters.shortenAddress(state.effectiveOnRampBtcAddress, 10, 8)} • SOL: ${Formatters.shortenAddress(state.effectiveOnRampSolAddress, 8, 6)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = AegisColors.ColdCyan
                        )
                    }
                }

                // 3 Primary Payment Choice Cards
                PaymentChoiceOptionCard(
                    title = "Fiat On-Ramp (Card / Apple Pay / Google Pay / PayPal)",
                    subtitle = "${fiatMethods.size.takeIf { it > 0 } ?: 19} live fiat providers: Stripe, Coinbase Pay, Cash App, Venmo, Transak, Topper, Banxa & more",
                    icon = Icons.Default.CreditCard,
                    accent = AegisColors.SolanaMint,
                    selected = choiceMode == PaymentChoiceMode.FIAT_ON_RAMP,
                    onClick = {
                        choiceMode = PaymentChoiceMode.FIAT_ON_RAMP
                        localValidationError = null
                    }
                )
                PaymentChoiceOptionCard(
                    title = "Pay with Crypto (Solana SOL & Bitcoin BTC)",
                    subtitle = "Direct PayMeGate crypto checkout settling to your Bitcoin & Solana wallets",
                    icon = Icons.Default.CurrencyBitcoin,
                    accent = AegisColors.BitcoinOrange,
                    selected = choiceMode == PaymentChoiceMode.CRYPTO_BTC_SOL,
                    onClick = {
                        choiceMode = PaymentChoiceMode.CRYPTO_BTC_SOL
                        localValidationError = null
                    }
                )
                PaymentChoiceOptionCard(
                    title = "All Payment Options (Fiat On-Ramp + BTC & SOL)",
                    subtitle = "Let the payer choose any fiat card/wallet on-ramp OR BTC/SOL crypto on one page",
                    icon = Icons.Default.Layers,
                    accent = AegisColors.SolanaPurple,
                    selected = choiceMode == PaymentChoiceMode.BOTH_FIAT_AND_CRYPTO,
                    onClick = {
                        choiceMode = PaymentChoiceMode.BOTH_FIAT_AND_CRYPTO
                        localValidationError = null
                    }
                )

                // Fiat On-Ramp Provider Picker (visible when Fiat On-Ramp is selected)
                if (choiceMode == PaymentChoiceMode.FIAT_ON_RAMP) {
                    HorizontalDivider(color = AegisColors.BorderSubtle)
                    Text(
                        text = "Choose On-Ramp Service (${fiatMethods.size} live)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.SolanaMint
                    )
                    if (fiatMethods.isEmpty()) {
                        Text(
                            text = if (state.isLoadingPayMeGate) "Loading live fiat on-ramp providers from PayMeGate..."
                            else "Fiat providers will load from api.paymegate.com (defaulting to Stripe, Coinbase, Apple Pay, Google Pay, PayPal, Cash App, Venmo, Transak, Credit Card).",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.TextSecondary
                        )
                    } else {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PopupChip(
                                label = "All Fiat On-Ramps (${fiatMethods.size})",
                                selected = selectedFiatKey == "ALL_FIAT",
                                accent = AegisColors.SolanaMint,
                                onClick = { selectedFiatKey = "ALL_FIAT" }
                            )
                            fiatMethods.forEach { method ->
                                PopupChip(
                                    label = "${method.displayName} (${method.minimumAmount} ${method.minimumCurrency})",
                                    selected = selectedFiatKey == method.key,
                                    accent = AegisColors.SolanaMint,
                                    logoKey = method.key,
                                    onClick = {
                                        selectedFiatKey = method.key
                                        currency = method.minimumCurrency
                                        val minDouble = method.minimumAmount.toDoubleOrNull() ?: 0.0
                                        val curDouble = amountText.toDoubleOrNull() ?: 0.0
                                        if (curDouble < minDouble) {
                                            amountText = method.minimumAmount
                                        }
                                    }
                                )
                            }
                        }
                        selectedFiatObj?.let { m ->
                            Text(
                                text = "${m.displayName} • Minimum: ${m.minimumAmount} ${m.minimumCurrency}${if (m.fees.isNotBlank()) " • Fee Tier: ${m.fees}" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = AegisColors.SolanaMint
                            )
                        }
                    }
                }

                // Target Crypto Asset Selector (BTC or SOL)
                HorizontalDivider(color = AegisColors.BorderSubtle)
                Text(
                    text = if (choiceMode == PaymentChoiceMode.CRYPTO_BTC_SOL) "Primary Asset & Settlement" else "Crypto Asset to Buy / Credit",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val btcSelected = targetAsset == CryptoAsset.BTC
                    PopupChip(
                        label = "Bitcoin (BTC)",
                        selected = btcSelected,
                        accent = AegisColors.BitcoinOrange,
                        onClick = { targetAsset = CryptoAsset.BTC },
                        modifier = Modifier.weight(1f)
                    )
                    PopupChip(
                        label = "Solana (SOL)",
                        selected = !btcSelected,
                        accent = AegisColors.SolanaMint,
                        onClick = { targetAsset = CryptoAsset.SOL },
                        modifier = Modifier.weight(1f)
                    )
                }

                val activeDest = if (targetAsset == CryptoAsset.BTC) state.effectiveOnRampBtcAddress else state.effectiveOnRampSolAddress
                if (activeDest.isNotBlank()) {
                    Text(
                        text = "${if (state.isColdVaultOnRampTarget) "Cold Vault" else "Your"} ${targetAsset.name} address: ${Formatters.shortenAddress(activeDest, 12, 10)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (state.isColdVaultOnRampTarget) AegisColors.ColdCyan else AegisColors.TextSecondary
                    )
                }

                // Auto-sync BTC & SOL payout wallets option when missing or targeting Cold Vault
                if (serviceReady && (btcMissingOnPayMeGate || solMissingOnPayMeGate || coldWalletMismatch)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AegisColors.WarningAmber.copy(alpha = 0.12f))
                            .border(1.dp, AegisColors.WarningAmber.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .clickable { autoSyncWallets = !autoSyncWallets }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = autoSyncWallets, onCheckedChange = { autoSyncWallets = it })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.isColdVaultOnRampTarget) "Sync Cold Vault BTC & SOL addresses to PayMeGate first" else "Sync my BTC & SOL wallets to PayMeGate first",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = AegisColors.WarningAmber
                            )
                            Text(
                                text = "Ensures settlements and Bitcoin/Solana crypto checkout route straight to these addresses.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AegisColors.TextSecondary
                            )
                        }
                    }
                }

                // Currency + Amount
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("USD", "EUR", "GBP", "CAD").forEach { cur ->
                        PopupChip(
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
                    onValueChange = { amountText = it; localValidationError = null },
                    label = { Text("Amount ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("10.00", "25.00", "50.00", "100.00").forEach { preset ->
                        OutlinedButton(
                            onClick = { amountText = preset; localValidationError = null },
                            modifier = Modifier.weight(1f)
                        ) { Text(preset.substringBefore("."), style = MaterialTheme.typography.labelSmall) }
                    }
                }

                // Receipt Email (optional — PayMeGateApi supplies default checkout receipt if blank)
                OutlinedTextField(
                    value = customerEmail,
                    onValueChange = { customerEmail = it; localValidationError = null },
                    label = { Text("Receipt Email (optional)") },
                    placeholder = { Text("you@example.com") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customerName,
                    onValueChange = { customerName = it },
                    label = { Text("Full Name (optional)") },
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
                            text = "This is the Public Open-Source APK (no merchant key embedded for GitHub safety). Install the PrivateLive APK from your private repo for zero-setup background access, or tap below to save your PayMeGate key locally in Settings.",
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

                val activeError = localValidationError ?: state.errorMessage
                if (!activeError.isNullOrBlank()) {
                    Text(
                        text = activeError,
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.DangerRed,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Primary Launch Checkout CTA
                Button(
                    onClick = {
                        if (!serviceReady) {
                            onOpenSettings()
                            return@Button
                        }
                        val cleanAmt = amountText.trim()
                        val amtVal = cleanAmt.toDoubleOrNull()
                        if (amtVal == null || amtVal <= 0.0) {
                            localValidationError = "Enter a valid amount greater than 0 (e.g. 20.00)."
                            return@Button
                        }
                        if (selectedFiatObj != null && choiceMode == PaymentChoiceMode.FIAT_ON_RAMP) {
                            val minVal = selectedFiatObj.minimumAmount.toDoubleOrNull() ?: 0.0
                            if (currency.equals(selectedFiatObj.minimumCurrency, ignoreCase = true) && amtVal < minVal) {
                                localValidationError = "${selectedFiatObj.displayName} requires at least ${selectedFiatObj.minimumAmount} ${selectedFiatObj.minimumCurrency}."
                                return@Button
                            }
                        }
                        val cleanEmail = customerEmail.trim()
                        if (cleanEmail.isNotEmpty() && (!cleanEmail.contains("@") || !cleanEmail.contains("."))) {
                            localValidationError = "Enter a valid email address (or leave blank to use default receipt email)."
                            return@Button
                        }
                        val keys = when (choiceMode) {
                            PaymentChoiceMode.FIAT_ON_RAMP -> {
                                if (selectedFiatKey != "ALL_FIAT") {
                                    listOf(selectedFiatKey)
                                } else if (fiatMethods.isNotEmpty()) {
                                    fiatMethods.map { it.key }
                                } else {
                                    listOf("stripe", "coinbase", "applepay", "googlepay", "paypal", "cashapp", "venmo", "creditcard", "transak")
                                }
                            }
                            PaymentChoiceMode.CRYPTO_BTC_SOL -> listOf("crypto")
                            PaymentChoiceMode.BOTH_FIAT_AND_CRYPTO -> listOf("*")
                        }
                        val desc = when (choiceMode) {
                            PaymentChoiceMode.FIAT_ON_RAMP -> "Aegis ${targetAsset.name} Fiat On-Ramp ($cleanAmt $currency)"
                            PaymentChoiceMode.CRYPTO_BTC_SOL -> "Aegis ${targetAsset.name} Crypto Payment ($cleanAmt $currency)"
                            PaymentChoiceMode.BOTH_FIAT_AND_CRYPTO -> "Aegis ${targetAsset.name} Payment ($cleanAmt $currency)"
                        }
                        onCreateOrder(
                            cleanAmt,
                            currency,
                            keys,
                            cleanEmail,
                            customerName,
                            targetAsset,
                            autoSyncWallets,
                            desc
                        )
                    },
                    enabled = !state.isLoadingPayMeGate,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when (choiceMode) {
                            PaymentChoiceMode.FIAT_ON_RAMP -> AegisColors.SolanaMint
                            PaymentChoiceMode.CRYPTO_BTC_SOL -> AegisColors.BitcoinOrange
                            PaymentChoiceMode.BOTH_FIAT_AND_CRYPTO -> AegisColors.SolanaPurple
                        },
                        contentColor = if (choiceMode == PaymentChoiceMode.BOTH_FIAT_AND_CRYPTO) Color.White else Color(0xFF061611)
                    )
                ) {
                    if (state.isLoadingPayMeGate) {
                        CircularProgressIndicator(modifier = Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Creating Live Checkout...")
                    } else {
                        Text(
                            text = if (!serviceReady) {
                                "Configure Key in Settings"
                            } else {
                                when (choiceMode) {
                                    PaymentChoiceMode.FIAT_ON_RAMP -> "Launch Fiat On-Ramp ($amountText $currency)"
                                    PaymentChoiceMode.CRYPTO_BTC_SOL -> "Launch Crypto Checkout (BTC / SOL)"
                                    PaymentChoiceMode.BOTH_FIAT_AND_CRYPTO -> "Launch All-Methods Checkout"
                                }
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Secondary shortcut to create a reusable BTC & SOL Hosted Payment Page
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onSwitchToCreatePage()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Want a Reusable BTC & SOL Payment Page? Create One →", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun PaymentChoiceOptionCard(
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
                if (selected) {
                    StatusPill("SELECTED", accent)
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = AegisColors.TextSecondary
            )
        }
    }
}

@Composable
private fun PopupChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    logoKey: String? = null
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.24f) else AegisColors.CardElevated)
            .border(1.dp, if (selected) accent else AegisColors.BorderSubtle, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!logoKey.isNullOrBlank()) {
            ProviderLogoIcon(key = logoKey, contentDescription = label, sizeDp = 16)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) AegisColors.TextPrimary else AegisColors.TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
