package com.aegis.coldwallet

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.aegis.coldwallet.ui.ColdGoogleSignInGate
import com.aegis.coldwallet.ui.ColdWalletApp
import com.aegis.coldwallet.ui.ColdWalletViewModel
import com.aegis.wallet.ui.theme.AegisWalletTheme

class MainActivity : ComponentActivity() {
    private val viewModel: ColdWalletViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Always prevent screenshots, screen recording, and recents thumbnail leakage on the Cold Vault
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        setContent {
            AegisWalletTheme {
                ColdGoogleSignInGate {
                    ColdWalletApp(viewModel = viewModel)
                }
            }
        }
    }
}
