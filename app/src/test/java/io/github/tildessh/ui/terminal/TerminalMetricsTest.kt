package io.github.tildessh.ui.terminal

import io.github.tildessh.core.ssh.PtySize
import io.github.tildessh.core.terminal.CellPosition
import io.github.tildessh.core.terminal.CellRange
import io.github.tildessh.core.terminal.Terminal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalMetricsTest {
    private fun range(startRow: Long, startCol: Int, endRow: Long, endCol: Int) =
        CellRange(CellPosition(startRow, startCol), CellPosition(endRow, endCol))

    @Test fun cellsAreWholePixels() {
        assertEquals(CellSize(20, 43), cellSize(advance = 19.8f, fontSize = 33f))
        assertEquals(CellSize(1, 1), cellSize(advance = 0.2f, fontSize = 0.3f))
    }

    @Test fun gridIsWhatFitsInsideThePadding() {
        val cell = CellSize(20, 40)
        assertEquals(PtySize(50, 24), gridSize(width = 1_050, height = 1_015, padding = 21, cell))
        assertEquals(PtySize(49, 23), gridSize(width = 1_041, height = 1_001, padding = 21, cell))
    }

    @Test fun gridStaysUsableInATinyView() =
        assertEquals(PtySize(Terminal.MIN_SIZE, 5), gridSize(width = 10, height = 10, padding = 21, CellSize(20, 40)))

    @Test fun followingShowsTheWholeScreen() =
        assertEquals(100, followedRow(clearedAt = 0, screenTop = 100, lastRow = 123, cursorRow = 100, visible = 24))

    /** The keyboard has opened, but the terminal hasn't been resized yet. */
    @Test fun followingKeepsTheCursorInASmallerView() {
        assertEquals(100, followedRow(clearedAt = 0, screenTop = 100, lastRow = 123, cursorRow = 105, visible = 10))
        assertEquals(111, followedRow(clearedAt = 0, screenTop = 100, lastRow = 123, cursorRow = 120, visible = 10))
        assertEquals(114, followedRow(clearedAt = 0, screenTop = 100, lastRow = 123, cursorRow = 123, visible = 10))
    }

    @Test fun followingShowsHistoryAboveInATallerView() {
        assertEquals(94, followedRow(clearedAt = 0, screenTop = 100, lastRow = 123, cursorRow = 120, visible = 30))
        assertEquals(98, followedRow(clearedAt = 98, screenTop = 100, lastRow = 123, cursorRow = 120, visible = 30))
    }

    @Test fun scrollingCarriesPixelsIntoRows() {
        val up = scrolled(ScrollPosition(100), pixels = 50f, cellHeight = 40, firstRow = 0, followed = 100)
        assertEquals(ScrollPosition(98, 30f), up)
        assertEquals(ScrollPosition(99, 5f), scrolled(up!!, pixels = -15f, cellHeight = 40, firstRow = 0, followed = 100))
    }

    @Test fun scrollingStopsAtTheOldestRowAndFollowsAtTheNewest() {
        assertEquals(ScrollPosition(7), scrolled(ScrollPosition(8), pixels = 500f, cellHeight = 40, firstRow = 7, followed = 100))
        assertNull(scrolled(ScrollPosition(99, 10f), pixels = -30f, cellHeight = 40, firstRow = 7, followed = 100))
        assertNull(scrolled(ScrollPosition(7), pixels = 500f, cellHeight = 40, firstRow = 7, followed = 7))
    }

    @Test fun dragsBecomeWholeRows() {
        val drag = RowDrag()
        assertEquals(listOf(0, 1, 0, 2), listOf(30f, 15f, 30f, 45f).map { drag.rows(it, cellHeight = 40) })
        drag.start()
        assertEquals(listOf(0, -1), listOf(-30f, -15f).map { drag.rows(it, cellHeight = 40) })
    }

    @Test fun draggingALongPressKeepsTheWord() {
        val word = range(5, 10, 5, 14)
        assertEquals(word, extendedTo(word, CellPosition(5, 12)))
        assertEquals(range(5, 10, 6, 2), extendedTo(word, CellPosition(6, 2)))
        assertEquals(range(4, 30, 5, 14), extendedTo(word, CellPosition(4, 30)))
    }

    @Test fun selectedColumnsOfEachRow() {
        val range = range(5, 10, 7, 3)
        assertTrue(selectedColumns(range, 4, cols = 40).isEmpty())
        assertEquals(10..39, selectedColumns(range, 5, cols = 40))
        assertEquals(0..39, selectedColumns(range, 6, cols = 40))
        assertEquals(0..3, selectedColumns(range, 7, cols = 40))
        assertTrue(selectedColumns(range, 8, cols = 40).isEmpty())
    }

    @Test fun screenReadersGetTheWordsOnly() {
        val terminal = Terminal(cols = 20, rows = 4)
        terminal.feed("\u2502 CPU \u2588\u2588\u2592 9% \u2502\r\n\u2514\u2500\u2500\u2518\r\nab\u001B[8msecret\u001B[m")
        val screen = terminal.snapshot()
        val words = (screen.firstRow..screen.lastRow).map { spokenText(screen.row(it), screen.cols) }
        assertEquals(listOf("CPU     9%", null, "ab", null), words)
    }

    /** Prompt icons are private-use characters, in the BMP and past it. */
    @Test fun screenReadersGetNoPromptIcons() {
        fun spoken(line: String) = spokenText(Terminal(cols = 20, rows = 4).apply { feed(line) }.snapshot().row(0), cols = 20)
        for (icon in listOf("\uE0B0", "\uDB80\uDC01")) {
            assertNull(spoken(icon))
            assertEquals("main \uD83D\uDE00", spoken("${icon}main \uD83D\uDE00"))
        }
    }
}
