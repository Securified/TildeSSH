package io.github.tildessh.ui.keys

import org.junit.Assert.assertEquals
import org.junit.Test

class FileNameTest {
    @Test fun ordinaryNameIsKept() = assertEquals("id_ed25519 (1)", cleanFileName("id_ed25519 (1)"))

    @Test fun providersNameIsCutToOneShortLine() {
        assertEquals("a".repeat(100), cleanFileName("a\n\u0000".repeat(100_000)))
    }
}
