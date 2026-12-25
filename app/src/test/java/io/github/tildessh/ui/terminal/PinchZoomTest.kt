package io.github.tildessh.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class PinchZoomTest {
    @Test fun zoomScalesTheSize() = assertEquals(19.5f, zoomedFontSize(13f, 1.5f), 0.001f)

    @Test fun zoomStaysInTheSettingsRange() {
        assertEquals(28f, zoomedFontSize(20f, 10f), 0f)
        assertEquals(8f, zoomedFontSize(13f, 0.01f), 0f)
    }
}
