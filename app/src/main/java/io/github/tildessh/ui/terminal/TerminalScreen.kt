package io.github.tildessh.ui.terminal

import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.flowWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.appContainer
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.session.SessionInfo
import io.github.tildessh.session.SessionStatus
import io.github.tildessh.ui.Connector
import io.github.tildessh.ui.LocalSnackbar
import io.github.tildessh.ui.StatusDot
import io.github.tildessh.ui.containerViewModel
import io.github.tildessh.ui.errorText
import io.github.tildessh.ui.offerReset
import io.github.tildessh.ui.theme.Heights
import io.github.tildessh.ui.theme.Spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun TerminalScreen(
    fontSizeSp: Int,
    connector: Connector,
    onBack: () -> Unit,
    onNewSession: () -> Unit,
    onManageSnippets: () -> Unit,
) {
    val vm = containerViewModel { c, savedState ->
        TerminalViewModel(c.sessions, c.appLock.state, c.hosts, c.vault, c.snippets, c.settings, savedState)
    }
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val current by vm.current.collectAsStateWithLifecycle()
    val session = current
    if (session == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val ctrl by vm.ctrl.collectAsStateWithLifecycle()
    val alt by vm.alt.collectAsStateWithLifecycle()
    val locked by vm.locked.collectAsStateWithLifecycle()
    val pendingPaste by vm.pendingPaste.collectAsStateWithLifecycle()
    var showSnippets by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val resources = LocalResources.current
    val input = remember { TerminalInputView(context) }
    input.onText = vm::typed
    input.onKey = vm::key
    input.onPaste = vm::paste
    // The input view may already be detached here, so hide the keyboard through the window.
    val rootView = LocalView.current
    DisposableEffect(Unit) {
        onDispose {
            context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(rootView.windowToken, 0)
        }
    }

    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val secretReset = context.appContainer.secretReset
    val resetLabel = stringResource(R.string.action_reset)
    val unavailable = stringResource(R.string.terminal_password_unavailable)
    val unreadable = stringResource(R.string.terminal_password_unreadable)
    val storageLost = stringResource(R.string.message_password_storage_lost)

    val haptics = LocalHapticFeedback.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(session.id, locked, lifecycle) {
        if (locked) return@LaunchedEffect
        vm.bells.flowWithLifecycle(lifecycle, Lifecycle.State.RESUMED).collect { id ->
            if (id == session.id) haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        }
    }

    val connected = session.status == SessionStatus.CONNECTED
    val imeVisible = WindowInsets.isImeVisible
    // Cleared when the user hides the keyboard, so nothing shows it again. Reset on connect or session switch.
    var wantKeyboard by rememberSaveable(session.id, connected) { mutableStateOf(true) }
    val passwordRequest by connector.passwordRequest.collectAsStateWithLifecycle()
    // Not RESUMED while another screen slides in over this one.
    val resumed = lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val covered = showSnippets || pendingPaste != null || passwordRequest != null || !resumed
    // Back also hides it. A dialog or another app that does takes the window's focus as well.
    var keyboardWasUp by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        val wasUp = keyboardWasUp
        keyboardWasUp = imeVisible
        if (covered || locked || !rootView.hasWindowFocus()) return@LaunchedEffect
        // A dialog's own keyboard closes just after the dialog. The effect below then has time to show this one.
        if (wasUp && !imeVisible) delay(KEYBOARD_HIDDEN_MS)
        if (wasUp || imeVisible) wantKeyboard = imeVisible
    }
    input.keyboardWanted = wantKeyboard && session.isActive && resumed
    val showKeyboard = {
        wantKeyboard = true
        input.showKeyboard()
    }
    // The screen stays composed under the lock, so the input view must give up focus or a hardware keyboard would
    // keep typing into the session. An ended session gives it up too, or Android would bring the keyboard back.
    val focusManager = LocalFocusManager.current
    LaunchedEffect(session.id, session.isActive, connected, covered, locked, resumed) {
        input.acceptsInput = !locked && session.isActive && resumed
        if (!input.acceptsInput || covered) return@LaunchedEffect
        if (connected) delay(KEYBOARD_DELAY_MS) // let the screen settle so the IME attaches to this view
        focusManager.clearFocus(force = true) // drop focus a closed sheet may have left in Compose
        // Focus even with the keyboard hidden or while connecting, for a hardware keyboard.
        if (connected && wantKeyboard) input.showKeyboard() else input.requestFocus()
    }
    LaunchedEffect(session.id) { input.dropComposingText() }

    Scaffold(containerColor = MaterialTheme.colorScheme.surface) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                .imePadding(),
        ) {
            // Above the bars, so a selection handle on the last row isn't cut off.
            Box(Modifier.weight(1f).zIndex(1f)) {
                key(session.id) {
                    TerminalView(
                        screens = remember { vm.screen(session.id) },
                        createState = { initial, padding -> vm.viewState(session.id, initial, padding) },
                        session = session,
                        inputs = vm.inputs,
                        locked = locked,
                        fontSizeSp = fontSizeSp,
                        onFontSize = vm::setFontSize,
                        onResize = { vm.resize(session.id, it.cols, it.rows) },
                        onArrows = vm::scroll,
                        onPaste = vm::paste,
                        onTap = { if (session.isActive) showKeyboard() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // Not in the Scaffold slot, so it shows above the bars and the keyboard.
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            if (!session.isActive) ReconnectBanner(session, onReconnect = { connector.reconnect(session.id) })
            SessionBar(
                sessions = sessions,
                current = session,
                keyboardVisible = imeVisible,
                keyboardAvailable = session.isActive,
                onBack = onBack,
                onSelect = vm::select,
                onClose = vm::close,
                onReconnect = connector::reconnect,
                onNew = onNewSession,
                onNewToHost = { connector.newSession(it.host) },
                onToggleKeyboard = {
                    if (imeVisible) {
                        wantKeyboard = false
                        input.hideKeyboard()
                    } else if (session.isActive) {
                        showKeyboard()
                    }
                },
                keyExchange = vm::keyExchange,
            )
            if (session.isActive) {
                AccessoryBar(
                    ctrl = ctrl,
                    alt = alt,
                    connected = connected,
                    hostLabel = session.host.label,
                    onKey = vm::key,
                    onCtrl = vm::toggleCtrl,
                    onAlt = vm::toggleAlt,
                    onSnippets = { showSnippets = true },
                    onPassword = {
                        val message = vm.pasteSavedPassword(onFailed = { failure ->
                            scope.launch {
                                when (failure) {
                                    VaultFailure.TryAgain -> snackbar.showSnackbar(unavailable)
                                    VaultFailure.Unreadable -> snackbar.showSnackbar(unreadable)
                                    VaultFailure.KeyLost -> snackbar.offerReset(storageLost, resetLabel, secretReset)
                                }
                            }
                        })
                        if (message != null) scope.launch { snackbar.showSnackbar(resources.getString(message)) }
                    },
                )
            }
            // Runs the lowest bar's color on behind the navigation bar. imePadding covers that inset while the
            // keyboard is open.
            val lowestBar = with(MaterialTheme.colorScheme) { if (session.isActive) surfaceContainerHigh else surfaceContainer }
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(lowestBar)
                    .navigationBarsPadding(),
            ) {
                // 1 dp so it can take focus.
                AndroidView(factory = { input }, modifier = Modifier.size(1.dp))
            }
        }
    }

    pendingPaste?.let { PasteDialog(it.text, onPaste = vm::confirmPaste, onDismiss = vm::cancelPaste) }

    // Sheets are separate windows the lock cover doesn't hide from accessibility services.
    if (showSnippets && !locked) {
        val snippets by vm.snippets.collectAsStateWithLifecycle()
        val snippetsError by vm.snippetsError.collectAsStateWithLifecycle()
        SnippetSheet(
            snippets = snippets,
            loadError = snippetsError,
            onDismiss = { showSnippets = false },
            onRun = {
                showSnippets = false
                vm.runSnippet(it)
            },
            onType = {
                showSnippets = false
                vm.typeSnippet(it)
            },
            onManage = {
                showSnippets = false
                onManageSnippets()
            },
        )
    }
}

@Composable
private fun ReconnectBanner(session: SessionInfo, onReconnect: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Heights.CompactRow)
                .padding(horizontal = Spacing.ScreenMargin),
        ) {
            StatusDot(session.status)
            Text(
                session.error?.let { errorText(it) } ?: stringResource(R.string.terminal_session_ended),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
            FilledTonalButton(onClick = onReconnect) { Text(stringResource(R.string.terminal_reconnect)) }
        }
    }
}

private const val KEYBOARD_DELAY_MS = 150L
private const val KEYBOARD_HIDDEN_MS = 500L
