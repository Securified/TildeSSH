package io.github.tildessh.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ESC = "\u001B"
private const val CSI = "\u001B["

/** Every sequence the terminal knows. The expected results are what xterm does. */
class TerminalTest {
    private fun terminal(output: String, cols: Int = 10, rows: Int = 5, history: Int = 100) =
        Terminal(cols, rows, history).apply {
            userHasTyped = true
            feed(output)
        }

    /** Without blanks at the end of a line and empty lines at the end. */
    private fun Terminal.lines() = snapshot().run { (firstRow..lastRow).map { row(it).text().trimEnd() } }.dropLastWhile { it.isEmpty() }

    private fun Terminal.cursor() = snapshot().run { "$cursorCol,${cursorRow - screenTop}" }

    /** Also feeds [output] one character at a time. [cursor] is column,row. */
    private fun check(output: String, vararg lines: String, cursor: String? = null) {
        val whole = terminal(output)
        assertEquals(lines.toList(), whole.lines())
        if (cursor != null) assertEquals(cursor, whole.cursor())
        val cut = terminal("").apply { output.forEach { feed(it.toString()) } }
        assertEquals("one character at a time", lines.toList(), cut.lines())
        assertEquals("one character at a time", whole.cursor(), cut.cursor())
    }

    private fun styleAfter(sgr: String) = terminal("${sgr}x").run { snapshot().row(0).style(0) }

    private fun replies(output: String, cols: Int = 10, rows: Int = 5): List<String> {
        val sent = mutableListOf<String>()
        Terminal(cols, rows, reply = { sent += it }).feed(output)
        return sent
    }

    private val fiveRows = "1\r\n2\r\n3\r\n4\r\n5"

    @Test fun lineFeedKeepsTheColumn() = check("ab\ncd\r\nef", "ab", "  cd", "ef", cursor = "2,2")

    @Test fun verticalTabAndFormFeedAreLineFeeds() = check("a\u000Bb\u000Cc", "a", " b", "  c")

    @Test fun carriageReturnOverwrites() = check("50%\r100%", "100%")

    @Test fun backspaceOnlyMoves() = check("lss\b \b", "ls", cursor = "2,0")

    @Test fun backspaceStopsAtTheLineStart() = check("a\b\b\bb", "b", cursor = "1,0")

    @Test fun tabStopsEveryEightColumns() {
        check("ab\tc", "ab      c")
        check("\t\t\tx", "         x")
    }

    /** As in xterm, a tab doesn't cancel the wait at the edge. */
    @Test fun tabInAFullRowStillWraps() = check("0123456789\tx", "0123456789", "x")

    @Test fun otherControlsAreIgnored() = check("a\u0000\u0001\u0005\u0010\u007F\u0085\u009Bb\u009D", "ab")

    @Test fun bellRingsButNotAsATerminator() {
        var rings = 0
        val t = Terminal(bell = { rings++ })
        t.feed("$ESC]0;title\u0007$ESC]0;split")
        t.feed("\u0007${ESC}Pdcs\u0007")
        assertEquals(0, rings)
        t.feed("a\u0007b$CSI\u00071m")
        assertEquals(2, rings)
    }

    @Test fun linesScrollIntoTheHistory() {
        val t = terminal("$fiveRows\r\n6\r\n7")
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7"), t.lines())
        assertEquals(2L, t.snapshot().screenTop)
        assertEquals("1,4", t.cursor())
    }

    @Test fun charactersOutsideTheBmpTakeOneColumn() {
        check("\uD83D\uDE00x", "\uD83D\uDE00x", cursor = "2,0")
        assertEquals(0x1F600, terminal("\uD83D\uDE00").snapshot().row(0).codePoint(0))
    }

    @Test fun halfASurrogatePairIsReplaced() {
        check("a\uD83Db", "a\uFFFDb")
        check("a\uDE00b", "a\uFFFDb")
        check("\uD83D${CSI}1mb", "\uFFFDb")
        check("\uD83D\uD83D\uDE00", "\uFFFD\uD83D\uDE00")
    }

    @Test fun zeroWidthCharactersTakeNoColumn() {
        // Combining accent, joiner, variation selector, direction override, byte order mark.
        check("e\u0301a\u200Db\uFE0Fc\u202Ed\uFEFFe", "eabcde", cursor = "6,0")
        check("a\u00ADb", "a b", cursor = "3,0")
        check("a\u20DDb", "ab")
        for (reserved in listOf("\uFFF0", "\uDB40\uDC00", "\uDB43\uDFFF")) check("a${reserved}b", "a b")
    }

    @Test fun lastColumnWaitsBeforeWrapping() {
        check("0123456789", "0123456789", cursor = "9,0")
        check("0123456789a", "0123456789", "a", cursor = "1,1")
        check("0123456789\r\na", "0123456789", "a")
        check("0123456789\ra", "a123456789")
    }

    @Test fun styleAndModesDoNotCancelTheWait() {
        check("0123456789${CSI}1ma", "0123456789", "a")
        check("0123456789$CSI?25la", "0123456789", "a")
    }

