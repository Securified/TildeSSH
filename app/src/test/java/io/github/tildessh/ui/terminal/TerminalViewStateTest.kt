package io.github.tildessh.ui.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.SavedStateHandle
import androidx.compose.ui.unit.IntSize
import io.github.tildessh.core.ssh.PtySize
import io.github.tildessh.core.terminal.CellPosition
import io.github.tildessh.core.terminal.CellRange
import io.github.tildessh.core.terminal.Terminal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A terminal of 20 x 5 cells of 10 x 20 pixels, in a view that just fits it. */
class TerminalViewStateTest {
    private val terminal = Terminal(cols = 20, rows = 5)
    private val state = TerminalViewState(terminal.snapshot(), padding = 8).apply {
        cell = CellSize(10, 20)
        size = IntSize(216, 116)
    }

    private fun output(text: String) {
        terminal.feed(text)
        state.show(terminal.snapshot())
    }

    private fun lines(numbers: IntRange) = output(numbers.joinToString("") { "line $it\r\n" })

    private fun shown() = state.shownRows.map { state.screen.row(it).text().trimEnd() }

    private fun point(row: Int, col: Int) = Offset(8f + 10 * col + 5, 8f + 20 * row + 10)

    @Test fun gridIsMeasuredOnceTheViewIs() {
        assertEquals(PtySize(20, 5), state.grid)
        assertNull(TerminalViewState(terminal.snapshot(), padding = 8).grid)
    }

    @Test fun followsOutput() {
        lines(1..10)
        assertEquals(listOf("line 7", "line 8", "line 9", "line 10", ""), shown())
    }

    @Test fun staysPutWhileScrolledUp() {
        lines(1..10)
        assertEquals(50f, state.scrollBy(50f))
        val before = shown()
        assertEquals("line 4", before.first())
        lines(11..20)
        assertEquals(before, shown())
        // Only the distance that was left counts.
        assertEquals(-250f, state.scrollBy(-1_000f))
        lines(21..21)
        assertEquals("line 21", shown()[3])
    }

    @Test fun nothingToScrollWithoutHistory() {
        lines(1..2)
        assertEquals(0f, state.scrollBy(100f))
        assertEquals(0f, state.scrollBy(-100f))
    }

    @Test fun movesToTheOldestRowOnceItsOwnIsDropped() {
        val small = Terminal(cols = 20, rows = 5, maxHistory = 10)
        val view = TerminalViewState(small.snapshot(), padding = 8).apply {
            cell = CellSize(10, 20)
            size = IntSize(216, 116)
        }
        repeat(12) { small.feed("$it\r\n") }
        view.show(small.snapshot())
        view.scrollBy(10_000f)
        repeat(100) { small.feed("more\r\n") }
        view.show(small.snapshot())
        assertEquals(ScrollPosition(view.screen.firstRow), view.top)
    }

    @Test fun keepsTheCursorInViewWhileTheKeyboardOpens() {
        lines(1..10)
        state.size = IntSize(216, 56)
        assertEquals(listOf("line 10", ""), shown())
    }

    /** The text must not move when the keyboard closes, neither before nor after the resize. */
    @Test fun aClearedScreenStaysPutInATallerView() {
        lines(1..10)
        terminal.userHasTyped = true
        output("\u001B[H\u001B[2J$ ")
        state.size = IntSize(216, 176)
        assertEquals("$", shown().first())
        terminal.resize(20, 8)
        state.show(terminal.snapshot())
        assertEquals("$", shown().first())
        state.scrollBy(20f)
        assertEquals("line 6", shown().first())
    }

    @Test fun followsAgainWhenATallerViewShowsTheEnd() {
        lines(1..10)
        state.scrollBy(20f)
        state.size = IntSize(216, 156)
        state.size = IntSize(216, 116)
        assertEquals("line 7", shown().first())
    }

