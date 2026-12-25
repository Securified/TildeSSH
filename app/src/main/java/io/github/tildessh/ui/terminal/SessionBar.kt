package io.github.tildessh.ui.terminal

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tildessh.R
import io.github.tildessh.core.ssh.CryptoPolicy
import io.github.tildessh.session.SessionInfo
import io.github.tildessh.session.SessionStatus
import io.github.tildessh.ui.ActionMenu
import io.github.tildessh.ui.AppIcons
import io.github.tildessh.ui.EdgeFade
import io.github.tildessh.ui.MenuAction
import io.github.tildessh.ui.MoreButton
import io.github.tildessh.ui.StatusDot
import io.github.tildessh.ui.TildeIconButton
import io.github.tildessh.ui.fadeEdges
import io.github.tildessh.ui.statusText
import io.github.tildessh.ui.theme.Heights
import io.github.tildessh.ui.theme.IconSize
import io.github.tildessh.ui.theme.caution
import io.github.tildessh.ui.theme.good

private val TabMaxWidth = 200.dp

/** The bar is taller, so a tap just above or below a tab still counts. */
private val TabHeight = 32.dp

@Composable
fun SessionBar(
    sessions: List<SessionInfo>,
    current: SessionInfo,
    keyboardVisible: Boolean,
    /** False while the session takes no input. A keyboard that is up can still be hidden. */
    keyboardAvailable: Boolean,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onReconnect: (String) -> Unit,
    onNew: () -> Unit,
    onNewToHost: (SessionInfo) -> Unit,
    onToggleKeyboard: () -> Unit,
    keyExchange: (String) -> String?,
) {
    val reconnect = stringResource(R.string.terminal_reconnect)
    val newToHost = stringResource(R.string.terminal_new_session_to_host)
    val close = stringResource(R.string.action_close)
    val actions = { s: SessionInfo ->
        listOfNotNull(
            if (s.isActive) null else MenuAction(reconnect) { onReconnect(s.id) },
            MenuAction(newToHost) { onNewToHost(s) },
            MenuAction(close) { onClose(s.id) },
        )
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Heights.CompactRow)
                .padding(horizontal = 4.dp),
        ) {
            TildeIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.terminal_back_to_hosts), onBack)
            if (sessions.size == 1) {
                SessionTab(
                    session = current,
                    label = current.host.label,
                    selected = true,
                    actions = actions(current),
                    keyExchange = keyExchange,
                    // A host without a name is already labelled with its address.
                    detail = current.host.address
                        .takeIf { current.status == SessionStatus.CONNECTED && current.host.name.isNotBlank() }
                        ?: statusText(current.status),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                )
            } else {
                SessionTabs(sessions, current, actions, onSelect, keyExchange, Modifier.weight(1f))
            }
            TildeIconButton(Icons.Default.Add, stringResource(R.string.action_new_session), onNew)
            TildeIconButton(
                if (keyboardVisible) AppIcons.KeyboardHide else AppIcons.Keyboard,
                stringResource(if (keyboardVisible) R.string.terminal_hide_keyboard else R.string.terminal_show_keyboard),
                onToggleKeyboard,
                enabled = keyboardVisible || keyboardAvailable,
            )
        }
    }
}

@Composable
private fun SessionTabs(
    sessions: List<SessionInfo>,
    current: SessionInfo,
    actions: (SessionInfo) -> List<MenuAction>,
    onSelect: (String) -> Unit,
    keyExchange: (String) -> String?,
    modifier: Modifier = Modifier,
) {
    val labels = sessionLabels(sessions)
    val list = rememberLazyListState()
    val currentIndex = sessions.indexOfFirst { it.id == current.id }
    val fade = with(LocalDensity.current) { EdgeFade.roundToPx() }
    LaunchedEffect(currentIndex, sessions.size) {
        if (currentIndex >= 0) list.reveal(currentIndex, fade)
    }
    LazyRow(
        state = list,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(horizontal = 4.dp),
        modifier = modifier
            .heightIn(min = Heights.CompactRow)
            .fadeEdges(list),
    ) {
        items(sessions, key = { it.id }) { s ->
            SessionTab(
                session = s,
                label = labels[s.id] ?: s.host.label,
                selected = s.id == current.id,
                actions = actions(s),
                keyExchange = keyExchange,
                modifier = Modifier.widthIn(max = TabMaxWidth),
                onSelect = { onSelect(s.id) },
            )
        }
    }
}

