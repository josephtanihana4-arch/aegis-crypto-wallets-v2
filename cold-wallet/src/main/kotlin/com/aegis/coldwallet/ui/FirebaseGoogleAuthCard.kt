package com.aegis.coldwallet.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.google.firebase.auth.OAuthCredential
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

object ColdGoogleDriveSession {
    @Volatile
    var googleAccessToken: String? = null
    @Volatile
    var lastDriveFileId: String? = null
}

private fun findOrCreateAegisFolder(
    client: OkHttpClient,
    accessToken: String,
    apiKeyParam: String
): String? {
    val qReq = Request.Builder()
        .url("https://www.googleapis.com/drive/v3/files?q=name%3D'AegisWallet'%20and%20mimeType%3D'application%2Fvnd.google-apps.folder'%20and%20trashed%3Dfalse&pageSize=1&fields=files(id)$apiKeyParam")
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
        .url("https://www.googleapis.com/drive/v3/files?fields=id$apiKeyParam")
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
        val apiKeyParam = com.aegis.coldwallet.BuildConfig.GOOGLE_DRIVE_API_KEY
            .takeIf { it.isNotBlank() }
            ?.let { "&key=$it" }
            .orEmpty()

        val folderId = runCatching { findOrCreateAegisFolder(client, accessToken, apiKeyParam) }.getOrNull()

        // Step 1: Simple media upload (official Drive v3 manage-uploads)
        val uploadReq = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=media&fields=id$apiKeyParam")
            .header("Authorization", "Bearer $accessToken")
            .post(jsonContent.toRequestBody("application/octet-stream".toMediaType()))
            .build()

        val fileId = client.newCall(uploadReq).execute().use { resp ->
            val respText = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("Google Drive upload failed (HTTP ${resp.code}): $respText")
            }
            val id = JSONObject(respText).optString("id", "")
            if (id.isBlank()) error("Google Drive did not return a file ID.")
            id
        }

        // Step 2: Set exact filename (Main_Wallet_Cold_1) & move into AegisWallet folder via Drive v3 PATCH
        val metaJson = JSONObject().put("name", fileName).toString()
        val parentQuery = if (!folderId.isNullOrBlank()) "&addParents=$folderId" else ""
        val patchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?fields=id,name$parentQuery$apiKeyParam")
            .header("Authorization", "Bearer $accessToken")
            .patch(metaJson.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()
        client.newCall(patchReq).execute().use { /* best-effort rename & folder move */ }

        ColdGoogleDriveSession.lastDriveFileId = fileId
        fileId
    }
}

private suspend fun copyColdWalletFileInGoogleDrive(
    accessToken: String,
    sourceFileId: String,
    copyName: String
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val client = OkHttpClient()
        val apiKeyParam = com.aegis.coldwallet.BuildConfig.GOOGLE_DRIVE_API_KEY
            .takeIf { it.isNotBlank() }
            ?.let { "&key=$it" }
            .orEmpty()
        val body = JSONObject().put("name", copyName).toString()
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$sourceFileId/copy?fields=id,name$apiKeyParam")
            .header("Authorization", "Bearer $accessToken")
            .post(body.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            val respText = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Google Drive copy failed (HTTP ${resp.code}): $respText")
            JSONObject(respText).optString("id", "").ifBlank { error("No copied file ID returned") }
        }
    }
}

