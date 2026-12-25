package io.github.tildessh.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionTest {
    private fun screen(output: String, cols: Int = 10, rows: Int = 5) = Terminal(cols, rows).apply { feed(output) }.snapshot()

    private fun range(row1: Long, col1: Int, row2: Long, col2: Int) = CellRange(CellPosition(row1, col1), CellPosition(row2, col2))

    private fun ScreenSnapshot.word(row: Long, col: Int) = wordAt(CellPosition(row, col))?.let(::text)

    @Test fun wrappedRowsAreOneLine() {
        val s = screen("$ echo aaaa bbbb cccc\r\naaaa bbbb cccc")
        assertEquals("$ echo aaaa bbbb cccc\naaaa bbbb cccc", s.text())
        assertEquals("cho aaaa bb", s.text(range(0, 3, 1, 3)))
        assertEquals("cccc\naa", s.text(range(1, 7, 3, 1)))
    }

    @Test fun blankAtTheWrapIsKept() = assertEquals("aaaa bbbb cccc", screen("aaaa bbbb cccc").text())

    @Test fun blanksAtTheEndAreDropped() {
        val s = screen("a  \r\n\r\n  b\r\nc   \r\n")
        assertEquals("a\n\n  b\nc", s.text())
        assertEquals("a\n", s.text(range(0, 0, 1, 5)))
        assertEquals("a", s.text(range(0, 0, 0, 9)))
        assertEquals("", s.text(range(0, 1, 0, 2)))
        assertEquals("a\n\n  b", s.text(0L..2L))
        assertEquals("a", s.text(0L..1L))
    }

    @Test fun gapsAndHiddenTextAreSpaces() {
        assertEquals("a    b", screen("a\u001B[4Cb").text())
        assertEquals("a      b", screen("a\u001B[8msecret\u001B[mb").text())
        assertEquals("a", screen("a\u001B[8msecret\u001B[m").text())
    }

    /** Text can still be hidden by its colors. */
    @Test fun charactersThatDrawNothingAreNotCopied() {
        val zeroWidth = "\u0007\u007F\u009B\u061C\u200B\u200E\u202A\u202E\u2066\u2069\uFEFF"
        for (c in zeroWidth) assertEquals("%04X".format(c.code), "ab", screen("a${c}b").text())
        val blank = "\u00AD\u115F\u1160\u2028\u2029\u2065\u2800\u3164\uFFA0"
        for (c in blank) assertEquals("%04X".format(c.code), "a b", screen("a${c}b").text())
        assertEquals("a b", screen("a\uDB40\uDC80b").text())
    }

    @Test fun oneCell() = assertEquals("b", screen("abc").text(range(0, 1, 0, 1)))

    @Test fun charactersOutsideTheBmpStayWhole() {
        assertEquals("\uD83D\uDE00", screen("a\uD83D\uDE00b").text(range(0, 1, 0, 1)))
    }

    @Test fun rangesOutsideAreCut() {
        val s = screen("ab\r\ncd")
        assertEquals("ab\ncd", s.text(range(-9, 5, 1, 99)))
        assertEquals("ab\ncd", s.text(-9L..99L))
        assertEquals("", s.text(range(50, 0, 60, 0)))
        assertEquals("", s.text(LongRange.EMPTY))
        assertEquals("", screen("").text())
    }

    @Test fun historyIsIncluded() {
        val s = screen((1..9).joinToString("\r\n"))
        assertEquals((1..9).joinToString("\n"), s.text())
        assertEquals("5\n6\n7\n8\n9", s.text(s.screenTop..s.lastRow))
    }

    /** A range that reaches the edge of a narrower screen includes what is cut off there. */
    @Test fun hiddenEndIsCopiedWithTheRow() {
        val s = Terminal(10, 5).apply { feed("0123456789\r\nabcdefghijkl"); resize(4, 5) }.snapshot()
        assertEquals("0123456789\nabcdefghijkl", s.text())
        assertEquals("0123456789", s.text(range(0, 0, 0, 3)))
        assertEquals("012", s.text(range(0, 0, 0, 2)))
        assertEquals("23456789\nab", s.text(range(0, 2, 1, 1)))
    }

    /** Colors and blanks alone don't count. */
    @Test fun hiddenEndIsKnown() {
        fun hides(line: String) = Terminal(10, 5).apply { feed(line); resize(4, 5) }.snapshot().row(0).hidesText(4)
        assertTrue(hides("0123456789"))
        assertTrue(hides("0      7"))
        assertFalse(hides("0123"))
        assertFalse(hides("0123   \u001B[44m  "))
        assertFalse(hides("0123\u001B[8msecret"))
    }

    @Test fun wordsEndAtBlanksQuotesAndBrackets() {
        val s = screen("cat 'my file' (see https://example.org/a?b=1&c#d);ls|x \u2502y\u2502 <z>", cols = 80)
        fun word(at: String) = s.word(0, s.row(0).text().indexOf(at))
        assertEquals("cat", word("at"))
        assertEquals("my", word("my"))
        assertEquals("file", word("e'"))
        assertEquals("https://example.org/a?b=1&c#d", word("org"))
        assertEquals("ls", word("ls"))
        assertEquals("x", word("x \u2502"))
        assertEquals("y", word("y\u2502"))
        assertEquals("z", word("z"))
        assertEquals("'", word("'"))
        assertEquals("|", word("|"))
        assertEquals("\u2502", word("\u2502"))
    }

    @Test fun wordsFollowAWrappedLine() {
        val s = screen("ls /usr/share/doc/readme.txt now")
        val whole = CellRange(CellPosition(0, 3), CellPosition(2, 7))
        assertEquals("/usr/share/doc/readme.txt", s.text(whole))
        assertEquals(whole, s.wordAt(CellPosition(0, 5)))
        assertEquals(whole, s.wordAt(CellPosition(1, 0)))
        assertEquals(whole, s.wordAt(CellPosition(2, 7)))
        val apart = screen("0123456789\r\nabcdefghij")
        assertEquals("0123456789", apart.word(0, 9))
        assertEquals("abcdefghij", apart.word(1, 0))
    }

    @Test fun wordsEndAtBlocksButNotAtSymbols() {
        assertEquals("a", screen("a\u2588b").word(0, 0))
        // The last 16 bits of this letter are those of an opening parenthesis.
        assertEquals("a\uD800\uDC28b", screen("a\uD800\uDC28b").word(0, 0))
    }

    /** The row that continues the last one has been dropped. */
    @Test fun wordOnAWrappedLastRow() {
        val s = Terminal(10, 5).apply { feed("\r\n" + "0123456789".repeat(2) + "ab\u001B[H"); resize(10, 2) }.snapshot()
        assertTrue(s.row(s.lastRow).wrapped)
        assertEquals(range(1, 0, 1, 9), s.wordAt(CellPosition(1, 3)))
    }

    /** The handles go where the range ends, so that has to be visible. */
    @Test fun wordsStayOnANarrowerScreen() {
        val s = Terminal(20, 5).apply { feed("ls /usr/share/readme"); resize(8, 5) }.snapshot()
        val word = s.wordAt(CellPosition(0, 5))!!
        assertEquals(range(0, 3, 0, 7), word)
        assertEquals("/usr/share/readme", s.text(word))
        assertNull(s.word(0, 9))
        val wrapped = Terminal(10, 5).apply { feed("cat /etc/hosts"); resize(3, 5) }.snapshot()
        assertEquals(range(0, 2, 1, 2), wrapped.wordAt(CellPosition(1, 0)))
    }

    @Test fun nothingToSelect() {
        val s = screen("ab  \u001B[8mhid\u001B[m\u00A0\u001B[44m \u001B[m")
        for (col in listOf(-1, 2, 4, 7, 8, 9, 50)) assertNull("$col", s.word(0, col))
        assertNull(s.word(3, 0))
        assertNull(s.word(-1, 0))
        assertNull(s.word(99, 0))
    }

    @Test fun positionsAreOrderedAsRead() {
        val a = CellPosition(1, 9)
        val b = CellPosition(2, 0)
        assertTrue(a < b && b < CellPosition(2, 1))
    }
}
