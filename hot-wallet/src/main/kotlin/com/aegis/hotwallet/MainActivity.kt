package com.aegis.hotwallet

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.aegis.hotwallet.ui.HotGoogleSignInGate
import com.aegis.hotwallet.ui.HotWalletApp
import com.aegis.hotwallet.ui.HotWalletViewModel
import com.aegis.wallet.ui.theme.AegisWalletTheme

class MainActivity : ComponentActivity() {
    private val viewModel: HotWalletViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AegisWalletTheme {
                HotGoogleSignInGate {
                    HotWalletApp(
                        viewModel = viewModel,
                        onSecureScreenChanged = { secure ->
                            if (secure) {
                                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            } else {
                                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            }
                        }
                    )
                }
            }
        }
    }
}