private suspend fun downloadLatestColdWalletFromGoogleDrive(
    accessToken: String
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val client = OkHttpClient()
        val apiKeyParam = com.aegis.coldwallet.BuildConfig.GOOGLE_DRIVE_API_KEY
            .takeIf { it.isNotBlank() }
            ?.let { "&key=$it" }
            .orEmpty()
        val listReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=name%20contains%20'Main_Wallet'%20and%20trashed%3Dfalse&orderBy=modifiedTime%20desc&pageSize=1&fields=files(id,name)$apiKeyParam")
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
            .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media$apiKeyParam")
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

private data class ColdDriveWalletFile(
    val id: String,
    val name: String,
    val modifiedTime: String
)

private suspend fun listColdWalletFilesInGoogleDrive(
    accessToken: String
): Result<List<ColdDriveWalletFile>> = withContext(Dispatchers.IO) {
    runCatching {
        val client = OkHttpClient()
        val apiKeyParam = com.aegis.coldwallet.BuildConfig.GOOGLE_DRIVE_API_KEY
            .takeIf { it.isNotBlank() }
            ?.let { "&key=$it" }
            .orEmpty()
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=name%20contains%20'Main_Wallet'%20and%20trashed%3Dfalse&orderBy=modifiedTime%20desc&pageSize=10&fields=files(id,name,modifiedTime)$apiKeyParam")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Google Drive list failed (HTTP ${resp.code}): $text")
            val arr = JSONObject(text).optJSONArray("files")
            val out = mutableListOf<ColdDriveWalletFile>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    out.add(
                        ColdDriveWalletFile(
                            id = obj.optString("id", ""),
                            name = obj.optString("name", "Main_Wallet_Cold_1"),
                            modifiedTime = obj.optString("modifiedTime", "").take(16).replace("T", " ")
                        )
                    )
                }
            }
            out
        }
    }
}

private suspend fun downloadColdWalletByIdFromGoogleDrive(
    accessToken: String,
    fileId: String
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val client = OkHttpClient()
        val apiKeyParam = com.aegis.coldwallet.BuildConfig.GOOGLE_DRIVE_API_KEY
            .takeIf { it.isNotBlank() }
            ?.let { "&key=$it" }
            .orEmpty()
        val dlReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media$apiKeyParam")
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

private suspend fun deleteColdWalletFileInGoogleDrive(
    accessToken: String,
    fileId: String
): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
        val client = OkHttpClient()
        val apiKeyParam = com.aegis.coldwallet.BuildConfig.GOOGLE_DRIVE_API_KEY
            .takeIf { it.isNotBlank() }
            ?.let { "?key=$it" }
            .orEmpty()
        val delReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId$apiKeyParam")
            .header("Authorization", "Bearer $accessToken")
            .delete()
            .build()
        client.newCall(delReq).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 204) {
                error("Google Drive delete failed (HTTP ${resp.code}): ${resp.body?.string().orEmpty()}")
            }
        }
    }
}

/**
 * Full-screen Google Sign-In Gate that blocks Cold Vault access until the user signs in
 * with their Google Account via Firebase Authentication (aegis-10f22).
 */
