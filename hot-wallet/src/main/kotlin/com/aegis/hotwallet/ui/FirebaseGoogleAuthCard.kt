package com.aegis.hotwallet.ui

import android.app.Activity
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen Google Sign-In Gate that blocks wallet access until the user signs in
 * with their Google Account via Firebase Authentication (aegis-10f22).
 */
@Composable
fun HotGoogleSignInGate(
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val auth = remember { runCatching { FirebaseAuth.getInstance() }.getOrNull() }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(auth?.currentUser) }
    var isBusy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(auth) {
        if (auth == null) return@DisposableEffect onDispose {}
        val listener = FirebaseAuth.AuthStateListener { fa ->
            currentUser = fa.currentUser
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    if (currentUser != null) {
        content()
        return
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(AegisColors.ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        color = AegisColors.ObsidianBg
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(AegisColors.CardDark)
                    .border(1.dp, AegisColors.SolanaMint.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatusPill(text = "FIREBASE AUTH • LIVE", color = AegisColors.SolanaMint)
                Text(
                    text = "Sign In to Aegis Hot Wallet",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Sign in with your Google Account to unlock your wallet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AegisColors.TextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = {
                        if (auth == null || activity == null) {
                            errorMessage = "Firebase Auth unavailable on this device."
                            return@Button
                        }
                        isBusy = true
                        errorMessage = null
                        val provider = OAuthProvider.newBuilder("google.com").build()
                        auth.startActivityForSignInWithProvider(activity, provider)
                            .addOnSuccessListener { res ->
                                currentUser = res.user ?: auth.currentUser
                                isBusy = false
                            }
                            .addOnFailureListener { e ->
                                isBusy = false
                                errorMessage = e.localizedMessage ?: "Google Sign-In failed."
                            }
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.SolanaMint,
                        contentColor = Color(0xFF042214)
                    )
                ) {
                    Text(
                        text = if (isBusy) "Signing In..." else "Sign in with Google",
                        fontWeight = FontWeight.Bold
                    )
                }
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFF6B6B),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
fun FirebaseGoogleSignInCard(
    btcAddress: String = "",
    solAddress: String = "",
    onExportTrustWalletV3: (pin: String) -> Result<String> = { Result.failure(IllegalStateException("Wallet export unavailable")) },
    onImportTrustWalletV3: (rawJson: String, password: String, onDone: (Result<String>) -> Unit) -> Unit = { _, _, cb ->
        cb(Result.failure(IllegalStateException("Wallet import unavailable")))
    },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val auth = remember { runCatching { FirebaseAuth.getInstance() }.getOrNull() }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(auth?.currentUser) }
    var walletPin by remember { mutableStateOf("") }
    var walletPassword by remember { mutableStateOf("") }
    var activeSection by remember { mutableStateOf(0) } // 0=Create & Lock, 1=Unlock File
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun combinedSecret(): String = when {
        walletPin.isNotBlank() && walletPassword.isNotBlank() -> "${walletPin.trim()}:${walletPassword.trim()}"
        walletPassword.isNotBlank() -> walletPassword.trim()
        else -> walletPin.trim()
    }

    val exportLocalWalletLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            val secret = combinedSecret()
            if (secret.isBlank()) {
                statusMessage = "Enter your Wallet PIN and/or Encryption Password first."
                return@rememberLauncherForActivityResult
            }
            isBusy = true
            scope.launch {
                val exported = withContext(Dispatchers.Default) { onExportTrustWalletV3(secret) }
                if (exported.isFailure) {
                    statusMessage = exported.exceptionOrNull()?.localizedMessage ?: "Export failed (check PIN/Password)."
                } else {
                    val saved = runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(exported.getOrThrow().toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open output stream.")
                    }
                    statusMessage = saved.fold(
                        onSuccess = { "Encrypted & saved Main_Wallet_1 locally with your PIN + Password!" },
                        onFailure = { e -> "Local save failed: ${e.localizedMessage}" }
                    )
                }
                isBusy = false
            }
        }
    }

    val importLocalWalletLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val secret = combinedSecret()
            if (secret.isBlank()) {
                statusMessage = "Enter your Wallet PIN and/or Encryption Password first, then tap Unlock Local File."
                return@rememberLauncherForActivityResult
            }
            isBusy = true
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            }.onSuccess { raw ->
                onImportTrustWalletV3(raw, secret) { result ->
                    isBusy = false
                    statusMessage = result.fold(
                        onSuccess = { "Unlocked & restored wallet: $it" },
                        onFailure = { e -> e.localizedMessage ?: "Unlock failed (check PIN/Password)." }
                    )
                }
            }.onFailure { e ->
                isBusy = false
                statusMessage = "Could not read file: ${e.localizedMessage}"
            }
        }
    }

    DisposableEffect(auth) {
        if (auth == null) return@DisposableEffect onDispose {}
        val listener = FirebaseAuth.AuthStateListener { fa ->
            currentUser = fa.currentUser
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AegisColors.CardDark)
            .border(1.dp, AegisColors.SolanaMint.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Trust Wallet V3 • Local Encrypted File",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary
            )
            StatusPill(
                text = if (currentUser != null) "SIGNED IN" else "LIVE",
                color = if (currentUser != null) AegisColors.SolanaMint else AegisColors.BitcoinOrange
            )
        }

        val user = currentUser
        if (user != null) {
            Text(
                text = user.displayName?.takeIf { it.isNotBlank() } ?: "Google Account Connected",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = AegisColors.TextPrimary
            )
            if (!user.email.isNullOrBlank()) {
                Text(
                    text = user.email!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = AegisColors.TextSecondary
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val tabLabels = listOf("🔐 Create & Lock", "🔓 Unlock File")
                tabLabels.forEachIndexed { idx, label ->
                    val selected = activeSection == idx
                    Button(
                        onClick = { activeSection = idx },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) AegisColors.SolanaMint else AegisColors.ObsidianBg,
                            contentColor = if (selected) Color(0xFF042214) else AegisColors.TextPrimary
                        )
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (activeSection == 0) {
                Text(
                    text = "Create Trust Wallet V3 Encrypted PIN & Password",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.SolanaMint,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = walletPin,
                    onValueChange = { walletPin = it },
                    label = { Text("Create Wallet PIN (e.g. 6 digits)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = walletPassword,
                    onValueChange = { walletPassword = it },
                    label = { Text("Create Trust Wallet Encryption Password") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val secret = combinedSecret()
                        if (secret.isBlank()) {
                            statusMessage = "Enter your Wallet PIN and Encryption Password above first."
                            return@Button
                        }
                        exportLocalWalletLauncher.launch("Main_Wallet_1")
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.SolanaMint,
                        contentColor = Color(0xFF042214)
                    )
                ) {
                    Text("💾 Save Encrypted Wallet File (Main_Wallet_1)", fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    text = "Unlock Wallet File with Same PIN & Password",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.SolanaMint,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = walletPin,
                    onValueChange = { walletPin = it },
                    label = { Text("Enter Wallet PIN") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = walletPassword,
                    onValueChange = { walletPassword = it },
                    label = { Text("Enter Trust Wallet Encryption Password") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { importLocalWalletLauncher.launch(arrayOf("*/*")) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.SolanaMint,
                        contentColor = Color(0xFF042214)
                    )
                ) {
                    Text("🔓 Unlock Local Wallet File", fontWeight = FontWeight.Bold)
                }
            }

            OutlinedButton(
                onClick = {
                    auth?.signOut()
                    currentUser = null
                    statusMessage = "Signed out."
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Sign Out", style = MaterialTheme.typography.labelSmall)
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Text(
                text = statusMessage!!,
                style = MaterialTheme.typography.labelSmall,
                color = AegisColors.TextSecondary
            )
        }
    }
}
