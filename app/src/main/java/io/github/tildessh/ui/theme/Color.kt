package io.github.tildessh.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Neutral grays named by Material tone (CIE L*).
private val N0 = Color(0xFF000000)
private val N4 = Color(0xFF0E0E0E)
private val N6 = Color(0xFF131313)
private val N10 = Color(0xFF1B1B1B)
private val N12 = Color(0xFF1F1F1F)
private val N17 = Color(0xFF2A2A2A) // icon background
private val N20 = Color(0xFF303030)
private val N22 = Color(0xFF353535)
private val N24 = Color(0xFF393939)
private val N25 = Color(0xFF3B3B3B)
private val N30 = Color(0xFF474747)
private val N35 = Color(0xFF525252)
private val N40 = Color(0xFF5E5E5E)
private val N50 = Color(0xFF777777)
private val N60 = Color(0xFF919191)
private val N80 = Color(0xFFC6C6C6)
private val N87 = Color(0xFFDADADA)
private val N90 = Color(0xFFE2E2E2)
private val N92 = Color(0xFFE8E8E8)
private val N94 = Color(0xFFEEEEEE)
private val N95 = Color(0xFFF1F1F1)
private val N96 = Color(0xFFF3F3F3)
private val N98 = Color(0xFFF9F9F9)
private val N100 = Color(0xFFFFFFFF)
private val IconForeground = Color(0xFFF5F5F5)

// Used without dynamic color: M3 tones in gray, except the error reds. secondaryContainer is stronger so the
// current tab stands out, and tertiary (connecting) is kept apart from outline (disconnected).

internal val NeutralDarkColors = darkColorScheme(
    primary = IconForeground,
    onPrimary = N17,
    primaryContainer = N30,
    onPrimaryContainer = N90,
    inversePrimary = N40,
    secondary = N80,
    onSecondary = N20,
    secondaryContainer = N35,
    onSecondaryContainer = N90,
    tertiary = N90,
    onTertiary = N10,
    tertiaryContainer = N30,
    onTertiaryContainer = N90,
    background = N6,
    onBackground = N90,
    surface = N6,
    onSurface = N90,
    surfaceVariant = N30,
    onSurfaceVariant = N80,
    inverseSurface = N90,
    inverseOnSurface = N20,
    outline = N60,
    outlineVariant = N30,
    scrim = N0,
    surfaceBright = N24,
    surfaceDim = N6,
    surfaceContainerLowest = N4,
    surfaceContainerLow = N10,
    surfaceContainer = N12,
    surfaceContainerHigh = N17,
    surfaceContainerHighest = N22,
)

internal val NeutralLightColors = lightColorScheme(
    primary = N17,
    onPrimary = IconForeground,
    primaryContainer = N90,
    onPrimaryContainer = N10,
    inversePrimary = N80,
    secondary = N40,
    onSecondary = N100,
    secondaryContainer = N80,
    onSecondaryContainer = N10,
    tertiary = N25,
    onTertiary = N100,
    tertiaryContainer = N90,
    onTertiaryContainer = N10,
    background = N98,
    onBackground = N10,
    surface = N98,
    onSurface = N10,
    surfaceVariant = N90,
    onSurfaceVariant = N30,
    inverseSurface = N20,
    inverseOnSurface = N95,
    outline = N50,
    outlineVariant = N80,
    scrim = N0,
    surfaceBright = N98,
    surfaceDim = N87,
    surfaceContainerLowest = N100,
    surfaceContainerLow = N96,
    surfaceContainer = N94,
    surfaceContainerHigh = N92,
    surfaceContainerHighest = N90,
)
