package io.github.tildessh.ui.keys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PastedKeyTest {
    private val key = "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaA==\n-----END OPENSSH PRIVATE KEY-----"

    @Test fun trimsAndEndsWithOneNewline() {
        val chars = "\n  $key \r\n\n".toCharArray()
        assertEquals("$key\n", String(pastedKeyBytes(chars)!!, Charsets.UTF_8))
    }

    /** The limit is in bytes and includes the added newline. */
    @Test fun refusesMoreThanAKeyFileMayHold() {
        assertEquals(MAX_KEY_FILE_BYTES, pastedKeyBytes(CharArray(MAX_KEY_FILE_BYTES - 1) { 'a' })?.size)
        assertNull(pastedKeyBytes(CharArray(MAX_KEY_FILE_BYTES) { 'a' }))
        val twoBytesEach = CharArray(MAX_KEY_FILE_BYTES / 2) { 'ä' }
        assertNull(pastedKeyBytes(twoBytesEach))
        assertTrue(twoBytesEach.all { it == '\u0000' })
    }

    @Test fun wipesThePastedChars() {
        val chars = key.toCharArray()
        pastedKeyBytes(chars)
        assertTrue(chars.all { it == '\u0000' })
    }
}
