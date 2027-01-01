package com.aegis.wallet.ui.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors
import kotlinx.coroutines.launch
import java.util.Locale

private data class ChatBubble(
    val isUser: Boolean,
    val text: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeminiNeonChatDialog(
    btcAddress: String,
    solAddress: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var apiKey by remember(context) { mutableStateOf(GeminiNeonBlockchainAssistant.loadApiKey(context)) }
    var showApiKeyField by remember { mutableStateOf(apiKey.isBlank()) }
    var report by remember { mutableStateOf<GeminiNeonBlockchainAssistant.BlockchainAccountReport?>(null) }
    var isLoadingBlockchain by remember { mutableStateOf(false) }
    var isSending by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    var lastInteractionId by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var messages by remember {
        mutableStateOf(
            listOf(
                ChatBubble(
                    isUser = false,
                    text = "Hi! I'm your Aegis AI Assistant powered by Gemini 4 Neon with live Blockchain.com incoming & sent transaction detection. Ask me anything about sending, receiving, or checking your wallet activity."
                )
            )
        )
    }

    fun refreshBlockchainCom() {
        if (btcAddress.isBlank()) return
        isLoadingBlockchain = true
        scope.launch {
            report = GeminiNeonBlockchainAssistant.fetchBlockchainComReport(btcAddress)
            isLoadingBlockchain = false
        }
    }

    fun sendUserPrompt(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty() || isSending) return
        if (apiKey.isBlank()) {
            showApiKeyField = true
            errorText = "Enter your Gemini API key above to chat with Gemini 4 Neon."
            return
        }
        errorText = null
        GeminiNeonBlockchainAssistant.saveApiKey(context, apiKey)
        messages = messages + ChatBubble(isUser = true, text = clean)
        inputText = ""
        isSending = true
        scope.launch {
            val res = GeminiNeonBlockchainAssistant.sendMessage(
                apiKey = apiKey,
                userMessage = clean,
                btcAddress = btcAddress,
                solAddress = solAddress,
                blockchainReport = report,
                previousInteractionId = lastInteractionId
            )
            isSending = false
            res.onSuccess { reply ->
                if (reply.interactionId.isNotBlank()) {
                    lastInteractionId = reply.interactionId
                }
                messages = messages + ChatBubble(isUser = false, text = reply.text)
            }.onFailure { err ->
                errorText = err.message ?: "Gemini 4 Neon request failed."
            }
        }
    }

    LaunchedEffect(btcAddress) {
        refreshBlockchainCom()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 18.dp)
                .heightIn(max = 740.dp),
            shape = RoundedCornerShape(20.dp),
            color = AegisColors.SurfaceDark,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Gemini 4 Neon",
                            tint = AegisColors.SolanaMint,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Aegis AI Help • Gemini 4 Neon",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = AegisColors.TextPrimary
                            )
                            Text(
                                text = "Blockchain.com Live Income & Send Detector",
                                style = MaterialTheme.typography.bodySmall,
                                color = AegisColors.TextSecondary
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = AegisColors.TextSecondary)
                    }
                }

                // Status Pills + Key Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPill("GEMINI 4 NEON", AegisColors.SolanaPurple)
                        StatusPill(
                            text = if (report?.liveConnected == true) "BLOCKCHAIN.COM LIVE" else "BLOCKCHAIN.COM",
                            color = if (report?.liveConnected == true) AegisColors.SuccessGreen else AegisColors.BitcoinOrange
                        )
                    }
                    OutlinedButton(onClick = { showApiKeyField = !showApiKeyField }) {
                        Text(if (showApiKeyField) "Hide Key" else "API Key", style = MaterialTheme.typography.labelSmall)
                    }
                }

                // Optional Gemini API Key Input
                if (showApiKeyField) {
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("Gemini API Key (for gemini-4-neon)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            GeminiNeonBlockchainAssistant.saveApiKey(context, apiKey)
                            showApiKeyField = false
                            errorText = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save Gemini API Key", style = MaterialTheme.typography.labelSmall)
                    }
                }

                // Live Blockchain.com Income & Send Detection Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AegisColors.CardDark)
                        .border(1.dp, AegisColors.BitcoinOrange.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Blockchain.com Income & Send Detection",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.BitcoinOrange
                        )
                        IconButton(
                            onClick = { refreshBlockchainCom() },
                            enabled = !isLoadingBlockchain,
                            modifier = Modifier.size(28.dp)
                        ) {
                            if (isLoadingBlockchain) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh Blockchain.com", tint = AegisColors.SolanaMint)
                            }
                        }
                    }
                    val r = report
                    if (r != null && r.liveConnected) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "Income: +%.8f BTC • Sent: -%.8f BTC • Bal: %.8f BTC (%d txs)",
                                r.totalReceivedBtc,
                                r.totalSentBtc,
                                r.finalBalanceBtc,
                                r.txCount
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = AegisColors.TextPrimary
                        )
                        if (r.recentTxs.isNotEmpty()) {
                            r.recentTxs.take(3).forEach { tx ->
                                val sign = if (tx.direction == "INCOMING") "+" else "-"
                                val col = if (tx.direction == "INCOMING") AegisColors.SuccessGreen else AegisColors.WarningAmber
                                Text(
                                    text = "${tx.direction}: $sign${String.format(Locale.US, "%.8f", tx.amountBtc)} BTC (${if (tx.confirmed) "Confirmed" else "Pending"})",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = col
                                )
                            }
                        } else {
                            Text(
                                text = "No incoming or sent transactions detected yet on Blockchain.com.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AegisColors.TextSecondary
                            )
                        }
                    } else {
                        Text(
                            text = r?.errorMessage ?: "Tap refresh to query live Blockchain.com incoming & sent BTC transactions.",
                            style = MaterialTheme.typography.labelSmall,
                            color = AegisColors.TextSecondary
                        )
                    }
                }

                // Quick Help Chips
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "How do I receive BTC/SOL?",
                        "How do I send crypto?",
                        "Check my Blockchain.com income & sends"
                    ).forEach { q ->
                        OutlinedButton(
                            onClick = { sendUserPrompt(q) },
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(q, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                // Chat History
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 140.dp, max = 260.dp)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    messages.forEach { msg ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (msg.isUser) AegisColors.SolanaPurple.copy(alpha = 0.22f)
                                    else AegisColors.CardElevated
                                )
                                .padding(10.dp)
                        ) {
                            Text(
                                text = if (msg.isUser) "You" else "Gemini 4 Neon",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (msg.isUser) AegisColors.SolanaMint else AegisColors.BitcoinOrange
                            )
                            Text(
                                text = msg.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = AegisColors.TextPrimary
                            )
                        }
                    }
                }

                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.DangerRed
                    )
                }

                // Input Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = { Text("Ask Gemini 4 Neon about Send, Receive, Blockchain.com...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { sendUserPrompt(inputText) },
                        enabled = !isSending && inputText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AegisColors.SolanaMint,
                            contentColor = Color(0xFF041A13)
                        )
                    ) {
                        if (isSending) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Send, contentDescription = "Send")
                        }
                    }
                }
            }
        }
    }
}
