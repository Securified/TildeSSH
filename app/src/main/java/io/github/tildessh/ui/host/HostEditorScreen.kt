package io.github.tildessh.ui.host

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.appContainer
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.ui.AccessibilitySensitiveWindow
import io.github.tildessh.ui.AppIcons
import io.github.tildessh.ui.CardSection
import io.github.tildessh.ui.HideOverlaysWhileFocused
import io.github.tildessh.ui.LocalAppLocked
import io.github.tildessh.ui.LocalSnackbar
import io.github.tildessh.ui.PasswordField
import io.github.tildessh.ui.TitleBar
import io.github.tildessh.ui.containerViewModel
import io.github.tildessh.ui.offerReset
import io.github.tildessh.ui.theme.Heights
import io.github.tildessh.ui.theme.Spacing
import kotlinx.coroutines.launch

private val NoSuggestions = KeyboardOptions(
    keyboardType = KeyboardType.Uri,
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    imeAction = ImeAction.Next,
)

/** Where a row's text starts, to line the dividers up with it: 16dp inset + 24dp icon + the field's 16dp padding. */
private val TextStart = 56.dp

private val PortMinWidth = 96.dp

private val FieldTextPadding = 32.dp

private val MaxPortDigits = PORT_RANGE.last.toString().length

@Composable
fun HostEditorScreen(hostId: String?, onDone: () -> Unit, onManageKeys: () -> Unit) {
    // The host is read once, when the view model is created. Before the list has loaded, an existing host would
    // open as a new one and be saved as a copy.
    val hostsLoaded by LocalContext.current.appContainer.hosts.loaded.collectAsStateWithLifecycle()
    if (!hostsLoaded) return
    val vm = containerViewModel { c, savedState -> HostEditorViewModel(c.hosts, c.keys, c.vault, hostId, savedState) }
    val form by vm.form.collectAsStateWithLifecycle()
    val keys by vm.keys.collectAsStateWithLifecycle()
    val keysError by vm.keysError.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val showErrors = form.showErrors
    val colors = borderlessColors()
    // For the fields where the next one isn't the next focusable.
    val portFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    var passwordFocused by remember { mutableStateOf(false) }
    val hostFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val portWidth = portFieldWidth()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val secretReset = LocalContext.current.appContainer.secretReset
    val sealFailed = stringResource(R.string.message_seal_failed)
    val storageLost = stringResource(R.string.message_seal_storage_lost)
    val resetLabel = stringResource(R.string.action_reset)
    val onSealFailed = { failure: VaultFailure ->
        scope.launch {
            if (failure == VaultFailure.KeyLost) {
                snackbar.offerReset(storageLost, resetLabel, secretReset)
            } else {
                snackbar.showSnackbar(sealFailed)
            }
        }
        Unit
    }

    val hostnameError = form.hostnameError?.takeIf { showErrors }?.let {
        stringResource(if (it == FieldError.Required) R.string.error_required else R.string.error_hostname)
    }
    val portError = stringResource(R.string.error_port).takeIf { showErrors && form.portError }
    val usernameError = stringResource(R.string.error_required).takeIf { showErrors && form.usernameError }

    fun save() {
        vm.save(onDone, onSealFailed)
        // Focus scrolls to the first mistake, which can be out of sight.
        when {
            form.hostnameError != null -> hostFocus.requestFocus()
            form.portError -> portFocus.requestFocus()
            form.usernameError -> usernameFocus.requestFocus()
        }
    }

    HideOverlaysWhileFocused(passwordFocused)

    Scaffold(
        topBar = {
            TitleBar(stringResource(if (vm.isNew) R.string.editor_new_title else R.string.editor_edit_title), onDone) {
                TextButton(onClick = ::save) { Text(stringResource(R.string.action_save)) }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                // Inside the scroll, so content runs on behind the navigation bar.
                .padding(padding)
                .padding(start = Spacing.ScreenMargin, end = Spacing.ScreenMargin, bottom = Spacing.ScreenMargin),
        ) {
            CardSection(stringResource(R.string.editor_section_server)) {
                FieldRow(AppIcons.Server, isError = hostnameError != null || portError != null) {
                    FormTextField(
                        value = form.hostname,
                        onValueChange = { v -> vm.edit { it.copy(hostname = v) } },
                        label = stringResource(R.string.field_host),
                        error = hostnameError,
                        keyboardOptions = NoSuggestions,
                        keyboardActions = KeyboardActions(onNext = { portFocus.requestFocus() }),
                        colors = colors,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(hostFocus),
                    )
                    FormTextField(
                        value = form.port,
                        onValueChange = { v -> vm.edit { it.copy(port = v.filter(Char::isDigit).take(MaxPortDigits)) } },
                        label = stringResource(R.string.field_port),
                        error = portError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        colors = colors,
                        modifier = Modifier
                            .width(portWidth)
                            .focusRequester(portFocus),
                    )
                }
                RowDivider()
                FieldRow(AppIcons.Label) {
                    FormTextField(
                        value = form.name,
                        onValueChange = { v -> vm.edit { it.copy(name = v) } },
                        label = stringResource(R.string.field_name),
                        placeholder = stringResource(R.string.field_name_hint),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        colors = colors,
                        modifier = Modifier.weight(1f),
                    )
                }
                RowDivider()
                FieldRow(AppIcons.Folder) {
                    GroupField(form.group, groups, colors, Modifier.weight(1f)) { v -> vm.edit { it.copy(group = v) } }
                }
            }

            CardSection(stringResource(R.string.editor_section_login)) {
                FieldRow(Icons.Filled.Person, isError = usernameError != null) {
                    FormTextField(
                        value = form.username,
                        onValueChange = { v -> vm.edit { it.copy(username = v) } },
                        label = stringResource(R.string.field_username),
                        error = usernameError,
                        keyboardOptions = NoSuggestions,
                        keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
                        colors = colors,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(usernameFocus),
                    )
                }
                RowDivider()
                FieldRow(AppIcons.Key) {
                    if (keys.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = Heights.Row)
                                .padding(horizontal = 16.dp),
                        ) {
                            Text(
                                stringResource(if (keysError == null) R.string.editor_no_keys else R.string.editor_keys_unreadable),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        KeyPicker(
                            keyLabels(keys),
                            form.keyId,
                            colors,
                            unreadable = keysError != null && form.keyId != null && keys.none { it.id == form.keyId },
                            Modifier.weight(1f),
                        ) { id -> vm.edit { it.copy(keyId = id) } }
                    }
                }
                LinkRow(stringResource(R.string.editor_manage_keys), onManageKeys)
                RowDivider()
                FieldRow(AppIcons.Password) {
                    PasswordField(
                        state = vm.password,
                        label = stringResource(R.string.field_password_optional),
                        placeholder = stringResource(R.string.field_password_saved)
                            .takeIf { vm.hasSavedPassword && !form.removeSavedPassword },
                        supportingText = stringResource(R.string.field_password_help),
                        filledColors = colors,
                        modifier = Modifier
                            .weight(1f)
                            .padding(bottom = 12.dp)
                            .onFocusChanged { passwordFocused = it.isFocused }
                            .focusRequester(passwordFocus),
                    )
                }
                if (vm.hasSavedPassword) {
                    RowDivider()
                    RemovePasswordRow(form.removeSavedPassword) { v -> vm.edit { it.copy(removeSavedPassword = v) } }
                }
            }
        }
    }
}

@Composable
private fun FormTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardOptions: KeyboardOptions,
    colors: TextFieldColors,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    error: String? = null,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        isError = error != null,
        // Read out as it appears, since focus is elsewhere after pressing Save.
        supportingText = error?.let { { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        colors = colors,
        modifier = modifier,
    )
}

@Composable
private fun FieldRow(icon: ImageVector, isError: Boolean = false, field: @Composable RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(start = 16.dp)) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            // Centers the icon on the field's 56dp single-line height.
            modifier = Modifier.padding(top = 16.dp),
        )
        field()
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(Modifier.padding(start = TextStart))
}

