package io.github.tildessh.ui.terminal

import io.github.tildessh.core.ssh.PtySize
import io.github.tildessh.core.terminal.CellPosition
import io.github.tildessh.core.terminal.CellRange
import io.github.tildessh.core.terminal.ScreenRow
import io.github.tildessh.core.terminal.Terminal
import kotlin.math.floor
import kotlin.math.roundToInt

private const val LINE_HEIGHT = 1.3f

/** In landscape with the keyboard open fewer may fit. The view then keeps the cursor in sight. */
private const val MIN_ROWS = 5

/** Whole pixels, so columns, box lines and backgrounds meet exactly. */
internal data class CellSize(val width: Int, val height: Int)

/** [advance] and [fontSize] are in pixels. */
internal fun cellSize(advance: Float, fontSize: Float) =
    CellSize(advance.roundToInt().coerceAtLeast(1), (fontSize * LINE_HEIGHT).roundToInt().coerceAtLeast(1))

internal fun cellsIn(space: Int, padding: Int, cell: Int) = ((space - 2 * padding) / cell).coerceAtLeast(1)

internal fun gridSize(width: Int, height: Int, padding: Int, cell: CellSize) = PtySize(
    cols = cellsIn(width, padding, cell.width).coerceIn(Terminal.MIN_SIZE, Terminal.MAX_SIZE),
    rows = cellsIn(height, padding, cell.height).coerceIn(MIN_ROWS, Terminal.MAX_SIZE),
)

/** [row] is the first one shown, with its first [offset] pixels above the edge. */
internal data class ScrollPosition(val row: Long, val offset: Float = 0f)

/** Keeps the cursor in view if fewer rows fit than the screen has. If more fit, shows history back to [clearedAt]. */
internal fun followedRow(clearedAt: Long, screenTop: Long, lastRow: Long, cursorRow: Long, visible: Int): Long =
    minOf(lastRow - visible + 1, maxOf(screenTop, cursorRow - visible + 1)).coerceAtLeast(clearedAt)

/** Positive [pixels] show older rows. Null once it reaches [followed], where the view goes back to following. */
internal fun scrolled(from: ScrollPosition, pixels: Float, cellHeight: Int, firstRow: Long, followed: Long): ScrollPosition? {
    val y = from.offset - pixels
    val rows = floor(y / cellHeight)
    val row = from.row + rows.toLong()
    return when {
        row >= followed || firstRow >= followed -> null
        row < firstRow -> ScrollPosition(firstRow)
        else -> ScrollPosition(row, y - rows * cellHeight)
    }
}

/** Turns a drag into whole rows, for programs scrolled with arrow keys. */
internal class RowDrag {
    private var rest = 0f

    fun start() {
        rest = 0f
    }

    fun rows(pixels: Float, cellHeight: Int): Int {
        rest += pixels
        val rows = (rest / cellHeight).toInt()
        rest -= rows * cellHeight
        return rows
    }
}

internal fun extendedTo(anchor: CellRange, to: CellPosition) =
    CellRange(minOf(anchor.start, to), maxOf(anchor.end, to))

/** Empty if [range] doesn't reach [row]. */
internal fun selectedColumns(range: CellRange, row: Long, cols: Int): IntRange {
    if (row < range.start.row || row > range.end.row) return IntRange.EMPTY
    val first = if (row == range.start.row) range.start.col else 0
    val last = if (row == range.end.row) range.end.col else cols - 1
    return first..last
}

/** What a screen reader says for [row], without line and block characters. Null if there are no words. */
internal fun spokenText(row: ScreenRow, cols: Int): String? = buildString {
    row.text(to = cols).codePoints().forEach { appendCodePoint(if (isPicture(it)) ' '.code else it) }
}.trim().ifEmpty { null }