    @Test fun movingCancelsTheWait() {
        check("0123456789${CSI}Ca", "012345678a")
        check("0123456789\ba", "01234567a9")
        check("0123456789${CSI}1;10Ha", "012345678a")
        check("\r\n0123456789${CSI}Aa", "         a", "0123456789")
        check("0123456789${ESC}Ma", "         a", "0123456789")
        check("0123456789${CSI}Ba", "0123456789", "         a")
        check("0123456789${CSI}La", "a", "0123456789")
        check("0123456789${CSI}Ma", "a")
        for (edit in listOf("@", "P", "X")) check("0123456789$CSI${edit}a", "012345678a")
        for (erase in listOf("1K", "2K", "2J")) check("0123456789$CSI${erase}a", "         a")
    }

    @Test fun erasingInAFullRowErasesTheLastCharacter() = check("0123456789${CSI}Ka", "012345678a")

    @Test fun withoutAutowrapTheLastColumnIsOverwritten() {
        check("$CSI?7l0123456789abc", "012345678c", cursor = "9,0")
        check("$CSI?7l0123456789$CSI?7habc", "0123456789", "abc")
    }

    @Test fun wrappedRowsAreMarked() {
        fun wrapped(output: String) = terminal(output).snapshot().run { (firstRow..lastRow).filter { row(it).wrapped } }
        assertEquals(listOf(0L, 1L), wrapped("0123456789".repeat(2) + "a"))
        assertEquals(emptyList<Long>(), wrapped("0123456789\r\na"))
        assertEquals("in the history", listOf(0L), wrapped("0123456789a" + "\r\n".repeat(8)))
        assertEquals("wrapping at the bottom", listOf(4L), wrapped("\n\n\n\n0123456789a"))
        assertEquals("reprinted", emptyList<Long>(), wrapped("0123456789a${CSI}1;10Hx"))
        assertEquals("erased", emptyList<Long>(), wrapped("0123456789a${CSI}1;5H${CSI}K"))
        assertEquals("deleted", emptyList<Long>(), wrapped("0123456789a${CSI}1;5H${CSI}P"))
        assertEquals("next row moved away", emptyList<Long>(), wrapped("0123456789a${CSI}L"))
        assertEquals("next row deleted", emptyList<Long>(), wrapped("0123456789a${CSI}M"))
        assertEquals("next row pushed off", emptyList<Long>(), wrapped("${CSI}1;3r\r\n0123456789a${CSI}1;1H${CSI}L"))
        assertEquals("starting over on the last row", emptyList<Long>(), wrapped("${CSI}1;3r${CSI}5;1H0123456789a"))
        assertEquals("other row in between", emptyList<Long>(), wrapped("0123456789a\r\nb\u001B[2;3r\u001B[3;1H\n"))
        assertEquals("scrolled away from the row below", emptyList<Long>(), wrapped("\n\n0123456789a${CSI}1;3r${CSI}2S"))
        assertEquals("cells inserted", emptyList<Long>(), wrapped("0123456789a${CSI}1;6H${CSI}@"))
    }

    @Test fun relativeMoves() {
        check("${CSI}3;5Ha${CSI}Ab${CSI}2Bc${CSI}3Dd", "", "     b", "    a", "    d c", cursor = "5,3")
        check("${CSI}4Cx${CSI}0Dy", "    y")
    }

    @Test fun movesStopAtTheEdges() {
        check("${CSI}99Ax", "x")
        check("${CSI}99Bx", "", "", "", "", "x")
        check("${CSI}99999999999Cx", "         x")
        check("abc${CSI}99Dx", "xbc")
        check("${CSI}999;999Hx", "", "", "", "", "         x")
    }

    @Test fun lineMoves() {
        check("ab${CSI}2Ec", "ab", "", "c")
        check("\n\nab${CSI}Fc", "", "c", "ab")
    }

    @Test fun absoluteMoves() {
        check("${CSI}4Gx${CSI}2`y", " y x")
        check("ab${CSI}3dx", "ab", "", "  x")
        check("${CSI}2;3Hx${CSI}3fy$CSI;4Hz${CSI}Hw", "w  z", "  x", "y")
        check("ab${CSI}0;0Hx", "xb")
    }

    @Test fun moveDoesNotScroll() = check("$fiveRows${CSI}Bx", "1", "2", "3", "4", "5x")

    @Test fun backTab() {
        check("012345678${CSI}Zx", "01234567x")
        check("012345678${CSI}2Zx", "x12345678")
        check("ab${CSI}99Zx", "xb")
    }

    @Test fun tabStopsCanBeSetAndCleared() {
        check("${CSI}4G${ESC}H\r\tx", "   x")
        check("${CSI}9G${CSI}g\r\tx", "         x")
        check("${CSI}4G${ESC}H${CSI}3g\r\tx", "         x")
    }

