package com.aegis.coldwallet.ui

import android.app.Activity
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
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPasswordOption
import androidx.credentials.PasswordCredential
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.OAuthCredential
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.SecureRandom

object ColdDrivePasskeySession {
    @Volatile
    var googleAccessToken: String? = null
    @Volatile
    var activePasskeySecret: String? = null
    @Volatile
    var activePasskeyOwnerName: String? = null
}

private fun generate256BitColdPasskey(): String {
    val bytes = ByteArray(32)
    SecureRandom().nextBytes(bytes)
    return "aegis_cold_pk_" + bytes.joinToString("") { "%02x".format(it) }
}

private fun findOrCreateAegisFolder(
    client: OkHttpClient,
    accessToken: String
): String? {
    val qReq = Request.Builder()
        .url("https://www.googleapis.com/drive/v3/files?q=name%3D'AegisWallet'%20and%20mimeType%3D'application%2Fvnd.google-apps.folder'%20and%20trashed%3Dfalse&pageSize=1&fields=files(id)")
        .header("Authorization", "Bearer $accessToken")
        .get()
        .build()
    val existingId = client.newCall(qReq).execute().use { resp ->
        if (!resp.isSuccessful) null else {
            val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
            if (arr != null && arr.length() > 0) arr.getJSONObject(0).optString("id", "").takeIf { it.isNotBlank() } else null
        }
    }
    if (existingId != null) return existingId

    val createBody = JSONObject()
        .put("name", "AegisWallet")
        .put("mimeType", "application/vnd.google-apps.folder")
        .toString()
    val cReq = Request.Builder()
        .url("https://www.googleapis.com/drive/v3/files?fields=id")
        .header("Authorization", "Bearer $accessToken")
        .post(createBody.toRequestBody("application/json; charset=UTF-8".toMediaType()))
        .build()
    return client.newCall(cReq).execute().use { resp ->
        if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty()).optString("id", "").takeIf { it.isNotBlank() }
    }
}

private suspend fun uploadColdWalletToGoogleDrive(
    accessToken: String,
    fileName: String,
    jsonContent: String
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val client = OkHttpClient()
        val folderId = runCatching { findOrCreateAegisFolder(client, accessToken) }.getOrNull()

        val uploadReq = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=media&fields=id")
            .header("Authorization", "Bearer $accessToken")
            .post(jsonContent.toRequestBody("application/octet-stream".toMediaType()))
            .build()

        val fileId = client.newCall(uploadReq).execute().use { resp ->
            val respText = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Google Drive upload failed (HTTP ${resp.code}): $respText")
            JSONObject(respText).optString("id", "").ifBlank { error("Google Drive did not return a file ID.") }
        }

        val metaJson = JSONObject().put("name", fileName).toString()
        val parentQuery = if (!folderId.isNullOrBlank()) "&addParents=$folderId" else ""
        val patchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?fields=id,name$parentQuery")
            .header("Authorization", "Bearer $accessToken")
            .patch(metaJson.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()
        client.newCall(patchReq).execute().use { /* rename & move into AegisWallet folder */ }

        fileId
    }
}

private suspend fun downloadLatestColdWalletFromGoogleDrive(
    accessToken: String
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val client = OkHttpClient()
        val listReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=name%20contains%20'Main_Wallet'%20and%20trashed%3Dfalse&orderBy=modifiedTime%20desc&pageSize=1&fields=files(id,name)")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        val fileId = client.newCall(listReq).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Google Drive list failed (HTTP ${resp.code}): $text")
            val files = JSONObject(text).optJSONArray("files")
            if (files == null || files.length() == 0) error("No Main_Wallet file found in Google Drive yet.")
            files.getJSONObject(0).getString("id")
        }

        val dlReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(dlReq).execute().use { resp ->
            val content = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Google Drive download failed (HTTP ${resp.code}): $content")
            content
        }
    }
}

/**
 * Full-screen Sign-In Gate with both Google Sign-In and Google Password Manager Passkey Sign-In.
 */
