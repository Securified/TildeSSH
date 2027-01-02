package app.carrotssh.ui.keys

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyCommentTest {
    @Test fun defaultNameIsNotPrefixedTwice() {
        assertEquals("Carrot-SSH-key", keyComment("Carrot SSH key"))
    }

    @Test fun otherNamesAreMarkedAsCarrots() {
        assertEquals("carrot-Work-laptop", keyComment("  Work   laptop "))
        assertEquals("carrot-Carrots", keyComment("Carrots"))
    }

    @Test fun blankNameStillGetsAComment() {
        assertEquals("carrot", keyComment(" "))
    }
}
