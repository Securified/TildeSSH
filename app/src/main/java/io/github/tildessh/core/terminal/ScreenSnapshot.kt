package io.github.tildessh.core.terminal

/** One line of the grid. A row that a [ScreenSnapshot] holds never changes, so it can be read on any thread. */
class ScreenRow internal constructor(
    internal var codePoints: IntArray,
    internal var styles: LongArray,
    wrapped: Boolean = false,
    private val madeBlank: Boolean = false,
) {
    /** Set once anything else can see this row, which must then be copied before writing. Under the terminal's lock. */
    internal var shared = madeBlank

    /** Can be more than the screen's columns, since a narrower screen hides the end of a line. */
    val length: Int
        get() {
            var end = codePoints.size
            while (end > 0 && codePoints[end - 1] == 0 && styles[end - 1] == 0L) end--
            return end
        }

    /** The line goes on in the next row. */
    var wrapped: Boolean = wrapped
        internal set

    /** A row made blank isn't searched, or clearing the same screen repeatedly would search all of it each time. */
    internal val isBlank: Boolean get() = madeBlank || codePoints.indices.none(::hasText)

    /** The code point in [col], or 0 if the cell is empty or past [length]. Never a control character. */
    fun codePoint(col: Int): Int = if (col < codePoints.size) codePoints[col] else 0

    fun style(col: Int): CellStyle = if (col < styles.size) CellStyle(styles[col]) else CellStyle.DEFAULT

    internal fun hasText(col: Int): Boolean {
        val c = codePoint(col)
        return c != 0 && !Character.isSpaceChar(c) && !style(col).hidden
    }

    internal fun hidesText(cols: Int): Boolean = (cols until codePoints.size).any(::hasText)

    /** Has a space for each empty or hidden cell, and stops at [length]. */
    fun text(from: Int = 0, to: Int = length): String {
        val end = minOf(to, length)
        if (from >= end) return ""
        return StringBuilder(end - from).apply {
            for (col in from until end) {
                val c = codePoints[col]
                if (c == 0 || style(col).hidden) append(' ') else appendCodePoint(c)
            }
        }.toString()
    }

    internal fun copy(size: Int) = ScreenRow(codePoints.copyOf(size), styles.copyOf(size), wrapped)

    internal companion object {
        /** Shared by every untouched row, so clearing the screen costs next to nothing. */
        val BLANK = ScreenRow(IntArray(0), LongArray(0), madeBlank = true)

        fun blank(cols: Int, style: CellStyle): ScreenRow =
            if (style == CellStyle.DEFAULT) BLANK
            else ScreenRow(IntArray(cols), LongArray(cols).apply { fill(style.bits) }, madeBlank = true)
    }
}

/**
 * The history followed by the screen, at one moment. Immutable, and cheap to make because rows are shared.
 *
 * Rows are numbered from the start of the session, and a line keeps its number when it scrolls or older
 * lines are dropped. Numbers don't carry over when [alternate] changes.
 */
class ScreenSnapshot internal constructor(
    private val lines: List<ScreenRow>,
    /** The oldest row kept. The history is [firstRow] until [screenTop]. */
    val firstRow: Long,
    /** Rows before this one are from before the screen was last cleared. Never after [screenTop]. */
    val clearedAt: Long,
    val cols: Int,
    val rows: Int,
    cursorY: Int,
    /** After a character in the last column the cursor stays on it until the next one wraps. */
    val cursorCol: Int,
    val cursorVisible: Boolean,
    /** Full-screen programs use the alternate screen, which has no history. */
    val alternate: Boolean,
) {
    val screenTop: Long = firstRow + lines.size - rows

    val lastRow: Long get() = screenTop + rows - 1

    val cursorRow: Long = screenTop + cursorY

    fun row(number: Long): ScreenRow = lines[(number - firstRow).toInt()]

    companion object {
        val EMPTY: ScreenSnapshot = Terminal().snapshot()
    }
}
