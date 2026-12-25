package io.github.tildessh.ui.terminal

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Test

class CellRendererTest {
    @Test fun boldTextSettingMakesTextHeavier() {
        assertEquals(400, fontWeight(bold = false, adjustment = 0))
        assertEquals(700, fontWeight(bold = false, adjustment = 300))
        assertEquals(1000, fontWeight(bold = true, adjustment = 300))
        assertEquals(700, fontWeight(bold = true, adjustment = Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED))
    }
}
