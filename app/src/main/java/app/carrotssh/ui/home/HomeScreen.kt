package app.carrotssh.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.carrotssh.R
import app.carrotssh.data.HostSort
import app.carrotssh.data.model.Host
import app.carrotssh.session.SessionStatus
import app.carrotssh.ui.AddButton
import app.carrotssh.ui.AppIcons
import app.carrotssh.ui.BackButton
import app.carrotssh.ui.Connector
import app.carrotssh.ui.EmptyState
import app.carrotssh.ui.ListCard
import app.carrotssh.ui.ListError
import app.carrotssh.ui.MenuAction
import app.carrotssh.ui.NoPersonalizedLearning
import app.carrotssh.ui.StatusDot
import app.carrotssh.ui.CarrotIconButton
import app.carrotssh.ui.CarrotMenu
import app.carrotssh.ui.UndoSnackbarHost
import app.carrotssh.ui.containerViewModel
import app.carrotssh.ui.loadErrorText
import app.carrotssh.ui.statusText
import app.carrotssh.ui.theme.Heights
import app.carrotssh.ui.theme.IconSize
import app.carrotssh.ui.theme.LocalAppDynamicColor
import app.carrotssh.ui.theme.Spacing
import app.carrotssh.ui.theme.carrotColors
import kotlinx.coroutines.flow.drop

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    connector: Connector,
    onNewHost: () -> Unit,
    onEditHost: (String) -> Unit,
    onSettings: () -> Unit,
) {
    val vm = containerViewModel { HomeViewModel(it.hosts, it.sessions, it.settings, it.currentSettings) }
    val state by vm.state.collectAsStateWithLifecycle()
    var searching by rememberSaveable { mutableStateOf(false) }
    // Only opening search raises the keyboard, not coming back to Home with it open.
    var focusSearch by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current
    val listState = rememberLazyListState()
    val ungrouped = stringResource(R.string.home_ungrouped)

    fun closeSearch() {
        searching = false
        vm.query.clearText()
    }
    BackHandler(enabled = searching) { closeSearch() }
    // New results start from the top. Skipping the first value keeps the scroll position on coming back to Home.
    LaunchedEffect(listState) {
        snapshotFlow { state.query }.drop(1).collect { listState.scrollToItem(0) }
    }

    fun deletedMessage(deleted: DeletedHost): String {
        val label = deleted.host.label
        val tabs = deleted.tabs
        return if (tabs > 0) {
            resources.getQuantityString(R.plurals.home_host_deleted_sessions, tabs, label, tabs)
        } else {
            resources.getString(R.string.home_host_deleted, label)
        }
    }

    Scaffold(
        topBar = {
            if (searching) {
                SearchTopBar(
                    query = vm.query,
                    focus = focusSearch,
                    onFocused = { focusSearch = false },
                    onClose = ::closeSearch,
                )
            } else {
                TopAppBar(
                    title = {
                        val appName = stringResource(R.string.app_name)
                        val (body, leaf) = carrotColors(MaterialTheme.colorScheme, LocalAppDynamicColor.current)
                        Box(
                            modifier = Modifier
                                .size(IconSize.Standard)
                                .clearAndSetSemantics {
                                    contentDescription = appName
                                    heading()
                                },
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_carrot_body),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                tint = body,
                            )
                            Icon(
                                painterResource(R.drawable.ic_carrot_leaf),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                tint = leaf,
                            )
                        }
                    },
                    actions = {
                        if (state.hasHosts) {
                            CarrotIconButton(Icons.Default.Search, stringResource(R.string.home_search), onClick = {
                                searching = true
                                focusSearch = true
                            })
                            SortButton(state.sort, vm::setSort)
                        }
                        CarrotIconButton(Icons.Default.Settings, stringResource(R.string.settings_title), onSettings)
                    },
                )
            }
        },
        floatingActionButton = { AddButton(stringResource(R.string.home_new_host), onNewHost) },
        snackbarHost = { UndoSnackbarHost(vm.deletion, ::deletedMessage) },
    ) { padding ->
        // The window doesn't shrink for the keyboard, so pad for it and let search results scroll above it.
        val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(
                top = Spacing.CardGap / 2,
                bottom = (imeBottom - padding.calculateBottomPadding()).coerceAtLeast(0.dp) + Spacing.FabClearance,
            ),
        ) {
            state.loadError?.let { error ->
                item(key = "load-error") { ListError(loadErrorText(error), Modifier.padding(horizontal = Spacing.ScreenMargin)) }
            }
            state.sections.forEach { section ->
                val title = section.name ?: if (state.sections.size > 1) ungrouped else null
                if (title != null) {
                    item(key = section.name?.let { "g-$it" } ?: "ungrouped") {
                        GroupHeader(
                            title = title,
                            collapsed = section.collapsed,
                            status = section.status,
                            connected = section.connected,
                            // Searching expands every section, so collapsing would do nothing visible.
                            canToggle = state.query.isBlank(),
                            onToggle = { vm.toggleGroup(section.name, !section.collapsed) },
                        )
                    }
                }
                if (!section.collapsed) {
                    items(section.rows, key = { "h-" + it.host.id }) { row ->
                        HostItem(
                            row = row,
                            onClick = { connector.open(row.host) },
                            onNewSession = { connector.newSession(row.host) },
                            onCloseSessions = { vm.closeSessions(row.host) },
                            onEdit = { onEditHost(row.host.id) },
                            onDelete = { vm.delete(row.host) },
                        )
                    }
                }
            }
            if (state.loaded && !state.hasHosts && state.loadError == null) {
                item(key = "empty") {
                    EmptyState(
                        stringResource(R.string.home_empty_title),
                        stringResource(R.string.home_empty_body),
                        Modifier.padding(horizontal = Spacing.ScreenMargin),
                    )
                }
            }
            if (state.hasHosts && state.sections.isEmpty()) item(key = "no-matches") { NoMatches(state.query) }
        }
    }
}

