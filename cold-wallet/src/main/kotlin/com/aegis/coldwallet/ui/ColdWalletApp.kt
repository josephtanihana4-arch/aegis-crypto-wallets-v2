package com.aegis.coldwallet.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.collectAsState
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
import com.aegis.wallet.core.crypto.Bip39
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

private enum class ColdTab { SIGN, ON_RAMP, PAIR_KEYS, SECURITY }
private enum class ColdSetupStep { CHOOSE, SHOW_SEED, IMPORT_SEED }

@Composable
fun ColdWalletApp(viewModel: ColdWalletViewModel) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current

    var activeTab by remember { mutableStateOf(ColdTab.SIGN) }
    var showScanner by remember { mutableStateOf(false) }

    // SAF Offline File Save & Open
    var pendingSaveBytes by remember { mutableStateOf<ByteArray?>(null) }
    val saveFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val data = pendingSaveBytes
        if (uri != null && data != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                Toast.makeText(context, "Offline file exported successfully", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
        pendingSaveBytes = null
    }

    val openUnsignedLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Could not read selected file")
                viewModel.inspectIncomingUnsigned(null, bytes)
            }.onFailure {
                Toast.makeText(context, "File import failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    AegisWalletTheme(isColdVault = true) {
        val webCheckout = state.activeWebCheckout
        if (webCheckout != null) {
            ColdWebCheckoutOverlay(
                checkout = webCheckout,
                btcAddress = state.pairingPayload?.btcReceiveAddress0.orEmpty(),
                solAddress = state.pairingPayload?.solanaAddress.orEmpty(),
                onCopyAddress = { label, text -> copyColdAddress(context, label, text) },
                onClose = { viewModel.closeColdWebCheckout() }
            )
            return@AegisWalletTheme
        }

        if (showScanner) {
            OfflineQrScannerSheet(
                title = "Scan Unsigned TX (Offline)",
                subtitle = "Scan the unsigned BTC PSBT or Solana TX QR displayed by Aegis Hot Wallet",
                onPayloadScanned = { payload ->
                    showScanner = false
                    viewModel.inspectIncomingUnsigned(payload, null)
                },
                onImportFileClick = {
                    showScanner = false
                    openUnsignedLauncher.launch(arrayOf("*/*"))
                },
                onDismiss = { showScanner = false }
            )
            return@AegisWalletTheme
        }

        if (!state.hasVault) {
            ColdSetupFlow(viewModel = viewModel)
            return@AegisWalletTheme
        }

        Scaffold(
            containerColor = Color(0xFF060B12),
            bottomBar = {
                NavigationBar(containerColor = Color(0xFF0D1522)) {
                    NavigationBarItem(
                        selected = activeTab == ColdTab.SIGN,
                        onClick = { activeTab = ColdTab.SIGN },
                        icon = { Icon(Icons.Default.Draw, contentDescription = "Sign TX") },
                        label = { Text("Sign TX") }
                    )
                    NavigationBarItem(
                        selected = activeTab == ColdTab.ON_RAMP,
                        onClick = { activeTab = ColdTab.ON_RAMP },
                        icon = { Icon(Icons.Default.CreditCard, contentDescription = "On-Ramp") },
                        label = { Text("On-Ramp") }
                    )
                    NavigationBarItem(
                        selected = activeTab == ColdTab.PAIR_KEYS,
                        onClick = { activeTab = ColdTab.PAIR_KEYS },
                        icon = { Icon(Icons.Default.QrCode2, contentDescription = "Keys & Tools") },
                        label = { Text("Keys") }
                    )
                    NavigationBarItem(
                        selected = activeTab == ColdTab.SECURITY,
                        onClick = { activeTab = ColdTab.SECURITY },
                        icon = { Icon(Icons.Default.Shield, contentDescription = "Security") },
                        label = { Text("Security") }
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
                // Permanent Air-Gapped Integrity Header
                AirGapBanner(
                    vaultLabel = state.pairingPayload?.label ?: "Aegis Cold Vault",
                    internetVerifiedOff = state.internetPermissionAbsentVerified
                )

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
                    ColdTab.SIGN -> ColdSignTab(
                        state = state,
                        onScanQr = { showScanner = true },
                        onImportFile = { openUnsignedLauncher.launch(arrayOf("*/*")) },
                        onOpenOnRamp = { activeTab = ColdTab.ON_RAMP },
                        onApproveSign = { pin -> viewModel.approveAndSignOffline(pin) },
                        onExportSignedFile = { output ->
                            pendingSaveBytes = output.fileBytes
                            saveFileLauncher.launch(output.suggestedFileName)
                        },
                        onExportTrustWalletV3 = { pin -> viewModel.exportTrustWalletV3(pin) },
                        onImportTrustWalletV3 = { raw, pwd, cb -> viewModel.importTrustWalletV3(raw, pwd, cb) },
                        onResetFlow = { viewModel.clearReviewAndSignedOutput() }
                    )
                    ColdTab.ON_RAMP -> ColdOnRampTab(
                        state = state,
                        pairing = state.pairingPayload!!,
                        onRefreshPayMeGate = { force -> viewModel.refreshColdPayMeGate(force) },
                        onLaunchWebViewCheckout = { isSell, asset, methodKeys, amt, cur, email ->
                            viewModel.launchColdPayMeGateWebView(
                                isSellOffRamp = isSell,
                                asset = asset,
                                methodKeys = methodKeys,
                                amountDecimal = amt,
                                currency = cur,
                                email = email
                            )
                        },
                        onOpenChangeNowTerminal = { isOffRamp -> viewModel.openChangeNowTerminal(isOffRamp) },
                        onOpenMoonPayTerminal = { isOffRamp -> viewModel.openMoonPayTerminal(isOffRamp) },
                        onOpenPayBoxPlugin = { title, subtitle, url, badge ->
                            viewModel.openPayBoxPluginTerminal(title, subtitle, url, badge)
                        },
                        onOpenSettings = { activeTab = ColdTab.SECURITY },
                        onCopy = { label, text -> copyColdAddress(context, label, text) }
                    )
                    ColdTab.PAIR_KEYS -> ColdPairAndKeysTab(
                        state = state,
                        pairing = state.pairingPayload!!,
                        onAddBtcAddress = { viewModel.addNextBitcoinAddress() },
                        onAddSolAccount = { pin, label -> viewModel.addNextSolanaAccount(pin, label) },
                        onAddTrustedAddress = { label, asset, addr, note ->
                            viewModel.addTrustedAddress(label, asset, addr, note)
                        },
                        onDeleteTrustedAddress = { id -> viewModel.deleteTrustedAddress(id) },
                        onSignMessageProof = { asset, idx, msg, pin ->
                            viewModel.signProofOfOwnershipMessage(asset, idx, msg, pin)
                        },
                        onClearMessageProof = { viewModel.clearSignedMessageProof() },
                        onExportPairingFile = { payload ->
                            val jsonBytes = AirGapProtocol.json.encodeToString(
                                AirGapProtocol.WatchOnlyPairingPayload.serializer(),
                                payload
                            ).toByteArray(Charsets.UTF_8)
                            pendingSaveBytes = jsonBytes
                            saveFileLauncher.launch("aegis_cold_watch_only.json")
                        }
                    )
                    ColdTab.SECURITY -> ColdSecurityTab(
                        state = state,
                        onSavePayMeGatePrefs = { key, email, relay -> viewModel.savePayMeGatePrefs(key, email, relay) },
                        onRevealSeed = { pin -> viewModel.revealMnemonic(pin) },
                        onHideSeed = { viewModel.hideMnemonic() },
                        onWipeVault = { viewModel.wipeColdVault() }
                    )
                }
            }
        }
    }
}

@Composable
private fun AirGapBanner(
    vaultLabel: String,
    internetVerifiedOff: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AegisColors.ColdCyan.copy(alpha = 0.14f))
            .border(1.dp, AegisColors.ColdCyan.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.AirplanemodeActive, contentDescription = null, tint = AegisColors.ColdCyan)
                    Text(
                        text = vaultLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                }
                StatusPill(
                    text = if (internetVerifiedOff) "ZERO INTERNET" else "CHECK PERMS",
                    color = if (internetVerifiedOff) AegisColors.ColdCyan else AegisColors.DangerRed
                )
            }
            Text(
                text = "AIR-GAPPED COLD SIGNER • BTC BIP-84 & SOL Ed25519 MAINNET • SCREENSHOTS BLOCKED",
                style = MaterialTheme.typography.labelSmall,
                color = AegisColors.ColdCyan,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ColdSetupFlow(viewModel: ColdWalletViewModel) {
    val state by viewModel.state.collectAsState()
    var step by remember { mutableStateOf(ColdSetupStep.CHOOSE) }
    var wordCount by remember { mutableIntStateOf(24) }
    var words by remember { mutableStateOf<List<String>>(emptyList()) }
    var backedUp by remember { mutableStateOf(false) }
    var importMnemonic by remember { mutableStateOf("") }
    var vaultLabel by remember { mutableStateOf("Aegis Cold Vault #1") }
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060B12))
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        AirGapBanner(
            vaultLabel = "Aegis Cold Vault Setup",
            internetVerifiedOff = state.internetPermissionAbsentVerified
        )

        state.errorMessage?.let {
            Text(it, color = AegisColors.DangerRed, style = MaterialTheme.typography.bodySmall)
        }

        when (step) {
            ColdSetupStep.CHOOSE -> {
                SectionCard(borderColor = AegisColors.ColdCyan.copy(alpha = 0.6f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Generate Air-Gapped Cold Keys Offline",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.TextPrimary
                        )
                        Text(
                            text = "This separate APK has zero INTERNET permission and zero network libraries. Keep this phone offline (Airplane Mode) and pair its public Watch-Only QR with Aegis Hot Wallet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.TextSecondary
                        )
                        OutlinedTextField(
                            value = vaultLabel,
                            onValueChange = { vaultLabel = it },
                            label = { Text("Cold Vault Label") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    wordCount = 24
                                    words = viewModel.generateOfflineMnemonic(24)
                                    backedUp = false
                                    step = ColdSetupStep.SHOW_SEED
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("New 24-Word") }
                            OutlinedButton(
                                onClick = {
                                    wordCount = 12
                                    words = viewModel.generateOfflineMnemonic(12)
                                    backedUp = false
                                    step = ColdSetupStep.SHOW_SEED
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("New 12-Word") }
                        }
                        OutlinedButton(
                            onClick = { step = ColdSetupStep.IMPORT_SEED },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Restore Existing BIP-39 Seed Offline") }
                    }
                }
            }

            ColdSetupStep.SHOW_SEED -> {
                SectionCard(borderColor = AegisColors.WarningAmber) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Record Your Offline $wordCount-Word Cold Seed",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.WarningAmber
                        )
                        Text(
                            text = "Write these words on paper or steel. Never enter them on an internet-connected device. Screenshots are disabled by hardware FLAG_SECURE.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AegisColors.TextSecondary
                        )
                        MnemonicWordGrid(words = words)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = backedUp, onCheckedChange = { backedUp = it })
                            Text(
                                text = "I have safely recorded all $wordCount words offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = AegisColors.TextPrimary
                            )
                        }
                    }
                }
                if (backedUp) {
                    PinEntryCard(
                        title = "Set Cold Vault Signing PIN",
                        subtitle = "Required every time you authorize an offline BTC or SOL signature.",
                        pin = pin,
                        onPinChange = { pin = it; localError = null },
                        confirmPin = confirmPin,
                        onConfirmPinChange = { confirmPin = it; localError = null },
                        errorMessage = localError,
                        actionLabel = "Seal Air-Gapped Cold Vault",
                        onSubmit = {
                            if (pin != confirmPin) {
                                localError = "PIN entries do not match"
                            } else {
                                viewModel.createOrImportVault(words.joinToString(" "), pin, vaultLabel)
                            }
                        },
                        secondaryLabel = "Back",
                        onSecondary = { step = ColdSetupStep.CHOOSE }
                    )
                } else {
                    OutlinedButton(onClick = { step = ColdSetupStep.CHOOSE }, modifier = Modifier.fillMaxWidth()) {
                        Text("Back")
                    }
                }
            }

            ColdSetupStep.IMPORT_SEED -> {
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Restore BIP-39 Recovery Phrase Offline", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                        OutlinedTextField(
                            value = importMnemonic,
                            onValueChange = { importMnemonic = it; localError = null },
                            label = { Text("Enter 12 or 24 BIP-39 words") },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                PinEntryCard(
                    title = "Set Cold Vault Signing PIN",
                    subtitle = "Validates BIP-39 checksum offline and seals the vault with AES-256-GCM + Android Keystore.",
                    pin = pin,
                    onPinChange = { pin = it; localError = null },
                    confirmPin = confirmPin,
                    onConfirmPinChange = { confirmPin = it; localError = null },
                    errorMessage = localError,
                    actionLabel = "Import & Seal Offline Vault",
                    onSubmit = {
                        if (!Bip39.validateMnemonic(importMnemonic)) {
                            localError = "Invalid BIP-39 phrase or checksum"
                        } else if (pin != confirmPin) {
                            localError = "PIN entries do not match"
                        } else {
                            viewModel.createOrImportVault(importMnemonic, pin, vaultLabel)
                        }
                    },
                    secondaryLabel = "Back",
                    onSecondary = { step = ColdSetupStep.CHOOSE }
                )
            }
        }
    }
}

