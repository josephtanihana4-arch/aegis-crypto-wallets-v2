package com.aegis.hotwallet.ui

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

object HotGoogleDriveSession {
    @Volatile
    var googleAccessToken: String? = null
    @Volatile
    var lastDriveFileId: String? = null
}

private suspend fun uploadPrivateWalletToGoogleDrive(
    accessToken: String,
    fileName: String,
    jsonContent: String
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val client = OkHttpClient()
        val metadata = JSONObject()
            .put("name", fileName)
            .put("mimeType", "application/json")
            .toString()

        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addPart(
                okhttp3.Headers.headersOf("Content-Type", "application/json; charset=UTF-8"),
                metadata.toRequestBody("application/json; charset=UTF-8".toMediaType())
            )
            .addPart(
                okhttp3.Headers.headersOf("Content-Type", "application/json; charset=UTF-8"),
                jsonContent.toRequestBody("application/json; charset=UTF-8".toMediaType())
            )
            .build()

        val apiKeyParam = com.aegis.hotwallet.BuildConfig.GOOGLE_DRIVE_API_KEY
            .takeIf { it.isNotBlank() }
            ?.let { "&key=$it" }
            .orEmpty()
        val req = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name$apiKeyParam")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()

        client.newCall(req).execute().use { resp ->
            val respText = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("Google Drive upload failed (HTTP ${resp.code}): $respText")
            }
            val fileId = JSONObject(respText).optString("id", "")
            if (fileId.isBlank()) error("Google Drive did not return a file ID.")
            HotGoogleDriveSession.lastDriveFileId = fileId
            fileId
        }
    }
}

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
                    .border(1.5.dp, AegisColors.SolanaMint.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatusPill("GOOGLE SIGN-IN REQUIRED", AegisColors.BitcoinOrange)
                Text(
                    text = "Aegis Hot Wallet",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = AegisColors.TextPrimary
                )
                Text(
                    text = "Sign in with your Google Account to unlock your wallet and save your private wallet file in Google Drive.",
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
                            HotGoogleDriveSession.googleAccessToken =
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val auth = remember { runCatching { FirebaseAuth.getInstance() }.getOrNull() }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(auth?.currentUser) }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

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
                text = "Google Account & Drive Vault",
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
            Button(
                onClick = {
                    val token = HotGoogleDriveSession.googleAccessToken
                    if (token.isNullOrBlank()) {
                        // Re-authenticate with Drive scope to obtain fresh OAuth access token
                        if (auth == null || activity == null) return@Button
                        isBusy = true
                        val provider = OAuthProvider.newBuilder("google.com")
                            .setScopes(listOf("https://www.googleapis.com/auth/drive.file"))
                            .build()
                        auth.startActivityForSignInWithProvider(activity, provider)
                            .addOnSuccessListener { res ->
                                val freshToken = (res.credential as? OAuthCredential)?.accessToken
                                HotGoogleDriveSession.googleAccessToken = freshToken
                                if (freshToken.isNullOrBlank()) {
                                    isBusy = false
                                    statusMessage = "Could not obtain Google Drive access token."
                                } else {
                                    scope.launch {
                                        val payload = JSONObject()
                                            .put("wallet", "Aegis Hot Wallet")
                                            .put("uid", user.uid)
                                            .put("email", user.email ?: "")
                                            .put("btcAddress", btcAddress)
                                            .put("solAddress", solAddress)
                                            .put("savedAtUtc", System.currentTimeMillis())
                                            .toString(2)
                                        val upload = uploadPrivateWalletToGoogleDrive(
                                            accessToken = freshToken,
                                            fileName = "aegis-hot-wallet-private.json",
                                            jsonContent = payload
                                        )
                                        isBusy = false
                                        statusMessage = upload.fold(
                                            onSuccess = { id -> "Saved to Google Drive! File ID: $id" },
                                            onFailure = { e -> e.localizedMessage ?: "Drive upload failed." }
                                        )
                                    }
                                }
                            }
                            .addOnFailureListener { e ->
                                isBusy = false
                                statusMessage = e.localizedMessage ?: "Google Drive authorization failed."
                            }
                    } else {
                        isBusy = true
                        scope.launch {
                            val payload = JSONObject()
                                .put("wallet", "Aegis Hot Wallet")
                                .put("uid", user.uid)
                                .put("email", user.email ?: "")
                                .put("btcAddress", btcAddress)
                                .put("solAddress", solAddress)
                                .put("savedAtUtc", System.currentTimeMillis())
                                .toString(2)
                            val upload = uploadPrivateWalletToGoogleDrive(
                                accessToken = token,
                                fileName = "aegis-hot-wallet-private.json",
                                jsonContent = payload
                            )
                            isBusy = false
                            statusMessage = upload.fold(
                                onSuccess = { id -> "Saved to Google Drive! File ID: $id" },
                                onFailure = { e -> e.localizedMessage ?: "Drive upload failed." }
                            )
                        }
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
                    text = if (isBusy) "Saving to Google Drive..." else "Save Private Wallet File to Google Drive",
                    fontWeight = FontWeight.Bold
                )
            }
            OutlinedButton(
                onClick = {
                    auth?.signOut()
                    HotGoogleDriveSession.googleAccessToken = null
                    currentUser = null
                    statusMessage = "Signed out."
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Sign Out of Google Account")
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
