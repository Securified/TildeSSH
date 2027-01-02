package app.carrotssh.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.carrotssh.data.ThemeMode

/** Same as Material's defaults, spelled out so an update can't change them. */
private val CarrotShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** [pureBlack] makes dark-mode backgrounds true black for OLED screens. */
@Composable
fun CarrotTheme(mode: ThemeMode, dynamicColor: Boolean, pureBlack: Boolean, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val base = when {
        dynamicColor && dark -> dynamicDarkColorScheme(context)
        dynamicColor -> dynamicLightColorScheme(context)
        dark -> NeutralDarkColors
        else -> NeutralLightColors
    }
    val scheme = if (dark && pureBlack) base.withPureBlack() else base
    CompositionLocalProvider(LocalAppDynamicColor provides dynamicColor) {
        MaterialTheme(colorScheme = scheme, shapes = CarrotShapes, content = content)
    }
}

/** Containers are darkened rather than fixed grays, so they keep the dynamic color tint. */
internal fun ColorScheme.withPureBlack() = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = surfaceContainerLow.dimmed(PURE_BLACK_KEEP),
    surfaceContainer = surfaceContainer.dimmed(PURE_BLACK_KEEP),
    surfaceContainerHigh = surfaceContainerHigh.dimmed(PURE_BLACK_KEEP),
    surfaceContainerHighest = surfaceContainerHighest.dimmed(PURE_BLACK_KEEP),
    surfaceBright = surfaceBright.dimmed(PURE_BLACK_KEEP),
)

/** How much of each container's brightness pure black keeps. */
internal const val PURE_BLACK_KEEP = 0.7f

internal fun Color.dimmed(keep: Float) = Color(red * keep, green * keep, blue * keep, alpha)

/** The same for every wallpaper, so they keep their meaning. */
val ColorScheme.good: Color get() = if (isDark()) Color(0xFF8FBF9A) else Color(0xFF3F6B4A)
val ColorScheme.caution: Color get() = if (isDark()) Color(0xFFCDB26A) else Color(0xFF735B18)

val LocalAppDynamicColor = staticCompositionLocalOf { false }

/** The in-app carrot follows dynamic color when it is on; otherwise it keeps the fixed Carrot colors. */
internal fun carrotColors(scheme: ColorScheme, dynamic: Boolean): Pair<Color, Color> {
    if (dynamic) return scheme.primary to scheme.tertiary
    val leaf = if (scheme.isDark()) Color(0xFF7FBF6A) else Color(0xFF3F7D3A)
    return Color(0xFFEC7F37) to leaf
}

fun ColorScheme.isDark(): Boolean = background.luminance() < 0.5f

fun terminalTextStyle(fontSizeSp: Int) = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = fontSizeSp.sp,
    lineHeight = (fontSizeSp * 1.3f).sp,
)
