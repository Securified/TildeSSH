package io.github.tildessh.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import kotlin.system.measureNanoTime

private const val ESC = "\u001B"
private const val CSI = "\u001B["

/** Random but repeatable output, since a server can send anything. */
class TerminalHostileTest {
    private fun Random.char() = when (nextInt(6)) {
        0 -> nextInt(0, 0x20).toChar()
        1 -> nextInt(0x7F, 0xA0).toChar()
        2 -> nextInt(0xD800, 0xE000).toChar()
        3 -> nextInt(0x10000).toChar()
        else -> nextInt(0x20, 0x7F).toChar()
    }

    private fun Random.number() = when (nextInt(6)) {
        0 -> ""
        1 -> "0"
        2 -> nextInt().toString().removePrefix("-")
        3 -> "9".repeat(nextInt(1, 40))
        else -> nextInt(1, 30).toString()
    }

    private fun Random.params() = buildString {
        repeat(nextInt(if (nextInt(10) == 0) 60 else 5)) { append(number(), if (nextInt(6) == 0) ":" else ";") }
        append(number())
    }

    private fun Random.sequence(): String = when (nextInt(8)) {
        0 -> ESC + "78DEHMc=>".random(this)
        1 -> ESC + "()".random(this) + "0BA".random(this)
        2 -> CSI + "?" + listOf(1, 6, 7, 25, 47, 1047, 1048, 1049, 2004, nextInt(3_000)).random(this) + "hl".random(this)
        3 -> CSI + params() + "m"
        4 -> CSI + number() + ";" + number() + "Hr".random(this)
        5 -> CSI + listOf("!p", "4h", "4l", "c", "5n", "6n").random(this)
        else -> CSI + params() + "@ABCDEFGHJKLMPSTXZ`bdfgr".random(this)
    }

    private fun Random.broken(): String {
        val start = listOf(ESC, CSI, "$CSI?", "$ESC]", "${ESC}P", "${ESC}_", "$ESC(", "$CSI>", "$CSI!").random(this)
        return start + (0 until nextInt(6)).map { char() }.joinToString("")
    }

    private fun Random.output(length: Int, kind: Int) = buildString {
        while (this.length < length) {
            when (if (kind == ANY) nextInt(ANY) else kind) {
                0 -> append(char())
                1 -> append(sequence())
                2 -> append(broken())
                3 -> append("\r\n\b\t \n".random(this@output))
                else -> repeat(nextInt(1, 30)) { append(nextInt(0x20, 0x7F).toChar()) }
            }
        }
    }

    private class Checked(random: Random) {
        val replies = mutableListOf<String>()
        val history = random.nextInt(0, 40)
        val terminal = Terminal(random.nextInt(1, 90), random.nextInt(1, 40), history, reply = { replies += it })
        var widest = terminal.cols

        fun check(where: String, fed: Int) {
            val s = terminal.snapshot()
            assertEquals(where, terminal.cols to terminal.rows, s.cols to s.rows)
            assertTrue(where, s.cursorCol in 0 until s.cols && s.cursorRow in s.screenTop..s.lastRow)
            assertTrue(where, s.screenTop - s.firstRow in 0..history)
            for (n in s.firstRow..s.lastRow) {
                val row = s.row(n)
                assertTrue(where, row.codePoints.size <= widest && row.codePoints.size == row.styles.size)
                for (c in row.codePoints) assertTrue("$where: shows $c", c == 0 || c in 0x20..0x7E || c >= 0xA0 && c !in 0xD800..0xDFFF)
                for (style in row.styles) assertEquals(where, 0, style ushr 57)
            }
            assertTrue(where, replies.size <= fed / 3)
            for (reply in replies) assertTrue(where, reply.matches(REPLY))
            replies.clear()
        }
    }

