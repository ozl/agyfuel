package com.example.antigravitylimits.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Purple80 = Color(0xFFD0BCFF)
val PurpleGrey80 = Color(0xFFCCC2DC)
val Pink80 = Color(0xFFEFB8C8)

val Purple40 = Color(0xFF6650a4)
val PurpleGrey40 = Color(0xFF625b71)
val Pink40 = Color(0xFF7D5260)

// --- Antigravity (AGY) Dynamic Palette ---
// Dark Mode: High-visibility vibrant green
val AgyGreenDark = Color(0xFF00E676)
val AgyGreenSecondaryDark = Color(0xFF14B8A6)
val AgyGreenTrackDark = Color(0x3300E676)
val AgyGreenContainerDark = Color(0x2600E676)

// Light Mode: High-contrast rich emerald green
val AgyGreenLight = Color(0xFF059669)
val AgyGreenSecondaryLight = Color(0xFF0D9488)
val AgyGreenTrackLight = Color(0x26059669)
val AgyGreenContainerLight = Color(0x1A059669)

// --- CODEX Dynamic Palette ---
// Dark Mode: Neon Blue
val CodexNeonBlue = Color(0xFF00E5FF)
val CodexNeonBlueDark = Color(0xFF0284C7)
val CodexNeonBlueLight = Color(0xFF7DD3FC)
val CodexNeonBlueSecondary = Color(0xFF38BDF8)
val CodexNeonBlueBg = Color(0xFF081A29)
val CodexNeonBlueContainer = Color(0x3300E5FF)
val CodexOnNeonBlue = Color(0xFFF0F9FF)
val CodexNeonBlueButtonText = Color(0xFF051B2C)

// Light Mode: Vibrant Deep Blue / Azure
val CodexBlueLight = Color(0xFF0284C7)
val CodexBlueDark = Color(0xFF0369A1)
val CodexBlueLightSecondary = Color(0xFF0EA5E9)
val CodexBlueBgLight = Color(0xFFF0F9FF)
val CodexBlueContainerLight = Color(0x260284C7)
val CodexOnBlueLight = Color(0xFF0C4A6E)
val CodexBlueButtonText = Color(0xFFFFFFFF)

// Backwards-compatible aliases dynamically mapped
val CodexAmber = CodexNeonBlue
val CodexAmberDark = CodexNeonBlueDark
val CodexAmberLight = CodexNeonBlueLight
val CodexOrange = CodexNeonBlueSecondary
val CodexAmberBg = CodexNeonBlueBg
val CodexAmberContainer = CodexNeonBlueContainer
val CodexOnAmber = CodexOnNeonBlue

// --- Adaptive Composable Helpers ---

@Composable
fun agyPrimaryColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) AgyGreenDark else AgyGreenLight

@Composable
fun agySecondaryColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) AgyGreenSecondaryDark else AgyGreenSecondaryLight

@Composable
fun agyTrackColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) AgyGreenTrackDark else AgyGreenTrackLight

@Composable
fun agyContainerColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) AgyGreenContainerDark else AgyGreenContainerLight

@Composable
fun codexPrimaryColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) CodexNeonBlue else CodexBlueLight

@Composable
fun codexSecondaryColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) CodexNeonBlueSecondary else CodexBlueLightSecondary

@Composable
fun codexDarkColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) CodexNeonBlueDark else CodexBlueDark

@Composable
fun codexCardBgColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) CodexNeonBlueBg else CodexBlueBgLight

@Composable
fun codexContainerColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) CodexNeonBlueContainer else CodexBlueContainerLight

@Composable
fun codexButtonTextColor(isDark: Boolean = isSystemInDarkTheme()): Color =
    if (isDark) CodexNeonBlueButtonText else CodexBlueButtonText