@Composable
fun ColdGoogleSignInGate(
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
                    .border(1.5.dp, AegisColors.ColdCyan.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatusPill("GOOGLE SIGN-IN REQUIRED", AegisColors.ColdCyan)
                Text(
                    text = "Aegis Cold Vault",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = AegisColors.TextPrimary
                )
                Text(
                    text = "Sign in with your Google Account to unlock your vault and send Main_Wallet_Cold_1 directly to your Google Drive.",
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
                        val provider = OAuthProvider.newBuilder("google.com")
                            .setScopes(listOf("https://www.googleapis.com/auth/drive.file"))
                            .addCustomParameter("prompt", "select_account")
                            .build()
                        val pending = auth.pendingAuthResult
                        val task = pending ?: auth.startActivityForSignInWithProvider(activity, provider)
                        task.addOnSuccessListener { result ->
                            isBusy = false
                            ColdGoogleDriveSession.googleAccessToken =
                                (result.credential as? OAuthCredential)?.accessToken
                            currentUser = result.user
                        }.addOnFailureListener { err ->
                            isBusy = false
                            val msg = err.localizedMessage ?: "Google Sign-In failed."
                            errorMessage = if (msg.contains("CONFIGURATION_NOT_FOUND", ignoreCase = true)) {
                                "Firebase Authentication is not enabled yet in Firebase Console. Open Firebase Console -> aegis-10f22 -> Build -> Authentication -> Get Started -> Sign-in method -> Enable Google -> Save."
                            } else {
                                msg
                            }
                        }
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF1F1F1F)
                    )
                ) {
                    Text(
                        text = "G",
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF4285F4)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isBusy) "Connecting to Google..." else "Sign in with Google",
                        fontWeight = FontWeight.Bold
                    )
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = AegisColors.DangerRed,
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
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val auth = remember { runCatching { FirebaseAuth.getInstance() }.getOrNull() }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(auth?.currentUser) }
    var walletPin by remember { mutableStateOf("") }
    var walletPassword by remember { mutableStateOf("") }
    var activeSection by remember { mutableStateOf(0) } // 0=Google Drive, 1=Create & Lock, 2=Unlock File
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var driveFiles by remember { mutableStateOf<List<ColdDriveWalletFile>>(emptyList()) }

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
                statusMessage = "Enter your Vault PIN and/or Encryption Password first."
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
                        onSuccess = { "Encrypted & saved Main_Wallet_Cold_1 locally with your PIN + Password!" },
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
            if (walletPin.isBlank()) {
                statusMessage = "Enter your Wallet PIN / Password above first, then tap Import Wallet File."
                return@rememberLauncherForActivityResult
            }
            isBusy = true
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            }.onSuccess { raw ->
                onImportTrustWalletV3(raw, walletPin) { result ->
                    isBusy = false
                    statusMessage = result.fold(
                        onSuccess = { it },
                        onFailure = { e -> e.localizedMessage ?: "Import failed." }
                    )
                }
            }.onFailure { e ->
                isBusy = false
                statusMessage = "Could not read file: ${e.localizedMessage}"
            }
        }
    }

    fun runWithDriveToken(action: suspend (String) -> Unit) {
        val existing = ColdGoogleDriveSession.googleAccessToken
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
                ColdGoogleDriveSession.googleAccessToken = freshToken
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
                text = "Trust Wallet V3 • Google Drive",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AegisColors.TextPrimary
            )
            StatusPill(
                text = if (currentUser != null) "SIGNED IN" else "LIVE",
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val tabLabels = listOf("☁️ Google Drive", "🔐 Create & Lock", "🔓 Unlock File")
                tabLabels.forEachIndexed { idx, label ->
                    val selected = activeSection == idx
                    Button(
                        onClick = { activeSection = idx },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) AegisColors.ColdCyan else AegisColors.ObsidianBg,
                            contentColor = if (selected) Color(0xFF031922) else AegisColors.TextPrimary
                        )
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (activeSection == 0) {
                // Separate Google Drive UI
                Text(
                    text = "Personal Google Drive (AegisWallet Folder)",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.ColdCyan,
                    fontWeight = FontWeight.SemiBold
                )
                Button(
                    onClick = {
                        val secret = combinedSecret()
                        if (secret.isBlank()) {
                            statusMessage = "Go to 🔐 Create & Lock tab to set your PIN & Encryption Password first."
                            return@Button
                        }
                        runWithDriveToken { token ->
                            val exported = withContext(Dispatchers.Default) {
                                onExportTrustWalletV3(secret)
                            }
                            if (exported.isFailure) {
                                statusMessage = exported.exceptionOrNull()?.localizedMessage ?: "Export failed (check PIN/Password)."
                                return@runWithDriveToken
                            }
                            val upload = uploadColdWalletToGoogleDrive(
                                accessToken = token,
                                fileName = "Main_Wallet_Cold_1",
                                jsonContent = exported.getOrThrow()
                            )
                            statusMessage = upload.fold(
                                onSuccess = { id -> "Sent Main_Wallet_Cold_1 to personal Google Drive! File ID: $id" },
                                onFailure = { e -> e.localizedMessage ?: "Drive upload failed." }
                            )
                            listColdWalletFilesInGoogleDrive(token).onSuccess { driveFiles = it }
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
                        text = if (isBusy) "Sending to Google Drive..." else "☁️ Send Main_Wallet_Cold_1 to Personal Drive",
                        fontWeight = FontWeight.Bold
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            runWithDriveToken { token ->
                                val listed = listColdWalletFilesInGoogleDrive(token)
                                listed.onSuccess { list ->
                                    driveFiles = list
                                    if (list.isNotEmpty()) {
                                        ColdGoogleDriveSession.lastDriveFileId = list.first().id
                                    }
                                    statusMessage = if (list.isEmpty()) {
                                        "No Main_Wallet files found in Google Drive yet."
                                    } else {
                                        "Loaded ${list.size} wallet file(s) from Google Drive."
                                    }
                                }.onFailure { e ->
                                    statusMessage = e.localizedMessage ?: "Failed to list Drive files."
                                }
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("📋 List Drive Files", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = {
                            runWithDriveToken { token ->
                                val latestList = listColdWalletFilesInGoogleDrive(token).getOrNull().orEmpty()
                                val targetId = latestList.firstOrNull()?.id ?: ColdGoogleDriveSession.lastDriveFileId
                                if (targetId.isNullOrBlank()) {
                                    statusMessage = "Send Main_Wallet_Cold_1 to Google Drive first before copying."
                                    return@runWithDriveToken
                                }
                                val copied = copyColdWalletFileInGoogleDrive(
                                    accessToken = token,
                                    sourceFileId = targetId,
                                    copyName = "Main_Wallet_Cold_1_copy"
                                )
                                statusMessage = copied.fold(
                                    onSuccess = { newId -> "Copied Main_Wallet_Cold_1_copy in Google Drive! File ID: $newId" },
                                    onFailure = { e -> e.localizedMessage ?: "Google Drive copy failed." }
                                )
                                listColdWalletFilesInGoogleDrive(token).onSuccess { driveFiles = it }
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("📄 Copy Drive Wallet", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (driveFiles.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AegisColors.ObsidianBg.copy(alpha = 0.6f))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Google Drive Vault Files (${driveFiles.size})",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = AegisColors.ColdCyan
                        )
                        driveFiles.forEach { df ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AegisColors.CardDark)
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "${df.name}  •  ${df.modifiedTime}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AegisColors.TextPrimary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val secret = combinedSecret()
                                            if (secret.isBlank()) {
                                                statusMessage = "Enter your PIN & Password in 🔓 Unlock File tab first."
                                                return@OutlinedButton
                                            }
                                            runWithDriveToken { token ->
                                                val dl = downloadColdWalletByIdFromGoogleDrive(token, df.id)
                                                dl.onSuccess { raw ->
                                                    onImportTrustWalletV3(raw, secret) { res ->
                                                        statusMessage = res.fold(
                                                            onSuccess = { "Unlocked & restored: $it" },
                                                            onFailure = { e -> e.localizedMessage ?: "Unlock failed (check PIN/Password)." }
                                                        )
                                                    }
                                                }.onFailure { e ->
                                                    statusMessage = e.localizedMessage ?: "Drive download failed."
                                                }
                                            }
                                        },
                                        enabled = !isBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Unlock", style = MaterialTheme.typography.labelSmall)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            runWithDriveToken { token ->
                                                val copied = copyColdWalletFileInGoogleDrive(token, df.id, "${df.name}_copy")
                                                statusMessage = copied.fold(
                                                    onSuccess = { newId -> "Copied ${df.name}_copy! File ID: $newId" },
                                                    onFailure = { e -> e.localizedMessage ?: "Copy failed." }
                                                )
                                                listColdWalletFilesInGoogleDrive(token).onSuccess { driveFiles = it }
                                            }
                                        },
                                        enabled = !isBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Copy", style = MaterialTheme.typography.labelSmall)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            runWithDriveToken { token ->
                                                val del = deleteColdWalletFileInGoogleDrive(token, df.id)
                                                statusMessage = del.fold(
                                                    onSuccess = { "Deleted ${df.name} from Google Drive." },
                                                    onFailure = { e -> e.localizedMessage ?: "Delete failed." }
                                                )
                                                listColdWalletFilesInGoogleDrive(token).onSuccess { driveFiles = it }
                                            }
                                        },
                                        enabled = !isBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Delete", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (activeSection == 1) {
                // Trust Wallet V3 Encrypted PIN & Password Creation UI
                Text(
                    text = "Create Trust Wallet V3 Encrypted PIN & Password",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.ColdCyan,
                    fontWeight = FontWeight.SemiBold
                )
                androidx.compose.material3.OutlinedTextField(
                    value = walletPin,
                    onValueChange = { walletPin = it },
                    label = { Text("Create Vault PIN (e.g. 6 digits)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                androidx.compose.material3.OutlinedTextField(
                    value = walletPassword,
                    onValueChange = { walletPassword = it },
                    label = { Text("Create Trust Wallet Encryption Password") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val secret = combinedSecret()
                            if (secret.isBlank()) {
                                statusMessage = "Enter your Vault PIN and Encryption Password above first."
                                return@Button
                            }
                            exportLocalWalletLauncher.launch("Main_Wallet_Cold_1")
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AegisColors.ColdCyan,
                            contentColor = Color(0xFF031922)
                        )
                    ) {
                        Text("💾 Save Encrypted File", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            val secret = combinedSecret()
                            if (secret.isBlank()) {
                                statusMessage = "Enter your Vault PIN and Encryption Password above first."
                                return@OutlinedButton
                            }
                            runWithDriveToken { token ->
                                val exported = withContext(Dispatchers.Default) { onExportTrustWalletV3(secret) }
                                if (exported.isFailure) {
                                    statusMessage = exported.exceptionOrNull()?.localizedMessage ?: "Encryption failed."
                                    return@runWithDriveToken
                                }
                                val upload = uploadColdWalletToGoogleDrive(token, "Main_Wallet_Cold_1", exported.getOrThrow())
                                statusMessage = upload.fold(
                                    onSuccess = { id -> "Encrypted & sent Main_Wallet_Cold_1 to Google Drive! ID: $id" },
                                    onFailure = { e -> e.localizedMessage ?: "Drive upload failed." }
                                )
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("☁️ Lock & Send Drive", style = MaterialTheme.typography.labelSmall)
                    }
                }
            } else {
                // Unlock Vault File with Same PIN & Password UI
                Text(
                    text = "Unlock Vault File with Same PIN & Password",
                    style = MaterialTheme.typography.labelSmall,
                    color = AegisColors.ColdCyan,
                    fontWeight = FontWeight.SemiBold
                )
                androidx.compose.material3.OutlinedTextField(
                    value = walletPin,
                    onValueChange = { walletPin = it },
                    label = { Text("Enter Vault PIN") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                androidx.compose.material3.OutlinedTextField(
                    value = walletPassword,
                    onValueChange = { walletPassword = it },
                    label = { Text("Enter Trust Wallet Encryption Password") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val secret = combinedSecret()
                            if (secret.isBlank()) {
                                statusMessage = "Enter your PIN and Encryption Password to unlock."
                                return@Button
                            }
                            runWithDriveToken { token ->
                                val dl = downloadLatestColdWalletFromGoogleDrive(token)
                                dl.onSuccess { raw ->
                                    onImportTrustWalletV3(raw, secret) { res ->
                                        statusMessage = res.fold(
                                            onSuccess = { "Unlocked Drive vault: $it" },
                                            onFailure = { e -> e.localizedMessage ?: "Wrong PIN/Password or corrupt file." }
                                        )
                                    }
                                }.onFailure { e ->
                                    statusMessage = e.localizedMessage ?: "Drive download failed."
                                }
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AegisColors.ColdCyan,
                            contentColor = Color(0xFF031922)
                        )
                    ) {
                        Text("🔓 Unlock Drive Vault", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { importLocalWalletLauncher.launch(arrayOf("*/*")) },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("📂 Unlock Local File", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    auth?.signOut()
                    ColdGoogleDriveSession.googleAccessToken = null
                    ColdGoogleDriveSession.lastDriveFileId = null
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
