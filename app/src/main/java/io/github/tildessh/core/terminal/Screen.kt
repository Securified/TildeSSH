package io.github.tildessh.core.terminal

/** What ESC 7 saves. Rows and columns count from 0. */
internal data class Cursor(
    var x: Int = 0,
    var y: Int = 0,
    /** The last column is filled and the next character goes on the next row. */
    var wrapPending: Boolean = false,
    var style: CellStyle = CellStyle.DEFAULT,
    /** DEC line drawing instead of ASCII. */
    var g0Lines: Boolean = false,
    var g1Lines: Boolean = false,
    var useG1: Boolean = false,
    /** Rows count from the top margin, and the cursor stays inside the margins. */
    var origin: Boolean = false,
) {
    val drawsLines get() = if (useG1) g1Lines else g0Lines
}

/**
 * A grid of cells with its cursor, its margins and up to [maxHistory] lines that scrolled off the top.
 * Blanks take the background of the cursor's style, as in xterm.
 */
internal class Screen(cols: Int, rows: Int, private val maxHistory: Int) {
    var cols = cols
        private set
    var rows = rows
        private set
    var cursor = Cursor()
    private var saved = Cursor()

    private var grid = Array(rows) { ScreenRow.BLANK }
    private val history = ArrayDeque<ScreenRow>()

    private var firstRow = 0L
    private val screenTop get() = firstRow + history.size

    /** History rows below this number are from before the screen was last cleared. */
    private var clearedAt = 0L

    /** The scroll margins, both included. */
    private var top = 0
    private var bottom = rows - 1

    fun snapshot(cursorVisible: Boolean, alternate: Boolean): ScreenSnapshot {
        grid.forEach { it.shared = true }
        val lines = ArrayList<ScreenRow>(history.size + rows)
        lines.addAll(history)
        lines.addAll(grid)
        return ScreenSnapshot(lines, firstRow, maxOf(firstRow, clearedAt), cols, rows, cursor.y, cursor.x, cursorVisible, alternate)
    }

    fun transcript(): List<ScreenRow> {
        grid.forEach { it.shared = true }
        return (history + grid).dropLastWhile { it.isBlank }
    }

    fun put(codePoint: Int, autowrap: Boolean, insert: Boolean) {
        if (cursor.wrapPending && autowrap) wrap()
        val x = cursor.x
        val row = editable(cursor.y)
        if (insert) row.shiftRight(x, 1)
        row.codePoints[x] = codePoint
        row.styles[x] = cursor.style.bits
        if (x == cols - 1) {
            row.wrapped = false
            cursor.wrapPending = true
        } else {
            cursor.x = x + 1
        }
    }

    private fun wrap() {
        // Below the margins the last row doesn't scroll, so the text starts over on it.
        val moves = cursor.y == bottom || cursor.y < rows - 1
        index()
        cursor.x = 0
        if (moves) writable(cursor.y - 1).wrapped = true
    }

    fun appendRow(row: ScreenRow) {
        grid[cursor.y] = row
        index()
        if (row.wrapped) writable(cursor.y - 1).wrapped = true
    }

    fun startLineBelowText() {
        val lastText = grid.indexOfLast { !it.isBlank }
        moveToColumn(0)
        if (lastText >= cursor.y) {
            cursor.y = lastText
            index()
        }
        endLine(cursor.y - 1)
    }

    /** From 0, or from the top margin in origin mode. */
    fun moveTo(y: Int, x: Int) {
        val c = cursor
        c.y = if (c.origin) (top + y).coerceAtMost(bottom) else y.coerceAtMost(rows - 1)
        moveToColumn(x)
    }

    fun moveToRow(y: Int) = moveTo(y, cursor.x)

    fun moveToColumn(x: Int) {
        cursor.x = x.coerceIn(0, cols - 1)
        cursor.wrapPending = false
    }

    val addressedRow get() = if (cursor.origin) cursor.y - top else cursor.y

    /** Stops at the margin, unless the cursor is already past it. */
    fun moveUp(n: Int) {
        cursor.y = (cursor.y - n).coerceAtLeast(if (cursor.y >= top) top else 0)
        cursor.wrapPending = false
    }

    fun moveDown(n: Int) {
        cursor.y = (cursor.y + n).coerceAtMost(if (cursor.y <= bottom) bottom else rows - 1)
        cursor.wrapPending = false
    }

    fun index() {
        if (cursor.y == bottom) scrollUp(1) else moveDown(1)
        cursor.wrapPending = false
    }

    fun reverseIndex() {
        if (cursor.y == top) scrollDown(1) else moveUp(1)
        cursor.wrapPending = false
    }

    fun saveCursor() {
        saved = cursor.copy()
    }

    fun restoreCursor() {
        cursor = saved.copy()
        if (cursor.origin) cursor.y = cursor.y.coerceIn(top, bottom)
    }

    /** Margins that don't hold two rows are ignored, as in xterm. */
    fun setMargins(top: Int, bottom: Int) {
        val last = bottom.coerceAtMost(rows - 1)
        if (top >= last) return
        this.top = top
        this.bottom = last
        moveTo(0, 0)
    }

    /** Resets everything but the text and the cursor's place. */
    fun reset() {
        top = 0
        bottom = rows - 1
        cursor = Cursor(cursor.x, cursor.y)
        saved = Cursor()
    }

    fun scrollUp(n: Int) {
        val count = minOf(n, bottom - top + 1)
        if (top == 0) for (y in 0 until count) addToHistory(grid[y])
        shiftUp(top, count)
    }

    fun scrollDown(n: Int) = shiftDown(top, n)

