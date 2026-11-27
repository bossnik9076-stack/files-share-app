package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = VaultCyan,
    onPrimary = Color(0xFF002420),
    primaryContainer = VaultCyanContainerDark,
    onPrimaryContainer = Color(0xFF9BF6E9),
    secondary = VaultBlueAccent,
    onSecondary = Color(0xFF001C3A),
    secondaryContainer = VaultBlueContainerDark,
    onSecondaryContainer = Color(0xFFD2E4FF),
    tertiary = VaultAmber,
    onTertiary = Color(0xFF2B1A00),
    tertiaryContainer = VaultAmberContainerDark,
    onTertiaryContainer = Color(0xFFFFDFB0),
    error = VaultRed,
    onError = Color(0xFF3E000C),
    errorContainer = VaultRedContainerDark,
    onErrorContainer = Color(0xFFFFDADE),
    background = VaultBgDark,
    onBackground = VaultTextPrimaryDark,
    surface = VaultSurfaceDark,
    onSurface = VaultTextPrimaryDark,
    surfaceVariant = VaultSurfaceVariantDark,
    onSurfaceVariant = VaultTextSecondaryDark,
    surfaceContainerHigh = VaultSurfaceHighDark,
    outline = VaultOutlineDark,
    outlineVariant = Color(0xFF1D2C44)
)

private val LightColorScheme = lightColorScheme(
    primary = VaultTealLight,
    onPrimary = Color.White,
    primaryContainer = VaultTealContainerLight,
    onPrimaryContainer = Color(0xFF002B26),
    secondary = VaultNavyLight,
    onSecondary = Color.White,
    secondaryContainer = VaultNavyContainerLight,
    onSecondaryContainer = Color(0xFF0D213F),
    tertiary = VaultAmberLight,
    onTertiary = Color.White,
    tertiaryContainer = VaultAmberContainerLight,
    onTertiaryContainer = Color(0xFF361F00),
    error = VaultRedLight,
    onError = Color.White,
    errorContainer = VaultRedContainerLight,
    onErrorContainer = Color(0xFF410009),
    background = VaultBgLight,
    onBackground = VaultTextPrimaryLight,
    surface = VaultSurfaceLight,
    onSurface = VaultTextPrimaryLight,
    surfaceVariant = VaultSurfaceVariantLight,
    onSurfaceVariant = VaultTextSecondaryLight,
    surfaceContainerHigh = VaultSurfaceHighLight,
    outline = VaultOutlineLight,
    outlineVariant = Color(0xFFD5E1EE)
)

val SyncVaultShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SyncVaultTheme(
    darkTheme: Boolean = true,
    followSystemTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val useDark = if (followSystemTheme) isSystemInDarkTheme() else darkTheme
    val colorScheme = if (useDark) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = SyncVaultShapes,
        content = content
    )
}
