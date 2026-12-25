package io.github.tildessh.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val WIDTH = 11
private const val HEIGHT = 21

class BoxDrawingTest {
    private fun draw(c: Int): Array<IntArray> {
        val pixels = Array(HEIGHT) { IntArray(WIDTH) }
        assertTrue(boxRects(c, WIDTH, HEIGHT) { left, top, right, bottom, alpha ->
            for (y in top until bottom) for (x in left until right) pixels[y][x] = alpha
        })
        return pixels
    }

    private fun Array<IntArray>.left() = count { it.first() != 0 }
    private fun Array<IntArray>.right() = count { it.last() != 0 }
    private fun Array<IntArray>.top() = first().count { it != 0 }
    private fun Array<IntArray>.bottom() = last().count { it != 0 }

    /** Line width at each edge: left, right, top, bottom. */
    private fun edges(c: Char) = draw(c.code).let { listOf(it.left(), it.right(), it.top(), it.bottom()) }

    @Test fun linesReachTheEdgesTheyShould() {
        assertEquals(listOf(1, 1, 0, 0), edges('─'))
        assertEquals(listOf(0, 0, 1, 1), edges('│'))
        assertEquals(listOf(3, 3, 0, 0), edges('━'))
        assertEquals(listOf(0, 1, 0, 1), edges('┌'))
        assertEquals(listOf(1, 0, 0, 1), edges('┐'))
        assertEquals(listOf(0, 1, 1, 0), edges('└'))
        assertEquals(listOf(1, 0, 1, 0), edges('┘'))
        assertEquals(listOf(0, 1, 1, 1), edges('├'))
        assertEquals(listOf(1, 0, 1, 1), edges('┤'))
        assertEquals(listOf(1, 1, 0, 1), edges('┬'))
        assertEquals(listOf(1, 1, 1, 0), edges('┴'))
        assertEquals(listOf(1, 1, 1, 1), edges('┼'))
        assertEquals(listOf(3, 3, 1, 1), edges('┿'))
        assertEquals(listOf(0, 1, 3, 3), edges('┠'))
        assertEquals(listOf(3, 1, 1, 1), edges('┽'))
        assertEquals(listOf(3, 3, 3, 3), edges('╬'))
        assertEquals(listOf(0, 3, 0, 1), edges('╒'))
        assertEquals(listOf(0, 1, 0, 1), edges('╭'))
        assertEquals(listOf(1, 0, 0, 0), edges('╴'))
        assertEquals(listOf(0, 0, 3, 1), edges('╿'))
    }

    @Test fun armsMeetInTheMiddle() {
        for (c in 0x2500..0x257F) {
            if (c in 0x2571..0x2577 || c in 0x2578..0x257B) continue
            assertTrue(Integer.toHexString(c), draw(c)[HEIGHT / 2][WIDTH / 2] != 0)
        }
    }

    @Test fun barsGrowInEighths() {
        val lower = (0x2581..0x2588).map { c -> draw(c).count { it.any { pixel -> pixel != 0 } } }
        val left = (0x258F downTo 0x2589).map { c -> draw(c).first().count { it != 0 } }
        assertEquals(lower.sorted().distinct(), lower)
        assertEquals(HEIGHT, lower.last())
        assertEquals(left.sorted().distinct(), left)
        assertEquals(HEIGHT * WIDTH, area(0x2580) + area(0x2584))
        assertEquals(HEIGHT * WIDTH, area(0x258C) + area(0x2590))
        assertEquals(HEIGHT * WIDTH, area(0x259A) + area(0x259E))
    }

    private fun area(c: Int) = draw(c).sumOf { row -> row.count { it != 0 } }

    @Test fun shadesGetDarker() =
        assertEquals(listOf(64, 128, 192), (0x2591..0x2593).map { draw(it)[0][0] })

    @Test fun theRestIsLeftToTheFont() {
        assertFalse(boxRects('A'.code, WIDTH, HEIGHT) { _, _, _, _, _ -> })
        assertFalse(boxRects('╱'.code, WIDTH, HEIGHT) { _, _, _, _, _ -> })
    }
}
