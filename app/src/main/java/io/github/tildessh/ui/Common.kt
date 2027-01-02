package io.github.tildessh.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.copyText
import androidx.compose.ui.semantics.cutText
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.inputText
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.tildessh.AppContainer
import io.github.tildessh.R
import io.github.tildessh.appContainer
import io.github.tildessh.session.ConnectError
import io.github.tildessh.session.SessionStatus
import io.github.tildessh.ui.theme.Heights
import io.github.tildessh.ui.theme.IconSize
import kotlinx.coroutines.flow.SharingStarted

val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

val LocalAppLocked = compositionLocalOf { false }

/** Keeps flows running across a configuration change, but not while the app is in the background. */
val WhileUiSubscribed: SharingStarted = SharingStarted.WhileSubscribed(5_000)

@Composable
inline fun <reified VM : ViewModel> containerViewModel(crossinline create: (AppContainer) -> VM): VM {
    val container = LocalContext.current.appContainer
    return viewModel { create(container) }
}

@Composable
inline fun <reified VM : ViewModel> containerViewModel(crossinline create: (AppContainer, SavedStateHandle) -> VM): VM {
    val container = LocalContext.current.appContainer
    return viewModel { create(container, createSavedStateHandle()) }
}

@Composable
fun StatusDot(status: SessionStatus, modifier: Modifier = Modifier) {
    val color = when (status) {
        SessionStatus.CONNECTING -> MaterialTheme.colorScheme.tertiary
        SessionStatus.CONNECTED -> MaterialTheme.colorScheme.primary
        SessionStatus.DISCONNECTED -> MaterialTheme.colorScheme.outline
        SessionStatus.FAILED -> MaterialTheme.colorScheme.error
    }
    // A ring, since primary and tertiary are close grays with dynamic color off.
    val fill = if (status == SessionStatus.CONNECTING) {
        Modifier.border(2.dp, color, CircleShape)
    } else {
        Modifier.background(color, CircleShape)
    }
    Box(modifier.size(10.dp).then(fill))
}

@Composable
fun statusText(status: SessionStatus): String = stringResource(
    when (status) {
        SessionStatus.CONNECTING -> R.string.status_connecting
        SessionStatus.CONNECTED -> R.string.status_connected
        SessionStatus.DISCONNECTED -> R.string.status_disconnected
        SessionStatus.FAILED -> R.string.status_failed
    },
)

@Composable
fun errorText(error: ConnectError): String = when (error) {
    ConnectError.AuthFailed -> stringResource(R.string.error_auth)
    ConnectError.HostKeyRejected -> stringResource(R.string.error_host_key)
    ConnectError.WeakHostKey -> stringResource(R.string.error_weak_host_key)
    ConnectError.HostKeyTooBig -> stringResource(R.string.error_host_key_too_big)
    ConnectError.UnknownHost -> stringResource(R.string.error_unknown_host)
    ConnectError.Timeout -> stringResource(R.string.error_timeout)
    ConnectError.Refused -> stringResource(R.string.error_refused)
    ConnectError.NoNetwork -> stringResource(R.string.error_no_network)
    ConnectError.ConnectionLost -> stringResource(R.string.error_connection_lost)
    is ConnectError.Algorithms -> stringResource(R.string.error_algorithms, error.detail)
    is ConnectError.Disconnected -> stringResource(R.string.error_disconnected, error.reason)
    is ConnectError.Other -> stringResource(R.string.error_other, error.detail)
}

/**
 * For passwords and passphrases. The secure field blocks copy and cut, the keyboard is asked not to
 * learn from it, and accessibility services only get the mask. [filledColors] switches to the filled
 * field.
 */
