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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Send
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
import kotlin.math.roundToLong

private enum class HotTab { PORTFOLIO, SEND, RECEIVE, SETTINGS }
private enum class ScannerPurpose { PAIR_COLD, SCAN_RECIPIENT, SCAN_SIGNED_TX }
private enum class OnboardingMode { CHOOSE, CREATE_SHOW_SEED, IMPORT_SEED }

@Composable
fun HotWalletApp(
    viewModel: HotWalletViewModel,
    onSecureScreenChanged: (Boolean) -> Unit
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    var activeTab by remember { mutableStateOf(HotTab.PORTFOLIO) }
    var activeScanner by remember { mutableStateOf<ScannerPurpose?>(null) }
    var scannedRecipientCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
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
                    ScannerPurpose.SCAN_RECIPIENT -> "Scan Recipient Address"
                    ScannerPurpose.SCAN_SIGNED_TX -> "Scan Signed TX from Cold Vault"
                },
                subtitle = when (purpose) {
                    ScannerPurpose.PAIR_COLD -> "Point camera at the Watch-Only Pairing QR on Aegis Cold Vault"
                    ScannerPurpose.SCAN_RECIPIENT -> "Scan a Bitcoin Mainnet (bc1/1/3) or Solana address QR"
                    ScannerPurpose.SCAN_SIGNED_TX -> "Point camera at the Signed QR displayed by Aegis Cold Vault"
                },
                onPayloadScanned = { payload ->
                    activeScanner = null
                    when (purpose) {
                        ScannerPurpose.PAIR_COLD -> viewModel.importColdPairing(payload)
                        ScannerPurpose.SCAN_RECIPIENT -> {
                            val cleaned = payload
                                .removePrefix("bitcoin:").removePrefix("solana:")
                                .substringBefore("?").trim()
                            scannedRecipientCallback?.invoke(cleaned)
                        }
                        ScannerPurpose.SCAN_SIGNED_TX -> viewModel.processSignedFromColdVault(payload, null)
                    }
                },
                onImportFileClick = if (purpose != ScannerPurpose.SCAN_RECIPIENT) {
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

        Scaffold(
            containerColor = AegisColors.ObsidianBg,
            bottomBar = {
                NavigationBar(containerColor = AegisColors.SurfaceDark) {
                    NavigationBarItem(
                        selected = activeTab == HotTab.PORTFOLIO,
                        onClick = { activeTab = HotTab.PORTFOLIO },
                        icon = { Icon(Icons.Default.AccountBalanceWallet, contentDescription = "Portfolio") },
                        label = { Text("Portfolio") }
                    )
                    NavigationBarItem(
                        selected = activeTab == HotTab.SEND,
                        onClick = { activeTab = HotTab.SEND },
                        icon = { Icon(Icons.Default.Send, contentDescription = "Send") },
                        label = { Text("Send") }
                    )
                    NavigationBarItem(
                        selected = activeTab == HotTab.RECEIVE,
                        onClick = { activeTab = HotTab.RECEIVE },
                        icon = { Icon(Icons.Default.QrCode2, contentDescription = "Receive") },
                        label = { Text("Receive") }
                    )
                    NavigationBarItem(
                        selected = activeTab == HotTab.SETTINGS,
                        onClick = { activeTab = HotTab.SETTINGS },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Cold & Settings") },
                        label = { Text("Vault") }
                    )
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header with Active Signer / Watch-Only Mode Pill + Refresh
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
                    IconButton(onClick = { viewModel.refreshPortfolio() }) {
                        if (state.isRefreshing) {
                            CircularProgressIndicator(modifier = Modifier.padding(4.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh Mainnet", tint = AegisColors.TextPrimary)
                        }
                    }
                }

                // Switcher if both Hot Wallet & Cold Watch-Only exist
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

                // Status & Error Banners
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
                        onSendBtc = { activeTab = HotTab.SEND },
                        onReceive = { activeTab = HotTab.RECEIVE },
                        onCopy = { label, text -> copyToClipboard(context, label, text) }
                    )
                    HotTab.SEND -> SendTab(
                        state = state,
                        onScanRecipient = { cb ->
                            scannedRecipientCallback = cb
                            activeScanner = ScannerPurpose.SCAN_RECIPIENT
                        },
                        onSendBtc = { to, amt, rate, pin -> viewModel.sendBitcoin(to, amt, rate, pin) },
                        onSendSol = { to, amt, pin -> viewModel.sendSolana(to, amt, pin) },
                        onCopyTxId = { txid -> copyToClipboard(context, "Transaction ID", txid) }
                    )
                    HotTab.RECEIVE -> ReceiveTab(
                        state = state,
                        onCopy = { label, text -> copyToClipboard(context, label, text) }
                    )
                    HotTab.SETTINGS -> VaultSettingsTab(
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
            .padding(vertical = 10.dp, horizontal = 12.dp),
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
private fun PortfolioTab(
    state: HotWalletUiState,
    onSendBtc: () -> Unit,
    onReceive: () -> Unit,
    onCopy: (String, String) -> Unit
) {
    // Total Balance Card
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
                text = "App Service Fee Policy: \$0.0001 USD (0.01¢) + real network fee • BTC 294-sat dust protected",
                style = MaterialTheme.typography.labelSmall,
                color = AegisColors.SolanaMint
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSendBtc, modifier = Modifier.weight(1f)) { Text("Send") }
                OutlinedButton(onClick = onReceive, modifier = Modifier.weight(1f)) { Text("Receive") }
            }
        }
    }

    // Bitcoin Asset Card
    SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.45f)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Bitcoin (BTC)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.BitcoinOrange)
                StatusPill("BIP-84 SegWit", AegisColors.BitcoinOrange)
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
            KeyValueRow(
                label = "Receive (m/84'/0'/0'/0/0)",
                value = Formatters.shortenAddress(state.activeBtcIdentity?.receiveAddress0.orEmpty()),
                monospace = true
            )
            KeyValueRow(
                label = "Live Mempool Fees",
                value = "Eco ${state.btcRecommendedFees.economyFee} • 1h ${state.btcRecommendedFees.hourFee} • Fast ${state.btcRecommendedFees.fastestFee} sat/vB"
            )
        }
    }

    // Solana Asset Card
    SectionCard(borderColor = AegisColors.SolanaMint.copy(alpha = 0.45f)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Solana (SOL)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.SolanaMint)
                StatusPill("Mainnet-Beta", AegisColors.SolanaMint)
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
            KeyValueRow(
                label = "Address (m/44'/501'/0'/0')",
                value = Formatters.shortenAddress(state.activeSolAddress.orEmpty()),
                monospace = true
            )
            KeyValueRow(
                label = "Base Validator Fee",
                value = "5,000 lamports (~0.000005 SOL)"
            )
        }
    }

    // Recent Mainnet Activity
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
    onScanRecipient: ((String) -> Unit) -> Unit,
    onSendBtc: (String, String, Long, String?) -> Unit,
    onSendSol: (String, String, String?) -> Unit,
    onCopyTxId: (String) -> Unit
) {
    var selectedAsset by remember { mutableStateOf(CryptoAsset.BTC) }
    var recipient by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var btcFeeRate by remember(state.btcRecommendedFees) { mutableLongStateOf(state.btcRecommendedFees.hourFee) }
    var customFeeText by remember(state.btcRecommendedFees) { mutableStateOf(state.btcRecommendedFees.hourFee.toString()) }
    var pinForHotSign by remember { mutableStateOf("") }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ModeChip(
            label = "Send Bitcoin (BTC)",
            selected = selectedAsset == CryptoAsset.BTC,
            accent = AegisColors.BitcoinOrange,
            onClick = { selectedAsset = CryptoAsset.BTC; recipient = ""; amountText = "" },
            modifier = Modifier.weight(1f)
        )
        ModeChip(
            label = "Send Solana (SOL)",
            selected = selectedAsset == CryptoAsset.SOL,
            accent = AegisColors.SolanaMint,
            onClick = { selectedAsset = CryptoAsset.SOL; recipient = ""; amountText = "" },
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

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = recipient,
                    onValueChange = { recipient = it.trim() },
                    label = { Text(if (selectedAsset == CryptoAsset.BTC) "Recipient BTC Address (bc1/1/3)" else "Recipient SOL Address") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { onScanRecipient { scanned -> recipient = scanned } }) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan Recipient QR", tint = MaterialTheme.colorScheme.primary)
                }
            }

            if (recipient.isNotBlank()) {
                val addrValidation = if (selectedAsset == CryptoAsset.BTC) {
                    runCatching {
                        val parsed = BitcoinAddress.parseMainnetAddress(recipient)
                        true to "Valid Bitcoin Mainnet ${parsed.scriptType.name} address"
                    }.getOrElse { false to (it.message ?: "Invalid Bitcoin Mainnet address") }
                } else {
                    if (SolanaKeypair.isValidSolanaAddress(recipient)) {
                        true to "Valid Solana Mainnet-Beta Ed25519 address"
                    } else {
                        false to "Invalid Solana Base58 public key"
                    }
                }
                Text(
                    text = addrValidation.second,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (addrValidation.first) AegisColors.SuccessGreen else AegisColors.DangerRed
                )
            }

            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text("Amount (${selectedAsset.name})") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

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
                            onClick = { btcFeeRate = rate; customFeeText = rate.toString() },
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
                    },
                    label = { Text("Custom Miner Fee (sat/vB, min 1)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Transparent Real Fee Breakdown Box
            val btcPrice = state.prices?.btcUsd ?: 90_000.0
            val solPrice = state.prices?.solUsd ?: 180.0
            SectionCard(backgroundColor = AegisColors.CardElevated) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Live Mainnet Fee Breakdown", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                    if (selectedAsset == CryptoAsset.BTC) {
                        val estVBytes = 141 // typical 1-in 2-out P2WPKH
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

            Button(
                onClick = {
                    val pinArg = if (state.activeMode == ActiveWalletMode.HOT_SIGNER) pinForHotSign else null
                    if (selectedAsset == CryptoAsset.BTC) {
                        onSendBtc(recipient, amountText, btcFeeRate, pinArg)
                    } else {
                        onSendSol(recipient, amountText, pinArg)
                    }
                    pinForHotSign = ""
                },
                enabled = !state.isSending && recipient.isNotBlank() && amountText.isNotBlank() &&
                    (state.activeMode == ActiveWalletMode.COLD_WATCH_ONLY || pinForHotSign.length >= 6),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (state.isSending) {
                    CircularProgressIndicator(modifier = Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    if (state.activeMode == ActiveWalletMode.HOT_SIGNER)
                        "Sign & Broadcast to ${selectedAsset.name} Mainnet"
                    else
                        "Build Unsigned ${if (selectedAsset == CryptoAsset.BTC) "BIP-174 PSBT" else "Solana TX"} for Cold Vault"
                )
            }
        }
    }
}