/** Scrolls the least distance that shows item [index] clear of the [fade] edges. */
private suspend fun LazyListState.reveal(index: Int, fade: Int) {
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) animateScrollToItem(index)
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val start = layoutInfo.viewportStartOffset + fade
    val end = layoutInfo.viewportEndOffset - fade
    val delta = when {
        item.offset < start -> item.offset - start
        // A tab wider than the gap between the fades lines up with the start.
        item.offset + item.size > end -> minOf(item.offset + item.size - end, item.offset - start)
        else -> 0
    }
    if (delta != 0) animateScrollBy(delta.toFloat())
}

/** [onSelect] is null when there is nothing to switch to. [detail] is only shown for a lone session. */
@Composable
private fun SessionTab(
    session: SessionInfo,
    label: String,
    selected: Boolean,
    actions: List<MenuAction>,
    keyExchange: (String) -> String?,
    modifier: Modifier = Modifier,
    onSelect: (() -> Unit)? = null,
    detail: String? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val menuLabel = stringResource(R.string.action_options, label)
    val status = statusText(session.status)
    val shape = MaterialTheme.shapes.medium
    val header = @Composable {
        val method = remember { if (session.status == SessionStatus.CONNECTED) keyExchange(session.id) else null }
        if (method != null) KeyExchangeInfo(method)
    }
    Surface(
        shape = shape,
        // Only the current one is filled: a gray for the others could be as bright as its color.
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .heightIn(min = TabHeight)
            .clip(shape)
            .combinedClickable(
                role = Role.Tab,
                onLongClickLabel = menuLabel,
                onLongClick = { menu = true },
                onClick = onSelect ?: { menu = true },
            )
            .semantics { this.selected = selected },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = if (selected) 0.dp else 12.dp),
        ) {
            StatusDot(session.status, Modifier.semantics { contentDescription = status })
            Row(
                Modifier
                    .weight(1f, fill = detail != null)
                    .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline(),
                )
                if (detail != null) {
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .alignByBaseline()
                            .then(if (detail == status) Modifier.clearAndSetSemantics { } else Modifier),
                    )
                }
            }
            if (selected) {
                MoreButton(
                    menuLabel,
                    actions,
                    open = menu,
                    onOpenChange = { menu = it },
                    modifier = Modifier.size(width = Heights.Control, height = TabHeight),
                    iconSize = IconSize.Small,
                    keepKeyboard = true,
                    menuHeader = header,
                )
            } else {
                Box { ActionMenu(actions, open = menu, onOpenChange = { menu = it }, keepKeyboard = true, header = header) }
            }
        }
    }
}

/**
 * [method] is the negotiated key exchange, which decides whether recorded traffic is safe from a future
 * quantum computer.
 */
@Composable
private fun KeyExchangeInfo(method: String) {
    val safe = CryptoPolicy.isQuantumSafe(method)
    Column(
        Modifier
            .semantics(mergeDescendants = true) { }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                if (safe) AppIcons.ShieldCheck else AppIcons.ShieldWarning,
                contentDescription = null,
                tint = with(MaterialTheme.colorScheme) { if (safe) good else caution },
                modifier = Modifier.size(IconSize.Small),
            )
            Text(
                stringResource(if (safe) R.string.terminal_quantum_safe else R.string.terminal_not_quantum_safe),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Text(method, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

/** A second session to the same host becomes "name (2)". */
fun sessionLabels(sessions: List<SessionInfo>): Map<String, String> {
    val seen = HashMap<String, Int>()
    return sessions.associate { s ->
        val base = s.host.label
        val n = seen.merge(base, 1, Int::plus) ?: 1
        s.id to if (n > 1) "$base ($n)" else base
    }
}
