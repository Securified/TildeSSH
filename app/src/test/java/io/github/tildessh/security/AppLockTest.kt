package io.github.tildessh.security

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import io.github.tildessh.data.Settings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class AppLockTest {
    private val owner = object : LifecycleOwner {
        override val lifecycle: Lifecycle get() = throw UnsupportedOperationException()
    }
    private val settings = MutableStateFlow(Settings(appLock = true, lockAfterMinutes = 5))
    private var now = 0L

    private var screenLockRemoved = false
    private var turnOff: () -> Unit = { settings.value = settings.value.copy(appLock = false) }

    private fun TestScope.appLock() =
        AppLock(settings, backgroundScope, { screenLockRemoved }, { turnOff() }, clock = { now }).also { runCurrent() }

    private fun AppLock.awayFor(duration: Duration) {
        onStop(owner)
        now += duration.inWholeMilliseconds
        onStart(owner)
    }

    @Test fun lockedAtStartWhenEnabled() = runTest {
        assertEquals(LockState.LOCKED, appLock().state.value)
    }

    @Test fun nothingIsKnownBeforeTheSettingsAreRead() = runTest {
        val lock = AppLock(emptyFlow(), backgroundScope, { false }, {}, clock = { now })
        runCurrent()
        assertEquals(LockState.UNKNOWN, lock.state.value)
    }

    @Test fun unlockedAtStartWhenDisabled() = runTest {
        settings.value = Settings(appLock = false)
        assertEquals(LockState.UNLOCKED, appLock().state.value)
    }

    @Test fun staysUnlockedWithinTimeout() = runTest {
        val lock = appLock().apply { unlock() }
        lock.awayFor(5.minutes - 1.milliseconds)
        assertEquals(LockState.UNLOCKED, lock.state.value)
    }

    @Test fun locksOnceTimeoutPassed() = runTest {
        val lock = appLock().apply { unlock() }
        lock.awayFor(5.minutes)
        assertEquals(LockState.LOCKED, lock.state.value)
    }

    @Test fun disablingUnlocks() = runTest {
        val lock = appLock()
        settings.value = settings.value.copy(appLock = false)
        runCurrent()
        assertEquals(LockState.UNLOCKED, lock.state.value)
    }

    @Test fun neverLocksWhenDisabled() = runTest {
        settings.value = Settings(appLock = false)
        val lock = appLock()
        lock.awayFor(60.minutes)
        assertEquals(LockState.UNLOCKED, lock.state.value)
    }

    @Test fun enablingMidSessionLocksOnNextReturn() = runTest {
        settings.value = Settings(appLock = false)
        val lock = appLock()
        settings.value = Settings(appLock = true, lockAfterMinutes = 5)
        runCurrent()
        assertEquals(LockState.UNLOCKED, lock.state.value)
        lock.awayFor(5.minutes)
        assertEquals(LockState.LOCKED, lock.state.value)
    }

    @Test fun staysLockedAtStartWhenSettingsReEmit() = runTest {
        val lock = appLock()
        settings.value = settings.value.copy(lockAfterMinutes = 15)
        runCurrent()
        assertEquals(LockState.LOCKED, lock.state.value)
    }

    @Test fun staysLockedWhenLeftOnPromptWithinTimeout() = runTest {
        val lock = appLock()
        lock.awayFor(1.minutes)
        assertEquals(LockState.LOCKED, lock.state.value)
    }

    @Test fun turnsOffWhenTheScreenLockIsGone() = runTest {
        val lock = appLock()
        screenLockRemoved = true
        assertTrue(lock.turnOffIfScreenLockRemoved())
        runCurrent()
        assertEquals(LockState.UNLOCKED, lock.state.value)
        assertFalse(settings.value.appLock)
        assertTrue(lock.turnedOff.value)
        lock.acknowledgeTurnedOff()
        assertFalse(lock.turnedOff.value)
    }

    @Test fun staysLockedWhileThereIsAScreenLock() = runTest {
        val lock = appLock()
        assertFalse(lock.turnOffIfScreenLockRemoved())
        runCurrent()
        assertEquals(LockState.LOCKED, lock.state.value)
        assertTrue(settings.value.appLock)
        assertFalse(lock.turnedOff.value)
    }

    @Test fun staysOnWhileUnlocked() = runTest {
        val lock = appLock().apply { unlock() }
        screenLockRemoved = true
        assertFalse(lock.turnOffIfScreenLockRemoved())
        runCurrent()
        assertTrue(settings.value.appLock)
    }

    @Test fun unlocksEvenIfTurningOffCantBeSaved() = runTest {
        val lock = appLock()
        screenLockRemoved = true
        turnOff = {}
        assertTrue(lock.turnOffIfScreenLockRemoved())
        runCurrent()
        assertEquals(LockState.UNLOCKED, lock.state.value)
    }
}