    @Test fun saveAndRestore() {
        val t = terminal("ab${CSI}1;31m${ESC}(0${ESC}7${CSI}m${ESC}(B${CSI}4;4H${ESC}8q")
        assertEquals("ab\u2500", t.lines().single())
        assertEquals(1, t.snapshot().row(0).style(2).foreground.index)
        assertTrue(t.snapshot().row(0).style(2).bold)
        check("0123456789${ESC}7${CSI}3;3H${ESC}8a", "0123456789", "a") // the wait at the edge too
        check("ab${ESC}8c", "cb") // nothing saved
        check("ab${ESC}7cd${ESC}8x${ESC}8y", "abyd")
        check("${ESC}7${CSI}3;5r${ESC}8x", "x") // margins only hold it in origin mode
        check("ab$CSI?1048h\r\n$CSI?1048lc", "abc")
    }

    @Test fun indexAndNextLine() {
        check("ab${ESC}Dc${ESC}Ed", "ab", "  c", "d")
        check("$fiveRows${ESC}Dx", "1", "2", "3", "4", "5", " x")
    }

    @Test fun reverseIndexScrollsDownAtTheTop() {
        check("ab\r\ncd${ESC}Me", "abe", "cd")
        check("$fiveRows${CSI}H${ESC}Mx", "x", "1", "2", "3", "4")
    }

    @Test fun regionScrollsAlone() {
        check("$fiveRows${CSI}2;4r${CSI}4;1H\nx", "1", "3", "4", "x", "5", cursor = "1,3")
        check("$fiveRows${CSI}2;4r${CSI}2;1H${ESC}Mx", "1", "x", "2", "3", "5")
    }

    @Test fun settingTheRegionHomesTheCursor() {
        check("$fiveRows${CSI}2;4rx", "x", "2", "3", "4", "5")
        check("ab${CSI}4;2rx", "abx")
        check("ab${CSI}3;3rx", "abx")
        check("$fiveRows${CSI}2;4r${CSI}r${CSI}5;1H\nx", "1", "2", "3", "4", "5", "x")
        check("$fiveRows${CSI}2;99r${CSI}5;1H\nx", "1", "3", "4", "5", "x")
    }

    /** For example `apt`, which keeps its progress bar on the last row. */
    @Test fun regionFromTheTopFeedsTheHistory() {
        val t = terminal("$fiveRows${CSI}1;4r${CSI}4;1H\nx")
        assertEquals(listOf("1", "2", "3", "4", "x", "5"), t.lines())
        assertEquals(1L, t.snapshot().screenTop)
        assertEquals(0L, terminal("$fiveRows${CSI}2;4r${CSI}4;1H\nx").snapshot().screenTop)
    }

    @Test fun outsideTheRegionNothingScrolls() {
        check("$fiveRows${CSI}1;3r${CSI}5;1H\nx", "1", "2", "3", "4", "x")
        check("$fiveRows${CSI}3;5r${CSI}1;1H${ESC}Mx", "x", "2", "3", "4", "5")
        // Wrapping on the last row, below the region, starts over on it.
        check("${CSI}1;3r${CSI}5;1H0123456789ab", "", "", "", "", "ab23456789")
    }

    @Test fun relativeMovesStopAtTheMargins() {
        check("${CSI}2;4r${CSI}3;1H${CSI}9Ax${CSI}9By", "", "x", "", " y")
        check("${CSI}2;3r${CSI}4;1H${CSI}9Bx", "", "", "", "", "x")
        check("${CSI}3;4r${CSI}2;1H${CSI}9Ax", "x")
        check("${CSI}2;4r${CSI}4;1H${CSI}Bx", "", "", "", "x")
    }

    @Test fun originMode() {
        check("${CSI}2;4r$CSI?6hx${CSI}2;3Hy${CSI}9;1Hz${CSI}1dw", "", "xw", "  y", "z")
        check("${CSI}2;4r$CSI?6h$CSI?6lx", "x")
    }

    @Test fun scrollUpAndDown() {
        check("$fiveRows${CSI}2Sx", "1", "2", "3", "4", "5", "", " x")
        check("$fiveRows${CSI}2Tx", "", "", "1", "2", "3x")
        check("$fiveRows${CSI}1;2;3;4;5Tx", "1", "2", "3", "4", "5x") // that's mouse highlighting
        check("$fiveRows${CSI}2;4r${CSI}9999S", "1", "", "", "", "5")
        check("$fiveRows${CSI}2;4r${CSI}9999T", "1", "", "", "", "5")
    }

    @Test fun insertAndDeleteLines() {
        check("$fiveRows${CSI}2;1H${CSI}2Lx", "1", "x", "", "2", "3")
        check("$fiveRows${CSI}2;1H${CSI}2Mx", "1", "x", "5")
        check("$fiveRows${CSI}2;4r${CSI}3;1H${CSI}L", "1", "2", "", "3", "5")
        check("$fiveRows${CSI}2;4r${CSI}3;1H${CSI}9999M", "1", "2", "", "", "5")
        check("$fiveRows${CSI}2;4r${CSI}5;1H${CSI}L${CSI}1;1H${CSI}M", "1", "2", "3", "4", "5")
        check("ab\r\ncd${CSI}Lx", "ab", "x", "cd")
        check("ab\r\ncd\r\nef${CSI}A${CSI}Mx", "ab", "xf")
    }

