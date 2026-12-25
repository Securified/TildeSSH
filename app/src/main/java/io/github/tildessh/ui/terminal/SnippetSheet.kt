package io.github.tildessh.ui.terminal

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tildessh.R
import io.github.tildessh.data.LoadError
import io.github.tildessh.data.model.Snippet
import io.github.tildessh.ui.AccessibilitySensitiveWindow
import io.github.tildessh.ui.ItemRow
import io.github.tildessh.ui.ListError
import io.github.tildessh.ui.MenuAction
import io.github.tildessh.ui.loadErrorText
import io.github.tildessh.ui.theme.Spacing

/** A tap runs a command. Its menu types it without pressing Enter. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnippetSheet(
    snippets: List<Snippet>,
    loadError: LoadError?,
    onDismiss: () -> Unit,
    onRun: (Snippet) -> Unit,
    onType: (Snippet) -> Unit,
    onManage: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        AccessibilitySensitiveWindow()
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            val inset = Modifier.padding(horizontal = Spacing.ScreenMargin)
            Text(
                stringResource(R.string.snippets_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = inset.padding(vertical = 8.dp),
            )
            loadError?.let { ListError(loadErrorText(it), inset) }
            if (snippets.isEmpty() && loadError == null) {
                Text(stringResource(R.string.snippets_empty_title), style = MaterialTheme.typography.bodyLarge, modifier = inset)
            }
            if (snippets.isNotEmpty() || loadError == null) {
                Text(
                    stringResource(if (snippets.isEmpty()) R.string.snippets_empty_body else R.string.terminal_snippets_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = inset.padding(bottom = 8.dp),
                )
            }
            snippets.forEach { SnippetRow(it, onRun = { onRun(it) }, onType = { onType(it) }) }
            FilledTonalButton(onClick = onManage, modifier = inset.padding(vertical = 8.dp)) {
                Text(stringResource(R.string.snippets_manage))
            }
        }
    }
}

@Composable
private fun SnippetRow(snippet: Snippet, onRun: () -> Unit, onType: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val menuLabel = stringResource(R.string.action_options, snippet.name)
    ItemRow(
        headline = snippet.name,
        menuLabel = menuLabel,
        actions = listOf(MenuAction(stringResource(R.string.terminal_snippet_type), onType)),
        menuOpen = menu,
        onMenuOpenChange = { menu = it },
        modifier = Modifier.combinedClickable(onLongClickLabel = menuLabel, onLongClick = { menu = true }, onClick = onRun),
        supporting = { Text(snippet.command, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    )
}
