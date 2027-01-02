package io.github.tildessh.ui.keys

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.appContainer
import io.github.tildessh.core.ssh.NewKeyType
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.ui.AddButton
import io.github.tildessh.ui.CancelButton
import io.github.tildessh.ui.CardList
import io.github.tildessh.ui.ConfirmButton
import io.github.tildessh.ui.ConfirmDialog
import io.github.tildessh.ui.DialogBody
import io.github.tildessh.ui.EmptyState
import io.github.tildessh.ui.HideOverlays
import io.github.tildessh.ui.ListCard
import io.github.tildessh.ui.ListError
import io.github.tildessh.ui.LocalSnackbar
import io.github.tildessh.ui.MenuAction
import io.github.tildessh.ui.NoPersonalizedLearning
import io.github.tildessh.ui.OptionRow
import io.github.tildessh.ui.PasswordField
import io.github.tildessh.ui.SensitiveWindow
import io.github.tildessh.ui.TildeDialog
import io.github.tildessh.ui.TildeMenu
import io.github.tildessh.ui.TitleBar
import io.github.tildessh.ui.containerViewModel
import io.github.tildessh.ui.loadErrorText
import io.github.tildessh.ui.offerReset
import io.github.tildessh.ui.secretSemantics
import io.github.tildessh.ui.takeChars