    @Test fun eraseInLine() {
        check("abcdef${CSI}3G${CSI}K", "ab")
        check("abcdef${CSI}3G${CSI}1K", "   def")
        check("abcdef${CSI}3G${CSI}2Kx", "  x")
        check("abcdef\r${CSI}K")
        check("abcdef\r${CSI}7K", "abcdef")
    }

    @Test fun eraseInDisplay() {
        val at = "ab\r\ncd\r\nef${CSI}2;1H"
        check("$at${CSI}J", "ab")
        check("$at${CSI}1J", "", " d", "ef")
        check("$at${CSI}2Jx", "", "x")
        check("$at${CSI}9J", "ab", "cd", "ef")
    }

    @Test fun eraseCharacters() {
        check("abcdef${CSI}3G${CSI}2X", "ab  ef", cursor = "2,0")
        check("abcdef${CSI}3G${CSI}9999X", "ab")
    }

    @Test fun insertAndDeleteCharacters() {
        check("abcdef${CSI}3G${CSI}2@x", "abx cdef")
        check("0123456789${CSI}3G${CSI}3@", "01   23456")
        check("abcdef${CSI}3G${CSI}2P", "abef", cursor = "2,0")
        check("abcdef${CSI}3G${CSI}9999@x", "abx")
        check("abcdef${CSI}3G${CSI}9999P", "ab")
    }

    @Test fun insertMode() {
        check("abc\r${CSI}4hxy${CSI}4lz", "xyzbc")
        check("0123456789\r${CSI}4hx", "x012345678")
    }

    @Test fun repeatCharacter() {
        check("ab${CSI}3bc", "abbbbc")
        check("${CSI}3bx", "x")
        check("a${CSI}99999b", "aaaaaaaaaa", "a") // one row's worth at most
    }

    @Test fun fullResetForgetsTheCharacterRepeatedByRep() {
        check("A${ESC}c${CSI}2bB", "B")
    }

    @Test fun blanksTakeTheBackground() {
        fun background(output: String, col: Int, row: Long = 0) =
            terminal("${CSI}1;4;31;44m$output").snapshot().row(row).style(col)

        val blue = CellStyle.DEFAULT.withBackground(CellColor.palette(4))
        assertEquals(blue, background("${CSI}K", 9))
        assertEquals(blue, background("abc\r${CSI}P", 9))
        assertEquals(blue, background("abc\r${CSI}@", 0))
        assertEquals(blue, background("abc\r${CSI}X", 0))
        assertEquals(blue, background("${CSI}2J", 5, 4))
        assertEquals(blue, background("${CSI}J", 5, 4))
        assertEquals(blue, background("\n${CSI}1J", 5, 0))
        assertEquals(blue, background("${CSI}L", 5))
        assertEquals(blue, background("${CSI}M", 5, 4))
        assertEquals(blue, background("${ESC}M", 5))
        assertEquals(blue, background("\n\n\n\n\n", 5, 5))
        assertEquals(CellStyle.DEFAULT, background("a", 1))
    }

    /** Blank rows can share one object, which must be copied before a write. */
    @Test fun rowsWithABackgroundAreSeparate() {
        check("${CSI}44m${CSI}2J${CSI}Hx", "x")
        check("${CSI}44m${CSI}3Lx", "x")
    }

    @Test fun clearKeepsTheHistory() {
        val seven = "$fiveRows\r\n6\r\n7"
        check("$seven${CSI}H${CSI}2J$ ", "1", "2", "$")
        check("$seven${CSI}H${CSI}J$ ", "1", "2", "$") // busybox
        check("$seven${CSI}H${CSI}2J${CSI}3J$ ", "$")
        check("$seven${CSI}3J", "3", "4", "5", "6", "7", cursor = "1,4")
    }

    @Test fun clearFromALoginScriptKeepsEverything() {
        for (clear in listOf("${CSI}H${CSI}2J${CSI}3J", "${CSI}H${CSI}J", "${ESC}c")) {
            val t = Terminal(10, 5)
            t.feed("motd\r\npartial$clear$ ")
            assertEquals(listOf("motd", "partial", "$"), t.lines())
            assertEquals("2,0", t.cursor())
            t.userHasTyped = true
            t.feed("${CSI}H${CSI}2J${CSI}3J$ ")
            assertEquals(listOf("$"), t.lines())
        }
    }

    @Test fun historyIsLimitedAndRowsKeepTheirNumbers() {
        val t = terminal((0..19).joinToString("\r\n"), history = 7)
        val s = t.snapshot()
        assertEquals(listOf(8L, 15L, 19L), listOf(s.firstRow, s.screenTop, s.lastRow))
        for (n in s.firstRow..s.lastRow) assertEquals("$n", s.row(n).text())
        t.feed("${CSI}3J")
        assertEquals(15L, t.snapshot().firstRow)
        assertEquals("15", t.snapshot().row(15).text())
    }

    @Test fun snapshotsSayWhereTheScreenWasCleared() {
        val s = terminal("$fiveRows\r\n6\r\n7${CSI}H${CSI}2J").snapshot()
        assertEquals(s.screenTop, s.clearedAt)
        val dropped = terminal("${CSI}2J$fiveRows\r\n6\r\n7\r\n8\r\n9", history = 2).snapshot()
        assertEquals(dropped.firstRow, dropped.clearedAt)
    }

