package io.github.tildessh.ui.keys

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.tildessh.AppContainer
import io.github.tildessh.core.ssh.KeyTools
import io.github.tildessh.core.ssh.NewKeyType
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.LoadError
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.security.SecretKind
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.security.VaultResult
import io.github.tildessh.security.toUtf8Bytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A private key waiting for a name and, if encrypted, its passphrase. [bytes] is wiped once imported or cancelled. */
class PendingImport(val bytes: ByteArray, val suggestedName: String, val needsPassphrase: Boolean)

sealed interface KeysEvent {
    data object Saved : KeysEvent
    data object Copied : KeysEvent
    data object WrongPassphrase : KeysEvent
    data object Unsupported : KeysEvent
    data object CostlyPassphrase : KeysEvent
    data object Failed : KeysEvent
    data object DeleteFailed : KeysEvent

    /** Nothing can be sealed until secure storage is reset. */
    data object StorageLost : KeysEvent
}

/** Real key files are a few KB. Bounds what a picked file or a paste can make us read. */
internal const val MAX_KEY_FILE_BYTES = 64 * 1024

private const val MAX_FILE_NAME_CHARS = 100

internal class SealFailed(val failure: VaultFailure) : Exception()

private const val KEY_COMMENT_TAG = "tilde"
private val WHITESPACE = Regex("\\s+")

internal suspend fun deleteKeyAndDetachHosts(keyId: String, keys: KeyRepository, hosts: HostRepository): Boolean =
    keys.hostReferences.withLock {
        if (hosts.loadError.value == LoadError.UNREADABLE || keys.loadError.value == LoadError.UNREADABLE) {
            return@withLock false
        }
        // A durable detach must win. If deletion then fails, the remaining orphan can safely be retried.
        hosts.detachKey(keyId) && keys.delete(keyId)
    }

class KeysViewModel(private val c: AppContainer) : ViewModel() {
    val keys: StateFlow<List<SshKey>> = c.keys.items

    private val _pending = MutableStateFlow<PendingImport?>(null)
    val pending: StateFlow<PendingImport?> = _pending.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Shown in the import dialog, which covers the snackbar. */
    private val _importError = MutableStateFlow<KeysEvent?>(null)
    val importError: StateFlow<KeysEvent?> = _importError.asStateFlow()

    private val _events = Channel<KeysEvent>(Channel.BUFFERED)
    val events: Flow<KeysEvent> = _events.receiveAsFlow()

    fun generate(type: NewKeyType, name: String) = work {
        store(name, KeyTools.generate(type, keyComment(name)))
    }

    fun importFile(resolver: ContentResolver, uri: Uri, fallbackName: String) = work {
        val bytes = withContext(Dispatchers.IO) { readKeyFile(resolver, uri) } ?: throw KeyTools.UnsupportedKey(null)
        val name = withContext(Dispatchers.IO) { displayName(resolver, uri) }
        inspect(bytes, name ?: fallbackName)
    }

    /** Takes ownership of [chars]. Also clears the clipboard if it still holds the key. */
    fun importPasted(chars: CharArray, name: String) {
        c.clipboard.clearPasted(chars)
        val bytes = pastedKeyBytes(chars)
        work { inspect(bytes ?: throw KeyTools.UnsupportedKey(null), name) }
    }

    /** Takes ownership of [passphrase]. */
    fun finishImport(name: String, passphrase: CharArray?) {
        val p = _pending.value
        if (p == null) {
            passphrase?.fill('\u0000')
            return
        }
        _importError.value = null
        // Cancel wipes p.bytes, so parse a copy taken on the main thread.
        val bytes = p.bytes.copyOf()
        work(onError = { error ->
            // If the dialog was cancelled meanwhile, only the snackbar can show it.
            if (_pending.value === p) _importError.value = error else _events.trySend(error)
        }) {
            val phrase = passphrase?.toUtf8Bytes()
            passphrase?.fill('\u0000')
            try {
                val parsed = KeyTools.import(bytes, phrase)
                if (_pending.value === p) {
                    // Throws so the dialog stays open and shows the failure.
                    check(store(name, parsed))
                    if (_pending.compareAndSet(p, null)) p.bytes.fill(0)
                } else {
                    parsed.privateKey.fill(0)
                }
            } finally {
                bytes.fill(0)
                phrase?.fill(0)
            }
        }
    }

    fun cancelImport() {
        _pending.getAndUpdate { null }?.bytes?.fill(0)
        _importError.value = null
    }

    fun clearImportError() {
        _importError.value = null
    }

    /** Only the label in the app. The public key's comment is already on servers. */
    fun rename(key: SshKey, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { c.keys.modify(key.id) { it.copy(name = trimmed) } }
    }

    fun delete(key: SshKey) {
        viewModelScope.launch {
            if (!deleteKeyAndDetachHosts(key.id, c.keys, c.hosts)) _events.trySend(KeysEvent.DeleteFailed)
        }
    }

