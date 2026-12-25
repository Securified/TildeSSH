package io.github.tildessh.ui.terminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalClipboardTest {
    @Test fun aFullHistoryOfOrdinaryLinesFits() = assertTrue(fitsClipboard(("x".repeat(80) + "\n").repeat(5_000)))

    /** Android crashes the app over a clip of about 1 MB. */
    @Test fun tooManyBytesDoNot() {
        assertTrue(fitsClipboard("\u4E00".repeat(150_000)))
        assertFalse(fitsClipboard("\u4E00".repeat(200_000)))
    }
}
