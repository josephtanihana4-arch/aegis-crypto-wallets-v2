package com.aegis.hotwallet.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aegis.wallet.ui.components.StatusPill
import com.aegis.wallet.ui.theme.AegisColors
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.OAuthProvider

private fun ensureHotFirebaseAuth(context: android.content.Context): FirebaseAuth? {
    return runCatching {
        if (FirebaseApp.getApps(context).isEmpty()) {
            val opts = FirebaseOptions.Builder()
                .setProjectId("aegis-10f22")
                .setApplicationId("1:513893280002:android:be97dc74f87a05c19efa1b")
                .setApiKey("AIzaSyCQU5OkT5FD8JGNuXcflsHNNA_k70uAnro")
                .setGcmSenderId("513893280002")
                .setStorageBucket("aegis-10f22.firebasestorage.app")
                .build()
            FirebaseApp.initializeApp(context.applicationContext, opts)
        }
        FirebaseAuth.getInstance()
    }.getOrNull()
}

@Composable
fun FirebaseGoogleSignInCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context as? Activity
    val auth = remember(context) { ensureHotFirebaseAuth(context) }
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
                text = "Google Account (Firebase Auth)",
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
            OutlinedButton(
                onClick = {
                    auth?.signOut()
                    currentUser = null
                    statusMessage = "Signed out."
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Sign Out of Google Account")
            }
        } else {
            Text(
                text = "Sign in with your Google Account via Firebase Authentication (aegis-10f22).",
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary
            )
            Button(
                onClick = {
                    if (auth == null || activity == null) {
                        statusMessage = "Firebase Auth unavailable on this device."
                        return@Button
                    }
                    isBusy = true
                    statusMessage = null
                    val provider = OAuthProvider.newBuilder("google.com")
                        .addCustomParameter("prompt", "select_account")
                        .build()
                    val pending = auth.pendingAuthResult
                    val task = pending ?: auth.startActivityForSignInWithProvider(activity, provider)
                    task.addOnSuccessListener { result ->
                        isBusy = false
                        currentUser = result.user
                        statusMessage = "Signed in as ${result.user?.email ?: result.user?.displayName ?: "Google User"}"
                    }.addOnFailureListener { err ->
                        isBusy = false
                        statusMessage = err.localizedMessage ?: "Google Sign-In failed."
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
                    text = if (isBusy) "Signing in..." else "G",
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF4285F4)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isBusy) "Connecting to Google..." else "Sign in with Google",
                    fontWeight = FontWeight.Bold
                )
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
