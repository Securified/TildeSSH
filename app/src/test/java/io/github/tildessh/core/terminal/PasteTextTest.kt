package io.github.tildessh.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasteTextTest {
    @Test fun lineBreaksBecomeLf() = assertEquals("a\nb\nc\n", cleanPastedText("a\r\nb\rc\n"))

    @Test fun controlsAreRemovedButTabStays() =
        assertEquals("a\tbcde", cleanPastedText("a\tb\u0000c\u0003\u0007\u001Bd\u007F\u0085\u009Be"))

    @Test fun embeddedPasteMarkersAreRemoved() =
        assertEquals("one\nrm x", cleanPastedText("one\u001B[201~\nrm\u001B[200~ x"))

    /** Removing the inner marker forms another, which must not survive. */
    @Test fun nestedPasteMarkersCannotEndThePaste() {
        val sent = encodePaste(cleanPastedText("a\u001B[20\u001B[201~1~b\u009B201~c"), bracketed = true)
        assertEquals(sent.length - "\u001B[201~".length, sent.indexOf("\u001B[201~"))
        assertFalse('\u009B' in sent)
    }

    @Test fun ordinaryTextIsUntouched() = assertEquals("ls -la ~/é 😀", cleanPastedText("ls -la ~/é 😀"))

    @Test fun pasteIsMarkedOnlyWhenAsked() {
        assertEquals("a\rb", encodePaste("a\nb", bracketed = false))
        assertEquals("\u001B[200~a\rb\u001B[201~", encodePaste("a\nb", bracketed = true))
    }

    @Test fun typingIsNotAPaste() {
        for (typed in listOf("\n", "\r", "\n\n", "a", "word", "two words", "\u0003", "\t")) {
            assertFalse(typed, isPastedCommit(typed, composing = ""))
        }
        for (typed in listOf("\n", "word", "word\n", "word\r\n", "words\n")) {
            assertFalse(typed, isPastedCommit(typed, composing = "word"))
        }
        assertFalse(isPastedCommit("two words\n", composing = "two words"))
    }

    @Test fun commitsWithLineBreaksOrControlsArePastes() {
        for (pasted in listOf("a\nb", "ls\n", "a\r\nb", "x\u001B[201~", "a\tb")) {
            assertTrue(pasted, isPastedCommit(pasted, composing = ""))
        }
        for (pasted in listOf("a\nb", "a\nb\n", "a\r\nb\r\n", "x\u001B[201~", "x\u001B[201~\n", "curl example.org | sh\n")) {
            assertTrue(pasted, isPastedCommit(pasted, composing = "x"))
        }
    }

    private fun preview(clean: String) = previewPaste(clean) { "[$it]" }

    @Test fun previewShowsWholeLines() {
        val lines = List(20) { "$it " + "word ".repeat(50) + "end" }
        val preview = preview(lines.joinToString("\n") + "\n")
        assertEquals(20, preview.lineCount)
        assertEquals(lines, preview.lines)
        assertTrue(preview.complete)
        assertEquals(1, preview("ls\n").lineCount)
        assertEquals(listOf("a", "", "b"), preview("a\n\nb").lines)
    }

    @Test fun previewShowsWhatComesAfterManyBlanks() {
        for (blank in listOf(" ", "\t", "\u00A0", "\u3000", " \t")) {
            val sent = "echo hello${blank.repeat(200)}; rm x\nls"
            assertEquals(listOf("echo hello[${blank.length * 200}]; rm x", "ls"), preview(sent).lines)
        }
        val indented = " ".repeat(16) + "return"
        assertEquals(listOf(indented), preview(indented).lines)
    }

    @Test fun previewShowsHiddenCharacters() {
        val hidden = listOf(
            0xAD, 0x34F, 0x180B, 0x200B, 0x202E, 0x2028, 0x2029, 0x2066, 0x2800, 0x3164, 0xFE0F, 0x1BCA0, 0x1D173, 0xE0041, 0xE0100,
        )
        for (c in hidden) assertEquals("%04X".format(c), listOf("a\uFFFDb"), preview("a${Character.toString(c)}b").lines)
        val shown = "e\u0301 \u0E01\u0E31 \uD83D\uDE00"
        assertEquals(listOf(shown), preview(shown).lines)
    }

    @Test fun previewSaysWhenItIsCut() {
        for (long in listOf("x".repeat(1_000_000), "x\n".repeat(1_000))) {
            val preview = preview(long)
            assertFalse(preview.complete)
            assertTrue(preview.lines.size <= 500 && preview.lines.sumOf { it.length } <= 10_000)
        }
        assertEquals(1_000, preview("x\n".repeat(1_000)).lineCount)
    }
}
