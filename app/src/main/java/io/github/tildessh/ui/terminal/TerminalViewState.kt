package io.github.tildessh.ui.terminal

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import io.github.tildessh.core.ssh.PtySize
import io.github.tildessh.core.terminal.CellPosition
import io.github.tildessh.core.terminal.CellRange
import io.github.tildessh.core.terminal.ScreenSnapshot
import io.github.tildessh.core.terminal.text
import io.github.tildessh.core.terminal.wordAt
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.floor
import kotlin.math.roundToInt

/** Keeps the [screen] it was made on, so new output can't move the text under the handles. */
internal class TextSelection(val screen: ScreenSnapshot, val range: CellRange)

/** Only drawing and layout read what output changes, so new output doesn't recompose the view. Points are in its pixels. */
@Stable
internal class TerminalViewState(
    initial: ScreenSnapshot,
    val padding: Int,
    restoredPosition: ScrollPosition? = null,
    restoredSelection: TextSelection? = null,
    private val rememberState: (ScrollPosition?, TextSelection?) -> Unit = { _, _ -> },
) {
    constructor(screens: StateFlow<ScreenSnapshot>, padding: Int) : this(screens.value, padding)

    private var latest by mutableStateOf(initial)

    /** Null while following the output. */
    private var positionValue by mutableStateOf(restoredPosition)
    private var position: ScrollPosition?
        get() = positionValue
        set(value) {
            if (positionValue == value) return
            positionValue = value
            rememberState(positionValue, selection)
        }

    private var selectionValue by mutableStateOf(restoredSelection)
    var selection: TextSelection?
        get() = selectionValue
        private set(value) {
            if (selectionValue === value) return
            selectionValue = value
            rememberState(position, selectionValue)
        }

    private var _cell by mutableStateOf<CellSize?>(null)
    private var _size by mutableStateOf(IntSize.Zero)
    private val drag = RowDrag()

    /** What [scrollsWithKeys] was when the finger touched down. Null while none does, as for a mouse wheel. */
    private var dragsKeys: Boolean? = null

    private var flingIsStale = false

    private var anchor: CellRange? = null

    val screen: ScreenSnapshot get() = selection?.screen ?: latest

    var cell: CellSize
        get() = _cell ?: CellSize(1, 1)
        set(value) {
            _cell = value
            settle()
        }

    var size: IntSize
        get() = _size
        set(value) {
            _size = value
            settle()
        }

    val grid: PtySize?
        get() {
            val cell = _cell ?: return null
            return if (_size == IntSize.Zero) null else gridSize(_size.width, _size.height, padding, cell)
        }

    private val visibleRows get() = cellsIn(_size.height, padding, cell.height)

    private val followed: Long
        get() = with(screen) { followedRow(clearedAt, screenTop, lastRow, cursorRow, visibleRows) }

    /** The row being read may have been dropped from the history since. */
    val top: ScrollPosition
        get() = position?.let { if (it.row < screen.firstRow) ScrollPosition(screen.firstRow) else it } ?: ScrollPosition(followed)

    val shownRows: LongRange
        get() = top.row..minOf(top.row + visibleRows - 1, screen.lastRow)

    /** A full-screen program has no history here, so it is scrolled with arrow keys. */
    val scrollsWithKeys: Boolean get() = selection == null && latest.alternate

    fun show(new: ScreenSnapshot) {
        val switched = new.alternate != latest.alternate
        latest = new
        if (selection == null) settle(switched)
    }

    /** Goes back to following at the bottom, or when a program took or left the screen. */
    private fun settle(switched: Boolean = false) {
        if (position != null && (switched || top.row >= followed)) position = null
    }

    /** Positive for a finger moving down. Returns how much was used. */
    fun scrollBy(pixels: Float): Float {
        val from = top
        position = scrolled(from, pixels, cell.height, screen.firstRow, followed)
        val to = top
        return (from.row - to.row) * cell.height + from.offset - to.offset
    }

    fun startDrag() {
        drag.start()
        dragsKeys = scrollsWithKeys
        flingIsStale = false
    }

    fun endDrag() {
        // A long press that selected something isn't a drag.
        flingIsStale = dragIsStale && selection == null
        dragsKeys = null
    }

    /** A program took or left the screen mid-drag, so the rest of the drag was meant for something else. */
    val dragIsStale: Boolean get() = dragsKeys.let { it != null && it != scrollsWithKeys }

    /** Whether the fling that starts now ends a stale drag. True only once. */
    fun takeStaleFling(): Boolean = flingIsStale.also { flingIsStale = false }

    /** Arrow keys for a drag of [pixels]: up if positive, down if negative. */
    fun dragKeys(pixels: Float): Int = drag.rows(pixels, cell.height)

    /** Selects the word at [point]. False if there is no text there. */
    fun selectAt(point: Offset): Boolean {
        val shown = screen
        val word = shown.wordAt(cellAt(point)) ?: return false
        anchor = word
        selection = TextSelection(shown, word)
        return true
    }

    /** Extends what [selectAt] took. True if that changed the selection. */
    fun extendTo(point: Offset): Boolean = anchor?.let { select(extendedTo(it, cellAt(point))) } ?: false

    /** Moves one end, at most up to the other. True if that changed the selection. */
    fun moveEnd(start: Boolean, point: Offset): Boolean {
        val range = selection?.range ?: return false
        val cell = cellAt(point)
        return select(if (start) range.copy(start = minOf(cell, range.end)) else range.copy(end = maxOf(cell, range.start)))
    }

    private fun select(range: CellRange): Boolean {
        val current = selection
        if (current == null || current.range == range) return false
        selection = TextSelection(current.screen, range)
        return true
    }

    fun clearSelection() {
        val switched = selection.let { it != null && it.screen.alternate != latest.alternate }
        selection = null
        anchor = null
        settle(switched)
    }

    fun selectedText(): String = selection?.let { it.screen.text(it.range) }.orEmpty()

    private fun cellAt(point: Offset): CellPosition {
        val y = point.y.coerceIn(padding.toFloat(), (_size.height - padding - 1).coerceAtLeast(padding).toFloat())
        val row = top.row + floor((y - padding + top.offset) / cell.height).toLong()
        val col = floor((point.x - padding) / cell.width).toInt()
        return CellPosition(row.coerceIn(screen.firstRow, screen.lastRow), col.coerceIn(0, screen.cols - 1))
    }

    /** [row] need not be on show. */
    fun rowTop(row: Long): Float = padding + (row - top.row) * cell.height - top.offset.roundToInt().toFloat()

    fun columnLeft(col: Int): Float = (padding + col * cell.width).toFloat()

    /** Where a handle points to, or null if that row isn't on show. */
    fun handleTip(start: Boolean): Offset? {
        val range = selection?.range ?: return null
        val end = if (start) range.start else range.end
        val top = rowTop(end.row)
        if (top + cell.height <= padding || top >= _size.height - padding) return null
        return Offset(columnLeft(if (start) end.col else end.col + 1), top + cell.height)
    }

    fun endCenter(start: Boolean): Offset? {
        val range = selection?.range ?: return null
        val end = if (start) range.start else range.end
        return Offset(columnLeft(end.col) + cell.width / 2f, rowTop(end.row) + cell.height / 2f)
    }

    fun selectionBounds(): Rect? {
        val range = selection?.range ?: return null
        val top = rowTop(range.start.row).coerceAtLeast(padding.toFloat())
        val bottom = (rowTop(range.end.row) + cell.height).coerceAtMost(_size.height.toFloat())
        if (top >= bottom) return null
        val oneRow = range.start.row == range.end.row
        return Rect(
            left = columnLeft(if (oneRow) range.start.col else 0),
            top = top,
            right = columnLeft(if (oneRow) range.end.col + 1 else screen.cols),
            bottom = bottom,
        )
    }
}
