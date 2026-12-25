package io.github.tildessh.ui.knownhosts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.tildessh.core.hostkeys.KnownHost
import io.github.tildessh.core.hostkeys.KnownHostsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class KnownHostsViewModel(
    private val store: KnownHostsStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _hosts = MutableStateFlow<Result<List<KnownHost>>?>(null)

    /** Null until the file has been read. A failure isn't an empty list. */
    val hosts: StateFlow<Result<List<KnownHost>>?> = _hosts.asStateFlow()

    init {
        viewModelScope.launch { reload() }
    }

    /** Reloads either way, so a key that couldn't be removed still shows. */
    fun remove(host: KnownHost, onFailed: () -> Unit) {
        viewModelScope.launch {
            val removed = withContext(io) { runCatching { store.remove(host.host, host.type) } }
            reload()
            if (removed.isFailure) onFailed()
        }
    }

    private suspend fun reload() {
        _hosts.value = withContext(io) { runCatching { store.list() } }
    }
}
