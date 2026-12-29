package com.aegis.hotwallet.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import com.aegis.hotwallet.data.ActiveWalletMode
import com.aegis.hotwallet.data.HotWalletSettings
import com.aegis.hotwallet.data.SavedAddress
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.core.airgap.PaymentUriParser
import com.aegis.wallet.core.bitcoin.BitcoinAddress
import com.aegis.wallet.core.crypto.Bip39
import com.aegis.wallet.core.fee.FeePolicy
import com.aegis.wallet.core.solana.SolanaKeypair
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.KeyValueRow
import com.aegis.wallet.ui.components.MnemonicWordGrid
import com.aegis.wallet.ui.components.PinEntryCard
import com.aegis.wallet.ui.components.SectionCard
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.qr.AnimatedAirGapQrDisplay
import com.aegis.wallet.ui.qr.OfflineQrScannerSheet
import com.aegis.wallet.ui.qr.StaticQrImage
import com.aegis.wallet.ui.theme.AegisColors
import com.aegis.wallet.ui.theme.AegisWalletTheme
import java.util.Locale

private enum class HotTab { PORTFOLIO, SEND, SCAN, BUY, VAULT }
private enum class VaultSubTab { RECEIVE, ADDRESSES, SETTINGS }
private enum class ScannerPurpose { PAIR_COLD, SCAN_PAYMENT_QR, SCAN_ADD_ADDRESS, SCAN_EXPLORER, SCAN_SIGNED_TX, SCAN_COLD_ONRAMP }
private enum class OnboardingMode { CHOOSE, CREATE_SHOW_SEED, IMPORT_SEED }