@Composable
private fun LinkRow(text: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Heights.CompactRow)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = TextStart, end = 16.dp),
    ) {
        Text(text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

/** One row that toggles, so TalkBack keeps focus and reads out the new text. Nothing changes until Save. */
@Composable
private fun RemovePasswordRow(pending: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Heights.CompactRow)
            .clickable(role = Role.Button) { onChange(!pending) }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(start = TextStart, end = 16.dp),
    ) {
        if (pending) {
            Text(
                stringResource(R.string.editor_password_removed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
            )
            Text(
                stringResource(R.string.action_undo),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 16.dp),
            )
        } else {
            Text(
                stringResource(R.string.editor_remove_password),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** Fits five digits or the range error. A fixed width would clip the port at large font scales. */
@Composable
private fun portFieldWidth(): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val digitStyle = MaterialTheme.typography.bodyLarge
    val errorStyle = MaterialTheme.typography.bodySmall
    val errorText = stringResource(R.string.error_port)
    return remember(measurer, density, digitStyle, errorStyle, errorText) {
        val px = maxOf(measurer.measure("00000", digitStyle).size.width, measurer.measure(errorText, errorStyle).size.width)
        with(density) { px.toDp() } + FieldTextPadding
    }.coerceAtLeast(PortMinWidth)
}

@Composable
private fun borderlessColors(): TextFieldColors = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    errorContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    errorIndicatorColor = Color.Transparent,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupField(
    value: String,
    groups: List<String>,
    colors: TextFieldColors,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val matches = groups.filter { it.contains(value, ignoreCase = true) && it != value }
    ExposedDropdownMenuBox(expanded = expanded && matches.isNotEmpty(), onExpandedChange = { expanded = it }, modifier = modifier) {
        TextField(
            value = value,
            onValueChange = {
                onChange(it)
                expanded = true
            },
            label = { Text(stringResource(R.string.field_group)) },
            placeholder = { Text(stringResource(R.string.field_group_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            trailingIcon = { if (groups.isNotEmpty()) ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            colors = colors,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded && matches.isNotEmpty() && !LocalAppLocked.current,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            AccessibilitySensitiveWindow()
            matches.forEach { g ->
                DropdownMenuItem(text = { Text(g) }, onClick = {
                    onChange(g)
                    expanded = false
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyPicker(
    keys: List<Pair<String, String>>,
    selected: String?,
    colors: TextFieldColors,
    unreadable: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf<Pair<String?, String>>(null to stringResource(R.string.editor_key_none)) + keys
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        TextField(
            // A missing key shows as None, which is also saved unless the list couldn't be read.
            value = options.firstOrNull { it.first == selected }?.second ?: options.first().second,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.field_key)) },
            supportingText = if (unreadable) ({ Text(stringResource(R.string.editor_key_unreadable)) }) else null,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            colors = colors,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded && !LocalAppLocked.current,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            AccessibilitySensitiveWindow()
            options.forEach { (id, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    onSelect(id)
                    expanded = false
                })
            }
        }
    }
}
