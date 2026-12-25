package io.github.tildessh.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UndoableDeleteTest {
    private val restored = mutableListOf<String>()
    private val final = mutableListOf<String>()
    private val deletion = UndoableDelete<String>(restore = { restored += it }, onFinal = { final += it })

    @Test fun undoRestoresAndIsNotFinal() {
        deletion.offer("a")
        deletion.undo("a")
        deletion.finish()
        assertEquals(listOf("a"), restored)
        assertEquals(emptyList<String>(), final)
        assertNull(deletion.deleted.value)
    }

    @Test fun aLaterDeletionMakesTheEarlierOneFinal() {
        deletion.offer("a")
        deletion.offer("b")
        assertEquals(listOf("a"), final)
        assertEquals("b", deletion.deleted.value)
    }

    /** The first snackbar can still report its end after the second deletion has replaced it. */
    @Test fun theEarlierSnackbarDoesNotTouchTheLaterDeletion() {
        deletion.offer("a")
        deletion.offer("b")
        deletion.finish("a")
        deletion.undo("a")
        assertEquals("b", deletion.deleted.value)
        assertEquals(listOf("a"), final)
        assertEquals(emptyList<String>(), restored)
    }

    @Test fun isFinalOnlyOnce() {
        deletion.offer("a")
        deletion.finish()
        deletion.finish()
        assertEquals(listOf("a"), final)
    }
}
