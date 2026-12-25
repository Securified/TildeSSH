package io.github.tildessh.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PureBlackTest {
    /** Green-tinted, as Material You can be. */
    private val base = darkColorScheme(
        surfaceContainerLow = Color(0xFF1A1D19),
        surfaceContainer = Color(0xFF1E211D),
        surfaceContainerHigh = Color(0xFF282B27),
        surfaceContainerHighest = Color(0xFF333631),
        surfaceBright = Color(0xFF373A35),
    )
    private val pure = base.withPureBlack()

    @Test fun pageIsBlack() {
        listOf(pure.background, pure.surface, pure.surfaceDim, pure.surfaceContainerLowest).forEach { assertEquals(Color.Black, it) }
    }

    @Test fun containersStepUpFromBlack() {
        val ladder = listOf(
            pure.surfaceContainerLow,
            pure.surfaceContainer,
            pure.surfaceContainerHigh,
            pure.surfaceContainerHighest,
            pure.surfaceBright,
        ).map { it.green }
        assertTrue("sheet too close to black: ${ladder[0]}", ladder[0] > 0.06f)
        assertTrue("not ascending: $ladder", ladder.zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun neutralContainersStepUpFromBlack() {
        val neutral = NeutralDarkColors.withPureBlack()
        assertEquals(Color.Black, neutral.surface)
        val ladder = listOf(
            neutral.surfaceContainerLow,
            neutral.surfaceContainer,
            neutral.surfaceContainerHigh,
            neutral.surfaceContainerHighest,
            neutral.surfaceBright,
        ).map { it.red }
        assertTrue("sheet too close to black: ${ladder[0]}", ladder[0] > 0.06f)
        assertTrue("not ascending: $ladder", ladder.zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun containersAreDarkerThanBase() {
        assertTrue(pure.surfaceContainerHigh.green < base.surfaceContainerHigh.green)
    }

    @Test fun containersKeepTheirTint() {
        val before = base.surfaceContainerHigh
        val after = pure.surfaceContainerHigh
        assertTrue(after.green > after.red && after.green > after.blue)
        assertEquals(before.red / before.green, after.red / after.green, 0.03f)
        assertEquals(before.blue / before.green, after.blue / after.green, 0.03f)
    }

    @Test fun darknessFollowsTheColors() {
        assertTrue(base.isDark())
        assertTrue(pure.isDark())
        assertFalse(lightColorScheme().isDark())
    }

    @Test fun dimmedKeepsAlpha() = assertEquals(0.5f, Color(0x80FFFFFF).dimmed(PURE_BLACK_KEEP).alpha, 0.01f)

    @Test fun otherRolesUnchanged() {
        assertEquals(base.inverseSurface, pure.inverseSurface)
        assertEquals(base.primary, pure.primary)
        assertEquals(base.scrim, pure.scrim)
    }
}
