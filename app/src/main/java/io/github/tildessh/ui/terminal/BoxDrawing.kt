package io.github.tildessh.ui.terminal

import kotlin.math.roundToInt

/**
 * U+2500-257F as the arms to the left, right, top and bottom of the cell: 0 none, 1 light, 2 heavy.
 * Double lines are heavy, rounded corners square and dashes solid. Diagonals have no arms.
 */
private const val ARMS =
    "1100" + "2200" + "0011" + "0022" + "1100" + "2200" + "0011" + "0022" + // 2500 lines, dashes
        "1100" + "2200" + "0011" + "0022" + "0101" + "0201" + "0102" + "0202" + // 2508 dashes, top left corner
        "1001" + "2001" + "1002" + "2002" + "0110" + "0210" + "0120" + "0220" + // 2510 top right, bottom left
        "1010" + "2010" + "1020" + "2020" + "0111" + "0211" + "0121" + "0112" + // 2518 bottom right, left tee
        "0122" + "0221" + "0212" + "0222" + "1011" + "2011" + "1021" + "1012" + // 2520 left tee, right tee
        "1022" + "2021" + "2012" + "2022" + "1101" + "2101" + "1201" + "2201" + // 2528 right tee, top tee
        "1102" + "2102" + "1202" + "2202" + "1110" + "2110" + "1210" + "2210" + // 2530 top tee, bottom tee
        "1120" + "2120" + "1220" + "2220" + "1111" + "2111" + "1211" + "2211" + // 2538 bottom tee, cross
        "1121" + "1112" + "1122" + "2121" + "1221" + "2112" + "1212" + "2221" + // 2540 cross
        "2212" + "2122" + "1222" + "2222" + "1100" + "2200" + "0011" + "0022" + // 2548 cross, dashes
        "2200" + "0022" + "0201" + "0102" + "0202" + "2001" + "1002" + "2002" + // 2550 double lines, top corners
        "0210" + "0120" + "0220" + "2010" + "1020" + "2020" + "0211" + "0122" + // 2558 bottom corners, left tee
        "0222" + "2011" + "1022" + "2022" + "2201" + "1102" + "2202" + "2210" + // 2560 tees
        "1120" + "2220" + "2211" + "1122" + "2222" + "0101" + "1001" + "1010" + // 2568 bottom tee, cross, rounded
        "0110" + "0000" + "0000" + "0000" + "1000" + "0010" + "0100" + "0001" + // 2570 rounded, diagonals, half lines
        "2000" + "0020" + "0200" + "0002" + "1200" + "0012" + "2100" + "0021" // 2578 half lines

/** U+2596-259F as bits: 1 top left, 2 top right, 4 bottom left, 8 bottom right. */
private val Quadrants = intArrayOf(4, 8, 1, 13, 9, 7, 11, 2, 6, 14)

/** In pixels within the cell. [alpha] is 0 to 255. */
internal fun interface RectSink {
    fun rect(left: Int, top: Int, right: Int, bottom: Int, alpha: Int)
}

private const val OPAQUE = 255

/** Line, block and private-use characters, such as a prompt's arrow. These are part of a picture, not text. */
internal fun isPicture(c: Int) = c in 0x2500..0x259F || c in 0xE000..0xF8FF || c in 0xF0000..0x10FFFD

/** Fills the cell to its edges, since font glyphs leave gaps. False if the font has to draw [c]. */
internal fun boxRects(c: Int, width: Int, height: Int, to: RectSink): Boolean {
    when (c) {
        in 0x2571..0x2573 -> return false
        in 0x2500..0x257F -> {
            val left = lineWidth(c, 0, width)
            val right = lineWidth(c, 1, width)
            val up = lineWidth(c, 2, width)
            val down = lineWidth(c, 3, width)
            // Each arm runs on through the ones it meets, so corners are filled.
            val across = maxOf(left, right)
            val along = maxOf(up, down)
            if (left > 0) to.rect(0, (height - left) / 2, (width + along) / 2, (height - left) / 2 + left, OPAQUE)
            if (right > 0) to.rect((width - along) / 2, (height - right) / 2, width, (height - right) / 2 + right, OPAQUE)
            if (up > 0) to.rect((width - up) / 2, 0, (width - up) / 2 + up, (height + across) / 2, OPAQUE)
            if (down > 0) to.rect((width - down) / 2, (height - across) / 2, (width - down) / 2 + down, height, OPAQUE)
        }
        0x2580 -> to.rect(0, 0, width, eighths(height, 4), OPAQUE)
        in 0x2581..0x2588 -> to.rect(0, eighths(height, 0x2588 - c), width, height, OPAQUE)
        in 0x2589..0x258F -> to.rect(0, 0, eighths(width, 0x2590 - c), height, OPAQUE)
        0x2590 -> to.rect(eighths(width, 4), 0, width, height, OPAQUE)
        in 0x2591..0x2593 -> to.rect(0, 0, width, height, (c - 0x2590) * 64)
        0x2594 -> to.rect(0, 0, width, eighths(height, 1), OPAQUE)
        0x2595 -> to.rect(eighths(width, 7), 0, width, height, OPAQUE)
        in 0x2596..0x259F -> {
            val quarters = Quadrants[c - 0x2596]
            val x = eighths(width, 4)
            val y = eighths(height, 4)
            if (quarters and 1 != 0) to.rect(0, 0, x, y, OPAQUE)
            if (quarters and 2 != 0) to.rect(x, 0, width, y, OPAQUE)
            if (quarters and 4 != 0) to.rect(0, y, x, height, OPAQUE)
            if (quarters and 8 != 0) to.rect(x, y, width, height, OPAQUE)
        }
        else -> return false
    }
    return true
}

/** [side] is 0 left, 1 right, 2 top, 3 bottom. */
private fun lineWidth(c: Int, side: Int, cellWidth: Int): Int {
    val light = (cellWidth / 9f).roundToInt().coerceAtLeast(1)
    return when (ARMS[(c - 0x2500) * 4 + side]) {
        '0' -> 0
        '1' -> light
        else -> light + 2 * (light / 2).coerceAtLeast(1)
    }
}

private fun eighths(size: Int, count: Int) = (size * count / 8f).roundToInt()
