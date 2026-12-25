package io.github.tildessh.core.terminal

/**
 * An xterm-compatible terminal without a display. The sequences it knows are handled below; others are ignored. Whatever is fed to it, memory stays bounded and nothing is thrown.
 *
 * Not thread-safe: callers hold one lock for every call and property. A [ScreenSnapshot] needs no lock.
 *
 * @param reply called with the answer to a terminal query. Answers never contain the server's text.
 * @param bell called for each BEL. The caller limits how often it has an effect. Like [reply], it runs
 * under the caller's lock and must not block.
 */
class Terminal(
    cols: Int = DEFAULT_COLS,
    rows: Int = DEFAULT_ROWS,
    maxHistory: Int = MAX_HISTORY,
    private val reply: (String) -> Unit = {},
    private val bell: () -> Unit = {},
) {
    private val main = Screen(cols.coerceIn(MIN_SIZE, MAX_SIZE), rows.coerceIn(MIN_SIZE, MAX_SIZE), maxHistory)

    private var alternate: Screen? = null
    private val screen get() = alternate ?: main

    private val parser = EscapeParser(Output())
    private val tabStops = BooleanArray(MAX_SIZE, ::isDefaultTabStop)
    private var lastPrinted = 0
    private var autowrap = true
    private var insert = false
    private var cursorVisible = true

    val cols: Int get() = main.cols
    val rows: Int get() = main.rows

    /** CSI ? 1 h, for [KeyEncoder.encode]. */
    var applicationCursorKeys: Boolean = false
        private set

    /** CSI ? 2004 h. Any output can set this, so it doesn't make a paste safe. */
    var bracketedPaste: Boolean = false
        private set

    /**
     * Until the user types, a clear comes from a login script and must not remove an earlier connection's output,
     * so erasing the screen keeps its lines in the history and erasing the history does nothing.
     */
    var userHasTyped = false

    /** The output can be cut anywhere, even inside a sequence or a surrogate pair. */
    fun feed(text: CharSequence) = parser.feed(text)

    /** Lines are not wrapped again. */
    fun resize(cols: Int, rows: Int) {
        val newCols = cols.coerceIn(MIN_SIZE, MAX_SIZE)
        val newRows = rows.coerceIn(MIN_SIZE, MAX_SIZE)
        if (newCols == this.cols && newRows == this.rows) return
        for (col in this.cols until newCols) tabStops[col] = isDefaultTabStop(col)
        main.resize(newCols, newRows)
        alternate?.resize(newCols, newRows)
    }

    fun snapshot(): ScreenSnapshot = screen.snapshot(cursorVisible, alternate != null)

    /**
     * Leaves any full-screen program and adds [text], one of the app's own messages, on a line below everything
     * else. A server can print the same text, so only the session's status tells whether it is true.
     */
    fun appendNotice(text: String) {
        parser.reset()
        alternate = null
        softReset()
        main.startLineBelowText()
        parser.feed(text.map { if (it < ' ') ' ' else it }.joinToString(""))
        parser.feed("\r\n")
    }

    /** The main screen with its history, oldest first, even while the alternate screen shows. */
    fun transcript(): List<ScreenRow> = main.transcript()

    /** Starts below an earlier connection's [transcript]. Only for a new terminal, before any [feed]. */
    fun continueFrom(transcript: List<ScreenRow>, notice: String) {
        if (transcript.isEmpty()) return
        transcript.forEach(main::appendRow)
        // Attempts that failed without output share one divider.
        val start = transcript.dropLast(1).indexOfLast { !it.wrapped } + 1
        val lastLine = transcript.subList(start, transcript.size).joinToString("") { it.text() }
        if (lastLine.trimEnd() != notice) appendNotice(notice)
    }

    /** ESC [ ! p. Leaves the text and the cursor's place alone. */
    private fun softReset() {
        screen.reset()
        autowrap = true
        insert = false
        cursorVisible = true
        applicationCursorKeys = false
    }

    /** ESC c. Keeps the history. */
    private fun fullReset() {
        alternate = null
        softReset()
        lastPrinted = 0
        bracketedPaste = false
        for (col in tabStops.indices) tabStops[col] = isDefaultTabStop(col)
        clearScreen()
        main.moveTo(0, 0)
    }

    private fun clearScreen() = screen.clear(keep = !userHasTyped && alternate == null)

    /** Each screen has its own cursor, so the main one's is unchanged when the program ends. */
    private fun showAlternate(on: Boolean) {
        if (!on) {
            alternate = null
        } else if (alternate == null) {
            alternate = Screen(cols, rows, maxHistory = 0).apply { cursor = main.cursor.copy() }
        }
    }

    private inner class Output : EscapeHandler {
        override fun print(codePoint: Int) {
            if (codePoint >= FIRST_ZERO_WIDTH && isZeroWidth(codePoint)) return
            val shown = when {
                drawsNothing(codePoint) -> ' '.code
                codePoint in '_'.code..'~'.code && screen.cursor.drawsLines -> LINE_DRAWING[codePoint - '_'.code].code
                else -> codePoint
            }
            lastPrinted = shown
            screen.put(shown, autowrap, insert)
        }

        override fun control(c: Char) {
            when (c) {
                '\u0007' -> bell()
                '\b' -> screen.moveToColumn(screen.cursor.x - 1)
                '\t' -> tabForward()
                '\n', '\u000B', '\u000C' -> screen.index()
                '\r' -> screen.moveToColumn(0)
                '\u000E' -> screen.cursor.useG1 = true
                '\u000F' -> screen.cursor.useG1 = false
                else -> Unit
            }
        }

        override fun escape(intermediate: Char, final: Char) {
            when (intermediate) {
                '(' -> screen.cursor.g0Lines = final == '0'
                ')' -> screen.cursor.g1Lines = final == '0'
                NONE -> when (final) {
                    '7' -> screen.saveCursor()
                    '8' -> screen.restoreCursor()
                    'D' -> screen.index()
                    'E' -> {
                        screen.moveToColumn(0)
                        screen.index()
                    }
                    'H' -> tabStops[screen.cursor.x] = true
                    'M' -> screen.reverseIndex()
                    'c' -> fullReset()
                }
            }
        }

        override fun csi(prefix: Char, params: CsiParams, intermediate: Char, final: Char) {
            when {
                final == 'm' && prefix == NONE && intermediate == NONE -> screen.cursor.style = screen.cursor.style.sgr(params)
                params.hasSubs -> Unit
                prefix == NONE && intermediate == NONE -> plainCsi(params, final)
                prefix == NONE && intermediate == '!' && final == 'p' -> softReset()
                prefix == '?' && intermediate == NONE && (final == 'h' || final == 'l') ->
                    for (i in 0 until params.count) setPrivateMode(params[i], on = final == 'h')
            }
        }

        private fun plainCsi(params: CsiParams, final: Char) {
            val n = params.atLeastOne(0)
            when (final) {
                '@' -> screen.insertCells(n)
                'A' -> screen.moveUp(n)
                'B' -> screen.moveDown(n)
                'C' -> screen.moveToColumn(screen.cursor.x + n)
                'D' -> screen.moveToColumn(screen.cursor.x - n)
                'E' -> {
                    screen.moveDown(n)
                    screen.moveToColumn(0)
                }
                'F' -> {
                    screen.moveUp(n)
                    screen.moveToColumn(0)
                }
                'G', '`' -> screen.moveToColumn(n - 1)
                'H', 'f' -> screen.moveTo(n - 1, params.atLeastOne(1) - 1)
                'J' -> eraseInDisplay(params[0])
                'K' -> when (params[0]) {
                    0 -> screen.eraseRight()
                    1 -> screen.eraseLeft()
                    2 -> screen.eraseLine()
                }
                'L' -> screen.insertLines(n)
                'M' -> screen.deleteLines(n)
                'P' -> screen.deleteCells(n)
                'S' -> if (params.count <= 1) screen.scrollUp(n)
                'T' -> if (params.count <= 1) screen.scrollDown(n)
                'X' -> screen.eraseCells(n)
                'Z' -> repeat(n.coerceAtMost(cols)) { tabBack() }
                'b' -> if (lastPrinted != 0) repeat(n.coerceAtMost(cols)) { screen.put(lastPrinted, autowrap, insert) }
                'c' -> if (params[0] == 0) reply("\u001B[?1;2c") // VT100 with advanced video
                'd' -> screen.moveToRow(n - 1)
                'g' -> when (params[0]) {
                    0 -> tabStops[screen.cursor.x] = false
                    3 -> tabStops.fill(false)
                }
                'h', 'l' -> if (params[0] == 4) insert = final == 'h'
                'n' -> when (params[0]) {
                    5 -> reply("\u001B[0n")
                    6 -> reply("\u001B[${screen.addressedRow + 1};${screen.cursor.x + 1}R")
                }
                'r' -> screen.setMargins(n - 1, if (params[1] == 0) rows - 1 else params[1] - 1)
            }
        }

        private fun setPrivateMode(mode: Int, on: Boolean) {
            when (mode) {
                1 -> applicationCursorKeys = on
                6 -> {
                    screen.cursor.origin = on
                    screen.moveTo(0, 0)
                }
                7 -> autowrap = on
                25 -> cursorVisible = on
                47, 1047, 1049 -> showAlternate(on)
                1048 -> if (on) screen.saveCursor() else screen.restoreCursor()
                2004 -> bracketedPaste = on
            }
        }

        private fun eraseInDisplay(mode: Int) {
            when (mode) {
                // From the top-left "below" is everything. busybox clears the screen this way.
                0 -> if (screen.cursor.x == 0 && screen.cursor.y == 0) clearScreen() else screen.eraseBelow()
                1 -> screen.eraseAbove()
                2 -> clearScreen()
                3 -> if (userHasTyped && alternate == null) main.dropHistory()
            }
        }

        private fun tabForward() {
            var x = screen.cursor.x
            if (x == cols - 1) return // a pending wrap stays, as in xterm
            do x++ while (x < cols - 1 && !tabStops[x])
            screen.moveToColumn(x)
        }

        private fun tabBack() {
            var x = screen.cursor.x
            do x-- while (x > 0 && !tabStops[x])
            screen.moveToColumn(x)
        }
    }

    companion object {
        const val DEFAULT_COLS = 80
        const val DEFAULT_ROWS = 24
        const val MAX_HISTORY = 5_000
        const val MIN_SIZE = 2
        const val MAX_SIZE = 1_000

        private const val NONE = '\u0000'

        /** DEC line drawing for `_` to `~`. */
        private const val LINE_DRAWING = " \u25C6\u2592\u2409\u240C\u240D\u240A\u00B0\u00B1\u2424\u240B" +
            "\u2518\u2510\u250C\u2514\u253C\u23BA\u23BB\u2500\u23BC\u23BD\u251C\u2524\u2534\u252C\u2502\u2264\u2265\u03C0\u2260\u00A3\u00B7"

        private const val FIRST_ZERO_WIDTH = 0x300

        private fun isDefaultTabStop(col: Int) = col % 8 == 0

        /** Combining marks, joiners and text direction. Dropped, because text that can't be seen must not be copied. */
        private fun isZeroWidth(codePoint: Int) = when (Character.getType(codePoint).toByte()) {
            Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT -> true
            else -> false
        }
    }
}

/** Characters that look like a space. The terminal keeps a space instead, so that is what is copied. */
internal fun drawsNothing(codePoint: Int): Boolean = when (codePoint) {
    0xAD, 0x115F, 0x1160, 0x2028, 0x2029, 0x2065, 0x2800, 0x3164, 0xFFA0, in 0xFFF0..0xFFF8, in 0xE0000..0xE0FFF -> true
    else -> false
}
