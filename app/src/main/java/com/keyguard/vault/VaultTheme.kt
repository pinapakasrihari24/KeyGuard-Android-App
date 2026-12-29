package com.keyguard.vault

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object VaultColors {
    val NavyDeep = Color(0xFF070B18)
    val NavySurface = Color(0xFF0E1629)
    val NavyCard = Color(0xFF141F38)
    val NavyElevated = Color(0xFF1C2B4D)
    val BorderNavy = Color(0xFF283A63)

    val PurplePrimary = Color(0xFF8B5CF6)
    val PurpleLight = Color(0xFFA78BFA)
    val PurpleDeep = Color(0xFF4C1D95)

    val TealPrimary = Color(0xFF2DD4BF)
    val TealDeep = Color(0xFF0F766E)

    val EmeraldSecure = Color(0xFF10B981)
    val AmberWarn = Color(0xFFF59E0B)
    val CrimsonAlert = Color(0xFFEF4444)

    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
}

private val NavyPurpleTealColorScheme = darkColorScheme(
    primary = VaultColors.TealPrimary,
    onPrimary = Color(0xFF04201E),
    primaryContainer = Color(0xFF11393B),
    onPrimaryContainer = Color(0xFF99F6E4),
    secondary = VaultColors.PurplePrimary,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF2E1A5E),
    onSecondaryContainer = Color(0xFFDDD6FE),
    tertiary = VaultColors.PurpleLight,
    background = VaultColors.NavyDeep,
    onBackground = VaultColors.TextPrimary,
    surface = VaultColors.NavySurface,
    onSurface = VaultColors.TextPrimary,
    surfaceVariant = VaultColors.NavyCard,
    onSurfaceVariant = VaultColors.TextSecondary,
    outline = VaultColors.BorderNavy,
    error = VaultColors.CrimsonAlert
)

@Composable
fun KeyGuardVaultTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NavyPurpleTealColorScheme, content = content)
}