@Composable
fun PasswordField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onSubmit: (() -> Unit)? = null,
    filledColors: TextFieldColors? = null,
) {
    val keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction)
    val onKeyboardAction = onSubmit?.let { submit -> KeyboardActionHandler { submit() } }
    // Read out as it appears, since focus is off the field by then.
    val supporting: (@Composable () -> Unit)? = supportingText?.let {
        { Text(it, if (isError) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier) }
    }
    NoPersonalizedLearning {
        if (filledColors != null) {
            SecureTextField(
                state = state,
                label = { Text(label) },
                placeholder = placeholder?.let { { Text(it) } },
                supportingText = supporting,
                isError = isError,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = onKeyboardAction,
                colors = filledColors,
                modifier = modifier.secretSemantics(state, supportingText.takeIf { isError }),
            )
        } else {
            OutlinedSecureTextField(
                state = state,
                label = { Text(label) },
                placeholder = placeholder?.let { { Text(it) } },
                supportingText = supporting,
                isError = isError,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = onKeyboardAction,
                modifier = modifier.secretSemantics(state, supportingText.takeIf { isError }),
            )
        }
    }
}

/**
 * Compose puts a password field's real text in its accessibility node and events. Services get the mask
 * instead, which keeps the length and typing feedback. The node is also withheld from services that
 * aren't assistive tools.
 */
internal fun Modifier.secretSemantics(
    state: TextFieldState,
    errorMessage: String? = null,
    preserveLineBreaks: Boolean = false,
): Modifier = semantics {
    // Outside the field's own semantics, so these replace both text forms and accessibility copy/cut actions.
    val masked = AnnotatedString(maskSecret(state.text, preserveLineBreaks))
    editableText = masked
    inputText = masked
    isSensitiveData = true
    copyText { false }
    cutText { false }
    if (errorMessage != null) error(errorMessage)
}

internal fun maskSecret(text: CharSequence, preserveLineBreaks: Boolean): String = buildString(text.length) {
    for (char in text) append(if (preserveLineBreaks && (char == '\r' || char == '\n')) char else SECRET_MASK)
}

private const val SECRET_MASK = "•"

/**
 * Moves the text into a wipeable array and clears the field. Compose has already made Strings of it
 * while it was edited, and those can't be wiped.
 */
fun TextFieldState.takeChars(): CharArray = copyChars().also { clearText() }

fun TextFieldState.copyChars(): CharArray = CharArray(text.length) { text[it] }

@Composable
fun NoPersonalizedLearning(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = { request, nextHandler ->
            val noLearning = object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
                    request.createInputConnection(outAttributes).also {
                        outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
            }
            nextHandler.startInputMethod(noLearning)
        },
        content = content,
    )
}

/**
 * Withholds the current window from accessibility services that aren't assistive tools. Dialogs, sheets
 * and menus are windows of their own, so each needs this.
 */
@Composable
fun AccessibilitySensitiveWindow() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        onDispose { view.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_AUTO) }
    }
}

/** Also hides the current window from screen sharing. */
@Composable
fun SensitiveWindow() {
    AccessibilitySensitiveWindow()
    val view = LocalView.current
    DisposableEffect(view) {
        view.setContentSensitivity(View.CONTENT_SENSITIVITY_SENSITIVE)
        onDispose { view.setContentSensitivity(View.CONTENT_SENSITIVITY_AUTO) }
    }
}

/** For risky confirmations: another app's overlay could cover the warning and leave only the button visible. */
@Composable
fun HideOverlays() {
    val view = LocalView.current
    SideEffect { (view.parent as? DialogWindowProvider)?.window?.setHideOverlayWindows(true) }
}

/** Hides overlays while a sensitive field in the activity window has focus. */
@Composable
fun HideOverlaysWhileFocused(focused: Boolean) {
    val window = LocalContext.current.findActivity()?.window
    DisposableEffect(window, focused) {
        if (focused) window?.setHideOverlayWindows(true)
        onDispose { if (focused) window?.setHideOverlayWindows(false) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Accessibility-sensitive, and hidden while the app is locked. The lock cover only sits above windows
 * that were open before it, so a later dialog would appear on top.
 */
@Composable
fun TildeDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    dismissOnClickOutside: Boolean = true,
) {
    if (LocalAppLocked.current) return
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            AccessibilitySensitiveWindow()
            confirmButton()
        },
        dismissButton = dismissButton,
        title = title,
        text = text,
        properties = DialogProperties(dismissOnClickOutside = dismissOnClickOutside),
    )
}

