package io.github.tildessh.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.security.ResetState
import io.github.tildessh.security.SecretReset

suspend fun SnackbarHostState.offerReset(message: String, action: String, reset: SecretReset) {
    val result = showSnackbar(message, actionLabel = action, duration = SnackbarDuration.Long)
    if (result == SnackbarResult.ActionPerformed) reset.ask()
}

@Composable
fun SecretResetHost(reset: SecretReset) {
    val state by reset.state.collectAsStateWithLifecycle()
    when (val s = state) {
        ResetState.Idle -> Unit
        ResetState.Confirming -> ConfirmDialog(
            title = stringResource(R.string.reset_confirm_title),
            text = stringResource(R.string.reset_confirm_body),
            confirmLabel = stringResource(R.string.action_reset),
            onConfirm = reset::confirm,
            onDismiss = reset::dismiss,
        )
        ResetState.Running -> TildeDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.reset_running)) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {},
        )
        ResetState.Failed -> NoticeDialog(stringResource(R.string.reset_failed_title), reset::dismiss) {
            Text(stringResource(R.string.reset_failed_body))
        }
        is ResetState.CleanupFailed -> ConfirmDialog(
            title = stringResource(R.string.reset_cleanup_failed_title),
            text = stringResource(R.string.reset_cleanup_failed_body),
            confirmLabel = stringResource(R.string.action_retry),
            onConfirm = reset::confirm,
            onDismiss = reset::dismiss,
        )
        is ResetState.Done -> NoticeDialog(stringResource(R.string.reset_done_title), reset::dismiss) {
            if (s.hosts.isEmpty() && s.keys.isEmpty()) Text(stringResource(R.string.reset_done_nothing))
            if (s.hosts.isNotEmpty()) DialogSection(stringResource(R.string.reset_done_hosts)) { Text(s.hosts.joinToString("\n")) }
            if (s.keys.isNotEmpty()) DialogSection(stringResource(R.string.reset_done_keys)) { Text(s.keys.joinToString("\n")) }
        }
    }
}
