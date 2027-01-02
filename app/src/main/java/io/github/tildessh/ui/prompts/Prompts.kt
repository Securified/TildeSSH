package io.github.tildessh.ui.prompts

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.appContainer
import io.github.tildessh.data.model.Host
import io.github.tildessh.session.PendingPrompt
import io.github.tildessh.ui.CancelButton
import io.github.tildessh.ui.ConfirmButton
import io.github.tildessh.ui.DialogBody
import io.github.tildessh.ui.DialogSection
import io.github.tildessh.ui.HideOverlays
import io.github.tildessh.ui.NoPersonalizedLearning
import io.github.tildessh.ui.OptionRow
import io.github.tildessh.ui.PasswordField
import io.github.tildessh.ui.TildeDialog
import io.github.tildessh.ui.takeChars

@Composable
fun PromptHost() {
    val sessions = LocalContext.current.appContainer.sessions
    val prompts by sessions.prompts.collectAsStateWithLifecycle()
    val p = prompts.firstOrNull() ?: return
    // Keyed so the next question starts with a new guard and an empty field.
    key(p) {
        val guard = remember { DoubleTapGuard() }
        when (p) {
            is PendingPrompt.HostKey -> HostKeyDialog(p, guard)
            is PendingPrompt.Auth -> AuthDialog(p, guard)
        }
    }
}

/** Ignores answers just after a question appears. Otherwise a double tap would answer the next one unread. */
internal class DoubleTapGuard(private val clock: () -> Long = SystemClock::uptimeMillis) {
    private val shownAt = clock()

    fun answer(send: () -> Unit) {
        if (clock() - shownAt >= MIN_READ_MILLIS) send()
    }

    private companion object {
        const val MIN_READ_MILLIS = 500L
    }
}

@Composable
private fun HostKeyDialog(p: PendingPrompt.HostKey, guard: DoubleTapGuard) {
    val prompt = p.prompt
    val answer = { trust: Boolean -> guard.answer { p.answer.complete(trust) } }
    TildeDialog(
        onDismissRequest = { answer(false) },
        title = {
            Text(
                stringResource(if (prompt.changed) R.string.hostkey_changed_title else R.string.hostkey_new_title),
                color = if (prompt.changed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            DialogBody {
                Text(
                    stringResource(if (prompt.changed) R.string.hostkey_changed_body else R.string.hostkey_new_body, prompt.host),
                )
                DialogSection(stringResource(R.string.hostkey_offered)) { ServerKey(prompt.keyType, prompt.fingerprint) }
                if (prompt.previous.isNotEmpty()) {
                    DialogSection(stringResource(R.string.hostkey_previous)) {
                        prompt.previous.forEach { ServerKey(it.type, it.fingerprint) }
                    }
                }
            }
        },
        confirmButton = {
            HideOverlays()
            ConfirmButton(
                stringResource(if (prompt.changed) R.string.hostkey_trust_anyway else R.string.hostkey_trust),
                onClick = { answer(true) },
                destructive = prompt.changed,
            )
        },
        dismissButton = { CancelButton { answer(false) } },
    )
}

@Composable
private fun ServerKey(type: String, fingerprint: String) {
    Column {
        Text(type)
        Text(fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AuthDialog(p: PendingPrompt.Auth, guard: DoubleTapGuard) {
    val answer = remember { TextFieldState() }
    val submit = {
        guard.answer {
            // JSch's keyboard-interactive API takes Strings, so one copy can't be wiped.
            val chars = answer.takeChars()
            p.answer.complete(String(chars))
            chars.fill('\u0000')
        }
    }
    val cancel = { guard.answer { p.answer.complete(null) } }
    val serverText = listOf(p.prompt.name, p.prompt.instruction).filter { it.isNotBlank() }.joinToString("\n")
    TildeDialog(
        onDismissRequest = cancel,
        // Our own label, since the server's name and instruction could pose as another host.
        title = { Text(p.hostLabel) },
        text = {
            DialogBody {
                if (serverText.isNotEmpty()) DialogSection(stringResource(R.string.auth_from_server)) { Text(serverText) }
                if (p.prompt.echo) {
                    NoPersonalizedLearning {
                        OutlinedTextField(
                            state = answer,
                            label = { Text(p.prompt.prompt) },
                            lineLimits = TextFieldLineLimits.SingleLine,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done,
                            ),
                            onKeyboardAction = { submit() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    PasswordField(answer, p.prompt.prompt, Modifier.fillMaxWidth(), onSubmit = { submit() })
                }
            }
        },
        confirmButton = {
            HideOverlays()
            ConfirmButton(stringResource(R.string.action_ok), onClick = { submit() })
        },
        dismissButton = { CancelButton(cancel) },
    )
}

/** [reasons] say why the saved credentials can't be used. [onReset] is set when only resetting secure storage helps. */
@Composable
fun PasswordDialog(
    host: Host,
    reasons: List<String>,
    onReset: (() -> Unit)?,
    onDismiss: () -> Unit,
    onConnect: (CharArray, Boolean) -> Unit,
) {
    val password = remember { TextFieldState() }
    var rememberIt by remember { mutableStateOf(true) }
    val connect = { if (password.text.isNotEmpty()) onConnect(password.takeChars(), rememberIt) }
    TildeDialog(
        onDismissRequest = onDismiss,
        title = { Text(host.label) },
        text = {
            DialogBody {
                Text(host.address)
                reasons.forEach { Text(it) }
                if (onReset != null) TextButton(onClick = onReset) { Text(stringResource(R.string.action_reset)) }
                PasswordField(
                    password,
                    stringResource(R.string.field_password),
                    Modifier.fillMaxWidth(),
                    imeAction = ImeAction.Go,
                    onSubmit = { connect() },
                )
                OptionRow(
                    stringResource(R.string.field_remember_password),
                    Modifier.toggleable(rememberIt, role = Role.Checkbox) { rememberIt = it },
                ) { Checkbox(checked = rememberIt, onCheckedChange = null) }
            }
        },
        confirmButton = {
            HideOverlays()
            ConfirmButton(stringResource(R.string.action_connect), onClick = { connect() }, enabled = password.text.isNotEmpty())
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}
