package io.github.tildessh.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class StickyTest {
    @Test fun cycle() {
        assertEquals(Sticky.ONCE, Sticky.OFF.next())
        assertEquals(Sticky.LOCKED, Sticky.ONCE.next())
        assertEquals(Sticky.OFF, Sticky.LOCKED.next())
    }

    @Test fun onceIsUsedUpLockedIsNot() {
        assertEquals(Sticky.OFF, Sticky.ONCE.consumed())
        assertEquals(Sticky.LOCKED, Sticky.LOCKED.consumed())
        assertEquals(Sticky.OFF, Sticky.OFF.consumed())
    }
}
