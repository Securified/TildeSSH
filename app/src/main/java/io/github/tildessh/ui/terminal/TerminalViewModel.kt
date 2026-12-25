package io.github.tildessh.ui.terminal

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.tildessh.R
import io.github.tildessh.core.terminal.KeyEncoder
import io.github.tildessh.core.terminal.ScreenSnapshot
import io.github.tildessh.core.terminal.Sticky
import io.github.tildessh.core.terminal.TerminalKey
import io.github.tildessh.core.terminal.cleanPastedText
import io.github.tildessh.core.terminal.encodePaste
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.LoadError
import io.github.tildessh.data.SettingsRepository
import io.github.tildessh.data.SnippetRepository
import io.github.tildessh.data.model.Snippet
import io.github.tildessh.security.LockState
import io.github.tildessh.security.SecretKind
import io.github.tildessh.security.SecretVault
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.security.VaultResult
import io.github.tildessh.security.unseal
import io.github.tildessh.session.SessionInfo
import io.github.tildessh.session.SessionManager
import io.github.tildessh.session.SessionStatus
import io.github.tildessh.data.model.sameLogin
import io.github.tildessh.ui.WhileUiSubscribed
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Waits for the user's OK. Not a data class, so its text can't end up in a log. */
class PendingPaste(val sessionId: String, val text: String)