@Composable
fun ColdGoogleSignInGate(
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val auth = remember { runCatching { FirebaseAuth.getInstance() }.getOrNull() }
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(auth?.currentUser) }
    var isUnlockedByPasskey by remember { mutableStateOf(!ColdDrivePasskeySession.activePasskeySecret.isNullOrBlank()) }
    var isBusy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var hasDetectedPasskey by remember { mutableStateOf<Boolean?>(null) }
    var detectedOwnerName by remember { mutableStateOf<String?>(null) }

    DisposableEffect(auth) {
        if (auth == null) return@DisposableEffect onDispose {}
        val listener = FirebaseAuth.AuthStateListener { fa ->
            currentUser = fa.currentUser
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    if (currentUser != null || isUnlockedByPasskey) {
        content()
        return
    }

    fun startGoogleSignIn() {
        if (auth == null || activity == null) {
            errorMessage = "Firebase Auth unavailable on this device."
            return
        }
        isBusy = true
        errorMessage = null
        val provider = OAuthProvider.newBuilder("google.com")
            .setScopes(listOf("https://www.googleapis.com/auth/drive.file"))
            .build()
        auth.startActivityForSignInWithProvider(activity, provider)
            .addOnSuccessListener { res ->
                ColdDrivePasskeySession.googleAccessToken =
                    (res.credential as? OAuthCredential)?.accessToken
                currentUser = res.user ?: auth.currentUser
                isBusy = false
            }
            .addOnFailureListener { e ->
                isBusy = false
                errorMessage = e.localizedMessage ?: "Google Sign-In failed."
            }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (activity != null && hasDetectedPasskey == null) {
            val check = runCatching {
                val req = GetCredentialRequest(
                    credentialOptions = listOf(GetPasswordOption()),
                    preferImmediatelyAvailableCredentials = true
                )
                credentialManager.getCredential(activity, req).credential as? PasswordCredential
            }
            val cred = check.getOrNull()
            if (cred != null && cred.password.isNotBlank()) {
                hasDetectedPasskey = true
                detectedOwnerName = cred.id
                ColdDrivePasskeySession.activePasskeyOwnerName = cred.id
                ColdDrivePasskeySession.activePasskeySecret = cred.password
                // One-time Passkey sign-in: unlock directly without Google Account sign-in
                isUnlockedByPasskey = true
            } else {
                hasDetectedPasskey = false
            }
        }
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
                    .border(1.dp, AegisColors.ColdCyan.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val isReturning = hasDetectedPasskey == true
                StatusPill(
                    text = when (hasDetectedPasskey) {
                        true -> "RETURNING USER • PASSKEY SIGN-IN"
                        false -> "FIRST TIME • CREATE ACCOUNT"
                        null -> "DETECTING DEVICE PASSKEY..."
                    },
                    color = if (isReturning) AegisColors.SolanaMint else AegisColors.ColdCyan
                )
                Text(
                    text = if (isReturning) {
                        "Welcome Back${detectedOwnerName?.takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""}"
                    } else {
                        "Create Your Cold Vault Account"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = AegisColors.TextPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = if (isReturning) {
                        "Returning user detected. Sign in directly with your Passkey — no Google Account login needed."
                    } else {
                        "First time using Aegis Cold Vault? Create your account once, save your Passkey, and next time unlock directly with Passkey."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = AegisColors.TextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = {
                        if (activity == null) {
                            errorMessage = "Activity unavailable."
                            return@Button
                        }
                        isBusy = true
                        errorMessage = null
                        scope.launch {
                            val res = runCatching {
                                val req = GetCredentialRequest(listOf(GetPasswordOption()))
                                credentialManager.getCredential(activity, req).credential as? PasswordCredential
                            }
                            val cred = res.getOrNull()
                            if (cred != null && cred.password.isNotBlank()) {
                                hasDetectedPasskey = true
                                detectedOwnerName = cred.id
                                ColdDrivePasskeySession.activePasskeyOwnerName = cred.id
                                ColdDrivePasskeySession.activePasskeySecret = cred.password
                                isBusy = false
                                isUnlockedByPasskey = true
                            } else {
                                isBusy = false
                                hasDetectedPasskey = false
                                errorMessage = res.exceptionOrNull()?.localizedMessage
                                    ?: "No saved Passkey found yet. Tap 'Create Account (First Time)' below."
                            }
                        }
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AegisColors.ColdCyan,
                        contentColor = Color(0xFF031922)
                    )
                ) {
                    Text(
                        text = if (isBusy) "Verifying Passkey..." else "🔑 Sign in with Passkey (No Google Login)",
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = { startGoogleSignIn() },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "🆕 First Time? Create Account & Passkey",
                        fontWeight = FontWeight.Bold,
                        color = AegisColors.ColdCyan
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
    onExportTrustWalletV3: (pin: String) -> Result<String> = { Result.failure(IllegalStateException("Vault export unavailable")) },
    onImportTrustWalletV3: (rawJson: String, password: String, onDone: (Result<String>) -> Unit) -> Unit = { _, _, cb ->
        cb(Result.failure(IllegalStateException("Vault import unavailable")))
    },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val auth = remember { runCatching { FirebaseAuth.getInstance() }.getOrNull() }
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(auth?.currentUser) }
    var passkeyName by remember(currentUser) {
        mutableStateOf(
            ColdDrivePasskeySession.activePasskeyOwnerName
                ?: currentUser?.displayName?.takeIf { it.isNotBlank() }
                ?: currentUser?.email?.substringBefore("@")
                ?: ""
        )
    }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun runWithDriveToken(action: suspend (String) -> Unit) {
        val existing = ColdDrivePasskeySession.googleAccessToken
        if (!existing.isNullOrBlank()) {
            isBusy = true
            scope.launch {
                action(existing)
                isBusy = false
            }
            return
        }
        if (auth == null || activity == null) {
            statusMessage = "Firebase Auth unavailable."
            return
        }
        isBusy = true
        val provider = OAuthProvider.newBuilder("google.com")
            .setScopes(listOf("https://www.googleapis.com/auth/drive.file"))
            .build()
        auth.startActivityForSignInWithProvider(activity, provider)
            .addOnSuccessListener { res ->
                val freshToken = (res.credential as? OAuthCredential)?.accessToken
                ColdDrivePasskeySession.googleAccessToken = freshToken
                if (freshToken.isNullOrBlank()) {
                    isBusy = false
                    statusMessage = "Could not obtain Google Drive access token."
                } else {
                    scope.launch {
                        action(freshToken)
                        isBusy = false
                    }
                }
            }
            .addOnFailureListener { e ->
                isBusy = false
                statusMessage = e.localizedMessage ?: "Google Drive authorization failed."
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

    androidx.compose.runtime.LaunchedEffect(currentUser?.uid) {
        val pk = ColdDrivePasskeySession.activePasskeySecret
        val tok = ColdDrivePasskeySession.googleAccessToken
        val owner = ColdDrivePasskeySession.activePasskeyOwnerName.orEmpty()
        if (currentUser != null && !pk.isNullOrBlank() && !tok.isNullOrBlank()) {
            isBusy = true
            val dl = downloadLatestColdWalletFromGoogleDrive(tok)
            dl.onSuccess { raw ->
                onImportTrustWalletV3(raw, pk) { res ->
                    isBusy = false
                    statusMessage = res.fold(
                        onSuccess = { "Welcome back $owner! Auto-restored from Google Cloud: $it" },
                        onFailure = { e -> e.localizedMessage ?: "Auto-restore skipped." }
                    )
                }
            }.onFailure {
                isBusy = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AegisColors.CardDark)
            .border(1.dp, AegisColors.ColdCyan.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "🔑 Google Passkey & Drive Sync",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary
            )
            StatusPill(
                text = if (currentUser != null) "PASSKEY • LIVE" else "LIVE",
                color = if (currentUser != null) AegisColors.SolanaMint else AegisColors.ColdCyan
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
            if (btcAddress.isNotBlank() || solAddress.isNotBlank()) {
                Text(
                    text = "Unique Vault • BTC: ${btcAddress.take(10)}… | SOL: ${solAddress.take(10)}…",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.ColdCyan
                )
            }

            OutlinedTextField(
                value = passkeyName,
                onValueChange = { passkeyName = it },
                label = { Text("Your Name for Google Passkey") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = {
                    if (activity == null) {
                        statusMessage = "Activity unavailable."
                        return@Button
                    }
                    val ownerName = passkeyName.trim().ifBlank {
                        user.displayName?.takeIf { it.isNotBlank() } ?: user.email ?: "Aegis User"
                    }
                    val safeFileSuffix = ownerName.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24)
                    isBusy = true
                    scope.launch {
                        val newPasskey = generate256BitColdPasskey()
                        val saved = runCatching {
                            credentialManager.createCredential(
                                context = activity,
                                request = CreatePasswordRequest(id = ownerName, password = newPasskey)
                            )
                        }
                        if (saved.isFailure) {
                            isBusy = false
                            statusMessage = "Passkey save canceled: ${saved.exceptionOrNull()?.localizedMessage}"
                            return@launch
                        }
                        ColdDrivePasskeySession.activePasskeyOwnerName = ownerName
                        ColdDrivePasskeySession.activePasskeySecret = newPasskey
                        isBusy = false
                        runWithDriveToken { token ->
                            val exported = withContext(Dispatchers.Default) {
                                onExportTrustWalletV3(newPasskey)
                            }
                            if (exported.isFailure) {
                                statusMessage = exported.exceptionOrNull()?.localizedMessage ?: "Vault export failed."
                                return@runWithDriveToken
                            }
                            val driveFileName = "Main_Wallet_Cold_$safeFileSuffix"
                            val upload = uploadColdWalletToGoogleDrive(
                                accessToken = token,
                                fileName = driveFileName,
                                jsonContent = exported.getOrThrow()
                            )
                            statusMessage = upload.fold(
                                onSuccess = { id -> "Passkey '$ownerName' saved in Google Password Manager & $driveFileName sent to Google Drive! ID: $id" },
                                onFailure = { e -> e.localizedMessage ?: "Drive transfer failed." }
                            )
                        }
                    }
                },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AegisColors.ColdCyan,
                    contentColor = Color(0xFF031922)
                )
            ) {
                Text(
                    text = if (isBusy) "Saving Passkey & Sending..." else "🔑 Create Passkey & Send to Google Drive",
                    fontWeight = FontWeight.Bold
                )
            }

            Button(
                onClick = {
                    if (activity == null) {
                        statusMessage = "Activity unavailable."
                        return@Button
                    }
                    isBusy = true
                    scope.launch {
                        val existingSecret = ColdDrivePasskeySession.activePasskeySecret
                        val existingName = ColdDrivePasskeySession.activePasskeyOwnerName
                        val (ownerName, passkey) = if (!existingSecret.isNullOrBlank()) {
                            (existingName ?: passkeyName) to existingSecret
                        } else {
                            val cred = runCatching {
                                val req = GetCredentialRequest(listOf(GetPasswordOption()))
                                credentialManager.getCredential(activity, req).credential as? PasswordCredential
                            }.getOrNull()
                            (cred?.id ?: "") to (cred?.password ?: "")
                        }
                        if (passkey.isBlank()) {
                            isBusy = false
                            statusMessage = "No saved Google Passkey selected."
                            return@launch
                        }
                        ColdDrivePasskeySession.activePasskeyOwnerName = ownerName
                        ColdDrivePasskeySession.activePasskeySecret = passkey
                        if (ownerName.isNotBlank()) passkeyName = ownerName
                        isBusy = false
                        runWithDriveToken { token ->
                            val dl = downloadLatestColdWalletFromGoogleDrive(token)
                            dl.onSuccess { raw ->
                                onImportTrustWalletV3(raw, passkey) { res ->
                                    statusMessage = res.fold(
                                        onSuccess = { "Passkey '$ownerName' verified! Restored from Google Drive: $it" },
                                        onFailure = { e -> e.localizedMessage ?: "Restore failed." }
                                    )
                                }
                            }.onFailure { e ->
                                statusMessage = e.localizedMessage ?: "Drive download failed."
                            }
                        }
                    }
                },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AegisColors.ObsidianBg,
                    contentColor = AegisColors.ColdCyan
                )
            ) {
                Text(
                    text = "🔓 Restore Vault with Google Passkey",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelSmall
                )
            }

            OutlinedButton(
                onClick = {
                    auth?.signOut()
                    ColdDrivePasskeySession.googleAccessToken = null
                    ColdDrivePasskeySession.activePasskeySecret = null
                    ColdDrivePasskeySession.activePasskeyOwnerName = null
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
