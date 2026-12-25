package io.github.tildessh.ui.terminal

import androidx.lifecycle.SavedStateHandle
import io.github.tildessh.core.terminal.CellPosition
import io.github.tildessh.core.terminal.CellRange
import io.github.tildessh.core.terminal.ScreenSnapshot
import io.github.tildessh.core.terminal.text
import java.io.Serializable

/** Small, non-secret UI metadata only. The selected screen itself is retained in memory, never bundled. */
private data class SavedTerminalView(
    val scrollRow: Long? = null,
    val scrollOffset: Float = 0f,
    val selectionStartRow: Long? = null,
    val selectionStartCol: Int = 0,
    val selectionEndRow: Long = 0,
    val selectionEndCol: Int = 0,
    val alternate: Boolean = false,
) : Serializable

private data class RetainedTerminalView(val saved: SavedTerminalView, val selection: TextSelection?)

/** Per-session terminal view state for composition, rotation, and saved-state restoration. */
internal class TerminalViewArchive(private val savedState: SavedStateHandle) {
    private val retained = mutableMapOf<String, RetainedTerminalView>()

    fun create(sessionId: String, initial: ScreenSnapshot, padding: Int): TerminalViewState {
        val kept = retained[sessionId]
        val restored = kept?.saved ?: savedState.get<SavedTerminalView>(key(sessionId))
        val selection = kept?.selection ?: restored?.selectionOn(initial)
        return TerminalViewState(
            initial = initial,
            padding = padding,
            restoredPosition = restored?.position(),
            restoredSelection = selection,
            rememberState = { position, selected ->
                val record = SavedTerminalView(
                    scrollRow = position?.row,
                    scrollOffset = position?.offset ?: 0f,
                    selectionStartRow = selected?.range?.start?.row,
                    selectionStartCol = selected?.range?.start?.col ?: 0,
                    selectionEndRow = selected?.range?.end?.row ?: 0,
                    selectionEndCol = selected?.range?.end?.col ?: 0,
                    alternate = selected?.screen?.alternate == true,
                )
                retained[sessionId] = RetainedTerminalView(record, selected)
                savedState[key(sessionId)] = record
            },
        )
    }

    fun remove(sessionId: String) {
        retained.remove(sessionId)
        savedState.remove<SavedTerminalView>(key(sessionId))
    }

    private fun SavedTerminalView.position() = scrollRow?.let { ScrollPosition(it, scrollOffset) }

    private fun SavedTerminalView.selectionOn(screen: ScreenSnapshot): TextSelection? {
        val startRow = selectionStartRow ?: return null
        if (alternate != screen.alternate) return null
        val range = CellRange(CellPosition(startRow, selectionStartCol), CellPosition(selectionEndRow, selectionEndCol))
        if (range.start > range.end) return null
        if (range.start.row !in screen.firstRow..screen.lastRow || range.end.row !in screen.firstRow..screen.lastRow) return null
        if (range.start.col !in 0 until screen.cols || range.end.col !in 0 until screen.cols) return null
        if (screen.text(range).isEmpty()) return null
        return TextSelection(screen, range)
    }

    private fun key(sessionId: String) = "terminal_view:$sessionId"
}
