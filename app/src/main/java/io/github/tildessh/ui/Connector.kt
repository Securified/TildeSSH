package io.github.tildessh.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.tildessh.R
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.security.SecretKind
import io.github.tildessh.security.SecretVault
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.security.VaultResult
import io.github.tildessh.security.decodeUtf8AndWipe
import io.github.tildessh.security.sealPassword
import io.github.tildessh.security.unseal
import io.github.tildessh.session.SessionManager
import io.github.tildessh.session.StaleConnectionException
import io.github.tildessh.data.model.sameLogin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

sealed interface ConnectorEvent {
    data object ShowTerminal : ConnectorEvent

    data class Message(@param:StringRes val text: Int, val arg: String? = null, val offerReset: Boolean = false) : ConnectorEvent
}

/**
 * [replacing] is the dropped tab to reconnect. [unreadable] means the saved password can never be
 * opened again. [reasons] say why the saved credentials can't be used.
 */
class PasswordRequest(
    val host: Host,
    internal val replacing: String?,
    internal val unreadable: Boolean,
    internal val epoch: Long,
    val reasons: List<ConnectorEvent.Message>,
)

/** Starts sessions for saved hosts. Activity-scoped, so a connect in progress survives rotation. */
class Connector(
    private val sessions: SessionManager,
    private val hosts: HostRepository,
    private val keys: KeyRepository,
    private val vault: SecretVault,
) : ViewModel() {
    private val _events = Channel<ConnectorEvent>(Channel.BUFFERED)
    val events: Flow<ConnectorEvent> = _events.receiveAsFlow()

    private val _passwordRequest = MutableStateFlow<PasswordRequest?>(null)
    val passwordRequest: StateFlow<PasswordRequest?> = _passwordRequest.asStateFlow()

    /** Oldest first. Only the first is shown, so a later one can't take over what is being typed. */
    private val requests = ArrayDeque<PasswordRequest>()

    /** Hosts whose session has no tab yet. Stops a second tap from starting another one. */
    private val starting = mutableSetOf<String>()

    /** Shows the host's live tab, else its newest ended one, else connects. Skips tabs from before the host was edited. */
    fun open(host: Host) {
        if (host.id in starting) return
        val tabs = sessions.infos.value.filter { it.host.id == host.id && it.host.sameLogin(host) }
        val existing = tabs.firstOrNull { it.isActive } ?: tabs.lastOrNull()
        if (existing != null) {
            sessions.select(existing.id)
            _events.trySend(ConnectorEvent.ShowTerminal)
        } else {
            connect(host, replacing = null)
        }
    }

    fun newSession(host: Host) = connect(hosts.current(host), replacing = null)

    /** The dropped tab is closed only once its replacement has started. */
    fun reconnect(sessionId: String) {
        val info = sessions.infos.value.firstOrNull { it.id == sessionId } ?: return
        connect(hosts.current(info.host), replacing = sessionId)
    }

    fun dismissPasswordRequest() {
        requests.removeFirstOrNull()
        _passwordRequest.value = requests.firstOrNull()
    }

    /** Takes ownership of [password]. */
    fun connectWithPassword(host: Host, password: CharArray, remember: Boolean) {
        val request = requests.firstOrNull()
        dismissPasswordRequest()
        launchStart(host) {
            var owned: CharArray? = password
            try {
                val sealed = if (remember) vault.sealPassword(password) else null
                start(host, password, null, request?.replacing, request?.epoch ?: sessions.connectionEpoch) {
                    val saved = when {
                        sealed is VaultResult.Ok -> sealed.value
                        // Without Remember, only a password that can never be opened again is forgotten.
                        sealed == null && request?.unreadable == true -> null
                        else -> host.sealedPassword
                    }
                    hosts.modify(host.id) {
                        // If the host was edited during the login, its current password stays.
                        val unchanged = it.sameLogin(host) && it.sealedPassword == host.sealedPassword
                        it.copy(sealedPassword = if (unchanged) saved else it.sealedPassword, lastUsed = System.currentTimeMillis())
                    }
                    if (sealed is VaultFailure) passwordNotSaved(sealed)
                }
                owned = null
            } finally {
                owned?.fill('\u0000')
            }
        }
    }

    private fun connect(host: Host, replacing: String?) {
        val epoch = sessions.connectionEpoch
        val key = host.keyId?.let(keys::get)
        val reasons = mutableListOf<ConnectorEvent.Message>()
        if (host.keyId != null && key == null) {
            val missing = if (keys.loadError.value == null) R.string.message_key_missing else R.string.message_keys_unreadable
            reasons += ConnectorEvent.Message(missing)
        }
        if (key == null && host.sealedPassword == null) {
            askForPassword(host, replacing, reasons, epoch = epoch)
            return
        }
        val existed = hosts.get(host.id) != null
        launchStart(host) {
            var privateKey: ByteArray? = null
            var password: CharArray? = null
            try {
                // Either credential is enough, so one that can't be unsealed is skipped.
                val openedKey = key?.let { unsealKey(it, reasons) }
                privateKey = (openedKey as? VaultResult.Ok)?.value
                // Without the vault's key the password can't open either.
                val sealedPassword = host.sealedPassword.takeIf { openedKey != VaultFailure.KeyLost }
                val openedPassword = sealedPassword?.let { unsealPassword(it, reasons) }
                password = (openedPassword as? VaultResult.Ok)?.value?.decodeUtf8AndWipe()
                // Closed or already reconnected while unsealing.
                if (replacing != null && sessions.infos.value.none { it.id == replacing }) return@launchStart
                // Deleted while unsealing. Its other tabs may be closed already, and this one would be left behind.
                if (replacing == null && existed && hosts.get(host.id) == null) return@launchStart
                if (privateKey == null && password == null) {
                    askForPassword(
                        host,
                        replacing,
                        reasons,
                        unreadable = openedPassword == VaultFailure.Unreadable,
                        epoch = epoch,
                    )
                    return@launchStart
                }
                reasons.forEach(_events::trySend)
                start(host, password, privateKey, replacing, epoch) { hosts.touch(host.id) }
                password = null
                privateKey = null
            } finally {
                password?.fill('\u0000')
                privateKey?.fill(0)
            }
        }
    }

    private fun askForPassword(
        host: Host,
        replacing: String?,
        reasons: List<ConnectorEvent.Message>,
        unreadable: Boolean = false,
        epoch: Long,
    ) {
        if (requests.none { it.host.id == host.id }) requests += PasswordRequest(host, replacing, unreadable, epoch, reasons)
        _passwordRequest.value = requests.first()
    }

    private fun launchStart(host: Host, block: suspend () -> Unit) {
        starting += host.id
        viewModelScope.launch {
            try {
                block()
            } finally {
                starting -= host.id
            }
        }
    }

    /** SessionManager.open owns the credentials from here and wipes them when the attempt ends. */
    private fun start(
        host: Host,
        password: CharArray?,
        privateKey: ByteArray?,
        replacing: String?,
        epoch: Long,
        onConnected: suspend () -> Unit,
    ) {
        try {
            sessions.open(
                host,
                password,
                privateKey,
                continuing = replacing,
                expectedEpoch = epoch,
                onConnected = onConnected,
            )
        } catch (_: StaleConnectionException) {
            // SessionManager has wiped the credentials; Disconnect all intentionally leaves no new tab.
            return
        }
        replacing?.let(sessions::close)
        _events.trySend(ConnectorEvent.ShowTerminal)
    }

    private suspend fun unsealKey(key: SshKey, reasons: MutableList<ConnectorEvent.Message>): VaultResult<ByteArray> {
        val opened = key.sealedPrivateKey?.let { vault.unseal(it, SecretKind.PRIVATE_KEY) } ?: VaultFailure.Unreadable
        when (opened) {
            is VaultResult.Ok -> Unit
            VaultFailure.TryAgain -> reasons += ConnectorEvent.Message(R.string.message_key_locked, key.name)
            VaultFailure.Unreadable -> reasons += ConnectorEvent.Message(R.string.message_key_unreadable, key.name)
            VaultFailure.KeyLost -> reasons += ConnectorEvent.Message(R.string.message_key_storage_lost, key.name, offerReset = true)
        }
        return opened
    }

    private suspend fun unsealPassword(sealed: String, reasons: MutableList<ConnectorEvent.Message>): VaultResult<ByteArray> {
        val opened = vault.unseal(sealed, SecretKind.PASSWORD)
        when (opened) {
            is VaultResult.Ok -> Unit
            VaultFailure.TryAgain -> reasons += ConnectorEvent.Message(R.string.message_password_locked)
            VaultFailure.Unreadable -> reasons += ConnectorEvent.Message(R.string.message_password_unreadable)
            VaultFailure.KeyLost -> reasons += ConnectorEvent.Message(R.string.message_password_storage_lost, offerReset = true)
        }
        return opened
    }

    private fun passwordNotSaved(failure: VaultFailure) {
        if (failure == VaultFailure.KeyLost) {
            message(R.string.message_connected_storage_lost, offerReset = true)
        } else {
            message(R.string.message_connected_not_saved)
        }
    }

    private fun message(@StringRes text: Int, arg: String? = null, offerReset: Boolean = false) {
        _events.trySend(ConnectorEvent.Message(text, arg, offerReset))
    }
}
