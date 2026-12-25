package io.github.tildessh.ui.terminal

import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.withClip
import io.github.tildessh.core.terminal.CellStyle
import io.github.tildessh.core.terminal.ScreenRow
import io.github.tildessh.core.terminal.Terminal
import kotlin.math.roundToInt

private const val BLANK = ' '.code
private const val HIDDEN_END = '\u00BB'.code
private val PrintableAscii = BLANK..'~'.code

/**
 * Every column starts on a whole pixel, so a fallback font or right-to-left text can't shift its
 * neighbors. Buffers are reused, since this runs every frame. [fontSize] is in pixels.
 * [weightAdjustment] is Configuration.fontWeightAdjustment, for Android's Bold text setting.
 */
internal class CellRenderer(private val fontSize: Float, weightAdjustment: Int) {
    /** Normal, bold, italic, both. Android fakes the ones the font lacks. */
    private val paints = Array(4) { style ->
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, fontWeight(style and 1 != 0, weightAdjustment), style and 2 != 0)
            textSize = fontSize
        }
    }
    private val fill = Paint()
    private val ascii = CharArray(Terminal.MAX_SIZE)
    private val symbol = CharArray(2)

    val cell = cellSize(paints[0].advance(charArrayOf('M'), 1), fontSize)

    private val baseline: Int
    private val lineWidth = (fontSize / 14).roundToInt().coerceAtLeast(1)

    init {
        paints.forEach { it.textScaleX = cell.width / it.advance(charArrayOf('M'), 1) }
        val font = paints[0].fontMetrics
        baseline = ((cell.height - (font.descent - font.ascent)) / 2 - font.ascent).roundToInt()
    }

    private var canvas: Canvas? = null
    private var cellLeft = 0
    private var cellTop = 0
    private val boxes = RectSink { left, top, right, bottom, alpha ->
        fill.alpha = alpha
        canvas?.drawRect(
            (cellLeft + left).toFloat(),
            (cellTop + top).toFloat(),
            (cellLeft + right).toFloat(),
            (cellTop + bottom).toFloat(),
            fill,
        )
    }

    fun draw(canvas: Canvas, state: TerminalViewState, palette: TerminalPalette, showCursor: Boolean) {
        val screen = state.screen
        val selection = state.selection?.range
        val left = state.padding
        val height = state.size.height
        // Scrolled lines end at the padding, so none of the history shows while at rest.
        canvas.withClip(0, state.padding, state.size.width, height) {
            var number = state.top.row
            while (number <= screen.lastRow) {
                val y = state.rowTop(number).toInt()
                if (y >= height) break
                val row = screen.row(number)
                val cursorCol = if (showCursor && screen.cursorVisible && number == screen.cursorRow) screen.cursorCol else -1
                drawBackgrounds(this, row, screen.cols, left, y, palette)
                val selected = if (selection == null) IntRange.EMPTY else selectedColumns(selection, number, screen.cols)
                if (selected.isEmpty()) {
                    drawText(this, row, 0, screen.cols, left, y, cursorCol, palette)
                } else {
                    val after = selected.last + 1
                    drawCells(this, palette.selection, left, selected.first, after, y)
                    drawText(this, row, 0, selected.first, left, y, cursorCol, palette)
                    drawText(this, row, selected.first, after, left, y, cursorCol, palette, selected = true)
                    drawText(this, row, after, screen.cols, left, y, cursorCol, palette)
                }
                if (cursorCol >= 0) drawCursor(this, row, cursorCol, left, y, palette)
                // Copying includes the hidden end, so the user should know about it.
                if (row.hidesText(screen.cols)) {
                    drawSymbol(this, HIDDEN_END, left + screen.cols * cell.width, y, paints[0], palette.cursor, width = left)
                }
                number++
            }
        }
    }

    private fun drawBackgrounds(canvas: Canvas, row: ScreenRow, cols: Int, left: Int, y: Int, palette: TerminalPalette) {
        val end = minOf(row.length, cols)
        var col = 0
        while (col < end) {
            val until = styleEnd(row, col, end)
            palette.resolve(row.style(col))
            if (palette.background != palette.defaultBackground) drawCells(canvas, palette.background, left, col, until, y)
            col = until
        }
    }

    private fun drawText(
        canvas: Canvas,
        row: ScreenRow,
        from: Int,
        to: Int,
        left: Int,
        y: Int,
        cursorCol: Int,
        palette: TerminalPalette,
        selected: Boolean = false,
    ) {
        val end = minOf(row.length, to)
        var col = from
        while (col < end) {
            val until = styleEnd(row, col, end)
            val style = row.style(col)
            if (!style.hidden) {
                palette.resolve(style, selected)
                drawRun(canvas, row, style, col, until, left, y, cursorCol, palette)
            }
            col = until
        }
    }

    /** Leaves the cursor's cell to [drawCursor]. */
    private fun drawRun(
        canvas: Canvas,
        row: ScreenRow,
        style: CellStyle,
        from: Int,
        until: Int,
        left: Int,
        y: Int,
        cursorCol: Int,
        palette: TerminalPalette,
    ) {
        val paint = paintFor(style)
        var col = from
        while (col < until) {
            val c = row.codePoint(col)
            if (col == cursorCol || c <= BLANK) {
                col++
            } else if (c in PrintableAscii) {
                val start = col
                var length = 0
                while (col < until && col != cursorCol) {
                    val next = row.codePoint(col).let { if (it == 0) BLANK else it }
                    if (next !in PrintableAscii) break
                    ascii[length++] = next.toChar()
                    col++
                }
                paint.color = palette.text
                canvas.drawTextRun(ascii, 0, length, 0, length, x(left, start), (y + baseline).toFloat(), false, paint)
            } else {
                drawSymbol(canvas, c, left + col * cell.width, y, paint, if (isPicture(c)) palette.picture else palette.text)
                col++
            }
        }
        if (style.underline) drawLine(canvas, palette.text, left, from, until, y + baseline + lineWidth)
        if (style.strikethrough) drawLine(canvas, palette.text, left, from, until, y + baseline - (fontSize * STRIKE_HEIGHT).roundToInt())
    }

    private fun drawCursor(canvas: Canvas, row: ScreenRow, col: Int, left: Int, y: Int, palette: TerminalPalette) {
        drawCells(canvas, palette.cursor, left, col, col + 1, y)
        val c = row.codePoint(col)
        val style = row.style(col)
        if (c > BLANK && !style.hidden) drawSymbol(canvas, c, left + col * cell.width, y, paintFor(style), palette.cursorText)
    }

    /** Shrinks a character that is wider than its cell. */
    private fun drawSymbol(canvas: Canvas, c: Int, x: Int, y: Int, paint: Paint, color: Int, width: Int = cell.width) {
        if (c in 0x2500..0x259F) {
            this.canvas = canvas
            cellLeft = x
            cellTop = y
            fill.color = color
            if (boxRects(c, cell.width, cell.height, boxes)) return
        }
        val length = Character.toChars(c, symbol, 0)
        val advance = paint.advance(symbol, length)
        if (advance > width + 0.5f) paint.textSize = fontSize * width / advance
        paint.color = color
        canvas.drawTextRun(symbol, 0, length, 0, length, x.toFloat(), (y + baseline).toFloat(), false, paint)
        paint.textSize = fontSize
    }

    private fun drawCells(canvas: Canvas, color: Int, left: Int, from: Int, until: Int, y: Int) {
        fill.color = color
        canvas.drawRect(x(left, from), y.toFloat(), x(left, until), (y + cell.height).toFloat(), fill)
    }

    private fun drawLine(canvas: Canvas, color: Int, left: Int, from: Int, until: Int, y: Int) {
        fill.color = color
        canvas.drawRect(x(left, from), y.toFloat(), x(left, until), (y + lineWidth).toFloat(), fill)
    }

    private fun x(left: Int, col: Int) = (left + col * cell.width).toFloat()

    private fun paintFor(style: CellStyle) =
        paints[(if (style.bold) 1 else 0) or (if (style.italic) 2 else 0)]

    private fun styleEnd(row: ScreenRow, from: Int, end: Int): Int {
        val style = row.style(from)
        var col = from + 1
        while (col < end && row.style(col) == style) col++
        return col
    }

    // Not measureText, which rounds up to a whole pixel.
    private fun Paint.advance(text: CharArray, length: Int) = getRunAdvance(text, 0, length, 0, length, false, length)

    private companion object {
        /** Distance above the baseline, as a part of the font size. */
        const val STRIKE_HEIGHT = 0.28f
    }
}

/** Matches the weights Compose uses in the rest of the app. */
internal fun fontWeight(bold: Boolean, adjustment: Int): Int {
    val weight = if (bold) 700 else 400
    return if (adjustment == Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED) weight else (weight + adjustment).coerceIn(1, 1000)
}
