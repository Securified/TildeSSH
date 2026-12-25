package io.github.tildessh.ui.terminal

import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import io.github.tildessh.core.terminal.CellColor
import io.github.tildessh.core.terminal.CellStyle
import io.github.tildessh.ui.theme.isDark
import kotlin.math.pow
import kotlin.math.roundToInt

private const val OPAQUE = 0xFF shl 24

/** WCAG AA for normal text. */
internal const val MIN_CONTRAST = 4.5f

private const val DIM = 1f / 3

private val DarkColors = intArrayOf(
    0x1E1E1E, 0xFF7B72, 0x6FD08C, 0xE0B040, 0x82AAFF, 0xD59BF6, 0x4FD0DC, 0xD0D0D0,
    0x8E8E8E, 0xFFA8A0, 0x9BE8B0, 0xF5D06F, 0xADC8FF, 0xE8C4FF, 0x96EAF0, 0xFFFFFF,
)

private val LightColors = intArrayOf(
    0x1B1B1B, 0xB3261E, 0x1B6E33, 0x7A5600, 0x1D5FB8, 0x8A3A9E, 0x00677A, 0xD0D0D0,
    0x6A6A6A, 0xC6372C, 0x2A7A40, 0x866000, 0x2F6BD0, 0xA044B6, 0x00748A, 0xFFFFFF,
)

/** [resolve] sets [background], [text] and [picture] instead of returning them, since it runs for every cell drawn. */
internal class TerminalPalette(scheme: ColorScheme, selectionColors: TextSelectionColors) {
    private val defaultText = scheme.onSurface.toArgb()
    val defaultBackground = scheme.surface.toArgb()
    val cursor = scheme.primary.toArgb()
    val cursorText = scheme.onPrimary.toArgb()
    val selection = selectionColors.backgroundColor.toArgb()
    private val colors = IntArray(256) { OPAQUE or if (it < 16) (if (scheme.isDark()) DarkColors else LightColors)[it] else xtermColor(it) }

    var background = 0
        private set
    var text = 0
        private set

    /** For line and block characters. Never changed for contrast. */
    var picture = 0
        private set

    /** Theme-colored text that would be hard to read gets a default color instead, and so does all [selected] text. */
    fun resolve(style: CellStyle, selected: Boolean = false) {
        val inverse = style.inverse
        val ink = if (inverse) style.background else style.foreground
        background = if (inverse) color(style.foreground, defaultText) else color(style.background, defaultBackground)
        picture = color(ink, if (inverse) defaultBackground else defaultText)
        text = picture
        val chosenByTheme = ink.isDefault || !ink.isRgb && ink.index < 16
        if (chosenByTheme && contrast(text, background) < MIN_CONTRAST) text = defaultColorOn(background)
        if (style.dim) {
            text = mixed(text, background, DIM)
            picture = mixed(picture, background, DIM)
        }
        if (selected) {
            background = mixed(background, selection, (selection ushr 24) / 255f)
            text = defaultColorOn(background)
        }
    }

    private fun defaultColorOn(background: Int) =
        if (contrast(defaultText, background) >= contrast(defaultBackground, background)) defaultText else defaultBackground

    private fun color(color: CellColor, default: Int) = when {
        color.isDefault -> default
        color.isRgb -> OPAQUE or color.rgb
        else -> colors[color.index]
    }
}

/** Colors 16-255 as xterm has them: a 6 x 6 x 6 cube, then 24 grays. */
internal fun xtermColor(index: Int): Int {
    if (index >= 232) return (8 + 10 * (index - 232)) * 0x010101
    val i = index - 16
    return (cubeLevel(i / 36) shl 16) or (cubeLevel(i / 6 % 6) shl 8) or cubeLevel(i % 6)
}

private fun cubeLevel(step: Int) = if (step == 0) 0 else 55 + 40 * step

private fun mixed(a: Int, b: Int, part: Float): Int {
    fun channel(shift: Int): Int {
        val from = a shr shift and 0xFF
        return (from + ((b shr shift and 0xFF) - from) * part).roundToInt() shl shift
    }
    return OPAQUE or channel(16) or channel(8) or channel(0)
}

/** WCAG's contrast ratio, from 1 to 21. */
internal fun contrast(a: Int, b: Int): Float {
    val la = luminance(a) + 0.05f
    val lb = luminance(b) + 0.05f
    return if (la > lb) la / lb else lb / la
}

private fun luminance(rgb: Int) =
    0.2126f * Linear[rgb shr 16 and 0xFF] + 0.7152f * Linear[rgb shr 8 and 0xFF] + 0.0722f * Linear[rgb and 0xFF]

/** sRGB channel values as linear light. A table, because contrast is checked while drawing. */
private val Linear = FloatArray(256) {
    val c = it / 255f
    if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
}