@Composable
private fun ReceiveTab(
    state: HotWalletUiState,
    onCopy: (String, String) -> Unit
) {
    var selectedAsset by remember { mutableStateOf(CryptoAsset.BTC) }
    val address = if (selectedAsset == CryptoAsset.BTC) {
        state.activeBtcIdentity?.receiveAddress0.orEmpty()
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
                text = if (selectedAsset == CryptoAsset.BTC) "Bitcoin Mainnet (Native SegWit bc1q)" else "Solana Mainnet-Beta (Ed25519)",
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
            Text(
                text = if (selectedAsset == CryptoAsset.BTC)
                    "Derivation: m/84'/0'/0'/0/0 • Send ONLY Bitcoin Mainnet (BTC) to this address."
                else
                    "Derivation: m/44'/501'/0'/0' • Send ONLY Solana Mainnet-Beta (SOL) to this address.",
                style = MaterialTheme.typography.labelSmall,
                color = AegisColors.TextSecondary
            )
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
    var revealPin by remember { mutableStateOf("") }
    var confirmWipe by remember { mutableStateOf(false) }

    // Cold Vault Pairing Section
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
                KeyValueRow("Cold BTC", Formatters.shortenAddress(cold.btcReceiveAddress0), monospace = true)
                KeyValueRow("Cold SOL", Formatters.shortenAddress(cold.solanaAddress), monospace = true)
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

    // $0.0001 USD App Service Fee Treasury Settings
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
                            customSolRpcUrl = customSolUrl
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save Treasury & RPC Settings") }
        }
    }

    // Hot Wallet Key Backup & Security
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