/** A collapsed group shows and speaks the [status] of the cards it hides. */
@Composable
private fun GroupHeader(
    title: String,
    collapsed: Boolean,
    status: SessionStatus?,
    connected: Int,
    canToggle: Boolean,
    onToggle: () -> Unit,
) {
    val dot = status.takeIf { collapsed }
    val spoken = when (dot) {
        SessionStatus.CONNECTED -> pluralStringResource(R.plurals.home_group_connected, connected, title, connected)
        SessionStatus.CONNECTING -> stringResource(R.string.home_group_connecting, title)
        else -> title
    }
    val toggle = if (canToggle) {
        val label = stringResource(if (collapsed) R.string.home_expand_group else R.string.home_collapse_group, title)
        val state = stringResource(if (collapsed) R.string.home_group_collapsed else R.string.home_group_expanded)
        Modifier
            .clickable(onClickLabel = label, role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }
    } else {
        Modifier
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(toggle)
            .semantics(mergeDescendants = true) { heading() }
            .heightIn(min = Heights.CompactRow)
            .padding(start = Spacing.ScreenMargin + 16.dp, end = Spacing.ScreenMargin + 16.dp, top = 20.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .clearAndSetSemantics { contentDescription = spoken },
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Not filling, so the dot sits right after the title.
                modifier = Modifier.weight(1f, fill = false),
            )
            if (dot != null) {
                Spacer(Modifier.width(8.dp))
                StatusDot(dot)
            }
        }
        if (canToggle) {
            Icon(
                if (collapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Back closes the search and clears the query. Host names are typed here, so the keyboard is asked not to learn them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchTopBar(
    query: TextFieldState,
    focus: Boolean,
    onFocused: () -> Unit,
    onClose: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = stringResource(R.string.home_search_hint)
    val label = stringResource(R.string.home_search)
    TopAppBar(
        navigationIcon = { BackButton(onClose) },
        title = {
            NoPersonalizedLearning {
                TextField(
                    state = query,
                    placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Search,
                    ),
                    onKeyboardAction = { keyboard?.hide() },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        // The placeholder goes once something is typed. This keeps the field named.
                        .semantics { contentDescription = label },
                )
            }
        },
        actions = {
            if (query.text.isNotEmpty()) {
                CarrotIconButton(Icons.Default.Close, stringResource(R.string.home_search_clear), onClick = { query.clearText() })
            }
        },
    )
    LaunchedEffect(focus) {
        if (focus) {
            focusRequester.requestFocus()
            onFocused()
        }
    }
}

@Composable
private fun SortButton(sort: HostSort, onSort: (HostSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        CarrotIconButton(AppIcons.Sort, stringResource(R.string.home_sort), onClick = { open = true })
        CarrotMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(HostSort.NAME to R.string.home_sort_name, HostSort.LAST_USED to R.string.home_sort_last_used)
                .forEach { (option, label) ->
                    val isCurrent = option == sort
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        leadingIcon = { RadioButton(selected = isCurrent, onClick = null) },
                        onClick = {
                            open = false
                            onSort(option)
                        },
                        modifier = Modifier.semantics {
                            role = Role.RadioButton
                            selected = isCurrent
                        },
                    )
                }
        }
    }
}

@Composable
private fun HostItem(
    row: HostRow,
    onClick: () -> Unit,
    onNewSession: () -> Unit,
    onCloseSessions: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val host = row.host
    val state = row.status?.let { status ->
        if (status == SessionStatus.CONNECTED && row.connected > 1) {
            pluralStringResource(R.plurals.sessions_connected, row.connected, row.connected)
        } else {
            statusText(status)
        }
    }
    val actions = listOfNotNull(
        MenuAction(stringResource(R.string.action_new_session), onNewSession),
        // Counts dropped tabs too, since it closes them.
        if (row.open > 0) MenuAction(pluralStringResource(R.plurals.home_close_sessions, row.tabs, row.tabs), onCloseSessions) else null,
        MenuAction(stringResource(R.string.action_edit), onEdit),
        MenuAction(stringResource(R.string.action_delete), onDelete),
    )
    val supporting = supportingText(row)
    val live = row.status == SessionStatus.CONNECTED
    val accent = MaterialTheme.colorScheme.primary
    ListCard(
        headline = host.label,
        actions = actions,
        onClick = onClick,
        headlineMaxLines = 1,
        border = if (live) BorderStroke(1.5.dp, accent) else null,
        leading = { HostAvatar(host.label, row.status, ringColor = MaterialTheme.colorScheme.surfaceContainer) },
        badge = {
            // Hidden from screen readers: the row's stateDescription already gives the count.
            if (live && row.connected > 1) {
                Badge(
                    containerColor = accent,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.clearAndSetSemantics { },
                ) { Text(row.connected.toString()) }
            }
        },
        supporting = supporting?.let { text ->
            {
                Text(
                    text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics { if (host.name.isNotBlank()) contentDescription = host.address },
                )
            }
        },
        modifier = Modifier
            .padding(horizontal = Spacing.ScreenMargin, vertical = Spacing.CardGap / 2)
            .semantics { if (state != null) stateDescription = state },
    )
}

@Composable
private fun supportingText(row: HostRow): AnnotatedString? {
    val address = row.host.address.takeIf { row.host.name.isNotBlank() }
    val status = row.status?.takeIf { it != SessionStatus.CONNECTED }
    if (address == null && status == null) return null
    val statusLabel = status?.let { statusText(it) }
    val error = MaterialTheme.colorScheme.error
    return buildAnnotatedString {
        if (address != null) append(address)
        if (statusLabel != null) {
            if (address != null) append(" · ")
            if (status == SessionStatus.FAILED) withStyle(SpanStyle(color = error)) { append(statusLabel) } else append(statusLabel)
        }
    }
}

/** Hidden from screen readers, since the row announces the label and state. [ringColor] must match the card. */
@Composable
private fun HostAvatar(label: String, status: SessionStatus?, ringColor: Color) {
    Box(Modifier.clearAndSetSemantics { }) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(Heights.Control)
                .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
        ) {
            Text(
                label.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        if (status != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 2.dp, y = 2.dp)
                    .background(ringColor, CircleShape)
                    .padding(2.dp),
            ) { StatusDot(status) }
        }
    }
}

@Composable
private fun NoMatches(query: String) {
    Text(
        stringResource(R.string.home_search_empty, query),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 64.dp, start = 24.dp, end = 24.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}
