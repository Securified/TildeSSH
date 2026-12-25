package io.github.tildessh.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyEncoderTest {
    @Test fun ctrlLetters() {
        assertEquals("\u0003", KeyEncoder.ctrl('c'))
        assertEquals("\u0003", KeyEncoder.ctrl('C'))
        assertEquals("\u0004", KeyEncoder.ctrl('d'))
        assertEquals("\u001A", KeyEncoder.ctrl('z'))
        assertEquals("\u0012", KeyEncoder.ctrl('r'))
    }

    @Test fun ctrlSpecials() {
        assertEquals("\u0000", KeyEncoder.ctrl(' '))
        assertEquals("\u001B", KeyEncoder.ctrl('['))
        assertEquals("\u001F", KeyEncoder.ctrl('_'))
        assertEquals("\u001F", KeyEncoder.ctrl('/')) // nano: go to line
        assertEquals("\u0000", KeyEncoder.ctrl('@'))
        assertEquals("\u007F", KeyEncoder.ctrl('?'))
        for (c in "`{|}~\u00E91") assertNull("$c", KeyEncoder.ctrl(c))
    }

    @Test fun typedWithModifiers() {
        assertEquals("a", KeyEncoder.typed("a", ctrl = false, alt = false))
        assertEquals("\u0001", KeyEncoder.typed("a", ctrl = true, alt = false))
        assertEquals("\u001Bb", KeyEncoder.typed("b", ctrl = false, alt = true))
        assertEquals("\u001B\u0001", KeyEncoder.typed("a", ctrl = true, alt = true))
        assertEquals("1", KeyEncoder.typed("1", ctrl = true, alt = false))
        // Ctrl doesn't apply to multi-character input (e.g. a gesture-typed word).
        assertEquals("hello", KeyEncoder.typed("hello", ctrl = true, alt = false))
    }

    private fun encode(key: TerminalKey, modifiers: String = "", application: Boolean = false) = KeyEncoder.encode(
        key, shift = 's' in modifiers, ctrl = 'c' in modifiers, alt = 'a' in modifiers, applicationCursor = application,
    ).replace("\u001B", "^")

    @Test fun cursorKeysFollowTheMode() {
        val finals = mapOf(
            TerminalKey.UP to 'A', TerminalKey.DOWN to 'B', TerminalKey.RIGHT to 'C', TerminalKey.LEFT to 'D',
            TerminalKey.HOME to 'H', TerminalKey.END to 'F',
        )
        for ((key, final) in finals) {
            assertEquals("^[$final", encode(key))
            assertEquals("^O$final", encode(key, application = true))
            for (application in listOf(false, true)) {
                assertEquals("^[1;2$final", encode(key, "s", application))
                assertEquals("^[1;3$final", encode(key, "a", application))
                assertEquals("^[1;5$final", encode(key, "c", application))
                assertEquals("^[1;8$final", encode(key, "sca", application))
            }
        }
    }

    @Test fun editingKeys() {
        for ((key, number) in mapOf(TerminalKey.DELETE to 3, TerminalKey.PAGE_UP to 5, TerminalKey.PAGE_DOWN to 6)) {
            assertEquals("^[$number~", encode(key))
            assertEquals("^[$number~", encode(key, application = true))
            assertEquals("^[$number;2~", encode(key, "s"))
            assertEquals("^[$number;5~", encode(key, "c"))
            assertEquals("^[$number;4~", encode(key, "sa"))
        }
    }

    @Test fun plainKeys() {
        val sent = mapOf(
            TerminalKey.ENTER to "\r", TerminalKey.BACKSPACE to "\u007F", TerminalKey.TAB to "\t", TerminalKey.ESCAPE to "^",
        )
        for ((key, text) in sent) {
            assertEquals(text, encode(key))
            assertEquals(text, encode(key, "c", application = true))
            assertEquals("^$text", encode(key, "a"))
            assertEquals(if (key == TerminalKey.TAB) "^[Z" else text, encode(key, "s"))
        }
        assertEquals("^^[Z", encode(TerminalKey.TAB, "sa"))
    }

    @Test fun ctrlIsUsedWhereItCounts() {
        for (key in TerminalKey.entries) assertEquals("$key", encode(key) != encode(key, "c"), KeyEncoder.usesCtrl(key))
    }
}
