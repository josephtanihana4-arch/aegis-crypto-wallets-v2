package com.aegis.wallet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AegisColors {
    val ObsidianBg = Color(0xFF0A0E17)
    val SurfaceDark = Color(0xFF121826)
    val CardDark = Color(0xFF1A2234)
    val CardElevated = Color(0xFF212B40)
    val BorderSubtle = Color(0xFF2B3752)

    val TextPrimary = Color(0xFFF3F6FC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)

    // Asset & mode accents
    val BitcoinOrange = Color(0xFFF7931A)
    val SolanaMint = Color(0xFF14F195)
    val SolanaPurple = Color(0xFF9945FF)
    val ColdCyan = Color(0xFF38BDF8)
    val ColdDeepBlue = Color(0xFF0284C7)

    val SuccessGreen = Color(0xFF10B981)
    val WarningAmber = Color(0xFFF59E0B)
    val DangerRed = Color(0xFFEF4444)
}

private val HotWalletScheme = darkColorScheme(
    primary = AegisColors.BitcoinOrange,
    onPrimary = Color(0xFF120A00),
    secondary = AegisColors.SolanaMint,
    onSecondary = Color(0xFF002114),
    tertiary = AegisColors.SolanaPurple,
    background = AegisColors.ObsidianBg,
    onBackground = AegisColors.TextPrimary,
    surface = AegisColors.SurfaceDark,
    onSurface = AegisColors.TextPrimary,
    surfaceVariant = AegisColors.CardDark,
    onSurfaceVariant = AegisColors.TextSecondary,
    outline = AegisColors.BorderSubtle,
    error = AegisColors.DangerRed
)

private val ColdVaultScheme = darkColorScheme(
    primary = AegisColors.ColdCyan,
    onPrimary = Color(0xFF001C29),
    secondary = AegisColors.SuccessGreen,
    onSecondary = Color(0xFF002116),
    tertiary = AegisColors.BitcoinOrange,
    background = Color(0xFF060B12),
    onBackground = AegisColors.TextPrimary,
    surface = Color(0xFF0D1522),
    onSurface = AegisColors.TextPrimary,
    surfaceVariant = Color(0xFF142033),
    onSurfaceVariant = AegisColors.TextSecondary,
    outline = Color(0xFF1F3452),
    error = AegisColors.DangerRed
)

@Composable
fun AegisWalletTheme(
    isColdVault: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (isColdVault) ColdVaultScheme else HotWalletScheme,
        content = content
    )
}
