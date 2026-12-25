package io.github.tildessh.ui.keys

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyCommentTest {
    @Test fun defaultNameIsNotPrefixedTwice() {
        assertEquals("Tilde-SSH-key", keyComment("Tilde SSH key"))
    }

    @Test fun otherNamesAreMarkedAsTildes() {
        assertEquals("tilde-Work-laptop", keyComment("  Work   laptop "))
        assertEquals("tilde-Tildes", keyComment("Tildes"))
    }

    @Test fun blankNameStillGetsAComment() {
        assertEquals("tilde", keyComment(" "))
    }
}
