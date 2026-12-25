package io.github.tildessh.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SecretMaskTest {
    @Test fun passwordMaskKeepsLengthWithoutLineBreaks() {
        assertEquals("••••••", maskSecret("ab\r\ncd", preserveLineBreaks = false))
    }

    @Test fun privateKeyMaskRetainsMultilineShape() {
        assertEquals("••\r\n•••\n•", maskSecret("ab\r\ncde\nf", preserveLineBreaks = true))
    }
}