@Composable
fun KeysScreen(onBack: () -> Unit) {
    val vm = containerViewModel { KeysViewModel(it) }
    val keys by vm.keys.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val importError by vm.importError.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val loadError by context.appContainer.keys.loadError.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current

    var menu by remember { mutableStateOf(false) }
    var generating by rememberSaveable { mutableStateOf(false) }
    // Not saved across recreation, since the pasted key isn't either.
    var pasting by remember { mutableStateOf(false) }
    var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    val messages = mapOf(
        KeysEvent.Saved to stringResource(R.string.keys_saved),
        KeysEvent.Copied to stringResource(R.string.keys_copied),
        KeysEvent.WrongPassphrase to stringResource(R.string.keys_wrong_passphrase),
        KeysEvent.Unsupported to stringResource(R.string.keys_unsupported),
        KeysEvent.CostlyPassphrase to stringResource(R.string.keys_costly_passphrase),
        KeysEvent.Failed to stringResource(R.string.keys_failed),
        KeysEvent.DeleteFailed to stringResource(R.string.keys_delete_failed),
        KeysEvent.StorageLost to stringResource(R.string.keys_storage_lost),
    )
    val importedDefault = stringResource(R.string.keys_imported_default)
    val pastedDefault = stringResource(R.string.keys_pasted_default)
    val shareTitle = stringResource(R.string.keys_share)
    val resetLabel = stringResource(R.string.action_reset)
    val secretReset = context.appContainer.secretReset
    LaunchedEffect(vm) {
        vm.events.collect {
            val message = messages.getValue(it)
            if (it == KeysEvent.StorageLost) snackbar.offerReset(message, resetLabel, secretReset) else snackbar.showSnackbar(message)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.importFile(context.contentResolver, uri, importedDefault)
    }

    Scaffold(
        topBar = { TitleBar(stringResource(R.string.keys_title), onBack) },
        floatingActionButton = {
            Box {
                AddButton(stringResource(R.string.keys_add)) { menu = true }
                TildeMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    // One at a time: generating an RSA key can take a while.
                    DropdownMenuItem(enabled = !busy, text = { Text(stringResource(R.string.keys_generate)) }, onClick = {
                        menu = false
                        generating = true
                    })
                    DropdownMenuItem(enabled = !busy, text = { Text(stringResource(R.string.keys_import_file)) }, onClick = {
                        menu = false
                        picker.launch(arrayOf("*/*"))
                    })
                    DropdownMenuItem(enabled = !busy, text = { Text(stringResource(R.string.keys_paste)) }, onClick = {
                        menu = false
                        pasting = true
                    })
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box {
            CardList(padding, hasFab = true) {
                loadError?.let { item { ListError(loadErrorText(it)) } }
                if (keys.isEmpty() && loadError == null) {
                    item { EmptyState(stringResource(R.string.keys_empty_title), stringResource(R.string.keys_empty_body)) }
                }
                items(keys, key = { it.id }) { key ->
                    KeyCard(
                        key = key,
                        onCopy = { vm.copyPublicKey(key) },
                        onShare = {
                            context.startActivity(
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, key.publicKey),
                                    shareTitle,
                                ),
                            )
                        },
                        onRename = { renamingId = key.id },
                        onDelete = { deletingId = key.id },
                    )
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = padding.calculateTopPadding()))
        }
    }

    if (generating) {
        GenerateDialog(onDismiss = { generating = false }) { type, name ->
            generating = false
            vm.generate(type, name)
        }
    }
    keys.firstOrNull { it.id == renamingId }?.let { key ->
        NameDialog(
            title = stringResource(R.string.keys_rename_title),
            initial = key.name,
            confirmLabel = stringResource(R.string.action_rename),
            onDismiss = { renamingId = null },
            onConfirm = { name ->
                renamingId = null
                vm.rename(key, name)
            },
        ) {
            Text(stringResource(R.string.keys_rename_note))
        }
    }
    if (pasting) {
        PasteDialog(onDismiss = { pasting = false }) { chars ->
            pasting = false
            vm.importPasted(chars, pastedDefault)
        }
    }
    pending?.let { p ->
        ImportDialog(
            p,
            busy = busy,
            error = importError?.let { messages.getValue(it) },
            passphraseError = importError == KeysEvent.WrongPassphrase,
            onPassphraseEdit = vm::clearImportError,
            onDismiss = vm::cancelImport,
        ) { name, passphrase -> vm.finishImport(name, passphrase) }
    }
    keys.firstOrNull { it.id == deletingId }?.let { key ->
        ConfirmDialog(
            title = stringResource(R.string.keys_delete_title, key.name),
            text = stringResource(R.string.keys_delete_body),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = {
                vm.delete(key)
                deletingId = null
            },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun KeyCard(key: SshKey, onCopy: () -> Unit, onShare: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    ListCard(
        headline = key.name,
        onClick = onCopy,
        actions = listOf(
            MenuAction(stringResource(R.string.keys_copy), onCopy),
            MenuAction(stringResource(R.string.keys_share), onShare),
            MenuAction(stringResource(R.string.action_rename), onRename),
            MenuAction(stringResource(R.string.action_delete), onDelete),
        ),
        supporting = { Text(key.type) },
        details = {
            if (key.sealedPrivateKey == null) {
                Text(
                    stringResource(R.string.keys_private_missing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(key.fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            Text(
                key.publicKey,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.keys_tap_to_copy),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        },
    )
}

@Composable
private fun GenerateDialog(onDismiss: () -> Unit, onConfirm: (NewKeyType, String) -> Unit) {
    var type by rememberSaveable { mutableStateOf(NewKeyType.ECDSA_P384) }
    NameDialog(
        title = stringResource(R.string.keys_generate),
        initial = stringResource(R.string.keys_generated_default),
        confirmLabel = stringResource(R.string.action_create),
        onDismiss = onDismiss,
        onConfirm = { name -> onConfirm(type, name) },
    ) {
        Column(Modifier.selectableGroup()) {
            NewKeyType.entries.forEach { option ->
                OptionRow(
                    stringResource(option.label),
                    Modifier.selectable(selected = option == type, role = Role.RadioButton) { type = option },
                ) { RadioButton(selected = option == type, onClick = null) }
            }
        }
    }
}

private val NewKeyType.label: Int
    @StringRes get() = when (this) {
        NewKeyType.ECDSA_P384 -> R.string.keys_type_ecdsa
        NewKeyType.ED25519 -> R.string.keys_type_ed25519
        NewKeyType.RSA_4096 -> R.string.keys_type_rsa
    }

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    TildeDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            DialogBody {
                NameField(name) { name = it }
                content()
            }
        },
        confirmButton = { ConfirmButton(confirmLabel, onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank()) },
        dismissButton = { CancelButton(onDismiss) },
    )
}

/** Keeps line breaks, so the pasted key keeps its shape. */
private val MaskKey = OutputTransformation {
    var start = 0
    while (start < length) {
        var end = start
        while (end < length && charAt(end) != '\n') end++
        if (end > start) replace(start, end, MASK_CHAR.repeat(end - start))
        start = end + 1
    }
}

private const val MASK_CHAR = "•"

/** Handled like a password: masked, no copy or cut, not learned by the keyboard, hidden from screen sharing. */
@Composable
private fun PasteDialog(onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    val key = remember { TextFieldState() }
    TildeDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.keys_paste)) },
        text = {
            SensitiveWindow()
            NoPersonalizedLearning {
                OutlinedTextField(
                    state = key,
                    placeholder = { Text(stringResource(R.string.keys_paste_hint)) },
                    outputTransformation = MaskKey,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    lineLimits = TextFieldLineLimits.MultiLine(),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp)
                        // As in PasswordField, including masked semantics and no accessibility copy/cut.
                        .secretSemantics(key, preserveLineBreaks = true)
                        .filterTextContextMenuComponents { it.key != TextContextMenuKeys.CopyKey && it.key != TextContextMenuKeys.CutKey },
                )
            }
        },
        confirmButton = {
            HideOverlays()
            ConfirmButton(
                stringResource(R.string.action_next),
                onClick = { onConfirm(key.takeChars()) },
                enabled = key.text.isNotBlank(),
            )
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}

@Composable
private fun ImportDialog(
    pending: PendingImport,
    busy: Boolean,
    error: String?,
    passphraseError: Boolean,
    onPassphraseEdit: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String, CharArray?) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(pending.suggestedName) }
    val passphrase = remember { TextFieldState() }
    val onEdit by rememberUpdatedState(onPassphraseEdit)
    // The field is emptied on Import, so text in it is a new try and the old error no longer applies.
    LaunchedEffect(passphrase) {
        snapshotFlow { passphrase.text.isNotEmpty() }.collect { if (it) onEdit() }
    }
    TildeDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.keys_import_title)) },
        text = {
            DialogBody {
                NameField(name) { name = it }
                if (pending.needsPassphrase) {
                    PasswordField(
                        passphrase,
                        stringResource(R.string.keys_passphrase),
                        supportingText = error.takeIf { passphraseError },
                        isError = passphraseError,
                    )
                    Text(stringResource(R.string.keys_passphrase_note))
                }
                if (error != null && !passphraseError) {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            HideOverlays()
            ConfirmButton(
                stringResource(R.string.action_import),
                onClick = { onConfirm(name.trim(), passphrase.takeChars().takeIf { it.isNotEmpty() }) },
                enabled = !busy && name.isNotBlank() && (!pending.needsPassphrase || passphrase.text.isNotEmpty()),
            )
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}

@Composable
private fun NameField(name: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = name,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.keys_name)) },
        singleLine = true,
    )
}