    @Test fun fullScreenProgramsAreScrolledWithKeys() {
        lines(1..10)
        state.scrollBy(40f)
        output("\u001B[?1049h\u001B[Hvim")
        assertTrue(state.scrollsWithKeys)
        assertEquals("vim", shown().first())
        assertEquals(2, state.dragKeys(45f))
        output("\u001B[?1049l")
        assertFalse(state.scrollsWithKeys)
        assertEquals("line 10", shown()[3])
    }

    /** A drag through the history must not move the cursor of an editor that opens under it. */
    @Test fun dragEndsWhenAProgramTakesOrLeavesTheScreen() {
        lines(1..10)
        for (switch in listOf("\u001B[?1049h", "\u001B[?1049l")) {
            state.startDrag()
            assertFalse(state.dragIsStale)
            output(switch)
            assertTrue(state.dragIsStale)
            // Not for a mouse wheel or a new touch.
            state.endDrag()
            assertFalse(state.dragIsStale)
            assertTrue(state.takeStaleFling())
            assertFalse(state.takeStaleFling())
        }
        output("\u001B[?1049h\u001B[Hword")
        state.startDrag()
        assertTrue(state.selectAt(point(row = 0, col = 0)))
        state.endDrag()
        assertFalse(state.takeStaleFling())
    }

    @Test fun selectionStaysOnItsTextDuringOutput() {
        output("$ cat notes.txt\r\n")
        assertTrue(state.selectAt(point(row = 0, col = 8)))
        assertEquals("notes.txt", state.selectedText())
        lines(1..100)
        assertEquals("notes.txt", state.selectedText())
        assertEquals("$ cat notes.txt", shown().first())
        assertEquals(Offset(8f + 60, 28f), state.handleTip(start = true))
        assertEquals(Offset(8f + 150, 28f), state.handleTip(start = false))
        assertEquals(Rect(68f, 8f, 158f, 28f), state.selectionBounds())

        state.clearSelection()
        assertEquals("line 100", shown()[3])
    }

    @Test fun nothingToSelectOnEmptySpace() {
        output("$ ")
        assertFalse(state.selectAt(point(row = 0, col = 5)))
        assertFalse(state.selectAt(point(row = 3, col = 0)))
        assertNull(state.selection)
    }

    @Test fun draggingExtendsByCells() {
        output("one two\r\nthree four")
        state.selectAt(point(row = 0, col = 5))
        assertTrue(state.extendTo(point(row = 1, col = 4)))
        assertFalse(state.extendTo(point(row = 1, col = 4)))
        assertEquals("two\nthree", state.selectedText())
        assertTrue(state.extendTo(point(row = 0, col = 0)))
        assertEquals("one two", state.selectedText())
    }

    @Test fun handlesStopAtEachOther() {
        output("one two three")
        state.selectAt(point(row = 0, col = 5))
        assertTrue(state.moveEnd(start = false, point(row = 0, col = 12)))
        assertEquals("two three", state.selectedText())
        state.moveEnd(start = false, point(row = 0, col = 0))
        assertEquals(CellRange(CellPosition(0, 4), CellPosition(0, 4)), state.selection?.range)
        state.moveEnd(start = true, point(row = 0, col = 19))
        assertEquals("t", state.selectedText())
    }

    @Test fun handlesHideWithTheirRow() {
        lines(1..10)
        state.selectAt(point(row = 3, col = 6))
        state.scrollBy(60f)
        assertNull(state.handleTip(start = true))
        assertNull(state.selectionBounds())
        assertEquals("10", state.selectedText())
    }

    /** The end handle stays at the edge although the path goes past it. */
    @Test fun handlesStayOnANarrowerScreen() {
        output("/a/long/path/file")
        terminal.resize(8, 5)
        state.size = IntSize(96, 116)
        state.show(terminal.snapshot())
        state.selectAt(point(row = 0, col = 2))
        assertEquals(Offset(8f + 80, 28f), state.handleTip(start = false))
        assertEquals("/a/long/path/file", state.selectedText())
    }

    @Test fun wrappedCommandIsSelectedWhole() {
        output("$ /a/long/path/to/some/file")
        state.selectAt(point(row = 1, col = 2))
        assertEquals("/a/long/path/to/some/file", state.selectedText())
    }

