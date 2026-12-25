package io.github.tildessh.ui.knownhosts

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.appContainer
import io.github.tildessh.core.hostkeys.KnownHost
import io.github.tildessh.ui.CardList
import io.github.tildessh.ui.ConfirmDialog
import io.github.tildessh.ui.EmptyState
import io.github.tildessh.ui.ListCard
import io.github.tildessh.ui.ListError
import io.github.tildessh.ui.LocalSnackbar
import io.github.tildessh.ui.MenuAction
import io.github.tildessh.ui.TitleBar
import io.github.tildessh.ui.containerViewModel
import kotlinx.coroutines.launch

@Composable
fun KnownHostsScreen(onBack: () -> Unit) {
    val vm = containerViewModel { KnownHostsViewModel(it.knownHosts) }
    val loaded by vm.hosts.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<KnownHost?>(null) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalContext.current.appContainer.clipboard
    val copied = stringResource(R.string.known_hosts_copied)
    val notSaved = stringResource(R.string.message_save_failed)

    Scaffold(
        topBar = { TitleBar(stringResource(R.string.known_hosts_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        CardList(padding) {
            val hosts = (loaded ?: return@CardList).getOrElse {
                item { ListError(stringResource(R.string.known_hosts_load_error)) }
                return@CardList
            }
            if (hosts.isEmpty()) {
                item { EmptyState(stringResource(R.string.known_hosts_empty_title), stringResource(R.string.known_hosts_empty_body)) }
                return@CardList
            }
            item {
                Text(
                    stringResource(R.string.known_hosts_explainer),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            // No item keys: two damaged entries of one host look the same, and duplicate keys crash the list.
            items(hosts) { h ->
                KnownHostCard(
                    host = h,
                    onCopy = {
                        clipboard.copy(h.fingerprint)
                        scope.launch { snackbar.showSnackbar(copied) }
                    },
                    onRemove = { removing = h },
                )
            }
        }
    }

    removing?.let { h ->
        ConfirmDialog(
            title = stringResource(R.string.known_hosts_remove_title, h.host),
            text = stringResource(R.string.known_hosts_remove_body),
            confirmLabel = stringResource(R.string.action_remove),
            onConfirm = {
                vm.remove(h, onFailed = { scope.launch { snackbar.showSnackbar(notSaved) } })
                removing = null
            },
            onDismiss = { removing = null },
        )
    }
}

@Composable
private fun KnownHostCard(host: KnownHost, onCopy: () -> Unit, onRemove: () -> Unit) {
    ListCard(
        headline = host.host,
        actions = listOf(
            MenuAction(stringResource(R.string.known_hosts_copy), onCopy),
            MenuAction(stringResource(R.string.action_remove), onRemove),
        ),
        supporting = { Text(host.type) },
        details = { Text(host.fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) },
    )
}
