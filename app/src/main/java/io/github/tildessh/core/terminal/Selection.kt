package io.github.tildessh.core.terminal

/** [row] is numbered as in [ScreenSnapshot]. Ordered as text is read. */
data class CellPosition(val row: Long, val col: Int) : Comparable<CellPosition> {
    override fun compareTo(other: CellPosition): Int = compareValuesBy(this, other, CellPosition::row, CellPosition::col)
}

/** Both ends are included, with whole rows between them. */
data class CellRange(val start: CellPosition, val end: CellPosition)

/**
 * What a long press on [at] selects, or null if that cell shows no text. A word ends at a blank, a quote,
 * a bracket, one of `|;,` or a line-drawing character, so a path or URL is one word. It can span soft-wrapped
 * rows. A press on a separator selects just that cell.
 *
 * Both ends are on the screen, even if the word goes on in the part of a row that a narrower screen hides.
 * [text] includes that part.
 */
fun ScreenSnapshot.wordAt(at: CellPosition): CellRange? {
    if (at.row !in firstRow..lastRow || at.col !in 0 until cols || !row(at.row).hasText(at.col)) return null
    if (!isWord(at)) return CellRange(at, at)
    fun CellPosition.onScreen() = copy(col = minOf(col, cols - 1))
    return CellRange(
        generateSequence(at) { before(it).takeIf(::isWord) }.last().onScreen(),
        generateSequence(at) { after(it).takeIf(::isWord) }.last().onScreen(),
    )
}

/** May return a column of -1 at the start of a line. */
private fun ScreenSnapshot.before(at: CellPosition): CellPosition =
    if (at.col == 0 && at.row > firstRow && row(at.row - 1).wrapped) CellPosition(at.row - 1, row(at.row - 1).length - 1)
    else CellPosition(at.row, at.col - 1)

private fun ScreenSnapshot.after(at: CellPosition): CellPosition =
    if (at.row < lastRow && row(at.row).wrapped && at.col == row(at.row).length - 1) CellPosition(at.row + 1, 0)
    else CellPosition(at.row, at.col + 1)

private fun ScreenSnapshot.isWord(at: CellPosition): Boolean {
    if (at.col < 0 || !row(at.row).hasText(at.col)) return false
    val c = row(at.row).codePoint(at.col)
    return c !in LINES_AND_BLOCKS && (c > 0xFFFF || c.toChar() !in SEPARATORS)
}

private const val SEPARATORS = "\"'`\u00AB\u00BB\u2018\u2019\u201C\u201D()[]{}<>|;,"
private val LINES_AND_BLOCKS = 0x2500..0x259F

/**
 * The text in [range], with soft-wrapped rows joined and blanks at the end of a line dropped. Cells and rows
 * outside the snapshot are ignored. A row taken whole includes the end that a narrower screen hides.
 */
fun ScreenSnapshot.text(range: CellRange): String {
    val text = StringBuilder()
    val last = minOf(range.end.row, lastRow)
    for (number in maxOf(range.start.row, firstRow)..last) {
        val row = row(number)
        val from = if (number == range.start.row) range.start.col.coerceAtLeast(0) else 0
        val whole = number < range.end.row || range.end.col >= cols - 1
        text.append(row.text(from, if (whole) row.length else range.end.col + 1))
        if (number < last && row.wrapped) continue
        while (text.isNotEmpty() && text.last() == ' ') text.setLength(text.length - 1)
        if (number < last) text.append('\n')
    }
    return text.toString()
}

fun ScreenSnapshot.text(rows: LongRange = firstRow..lastRow): String =
    if (rows.isEmpty()) "" else text(CellRange(CellPosition(rows.first, 0), CellPosition(rows.last, cols - 1))).trimEnd('\n')
