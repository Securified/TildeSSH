package io.github.tildessh.core.ssh

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DroppedBeforeExitTest {
    /** JSch sets the exit status and closes the channel on its own thread, after the EOF. */
    private fun shellEnding(exitAfterMs: Long?, closeAfterMs: Long?, waitMs: Long = 2_000): Boolean {
        val start = System.nanoTime()
        fun after(ms: Long?) = ms != null && System.nanoTime() - start >= ms * 1_000_000
        return droppedBeforeExit(closed = { after(closeAfterMs) }, exited = { after(exitAfterMs) }, waitMs = waitMs)
    }

    @Test fun exitStatusArrivingAfterEofIsAnEnd() = assertFalse(shellEnding(exitAfterMs = 50, closeAfterMs = 60))

    @Test fun closeWithoutExitStatusIsADrop() = assertTrue(shellEnding(exitAfterMs = null, closeAfterMs = 0))

    @Test fun channelThatNeverClosesIsADropOnceTheWaitEnds() =
        assertTrue(shellEnding(exitAfterMs = null, closeAfterMs = null, waitMs = 50))
}