@Composable
fun HotWalletApp(
    viewModel: HotWalletViewModel,
    onSecureScreenChanged: (Boolean) -> Unit
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    var activeTab by remember { mutableStateOf(HotTab.PORTFOLIO) }
    var buySubTab by remember { mutableStateOf(BuySubTab.ON_RAMP_SERVICES) }
    var vaultSubTab by remember { mutableStateOf(VaultSubTab.RECEIVE) }
    var activeScanner by remember { mutableStateOf<ScannerPurpose?>(null) }
    var scannedAddAddressCallback by remember { mutableStateOf<((PaymentUriParser.ParsedPaymentRequest) -> Unit)?>(null) }
    var showAddHotOnboarding by remember { mutableStateOf(false) }

    // File Export / Import via Android SAF
    var pendingFileExportBytes by remember { mutableStateOf<ByteArray?>(null) }
    val createDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val bytes = pendingFileExportBytes
        if (uri != null && bytes != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                Toast.makeText(context, "Offline transaction file saved", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Save failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
        pendingFileExportBytes = null
    }

    var fileImportMode by remember { mutableStateOf<ScannerPurpose?>(null) }
    val openDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Unable to read selected file")
                when (fileImportMode) {
                    ScannerPurpose.PAIR_COLD -> viewModel.importColdPairing(String(bytes, Charsets.UTF_8))
                    ScannerPurpose.SCAN_SIGNED_TX -> viewModel.processSignedFromColdVault(null, bytes)
                    ScannerPurpose.SCAN_COLD_ONRAMP -> {
                        val text = String(bytes, Charsets.UTF_8).trim()
                        if (text.startsWith(AirGapProtocol.PREFIX_COLD_OFFRAMP) || text.contains("\"offRampMode\"")) {
                            activeTab = HotTab.BUY
                            viewModel.importColdOffRampRequest(text) {
                                buySubTab = BuySubTab.OFF_RAMP_SELL
                            }
                        } else {
                            activeTab = HotTab.BUY
                            viewModel.importColdOnRampRequest(text) {
                                buySubTab = BuySubTab.PAYMENT_PAGES
                            }
                        }
                    }
                    else -> Unit
                }
            }.onFailure {
                Toast.makeText(context, "Import failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
        fileImportMode = null
    }

    // Protect seed screens from screenshots
    val shouldSecureScreen = state.revealedMnemonic != null || showAddHotOnboarding || !state.hasAnyWallet
    DisposableEffect(shouldSecureScreen) {
        onSecureScreenChanged(shouldSecureScreen)
        onDispose { onSecureScreenChanged(false) }
    }

    AegisWalletTheme(isColdVault = false) {
        if (activeScanner != null) {
            val purpose = activeScanner!!
            OfflineQrScannerSheet(
                title = when (purpose) {
                    ScannerPurpose.PAIR_COLD -> "Pair Air-Gapped Cold Vault"
                    ScannerPurpose.SCAN_PAYMENT_QR -> "Scan BTC / SOL QR"
                    ScannerPurpose.SCAN_ADD_ADDRESS -> "Scan BTC / SOL Address to Save"
                    ScannerPurpose.SCAN_EXPLORER -> "Scan BTC / SOL Address for Live Explorer"
                    ScannerPurpose.SCAN_SIGNED_TX -> "Scan Signed TX from Cold Vault"
                    ScannerPurpose.SCAN_COLD_ONRAMP -> "Scan Cold Vault QR"
                },
                subtitle = when (purpose) {
                    ScannerPurpose.PAIR_COLD -> "Point camera at the Watch-Only Pairing QR on Aegis Cold Vault"
                    ScannerPurpose.SCAN_PAYMENT_QR -> "Supports BTC/SOL addresses, BIP-21, and Solana Pay QRs"
                    ScannerPurpose.SCAN_ADD_ADDRESS -> "Scan any real Bitcoin Mainnet or Solana Mainnet-Beta address QR"
                    ScannerPurpose.SCAN_EXPLORER -> "Inspect any real BTC or SOL address via Blockchain.com Explorer"
                    ScannerPurpose.SCAN_SIGNED_TX -> "Point camera at the Signed QR displayed by Aegis Cold Vault"
                    ScannerPurpose.SCAN_COLD_ONRAMP -> "Point camera at a QR from Aegis Cold Vault"
                },
                onPayloadScanned = { payload ->
                    activeScanner = null
                    when (purpose) {
                        ScannerPurpose.PAIR_COLD -> viewModel.importColdPairing(payload)
                        ScannerPurpose.SCAN_COLD_ONRAMP -> {
                            val trimmed = payload.trim()
                            if (trimmed.startsWith(AirGapProtocol.PREFIX_COLD_OFFRAMP) || trimmed.contains("\"offRampMode\"")) {
                                activeTab = HotTab.BUY
                                viewModel.importColdOffRampRequest(trimmed) {
                                    buySubTab = BuySubTab.OFF_RAMP_SELL
                                }
                            } else {
                                activeTab = HotTab.BUY
                                viewModel.importColdOnRampRequest(trimmed) {
                                    buySubTab = BuySubTab.PAYMENT_PAGES
                                }
                            }
                        }
                        ScannerPurpose.SCAN_PAYMENT_QR -> {
                            val trimmed = payload.trim()
                            if (trimmed.startsWith(AirGapProtocol.PREFIX_COLD_ONRAMP)) {
                                activeTab = HotTab.BUY
                                viewModel.importColdOnRampRequest(trimmed) {
                                    buySubTab = BuySubTab.PAYMENT_PAGES
                                }
                            } else if (trimmed.startsWith(AirGapProtocol.PREFIX_COLD_OFFRAMP)) {
                                activeTab = HotTab.BUY
                                viewModel.importColdOffRampRequest(trimmed) {
                                    buySubTab = BuySubTab.OFF_RAMP_SELL
                                }
                            } else {
                                runCatching { PaymentUriParser.parse(trimmed) }.onSuccess { parsed ->
                                    val asset = if (parsed.asset == PaymentUriParser.DetectedAsset.BTC) CryptoAsset.BTC else CryptoAsset.SOL
                                    viewModel.updateSendDraft(
                                        asset = asset,
                                        recipient = parsed.address,
                                        amountText = parsed.amountDecimal ?: state.sendDraft.amountText,
                                        contactLabel = parsed.label
                                    )
                                    activeTab = HotTab.SEND
                                }.onFailure {
                                    Toast.makeText(context, it.message ?: "Invalid BTC/SOL QR", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        ScannerPurpose.SCAN_ADD_ADDRESS -> {
                            runCatching { PaymentUriParser.parse(payload) }.onSuccess { parsed ->
                                scannedAddAddressCallback?.invoke(parsed)
                            }.onFailure {
                                Toast.makeText(context, it.message ?: "Invalid BTC/SOL address QR", Toast.LENGTH_LONG).show()
                            }
                        }
                        ScannerPurpose.SCAN_EXPLORER -> {
                            activeTab = HotTab.SCAN
                            viewModel.scanAnyAddressInExplorer(payload)
                        }
                        ScannerPurpose.SCAN_SIGNED_TX -> viewModel.processSignedFromColdVault(payload, null)
                    }
                },
                onImportFileClick = if (
                    purpose == ScannerPurpose.PAIR_COLD ||
                    purpose == ScannerPurpose.SCAN_SIGNED_TX ||
                    purpose == ScannerPurpose.SCAN_COLD_ONRAMP
                ) {
                    {
                        activeScanner = null
                        fileImportMode = purpose
                        openDocLauncher.launch(arrayOf("*/*"))
                    }
                } else null,
                onDismiss = { activeScanner = null }
            )
            return@AegisWalletTheme
        }

        if (!state.hasAnyWallet || showAddHotOnboarding) {
            HotOnboardingFlow(
                viewModel = viewModel,
                canCancel = state.hasAnyWallet,
                onCancel = { showAddHotOnboarding = false },
                onPairColdQr = { activeScanner = ScannerPurpose.PAIR_COLD },
                onPairColdFile = {
                    fileImportMode = ScannerPurpose.PAIR_COLD
                    openDocLauncher.launch(arrayOf("*/*"))
                },
                onComplete = { showAddHotOnboarding = false }
            )
            return@AegisWalletTheme
        }

        val pendingCold = state.pendingColdTransfer
        if (pendingCold != null) {
            ColdBridgeOverlay(
                pending = pendingCold,
                isBroadcasting = state.isSending,
                errorMessage = state.errorMessage,
                statusBanner = state.statusBanner,
                onExportFile = {
                    pendingFileExportBytes = pendingCold.fileContentBytes
                    createDocLauncher.launch(pendingCold.fileSuggestedName)
                },
                onScanSignedQr = { activeScanner = ScannerPurpose.SCAN_SIGNED_TX },
                onImportSignedFile = {
                    fileImportMode = ScannerPurpose.SCAN_SIGNED_TX
                    openDocLauncher.launch(arrayOf("*/*"))
                },
                onBroadcast = { viewModel.broadcastVerifiedColdTx() },
                onClose = { viewModel.clearPendingColdTransfer() }
            )
            return@AegisWalletTheme
        }

        val webCheckout = state.activeWebCheckout
        if (webCheckout != null) {
            val isColdTarget = if (webCheckout.modeBadge == "OFF-RAMP SELL") {
                state.isColdVaultOffRampSource
            } else {
                state.isColdVaultOnRampTarget || state.isColdVaultOffRampSource
            }
            PayMeGateWebCheckoutOverlay(
                checkout = webCheckout,
                btcWalletAddress = if (webCheckout.modeBadge == "OFF-RAMP SELL") state.effectiveOffRampBtcAddress else state.effectiveOnRampBtcAddress,
                solWalletAddress = if (webCheckout.modeBadge == "OFF-RAMP SELL") state.effectiveOffRampSolAddress else state.effectiveOnRampSolAddress,
                isColdVaultTarget = isColdTarget,
                isRefreshingStatus = state.isLoadingPayMeGate,
                onRefreshOrderStatus = { viewModel.refreshPayMeGateOrder(it) },
                onQuickSendToWallet = { asset, detectedAddr ->
                    viewModel.closeInAppCheckout()
                    if (state.isColdVaultOffRampSource && state.pairedColdVault != null && state.activeMode != ActiveWalletMode.COLD_WATCH_ONLY) {
                        viewModel.switchMode(ActiveWalletMode.COLD_WATCH_ONLY)
                    }
                    viewModel.updateSendDraft(
                        asset = asset,
                        recipient = detectedAddr ?: state.sendDraft.recipient,
                        amountText = "",
                        clearContactLabel = true
                    )
                    activeTab = HotTab.SEND
                },
                onCopyText = { label, text -> copyToClipboard(context, label, text) },
                onClose = { viewModel.closeInAppCheckout() }
            )
            return@AegisWalletTheme
        }

        if (state.showPaymentChoiceModal) {
            PaymentChoicePopup(
                state = state,
                onCreateOrder = { amt, cur, keys, email, name, asset, autoSync, desc ->
                    viewModel.createPayMeGateOnRampOrder(
                        amountDecimal = amt,
                        currency = cur,
                        paymentMethodsKeys = keys,
                        customerEmail = email,
                        customerFullName = name,
                        targetAsset = asset,
                        autoSyncBtcAndSol = autoSync,
                        customDescription = desc,
                        openWebViewImmediately = true
                    )
                },
                onSwitchToCreatePage = {
                    buySubTab = BuySubTab.PAYMENT_PAGES
                    activeTab = HotTab.BUY
                },
                onOpenChangeNowOnRamp = {
                    viewModel.dismissPaymentChoicePopup()
                    viewModel.openInAppCheckout(
                        title = "ChangeNOW On-Ramp (Buy Crypto)",
                        subtitle = "Live Fiat-to-Crypto On-Ramp (BTC / SOL)",
                        url = com.aegis.hotwallet.BuildConfig.CHANGENOW_ONRAMP_URL
                    )
                },
                onOpenMoonPayOnRamp = { moonPayUrl, asset ->
                    viewModel.dismissPaymentChoicePopup()
                    viewModel.openInAppCheckout(
                        title = "PayBox • MoonPay On-Ramp (Buy ${asset.name})",
                        subtitle = "Live MoonPay Buy ${asset.name}",
                        url = moonPayUrl,
                        modeBadge = "ON-RAMP"
                    )
                },
                onOpenSettings = {
                    viewModel.dismissPaymentChoicePopup()
                    vaultSubTab = VaultSubTab.SETTINGS
                    activeTab = HotTab.VAULT
                },
                onDismiss = { viewModel.dismissPaymentChoicePopup() }
            )
        }

        if (state.showSellOffRampModal) {
            SellOffRampPopup(
                state = state,
                onOpenMoonPayOffRamp = { moonPayUrl, asset, fiatCur ->
                    viewModel.dismissSellOffRampPopup()
                    viewModel.openInAppCheckout(
                        title = "PayBox • MoonPay Off-Ramp (Sell ${asset.name})",
                        subtitle = "Live MoonPay ${asset.name} → $fiatCur Off-Ramp",
                        url = moonPayUrl,
                        modeBadge = "OFF-RAMP SELL",
                        quickSendAsset = asset
                    )
                },
                onOpenChangeNowOffRamp = { asset ->
                    viewModel.dismissSellOffRampPopup()
                    viewModel.openInAppCheckout(
                        title = "ChangeNOW Off-Ramp (Sell ${asset.name})",
                        subtitle = "Live Crypto-to-Fiat Off-Ramp (${asset.name})",
                        url = com.aegis.hotwallet.BuildConfig.CHANGENOW_OFFRAMP_URL,
                        modeBadge = "OFF-RAMP SELL",
                        quickSendAsset = asset
                    )
                },
                onDismiss = { viewModel.dismissSellOffRampPopup() }
            )
        }

        Scaffold(
            containerColor = AegisColors.ObsidianBg,
            bottomBar = {
                NavigationBar(containerColor = AegisColors.SurfaceDark) {
                    NavigationBarItem(
                        selected = activeTab == HotTab.PORTFOLIO,
                        onClick = { activeTab = HotTab.PORTFOLIO },
                        icon = { Icon(Icons.Default.AccountBalanceWallet, contentDescription = "Home") },
                        label = { Text("Home") }
                    )
                    NavigationBarItem(
                        selected = activeTab == HotTab.SEND,
                        onClick = { activeTab = HotTab.SEND },
                        icon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") },
                        label = { Text("Send") }
                    )
                    NavigationBarItem(
                        selected = activeTab == HotTab.SCAN,
                        onClick = { activeTab = HotTab.SCAN },
                        icon = { Icon(Icons.Default.Search, contentDescription = "Scan") },
                        label = { Text("Scan") }
                    )
                    NavigationBarItem(
                        selected = activeTab == HotTab.BUY,
                        onClick = { activeTab = HotTab.BUY },
                        icon = { Icon(Icons.Default.CreditCard, contentDescription = "Ramp") },
                        label = { Text("Ramp") }
                    )
                    NavigationBarItem(
                        selected = activeTab == HotTab.VAULT,
                        onClick = { activeTab = HotTab.VAULT },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Vault") },
                        label = { Text("Vault") }
                    )
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
            .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Aegis Hot Wallet",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(
                                text = if (state.activeMode == ActiveWalletMode.HOT_SIGNER) "HOT SIGNER" else "COLD WATCH-ONLY",
                                color = if (state.activeMode == ActiveWalletMode.HOT_SIGNER) AegisColors.BitcoinOrange else AegisColors.ColdCyan
                            )
                            StatusPill(text = "MAINNET", color = AegisColors.SuccessGreen)
                        }
                    }
                    Row {
                        IconButton(onClick = { activeScanner = ScannerPurpose.SCAN_PAYMENT_QR }) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan & Pay", tint = AegisColors.SolanaMint)
                        }
                        IconButton(onClick = { viewModel.refreshPortfolio() }) {
                            if (state.isRefreshing) {
                                CircularProgressIndicator(modifier = Modifier.padding(4.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh Mainnet", tint = AegisColors.TextPrimary)
                            }
                        }
                    }
                }

                if (state.hotAccount != null && state.pairedColdVault != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModeChip(
                            label = "Hot Wallet",
                            selected = state.activeMode == ActiveWalletMode.HOT_SIGNER,
                            accent = AegisColors.BitcoinOrange,
                            onClick = { viewModel.switchMode(ActiveWalletMode.HOT_SIGNER) },
                            modifier = Modifier.weight(1f)
                        )
                        ModeChip(
                            label = "Cold Vault (Watch-Only)",
                            selected = state.activeMode == ActiveWalletMode.COLD_WATCH_ONLY,
                            accent = AegisColors.ColdCyan,
                            onClick = { viewModel.switchMode(ActiveWalletMode.COLD_WATCH_ONLY) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                state.statusBanner?.let { msg ->
                    SectionCard(
                        borderColor = AegisColors.SuccessGreen,
                        backgroundColor = AegisColors.SuccessGreen.copy(alpha = 0.12f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(msg, color = AegisColors.TextPrimary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = { viewModel.dismissMessages() }) { Text("OK") }
                        }
                    }
                }

                state.errorMessage?.let { err ->
                    SectionCard(
                        borderColor = AegisColors.DangerRed,
                        backgroundColor = AegisColors.DangerRed.copy(alpha = 0.12f)
                    ) {
                        Column {
                            Text(err, color = AegisColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(onClick = { viewModel.dismissMessages() }) { Text("Dismiss") }
                        }
                    }
                }

                when (activeTab) {
                    HotTab.PORTFOLIO -> PortfolioTab(
                        state = state,
                        onSendAsset = { asset ->
                            viewModel.updateSendDraft(asset = asset)
                            activeTab = HotTab.SEND
                        },
                        onReceive = {
                            vaultSubTab = VaultSubTab.RECEIVE
                            activeTab = HotTab.VAULT
                        },
                        onOpenBuyOnRamp = {
                            buySubTab = BuySubTab.ON_RAMP_SERVICES
                            activeTab = HotTab.BUY
                        },
                        onOpenPaymentChoice = { viewModel.openPaymentChoicePopup(null) },
                        onOpenSellOffRamp = { viewModel.openSellOffRampPopup(null) },
                        onOpenCreatePaymentPage = {
                            buySubTab = BuySubTab.PAYMENT_PAGES
                            activeTab = HotTab.BUY
                        },
                        onScanAddress = { addr ->
                            activeTab = HotTab.SCAN
                            viewModel.scanAnyAddressInExplorer(addr)
                        },
                        onOpenAddresses = {
                            vaultSubTab = VaultSubTab.ADDRESSES
                            activeTab = HotTab.VAULT
                        },
                        onExportTrustWalletV3 = { pin -> viewModel.exportTrustWalletV3(pin) },
                        onImportTrustWalletV3 = { raw, pwd, cb -> viewModel.importTrustWalletV3(raw, pwd, cb) },
                        onCopy = { label, text -> copyToClipboard(context, label, text) }
                    )
                    HotTab.SEND -> SendTab(
                        state = state,
                        viewModel = viewModel,
                        onScanPaymentQr = { activeScanner = ScannerPurpose.SCAN_PAYMENT_QR },
                        onOpenAddresses = {
                            vaultSubTab = VaultSubTab.ADDRESSES
                            activeTab = HotTab.VAULT
                        },
                        onSendBtc = { to, amt, rate, pin -> viewModel.sendBitcoin(to, amt, rate, pin) },
                        onSendSol = { to, amt, pin -> viewModel.sendSolana(to, amt, pin) },
                        onCopyTxId = { txid -> copyToClipboard(context, "Transaction ID", txid) }
                    )
                    HotTab.SCAN -> ExplorerScannerTab(
                        state = state,
                        onQueryChange = { viewModel.updateScannerQuery(it) },
                        onScanAddress = { viewModel.scanAnyAddressInExplorer(it) },
                        onScanCameraQr = { activeScanner = ScannerPurpose.SCAN_EXPLORER },
                        onSendToAddress = { asset, addr ->
                            viewModel.updateSendDraft(asset = asset, recipient = addr, amountText = "", clearContactLabel = true)
                            activeTab = HotTab.SEND
                        },
                        onSaveToAddressBook = { asset, addr ->
                            viewModel.addSavedAddress("Scanned ${asset.name} (${addr.take(6)})", asset, addr, "From Mainnet Scanner")
                        },
                        onCopy = { label, text -> copyToClipboard(context, label, text) }
                    )
                    HotTab.BUY -> BuyOnRampTab(
                        state = state,
                        activeSubTab = buySubTab,
                        onSelectSubTab = { buySubTab = it },
                        onRefreshPayMeGate = { force -> viewModel.refreshPayMeGate(force) },
                        onSyncMyWallets = { viewModel.syncMyAddressesToPayMeGate() },
                        onScanColdOnRampQr = { activeScanner = ScannerPurpose.SCAN_COLD_ONRAMP },
                        onClearColdOnRamp = { viewModel.clearIncomingColdOnRamp() },
                        onClearColdOffRamp = { viewModel.clearIncomingColdOffRamp() },
                        onOpenPaymentChoicePopup = { providerKey -> viewModel.openPaymentChoicePopup(providerKey) },
                        onOpenSellOffRampPopup = { providerKey -> viewModel.openSellOffRampPopup(providerKey) },
                        onOpenInAppCheckout = { title, subtitle, url, directUrl, order ->
                            val isCryptoOrder = order?.paymentMethodsKeys == listOf("crypto") || title.contains("Crypto", ignoreCase = true)
                            val badge = when {
                                isCryptoOrder -> "CRYPTO PAY"
                                order == null && subtitle.contains("Hosted", ignoreCase = true) -> "HOSTED PAGE"
                                else -> "ON-RAMP"
                            }
                            viewModel.openInAppCheckout(
                                title = title,
                                subtitle = subtitle,
                                url = url,
                                directProviderUrl = directUrl,
                                relatedOrder = order,
                                modeBadge = badge,
                                quickSendAsset = if (isCryptoOrder) CryptoAsset.BTC else null
                            )
                        },
                        onCreatePaymentPage = { name, desc, amt, cur, keys, allowOverride, networks, autoSync ->
                            viewModel.createPayMeGatePaymentPage(
                                name = name,
                                description = desc,
                                amountDecimal = amt,
                                currency = cur,
                                paymentMethodsKeys = keys,
                                allowPriceOverride = allowOverride,
                                acceptedNetworksLabel = networks,
                                autoSyncBtcAndSol = autoSync,
                                openAfterCreate = true
                            )
                        },
                        onTogglePageActive = { viewModel.togglePayMeGatePageActive(it) },
                        onRefreshOrder = { viewModel.refreshPayMeGateOrder(it) },
                        onCancelOrder = { viewModel.cancelPayMeGateOrder(it) },
                        onDismissActiveOrder = { viewModel.dismissActiveCheckoutOrder() },
                        onOpenSettings = {
                            vaultSubTab = VaultSubTab.SETTINGS
                            activeTab = HotTab.VAULT
                        },
                        onCopy = { label, text -> copyToClipboard(context, label, text) }
                    )
                    HotTab.VAULT -> {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ModeChip(
                                label = "Receive",
                                selected = vaultSubTab == VaultSubTab.RECEIVE,
                                accent = AegisColors.BitcoinOrange,
                                onClick = { vaultSubTab = VaultSubTab.RECEIVE },
                                modifier = Modifier.weight(1f)
                            )
                            ModeChip(
                                label = "Addresses",
                                selected = vaultSubTab == VaultSubTab.ADDRESSES,
                                accent = AegisColors.SolanaMint,
                                onClick = { vaultSubTab = VaultSubTab.ADDRESSES },
                                modifier = Modifier.weight(1f)
                            )
                            ModeChip(
                                label = "Settings",
                                selected = vaultSubTab == VaultSubTab.SETTINGS,
                                accent = AegisColors.ColdCyan,
                                onClick = { vaultSubTab = VaultSubTab.SETTINGS },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        when (vaultSubTab) {
                            VaultSubTab.RECEIVE -> ReceiveTab(
                                state = state,
                                onSelectBtcIndex = { viewModel.selectActiveBtcReceiveIndex(it) },
                                onAddNextBtcAddress = { viewModel.addNextBitcoinReceiveAddress() },
                                onSelectSolAccount = { viewModel.selectActiveSolanaAccount(it) },
                                onCopy = { label, text -> copyToClipboard(context, label, text) }
                            )
                            VaultSubTab.ADDRESSES -> AddressesTab(
                                state = state,
                                onAddSavedAddress = { label, asset, addr, note -> viewModel.addSavedAddress(label, asset, addr, note) },
                                onDeleteSavedAddress = { id -> viewModel.deleteSavedAddress(id) },
                                onCheckBalance = { entry -> viewModel.checkSavedAddressLiveBalance(entry) },
                                onSendToSaved = { entry ->
                                    val asset = if (entry.asset == "BTC") CryptoAsset.BTC else CryptoAsset.SOL
                                    viewModel.updateSendDraft(
                                        asset = asset,
                                        recipient = entry.address,
                                        amountText = "",
                                        contactLabel = entry.label
                                    )
                                    activeTab = HotTab.SEND
                                },
                                onScanForNewAddress = { cb ->
                                    scannedAddAddressCallback = cb
                                    activeScanner = ScannerPurpose.SCAN_ADD_ADDRESS
                                },
                                onAddNextBtcAddress = { viewModel.addNextBitcoinReceiveAddress() },
                                onSelectBtcReceive = { idx ->
                                    viewModel.selectActiveBtcReceiveIndex(idx)
                                    vaultSubTab = VaultSubTab.RECEIVE
                                },
                                onAddNextHotSolAccount = { pin, label -> viewModel.addNextHotSolanaAccount(pin, label) },
                                onSelectSolAccount = { idx -> viewModel.selectActiveSolanaAccount(idx) },
                                onCopy = { label, text -> copyToClipboard(context, label, text) }
                            )
                            VaultSubTab.SETTINGS -> VaultSettingsTab(
                                state = state,
                                onSaveSettings = { viewModel.saveSettings(it) },
                                onPairColdQr = { activeScanner = ScannerPurpose.PAIR_COLD },
                                onPairColdFile = {
                                    fileImportMode = ScannerPurpose.PAIR_COLD
                                    openDocLauncher.launch(arrayOf("*/*"))
                                },
                                onBroadcastStandaloneQr = { activeScanner = ScannerPurpose.SCAN_SIGNED_TX },
                                onBroadcastStandaloneFile = {
                                    fileImportMode = ScannerPurpose.SCAN_SIGNED_TX
                                    openDocLauncher.launch(arrayOf("*/*"))
                                },
                                onUnpairCold = { viewModel.unpairColdVault() },
                                onAddHotWallet = { showAddHotOnboarding = true },
                                onRevealSeed = { pin -> viewModel.revealHotMnemonic(pin) },
                                onHideSeed = { viewModel.hideHotMnemonic() },
                                onWipeHot = { viewModel.wipeHotWallet() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeChip(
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
            .border(1.dp, if (selected) accent else AegisColors.BorderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) accent else AegisColors.TextSecondary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PortfolioTab(
    state: HotWalletUiState,
    onSendAsset: (CryptoAsset) -> Unit,
    onReceive: () -> Unit,
    onOpenBuyOnRamp: () -> Unit,
    onOpenPaymentChoice: () -> Unit,
    onOpenSellOffRamp: () -> Unit,
    onOpenCreatePaymentPage: () -> Unit,
    onScanAddress: (String) -> Unit,
    onOpenAddresses: () -> Unit,
    onExportTrustWalletV3: (pin: String) -> Result<String>,
    onImportTrustWalletV3: (rawJson: String, password: String, onDone: (Result<String>) -> Unit) -> Unit,
    onCopy: (String, String) -> Unit
) {
    FirebaseGoogleSignInCard(
        btcAddress = state.effectiveOnRampBtcAddress,
        solAddress = state.effectiveOnRampSolAddress,
        onExportTrustWalletV3 = onExportTrustWalletV3,
        onImportTrustWalletV3 = onImportTrustWalletV3
    )

    SectionCard(borderColor = AegisColors.BorderSubtle) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = if (state.activeMode == ActiveWalletMode.HOT_SIGNER) "Hot Wallet Total Value" else "Cold Vault Watch-Only Balance",
                style = MaterialTheme.typography.labelLarge,
                color = AegisColors.TextSecondary
            )
            Text(
                text = Formatters.formatUsd(state.totalUsdValue),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.ExtraBold,
                color = AegisColors.TextPrimary
            )
            val priceInfo = state.prices?.let {
                "BTC ${Formatters.formatUsd(it.btcUsd)} • SOL ${Formatters.formatUsd(it.solUsd)} (${it.source})"
            } ?: "Fetching live BTC & SOL Mainnet prices..."
            Text(text = priceInfo, style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
            Text(
                text = "App Service Fee: \$0.0001 USD (0.01¢) + real network fee • BTC 294-sat dust protected",
                style = MaterialTheme.typography.labelSmall,
                color = AegisColors.SolanaMint
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { onSendAsset(CryptoAsset.BTC) }, modifier = Modifier.weight(1f)) { Text("Send") }
                OutlinedButton(onClick = onReceive, modifier = Modifier.weight(1f)) { Text("Receive") }
                OutlinedButton(onClick = onOpenBuyOnRamp, modifier = Modifier.weight(1f)) { Text("Ramp") }
            }
            OutlinedButton(onClick = onOpenAddresses, modifier = Modifier.fillMaxWidth()) {
                Text("Address Book & My BTC / SOL Addresses")
            }
        }
    }

    // PayMeGate Live On-Ramp, Off-Ramp Sell & BTC/SOL Payment Page Quick Launcher
    SectionCard(
        borderColor = AegisColors.SolanaPurple.copy(alpha = 0.7f),
        backgroundColor = AegisColors.SolanaPurple.copy(alpha = 0.08f)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PayMeGate On-Ramp & Off-Ramp Sell",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    Text(
                        text = "Buy via ${state.fiatOnRampMethods.size.takeIf { it > 0 } ?: 19} On-Ramps / Crypto WebView, Sell BTC & SOL via 20 live PayMeGate payment methods, or create BTC/SOL Pages",
                        style = MaterialTheme.typography.labelSmall,
                        color = AegisColors.TextSecondary
                    )
                }
                StatusPill("LIVE", AegisColors.SolanaMint)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onOpenPaymentChoice,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.SolanaMint,
                        contentColor = Color(0xFF041A13)
                    )
                ) {
                    Text("Buy / Crypto", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
                Button(
                    onClick = onOpenSellOffRamp,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.BitcoinOrange,
                        contentColor = Color(0xFF1A0D00)
                    )
                ) {
                    Text("Sell / Off-Ramp", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
            }
            OutlinedButton(
                onClick = onOpenCreatePaymentPage,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Hosted BTC / SOL Payment Pages", style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    // Bitcoin Asset Card with 1-tap Copy & Mempool Scan
    SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.45f)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Bitcoin (BTC)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.BitcoinOrange,
                    modifier = Modifier.weight(1f)
                )
                StatusPill("${state.activeBtcReceiveCount} BIP-84 Addr", AegisColors.BitcoinOrange)
            }
            Text(
                text = Formatters.formatBtc(state.btcTotalSats),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "${Formatters.formatUsd(state.btcUsdValue)} • ${state.btcTotalSats} sats (${state.btcUtxos.size} UTXOs)",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            if (state.btcUnconfirmedSats != 0L) {
                Text(
                    text = "Unconfirmed mempool delta: ${state.btcUnconfirmedSats} sats",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.WarningAmber
                )
            }
            HorizontalDivider(color = AegisColors.BorderSubtle)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("BTC Address (0/${state.activeBtcReceiveIndex})", style = MaterialTheme.typography.labelSmall, color = AegisColors.TextMuted)
                    Text(Formatters.shortenAddress(state.activeBtcReceiveAddress, 12, 10), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                }
                IconButton(onClick = { onCopy("BTC Mainnet Address", state.activeBtcReceiveAddress) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy BTC Address", tint = AegisColors.BitcoinOrange)
                }
            }
            KeyValueRow(
                label = "Live Mempool Fees",
                value = "Eco ${state.btcRecommendedFees.economyFee} • 1h ${state.btcRecommendedFees.hourFee} • Fast ${state.btcRecommendedFees.fastestFee} sat/vB"
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onSendAsset(CryptoAsset.BTC) }, modifier = Modifier.weight(1f)) {
                    Text("Send BTC")
                }
                OutlinedButton(onClick = { onScanAddress(state.activeBtcReceiveAddress) }, modifier = Modifier.weight(1f)) {
                    Text("Blockchain.com Scan")
                }
                OutlinedButton(onClick = { onCopy("BTC Mainnet Address", state.activeBtcReceiveAddress) }) {
                    Text("Copy")
                }
            }
        }
    }

    // Solana Asset Card with 1-tap Copy & Solana Scan
    SectionCard(borderColor = AegisColors.SolanaMint.copy(alpha = 0.45f)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Solana (SOL)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.SolanaMint,
                    modifier = Modifier.weight(1f)
                )
                StatusPill("${state.activeSolanaAccounts.size} SOL Acct", AegisColors.SolanaMint)
            }
            Text(
                text = Formatters.formatSol(state.solLamports),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "${Formatters.formatUsd(state.solUsdValue)} • ${state.solLamports} lamports",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            HorizontalDivider(color = AegisColors.BorderSubtle)
            val solAddr = state.activeSolAddress.orEmpty()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(state.activeSolAccount?.label ?: "SOL Account #0", style = MaterialTheme.typography.labelSmall, color = AegisColors.TextMuted)
                    Text(Formatters.shortenAddress(solAddr, 12, 10), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                }
                IconButton(onClick = { onCopy("SOL Mainnet Address", solAddr) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy SOL Address", tint = AegisColors.SolanaMint)
                }
            }
            KeyValueRow(label = "Base Validator Fee", value = "5,000 lamports (~0.000005 SOL)")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onSendAsset(CryptoAsset.SOL) }, modifier = Modifier.weight(1f)) {
                    Text("Send SOL")
                }
                OutlinedButton(onClick = { onScanAddress(solAddr) }, modifier = Modifier.weight(1f)) {
                    Text("Solana Scan")
                }
                OutlinedButton(onClick = { onCopy("SOL Mainnet Address", solAddr) }) {
                    Text("Copy")
                }
            }
        }
    }

    // Recent Activity
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Recent On-Chain Activity",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary
            )
            if (state.btcRecentTxs.isEmpty() && state.solRecentSigs.isEmpty()) {
                Text(
                    text = "No confirmed Mainnet transactions yet for these addresses. Deposit real BTC or SOL to your Receive address and tap Refresh.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.TextSecondary
                )
            } else {
                state.btcRecentTxs.take(6).forEach { tx ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onCopy("BTC TXID", tx.txid) }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "BTC ${if (tx.netSats >= 0) "Received" else "Sent"} (${if (tx.confirmed) "Confirmed" else "Mempool"})",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (tx.netSats >= 0) AegisColors.SuccessGreen else AegisColors.BitcoinOrange
                            )
                            Text(
                                text = Formatters.shortenAddress(tx.txid, 10, 10),
                                style = MaterialTheme.typography.labelSmall,
                                color = AegisColors.TextMuted,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Text(
                            text = "${if (tx.netSats >= 0) "+" else ""}${Formatters.formatBtc(tx.netSats)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = AegisColors.TextPrimary
                        )
                    }
                    HorizontalDivider(color = AegisColors.BorderSubtle.copy(alpha = 0.5f))
                }
                state.solRecentSigs.take(6).forEach { sig ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onCopy("SOL Signature", sig.signature) }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "SOL ${if (sig.succeeded) sig.confirmationStatus else "Failed"} (slot ${sig.slot})",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (sig.succeeded) AegisColors.SolanaMint else AegisColors.DangerRed
                            )
                            Text(
                                text = Formatters.shortenAddress(sig.signature, 10, 10),
                                style = MaterialTheme.typography.labelSmall,
                                color = AegisColors.TextMuted,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = AegisColors.TextMuted)
                    }
                    HorizontalDivider(color = AegisColors.BorderSubtle.copy(alpha = 0.5f))
                }
            }
        }
    }
}

