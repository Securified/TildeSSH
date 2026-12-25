package io.github.tildessh.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Replays recorded programs and compares the result with the screens tmux showed.
 * resources/terminal/index.txt describes the files and where tmux differs from xterm.
 */
class RecordingsTest {
    @Test fun wholeRecordings() = replayAll { listOf(it) }

    @Test fun oneByteAtATime() = replayAll { bytes -> bytes.map { byteArrayOf(it) } }

    @Test fun cutAtRandom() {
        for (seed in 1..10) {
            val random = Random(seed)
            replayAll("seed $seed") { bytes ->
                val pieces = mutableListOf<ByteArray>()
                var from = 0
                while (from < bytes.size) {
                    val to = minOf(bytes.size, from + random.nextInt(1, if (random.nextBoolean()) 8 else 200))
                    pieces += bytes.copyOfRange(from, to)
                    from = to
                }
                pieces
            }
        }
    }

    /** Snapshots share rows with the terminal, which has to copy them before changing them. */
    @Test fun snapshotsAllAlong() {
        for (recording in recordings) {
            val terminal = Terminal(recording.cols, recording.rows).apply { userHasTyped = true }
            val text = recording.bytes.decodeToString()
            val seen = text.chunked(97).map { piece ->
                terminal.feed(piece)
                terminal.snapshot().let { it to describe(it) }
            }
            for ((snapshot, before) in seen) assertEquals(recording.name, before, describe(snapshot))
        }
    }

    private fun describe(s: ScreenSnapshot) = (s.firstRow..s.lastRow).map { n ->
        val row = s.row(n)
        listOf(row.wrapped, row.text(), (0 until row.length).sumOf { row.style(it).bits * (it + 1) })
    }

    private fun replayAll(how: String = "", cut: (ByteArray) -> List<ByteArray>) {
        assertEquals(37, recordings.size)
        for (recording in recordings) replay(recording, how, cut)
    }

    private fun replay(recording: Recording, how: String, cut: (ByteArray) -> List<ByteArray>) {
        val replies = mutableListOf<String>()
        val terminal = Terminal(recording.cols, recording.rows, reply = { replies += it }).apply { userHasTyped = true }
        val decoder = Utf8()
        var offset = 0
        for (event in recording.events) {
            for (piece in cut(recording.bytes.copyOfRange(offset, event.offset))) terminal.feed(decoder.decode(piece))
            offset = event.offset
            when (event) {
                is Event.Resize -> terminal.resize(event.cols, event.rows)
                is Event.Screen -> check("${recording.name} ${event.label} $how", event, terminal)
            }
        }
        assertTrue(recording.name, replies.all { it.matches(Regex("\u001B\\[(\\?1;2c|0n|\\d+;\\d+R)")) })
    }

    private fun check(where: String, expected: Event.Screen, terminal: Terminal) {
        val s = terminal.snapshot()
        val top = if (expected.history) s.firstRow else s.screenTop
        assertEquals("$where: rows", expected.rows, (s.lastRow - top + 1).toInt())
        val numbers = top..s.lastRow
        val text = numbers.map { visible(s.row(it), s.cols, expected, (it - top).toInt()) }
        assertEquals("$where: text", expected.text.joinToString("\n"), text.joinToString("\n"))
        numbers.forEachIndexed { y, number ->
            for (x in 0 until s.cols) {
                val want = if (y to x in expected.differs) Cell.BLANK else expected.cells[y].getOrElse(x) { Cell.BLANK }
                val row = s.row(number)
                val cell = Cell(row.codePoint(x).let { if (it == 0) ' '.code else it }, row.style(x))
                assertEquals("$where: row $y column $x", want.asSeen(), cell.asSeen())
            }
        }
        assertEquals("$where: cursor", expected.cursor, "${s.cursorCol},${s.cursorRow - s.screenTop}")
        val flags = buildString {
            if (s.cursorVisible) append('v')
            if (s.alternate) append('a')
            if (terminal.applicationCursorKeys) append('k')
            if (terminal.bracketedPaste) append('b')
        }
        assertEquals("$where: modes", expected.flags, flags.ifEmpty { "-" })
    }

    /** Includes hidden text, as tmux does. */
    private fun visible(row: ScreenRow, cols: Int, expected: Event.Screen, y: Int) = buildString {
        for (x in 0 until cols) {
            val c = if (y to x in expected.differs) expected.cells[y].getOrElse(x) { Cell.BLANK }.codePoint else row.codePoint(x)
            appendCodePoint(if (c == 0) ' '.code else c)
        }
    }.trimEnd()

    private data class Cell(val codePoint: Int, val style: CellStyle) {
        /** A blank's weight can't be seen, nor its text color without a line or inverse. `top` depends on this. */
        fun asSeen(): Cell {
            if (codePoint != ' '.code) return this
            val plain = !style.inverse && !style.underline && !style.strikethrough
            return copy(style = CellStyle(style.bits and (if (plain) 0x1FFFFFFL shl 25 else (7L shl 50).inv())))
        }

        override fun toString() = "'${String(Character.toChars(codePoint))}' in style ${style.bits.toString(16)}"

