package io.github.tildessh.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CSI = "\u001B["

/** Nothing above the cursor may be lost when the keyboard opens or the phone is turned. */
class TerminalResizeTest {
    private fun terminal(output: String, history: Int = 100) = Terminal(10, 5, history).apply {
        userHasTyped = true
        feed(output)
    }

    private fun Terminal.lines() = snapshot().run { (firstRow..lastRow).map { row(it).text().trimEnd() } }.dropLastWhile { it.isEmpty() }

    /** Cursor column and row, then the number of rows in the history. */
    private fun Terminal.state() = snapshot().run { "$cursorCol,${cursorRow - screenTop} ${screenTop - firstRow}" }

    private fun numbers(range: IntRange) = range.joinToString("\r\n")

    @Test fun shorterDropsTheEmptyRowsBelowFirst() {
        val t = terminal("1\r\n2")
        t.resize(10, 3)
        assertEquals("1,1 0", t.state())
        assertEquals(listOf("1", "2"), t.lines())
        t.resize(10, 5)
        assertEquals("1,1 0", t.state())
    }

    @Test fun shorterMovesTheTopToTheHistoryAndTallerBringsItBack() {
        val t = terminal(numbers(1..5))
        t.resize(10, 2)
        assertEquals("1,1 3", t.state())
        assertEquals(listOf("1", "2", "3", "4", "5"), t.lines())
        t.feed("\r\n6")
        t.resize(10, 5)
        assertEquals("1,4 1", t.state())
        t.resize(10, 9)
        assertEquals("1,5 0", t.state())
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), t.lines())
    }

    @Test fun shorterKeepsTheEmptyRowOfTheCursor() {
        val t = terminal("1\r\n2\r\n\r\n\r\n")
        t.resize(10, 3)
        t.feed("x")
        assertEquals(listOf("1", "2", "", "", "x"), t.lines())
    }

    @Test fun shorterCutsBelowTheCursorOnlyWhenNothingElseIsLeft() {
        val t = terminal("${numbers(1..5)}${CSI}2;1H")
        t.resize(10, 3)
        assertEquals("0,0 1", t.state())
        assertEquals(listOf("1", "2", "3", "4"), t.lines())
    }

    @Test fun rowsKeepTheirNumbers() {
        val t = terminal(numbers(1..9))
        t.resize(10, 2)
        t.resize(10, 7)
        val s = t.snapshot()
        for (n in s.firstRow..s.lastRow) assertEquals("${n + 1}", s.row(n).text())
    }

    /** Closing the keyboard after Ctrl+L leaves the prompt at the top. */
    @Test fun tallerDoesNotUndoAClear() {
        val t = terminal(numbers(1..9))
        t.resize(10, 3)
        t.feed("${CSI}H${CSI}2J$ ")
        t.resize(10, 5)
        assertEquals("2,0 6", t.state())
        t.feed("\r\n" + numbers(1..6))
        t.resize(10, 7)
        assertEquals("1,6 6", t.state())
        t.resize(10, 9)
        assertEquals("1,6 6", t.state())
    }

    @Test fun narrowerHidesTheEndAndWiderShowsItAgain() {
        val t = terminal("0123456789\r\nabcdefghij")
        t.resize(4, 5)
        assertEquals("3,1 0", t.state())
        assertEquals("0123456789", t.snapshot().row(0).text())
        assertEquals("0123456789\nabcdefghij", t.snapshot().text())
        t.resize(10, 5)
        assertEquals(listOf("0123456789", "abcdefghij"), t.lines())
    }

    /** Otherwise old text the user can't see would be copied with the new. */
    @Test fun narrowRowsLoseTheirHiddenEndWhenTheyChange() {
        fun after(output: String) = terminal("0123456789").run {
            resize(4, 5)
            feed(output)
            resize(10, 5)
            lines().firstOrNull().orEmpty()
        }
        assertEquals("ab23", after("\rab"))
        assertEquals("abcd", after("\rabcde"))
        assertEquals("01", after("\r${CSI}2C${CSI}K"))
        assertEquals("", after("${CSI}2K"))
        assertEquals("023", after("\r${CSI}C${CSI}P"))
        assertEquals("0 12", after("\r${CSI}C${CSI}@"))
        assertEquals(" 123", after("\r${CSI}X"))
    }

    @Test fun aChangedNarrowRowIsNotJoinedToTheNext() {
        val t = terminal("0123456789ab")
        t.resize(4, 5)
        assertEquals("0123456789ab", t.snapshot().text())
        t.feed("${CSI}Hx")
        assertEquals("x123\nab", t.snapshot().text())
    }

    @Test fun aFullRowGoesOnWhenTheScreenGetsWider() {
        val t = terminal("0123456789")
        t.resize(12, 5)
        t.feed("ab")
        assertEquals(listOf("0123456789ab"), t.lines())
        val same = terminal("0123456789")
        same.resize(10, 4)
        same.feed("ab")
        assertEquals(listOf("0123456789", "ab"), same.lines())
    }

    @Test fun marginsAreResetAndNewColumnsHaveTabStops() {
        val t = terminal("${CSI}3g${CSI}2;3r")
        t.resize(20, 5)
        t.feed("${CSI}5;1H\nx\r\ty")
        assertEquals(listOf("", "", "", "", "", "x               y"), t.lines())
    }

    @Test fun sizesAreLimited() {
        val t = terminal("abc")
        t.resize(0, -5)
        assertEquals(Terminal.MIN_SIZE to Terminal.MIN_SIZE, t.cols to t.rows)
        t.feed("${CSI}Hxyz")
        t.resize(9_999, 9_999)
        assertEquals(Terminal.MAX_SIZE to Terminal.MAX_SIZE, t.cols to t.rows)
        assertEquals("xyz", t.snapshot().run { text(screenTop..lastRow) })
        assertEquals(Terminal.MIN_SIZE to Terminal.MIN_SIZE, Terminal(0, 1).run { cols to rows })
        assertEquals(Terminal.MAX_SIZE to Terminal.MAX_SIZE, Terminal(9_999, 1_000_000).run { cols to rows })
    }

    @Test fun mainScreenIsResizedBehindTheAlternateOne() {
        val t = terminal("${numbers(1..4)}\r\n$ vim$CSI?1049h${CSI}H~\r\n~\r\n~\r\n~\r\nstatus")
        t.resize(8, 2)
        assertTrue(t.snapshot().alternate)
        assertEquals("6,1 0", t.state())
        assertEquals(listOf("~", "status"), t.lines())
        t.feed("$CSI?1049l")
        assertEquals("5,1 3", t.state())
        t.resize(10, 5)
        assertEquals("5,4 0", t.state())
        assertEquals(listOf("1", "2", "3", "4", "$ vim"), t.lines())
    }

    @Test fun savedCursorMovesWithItsLine() {
        val t = terminal("${numbers(1..4)}\u001B7\r\n5")
        t.resize(10, 3)
        t.feed("\u001B8x")
        assertEquals(listOf("1", "2", "3", "4x", "5"), t.lines())
    }

    @Test fun historyLimitHoldsWhileResizing() {
        val t = terminal(numbers(1..20), history = 3)
        repeat(5) {
            t.resize(10, 2)
            t.resize(10, 5)
        }
        val s = t.snapshot()
        assertTrue(s.screenTop - s.firstRow <= 3)
        assertEquals("20", s.row(s.cursorRow).text())
    }

    @Test fun sameSizeDoesNothing() {
        val t = terminal("${numbers(1..5)}${CSI}2;4r${CSI}4;1H")
        t.resize(10, 5)
        t.feed("\nx")
        assertEquals(listOf("1", "3", "4", "x", "5"), t.lines())
    }
}
