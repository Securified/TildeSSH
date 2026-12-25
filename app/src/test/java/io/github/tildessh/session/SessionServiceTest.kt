package io.github.tildessh.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionServiceTest {
    @Test fun staleZeroCountDoesNotStopAnActiveService() {
        assertFalse(shouldStopSessionService(observedActive = 0, currentActive = 1))
    }

    @Test fun currentZeroCountStopsTheService() {
        assertTrue(shouldStopSessionService(observedActive = 0, currentActive = 0))
    }

    @Test fun nonzeroNotificationNeverStopsTheService() {
        assertFalse(shouldStopSessionService(observedActive = 1, currentActive = 0))
        assertFalse(shouldStopSessionService(observedActive = 1, currentActive = 1))
    }
}