    @Test fun blanksTakeNoRoomInTheHistory() {
        val s = terminal("abc${CSI}5C${CSI}K" + "\n".repeat(9)).snapshot()
        assertEquals(3, s.row(0).codePoints.size)
        assertEquals(0, s.row(1).codePoints.size)
        val blue = terminal("${CSI}44mx${CSI}K${CSI}m" + "\r\n".repeat(6)).snapshot()
        assertEquals("but a background stays", 4, blue.row(0).style(9).background.index)
    }

    @Test fun attributes() {
        fun set(sgr: String) = styleAfter(sgr).run {
            listOf(bold, dim, italic, underline, inverse, hidden, strikethrough).map { if (it) 1 else 0 }.joinToString("")
        }
        assertEquals("1000000", set("${CSI}1m"))
        assertEquals("0100000", set("${CSI}2m"))
        assertEquals("0010000", set("${CSI}3m"))
        assertEquals("0001000", set("${CSI}4m"))
        assertEquals("0001000", set("${CSI}21m"))
        assertEquals("0001000", set("${CSI}4:3m"))
        assertEquals("0000100", set("${CSI}7m"))
        assertEquals("0000010", set("${CSI}8m"))
        assertEquals("0000001", set("${CSI}9m"))
        assertEquals("1111111", set("${CSI}1;2;3;4;7;8;9m"))
        val all = "${CSI}1;2;3;4;7;8;9m"
        assertEquals("0011111", set("$all${CSI}22m"))
        assertEquals("1101111", set("$all${CSI}23m"))
        assertEquals("1110111", set("$all${CSI}24m"))
        assertEquals("1110111", set("$all${CSI}4:0m"))
        assertEquals("1111011", set("$all${CSI}27m"))
        assertEquals("1111101", set("$all${CSI}28m"))
        assertEquals("1111110", set("$all${CSI}29m"))
        assertEquals("0000000", set("$all${CSI}m"))
        assertEquals("1000000", set("$all${CSI};1m"))
        assertEquals("0000000", set("${CSI}5;6;25;99m"))
    }

    @Test fun colors() {
        fun foreground(sgr: String) = styleAfter(sgr).also { assertTrue(it.background.isDefault) }.foreground
        assertEquals(1, foreground("${CSI}31m").index)
        assertEquals(9, foreground("${CSI}91m").index)
        assertTrue(foreground("${CSI}31;39m").isDefault)
        for (form in listOf("38;5;200", "38:5:200")) assertEquals(form, 200, foreground("$CSI${form}m").index)
        for (form in listOf("38;2;1;2;3", "38:2:1:2:3", "38:2::1:2:3", "38:2:0:1:2:3:0:0")) {
            val color = foreground("$CSI${form}m")
            assertTrue(form, color.isRgb)
            assertEquals(form, 0x010203, color.rgb)
        }
        assertFalse(foreground("${CSI}38;5;0m").isDefault)
        assertTrue(foreground("${CSI}38;2;0;0;0m").isRgb)

        val background = styleAfter("${CSI}44;48;5;255m")
        assertEquals(255, background.background.index)
        assertTrue(background.foreground.isDefault)
        assertEquals(4, styleAfter("${CSI}44m").background.index)
        assertEquals(12, styleAfter("${CSI}104m").background.index)
        assertEquals(CellStyle.DEFAULT, styleAfter("${CSI}31;104m${CSI}39;49m"))
    }

    @Test fun whatFollowsAColorCounts() {
        for (color in listOf("38;5;3", "48;2;1;2;3", "38:5:3", "58;5;1", "58:2::1:2:3", "58;2;1;2;3", "38;5;999", "38:9:1")) {
            assertTrue(color, styleAfter("$CSI$color;1m").bold)
            assertFalse(color, styleAfter("$CSI$color;1m").dim)
        }
    }

    @Test fun brokenColorsAreIgnored() {
        for (color in listOf("38", "38;5", "38;2;1;2", "38;5;256", "38;2;256;0;0", "38:5", "38:2:1", "38:7:1", "58;5;1")) {
            assertEquals(color, CellStyle.DEFAULT, styleAfter("$CSI${color}m"))
        }
        assertEquals(CellStyle.DEFAULT, styleAfter("${CSI}38;2;0;0;256m"))
        assertEquals("a number with a part it can't have", CellStyle.DEFAULT, styleAfter("${CSI}1:2m"))
        assertTrue("an unknown kind of color takes only its own number", styleAfter("${CSI}38;7;1m").bold)
    }

    @Test fun lineDrawing() {
        check("${ESC}(0lqqk${ESC}(Blqqk", "\u250C\u2500\u2500\u2510lqqk")
        check("${ESC})0a\u000Eqx\u000Fqx", "a\u2500\u2502qx")
        check("${ESC}(0`afgjmn", "\u25C6\u2592\u00B0\u00B1\u2518\u2514\u253C")
        check("${ESC}(0ABC_~", "ABC \u00B7")
        check("${ESC}(0q${ESC}(Aq", "\u2500q")
        check("${ESC}(0q${CSI}2bx", "\u2500\u2500\u2500\u2502") // REP repeats what was shown
    }

