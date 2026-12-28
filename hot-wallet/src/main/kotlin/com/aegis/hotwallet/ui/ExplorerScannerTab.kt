package com.aegis.hotwallet.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import com.aegis.wallet.ui.R as UiSharedR
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aegis.wallet.ui.components.Formatters
import com.aegis.wallet.ui.components.KeyValueRow
import com.aegis.wallet.ui.components.SectionCard
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors

@Composable
fun ExplorerScannerTab(
    state: HotWalletUiState,
    onQueryChange: (String) -> Unit,
    onScanAddress: (String) -> Unit,
    onScanCameraQr: () -> Unit,
    onSendToAddress: (CryptoAsset, String) -> Unit,
    onSaveToAddressBook: (CryptoAsset, String) -> Unit,
    onCopy: (String, String) -> Unit
) {
    val context = LocalContext.current
    val btcPrice = state.prices?.btcUsd ?: 0.0
    val solPrice = state.prices?.solUsd ?: 0.0

    SectionCard(borderColor = AegisColors.ColdCyan.copy(alpha = 0.55f)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = UiSharedR.drawable.ic_provider_blockchain),
                    contentDescription = "Blockchain.com Explorer",
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Blockchain.com Explorer (BTC & SOL)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.TextPrimary
                    )
                    Text(
                        text = "Check any real Bitcoin or Solana address, live balance, UTXOs, SPL tokens, and transactions via Blockchain.com Explorer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.TextSecondary
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = state.scannerQuery,
                    onValueChange = onQueryChange,
                    label = { Text("Paste BTC (bc1/1/3) or SOL address") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onScanCameraQr) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan QR to Inspect", tint = AegisColors.SolanaMint)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onScanAddress(state.scannerQuery) },
                    enabled = !state.isScanningChain && state.scannerQuery.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    if (state.isScanningChain) {
                        CircularProgressIndicator(modifier = Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Scanning...")
                    } else {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan Live Mainnet")
                    }
                }
            }

            // 1-Tap Check My Own Wallet Addresses
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val myBtc = state.activeBtcReceiveAddress
                val mySol = state.activeSolAddress.orEmpty()
                if (myBtc.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onScanAddress(myBtc) },
                        enabled = !state.isScanningChain,
                        modifier = Modifier.weight(1f)
                    ) { Text("Check My BTC") }
                }
                if (mySol.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onScanAddress(mySol) },
                        enabled = !state.isScanningChain,
                        modifier = Modifier.weight(1f)
                    ) { Text("Check My SOL") }
                }
            }
        }
    }

    // ---- Live Bitcoin Mempool Scan Result ----
    state.btcMempoolScan?.let { btc ->
        val totalSats = btc.confirmedSats + btc.unconfirmedMempoolSats
        val usdVal = (totalSats / 1e8) * btcPrice

        SectionCard(borderColor = AegisColors.BitcoinOrange) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill("BLOCKCHAIN.COM BTC EXPLORER", AegisColors.BitcoinOrange)
                    btc.tipBlockHeight?.let { h ->
                        StatusPill("BLOCK #$h", AegisColors.SuccessGreen)
                    }
                }

                Text(
                    text = Formatters.formatBtc(totalSats),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    color = AegisColors.TextPrimary
                )
                if (btcPrice > 0.0) {
                    Text(
                        text = "${Formatters.formatUsd(usdVal)} USD • $totalSats sats",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.BitcoinOrange
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = btc.address,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = AegisColors.TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onCopy("BTC Address", btc.address) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy BTC Address", tint = AegisColors.TextPrimary)
                    }
                }

                HorizontalDivider(color = AegisColors.BorderSubtle)
                KeyValueRow("Address Script Type", btc.scriptTypeName)
                KeyValueRow("Confirmed Balance", "${Formatters.formatBtc(btc.confirmedSats)} (${btc.confirmedSats} sats)")
                KeyValueRow(
                    "Unconfirmed Mempool",
                    "${if (btc.unconfirmedMempoolSats >= 0) "+" else ""}${btc.unconfirmedMempoolSats} sats (${btc.mempoolTxCount} tx)",
                    valueColor = if (btc.unconfirmedMempoolSats != 0L) AegisColors.WarningAmber else AegisColors.TextSecondary
                )
                KeyValueRow("Total Received", Formatters.formatBtc(btc.totalReceivedSats))
                KeyValueRow("Total Sent", Formatters.formatBtc(btc.totalSentSats))
                KeyValueRow("Confirmed TX Count", "${btc.confirmedTxCount}")
                KeyValueRow("Spendable UTXOs", "${btc.utxos.size}")
                KeyValueRow(
                    "Live Mempool Fees",
                    "Min ${btc.recommendedFees.minimumFee} • Eco ${btc.recommendedFees.economyFee} • Fast ${btc.recommendedFees.fastestFee} sat/vB"
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { onSendToAddress(CryptoAsset.BTC, btc.address) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Send BTC") }
                    OutlinedButton(
                        onClick = { onSaveToAddressBook(CryptoAsset.BTC, btc.address) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Save") }
                    OutlinedButton(
                        onClick = { openExternalUrl(context, "https://www.blockchain.com/explorer/addresses/btc/${btc.address}") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    }
                }
            }
        }

        if (btc.utxos.isNotEmpty()) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Live Unspent Outputs (UTXOs: ${btc.utxos.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                    btc.utxos.take(10).forEach { u ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onCopy("UTXO TXID", u.txid) }
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${Formatters.shortenAddress(u.txid, 8, 6)}:${u.vout} (${if (u.confirmed) "Conf" else "Mempool"})",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = AegisColors.TextSecondary
                            )
                            Text(
                                text = "${u.valueSats} sats",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = AegisColors.BitcoinOrange,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        HorizontalDivider(color = AegisColors.BorderSubtle.copy(alpha = 0.4f))
                    }
                }
            }
        }

        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Recent Mempool / On-Chain Transactions (${btc.recentTxs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                if (btc.recentTxs.isEmpty()) {
                    Text("No transactions recorded yet for this Bitcoin address.", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
                } else {
                    btc.recentTxs.take(12).forEach { tx ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { openExternalUrl(context, "https://www.blockchain.com/explorer/transactions/btc/${tx.txid}") }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${if (tx.netSats >= 0) "IN" else "OUT"} • ${if (tx.confirmed) "Block #${tx.blockHeight ?: "?"}" else "UNCONFIRMED MEMPOOL"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (!tx.confirmed) AegisColors.WarningAmber else if (tx.netSats >= 0) AegisColors.SuccessGreen else AegisColors.BitcoinOrange
                                )
                                Text(
                                    text = Formatters.shortenAddress(tx.txid, 10, 10),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = AegisColors.TextMuted
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "${if (tx.netSats >= 0) "+" else ""}${Formatters.formatBtc(tx.netSats)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = AegisColors.TextPrimary
                                )
                                Text(
                                    text = "Fee ${tx.feeSats} sats",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AegisColors.TextMuted
                                )
                            }
                        }
                        HorizontalDivider(color = AegisColors.BorderSubtle.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }

    // ---- Live Solana Mainnet-Beta Scan Result ----
    state.solanaScan?.let { sol ->
        val usdVal = (sol.lamports / 1e9) * solPrice
        SectionCard(borderColor = AegisColors.SolanaMint) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill("SOLANA MAINNET-BETA", AegisColors.SolanaMint)
                    StatusPill("SLOT ${sol.slot}", AegisColors.ColdCyan)
                }

                Text(
                    text = Formatters.formatSol(sol.lamports),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    color = AegisColors.TextPrimary
                )
                if (solPrice > 0.0) {
                    Text(
                        text = "${Formatters.formatUsd(usdVal)} USD • ${sol.lamports} lamports",
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.SolanaMint
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = sol.address,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = AegisColors.TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onCopy("SOL Address", sol.address) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy SOL Address", tint = AegisColors.TextPrimary)
                    }
                }

                HorizontalDivider(color = AegisColors.BorderSubtle)
                KeyValueRow("On-Chain Account", if (sol.accountExistsOnChain) "Active" else "Unfunded (0 SOL)")
                KeyValueRow("Owner Program", Formatters.shortenAddress(sol.ownerProgram, 8, 6), monospace = true)
                KeyValueRow("Data Size / Executable", "${sol.dataSpaceBytes} bytes • ${if (sol.executable) "Program" else "Wallet"}")
                KeyValueRow("SPL Token Accounts", "${sol.splTokens.size} non-zero")

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { onSendToAddress(CryptoAsset.SOL, sol.address) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Send SOL") }
                    OutlinedButton(
                        onClick = { onSaveToAddressBook(CryptoAsset.SOL, sol.address) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Save") }
                    OutlinedButton(
                        onClick = { openExternalUrl(context, "https://www.blockchain.com/explorer/addresses/sol/${sol.address}") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    }
                }
            }
        }

        if (sol.splTokens.isNotEmpty()) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Live SPL Token Balances (${sol.splTokens.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.SolanaMint)
                    sol.splTokens.forEach { tok ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onCopy("SPL Mint", tok.mint) }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tok.symbol, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                                Text("Mint: ${Formatters.shortenAddress(tok.mint, 8, 8)}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = AegisColors.TextMuted)
                            }
                            Text(
                                text = tok.uiAmountString,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = AegisColors.SolanaMint
                            )
                        }
                        HorizontalDivider(color = AegisColors.BorderSubtle.copy(alpha = 0.4f))
                    }
                }
            }
        }

        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Recent Solana Mainnet Signatures (${sol.recentSignatures.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AegisColors.TextPrimary)
                if (sol.recentSignatures.isEmpty()) {
                    Text("No on-chain Solana signatures found yet for this address.", style = MaterialTheme.typography.bodySmall, color = AegisColors.TextSecondary)
                } else {
                    sol.recentSignatures.take(12).forEach { sig ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { openExternalUrl(context, "https://www.blockchain.com/explorer/transactions/sol/${sig.signature}") }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${if (sig.succeeded) "OK" else "ERR"} • ${sig.confirmationStatus} • slot ${sig.slot}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (sig.succeeded) AegisColors.SuccessGreen else AegisColors.DangerRed
                                )
                                Text(
                                    text = Formatters.shortenAddress(sig.signature, 12, 10),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = AegisColors.TextMuted
                                )
                            }
                            IconButton(onClick = { onCopy("Solana Signature", sig.signature) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy Sig", tint = AegisColors.TextMuted)
                            }
                        }
                        HorizontalDivider(color = AegisColors.BorderSubtle.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }
}

fun openExternalUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "Unable to open browser: ${it.message}", Toast.LENGTH_LONG).show()
    }
}