    private fun TerminalViewState.measure() = apply {
        cell = CellSize(10, 20)
        size = IntSize(216, 116)
    }

    @Test fun recreationRestoresAbsoluteScrollAndTheSelectedSnapshot() {
        val saved = SavedStateHandle()
        val archive = TerminalViewArchive(saved)
        val first = archive.create("session", terminal.snapshot(), padding = 8).measure()
        terminal.feed("notes\r\n")
        (1..10).forEach { terminal.feed("line $it\r\n") }
        first.show(terminal.snapshot())
        first.scrollBy(10_000f)
        assertTrue(first.selectAt(point(row = 0, col = 0)))
        val oldTop = first.top
        val oldSelection = first.selection?.screen

        val restored = archive.create("session", terminal.snapshot(), padding = 8).measure()

        assertEquals(oldTop, restored.top)
        assertEquals("notes", restored.selectedText())
        assertSame(oldSelection, restored.selection?.screen)
        terminal.feed("new output\r\n")
        restored.show(terminal.snapshot())
        assertEquals(oldTop, restored.top)
        assertEquals("notes", restored.selectedText())
    }

    @Test fun metadataOnlyRestorationChecksRowsAndAlternateScreen() {
        val saved = SavedStateHandle()
        val archive = TerminalViewArchive(saved)
        val first = archive.create("session", terminal.snapshot(), padding = 8).measure()
        terminal.feed("notes\r\n")
        (1..10).forEach { terminal.feed("line $it\r\n") }
        first.show(terminal.snapshot())
        first.scrollBy(10_000f)
        first.selectAt(point(row = 0, col = 0))

        val recreated = TerminalViewArchive(saved).create("session", terminal.snapshot(), padding = 8).measure()
        assertEquals(first.top, recreated.top)
        assertEquals("notes", recreated.selectedText())

        val alternateSaved = SavedStateHandle()
        val alternateArchive = TerminalViewArchive(alternateSaved)
        val alternate = alternateArchive.create("session", terminal.snapshot(), padding = 8).measure()
        terminal.feed("\u001B[?1049hvim")
        alternate.show(terminal.snapshot())
        alternate.selectAt(point(row = 0, col = 0))
        terminal.feed("\u001B[?1049l")
        alternate.show(terminal.snapshot())
        val onMain = TerminalViewArchive(alternateSaved).create("session", terminal.snapshot(), padding = 8).measure()
        assertNull(onMain.selection)
    }

    @Test fun expiredScrollClampsAndExpiredSelectionIsNotAttachedToNewOutput() {
        val small = Terminal(cols = 20, rows = 5, maxHistory = 10)
        val saved = SavedStateHandle()
        val archive = TerminalViewArchive(saved)
        val first = archive.create("session", small.snapshot(), padding = 8).measure()
        repeat(12) { small.feed("line $it\r\n") }
        first.show(small.snapshot())
        first.scrollBy(10_000f)
        first.selectAt(point(row = 0, col = 5))
        val selectedRow = first.selection?.range?.start?.row ?: error("nothing selected")

        repeat(100) { small.feed("replacement $it\r\n") }
        val restored = TerminalViewArchive(saved).create("session", small.snapshot(), padding = 8).measure()

        assertTrue(restored.screen.firstRow > selectedRow)
        assertEquals(ScrollPosition(restored.screen.firstRow), restored.top)
        assertNull(restored.selection)
        assertFalse(restored.selectedText().contains("line"))
    }

    @Test fun followingOutputSurvivesAsFollowing() {
        val saved = SavedStateHandle()
        val archive = TerminalViewArchive(saved)
        archive.create("session", terminal.snapshot(), padding = 8)
        lines(1..10)
        val restored = archive.create("session", terminal.snapshot(), padding = 8).measure()
        assertEquals(listOf("line 7", "line 8", "line 9", "line 10", ""), restored.shownRows.map {
            restored.screen.row(it).text().trimEnd()
        })
    }
}
