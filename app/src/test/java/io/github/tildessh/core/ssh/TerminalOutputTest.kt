package io.github.tildessh.core.ssh

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class TerminalOutputTest {
    private class Trickle(bytes: ByteArray) : InputStream() {
        private val source = ByteArrayInputStream(bytes)

        override fun read() = source.read()

        override fun read(b: ByteArray, off: Int, len: Int) = source.read(b, off, minOf(len, 1))
    }

    private fun read(input: InputStream) = StringBuilder().also { out -> readText(input) { out.append(it) } }.toString()

    @Test fun charactersSplitOverReadsStayWhole() {
        val text = "caf\u00E9 \u2502 \uD83D\uDE00 end"
        assertEquals(text, read(Trickle(text.toByteArray())))
    }

    @Test fun invalidBytesAreReplaced() {
        val bytes = byteArrayOf('a'.code.toByte(), 0xFF.toByte(), 'b'.code.toByte(), 0xE2.toByte(), 0x94.toByte())
        assertEquals("a\uFFFDb\uFFFD", read(ByteArrayInputStream(bytes)))
    }

    @Test fun loginMessagesStartEachLineAtTheLeft() {
        assertEquals("one\r\ntwo\r\n\r\nthree\r\n", messageLines("one\ntwo\r\n\nthree"))
    }
}
