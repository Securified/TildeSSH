package io.github.tildessh.security

import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.tildessh.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

enum class LockState { UNKNOWN, LOCKED, UNLOCKED }

/** Locks at process start and after the set time in the background. Sessions keep running while locked. */
class AppLock(
    settings: Flow<Settings>,
    private val scope: CoroutineScope,
    /** True only if the phone certainly has no screen lock, not if checking failed. */
    private val screenLockRemoved: () -> Boolean,
    private val turnOff: suspend () -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : DefaultLifecycleObserver {
    private val _state = MutableStateFlow(LockState.UNKNOWN)
    val state: StateFlow<LockState> = _state.asStateFlow()

    private val _turnedOff = MutableStateFlow(false)

    /** App lock turned itself off, and the user hasn't been told yet. */
    val turnedOff: StateFlow<Boolean> = _turnedOff.asStateFlow()

    private var current: Settings? = null
    private var backgroundedAt: Long? = null

    init {
        scope.launch {
            settings.collect { s ->
                val first = current == null
                current = s
                when {
                    first -> _state.value = if (s.appLock) LockState.LOCKED else LockState.UNLOCKED
                    !s.appLock -> _state.value = LockState.UNLOCKED
                }
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundedAt = clock()
    }

    override fun onStart(owner: LifecycleOwner) {
        val since = backgroundedAt ?: return
        backgroundedAt = null
        val s = current ?: return
        if (s.appLock && (clock() - since).milliseconds >= s.lockAfterMinutes.minutes) {
            _state.value = LockState.LOCKED
        }
    }

    fun unlock() {
        _state.value = LockState.UNLOCKED
    }

    /**
     * Without a screen lock nothing could unlock the app any more. This is safe because removing one takes the
     * PIN, pattern or password that would have unlocked the app.
     */
    fun turnOffIfScreenLockRemoved(): Boolean {
        if (_state.value != LockState.LOCKED || !screenLockRemoved()) return false
        _turnedOff.value = true
        unlock()
        // If saving fails, App lock is still on and the next lock ends up here again.
        scope.launch { turnOff() }
        return true
    }

    fun acknowledgeTurnedOff() {
        _turnedOff.value = false
    }
}