class TerminalViewModel(
    private val manager: SessionManager,
    private val lock: StateFlow<LockState>,
    private val hosts: HostRepository,
    private val vault: SecretVault,
    snippets: SnippetRepository,
    private val settings: SettingsRepository,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val viewArchive = TerminalViewArchive(savedState)

    val sessions: StateFlow<List<SessionInfo>> = manager.infos
    val snippets: StateFlow<List<Snippet>> = snippets.items
    val snippetsError: StateFlow<LoadError?> = snippets.loadError

    private val picked = combine(manager.infos, manager.currentId, ::pick)

    // Seeded with the current value: a null first emission would make the screen close itself.
    val current: StateFlow<SessionInfo?> =
        picked.stateIn(viewModelScope, WhileUiSubscribed, pick(manager.infos.value, manager.currentId.value))

    fun screen(id: String): StateFlow<ScreenSnapshot> = manager.screen(id) ?: MutableStateFlow(ScreenSnapshot.EMPTY)

    internal fun viewState(sessionId: String, initial: ScreenSnapshot, padding: Int): TerminalViewState =
        viewArchive.create(sessionId, initial, padding)

    val locked: StateFlow<Boolean> = lock
        .map { it != LockState.UNLOCKED }
        .stateIn(viewModelScope, SharingStarted.Eagerly, lock.value != LockState.UNLOCKED)

    private val _ctrl = MutableStateFlow(Sticky.OFF)
    val ctrl: StateFlow<Sticky> = _ctrl.asStateFlow()

    private val _alt = MutableStateFlow(Sticky.OFF)
    val alt: StateFlow<Sticky> = _alt.asStateFlow()

    val bells: Flow<String> = manager.bells

    private val _inputs = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val inputs: Flow<Unit> = _inputs

    private val _pendingPaste = MutableStateFlow<PendingPaste?>(null)
    val pendingPaste: StateFlow<PendingPaste?> = _pendingPaste.asStateFlow()

    init {
        // A paste isn't kept through a lock or for a session that can't take it any more.
        viewModelScope.launch {
            combine(lock, manager.infos) { _, _ -> }.collect {
                _pendingPaste.update { p -> p?.takeIf { canSend(it.sessionId) } }
            }
        }
        // Sticky keys are released on a lock or session switch. With Ctrl still armed, the next D would log out there.
        viewModelScope.launch {
            combine(lock, picked) { state, session -> state to session?.id }.distinctUntilChanged().collect {
                _ctrl.value = Sticky.OFF
                _alt.value = Sticky.OFF
            }
        }
    }

    fun toggleCtrl() = _ctrl.update { it.next() }

    fun toggleAlt() = _alt.update { it.next() }

    /** Applies the held or sticky Ctrl/Alt and then releases one-shot ones. */
    fun typed(text: String, ctrl: Boolean = false, alt: Boolean = false) {
        val id = inputTarget() ?: return
        send(id, KeyEncoder.typed(text, ctrl || _ctrl.value != Sticky.OFF, alt || _alt.value != Sticky.OFF))
        _ctrl.update { it.consumed() }
        _alt.update { it.consumed() }
    }

    /** Ctrl stays armed for the next key if it doesn't change this one. */
    fun key(key: TerminalKey, shift: Boolean = false, ctrl: Boolean = false, alt: Boolean = false) {
        val id = inputTarget() ?: return
        val withCtrl = (ctrl || _ctrl.value != Sticky.OFF) && KeyEncoder.usesCtrl(key)
        val withAlt = alt || _alt.value != Sticky.OFF
        send(id, KeyEncoder.encode(key, shift, withCtrl, withAlt, manager.applicationCursorKeys(id)))
        _alt.update { it.consumed() }
        if (withCtrl) _ctrl.update { it.consumed() }
    }

    /** Up if [rows] is positive. The user didn't press these arrow keys, so sticky ones stay armed. */
    fun scroll(rows: Int) {
        val id = connectedTarget() ?: return
        val key = if (rows > 0) TerminalKey.UP else TerminalKey.DOWN
        val arrow = KeyEncoder.encode(key, applicationCursor = manager.applicationCursorKeys(id))
        manager.sendText(id, arrow.repeat(abs(rows)))
    }

    /** Ignored until connected, or a second tap would queue the command twice. */
    fun runSnippet(s: Snippet) {
        connectedTarget()?.let { send(it, encodePaste(s.command, bracketed = false) + KeyEncoder.ENTER) }
    }

    /** As a paste, since a line break in it would act as Enter. */
    fun typeSnippet(s: Snippet) = paste(s.command)

    /** Returns why there is none to paste. Ignored until connected, so it can't be queued and echoed into a fresh shell. */
    @StringRes
    fun pasteSavedPassword(onFailed: (VaultFailure) -> Unit): Int? {
        val session = current.value ?: return null
        val saved = hosts.current(session.host)
        if (!saved.sameLogin(session.host)) return R.string.terminal_password_host_changed
        val sealed = saved.sealedPassword ?: return R.string.terminal_no_password
        if (!canSend(session.id)) return null
        viewModelScope.launch {
            when (val opened = vault.unseal(sealed, SecretKind.PASSWORD)) {
                is VaultFailure -> onFailed(opened)
                is VaultResult.Ok ->
                    // The app may have locked or the session dropped while unsealing.
                    if (canSend(session.id)) {
                        _inputs.tryEmit(Unit)
                        manager.send(session.id, opened.value) // wiped once written
                    } else {
                        opened.value.fill(0)
                    }
            }
        }
        return null
    }

    /**
     * Asks first if line breaks would act as Enter. The server says whether they do, so this only
     * guards against accidents.
     */
    fun paste(text: String) {
        val id = connectedTarget() ?: return
        val clean = cleanPastedText(text)
        if (clean.isEmpty()) return
        val bracketed = manager.bracketedPaste(id)
        if ('\n' in clean && !bracketed) {
            _pendingPaste.value = PendingPaste(id, clean)
        } else {
            send(id, encodePaste(clean, bracketed))
        }
    }

    fun confirmPaste() {
        val p = _pendingPaste.value ?: return
        _pendingPaste.value = null
        if (canSend(p.sessionId)) {
            send(p.sessionId, encodePaste(p.text, manager.bracketedPaste(p.sessionId)))
        }
    }

    fun cancelPaste() {
        _pendingPaste.value = null
    }

    /** The caller has checked that [id] may get it. */
    private fun send(id: String, text: String) {
        _inputs.tryEmit(Unit)
        manager.sendText(id, text)
    }

    /** Null while the app is locked. Keystrokes sent while connecting wait for the shell. */
    private fun inputTarget(): String? = current.value?.id?.takeIf { !isLocked() }

    /** For input that mustn't wait. Null until the session is connected. */
    private fun connectedTarget(): String? = current.value?.id?.takeIf(::canSend)

    private fun canSend(id: String) = !isLocked() &&
        manager.infos.value.any { it.id == id && it.status == SessionStatus.CONNECTED }

    // Read directly, since [locked] may lag the lock by a frame.
    private fun isLocked() = lock.value != LockState.UNLOCKED

    fun keyExchange(id: String) = manager.keyExchange(id)

    fun select(id: String) = manager.select(id)

    fun close(id: String) {
        viewArchive.remove(id)
        manager.close(id)
    }

    fun resize(id: String, cols: Int, rows: Int) = manager.resize(id, cols, rows)

    fun setFontSize(sp: Int) {
        viewModelScope.launch { settings.setFontSize(sp) }
    }

    private fun pick(list: List<SessionInfo>, id: String?) = list.firstOrNull { it.id == id } ?: list.lastOrNull()
}