/**
 * Accessibility-sensitive, and closed while the app is locked, since its window is outside the locked
 * content's semantics. [keepKeyboard] leaves an open keyboard up, which a menu otherwise hides.
 */
@Composable
fun TildeMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    keepKeyboard: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded && !LocalAppLocked.current,
        onDismissRequest = onDismissRequest,
        properties = if (keepKeyboard) KeepKeyboardProperties else PopupProperties(focusable = true),
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        AccessibilitySensitiveWindow()
        content()
    }
}

/** Focusable without taking the keyboard, as in the platform's own popup menus. */
private val KeepKeyboardProperties = PopupProperties(
    flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
)

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    TildeDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { DialogBody { Text(text) } },
        confirmButton = {
            HideOverlays()
            ConfirmButton(confirmLabel, onConfirm, destructive = true)
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}

@Composable
fun NoticeDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    TildeDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { DialogBody(content) },
        confirmButton = { ConfirmButton(stringResource(R.string.action_ok), onDismiss) },
    )
}

@Composable
fun DialogBody(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
fun DialogSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

/** [modifier] makes the whole row the control. */
@Composable
fun OptionRow(label: String, modifier: Modifier, control: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Heights.CompactRow),
    ) {
        control()
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** [destructive] marks one that deletes something or lowers security. */
@Composable
fun ConfirmButton(label: String, onClick: () -> Unit, enabled: Boolean = true, destructive: Boolean = false) {
    val colors = if (destructive) {
        ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    } else {
        ButtonDefaults.textButtonColors()
    }
    TextButton(onClick = onClick, enabled = enabled, colors = colors) { Text(label) }
}

@Composable
fun CancelButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.action_cancel)) }
}

class MenuAction(val label: String, val onClick: () -> Unit)

@Composable
fun ActionMenu(
    actions: List<MenuAction>,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    keepKeyboard: Boolean = false,
    header: (@Composable () -> Unit)? = null,
) {
    TildeMenu(expanded = open, onDismissRequest = { onOpenChange(false) }, keepKeyboard = keepKeyboard) {
        header?.invoke()
        actions.forEach { action ->
            DropdownMenuItem(text = { Text(action.label) }, onClick = {
                onOpenChange(false)
                action.onClick()
            })
        }
    }
}

/** The caller keeps [open], so a long-press on the card or tab can open the same menu. */
@Composable
fun MoreButton(
    description: String,
    actions: List<MenuAction>,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = IconSize.Standard,
    keepKeyboard: Boolean = false,
    menuHeader: (@Composable () -> Unit)? = null,
) {
    Box {
        TildeIconButton(Icons.Default.MoreVert, description, onClick = { onOpenChange(true) }, modifier = modifier, iconSize = iconSize)
        ActionMenu(actions, open, onOpenChange, keepKeyboard, menuHeader)
    }
}

@Composable
fun TildeIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = IconSize.Standard,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier) { Icon(icon, description, Modifier.size(iconSize)) }
}

@Composable
fun BackButton(onBack: () -> Unit) {
    TildeIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back), onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TitleBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(title = { Text(title) }, navigationIcon = { BackButton(onBack) }, actions = actions)
}

@Composable
fun AddButton(label: String, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        // This overload hides the text from screen readers, so the icon carries the label.
        icon = { Icon(Icons.Default.Add, contentDescription = label) },
        text = { Text(label) },
    )
}

/** With [onClick] the whole card is the button. [onLongClick] needs [onClick]. */
@Composable
fun TildeCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val tap = if (onClick != null) {
        // Clipped here because the ripple is drawn over the Surface, not inside its shape.
        Modifier
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel)
    } else {
        Modifier
    }
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = border,
        modifier = modifier
            .fillMaxWidth()
            .then(tap),
    ) {
        Column(content = content)
    }
}

@Composable
fun CardSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
    TildeCard(content = content)
}
