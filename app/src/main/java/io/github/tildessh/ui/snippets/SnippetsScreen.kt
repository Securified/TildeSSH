package io.github.tildessh.ui.snippets

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.data.model.Snippet
import io.github.tildessh.ui.AddButton
import io.github.tildessh.ui.CancelButton
import io.github.tildessh.ui.CardList
import io.github.tildessh.ui.ConfirmButton
import io.github.tildessh.ui.DialogBody
import io.github.tildessh.ui.EmptyState
import io.github.tildessh.ui.ListCard
import io.github.tildessh.ui.ListError
import io.github.tildessh.ui.MenuAction
import io.github.tildessh.ui.NoPersonalizedLearning
import io.github.tildessh.ui.TildeDialog
import io.github.tildessh.ui.TitleBar
import io.github.tildessh.ui.UndoSnackbarHost
import io.github.tildessh.ui.containerViewModel
import io.github.tildessh.ui.loadErrorText

private const val DEFAULT_NAME_LENGTH = 30

@Composable
fun SnippetsScreen(onBack: () -> Unit) {
    val vm = containerViewModel { SnippetsViewModel(it) }
    val snippets by vm.snippets.collectAsStateWithLifecycle()
    val loadError by vm.loadError.collectAsStateWithLifecycle()
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val editing = snippets.firstOrNull { it.id == editingId }
    val resources = LocalResources.current

    Scaffold(
        topBar = { TitleBar(stringResource(R.string.snippets_title), onBack) },
        floatingActionButton = { AddButton(stringResource(R.string.snippets_new)) { creating = true } },
        snackbarHost = { UndoSnackbarHost(vm.deletion) { resources.getString(R.string.snippets_deleted, it.value.name) } },
    ) { padding ->
        CardList(padding, hasFab = true) {
            loadError?.let { item { ListError(loadErrorText(it)) } }
            if (snippets.isEmpty() && loadError == null) {
                item { EmptyState(stringResource(R.string.snippets_empty_title), stringResource(R.string.snippets_empty_body)) }
            }
            items(snippets, key = { it.id }) { s ->
                ListCard(
                    headline = s.name,
                    onClick = { editingId = s.id },
                    actions = listOf(
                        MenuAction(stringResource(R.string.action_edit)) { editingId = s.id },
                        MenuAction(stringResource(R.string.action_delete)) { vm.delete(s) },
                    ),
                    supporting = {
                        Text(s.command, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                )
            }
        }
    }

    if (creating || editing != null) {
        SnippetDialog(
            initial = editing,
            onDismiss = {
                creating = false
                editingId = null
            },
            onSave = {
                vm.save(it)
                creating = false
                editingId = null
            },
        )
    }
}

@Composable
private fun SnippetDialog(initial: Snippet?, onDismiss: () -> Unit, onSave: (Snippet) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var command by rememberSaveable { mutableStateOf(initial?.command.orEmpty()) }
    val changed = name != initial?.name.orEmpty() || command != initial?.command.orEmpty()
    TildeDialog(
        onDismissRequest = onDismiss,
        // A stray tap shouldn't throw away what was written.
        dismissOnClickOutside = !changed,
        title = { Text(stringResource(if (initial == null) R.string.snippets_new else R.string.snippets_edit)) },
        text = {
            DialogBody {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_name)) },
                    singleLine = true,
                )
                NoPersonalizedLearning {
                    OutlinedTextField(
                        value = command,
                        onValueChange = { command = it },
                        label = { Text(stringResource(R.string.snippets_command)) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                        ),
                    )
                }
            }
        },
        confirmButton = {
            ConfirmButton(stringResource(R.string.action_save), enabled = command.isNotBlank(), onClick = {
                val trimmed = command.trim()
                val n = name.trim().ifEmpty { trimmed.take(DEFAULT_NAME_LENGTH) }
                onSave(initial?.copy(name = n, command = trimmed) ?: Snippet(name = n, command = trimmed))
            })
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}
