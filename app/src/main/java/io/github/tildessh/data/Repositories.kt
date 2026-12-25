package io.github.tildessh.data

import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.Snippet
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.data.storage.JsonStore
import io.github.tildessh.data.storage.ListStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

enum class LoadError {
    /** What could still be read is listed, and a copy of the file was kept. */
    DAMAGED,

    /** The file is left alone, so changes last only until the app closes. */
    UNREADABLE,
}

open class ListRepository<T>(
    private val store: ListStore<T>,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val idOf: (T) -> String,
) {
    private val _items = MutableStateFlow<List<T>>(emptyList())
    val items: StateFlow<List<T>> = _items.asStateFlow()

    private val _loadError = MutableStateFlow<LoadError?>(null)

    val loadError: StateFlow<LoadError?> = _loadError.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /** Loading has finished, successfully or not. Until then [items] is empty. */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _writeFailed = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val writeFailed: SharedFlow<Unit> = _writeFailed.asSharedFlow()

    private val mutex = Mutex()

    init {
        scope.launch(io) {
            try {
                val contents = store.read()
                _items.value = contents.items
                if (contents.damaged) _loadError.value = LoadError.DAMAGED
            } catch (_: IOException) {
                _loadError.value = LoadError.UNREADABLE
            } finally {
                _loaded.value = true
            }
        }
    }

    fun get(id: String?): T? = id?.let { wanted -> items.value.firstOrNull { idOf(it) == wanted } }

    suspend fun upsert(item: T) = update { list ->
        val i = list.indexOfFirst { idOf(it) == idOf(item) }
        if (i >= 0) list.toMutableList().apply { set(i, item) } else list + item
    }

    /** Does nothing if the item was deleted meanwhile. */
    suspend fun modify(id: String, transform: (T) -> T) = update { list ->
        list.map { if (idOf(it) == id) transform(it) else it }
    }

    suspend fun restore(item: T, index: Int) = update { list ->
        list.toMutableList().apply { add(index.coerceIn(0, size), item) }
    }

    suspend fun delete(id: String) = update { list -> list.filterNot { idOf(it) == id } }

    /**
     * Returns false and drops the change if it can't be saved. After [LoadError.UNREADABLE] the change is kept in
     * memory only, since writing would overwrite the only copy of the file's contents.
     */
    protected suspend fun update(transform: (List<T>) -> List<T>): Boolean {
        loaded.first { it }
        return mutex.withLock {
            // If the caller were cancelled halfway, the file would have the change but [items] wouldn't, and the
            // next save would undo it.
            withContext(NonCancellable) {
                val next = transform(_items.value)
                val memoryOnly = loadError.value == LoadError.UNREADABLE
                val written = !memoryOnly && write(next)
                if (!written) _writeFailed.tryEmit(Unit)
                val kept = written || memoryOnly
                if (kept) _items.value = next
                kept
            }
        }
    }

    private suspend fun write(items: List<T>): Boolean = try {
        withContext(io) { store.write(items) }
        true
    } catch (_: IOException) {
        false
    }
}

class HostRepository(store: JsonStore<Host>, scope: CoroutineScope) :
    ListRepository<Host>(store, scope, idOf = Host::id) {

    /** [host] as it is saved now, or unchanged if it was deleted. */
    fun current(host: Host): Host = get(host.id) ?: host

    suspend fun touch(id: String) = modify(id) { it.copy(lastUsed = System.currentTimeMillis()) }

    suspend fun detachKey(keyId: String) = update { list ->
        list.map { if (it.keyId == keyId) it.copy(keyId = null) else it }
    }

    /** Forgets only the passwords in [sealed]. One saved since stays. */
    suspend fun clearPasswords(sealed: Set<String>) = update { list ->
        list.map { if (it.sealedPassword in sealed) it.copy(sealedPassword = null) else it }
    }
}

class KeyRepository(store: ListStore<SshKey>, scope: CoroutineScope) :
    ListRepository<SshKey>(store, scope, idOf = SshKey::id) {

    /** Serializes key deletion with host saves that validate the selected reference. */
    internal val hostReferences = Mutex()

    /**
     * Replaces a key with the same fingerprint but keeps its id, so hosts go on using it. Earlier versions could
     * save a key more than once, so every copy is replaced.
     */
    suspend fun save(key: SshKey) = update { list ->
        if (list.none { it.fingerprint == key.fingerprint }) return@update list + key
        list.map { if (it.fingerprint == key.fingerprint) key.copy(id = it.id) else it }
    }

    /** The public parts stay, so importing a key again restores it for its hosts. */
    suspend fun clearPrivateKeys(sealed: Set<String>) = update { list ->
        list.map { if (it.sealedPrivateKey in sealed) it.copy(sealedPrivateKey = null) else it }
    }
}

class SnippetRepository(store: JsonStore<Snippet>, scope: CoroutineScope) :
    ListRepository<Snippet>(store, scope, idOf = Snippet::id)
