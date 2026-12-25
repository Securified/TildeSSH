package io.github.tildessh

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.hours

/** Process-lifetime work: lifecycle observers, idle disconnect and vault warm-up. */
class AppRuntime(private val app: Application, private val container: AppContainer) : DefaultLifecycleObserver {
    fun start() {
        ProcessLifecycleOwner.get().lifecycle.apply {
            addObserver(container.appLock)
            addObserver(this@AppRuntime)
        }
        container.scope.launch(Dispatchers.IO) { runCatching { container.vault.warmUp() } }
        container.scope.launch {
            while (true) {
                delay(IDLE_CHECK_MS)
                disconnectIdle()
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        disconnectIdle() // the loop below stops while the phone sleeps
        container.sessions.resumeKeepAlive()
    }

    private fun disconnectIdle() {
        val hours = container.currentSettings.value?.idleDisconnectHours ?: return
        if (hours == 0) return
        val notice = app.getString(R.string.terminal_idle_disconnected, hours)
        container.sessions.idleSessions(hours.hours.inWholeMilliseconds).forEach { container.sessions.disconnect(it, notice) }
    }

    private companion object {
        const val IDLE_CHECK_MS = 60_000L
    }
}
