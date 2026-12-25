package io.github.tildessh.core.terminal

object KeyEncoder {
    const val ENTER = "\r"
    private const val ESC = "\u001B"
    private const val BACKSPACE = "\u007F"

    fun ctrl(c: Char): String? {
        if (c == ' ') return "\u0000"
        if (c == '?') return BACKSPACE
        if (c == '/') return ctrl('_') // same key on old terminals; nano's Go To Line
        val upper = c.uppercaseChar()
        return if (upper in '@'..'_') (upper.code - '@'.code).toChar().toString() else null
    }

    fun typed(text: String, ctrl: Boolean, alt: Boolean): String {
        val base = if (ctrl && text.length == 1) ctrl(text[0]) ?: text else text
        return if (alt) ESC + base else base
    }

    fun encode(
        key: TerminalKey,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        applicationCursor: Boolean = false,
    ): String {
        val modifiers = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)

        fun cursorKey(final: Char) = when {
            modifiers > 1 -> "\u001B[1;$modifiers$final"
            applicationCursor -> "\u001BO$final"
            else -> "\u001B[$final"
        }

        fun editingKey(number: Int) = if (modifiers > 1) "\u001B[$number;$modifiers~" else "\u001B[$number~"

        fun plainKey(sent: String) = if (alt) ESC + sent else sent

        return when (key) {
            TerminalKey.ENTER -> plainKey(ENTER)
            TerminalKey.BACKSPACE -> plainKey(BACKSPACE)
            TerminalKey.TAB -> plainKey(if (shift) "\u001B[Z" else "\t")
            TerminalKey.ESCAPE -> plainKey(ESC)
            TerminalKey.UP -> cursorKey('A')
            TerminalKey.DOWN -> cursorKey('B')
            TerminalKey.RIGHT -> cursorKey('C')
            TerminalKey.LEFT -> cursorKey('D')
            TerminalKey.HOME -> cursorKey('H')
            TerminalKey.END -> cursorKey('F')
            TerminalKey.DELETE -> editingKey(3)
            TerminalKey.PAGE_UP -> editingKey(5)
            TerminalKey.PAGE_DOWN -> editingKey(6)
        }
    }

    /** If Ctrl doesn't change [key], a sticky Ctrl stays armed for the next one. */
    fun usesCtrl(key: TerminalKey): Boolean = when (key) {
        TerminalKey.ENTER, TerminalKey.BACKSPACE, TerminalKey.TAB, TerminalKey.ESCAPE -> false
        else -> true
    }
}
