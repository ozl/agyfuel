package com.example.antigravitylimits.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val DarkColorScheme = darkColorScheme(
    primary = AgyGreenDark,
    onPrimary = Color(0xFF022C19),
    primaryContainer = AgyGreenContainerDark,
    onPrimaryContainer = AgyGreenDark,
    secondary = CodexNeonBlue,
    onSecondary = CodexNeonBlueButtonText,
    secondaryContainer = CodexNeonBlueContainer,
    onSecondaryContainer = CodexNeonBlue,
    background = Color(0xFF0B0F17),
    onBackground = Color(0xFFE2E8F0),
    surface = Color(0xFF131B2A),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8)
)

val LightColorScheme = lightColorScheme(
    primary = AgyGreenLight,
    onPrimary = Color.White,
    primaryContainer = AgyGreenContainerLight,
    onPrimaryContainer = AgyGreenLight,
    secondary = CodexBlueLight,
    onSecondary = Color.White,
    secondaryContainer = CodexBlueContainerLight,
    onSecondaryContainer = CodexBlueDark,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF64748B)
)

@Composable
fun AntigravityLimitsTheme(
    themeMode: com.example.antigravitylimits.data.model.ThemeMode = com.example.antigravitylimits.data.model.ThemeMode.AUTOMATIC,
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        com.example.antigravitylimits.data.model.ThemeMode.DARK -> true
        com.example.antigravitylimits.data.model.ThemeMode.LIGHT -> false
        com.example.antigravitylimits.data.model.ThemeMode.AUTOMATIC -> darkTheme
    }

    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            isDark -> DarkColorScheme
            else -> LightColorScheme
        }

    MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
