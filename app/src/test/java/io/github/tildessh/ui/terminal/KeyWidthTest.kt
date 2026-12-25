package io.github.tildessh.ui.terminal

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyWidthTest {
    /** At one pixel per dp, so the numbers read as dp. */
    private fun width(available: Int, fontScale: Float) =
        Density(1f).keyWidth(available, KEYS, (LABEL * fontScale).toInt())

    @Test fun normalFont() {
        assertEquals(48, width(320, 1f)) // 6 keys and part of the 7th
        assertEquals(46, width(360, 1f)) // 7 and part of the 8th
        assertEquals(47, width(411, 1f)) // 8 and part of the 9th
        assertEquals(54, width(600, 1f)) // all 11
        assertEquals(76, width(840, 1f))
    }

    @Test fun largeFont() {
        assertEquals(56, width(320, 1.3f))
        assertEquals(54, width(360, 1.3f))
        assertEquals(53, width(411, 1.3f))
        assertEquals(54, width(600, 1.3f))
        assertEquals(76, width(840, 1.3f))
    }

    @Test fun largestFont() {
        assertEquals(87, width(320, 2f))
        assertEquals(77, width(360, 2f))
        assertEquals(72, width(411, 2f))
        assertEquals(78, width(600, 2f))
        assertEquals(76, width(840, 2f))
    }

    @Test fun labelsFitAndTheRowFillsOrShowsPartOfAKey() {
        for (dp in listOf(320, 360, 411, 600, 840)) {
            for (fontScale in listOf(1f, 1.3f, 2f)) {
                val available = (dp * DENSITY).toInt()
                val label = (LABEL * fontScale * DENSITY).toInt()
                val width = Density(DENSITY).keyWidth(available, KEYS, label)
                val case = "$dp dp at font scale $fontScale: $width px"
                assertTrue(case, width >= label)
                if (width * KEYS <= available) {
                    assertTrue(case, available - width * KEYS < KEYS)
                } else {
                    val shown = (available % width).toFloat() / width
                    assertTrue("$case, $shown of the next key", shown in 0.5f..0.8f)
                }
            }
        }
    }

    @Test fun aTinyWindowStillFitsTheLabel() = assertEquals(LABEL * 4 + 16, width(150, 4f))

    private companion object {
        const val KEYS = 11
        const val DENSITY = 2.625f

        /** A little over the width of "Ctrl" in dp. */
        const val LABEL = 27
    }
}
