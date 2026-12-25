package io.github.tildessh.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min

class NeutralColorsTest {
    private val schemes = mapOf(
        "light" to NeutralLightColors,
        "dark" to NeutralDarkColors,
        "pure black" to NeutralDarkColors.withPureBlack(),
    )

    private fun ColorScheme.neutralRoles() = mapOf(
        "primary" to primary, "onPrimary" to onPrimary,
        "primaryContainer" to primaryContainer, "onPrimaryContainer" to onPrimaryContainer,
        "inversePrimary" to inversePrimary,
        "secondary" to secondary, "onSecondary" to onSecondary,
        "secondaryContainer" to secondaryContainer, "onSecondaryContainer" to onSecondaryContainer,
        "tertiary" to tertiary, "onTertiary" to onTertiary,
        "tertiaryContainer" to tertiaryContainer, "onTertiaryContainer" to onTertiaryContainer,
        "background" to background, "onBackground" to onBackground,
        "surface" to surface, "onSurface" to onSurface,
        "surfaceVariant" to surfaceVariant, "onSurfaceVariant" to onSurfaceVariant,
        "surfaceTint" to surfaceTint,
        "inverseSurface" to inverseSurface, "inverseOnSurface" to inverseOnSurface,
        "outline" to outline, "outlineVariant" to outlineVariant, "scrim" to scrim,
        "surfaceBright" to surfaceBright, "surfaceDim" to surfaceDim,
        "surfaceContainerLowest" to surfaceContainerLowest, "surfaceContainerLow" to surfaceContainerLow,
        "surfaceContainer" to surfaceContainer, "surfaceContainerHigh" to surfaceContainerHigh,
        "surfaceContainerHighest" to surfaceContainerHighest,
    )

    private fun ColorScheme.textPairs() = mapOf(
        "onPrimary/primary" to (onPrimary to primary),
        "onPrimaryContainer/primaryContainer" to (onPrimaryContainer to primaryContainer),
        "onSecondary/secondary" to (onSecondary to secondary),
        "onSecondaryContainer/secondaryContainer" to (onSecondaryContainer to secondaryContainer),
        "onTertiary/tertiary" to (onTertiary to tertiary),
        "onTertiaryContainer/tertiaryContainer" to (onTertiaryContainer to tertiaryContainer),
        "onBackground/background" to (onBackground to background),
        "onSurface/surface" to (onSurface to surface),
        "onSurface/surfaceContainerHighest" to (onSurface to surfaceContainerHighest),
        "onSurfaceVariant/surface" to (onSurfaceVariant to surface),
        "onSurfaceVariant/surfaceContainerHighest" to (onSurfaceVariant to surfaceContainerHighest),
        "onSurfaceVariant/surfaceVariant" to (onSurfaceVariant to surfaceVariant),
        "inverseOnSurface/inverseSurface" to (inverseOnSurface to inverseSurface),
        "inversePrimary/inverseSurface" to (inversePrimary to inverseSurface),
        "primary/surface" to (primary to surface),
        "primary/surfaceContainer" to (primary to surfaceContainer),
        "onError/error" to (onError to error),
        "onErrorContainer/errorContainer" to (onErrorContainer to errorContainer),
    )

    @Test fun onlyErrorRolesHaveColor() {
        schemes.forEach { (name, scheme) ->
            scheme.neutralRoles().forEach { (role, c) ->
                assertTrue("$name $role is not gray: $c", abs(c.red - c.green) < 0.01f && abs(c.green - c.blue) < 0.01f)
            }
        }
    }

    @Test fun errorStaysStandardRed() {
        assertEquals(lightColorScheme().error, NeutralLightColors.error)
        assertEquals(lightColorScheme().errorContainer, NeutralLightColors.errorContainer)
        assertEquals(darkColorScheme().error, NeutralDarkColors.error)
        assertEquals(darkColorScheme().errorContainer, NeutralDarkColors.errorContainer)
    }

    @Test fun textMeetsAaContrast() {
        schemes.forEach { (name, scheme) ->
            scheme.textPairs().forEach { (pair, colors) ->
                val ratio = contrast(colors.first, colors.second)
                assertTrue("$name $pair contrast $ratio", ratio >= 4.5)
            }
        }
    }

    /** The app icon's colors. */
    @Test fun accentIsTheIconPair() {
        val white = Color(0xFFF5F5F5)
        val charcoal = Color(0xFF2A2A2A)
        assertEquals(white, NeutralDarkColors.primary)
        assertEquals(charcoal, NeutralDarkColors.onPrimary)
        assertEquals(charcoal, NeutralLightColors.primary)
        assertEquals(white, NeutralLightColors.onPrimary)
    }

    /** Material 3's tone steps, less rounding. */
    @Test fun surfaceLadderStepsAreDistinct() {
        fun ColorScheme.ladder() = listOf(
            surfaceContainerLowest, surfaceContainerLow, surfaceContainer, surfaceContainerHigh, surfaceContainerHighest,
        ).map { lstar(it) }
        val dark = NeutralDarkColors.ladder()
        val light = NeutralLightColors.ladder()
        assertTrue("dark not ascending: $dark", dark.zipWithNext().all { (a, b) -> b - a >= 1.5 })
        assertTrue("light not descending: $light", light.zipWithNext().all { (a, b) -> a - b >= 1.5 })
        listOf(NeutralDarkColors, NeutralLightColors).forEach {
            assertTrue(abs(lstar(it.surfaceContainer) - lstar(it.surface)) >= 3.5)
            assertTrue(abs(lstar(it.surfaceContainerHigh) - lstar(it.surface)) >= 5.5)
        }
    }

    /** The current session's tab on the session bar. */
    @Test fun selectedTabStandsOut() {
        schemes.forEach { (name, scheme) ->
            val ratio = contrast(scheme.secondaryContainer, scheme.surfaceContainer)
            assertTrue("$name selected tab contrast $ratio", ratio >= 1.3)
        }
    }

    /** The status dots must differ in brightness too. */
    @Test fun connectingDotDiffersFromDisconnected() {
        schemes.forEach { (name, scheme) ->
            val ratio = contrast(scheme.tertiary, scheme.outline)
            assertTrue("$name connecting/disconnected contrast $ratio", ratio >= 2)
        }
    }

    @Test fun darknessFollowsTheColors() {
        assertTrue(NeutralDarkColors.isDark())
        assertFalse(NeutralLightColors.isDark())
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return max(la, lb) / min(la, lb)
    }

    private fun lstar(c: Color): Double {
        val y = c.luminance().toDouble()
        return if (y > 216.0 / 24389) 116 * cbrt(y) - 16 else y * 24389 / 27
    }
}
