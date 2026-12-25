package io.github.tildessh.ui.terminal

import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import io.github.tildessh.core.terminal.CellColor
import io.github.tildessh.core.terminal.CellStyle
import io.github.tildessh.ui.theme.NeutralDarkColors
import io.github.tildessh.ui.theme.NeutralLightColors
import io.github.tildessh.ui.theme.withPureBlack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalPaletteTest {
    private val schemes = mapOf(
        "light" to NeutralLightColors,
        "dark" to NeutralDarkColors,
        "pure black" to NeutralDarkColors.withPureBlack(),
    )

    private fun ColorScheme.palette() = TerminalPalette(this, TextSelectionColors(primary, primary.copy(alpha = 0.4f)))

    private fun style(foreground: CellColor = CellColor.DEFAULT, background: CellColor = CellColor.DEFAULT) =
        CellStyle.DEFAULT.withForeground(foreground).withBackground(background)

    private fun opaque(rgb: Int) = 0xFF shl 24 or rgb

    @Test fun defaultsAreTheThemes() = schemes.forEach { (name, scheme) ->
        val palette = scheme.palette().apply { resolve(CellStyle.DEFAULT) }
        assertEquals(name, scheme.onSurface.toArgb(), palette.text)
        assertEquals(name, scheme.surface.toArgb(), palette.background)
        palette.resolve(CellStyle.DEFAULT.with(CellStyle.INVERSE))
        assertEquals(name, scheme.surface.toArgb(), palette.text)
        assertEquals(name, scheme.onSurface.toArgb(), palette.background)
    }

    @Test fun themeColorsAreReadableOnEachOther() = schemes.forEach { (name, scheme) ->
        val palette = scheme.palette()
        val colors = listOf(CellColor.DEFAULT) + (0..15).map(CellColor::palette)
        for (ink in colors) for (paper in colors) for (inverse in listOf(false, true)) {
            val style = style(ink, paper)
            palette.resolve(if (inverse) style.with(CellStyle.INVERSE) else style)
            assertTrue("$name ${ink.bits} on ${paper.bits}", contrast(palette.text, palette.background) >= MIN_CONTRAST)
        }
    }

    /** On the page itself, colors 1-6 and 9-14 are shown as they are. */
    @Test fun huesAreNotReplacedOnThePage() = schemes.forEach { (name, scheme) ->
        val palette = scheme.palette()
        for (i in (1..6) + (9..14)) {
            palette.resolve(style(CellColor.palette(i)))
            assertEquals("$name $i", palette.picture, palette.text)
        }
    }

    @Test fun exactColorsAreUsedAsSent() {
        val palette = NeutralDarkColors.palette()
        palette.resolve(style(CellColor.rgb(0x10, 0x20, 0x30), CellColor.rgb(0x11, 0x21, 0x31)))
        assertEquals(opaque(0x102030), palette.text)
        assertEquals(opaque(0x112131), palette.background)
        palette.resolve(style(CellColor.palette(16)))
        assertEquals(opaque(0x000000), palette.text)
    }

    /** The selection changes the background, so the text color has to be chosen again. */
    @Test fun selectedTextIsReadable() = schemes.forEach { (name, scheme) ->
        val palette = scheme.palette()
        palette.resolve(style(CellColor.palette(1)).with(CellStyle.DIM), selected = true)
        assertEquals(name, scheme.onSurface.toArgb(), palette.text)
        assertNotEquals(name, scheme.surface.toArgb(), palette.background)
        // No text color reaches 4.5 on every gray.
        val colors = listOf(CellColor.DEFAULT) + (0..255).map(CellColor::palette)
        for (ink in listOf(CellColor.DEFAULT, CellColor.palette(4))) for (paper in colors) {
            palette.resolve(style(ink, paper), selected = true)
            assertTrue("$name ${ink.bits} on ${paper.bits}", contrast(palette.text, palette.background) >= 3.7f)
        }
    }

    @Test fun picturesKeepTheirColor() {
        val palette = NeutralDarkColors.palette().apply { resolve(style(CellColor.palette(0))) }
        assertEquals(opaque(0x1E1E1E), palette.picture)
        assertNotEquals(palette.picture, palette.text)
    }

    @Test fun dimGoesTowardTheBackground() {
        val palette = NeutralDarkColors.palette()
        palette.resolve(style(CellColor.rgb(90, 60, 30), CellColor.rgb(0, 0, 0)).with(CellStyle.DIM))
        assertEquals(opaque(0x3C2814), palette.text)
    }

    @Test fun xtermsCubeAndGrays() {
        assertEquals(0x000000, xtermColor(16))
        assertEquals(0x0000FF, xtermColor(21))
        assertEquals(0x5F87AF, xtermColor(67))
        assertEquals(0xFFFFFF, xtermColor(231))
        assertEquals(0x080808, xtermColor(232))
        assertEquals(0xEEEEEE, xtermColor(255))
    }

    @Test fun contrastIsWcags() {
        assertEquals(21f, contrast(opaque(0xFFFFFF), opaque(0)), 0.01f)
        assertEquals(4.54f, contrast(opaque(0x767676), opaque(0xFFFFFF)), 0.01f)
    }
}
