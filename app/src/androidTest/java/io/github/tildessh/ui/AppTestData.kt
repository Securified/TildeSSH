package io.github.tildessh.ui

import android.content.Context
import io.github.tildessh.appContainer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Keeps independently ordered instrumentation classes from sharing saved state. */
internal fun resetAppData(context: Context) = runBlocking {
    val container = context.appContainer
    container.sessions.closeAll()
    container.hosts.loaded.first { it }
    container.keys.loaded.first { it }
    container.snippets.loaded.first { it }
    container.hosts.items.value.toList().forEach { container.hosts.delete(it.id) }
    container.keys.items.value.toList().forEach { container.keys.delete(it.id) }
    container.snippets.items.value.toList().forEach { container.snippets.delete(it.id) }
    container.knownHosts.list().forEach { container.knownHosts.remove(it.host, it.type) }
    container.settings.resetToDefaults()
    container.appLock.acknowledgeTurnedOff()
    container.appLock.unlock()
}