    fun copyPublicKey(key: SshKey) {
        c.clipboard.copy(key.publicKey)
        _events.trySend(KeysEvent.Copied)
    }

    override fun onCleared() {
        cancelImport()
    }

    /** Checks that the key is readable and whether it needs a passphrase. Takes ownership of [bytes]. */
    private fun inspect(bytes: ByteArray, name: String) {
        val needsPassphrase = try {
            KeyTools.import(bytes, null).privateKey.fill(0)
            false
        } catch (_: KeyTools.NeedsPassphrase) {
            true
        } catch (e: Exception) {
            bytes.fill(0)
            throw e
        }
        _importError.value = null
        _pending.getAndUpdate { PendingImport(bytes, name, needsPassphrase) }?.bytes?.fill(0)
    }

    /** Returns whether the key was saved. Wipes the private key. */
    private suspend fun store(name: String, parsed: KeyTools.Parsed): Boolean {
        try {
            val sealed = when (val r = withContext(Dispatchers.IO) { c.vault.seal(parsed.privateKey, SecretKind.PRIVATE_KEY) }) {
                is VaultResult.Ok -> r.value
                is VaultFailure -> throw SealFailed(r)
            }
            val saved = c.keys.save(
                SshKey(
                    name = name.ifBlank { parsed.type },
                    type = parsed.type,
                    fingerprint = parsed.fingerprint,
                    publicKey = parsed.publicKey,
                    sealedPrivateKey = sealed,
                ),
            )
            // With an unreadable list the key is only in memory, and the repository has reported that.
            if (saved && c.keys.loadError.value != LoadError.UNREADABLE) _events.trySend(KeysEvent.Saved)
            return saved
        } finally {
            parsed.privateKey.fill(0)
        }
    }

    /** Runs [block] off the main thread, since key generation and parsing are CPU-bound. */
    private fun work(onError: (KeysEvent) -> Unit = { _events.trySend(it) }, block: suspend () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            try {
                withContext(Dispatchers.Default) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(keysError(e))
            } finally {
                _busy.value = false
            }
        }
    }
}

internal fun keysError(e: Exception): KeysEvent = when (e) {
    is KeyTools.NeedsPassphrase -> KeysEvent.WrongPassphrase
    is KeyTools.UnsupportedKey -> KeysEvent.Unsupported
    is KeyTools.CostlyPassphrase -> KeysEvent.CostlyPassphrase
    is SealFailed if e.failure == VaultFailure.KeyLost -> KeysEvent.StorageLost
    else -> KeysEvent.Failed
}

/** Null if the file is unreadable or over [MAX_KEY_FILE_BYTES]. */
private fun readKeyFile(resolver: ContentResolver, uri: Uri): ByteArray? {
    val bytes = try {
        resolver.openInputStream(uri)?.use { it.readNBytes(MAX_KEY_FILE_BYTES + 1) }
    } catch (_: Exception) {
        null
    } ?: return null
    if (bytes.size > MAX_KEY_FILE_BYTES) {
        bytes.fill(0)
        return null
    }
    return bytes
}

private fun displayName(resolver: ContentResolver, uri: Uri): String? = try {
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0)?.let(::cleanFileName) else null }
} catch (_: Exception) {
    null
}

/** The app that provides the file picks its name, so control characters are dropped and its length is limited. */
internal fun cleanFileName(name: String): String = name.filterNot(Char::isISOControl).take(MAX_FILE_NAME_CHARS)

/** The public key's comment, shown in authorized_keys. Marked as Tilde's unless the name already starts with "Tilde". */
internal fun keyComment(name: String): String {
    val slug = name.trim().replace(WHITESPACE, "-")
    return when {
        slug.isEmpty() -> KEY_COMMENT_TAG
        slug.substringBefore('-').equals(KEY_COMMENT_TAG, ignoreCase = true) -> slug
        else -> "$KEY_COMMENT_TAG-$slug"
    }
}

/** UTF-8 with one trailing newline, which some parsers require. Null if over [MAX_KEY_FILE_BYTES]. Wipes [chars]. */
internal fun pastedKeyBytes(chars: CharArray): ByteArray? {
    var start = 0
    var end = chars.size
    while (start < end && chars[start].isWhitespace()) start++
    while (end > start && chars[end - 1].isWhitespace()) end--
    val trimmed = CharArray(end - start + 1)
    try {
        chars.copyInto(trimmed, 0, start, end)
        trimmed[trimmed.lastIndex] = '\n'
        val bytes = trimmed.toUtf8Bytes()
        if (bytes.size <= MAX_KEY_FILE_BYTES) return bytes
        bytes.fill(0)
        return null
    } finally {
        trimmed.fill('\u0000')
        chars.fill('\u0000')
    }
}
