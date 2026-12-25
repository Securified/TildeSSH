package io.github.tildessh.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppClipboardTest {
    private val pasted = "-----BEGIN KEY-----\nabc\n-----END KEY-----\n".toCharArray()

    @Test fun pastedKeyIsRecognizedWhateverItsLineBreaks() {
        assertTrue(sameIgnoringWhitespace("-----BEGIN KEY-----\r\nabc\r\n-----END KEY-----", pasted))
    }

    @Test fun anythingCopiedSinceIsNot() {
        assertFalse(sameIgnoringWhitespace("-----BEGIN KEY-----\nabd\n-----END KEY-----", pasted))
        assertFalse(sameIgnoringWhitespace("-----BEGIN KEY-----", pasted))
        assertFalse(sameIgnoringWhitespace(String(pasted) + "more", pasted))
        assertFalse(sameIgnoringWhitespace("", pasted))
    }
}
