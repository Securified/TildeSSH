package io.github.tildessh.ui.host

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.LoadError
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.security.SecretVault
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.security.VaultResult
import io.github.tildessh.security.sealPassword
import io.github.tildessh.ui.WhileUiSubscribed
import io.github.tildessh.ui.copyChars
import io.github.tildessh.ui.home.NaturalOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

private const val FORM_STATE = "host_editor_form"

internal val PORT_RANGE = 1..65535

enum class FieldError { Required, Invalid }

data class HostForm(
    val name: String = "",
    val hostname: String = "",
    val port: String = Host.DEFAULT_PORT.toString(),
    val username: String = "",
    val group: String = "",
    val keyId: String? = null,
    /** Applied on Save, so it can still be undone. */
    val removeSavedPassword: Boolean = false,
    /** Set once the user has tried to save. */
    val showErrors: Boolean = false,
) : java.io.Serializable {
    val portNumber: Int? get() = port.toIntOrNull()?.takeIf { it in PORT_RANGE }

    val hostnameError: FieldError?
        get() {
            val h = hostname.trim()
            // Catches pasted "user@host" and "host:port". An IPv6 address has at least two colons.
            val invalid = h.any { it.isWhitespace() || it.isISOControl() || it == '@' || it == '/' } || h.count { it == ':' } == 1
            return when {
                h.isEmpty() -> FieldError.Required
                invalid -> FieldError.Invalid
                else -> null
            }
        }

    val usernameError: Boolean get() = username.isBlank()
    val portError: Boolean get() = portNumber == null
    val isValid: Boolean get() = hostnameError == null && !usernameError && !portError

    /** Typing is the newer intent, so it wins over a pending remove. */
    fun passwordAction(typed: Boolean): PasswordAction = when {
        typed -> PasswordAction.Replace
        removeSavedPassword -> PasswordAction.Remove
        else -> PasswordAction.Keep
    }

    /** Only for a valid form. The id, password and lastUsed come from [base]. */
    fun applyTo(base: Host): Host = base.copy(
        name = name.trim(),
        hostname = hostname.trim(),
        port = checkNotNull(portNumber) { "Port out of range" },
        username = username.trim(),
        group = group.trim().ifEmpty { null },
    )
}

/** The key picker's entries, by id. Keys that share a name also show the start of their fingerprint. */
internal fun keyLabels(keys: List<SshKey>): List<Pair<String, String>> {
    val uses = keys.groupingBy { it.name }.eachCount()
    return keys.map { key ->
        val shared = uses.getValue(key.name) > 1
        val detail = if (shared) "${key.type}, ${key.fingerprint.substringAfter(':').take(SHORT_FINGERPRINT_CHARS)}…" else key.type
        key.id to "${key.name} ($detail)"
    }
}

private const val SHORT_FINGERPRINT_CHARS = 8

enum class PasswordAction { Replace, Remove, Keep }

class HostEditorViewModel(
    private val hosts: HostRepository,
    private val savedKeys: KeyRepository,
    private val vault: SecretVault,
    hostId: String?,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val existing: Host? = hosts.get(hostId)
    private val base: Host = existing ?: Host(hostname = "", username = "")
    val isNew = existing == null
    val hasSavedPassword = existing?.sealedPassword != null

    private val _form = MutableStateFlow(
        savedState.get<HostForm>(FORM_STATE) ?: existing?.let {
            HostForm(
                name = it.name,
                hostname = it.hostname,
                port = it.port.toString(),
                username = it.username,
                group = it.group.orEmpty(),
                keyId = it.keyId,
            )
        } ?: HostForm(),
    )
    val form: StateFlow<HostForm> = _form.asStateFlow()

    /**
     * Kept out of [HostForm] so the password isn't copied into every form state. Compose still holds
     * typed text as Strings until they are collected.
     */
    val password = TextFieldState()

    val keys: StateFlow<List<SshKey>> = savedKeys.items
    val keysError: StateFlow<LoadError?> = savedKeys.loadError
    val groups: StateFlow<List<String>> = hosts.items
        .map { list -> list.mapNotNull { it.groupName }.distinct().sortedWith(NaturalOrder) }
        .stateIn(viewModelScope, WhileUiSubscribed, emptyList())

    private var saving = false

    fun edit(transform: (HostForm) -> HostForm) = updateForm(transform)

    /** Only non-secret form fields enter instance state; [password] deliberately does not. */
    private fun updateForm(transform: (HostForm) -> HostForm) {
        val updated = transform(_form.value)
        _form.value = updated
        savedState[FORM_STATE] = updated
    }

    /**
     * If sealing fails nothing is saved, so the old password isn't lost. The typed one stays in the
     * field, or the next Save would silently keep the old one.
     */
    fun save(onDone: () -> Unit, onSealFailed: (VaultFailure) -> Unit) {
        if (saving) return
        val form = _form.value
        if (!form.isValid) {
            updateForm { it.copy(showErrors = true) }
            return
        }
        saving = true
        val action = form.passwordAction(typed = password.text.isNotEmpty())
        val chars = password.copyChars()
        viewModelScope.launch {
            val sealing = try {
                if (action == PasswordAction.Replace) vault.sealPassword(chars) else null
            } finally {
                chars.fill('\u0000')
            }
            if (sealing is VaultFailure) {
                saving = false
                onSealFailed(sealing)
                return@launch
            }
            val newSealed = (sealing as? VaultResult.Ok)?.value
            val saved = savedKeys.hostReferences.withLock {
                // Validate and save under the deletion lock, so the selected key cannot disappear in between.
                val keyId = form.keyId?.takeIf { savedKeys.get(it) != null || savedKeys.loadError.value != null }
                // Applied to the stored copy: a login may have saved a password since the editor opened.
                val apply = { current: Host ->
                    val sealed = when (action) {
                        PasswordAction.Replace -> newSealed
                        PasswordAction.Remove -> null
                        PasswordAction.Keep -> current.sealedPassword
                    }
                    form.applyTo(current).copy(keyId = keyId, sealedPassword = sealed)
                }
                if (hosts.get(base.id) != null) hosts.modify(base.id, apply) else hosts.upsert(apply(base))
            }
            saving = false
            if (saved) {
                password.clearText()
                // Or the next Save would remove the password just saved.
                if (action == PasswordAction.Replace) updateForm { it.copy(removeSavedPassword = false) }
                onDone()
            }
        }
    }

    /** Doesn't leave a typed password in the field's buffer. */
    override fun onCleared() {
        password.clearText()
    }
}