        companion object {
            val BLANK = Cell(' '.code, CellStyle.DEFAULT)
        }
    }

    private sealed interface Event {
        val offset: Int

        class Resize(override val offset: Int, val cols: Int, val rows: Int) : Event

        class Screen(
            override val offset: Int,
            val label: String,
            val rows: Int,
            val cursor: String,
            val flags: String,
            val history: Boolean,
            val text: List<String>,
            val cells: List<List<Cell>>,
            val differs: Set<Pair<Int, Int>>,
        ) : Event
    }

    private class Recording(val name: String, val cols: Int, val rows: Int, val bytes: ByteArray, val events: List<Event>)

    /** The input can be cut inside a character. */
    private class Utf8 {
        private val decoder = Charsets.UTF_8.newDecoder()
        private var rest = byteArrayOf()

        fun decode(bytes: ByteArray): CharSequence {
            val from = java.nio.ByteBuffer.wrap(rest + bytes)
            val to = java.nio.CharBuffer.allocate(from.remaining())
            decoder.decode(from, to, false)
            rest = ByteArray(from.remaining()).also(from::get)
            return to.apply { flip() }
        }
    }

    private companion object {
        val recordings: List<Recording> = read("index.txt").decodeToString().lines()
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .fold(mutableListOf<MutableList<List<String>>>()) { all, line ->
                val words = line.split(' ')
                if (words[0] == "recording") all += mutableListOf(words) else all.last() += words
                all
            }.map(::recording)

        fun read(name: String) =
            checkNotNull(RecordingsTest::class.java.getResourceAsStream("/terminal/$name")) { name }.use { it.readBytes() }

        fun recording(lines: List<List<String>>): Recording {
            val name = lines[0][1]
            val (cols, rows) = lines[0][2].split('x').map(String::toInt)
            val text = sections("$name.txt")
            val styled = sections("$name.ansi")
            val differs = lines.filter { it[0] == "differs" }.associate { line ->
                line[1] to line.drop(2).map { it.substringBefore(',').toInt() to it.substringAfter(',').toInt() }.toSet()
            }
            val events = lines.drop(1).filter { it[0] != "differs" }.map { line ->
                val offset = line[1].toInt()
                if (line[0] == "resize") {
                    val (c, r) = line[2].split('x').map(String::toInt)
                    return@map Event.Resize(offset, c, r)
                }
                val label = line[2]
                Event.Screen(
                    offset, label, line[3].toInt(), line[4], line[5], history = line[0] == "history",
                    text = text.getValue(label).map(::withoutMarks), cells = styled.getValue(label).map(::cells),
                    differs = differs[label].orEmpty(),
                )
            }
            return Recording(name, cols, rows, read("$name.raw"), events)
        }

        fun sections(file: String): Map<String, List<String>> {
            val sections = mutableMapOf<String, MutableList<String>>()
            for (line in read(file).decodeToString().removeSuffix("\n").split('\n')) {
                if (line.startsWith("== ")) sections[line.drop(3)] = mutableListOf() else sections.values.last() += line
            }
            return sections
        }

        /** Tilde drops combining accents. */
        fun withoutMarks(s: String) = s.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }

        /** Parses a line from tmux without the code under test. The style bits are those of [CellStyle]. */
        fun cells(line: String): List<Cell> {
            val cells = mutableListOf<Cell>()
            var style = 0L
            var rest = withoutMarks(line)
            while (rest.isNotEmpty()) {
                if (rest[0] == '\u001B') {
                    check(rest[1] == '[')
                    style = sgr(style, rest.substring(2, rest.indexOf('m')).split(';'))
                    rest = rest.substringAfter('m')
                } else {
                    val c = rest.codePointAt(0)
                    cells += Cell(c, CellStyle(style))
                    rest = rest.drop(Character.charCount(c))
                }
            }
            return cells
        }

        fun sgr(before: Long, numbers: List<String>): Long {
            fun foreground(style: Long, color: Long) = (style shr 25 shl 25) or color
            fun background(style: Long, color: Long) = style and (0x1FFFFFFL shl 25).inv() or (color shl 25)

            if (numbers[0] in listOf("38", "48", "58")) {
                val n = numbers.drop(2).map(String::toLong)
                val color = if (numbers[1] == "5") n[0] + 1 else 1L shl 24 or (n[0] shl 16) or (n[1] shl 8) or n[2]
                return when (numbers[0]) {
                    "38" -> foreground(before, color)
                    "48" -> background(before, color)
                    else -> before
                }
            }
            return numbers.fold(before) { style, number ->
                when (val n = number.substringBefore(':').toInt()) {
                    0 -> 0
                    in 1..4 -> style or (1L shl 49 + n)
                    7, 8, 9 -> style or (1L shl 47 + n)
                    in 30..37 -> foreground(style, n - 29L)
                    39 -> foreground(style, 0)
                    in 40..47 -> background(style, n - 39L)
                    49 -> background(style, 0)
                    in 90..97 -> foreground(style, n - 81L)
                    in 100..107 -> background(style, n - 91L)
                    else -> error("Unexpected SGR $n")
                }
            }
        }
    }
}
