package io.github.tildessh.ui.terminal

import android.view.KeyEvent
import io.github.tildessh.core.terminal.TerminalKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalKeyTest {
    @Test fun keysThatAreNotText() {
        val codes = mapOf(
            KeyEvent.KEYCODE_ENTER to TerminalKey.ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER to TerminalKey.ENTER,
            KeyEvent.KEYCODE_DEL to TerminalKey.BACKSPACE,
            KeyEvent.KEYCODE_TAB to TerminalKey.TAB,
            KeyEvent.KEYCODE_ESCAPE to TerminalKey.ESCAPE,
            KeyEvent.KEYCODE_DPAD_UP to TerminalKey.UP,
            KeyEvent.KEYCODE_DPAD_DOWN to TerminalKey.DOWN,
            KeyEvent.KEYCODE_DPAD_RIGHT to TerminalKey.RIGHT,
            KeyEvent.KEYCODE_DPAD_LEFT to TerminalKey.LEFT,
            KeyEvent.KEYCODE_MOVE_HOME to TerminalKey.HOME,
            KeyEvent.KEYCODE_MOVE_END to TerminalKey.END,
            KeyEvent.KEYCODE_FORWARD_DEL to TerminalKey.DELETE,
            KeyEvent.KEYCODE_PAGE_UP to TerminalKey.PAGE_UP,
            KeyEvent.KEYCODE_PAGE_DOWN to TerminalKey.PAGE_DOWN,
        )
        codes.forEach { (code, key) -> assertEquals(key, terminalKey(code)) }
        assertEquals(TerminalKey.entries.toSet(), codes.values.toSet())
    }

    /** The Q key of a German keyboard, where AltGr is right Alt. */
    private fun german(metaState: Int) = typedKey(metaState) { state ->
        when {
            state and KeyEvent.META_ALT_RIGHT_ON != 0 -> '@'.code
            state and KeyEvent.META_CTRL_ON != 0 || state and KeyEvent.META_ALT_ON != 0 -> 0
            state and KeyEvent.META_SHIFT_ON != 0 -> 'Q'.code
            else -> 'q'.code
        }
    }

    @Test fun altGrTypesTheLayoutsCharacter() {
        val left = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        val right = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        assertEquals(TypedKey('q'.code, alt = false), german(0))
        assertEquals(TypedKey('Q'.code, alt = false), german(KeyEvent.META_SHIFT_ON))
        assertEquals(TypedKey('q'.code, alt = false), german(KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
        assertEquals(TypedKey('q'.code, alt = true), german(left))
        assertEquals(TypedKey('@'.code, alt = false), german(right))
        assertEquals(TypedKey('@'.code, alt = true), german(left or right))
    }

    @Test fun rightAltIsAltWhereItTypesNothingElse() {
        val right = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        assertEquals(TypedKey('q'.code, alt = true), typedKey(right) { 'q'.code })
        assertEquals(TypedKey('q'.code, alt = true), typedKey(right) { if (it == 0) 'q'.code else 0 })
    }

    @Test fun keysThatTypeText() {
        assertNull(terminalKey(KeyEvent.KEYCODE_A))
        assertNull(terminalKey(KeyEvent.KEYCODE_SPACE))
    }
}