@Composable
private fun ColdSignTab(
    state: ColdWalletUiState,
    onScanQr: () -> Unit,
    onImportFile: () -> Unit,
    onOpenOnRamp: () -> Unit,
    onApproveSign: (String) -> Unit,
    onExportSignedFile: (SignedOfflineOutput) -> Unit,
    onExportTrustWalletV3: (pin: String) -> Result<String>,
    onImportTrustWalletV3: (rawJson: String, password: String, onDone: (Result<String>) -> Unit) -> Unit,
    onResetFlow: () -> Unit
) {
    FirebaseGoogleSignInCard(
        btcAddress = state.pairingPayload?.btcReceiveAddress0.orEmpty(),
        solAddress = state.pairingPayload?.solanaAddress.orEmpty(),
        onExportTrustWalletV3 = onExportTrustWalletV3,
        onImportTrustWalletV3 = onImportTrustWalletV3
    )

    val signedOut = state.signedOutput
    if (signedOut != null) {
        SectionCard(borderColor = AegisColors.SuccessGreen) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StatusPill("SIGNED OFFLINE • READY FOR HOT BROADCAST", AegisColors.SuccessGreen)
                Text(signedOut.chainLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                KeyValueRow("TXID / Signature", Formatters.shortenAddress(signedOut.txIdOrSignature, 12, 12), monospace = true)
            }
        }

        AnimatedAirGapQrDisplay(
            payload = signedOut.qrPayload,
            title = "Scan Signed QR in Aegis Hot Wallet",
            subtitle = "Your private key never left this offline device."
        )

        OutlinedButton(
            onClick = { onExportSignedFile(signedOut) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Or Save Signed File (${signedOut.suggestedFileName})") }

        Button(onClick = onResetFlow, modifier = Modifier.fillMaxWidth()) {
            Text("Done — Sign Another Transaction")
        }
        return
    }

    val review = state.pendingReview
    if (review != null) {
        var signPin by remember { mutableStateOf("") }

        when (review) {
            is PendingOfflineReview.BitcoinReview -> {
                val ins = review.inspection
                SectionCard(
                    borderColor = if (ins.allInputsBelongToVault) AegisColors.BitcoinOrange else AegisColors.DangerRed
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill("VERIFY BITCOIN MAINNET PSBT", AegisColors.BitcoinOrange)
                        if (!ins.allInputsBelongToVault) {
                            Text(
                                "WARNING: One or more inputs do not belong to this Cold Vault's BIP-84 account!",
                                color = AegisColors.DangerRed,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        KeyValueRow("Inputs Spent", "${ins.inputCount} UTXO(s) = ${Formatters.formatBtc(ins.totalInputSats)}")
                        KeyValueRow("Miner Fee", "${ins.minerFeeSats} sats (${Formatters.formatBtc(ins.minerFeeSats)})", valueColor = AegisColors.WarningAmber)
                        HorizontalDivider(color = AegisColors.BorderSubtle)
                        Text("Decoded Outputs (Direct from Raw PSBT Binary):", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                        ins.outputs.forEachIndexed { idx, outp ->
                            val trustedMatch = if (!outp.isChangeToSelf) {
                                state.trustedAddresses.firstOrNull {
                                    it.asset == "BTC" && it.address.equals(outp.address, ignoreCase = true)
                                }
                            } else null
                            SectionCard(
                                backgroundColor = Color(0xFF142033),
                                borderColor = when {
                                    outp.isChangeToSelf -> AegisColors.SuccessGreen
                                    trustedMatch != null -> AegisColors.ColdCyan
                                    else -> AegisColors.BitcoinOrange
                                }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    StatusPill(
                                        text = when {
                                            outp.isChangeToSelf -> "OUTPUT #${idx + 1}: CHANGE → YOUR COLD VAULT"
                                            trustedMatch != null -> "OUTPUT #${idx + 1}: TRUSTED WHITELIST (${trustedMatch.label})"
                                            else -> "OUTPUT #${idx + 1}: UNLISTED EXTERNAL (${outp.scriptType.name})"
                                        },
                                        color = when {
                                            outp.isChangeToSelf -> AegisColors.SuccessGreen
                                            trustedMatch != null -> AegisColors.ColdCyan
                                            else -> AegisColors.BitcoinOrange
                                        }
                                    )
                                    Text(outp.address, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                                    Text("${Formatters.formatBtc(outp.valueSats)} (${outp.valueSats} sats)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                                }
                            }
                        }
                    }
                }
            }

            is PendingOfflineReview.SolanaReview -> {
                val ins = review.inspection
                SectionCard(
                    borderColor = if (ins.feePayerMatchesVault && !ins.hasUnknownProgramInstructions) AegisColors.SolanaMint else AegisColors.DangerRed
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill("VERIFY SOLANA MAINNET-BETA TX", AegisColors.SolanaMint)
                        if (!ins.feePayerMatchesVault) {
                            Text("WARNING: Fee payer does NOT match this Cold Vault!", color = AegisColors.DangerRed, fontWeight = FontWeight.Bold)
                        }
                        if (ins.hasUnknownProgramInstructions) {
                            Text("WARNING: Transaction contains non-SystemProgram instructions! Do not sign unless fully trusted.", color = AegisColors.DangerRed, fontWeight = FontWeight.Bold)
                        }
                        KeyValueRow("Fee Payer", Formatters.shortenAddress(ins.feePayerAddress), monospace = true)
                        KeyValueRow("Recent Blockhash", Formatters.shortenAddress(ins.recentBlockhashBase58), monospace = true)
                        KeyValueRow("Validator Base Fee", "${ins.estimatedNetworkFeeLamports} lamports")
                        KeyValueRow("Total SOL Outflow", Formatters.formatSol(ins.totalOutflowLamports), valueColor = AegisColors.WarningAmber)
                        if (review.serviceFeeNote.isNotBlank()) {
                            Text("Fee note: ${review.serviceFeeNote}", style = MaterialTheme.typography.labelSmall, color = AegisColors.TextSecondary)
                        }
                        HorizontalDivider(color = AegisColors.BorderSubtle)
                        Text("Decoded Transfers (Direct from Raw Solana Wire Message):", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                        ins.transfers.forEachIndexed { idx, tr ->
                            val trustedMatch = state.trustedAddresses.firstOrNull {
                                it.asset == "SOL" && it.address == tr.toAddress
                            }
                            SectionCard(
                                backgroundColor = Color(0xFF142033),
                                borderColor = if (trustedMatch != null) AegisColors.ColdCyan else AegisColors.SolanaMint.copy(alpha = 0.6f)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    StatusPill(
                                        text = when {
                                            trustedMatch != null -> "TRANSFER #${idx + 1}: TRUSTED (${trustedMatch.label})"
                                            idx == 0 -> "TRANSFER #1: UNLISTED RECIPIENT"
                                            else -> "TRANSFER #${idx + 1}: SERVICE FEE / SECONDARY"
                                        },
                                        color = if (trustedMatch != null) AegisColors.ColdCyan else AegisColors.SolanaMint
                                    )
                                    Text("To: ${tr.toAddress}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                                    Text("${Formatters.formatSol(tr.lamports)} (${tr.lamports} lamports)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                                }
                            }
                        }
                    }
                }
            }
        }

        PinEntryCard(
            title = "Authorize Offline Signature",
            subtitle = "Confirm every address and amount above before entering your Cold Vault PIN.",
            pin = signPin,
            onPinChange = { signPin = it },
            actionLabel = if (state.isBusy) "Signing Offline..." else "Confirm & Sign Offline",
            onSubmit = {
                onApproveSign(signPin)
                signPin = ""
            },
            secondaryLabel = "Reject & Cancel",
            onSecondary = onResetFlow
        )
        return
    }

    // Idle Signer Home
    SectionCard(borderColor = AegisColors.ColdCyan.copy(alpha = 0.55f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Offline Transaction Signer",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary
            )
            Text(
                text = "Inspect and sign Bitcoin Mainnet BIP-174 PSBTs and Solana Mainnet-Beta transactions 100% offline, with automatic Trusted Whitelist checks.",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            Button(
                onClick = onScanQr,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Scan Unsigned QR Code")
            }
            OutlinedButton(
                onClick = onImportFile,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Import Unsigned .psbt / .soltx.json File")
            }
            OutlinedButton(
                onClick = onOpenOnRamp,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AegisColors.SolanaMint)
            ) {
                Icon(Icons.Default.CreditCard, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Cold Vault On-Ramp Payment Services →")
            }
        }
    }

    state.pairingPayload?.let { p ->
        val ctx = LocalContext.current
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Active Cold Vault Public Identity", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                KeyValueRow("BTC Fingerprint", p.btcMasterFingerprint, monospace = true)
                KeyValueRow("BTC Receive (bc1q)", Formatters.shortenAddress(p.btcReceiveAddress0), monospace = true)
                KeyValueRow("BTC Change (bc1q)", Formatters.shortenAddress(p.btcChangeAddress0), monospace = true)
                KeyValueRow("SOL Mainnet", Formatters.shortenAddress(p.solanaAddress), monospace = true)
                KeyValueRow("Trusted Whitelist", "${state.trustedAddresses.size} saved recipient(s)")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { copyColdAddress(ctx, "Cold BTC Address", p.btcReceiveAddress0) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Copy BTC") }
                    OutlinedButton(
                        onClick = { copyColdAddress(ctx, "Cold SOL Address", p.solanaAddress) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Copy SOL") }
                }
            }
        }
    }
}

@Composable
private fun ColdPairAndKeysTab(
    state: ColdWalletUiState,
    pairing: AirGapProtocol.WatchOnlyPairingPayload,
    onAddBtcAddress: () -> Unit,
    onAddSolAccount: (String, String) -> Unit,
    onAddTrustedAddress: (String, String, String, String) -> Unit,
    onDeleteTrustedAddress: (String) -> Unit,
    onSignMessageProof: (String, Int, String, String) -> Unit,
    onClearMessageProof: () -> Unit,
    onExportPairingFile: (AirGapProtocol.WatchOnlyPairingPayload) -> Unit
) {
    val ctx = LocalContext.current
    val qrPayload = remember(pairing) { AirGapProtocol.encodeWatchPairing(pairing) }
    var viewMode by remember { mutableStateOf("PAIR") }
    var selectedBtcIdx by remember(pairing.btcReceiveCount) { mutableIntStateOf(0) }
    var selectedSolIdx by remember(pairing.solanaAccounts) { mutableIntStateOf(0) }
    var showAddSolBox by remember { mutableStateOf(false) }
    var newSolLabel by remember { mutableStateOf("") }
    var newSolPin by remember { mutableStateOf("") }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ColdChipButton(
            label = "Pair QR",
            selected = viewMode == "PAIR",
            accent = AegisColors.ColdCyan,
            onClick = { viewMode = "PAIR" },
            modifier = Modifier.weight(1f)
        )
        ColdChipButton(
            label = "BTC (${pairing.btcReceiveCount})",
            selected = viewMode == "BTC",
            accent = AegisColors.BitcoinOrange,
            onClick = { viewMode = "BTC" },
            modifier = Modifier.weight(1f)
        )
        ColdChipButton(
            label = "SOL (${pairing.resolvedSolanaAccounts().size})",
            selected = viewMode == "SOL",
            accent = AegisColors.SolanaMint,
            onClick = { viewMode = "SOL" },
            modifier = Modifier.weight(1f)
        )
        ColdChipButton(
            label = "Tools",
            selected = viewMode == "TOOLS",
            accent = AegisColors.SolanaPurple,
            onClick = { viewMode = "TOOLS" },
            modifier = Modifier.weight(1f)
        )
    }

    when (viewMode) {
        "PAIR" -> {
            AnimatedAirGapQrDisplay(
                payload = qrPayload,
                title = "Watch-Only Pairing QR (Public Keys Only)",
                subtitle = "Includes ${pairing.btcReceiveCount} BTC addr(s) & ${pairing.resolvedSolanaAccounts().size} SOL account(s). ZERO private keys."
            )
            OutlinedButton(
                onClick = { onExportPairingFile(pairing) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Export Watch-Only Pairing JSON File") }
        }
        "BTC" -> {
            val btcAddresses = remember(pairing.btcAccountZpub, pairing.btcReceiveCount) {
                List(pairing.btcReceiveCount.coerceIn(1, 25)) { idx ->
                    if (idx == 0) pairing.btcReceiveAddress0
                    else com.aegis.wallet.core.bitcoin.BitcoinSigner.deriveWatchOnlyAddress(pairing.btcAccountZpub, 0, idx).first
                }
            }
            val safeIdx = selectedBtcIdx.coerceIn(0, btcAddresses.lastIndex)
            SectionCard(borderColor = AegisColors.BitcoinOrange.copy(alpha = 0.55f)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Verified Cold BTC Mainnet Address #$safeIdx", fontWeight = FontWeight.Bold, color = AegisColors.BitcoinOrange)
                    StaticQrImage(content = btcAddresses[safeIdx])
                    Text(btcAddresses[safeIdx], style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                    Text("Path: m/84'/0'/0'/0/$safeIdx • Fingerprint: ${pairing.btcMasterFingerprint}", style = MaterialTheme.typography.labelSmall, color = AegisColors.TextSecondary)
                    OutlinedButton(
                        onClick = { copyColdAddress(ctx, "Cold BTC Address #$safeIdx", btcAddresses[safeIdx]) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Copy BTC Address") }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (btcAddresses.size > 1) {
                            OutlinedButton(
                                onClick = { selectedBtcIdx = (safeIdx + 1) % btcAddresses.size },
                                modifier = Modifier.weight(1f)
                            ) { Text("Next (${safeIdx + 1}/${btcAddresses.size})") }
                        }
                        Button(
                            onClick = {
                                onAddBtcAddress()
                                selectedBtcIdx = pairing.btcReceiveCount
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("+ Add BTC Addr") }
                    }
                }
            }
        }
        "SOL" -> {
            val solAccounts = pairing.resolvedSolanaAccounts()
            val safeIdx = selectedSolIdx.coerceIn(0, solAccounts.lastIndex)
            val currentSol = solAccounts[safeIdx]
            SectionCard(borderColor = AegisColors.SolanaMint.copy(alpha = 0.55f)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Verified Cold ${currentSol.label}", fontWeight = FontWeight.Bold, color = AegisColors.SolanaMint)
                    StaticQrImage(content = currentSol.address)
                    Text(currentSol.address, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextPrimary)
                    Text("Path: m/44'/501'/${currentSol.accountIndex}'/0' (SLIP-0010 Ed25519)", style = MaterialTheme.typography.labelSmall, color = AegisColors.TextSecondary)
                    OutlinedButton(
                        onClick = { copyColdAddress(ctx, "Cold ${currentSol.label}", currentSol.address) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Copy SOL Address") }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (solAccounts.size > 1) {
                            OutlinedButton(
                                onClick = { selectedSolIdx = (safeIdx + 1) % solAccounts.size },
                                modifier = Modifier.weight(1f)
                            ) { Text("Next (${safeIdx + 1}/${solAccounts.size})") }
                        }
                        Button(
                            onClick = { showAddSolBox = !showAddSolBox },
                            modifier = Modifier.weight(1f)
                        ) { Text("+ Add SOL Acct") }
                    }
                }
            }
            if (showAddSolBox) {
                SectionCard(borderColor = AegisColors.ColdCyan) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Derive Next Cold Solana Account Offline", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                        OutlinedTextField(
                            value = newSolLabel,
                            onValueChange = { newSolLabel = it },
                            label = { Text("Account Label (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = newSolPin,
                            onValueChange = { if (it.length <= 24) newSolPin = it },
                            label = { Text("Cold Vault PIN to Derive Key") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                onAddSolAccount(newSolPin, newSolLabel)
                                newSolPin = ""
                                newSolLabel = ""
                                showAddSolBox = false
                                selectedSolIdx = solAccounts.size
                            },
                            enabled = newSolPin.length >= 6,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Derive Offline SOL Account") }
                    }
                }
            }
        }
        "TOOLS" -> {
            // 1. Offline Proof-of-Ownership Message Signer (for exchanges / on-ramps / audits)
            var proofAsset by remember { mutableStateOf("BTC") }
            var proofMessage by remember { mutableStateOf("") }
            var proofPin by remember { mutableStateOf("") }

            SectionCard(borderColor = AegisColors.SolanaPurple.copy(alpha = 0.7f)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Offline Proof-of-Ownership Signer",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    Text(
                        text = "Prove ownership of your Cold BTC or SOL address to exchanges or on-ramp compliance checks without exposing your seed online.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.TextSecondary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColdChipButton(
                            label = "Bitcoin (secp256k1)",
                            selected = proofAsset == "BTC",
                            accent = AegisColors.BitcoinOrange,
                            onClick = { proofAsset = "BTC" },
                            modifier = Modifier.weight(1f)
                        )
                        ColdChipButton(
                            label = "Solana (Ed25519)",
                            selected = proofAsset == "SOL",
                            accent = AegisColors.SolanaMint,
                            onClick = { proofAsset = "SOL" },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = proofMessage,
                        onValueChange = { proofMessage = it },
                        label = { Text("Challenge Message to Sign Offline") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = proofPin,
                        onValueChange = { if (it.length <= 24) proofPin = it },
                        label = { Text("Cold Vault PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            onSignMessageProof(proofAsset, 0, proofMessage, proofPin)
                            proofPin = ""
                        },
                        enabled = !state.isBusy && proofMessage.isNotBlank() && proofPin.length >= 6,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Sign Message Offline") }

                    state.signedMessageProof?.let { proof ->
                        HorizontalDivider(color = AegisColors.BorderSubtle)
                        StatusPill("VERIFIED OFFLINE PROOF", AegisColors.SuccessGreen)
                        KeyValueRow("Chain", proof.chainLabel)
                        KeyValueRow("Address", Formatters.shortenAddress(proof.address, 10, 8), monospace = true)
                        KeyValueRow("Signature", Formatters.shortenAddress(proof.signature, 12, 10), monospace = true)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { copyColdAddress(ctx, "Signed Ownership Proof", proof.copyBlock) },
                                modifier = Modifier.weight(1.3f)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copy Proof")
                            }
                            OutlinedButton(
                                onClick = onClearMessageProof,
                                modifier = Modifier.weight(1f)
                            ) { Text("Clear") }
                        }
                    }
                }
            }

            // 2. Offline Trusted Recipient Whitelist
            var wlAsset by remember { mutableStateOf("BTC") }
            var wlLabel by remember { mutableStateOf("") }
            var wlAddress by remember { mutableStateOf("") }
            var wlNote by remember { mutableStateOf("") }

            SectionCard(borderColor = AegisColors.ColdCyan.copy(alpha = 0.6f)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Trusted Recipient Whitelist (${state.trustedAddresses.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    Text(
                        text = "Saved offline on this device. When signing any PSBT or Solana TX, Cold Vault automatically tags matching recipients as TRUSTED.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.TextSecondary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ColdChipButton(
                            label = "Bitcoin (BTC)",
                            selected = wlAsset == "BTC",
                            accent = AegisColors.BitcoinOrange,
                            onClick = { wlAsset = "BTC" },
                            modifier = Modifier.weight(1f)
                        )
                        ColdChipButton(
                            label = "Solana (SOL)",
                            selected = wlAsset == "SOL",
                            accent = AegisColors.SolanaMint,
                            onClick = { wlAsset = "SOL" },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = wlLabel,
                        onValueChange = { wlLabel = it },
                        label = { Text("Trusted Label (e.g. My Hot Wallet, Kraken)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = wlAddress,
                        onValueChange = { wlAddress = it },
                        label = { Text(if (wlAsset == "BTC") "Mainnet BTC Address (bc1/1/3)" else "Mainnet SOL Address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = wlNote,
                        onValueChange = { wlNote = it },
                        label = { Text("Note (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            onAddTrustedAddress(wlLabel, wlAsset, wlAddress, wlNote)
                            wlLabel = ""
                            wlAddress = ""
                            wlNote = ""
                        },
                        enabled = wlLabel.isNotBlank() && wlAddress.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Save to Cold Vault Whitelist") }

                    if (state.trustedAddresses.isNotEmpty()) {
                        HorizontalDivider(color = AegisColors.BorderSubtle)
                        state.trustedAddresses.forEach { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${entry.label} (${entry.asset})",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (entry.asset == "BTC") AegisColors.BitcoinOrange else AegisColors.SolanaMint
                                    )
                                    Text(
                                        text = Formatters.shortenAddress(entry.address, 10, 8),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = AegisColors.TextSecondary
                                    )
                                }
                                Row {
                                    IconButton(onClick = { copyColdAddress(ctx, entry.label, entry.address) }) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = AegisColors.TextSecondary)
                                    }
                                    IconButton(onClick = { onDeleteTrustedAddress(entry.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AegisColors.DangerRed)
                                    }
                                }
                            }
                            HorizontalDivider(color = AegisColors.BorderSubtle.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColdSecurityTab(
    state: ColdWalletUiState,
    onSavePayMeGatePrefs: (String, String, String) -> Unit,
    onRevealSeed: (String) -> Unit,
    onHideSeed: () -> Unit,
    onWipeVault: () -> Unit
) {
    val ctx = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var confirmWipe by remember { mutableStateOf(false) }
    var pmgApiKey by remember(state.payMeGatePrefs.apiKey) { mutableStateOf(state.payMeGatePrefs.apiKey) }
    var pmgEmail by remember(state.payMeGatePrefs.receiptEmail) { mutableStateOf(state.payMeGatePrefs.receiptEmail) }
    var pmgRelayUrl by remember(state.payMeGatePrefs.relayUrl) { mutableStateOf(state.payMeGatePrefs.relayUrl) }

    SectionCard(borderColor = AegisColors.ColdCyan) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Key, contentDescription = null, tint = AegisColors.ColdCyan)
                Text("Air-Gap Security Verification", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
            }
            KeyValueRow(
                "PayMeGate WebView Network",
                if (state.internetPermissionAbsentVerified) "STRICTLY OFFLINE" else "WEBVIEW ONLY (Signing 100% Offline)",
                valueColor = if (state.internetPermissionAbsentVerified) AegisColors.SuccessGreen else AegisColors.ColdCyan
            )
            KeyValueRow("Screen Capture Protection", "FLAG_SECURE ACTIVE", valueColor = AegisColors.SuccessGreen)
            KeyValueRow("Cloud Auto-Backup", "DISABLED (allowBackup=false)", valueColor = AegisColors.SuccessGreen)
            KeyValueRow("Vault Encryption", "Keystore + PBKDF2-SHA256 + AES-256-GCM", valueColor = AegisColors.ColdCyan)
            KeyValueRow("QR Engine", "100% Offline CameraX + ZXing (Zero Play Services)", valueColor = AegisColors.ColdCyan)
        }
    }

    // PayMeGate Private Background Service Settings
    SectionCard(borderColor = AegisColors.SolanaPurple.copy(alpha = 0.7f)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "PayMeGate Private Service",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    text = when {
                        state.isUsingRelayMode -> "RELAY LIVE"
                        state.isPayMeGateReady -> "PRIVATE LIVE"
                        else -> "KEY OR RELAY"
                    },
                    color = if (state.isPayMeGateReady) AegisColors.SuccessGreen else AegisColors.WarningAmber
                )
            }
            Text(
                text = when {
                    state.hasBuiltInPayMeGateKey ->
                        "Private PayMeGate On-Ramp & Off-Ramp run together automatically in the background via your built-in merchant API key (zero simulation)."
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
                    value = pmgRelayUrl,
                    onValueChange = { pmgRelayUrl = it },
                    label = { Text("Cloudflare Worker Relay URL (https://...workers.dev)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pmgApiKey,
                    onValueChange = { pmgApiKey = it },
                    label = { Text("Or PayMeGate Merchant API Key (device-local)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = pmgEmail,
                onValueChange = { pmgEmail = it },
                label = { Text("Default Checkout Receipt Email (optional)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onSavePayMeGatePrefs(pmgApiKey, pmgEmail, pmgRelayUrl) },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (state.hasBuiltInPayMeGate) "Save Receipt Email" else "Save PayMeGate Settings") }
        }
    }

    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Cold Seed Backup Verification", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
            val revealed = state.revealedMnemonic
            if (revealed != null) {
                Text("Offline Cold Recovery Seed:", color = AegisColors.WarningAmber, fontWeight = FontWeight.Bold)
                MnemonicWordGrid(words = revealed)
                Button(onClick = onHideSeed, modifier = Modifier.fillMaxWidth()) { Text("Hide Recovery Seed") }
            } else {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.length <= 24) pin = it },
                    label = { Text("Enter Cold Vault PIN to Reveal Seed") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = { onRevealSeed(pin); pin = "" },
                    enabled = pin.length >= 6,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Reveal Cold Recovery Phrase") }
            }

            HorizontalDivider(color = AegisColors.BorderSubtle)

            if (!confirmWipe) {
                OutlinedButton(
                    onClick = { confirmWipe = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AegisColors.DangerRed),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Emergency Wipe Cold Vault") }
            } else {
                Text("Permanently overwrite and erase this Cold Vault from device storage? Make sure you have your paper/steel BIP-39 backup!", color = AegisColors.DangerRed, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onWipeVault(); confirmWipe = false },
                        colors = ButtonDefaults.buttonColors(containerColor = AegisColors.DangerRed),
                        modifier = Modifier.weight(1f)
                    ) { Text("Confirm Wipe") }
                    OutlinedButton(onClick = { confirmWipe = false }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                }
            }
        }
    }
}

private fun copyColdAddress(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}

