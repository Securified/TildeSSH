package io.github.tildessh.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tildessh.R
import io.github.tildessh.data.LoadError
import io.github.tildessh.ui.theme.Heights
import io.github.tildessh.ui.theme.Spacing

@Composable
fun CardList(padding: PaddingValues, hasFab: Boolean = false, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = padding + PaddingValues(
            start = Spacing.ScreenMargin,
            end = Spacing.ScreenMargin,
            top = Spacing.CardGap,
            bottom = if (hasFab) Spacing.FabClearance else Spacing.ScreenMargin,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.CardGap),
        content = content,
    )
}

/** Without [onClick], a tap opens the menu of [actions]. [details] go below the first row, at full width. */
@Composable
fun ListCard(
    headline: String,
    actions: List<MenuAction>,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    headlineMaxLines: Int = Int.MAX_VALUE,
    border: BorderStroke? = null,
    leading: (@Composable () -> Unit)? = null,
    badge: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    details: (@Composable ColumnScope.() -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val menuLabel = stringResource(R.string.action_options, headline)
    TildeCard(
        onClick = onClick ?: { menu = true },
        onLongClick = { menu = true },
        onLongClickLabel = menuLabel,
        border = border,
        modifier = modifier,
    ) {
        ItemRow(
            headline = headline,
            menuLabel = menuLabel,
            actions = actions,
            menuOpen = menu,
            onMenuOpenChange = { menu = it },
            headlineMaxLines = headlineMaxLines,
            leading = leading,
            badge = badge,
            supporting = supporting,
        )
        if (details != null) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                content = details,
            )
        }
    }
}

/** The caller makes the row clickable and keeps [menuOpen], since a long-press opens the same menu. */
@Composable
fun ItemRow(
    headline: String,
    menuLabel: String,
    actions: List<MenuAction>,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    headlineMaxLines: Int = Int.MAX_VALUE,
    leading: (@Composable () -> Unit)? = null,
    badge: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = if (supporting != null) Heights.TallRow else Heights.Row)
            .padding(start = 16.dp, end = 4.dp),
    ) {
        leading?.invoke()
        Column(
            Modifier
                .weight(1f)
                // Only around the text: the 48dp menu button would push a one-line row past its height.
                .padding(start = if (leading != null) 16.dp else 0.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Text(
                headline,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = headlineMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (supporting != null) {
                ProvideTextStyle(
                    MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                    supporting,
                )
            }
        }
        badge?.invoke()
        MoreButton(menuLabel, actions, open = menuOpen, onOpenChange = onMenuOpenChange)
    }
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 64.dp, start = 8.dp, end = 8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun ListError(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier.padding(vertical = 8.dp),
    )
}

@Composable
fun loadErrorText(error: LoadError): String = stringResource(
    when (error) {
        LoadError.DAMAGED -> R.string.list_load_damaged
        LoadError.UNREADABLE -> R.string.list_load_unreadable
    },
)