    fun insertLines(n: Int) {
        if (cursor.y !in top..bottom) return
        shiftDown(cursor.y, n)
        moveToColumn(0)
    }

    fun deleteLines(n: Int) {
        if (cursor.y !in top..bottom) return
        shiftUp(cursor.y, n)
        moveToColumn(0)
    }

    private fun shiftUp(from: Int, n: Int) {
        val count = minOf(n, bottom - from + 1)
        endLine(from - 1)
        endLine(bottom)
        grid.copyInto(grid, from, from + count, bottom + 1)
        grid.fill(blankRow(), bottom + 1 - count, bottom + 1)
    }

    private fun shiftDown(from: Int, n: Int) {
        val count = minOf(n, bottom - from + 1)
        endLine(from - 1)
        endLine(bottom - count)
        grid.copyInto(grid, from + count, from, bottom + 1 - count)
        grid.fill(blankRow(), from, from + count)
    }

    /** The row below [y] is about to change, so the two are no longer one line. */
    private fun endLine(y: Int) {
        if (y >= 0 && grid[y].wrapped) writable(y).wrapped = false
    }

    private fun addToHistory(row: ScreenRow) {
        if (maxHistory == 0) {
            firstRow++
            return
        }
        val length = row.length
        history.addLast((if (length < row.codePoints.size) row.copy(length) else row).apply { shared = true })
        if (history.size > maxHistory) {
            history.removeFirst()
            firstRow++
        }
    }

    fun dropHistory() {
        firstRow += history.size
        history.clear()
    }

    fun insertCells(n: Int) {
        editable(cursor.y).shiftRight(cursor.x, minOf(n, cols - cursor.x))
        cursor.wrapPending = false
    }

    fun deleteCells(n: Int) {
        val row = editable(cursor.y)
        val count = minOf(n, cols - cursor.x)
        row.codePoints.copyInto(row.codePoints, cursor.x, cursor.x + count, cols)
        row.styles.copyInto(row.styles, cursor.x, cursor.x + count, cols)
        erase(cursor.y, cols - count, cols)
        cursor.wrapPending = false
    }

    private fun ScreenRow.shiftRight(from: Int, count: Int) {
        codePoints.copyInto(codePoints, from + count, from, cols - count)
        styles.copyInto(styles, from + count, from, cols - count)
        codePoints.fill(0, from, from + count)
        styles.fill(cursor.style.erased.bits, from, from + count)
        wrapped = false
    }

    fun eraseCells(n: Int) {
        erase(cursor.y, cursor.x, cursor.x + minOf(n, cols - cursor.x))
        cursor.wrapPending = false
    }

    fun eraseRight() = eraseCells(cols)

    fun eraseLeft() {
        erase(cursor.y, 0, cursor.x + 1)
        cursor.wrapPending = false
    }

    fun eraseLine() {
        erase(cursor.y, 0, cols)
        cursor.wrapPending = false
    }

    fun eraseBelow() {
        eraseRight()
        grid.fill(blankRow(), cursor.y + 1, rows)
    }

    fun eraseAbove() {
        eraseLeft()
        grid.fill(blankRow(), 0, cursor.y)
    }

    fun clear(keep: Boolean) {
        if (keep) for (y in 0..grid.indexOfLast { !it.isBlank }) addToHistory(grid[y])
        grid.fill(blankRow())
        clearedAt = screenTop
        cursor.wrapPending = false
    }

    private fun erase(y: Int, from: Int, to: Int) {
        if (from == 0 && to == cols) {
            grid[y] = blankRow()
            return
        }
        val row = editable(y)
        row.codePoints.fill(0, from, to)
        row.styles.fill(cursor.style.erased.bits, from, to)
        if (to == cols) row.wrapped = false
    }

    private fun blankRow() = ScreenRow.blank(cols, cursor.style.erased)

    /** The row at [y], copied first if it is shared or too short. */
    private fun writable(y: Int): ScreenRow {
        val row = grid[y]
        if (!row.shared && row.codePoints.size >= cols) return row
        return row.copy(maxOf(cols, row.codePoints.size)).also { grid[y] = it }
    }

    /** Like [writable], but drops cells hidden by a narrower screen, or they would be copied with new text. */
    private fun editable(y: Int): ScreenRow {
        val row = writable(y)
        if (row.codePoints.size > cols) {
            row.codePoints = row.codePoints.copyOf(cols)
            row.styles = row.styles.copyOf(cols)
            row.wrapped = false
        }
        return row
    }

    /** Lines above the cursor aren't lost: they move to the history and back. */
    fun resize(cols: Int, rows: Int) {
        val lines = ArrayDeque(grid.asList())
        var moved = 0
        while (lines.size > rows && lines.lastIndex > cursor.y && lines.last().isBlank) lines.removeLast()
        while (lines.size > rows && cursor.y + moved > 0) {
            addToHistory(lines.removeFirst())
            moved--
        }
        while (lines.size > rows) lines.removeLast()
        // Rows from before a clear stay away, or closing the keyboard would undo Ctrl+L.
        while (lines.size < rows && history.isNotEmpty() && screenTop > clearedAt) {
            lines.addFirst(history.removeLast())
            moved++
        }
        while (lines.size < rows) lines.addLast(ScreenRow.BLANK)

        grid = lines.toTypedArray()
        this.rows = rows
        top = 0
        bottom = rows - 1
        for (c in listOf(cursor, saved)) {
            c.y = (c.y + moved).coerceIn(0, rows - 1)
            if (c.wrapPending && cols != this.cols) {
                c.wrapPending = false
                c.x++
            }
            c.x = c.x.coerceAtMost(cols - 1)
        }
        this.cols = cols
    }
}
