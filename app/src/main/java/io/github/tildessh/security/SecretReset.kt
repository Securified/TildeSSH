package io.github.tildessh.security

import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.LoadError
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ResetState {
    data object Idle : ResetState
    data object Confirming : ResetState
    data object Running : ResetState
    data object Failed : ResetState

    /** The new vault key works, but these kinds of old secrets still need durable cleanup. */
    data class CleanupFailed(val hosts: List<String>, val keys: List<String>) : ResetState

    data class Done(val hosts: List<String>, val keys: List<String>) : ResetState
}

/** Runs in [scope] and not a screen's, so leaving the screen doesn't stop it halfway. */
class SecretReset(
    val needed: StateFlow<Boolean>,
    private val replaceKey: () -> VaultResult<Unit>,
    private val hosts: HostRepository,
    private val keys: KeyRepository,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow<ResetState>(ResetState.Idle)
    val state: StateFlow<ResetState> = _state.asStateFlow()

    private data class PendingCleanup(
        val hostSecrets: Set<String>,
        val keySecrets: Set<String>,
        val lostHosts: List<String>,
        val lostKeys: List<String>,
    )

    /** Kept after dismissal so Settings can offer the unfinished reset again. */
    private val pending = MutableStateFlow<PendingCleanup?>(null)
    val cleanupPending: StateFlow<Boolean> = pending.map { it != null }
        .stateIn(scope, SharingStarted.Eagerly, false)
    val available: StateFlow<Boolean> = combine(needed, pending) { keyLost, cleanup ->
        keyLost || cleanup != null
    }.stateIn(scope, SharingStarted.Eagerly, needed.value)

    /** Also accepts an unfinished cleanup after the replacement vault key already works. */
    fun ask() {
        val cleanup = pending.value
        when {
            cleanup != null -> _state.compareAndSet(
                ResetState.Idle,
                ResetState.CleanupFailed(
                    hosts = if (cleanup.hostSecrets.isEmpty()) emptyList() else cleanup.lostHosts,
                    keys = if (cleanup.keySecrets.isEmpty()) emptyList() else cleanup.lostKeys,
                ),
            )
            needed.value -> _state.compareAndSet(ResetState.Idle, ResetState.Confirming)
        }
    }

    fun dismiss() = _state.update { if (it == ResetState.Running) it else ResetState.Idle }

    fun confirm() {
        val previous = _state.value
        val allowed = when (previous) {
            ResetState.Confirming -> needed.value || pending.value != null
            is ResetState.CleanupFailed -> pending.value != null
            else -> false
        }
        if (!allowed) {
            if (previous == ResetState.Confirming) dismiss()
            return
        }
        if (!_state.compareAndSet(previous, ResetState.Running)) return
        scope.launch { _state.value = if (pending.value == null) replaceAndClean() else cleanPending() }
    }

    /**
     * The key is replaced first. If that fails, nothing has been cleared and the reset can be tried again. If the
     * app dies right after, the old secrets can't be opened and each is asked for again when used.
     *
     * Only secrets listed before the key was replaced are cleared, since newer ones use the new key.
     */
    private suspend fun replaceAndClean(): ResetState {
        hosts.loaded.first { it }
        keys.loaded.first { it }
        // An unreadable file has no enumerable secrets. Treating that as clean would falsely report success.
        if (hosts.loadError.value == LoadError.UNREADABLE || keys.loadError.value == LoadError.UNREADABLE) {
            return ResetState.Failed
        }
        val lostHosts = hosts.items.value.filter { it.sealedPassword != null }
        val lostKeys = keys.items.value.filter { it.sealedPrivateKey != null }
        if (withContext(io) { replaceKey() } is VaultFailure) return ResetState.Failed
        pending.value = PendingCleanup(
            hostSecrets = lostHosts.mapNotNullTo(HashSet()) { it.sealedPassword },
            keySecrets = lostKeys.mapNotNullTo(HashSet()) { it.sealedPrivateKey },
            lostHosts = lostHosts.map { it.label },
            lostKeys = lostKeys.map { it.name },
        )
        return cleanPending()
    }

    /** Retries only failed repository writes. In particular, it never replaces the vault key a second time. */
    private suspend fun cleanPending(): ResetState {
        val before = pending.value ?: return ResetState.Failed
        val hostsClean = before.hostSecrets.isEmpty() || (
            hosts.loadError.value != LoadError.UNREADABLE && hosts.clearPasswords(before.hostSecrets)
            )
        val keysClean = before.keySecrets.isEmpty() || (
            keys.loadError.value != LoadError.UNREADABLE && keys.clearPrivateKeys(before.keySecrets)
            )
        val remaining = before.copy(
            hostSecrets = if (hostsClean) emptySet() else before.hostSecrets,
            keySecrets = if (keysClean) emptySet() else before.keySecrets,
        )
        if (hostsClean && keysClean) {
            pending.value = null
            return ResetState.Done(before.lostHosts, before.lostKeys)
        }
        pending.value = remaining
        return ResetState.CleanupFailed(
            hosts = if (hostsClean) emptyList() else before.lostHosts,
            keys = if (keysClean) emptyList() else before.lostKeys,
        )
    }
}