@Composable
private fun SendTab(
    state: HotWalletUiState,
    viewModel: HotWalletViewModel,
    onScanPaymentQr: () -> Unit,
    onOpenAddresses: () -> Unit,
    onSendBtc: (String, String, Long, String?) -> Unit,
    onSendSol: (String, String, String?) -> Unit,
    onCopyTxId: (String) -> Unit
) {
    val selectedAsset = state.sendDraft.asset
    val recipient = state.sendDraft.recipient
    val amountText = state.sendDraft.amountText
    var btcFeeRate by remember(state.btcRecommendedFees) { mutableLongStateOf(state.btcRecommendedFees.hourFee) }
    var customFeeText by remember(state.btcRecommendedFees) { mutableStateOf(state.btcRecommendedFees.hourFee.toString()) }
    var showAddressPicker by remember { mutableStateOf(false) }
    var showConfirmReview by remember { mutableStateOf(false) }
    var pinForHotSign by remember { mutableStateOf("") }

    val matchingContacts = remember(state.savedAddresses, selectedAsset) {
        state.savedAddresses.filter { it.asset == selectedAsset.name }
    }
    val matchedContact = remember(matchingContacts, recipient) {
        matchingContacts.firstOrNull { it.address.equals(recipient.trim(), ignoreCase = selectedAsset == CryptoAsset.BTC) }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ModeChip(
            label = "Send Bitcoin (BTC)",
            selected = selectedAsset == CryptoAsset.BTC,
            accent = AegisColors.BitcoinOrange,
            onClick = {
                showConfirmReview = false
                viewModel.updateSendDraft(asset = CryptoAsset.BTC, recipient = "", amountText = "", clearContactLabel = true)
            },
            modifier = Modifier.weight(1f)
        )
        ModeChip(
            label = "Send Solana (SOL)",
            selected = selectedAsset == CryptoAsset.SOL,
            accent = AegisColors.SolanaMint,
            onClick = {
                showConfirmReview = false
                viewModel.updateSendDraft(asset = CryptoAsset.SOL, recipient = "", amountText = "", clearContactLabel = true)
            },
            modifier = Modifier.weight(1f)
        )
    }

    state.lastBroadcastTxId?.let { txId ->
        SectionCard(borderColor = AegisColors.SuccessGreen) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Broadcasted to ${state.lastBroadcastAsset?.name} Mainnet", color = AegisColors.SuccessGreen, fontWeight = FontWeight.Bold)
                Text(txId, color = AegisColors.TextPrimary, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                OutlinedButton(onClick = { onCopyTxId(txId) }) { Text("Copy TXID / Signature") }
            }
        }
    }

    // Source Solana account selector when multiple derived SOL accounts exist
    if (selectedAsset == CryptoAsset.SOL && state.activeSolanaAccounts.size > 1) {
        SectionCard(backgroundColor = AegisColors.CardElevated) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Send From Solana Account", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.SolanaMint)
                state.activeSolanaAccounts.forEach { acct ->
                    val bal = state.solanaBalancesByAddress[acct.address] ?: if (acct.address == state.activeSolAddress) state.solLamports else 0L
                    val isSelected = acct.accountIndex == state.activeSolanaAccountIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) AegisColors.SolanaMint.copy(alpha = 0.16f) else AegisColors.CardDark)
                            .border(1.dp, if (isSelected) AegisColors.SolanaMint else AegisColors.BorderSubtle, RoundedCornerShape(10.dp))
                            .clickable { viewModel.selectActiveSolanaAccount(acct.accountIndex) }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(acct.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                            Text(Formatters.shortenAddress(acct.address), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextSecondary)
                        }
                        Text(Formatters.formatSol(bal), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = AegisColors.SolanaMint)
                    }
                }
            }
        }
    }

    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (selectedAsset == CryptoAsset.BTC) "Bitcoin Mainnet Transfer" else "Solana Mainnet-Beta Transfer",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                Text(
                    text = if (selectedAsset == CryptoAsset.BTC) "Avail: ${Formatters.formatBtc(state.btcTotalSats)}" else "Avail: ${Formatters.formatSol(state.solLamports)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.TextSecondary,
                    fontFamily = FontFamily.Monospace
                )
            }

            // Recipient row with Scan QR + Pick Saved Contact
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = recipient,
                    onValueChange = {
                        showConfirmReview = false
                        viewModel.updateSendDraft(recipient = it.trim(), clearContactLabel = true)
                    },
                    label = { Text(if (selectedAsset == CryptoAsset.BTC) "Recipient BTC Address (bc1/1/3)" else "Recipient SOL Address") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onScanPaymentQr) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan Payment QR", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { showAddressPicker = !showAddressPicker }) {
                    Icon(Icons.Default.Contacts, contentDescription = "Pick Saved Address", tint = AegisColors.SolanaMint)
                }
            }

            // Inline Address Book Picker
            if (showAddressPicker) {
                SectionCard(backgroundColor = AegisColors.CardElevated, borderColor = AegisColors.SolanaMint.copy(alpha = 0.5f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Saved ${selectedAsset.name} Addresses", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                            OutlinedButton(onClick = { showAddressPicker = false; onOpenAddresses() }) { Text("+ Add") }
                        }
                        if (matchingContacts.isEmpty()) {
                            Text("No saved ${selectedAsset.name} contacts yet. Tap + Add to save one.", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
                        } else {
                            matchingContacts.forEach { contact ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AegisColors.CardDark)
                                        .clickable {
                                            viewModel.updateSendDraft(recipient = contact.address, contactLabel = contact.label)
                                            showAddressPicker = false
                                            showConfirmReview = false
                                        }
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(contact.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                                        Text(Formatters.shortenAddress(contact.address, 10, 10), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextSecondary)
                                    }
                                    Text("Select", color = AegisColors.SolanaMint, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Strict Mainnet address validation badge
            val isAddressValid = if (recipient.isBlank()) {
                false
            } else if (selectedAsset == CryptoAsset.BTC) {
                val res = runCatching {
                    val parsed = BitcoinAddress.parseMainnetAddress(recipient)
                    true to "Valid Bitcoin Mainnet ${parsed.scriptType.name}${matchedContact?.let { " • Saved: ${it.label}" } ?: ""}"
                }.getOrElse { false to (it.message ?: "Invalid Bitcoin Mainnet address") }
                Text(res.second, style = MaterialTheme.typography.labelSmall, color = if (res.first) AegisColors.SuccessGreen else AegisColors.DangerRed)
                res.first
            } else {
                val ok = SolanaKeypair.isValidSolanaAddress(recipient)
                Text(
                    text = if (ok) "Valid Solana Mainnet-Beta Ed25519${matchedContact?.let { " • Saved: ${it.label}" } ?: ""}" else "Invalid Solana Base58 public key",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ok) AegisColors.SuccessGreen else AegisColors.DangerRed
                )
                ok
            }

            // Amount input + Live USD preview
            OutlinedTextField(
                value = amountText,
                onValueChange = {
                    showConfirmReview = false
                    viewModel.updateSendDraft(amountText = it)
                },
                label = { Text("Amount (${selectedAsset.name})") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            val parsedAmount = amountText.trim().toDoubleOrNull() ?: 0.0
            val btcPrice = state.prices?.btcUsd ?: 90_000.0
            val solPrice = state.prices?.solUsd ?: 180.0
            if (parsedAmount > 0.0) {
                val estUsd = parsedAmount * if (selectedAsset == CryptoAsset.BTC) btcPrice else solPrice
                Text(
                    text = "≈ ${Formatters.formatUsd(estUsd)} USD at live spot rate",
                    style = MaterialTheme.typography.labelMedium,
                    color = AegisColors.SolanaMint
                )
            }

            // Real 25% / 50% / MAX Sweep buttons
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("25%" to 0.25, "50%" to 0.50, "MAX" to 1.0).forEach { (label, ratio) ->
                    OutlinedButton(
                        onClick = {
                            showConfirmReview = false
                            if (selectedAsset == CryptoAsset.BTC) {
                                val maxSats = viewModel.estimateMaxSendBtcSats(recipient, btcFeeRate)
                                val target = (maxSats * ratio).toLong()
                                if (target > 0L) {
                                    viewModel.updateSendDraft(amountText = String.format(Locale.US, "%.8f", target / 1e8))
                                }
                            } else {
                                val maxLamports = viewModel.estimateMaxSendSolLamports()
                                val target = (maxLamports * ratio).toLong()
                                if (target > 0L) {
                                    viewModel.updateSendDraft(amountText = String.format(Locale.US, "%.6f", target / 1e9))
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(label, style = MaterialTheme.typography.labelMedium) }
                }
            }

            if (selectedAsset == CryptoAsset.BTC) {
                Text("Bitcoin Mainnet Miner Fee Rate (sat/vB)", style = MaterialTheme.typography.labelMedium, color = AegisColors.TextSecondary)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "Min" to state.btcRecommendedFees.minimumFee,
                        "Eco" to state.btcRecommendedFees.economyFee,
                        "1h" to state.btcRecommendedFees.hourFee,
                        "Fast" to state.btcRecommendedFees.fastestFee
                    ).forEach { (label, rate) ->
                        OutlinedButton(
                            onClick = { btcFeeRate = rate; customFeeText = rate.toString(); showConfirmReview = false },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (btcFeeRate == rate) AegisColors.BitcoinOrange else AegisColors.TextSecondary
                            )
                        ) { Text("$label\n$rate", style = MaterialTheme.typography.labelSmall) }
                    }
                }
                OutlinedTextField(
                    value = customFeeText,
                    onValueChange = {
                        customFeeText = it.filter { ch -> ch.isDigit() }
                        customFeeText.toLongOrNull()?.let { r -> if (r >= 1L) btcFeeRate = r }
                        showConfirmReview = false
                    },
                    label = { Text("Custom Miner Fee (sat/vB, min 1)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Live Fee Breakdown
            SectionCard(backgroundColor = AegisColors.CardElevated) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Live Mainnet Fee Breakdown", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                    if (selectedAsset == CryptoAsset.BTC) {
                        val estVBytes = 141
                        val estMinerSats = estVBytes * btcFeeRate
                        val estMinerUsd = (estMinerSats / 1e8) * btcPrice
                        val svcQuote = FeePolicy.calculateBitcoinServiceFee(
                            btcUsdPrice = btcPrice,
                            treasuryAddress = state.settings.btcTreasuryAddress.takeIf { it.isNotBlank() }
                        )
                        KeyValueRow("Est. Network Miner Fee", "~$estMinerSats sats (${Formatters.formatUsd(estMinerUsd)}) @ $btcFeeRate sat/vB")
                        KeyValueRow("App Service Fee Target", "\$0.0001 USD (0.01 cent USD)", valueColor = AegisColors.SolanaMint)
                        Text(svcQuote.explanation, style = MaterialTheme.typography.labelSmall, color = AegisColors.TextSecondary)
                    } else {
                        val netFeeUsd = (SolanaKeypair.BASE_NETWORK_FEE_LAMPORTS / 1e9) * solPrice
                        val svcQuote = FeePolicy.calculateSolanaServiceFee(
                            solUsdPrice = solPrice,
                            treasuryAddress = state.settings.solTreasuryAddress.takeIf { it.isNotBlank() }
                        )
                        KeyValueRow("Validator Network Fee", "5,000 lamports (${Formatters.formatUsd(netFeeUsd)})")
                        KeyValueRow("App Service Fee Target", "\$0.0001 USD (~${svcQuote.calculatedLamports} lamports)", valueColor = AegisColors.SolanaMint)
                        Text(svcQuote.explanation, style = MaterialTheme.typography.labelSmall, color = AegisColors.TextSecondary)
                    }
                }
            }

            if (!showConfirmReview) {
                Button(
                    onClick = { showConfirmReview = true },
                    enabled = !state.isSending && isAddressValid && parsedAmount > 0.0,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Review ${selectedAsset.name} Mainnet Transaction")
                }
            } else {
                // Explicit Final Confirmation Box before signing & broadcasting real Mainnet funds
                SectionCard(borderColor = AegisColors.WarningAmber, backgroundColor = AegisColors.WarningAmber.copy(alpha = 0.08f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill("CONFIRM REAL MAINNET SEND", AegisColors.WarningAmber)
                        if (matchedContact != null || !state.sendDraft.contactLabel.isNullOrBlank()) {
                            KeyValueRow("Recipient Name", matchedContact?.label ?: state.sendDraft.contactLabel.orEmpty())
                        }
                        KeyValueRow("Destination", Formatters.shortenAddress(recipient, 10, 10), monospace = true)
                        KeyValueRow("Amount", "$amountText ${selectedAsset.name} (${Formatters.formatUsd(parsedAmount * if (selectedAsset == CryptoAsset.BTC) btcPrice else solPrice)})")
                        KeyValueRow(
                            "Execution Mode",
                            if (state.activeMode == ActiveWalletMode.HOT_SIGNER) "Hot Sign & Broadcast Now" else "Build Unsigned QR/File for Cold Vault"
                        )

                        if (state.activeMode == ActiveWalletMode.HOT_SIGNER) {
                            OutlinedTextField(
                                value = pinForHotSign,
                                onValueChange = { if (it.length <= 24) pinForHotSign = it },
                                label = { Text("Enter Hot Wallet PIN to Sign & Broadcast") },
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { showConfirmReview = false; pinForHotSign = "" },
                                modifier = Modifier.weight(1f)
                            ) { Text("Edit") }
                            Button(
                                onClick = {
                                    val pinArg = if (state.activeMode == ActiveWalletMode.HOT_SIGNER) pinForHotSign else null
                                    if (selectedAsset == CryptoAsset.BTC) {
                                        onSendBtc(recipient, amountText, btcFeeRate, pinArg)
                                    } else {
                                        onSendSol(recipient, amountText, pinArg)
                                    }
                                    pinForHotSign = ""
                                    showConfirmReview = false
                                },
                                enabled = !state.isSending &&
                                    (state.activeMode == ActiveWalletMode.COLD_WATCH_ONLY || pinForHotSign.length >= 6),
                                modifier = Modifier.weight(1.6f)
                            ) {
                                Text(
                                    if (state.activeMode == ActiveWalletMode.HOT_SIGNER) "Confirm & Send" else "Create Unsigned TX"
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddressesTab(
    state: HotWalletUiState,
    onAddSavedAddress: (String, CryptoAsset, String, String) -> Unit,
    onDeleteSavedAddress: (String) -> Unit,
    onCheckBalance: (SavedAddress) -> Unit,
    onSendToSaved: (SavedAddress) -> Unit,
    onScanForNewAddress: ((PaymentUriParser.ParsedPaymentRequest) -> Unit) -> Unit,
    onAddNextBtcAddress: () -> Unit,
    onSelectBtcReceive: (Int) -> Unit,
    onAddNextHotSolAccount: (String, String) -> Unit,
    onSelectSolAccount: (Int) -> Unit,
    onCopy: (String, String) -> Unit
) {
    var addAsset by remember { mutableStateOf(CryptoAsset.BTC) }
    var newLabel by remember { mutableStateOf("") }
    var newAddress by remember { mutableStateOf("") }
    var newNote by remember { mutableStateOf("") }
    var filterAsset by remember { mutableStateOf<String>("ALL") }
    var showAddSolAccountBox by remember { mutableStateOf(false) }
    var solAccountLabel by remember { mutableStateOf("") }
    var solAccountPin by remember { mutableStateOf("") }

    // 1. Add BTC or SOL Address to Saved Address Book (Contacts / External Watch Addresses)
    SectionCard(borderColor = AegisColors.SolanaMint.copy(alpha = 0.55f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Add BTC / SOL Address", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                OutlinedButton(
                    onClick = {
                        onScanForNewAddress { parsed ->
                            addAsset = if (parsed.asset == PaymentUriParser.DetectedAsset.BTC) CryptoAsset.BTC else CryptoAsset.SOL
                            newAddress = parsed.address
                            if (!parsed.label.isNullOrBlank() && newLabel.isBlank()) {
                                newLabel = parsed.label!!
                            }
                        }
                    }
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Scan QR")
                }
            }
            Text(
                text = "Save any real Bitcoin Mainnet (bc1q/bc1p/1/3) or Solana Mainnet-Beta address to send crypto in 1 tap or check its live on-chain balance.",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip(
                    label = "Bitcoin (BTC)",
                    selected = addAsset == CryptoAsset.BTC,
                    accent = AegisColors.BitcoinOrange,
                    onClick = { addAsset = CryptoAsset.BTC },
                    modifier = Modifier.weight(1f)
                )
                ModeChip(
                    label = "Solana (SOL)",
                    selected = addAsset == CryptoAsset.SOL,
                    accent = AegisColors.SolanaMint,
                    onClick = { addAsset = CryptoAsset.SOL },
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = newLabel,
                onValueChange = { newLabel = it },
                label = { Text("Name / Label (e.g. Alice BTC, Exchange SOL)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = newAddress,
                onValueChange = { newAddress = it.trim() },
                label = { Text(if (addAsset == CryptoAsset.BTC) "Bitcoin Mainnet Address (bc1q/bc1p/1/3)" else "Solana Mainnet-Beta Address") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (newAddress.isNotBlank()) {
                val valid = if (addAsset == CryptoAsset.BTC) {
                    BitcoinAddress.isValidMainnetAddress(newAddress)
                } else {
                    SolanaKeypair.isValidSolanaAddress(newAddress)
                }
                Text(
                    text = if (valid) "Valid ${addAsset.name} Mainnet address" else "Invalid ${addAsset.name} Mainnet address",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (valid) AegisColors.SuccessGreen else AegisColors.DangerRed
                )
            }
            OutlinedTextField(
                value = newNote,
                onValueChange = { newNote = it },
                label = { Text("Optional Note") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onAddSavedAddress(newLabel, addAsset, newAddress, newNote)
                    newLabel = ""
                    newAddress = ""
                    newNote = ""
                },
                enabled = newLabel.isNotBlank() && newAddress.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save ${addAsset.name} Address")
            }
        }
    }

    // 2. Saved Address Book List
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Saved Address Book (${state.savedAddresses.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("ALL", "BTC", "SOL").forEach { f ->
                        OutlinedButton(
                            onClick = { filterAsset = f },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (filterAsset == f) AegisColors.SolanaMint else AegisColors.TextSecondary
                            )
                        ) { Text(f, style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }

            val filtered = state.savedAddresses.filter { filterAsset == "ALL" || it.asset == filterAsset }
            if (filtered.isEmpty()) {
                Text("No saved addresses yet. Add a BTC or SOL Mainnet address above.", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
            } else {
                filtered.forEach { entry ->
                    val accent = if (entry.asset == "BTC") AegisColors.BitcoinOrange else AegisColors.SolanaMint
                    val liveBal = state.savedAddressLiveBalances[entry.id]
                    val isChecking = state.checkingBalanceId == entry.id
                    SectionCard(backgroundColor = AegisColors.CardElevated, borderColor = accent.copy(alpha = 0.45f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(entry.asset, accent)
                                    Text(entry.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                                }
                                IconButton(onClick = { onDeleteSavedAddress(entry.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AegisColors.DangerRed)
                                }
                            }
                            Text(
                                text = entry.address,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = AegisColors.TextSecondary
                            )
                            if (entry.note.isNotBlank()) {
                                Text(entry.note, style = MaterialTheme.typography.labelSmall, color = AegisColors.TextMuted)
                            }
                            if (liveBal != null) {
                                Text("Live Mainnet Balance: $liveBal", style = MaterialTheme.typography.labelMedium, color = AegisColors.SuccessGreen, fontFamily = FontFamily.Monospace)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(onClick = { onSendToSaved(entry) }, modifier = Modifier.weight(1f)) {
                                    Text("Send ${entry.asset}")
                                }
                                OutlinedButton(
                                    onClick = { onCheckBalance(entry) },
                                    enabled = !isChecking,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (isChecking) "Checking..." else "Live Balance")
                                }
                                IconButton(onClick = { onCopy(entry.label, entry.address) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = AegisColors.TextPrimary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 3. My Own Derived HD Wallet Addresses (Add More Real BTC BIP-84 & SOL SLIP-0010 Addresses)
    SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.5f)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("My Derived BTC Addresses", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.BitcoinOrange)
                Button(onClick = onAddNextBtcAddress) { Text("+ Add BTC Addr") }
            }
            Text(
                text = "Real BIP-84 Native SegWit addresses derived from your account zpub. All added addresses are automatically scanned for real UTXOs and spendable in Send.",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            state.derivedBtcReceiveAddresses.forEach { item ->
                val addrSats = state.btcUtxos.filter { it.address == item.address }.sumOf { it.valueSats }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AegisColors.CardElevated)
                        .clickable { onSelectBtcReceive(item.index) }
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${item.path}  •  ${Formatters.formatBtc(addrSats)}", style = MaterialTheme.typography.labelSmall, color = AegisColors.BitcoinOrange, fontWeight = FontWeight.Bold)
                        Text(Formatters.shortenAddress(item.address, 12, 10), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                    }
                    IconButton(onClick = { onCopy("BTC ${item.path}", item.address) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = AegisColors.TextSecondary)
                    }
                }
            }
        }
    }

    SectionCard(borderColor = AegisColors.SolanaMint.copy(alpha = 0.5f)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("My Derived SOL Accounts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.SolanaMint)
                if (state.activeMode == ActiveWalletMode.HOT_SIGNER) {
                    Button(onClick = { showAddSolAccountBox = !showAddSolAccountBox }) { Text("+ Add SOL Acct") }
                }
            }
            if (state.activeMode == ActiveWalletMode.COLD_WATCH_ONLY) {
                Text(
                    text = "To add more Cold Vault Solana accounts, add them offline in Aegis Cold Vault → Pair / Keys, then re-scan the Pairing QR here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.ColdCyan
                )
            }
            if (showAddSolAccountBox && state.activeMode == ActiveWalletMode.HOT_SIGNER) {
                SectionCard(backgroundColor = AegisColors.CardElevated) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Derive Next SLIP-0010 Ed25519 Account", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                        OutlinedTextField(
                            value = solAccountLabel,
                            onValueChange = { solAccountLabel = it },
                            label = { Text("Account Label (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = solAccountPin,
                            onValueChange = { if (it.length <= 24) solAccountPin = it },
                            label = { Text("Enter Hot Wallet PIN to Derive") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                onAddNextHotSolAccount(solAccountPin, solAccountLabel)
                                solAccountPin = ""
                                solAccountLabel = ""
                                showAddSolAccountBox = false
                            },
                            enabled = solAccountPin.length >= 6,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Derive & Add Solana Address") }
                    }
                }
            }
            state.activeSolanaAccounts.forEach { acct ->
                val bal = state.solanaBalancesByAddress[acct.address] ?: if (acct.address == state.activeSolAddress) state.solLamports else 0L
                val isSelected = acct.accountIndex == state.activeSolanaAccountIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) AegisColors.SolanaMint.copy(alpha = 0.14f) else AegisColors.CardElevated)
                        .border(1.dp, if (isSelected) AegisColors.SolanaMint else AegisColors.BorderSubtle, RoundedCornerShape(10.dp))
                        .clickable { onSelectSolAccount(acct.accountIndex) }
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${acct.label} (m/44'/501'/${acct.accountIndex}'/0') • ${Formatters.formatSol(bal)}", style = MaterialTheme.typography.labelSmall, color = AegisColors.SolanaMint, fontWeight = FontWeight.Bold)
                        Text(Formatters.shortenAddress(acct.address, 12, 10), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                    }
                    IconButton(onClick = { onCopy(acct.label, acct.address) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = AegisColors.TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiveTab(
    state: HotWalletUiState,
    onSelectBtcIndex: (Int) -> Unit,
    onAddNextBtcAddress: () -> Unit,
    onSelectSolAccount: (Int) -> Unit,
    onCopy: (String, String) -> Unit
) {
    var selectedAsset by remember { mutableStateOf(CryptoAsset.BTC) }
    val address = if (selectedAsset == CryptoAsset.BTC) {
        state.activeBtcReceiveAddress
    } else {
        state.activeSolAddress.orEmpty()
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ModeChip(
            label = "Receive BTC",
            selected = selectedAsset == CryptoAsset.BTC,
            accent = AegisColors.BitcoinOrange,
            onClick = { selectedAsset = CryptoAsset.BTC },
            modifier = Modifier.weight(1f)
        )
        ModeChip(
            label = "Receive SOL",
            selected = selectedAsset == CryptoAsset.SOL,
            accent = AegisColors.SolanaMint,
            onClick = { selectedAsset = CryptoAsset.SOL },
            modifier = Modifier.weight(1f)
        )
    }

    SectionCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (selectedAsset == CryptoAsset.BTC)
                    "Bitcoin Mainnet (Index #${state.activeBtcReceiveIndex})"
                else
                    "${state.activeSolAccount?.label ?: "Solana Mainnet-Beta"}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary
            )
            if (address.isNotBlank()) {
                StaticQrImage(content = address)
                Text(
                    text = address,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = AegisColors.TextPrimary
                )
                Button(
                    onClick = { onCopy("${selectedAsset.name} Mainnet Address", address) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Copy ${selectedAsset.name} Address")
                }
            }
            if (selectedAsset == CryptoAsset.BTC) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.activeBtcReceiveCount > 1) {
                        OutlinedButton(
                            onClick = { onSelectBtcIndex((state.activeBtcReceiveIndex + 1) % state.activeBtcReceiveCount) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Switch (${state.activeBtcReceiveIndex + 1}/${state.activeBtcReceiveCount})") }
                    }
                    OutlinedButton(onClick = onAddNextBtcAddress, modifier = Modifier.weight(1f)) {
                        Text("+ New BTC Address")
                    }
                }
            } else if (state.activeSolanaAccounts.size > 1) {
                OutlinedButton(
                    onClick = {
                        val list = state.activeSolanaAccounts
                        val pos = list.indexOfFirst { it.accountIndex == state.activeSolanaAccountIndex }.coerceAtLeast(0)
                        onSelectSolAccount(list[(pos + 1) % list.size].accountIndex)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Switch SOL Account (${state.activeSolanaAccounts.size} available)") }
            }
            Text(
                text = if (selectedAsset == CryptoAsset.BTC)
                    "Derivation: m/84'/0'/0'/0/${state.activeBtcReceiveIndex} • Send ONLY Bitcoin Mainnet (BTC) to this address."
                else
                    "Derivation: m/44'/501'/${state.activeSolanaAccountIndex}'/0' • Send ONLY Solana Mainnet-Beta (SOL) to this address.",
                style = MaterialTheme.typography.labelSmall,
                color = AegisColors.TextSecondary
            )
        }
    }
}

@Composable
private fun HotOnboardingFlow(
    viewModel: HotWalletViewModel,
    canCancel: Boolean,
    onCancel: () -> Unit,
    onPairColdQr: () -> Unit,
    onPairColdFile: () -> Unit,
    onComplete: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    var mode by remember { mutableStateOf(OnboardingMode.CHOOSE) }
    var wordCount by remember { mutableIntStateOf(12) }
    var generatedWords by remember { mutableStateOf<List<String>>(emptyList()) }
    var backedUpChecked by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AegisColors.ObsidianBg)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Aegis Hot Wallet",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary
                )
                Text(
                    text = "Real Bitcoin Mainnet (BIP-84) & Solana Mainnet-Beta",
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.TextSecondary
                )
            }
            if (canCancel) {
                OutlinedButton(onClick = onCancel) { Text("Back") }
            }
        }

        state.errorMessage?.let {
            Text(it, color = AegisColors.DangerRed, style = MaterialTheme.typography.bodySmall)
        }

        when (mode) {
            OnboardingMode.CHOOSE -> {
                SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.6f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusPill("ONLINE HOT WALLET", AegisColors.BitcoinOrange)
                        Text(
                            text = "Create or Import Hot Keys",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "Generates real BIP-39 entropy locally, derives BTC bc1q... & SOL Ed25519 keys, and encrypts your seed with Android Keystore + PIN AES-256-GCM.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    wordCount = 12
                                    generatedWords = viewModel.generateFreshMnemonic(12)
                                    backedUpChecked = false
                                    mode = OnboardingMode.CREATE_SHOW_SEED
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("New 12-Word") }
                            OutlinedButton(
                                onClick = {
                                    wordCount = 24
                                    generatedWords = viewModel.generateFreshMnemonic(24)
                                    backedUpChecked = false
                                    mode = OnboardingMode.CREATE_SHOW_SEED
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("New 24-Word") }
                        }
                        OutlinedButton(
                            onClick = { mode = OnboardingMode.IMPORT_SEED },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Import Existing BIP-39 Recovery Phrase") }
                    }
                }

                SectionCard(borderColor = AegisColors.ColdCyan.copy(alpha = 0.6f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusPill("AIR-GAPPED COMPANION (WATCH-ONLY)", AegisColors.ColdCyan)
                        Text(
                            text = "Pair Separate Aegis Cold Vault APK",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "Keep private keys strictly on your offline Cold Vault device. This Hot Wallet tracks real Mainnet balances, builds unsigned BTC PSBTs & Solana transactions, and broadcasts after Cold Vault signs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onPairColdQr,
                                colors = ButtonDefaults.buttonColors(containerColor = AegisColors.ColdCyan, contentColor = Color(0xFF001C29)),
                                modifier = Modifier.weight(1f)
                            ) { Text("Scan Cold QR") }
                            OutlinedButton(
                                onClick = onPairColdFile,
                                modifier = Modifier.weight(1f)
                            ) { Text("Import JSON") }
                        }
                    }
                }
            }

            OnboardingMode.CREATE_SHOW_SEED -> {
                SectionCard(borderColor = AegisColors.WarningAmber) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Write Down Your $wordCount-Word Recovery Phrase",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.WarningAmber
                        )
                        Text(
                            text = "These words control real Bitcoin & Solana Mainnet funds. Never share them or store screenshots in the cloud.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.TextSecondary
                        )
                        MnemonicWordGrid(words = generatedWords)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = backedUpChecked, onCheckedChange = { backedUpChecked = it })
                            Text(
                                text = "I securely backed up my recovery phrase offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = AegisColors.TextPrimary
                            )
                        }
                    }
                }

                if (backedUpChecked) {
                    PinEntryCard(
                        title = "Set Vault Encryption PIN",
                        subtitle = "Encrypts your BIP-39 seed with PBKDF2-HMAC-SHA256 + AES-256-GCM + Android Keystore.",
                        pin = pin,
                        onPinChange = { pin = it; localError = null },
                        confirmPin = confirmPin,
                        onConfirmPinChange = { confirmPin = it; localError = null },
                        errorMessage = localError,
                        actionLabel = "Create Real Mainnet Hot Wallet",
                        onSubmit = {
                            if (pin != confirmPin) {
                                localError = "PIN entries do not match"
                            } else {
                                viewModel.setupHotWallet(generatedWords.joinToString(" "), pin, onComplete)
                            }
                        },
                        secondaryLabel = "Back",
                        onSecondary = { mode = OnboardingMode.CHOOSE }
                    )
                } else {
                    OutlinedButton(onClick = { mode = OnboardingMode.CHOOSE }, modifier = Modifier.fillMaxWidth()) {
                        Text("Back")
                    }
                }
            }

            OnboardingMode.IMPORT_SEED -> {
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Import BIP-39 Mnemonic (12 or 24 words)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        OutlinedTextField(
                            value = importText,
                            onValueChange = { importText = it; localError = null },
                            label = { Text("Enter recovery words separated by spaces") },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                PinEntryCard(
                    title = "Protect Imported Wallet with PIN",
                    subtitle = "Your mnemonic will be validated against the official BIP-39 checksum and encrypted immediately.",
                    pin = pin,
                    onPinChange = { pin = it; localError = null },
                    confirmPin = confirmPin,
                    onConfirmPinChange = { confirmPin = it; localError = null },
                    errorMessage = localError,
                    actionLabel = "Import & Derive Mainnet Keys",
                    onSubmit = {
                        if (!Bip39.validateMnemonic(importText)) {
                            localError = "Invalid BIP-39 mnemonic phrase or checksum"
                        } else if (pin != confirmPin) {
                            localError = "PIN entries do not match"
                        } else {
                            viewModel.setupHotWallet(importText, pin, onComplete)
                        }
                    },
                    secondaryLabel = "Back",
                    onSecondary = { mode = OnboardingMode.CHOOSE }
                )
            }
        }
    }
}

@Composable
private fun ColdBridgeOverlay(
    pending: PendingColdTransfer,
    isBroadcasting: Boolean,
    errorMessage: String?,
    statusBanner: String?,
    onExportFile: () -> Unit,
    onScanSignedQr: () -> Unit,
    onImportSignedFile: () -> Unit,
    onBroadcast: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AegisColors.ObsidianBg)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Air-Gapped Cold Signing", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AegisColors.ColdCyan)
                Text("Step 1: Sign on offline Cold Vault • Step 2: Broadcast here", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
            }
            OutlinedButton(onClick = onClose) { Text("Close") }
        }

        errorMessage?.let {
            SectionCard(borderColor = AegisColors.DangerRed) {
                Text(it, color = AegisColors.DangerRed, style = MaterialTheme.typography.bodySmall)
            }
        }
        statusBanner?.let {
            SectionCard(borderColor = AegisColors.SuccessGreen) {
                Text(it, color = AegisColors.SuccessGreen, style = MaterialTheme.typography.bodySmall)
            }
        }

        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Unsigned Transaction Summary", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                pending.summaryLines.forEach { (k, v) -> KeyValueRow(k, v) }
            }
        }

        if (pending.signedRawBroadcastPayload == null) {
            if (pending.unsignedQrPayload.isNotBlank()) {
                AnimatedAirGapQrDisplay(
                    payload = pending.unsignedQrPayload,
                    title = "1. Scan this QR on Aegis Cold Vault",
                    subtitle = "Cold Vault will decode, verify, and sign offline with zero Internet access."
                )
                OutlinedButton(onClick = onExportFile, modifier = Modifier.fillMaxWidth()) {
                    Text("Or Save Offline File (${pending.fileSuggestedName})")
                }
            }
            SectionCard(borderColor = AegisColors.ColdCyan) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("2. Return Signed Transaction from Cold Vault", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onScanSignedQr, modifier = Modifier.weight(1f)) { Text("Scan Signed QR") }
                        OutlinedButton(onClick = onImportSignedFile, modifier = Modifier.weight(1f)) { Text("Import Signed File") }
                    }
                }
            }
        } else {
            SectionCard(borderColor = AegisColors.SuccessGreen) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatusPill("CRYPTOGRAPHICALLY VERIFIED", AegisColors.SuccessGreen)
                    Text(
                        text = "Ready to Broadcast to ${pending.asset.name} Mainnet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    KeyValueRow("TXID / Signature", Formatters.shortenAddress(pending.signedReadyTxId.orEmpty(), 12, 12), monospace = true)
                    Button(
                        onClick = onBroadcast,
                        enabled = !isBroadcasting,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = AegisColors.SuccessGreen, contentColor = Color(0xFF002116))
                    ) {
                        Text(if (isBroadcasting) "Broadcasting to Mainnet..." else "Broadcast Signed TX to ${pending.asset.name} Mainnet")
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultSettingsTab(
    state: HotWalletUiState,
    onSaveSettings: (HotWalletSettings) -> Unit,
    onPairColdQr: () -> Unit,
    onPairColdFile: () -> Unit,
    onBroadcastStandaloneQr: () -> Unit,
    onBroadcastStandaloneFile: () -> Unit,
    onUnpairCold: () -> Unit,
    onAddHotWallet: () -> Unit,
    onRevealSeed: (String) -> Unit,
    onHideSeed: () -> Unit,
    onWipeHot: () -> Unit
) {
    var btcTreasury by remember(state.settings) { mutableStateOf(state.settings.btcTreasuryAddress) }
    var solTreasury by remember(state.settings) { mutableStateOf(state.settings.solTreasuryAddress) }
    var customBtcUrl by remember(state.settings) { mutableStateOf(state.settings.customBtcApiUrl) }
    var customSolUrl by remember(state.settings) { mutableStateOf(state.settings.customSolRpcUrl) }
    var payMeGateEmail by remember(state.settings) { mutableStateOf(state.settings.payMeGateCustomerEmail) }
    var payMeGateApiKey by remember(state.settings) { mutableStateOf(state.settings.payMeGateApiKey) }
    var payMeGateRelayUrl by remember(state.settings) { mutableStateOf(state.settings.payMeGateRelayUrl) }
    var revealPin by remember { mutableStateOf("") }
    var confirmWipe by remember { mutableStateOf(false) }

    SectionCard(borderColor = AegisColors.ColdCyan.copy(alpha = 0.5f)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Security, contentDescription = null, tint = AegisColors.ColdCyan)
                Text("Air-Gapped Cold Vault Companion", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
            }
            val cold = state.pairedColdVault
            if (cold != null) {
                KeyValueRow("Vault Label", cold.label)
                KeyValueRow("BTC Fingerprint", cold.btcMasterFingerprint, monospace = true)
                KeyValueRow("Cold BTC", "${Formatters.shortenAddress(cold.btcReceiveAddress0)} (${cold.btcReceiveCount} addr)", monospace = true)
                KeyValueRow("Cold SOL", "${Formatters.shortenAddress(cold.solanaAddress)} (${cold.resolvedSolanaAccounts().size} acct)", monospace = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPairColdQr, modifier = Modifier.weight(1f)) { Text("Re-Pair QR") }
                    OutlinedButton(onClick = onUnpairCold, modifier = Modifier.weight(1f)) { Text("Unpair") }
                }
            } else {
                Text(
                    text = "No Cold Vault paired yet. Open Aegis Cold Vault on an offline phone, tap Export Pairing QR, and scan it here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.TextSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onPairColdQr, modifier = Modifier.weight(1f)) { Text("Scan Cold QR") }
                    OutlinedButton(onClick = onPairColdFile, modifier = Modifier.weight(1f)) { Text("Import JSON") }
                }
            }
            HorizontalDivider(color = AegisColors.BorderSubtle)
            Text("Broadcast Any Signed Cold TX Directly", style = MaterialTheme.typography.labelLarge, color = AegisColors.TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onBroadcastStandaloneQr, modifier = Modifier.weight(1f)) { Text("Scan Signed QR") }
                OutlinedButton(onClick = onBroadcastStandaloneFile, modifier = Modifier.weight(1f)) { Text("Import Signed File") }
            }
        }
    }

    SectionCard(borderColor = AegisColors.SolanaPurple.copy(alpha = 0.55f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "PayMeGate Private Service",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.SolanaPurple,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    text = when {
                        state.isUsingRelayMode -> "RELAY LIVE"
                        state.isPaymentServiceReady -> "PRIVATE LIVE"
                        else -> "KEY OR RELAY"
                    },
                    color = if (state.isPaymentServiceReady) AegisColors.SuccessGreen else AegisColors.WarningAmber
                )
            }
            Text(
                text = when {
                    state.hasBuiltInPayMeGateKey ->
                        "Private PayMeGate On-Ramp & Off-Ramp run together automatically in the background via your built-in merchant API key (zero Cloud SQL, zero simulation)."
                    state.hasBuiltInPayMeGateRelay ->
                        "Connected automatically via your stateless PayMeGate Cloudflare Worker relay (zero secrets on device, payout wallet changes blocked, zero simulation)."
                    else ->
                        "Public Open-Source APK (zero secrets embedded). Install the PrivateLive APK for zero-setup access, OR enter your stateless Cloudflare Worker Relay URL or device-local PayMeGate key below."
                },
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            if (!state.hasBuiltInPayMeGate) {
                OutlinedTextField(
                    value = payMeGateRelayUrl,
                    onValueChange = { payMeGateRelayUrl = it },
                    label = { Text("Cloudflare Worker Relay URL (https://...workers.dev)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = payMeGateApiKey,
                    onValueChange = { payMeGateApiKey = it },
                    label = { Text("Or PayMeGate Merchant API Key (device-local)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = payMeGateEmail,
                onValueChange = { payMeGateEmail = it },
                label = { Text("Default Checkout Receipt Email") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onSaveSettings(
                        HotWalletSettings(
                            btcTreasuryAddress = btcTreasury,
                            solTreasuryAddress = solTreasury,
                            customBtcApiUrl = customBtcUrl,
                            customSolRpcUrl = customSolUrl,
                            payMeGateCustomerEmail = payMeGateEmail,
                            payMeGateApiKey = payMeGateApiKey,
                            payMeGateRelayUrl = payMeGateRelayUrl
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AegisColors.SolanaPurple, contentColor = Color.White)
            ) { Text(if (state.hasBuiltInPayMeGate) "Save Receipt Email" else "Save PayMeGate Settings") }
        }
    }

    SectionCard(borderColor = AegisColors.SolanaMint.copy(alpha = 0.45f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("App Service Fee Treasury (\$0.0001 USD / 0.01¢)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.SolanaMint)
            Text(
                text = "Configure your own Mainnet treasury addresses to receive the \$0.0001 USD (0.01 cent) app service fee on top of real network fees. For Solana, fund the treasury once with >= 0.000891 SOL for rent-exemption. For Bitcoin, outputs below Bitcoin's 294-sat P2WPKH dust limit are automatically waived so nodes never reject transactions.",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            OutlinedTextField(
                value = solTreasury,
                onValueChange = { solTreasury = it },
                label = { Text("Solana Mainnet Treasury Address (SOL)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = btcTreasury,
                onValueChange = { btcTreasury = it },
                label = { Text("Bitcoin Mainnet Treasury Address (BTC)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            HorizontalDivider(color = AegisColors.BorderSubtle)
            Text("Optional Custom Mainnet Endpoints (HTTPS)", style = MaterialTheme.typography.labelLarge, color = AegisColors.TextPrimary)
            OutlinedTextField(
                value = customSolUrl,
                onValueChange = { customSolUrl = it },
                label = { Text("Custom Solana Mainnet RPC (blank = public failover)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = customBtcUrl,
                onValueChange = { customBtcUrl = it },
                label = { Text("Custom Bitcoin Esplora/Mempool API (blank = mempool.space)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onSaveSettings(
                        HotWalletSettings(
                            btcTreasuryAddress = btcTreasury,
                            solTreasuryAddress = solTreasury,
                            customBtcApiUrl = customBtcUrl,
                            customSolRpcUrl = customSolUrl,
                            payMeGateCustomerEmail = payMeGateEmail,
                            payMeGateApiKey = payMeGateApiKey,
                            payMeGateRelayUrl = payMeGateRelayUrl
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save All Settings") }
        }
    }

    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Hot Wallet Key Management", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
            if (!state.hasHotWallet) {
                Text("You are currently running in Cold Watch-Only mode (no private keys stored here).", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
                Button(onClick = onAddHotWallet, modifier = Modifier.fillMaxWidth()) { Text("Also Create / Import Hot Wallet") }
            } else {
                val revealed = state.revealedMnemonic
                if (revealed != null) {
                    Text("Recovery Phrase (Screenshots Blocked):", color = AegisColors.WarningAmber, fontWeight = FontWeight.Bold)
                    MnemonicWordGrid(words = revealed)
                    Button(onClick = onHideSeed, modifier = Modifier.fillMaxWidth()) { Text("Hide Recovery Phrase") }
                } else {
                    OutlinedTextField(
                        value = revealPin,
                        onValueChange = { if (it.length <= 24) revealPin = it },
                        label = { Text("Enter Vault PIN to View Recovery Seed") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { onRevealSeed(revealPin); revealPin = "" },
                        enabled = revealPin.length >= 6,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Reveal Hot Wallet BIP-39 Seed") }
                }
                HorizontalDivider(color = AegisColors.BorderSubtle)
                if (!confirmWipe) {
                    OutlinedButton(
                        onClick = { confirmWipe = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AegisColors.DangerRed),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Wipe Local Hot Wallet") }
                } else {
                    Text("Confirm permanent wipe of local Hot Wallet keys? Ensure your seed is backed up!", color = AegisColors.DangerRed, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onWipeHot(); confirmWipe = false },
                            colors = ButtonDefaults.buttonColors(containerColor = AegisColors.DangerRed),
                            modifier = Modifier.weight(1f)
                        ) { Text("Confirm Wipe") }
                        OutlinedButton(onClick = { confirmWipe = false }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}