    @Test fun nothingBreaksIt() {
        for (seed in 1..600) {
            val random = Random(seed)
            val checked = Checked(random)
            val terminal = checked.terminal
            repeat(20) { round ->
                val where = "seed $seed round $round"
                val output = random.output(400, kind = seed % (ANY + 1))
                terminal.feed(output)
                if (random.nextInt(4) == 0) {
                    terminal.resize(random.nextInt(0, 90), random.nextInt(0, 40))
                    checked.widest = maxOf(checked.widest, terminal.cols)
                }
                if (random.nextInt(8) == 0) terminal.userHasTyped = !terminal.userHasTyped
                if (random.nextInt(20) == 0) terminal.appendNotice("[notice]")
                checked.check(where, output.length)
            }
            // ESC ends any sequence, and a reset puts everything back.
            terminal.feed("${ESC}c")
            terminal.resize(20, 5)
            terminal.feed("\r\nready")
            val s = terminal.snapshot()
            assertEquals("seed $seed", "ready", s.row(s.cursorRow).text())
            assertEquals("seed $seed", CellStyle.DEFAULT, s.row(s.cursorRow).style(0))
            assertEquals("seed $seed", 5, s.cursorCol)
        }
    }

    @Test fun anyScreenCanBeCopied() {
        for (seed in 1..100) {
            val random = Random(seed)
            val s = Terminal(random.nextInt(2, 40), random.nextInt(2, 20), 30).apply { feed(random.output(4_000, ANY)) }.snapshot()
            val all = s.text()
            assertTrue(all.none { it < ' ' && it != '\n' })
            repeat(50) {
                val at = CellPosition(random.nextLong(s.firstRow - 2, s.lastRow + 3), random.nextInt(-2, 45))
                val word = s.wordAt(at) ?: return@repeat
                assertTrue("seed $seed", word.start <= at && at <= word.end && s.text(word).isNotBlank())
            }
        }
    }

    @Test fun howItIsCutMakesNoDifference() {
        for (seed in 1..200) {
            val output = Random(seed).output(2_000, ANY)
            val whole = Terminal(20, 6, 50).apply { feed(output) }.snapshot()
            val cut = Terminal(20, 6, 50).apply { output.forEach { feed(it.toString()) } }.snapshot()
            assertEquals("seed $seed", whole.text(), cut.text())
            assertEquals("seed $seed", CellPosition(whole.cursorRow, whole.cursorCol), CellPosition(cut.cursorRow, cut.cursorCol))
        }
    }

    @Test fun repliesAreShortHoweverManyAreAskedFor() {
        var count = 0
        var longest = 0
        val terminal = Terminal(Terminal.MAX_SIZE, Terminal.MAX_SIZE, reply = {
            count++
            longest = maxOf(longest, it.length)
        })
        terminal.feed("${CSI}9999;9999H" + "${CSI}6n${CSI}5n${CSI}c".repeat(10_000))
        assertEquals(30_000, count)
        assertEquals("${CSI}1000;1000R".length, longest)
    }

    /** Mostly the inputs that cost the most work per byte. The limit leaves room for slow test machines. */
    @Test(timeout = 60_000) fun outputIsFast() {
        val inputs = listOf(
            "a line of ordinary output, as from a long build\r\n", "y\r\n", "${CSI}1;38;5;200mword${CSI}m ",
            "${CSI}2J", "x${CSI}9999b", "${CSI}9999L", "${CSI}41m${CSI}9999S", "$CSI?1049hx$CSI?1049l", "${ESC}M",
            "${CSI}9999@", "${CSI}9999Z", "${CSI}41m" + "${CSI}2J".repeat(2_000),
        )
        for (input in inputs) for (typed in listOf(true, false)) {
            val terminal = Terminal(60, 50).apply { userHasTyped = typed }
            val chunk = input.repeat((8_192 / input.length).coerceAtLeast(1))
            repeat(1_000_000 / chunk.length) {
                terminal.feed(chunk)
                terminal.snapshot()
            }
        }
    }

    /** Until something is typed, a clear looks for text to keep. It must skip rows it has just blanked. */
    @Test fun clearingABlankScreenIsFastBeforeTyping() {
        fun best(typed: Boolean) = (1..5).minOf {
            val terminal = Terminal(200, 200).apply { userHasTyped = typed }
            measureNanoTime { terminal.feed("${CSI}41m" + "${CSI}2J".repeat(2_000)) }
        }
        val plain = best(typed = true)
        val looking = best(typed = false)
        assertTrue("$looking ns, and $plain ns once typed", looking < 10 * plain)
    }

    private companion object {
        /** Every kind of output mixed. */
        const val ANY = 5
        val REPLY = Regex("\u001B\\[(\\?1;2c|0n|[1-9]\\d{0,3};[1-9]\\d{0,3}R)")
    }
}