    @Test fun modesFollowTheProgram() {
        val t = terminal("")
        assertFalse(t.applicationCursorKeys || t.bracketedPaste)
        t.feed("$CSI?1;20")
        t.feed("04h")
        assertTrue(t.applicationCursorKeys && t.bracketedPaste)
        t.feed("${CSI}2004l${CSI}1l") // not private modes
        assertTrue(t.applicationCursorKeys && t.bracketedPaste)
        t.feed("$CSI?1;2004l$CSI?25l")
        assertFalse(t.applicationCursorKeys || t.bracketedPaste || t.snapshot().cursorVisible)
        t.feed("$CSI?25h")
        assertTrue(t.snapshot().cursorVisible)
    }

    @Test fun softReset() {
        val t = terminal("ab$CSI?1;6;2004h$CSI?7;25l${CSI}4h${CSI}2;3r${CSI}1;31m${ESC}(0${ESC}7${CSI}!p")
        assertFalse(t.applicationCursorKeys)
        assertTrue(t.bracketedPaste && t.snapshot().cursorVisible)
        t.feed("q${CSI}5;1H\nx")
        assertEquals(listOf("ab", "q", "", "", "", "x"), t.lines())
        assertEquals(CellStyle.DEFAULT, t.snapshot().row(1).style(0))
        t.feed("${ESC}8y")
        assertEquals("1,0", t.cursor())
        check("ab\r$CSI?7l${CSI}4h${CSI}!px012345678z", "x012345678", "z")
        check("abc\r${CSI}4h${CSI}!px", "xbc")
    }

    @Test fun fullReset() {
        val t = terminal("$fiveRows\r\n6${CSI}4G${ESC}H$CSI?1;2004h$CSI?1049h${CSI}1;44mvim${ESC}c")
        assertFalse(t.applicationCursorKeys || t.bracketedPaste || t.snapshot().alternate)
        assertEquals(listOf("1"), t.lines())
        assertEquals("0,0", t.cursor())
        t.feed("\tx")
        assertEquals("        x", t.lines().last())
        assertEquals(CellStyle.DEFAULT, t.snapshot().run { row(screenTop).style(8) })
    }

    @Test fun alternateScreenComesAndGoes() {
        for (mode in listOf(47, 1047, 1049)) {
            val t = terminal("one\r\n$ vim")
            val before = t.lines()
            t.feed("$CSI?${mode}h${CSI}31m${CSI}H~\r\n~" + "\r\nx".repeat(20))
            assertTrue(t.snapshot().alternate)
            assertEquals("$mode", 5, t.lines().size)
            assertEquals("$mode", before, t.transcript().map { it.text() })
            t.feed("$CSI?${mode}l")
            assertFalse(t.snapshot().alternate)
            assertEquals("$mode", before, t.lines())
            assertEquals("$mode", "5,1", t.cursor())
            t.feed("x")
            assertEquals(CellStyle.DEFAULT, t.snapshot().row(1).style(5))
        }
    }

    @Test fun alternateScreenStartsEmptyWithTheCursorInPlace() {
        check("ab\r\ncd$CSI?1049hx", "", "  x")
        check("$CSI?1049habc$CSI?1049l$CSI?1049hx", "x")
        val style = terminal("${CSI}44m$CSI?1049h${CSI}K").snapshot().row(0).style(0)
        assertEquals("with the style too", 4, style.background.index)
    }

    @Test fun repeatedSwitchesAreHarmless() {
        check("one\r\n$CSI?1049lx", "one", "x")
        check("one\r\n$CSI?1049h1$CSI?1049h2$CSI?1049l$CSI?1049lx", "one", "x")
        check("$CSI?1049hab$CSI?1049hc", "abc")
    }

    /** nano saves the cursor on the alternate screen. */
    @Test fun eachScreenHasItsOwnSavedCursor() =
        check("ab$CSI?1049h${CSI}4;4H${ESC}7$CSI?1049lc${ESC}8d", "dbc")

    @Test fun eraseOnTheAlternateScreenLeavesTheHistory() {
        val t = terminal("$fiveRows\r\n6$CSI?1049h${CSI}2J${CSI}3J$CSI?1049l")
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), t.lines())
    }

    @Test fun onlyThreeQueriesAreAnswered() {
        assertEquals(listOf("$CSI?1;2c"), replies("${CSI}c"))
        assertEquals(listOf("$CSI?1;2c"), replies("${CSI}0c"))
        assertEquals(listOf("${CSI}0n"), replies("${CSI}5n"))
        assertEquals(listOf("${CSI}2;4R"), replies("\r\nabc${CSI}6n"))
        assertEquals(listOf("${CSI}1;10R"), replies("0123456789${CSI}6n"))
        assertEquals(listOf("${CSI}2;1R"), replies("${CSI}2;4r$CSI?6h${CSI}2;1H${CSI}6n"))
    }

    @Test fun querySplitOverReadsIsAnsweredOnce() {
        val sent = mutableListOf<String>()
        Terminal(reply = { sent += it }).apply { "${CSI}c".forEach { feed(it.toString()) } }
        assertEquals(listOf("$CSI?1;2c"), sent)
    }

    /** fish asks all this at once and waits for the last answer. */
    @Test fun fishGetsOnlyTheDeviceAttributes() {
        val asked = "$CSI?u$CSI>0q${ESC}P+q696e646e$ESC\\$ESC]11;?$ESC\\$CSI?2026\$p${CSI}c"
        assertEquals(listOf("$CSI?1;2c"), replies(asked))
        check(asked)
    }

    /** A restored cursor can be outside the margins that were set since. */
    @Test fun positionReportStaysPositive() {
        assertEquals(listOf("${CSI}1;1R"), replies("$CSI?6h${ESC}7${CSI}3;5r${ESC}8${CSI}6n"))
    }

    @Test fun nothingElseIsAnsweredOrShown() {
        val queries = listOf(
            "$CSI>c", "$CSI=c", "${CSI}1c", "$CSI>q", "$CSI>0q", "$CSI?u", "$CSI?6n", "$CSI?5n", "$CSI?1c",
            "${CSI}14t", "${CSI}18t", "${CSI}20t", "${CSI}21t", "$ESC]2;rm -rf ~\u0007${CSI}21t",
            "$CSI?2026\$p", "${CSI}4\$p", "${CSI}x", "${ESC}Z", "\u0005",
            "${ESC}P\$qm$ESC\\", "${ESC}P+q696e646e$ESC\\",
            "$ESC]52;c;?\u0007", "$ESC]52;c;cm0gLXJmIH4=\u0007", "$ESC]10;?$ESC\\", "$ESC]11;?\u0007", "$ESC]4;1;?\u0007",
            "${CSI}6?n", "${CSI}5>n", "$CSI?>c", "$CSI ?c", "${CSI}6:1n", "${CSI}6 n",
        )
        for (q in queries) {
            assertEquals(q, emptyList<String>(), replies(q))
            assertEquals(q, emptyList<String>(), terminal(q).lines())
        }
    }

    @Test fun sequencesThatLookLikeOthersDoNothing() {
        assertEquals(CellStyle.DEFAULT, styleAfter("$CSI>4;2m"))
        assertEquals(CellStyle.DEFAULT, styleAfter("$CSI>4;1m"))
        assertEquals(CellStyle.DEFAULT, styleAfter("$CSI?4m"))
        assertTrue(styleAfter("${CSI}1m${CSI}0%m").bold)
        check("abc\r${CSI}2 @", "abc")
        check("abc\r${CSI}?K", "abc")
        check("abc\r${CSI}2:1P", "abc")
        check("ab$CSI=5u$CSI>1u$CSI<u${CSI}22;2t${CSI}?1006;1000h$ESC=$ESC>$ESC\\$ESC#8$ESC%G${ESC}( Bc", "abc")
        check("$ESC([31mb", "31mb") // a bracket that names a character set
        assertTrue("a late prefix", terminal("${CSI}25?l").snapshot().cursorVisible)
        check("a$CSI!1pb", "ab")
    }

    @Test fun stringSequencesAreDropped() {
        for (start in listOf("]0;", "P", "X", "^", "_G")) {
            check("a$ESC${start}text$ESC\\b", "ab")
            check("a$ESC${start}text\u0007b", "ab")
            check("a$ESC${start}text\u0018b", "ab")
            check("a$ESC${start}text\u001Ab", "ab")
            check("a$ESC${start}text${CSI}4Cb", "a    b") // any other sequence ends it as well
            check("a$ESC${start}\u00E9\uD83D\uDE00$ESC\\b", "ab")
        }
    }

    @Test fun longTitleNeverLeaks() = check("$ESC]0;${"x".repeat(100_000)}\u0007ok", "ok")

    @Test fun aLineBreakEndsATitleOnly() {
        check("a$ESC]0;text\r\nb", "a", "b")
        check("a${ESC}Ptext\r\nb$ESC\\c", "ac")
    }

    @Test fun anEndlessStringEnds() {
        for (start in listOf("]", "P")) {
            val t = terminal("$ESC$start" + "x".repeat(1_100_000) + "\r\nok")
            assertEquals("ok", t.lines().last())
        }
    }

    @Test fun escapeStartsAgainAndCancelAbandons() {
        check("a$CSI${CSI}2Cb", "a  b")
        check("a$ESC${ESC}[2Cb", "a  b")
        check("a${CSI}31\u0018b", "ab")
        check("a${CSI}31\u001Ab", "ab")
        check("a$ESC\u0018b", "ab")
    }

    @Test fun controlsActInsideASequence() = check("ab$CSI\r1Cx", "ax")

    @Test fun charactersThatCannotBeInASequence() {
        check("a${ESC}\u00E9b", "a\u00E9b")
        check("a${CSI}1\u00E9;31mb", "ab")
        check("a${CSI}1\u007F;5Hb", "a   b")
    }

    @Test fun parametersAreLimited() {
        check("a${CSI}${"1;".repeat(100)}mb", "ab")
        check("a$CSI${"1;".repeat(1_000)}mb", "ab")
        check("a$CSI${"9".repeat(200)}Cb", "a        b")
        check("a${CSI}${"0".repeat(300)}4Cb", "ab")
        check("a$CSI${"0".repeat(255)}mb", "ab")
        assertTrue(styleAfter("$CSI${"0;".repeat(31)}1m").bold)
        assertFalse(styleAfter("$CSI${"0;".repeat(32)}1m").bold)
    }

    @Test fun snapshotsDoNotChange() {
        val t = terminal("abc\r\ndef")
        val before = t.snapshot()
        t.feed("\rxyz${CSI}1;1H${CSI}2P${CSI}2J")
        assertEquals(listOf("abc", "def"), listOf(before.row(0).text(), before.row(1).text()))
        assertNotEquals(before.row(0), t.snapshot().row(0))
        assertEquals(before.row(4), t.snapshot().row(4))
    }

    @Test fun emptySnapshot() {
        val s = ScreenSnapshot.EMPTY
        assertEquals(listOf(80, 24), listOf(s.cols, s.rows))
        assertEquals(listOf(0L, 0L, 23L, 0L), listOf(s.firstRow, s.screenTop, s.lastRow, s.cursorRow))
        assertEquals("", s.text())
    }

    @Test fun noticeGoesOnItsOwnLine() {
        fun after(output: String) = terminal(output).apply { appendNotice("[closed]") }
        assertEquals(listOf("partial", "[closed]"), after("partial").lines())
        assertEquals("0,2", after("partial").cursor())
        assertEquals(listOf("done", "[closed]"), after("done\r\n").lines())
        assertEquals(listOf("[closed]"), after("").lines())
        assertEquals(listOf("1", "2", "3", "4", "5", "[closed]"), after(fiveRows).lines())
        assertEquals("below what is under the cursor", listOf("ab", "cd", "[closed]"), after("ab\r\ncd${CSI}H").lines())
        assertEquals("0123456789\n[closed]", after("0123456789 ").snapshot().text()) // not joined to a wrapped row
        assertEquals(listOf("a b"), terminal("").apply { appendNotice("a\nb") }.lines())
    }

    @Test fun noticeEndsWhateverWasRunning() {
        val broken = "$ vim$CSI?1049h$CSI?6h$CSI?7l${CSI}4h${CSI}2;3r${CSI}1;41m${ESC}(0~"
        for (unfinished in listOf("", ESC, "${CSI}1;", "$ESC]0;title", "\uD83D")) {
            val t = terminal(broken + unfinished).apply { appendNotice("[lost quickly]") }
            assertEquals(listOf("$ vim", "[lost quic", "kly]"), t.lines())
            assertEquals(CellStyle.DEFAULT, t.snapshot().row(1).style(0))
            assertEquals("0,3", t.cursor())
        }
    }

    @Test fun continuesBelowAnEarlierTranscript() {
        val old = terminal("$fiveRows\r\n${CSI}31mred$CSI?1049hvim")
        val t = Terminal(10, 5).apply { continueFrom(old.transcript(), "--") }
        assertEquals(listOf("1", "2", "3", "4", "5", "red", "--"), t.lines())
        assertEquals("0,4", t.cursor())
        assertEquals(1, t.snapshot().row(5).style(0).foreground.index)
        t.feed("${CSI}H${CSI}2J${CSI}3J$ ")
        assertEquals(listOf("1", "2", "3", "4", "5", "red", "--", "$"), t.lines())
        old.feed("$CSI?1049l\rRED")
        assertEquals("red", t.snapshot().row(5).text())
    }

    /** More than fits on the screen, so rows scroll while they are restored. */
    @Test fun wrappedLinesOfAnEarlierTranscriptStayWhole() {
        val long = "0123456789".repeat(3) + "end"
        val old = terminal(List(8) { long }.joinToString("\r\n"))
        val t = Terminal(10, 5).apply { continueFrom(old.transcript(), "--") }
        assertEquals(List(8) { long } + "--", t.snapshot().text().split('\n'))
    }

    @Test fun earlierTranscriptStaysWithinTheLimit() {
        val old = terminal((1..20).joinToString("\r\n"))
        val t = Terminal(10, 5, 3).apply { continueFrom(old.transcript(), "--") }
        assertEquals(listOf("15", "16", "17", "18", "19", "20", "--"), t.lines())
    }

    @Test fun dividerIsNotRepeatedOrAddedToNothing() {
        val notice = "[lost quickly]" // wraps
        val once = terminal("a\r\n").apply { appendNotice(notice) }
        val twice = Terminal(10, 5).apply { continueFrom(once.transcript(), notice) }
        assertEquals(listOf("a", "[lost quic", "kly]"), twice.lines())
        assertEquals("0,3", twice.cursor())
        assertEquals("", Terminal(10, 5).apply { continueFrom(emptyList(), notice) }.snapshot().text())
        assertEquals(emptyList<ScreenRow>(), terminal("  \r\n\n").transcript())
    }
}
