package io.github.tildessh.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.github.tildessh.R
import io.github.tildessh.appContainer
import io.github.tildessh.data.Settings
import io.github.tildessh.security.LockState
import io.github.tildessh.ui.home.HomeScreen
import io.github.tildessh.ui.host.HostEditorScreen
import io.github.tildessh.ui.keys.KeysScreen
import io.github.tildessh.ui.knownhosts.KnownHostsScreen
import io.github.tildessh.ui.licenses.LicensesScreen
import io.github.tildessh.ui.lock.LockScreen
import io.github.tildessh.ui.prompts.PasswordDialog
import io.github.tildessh.ui.prompts.PromptHost
import io.github.tildessh.ui.settings.SettingsScreen
import io.github.tildessh.ui.snippets.SnippetsScreen
import io.github.tildessh.ui.terminal.TerminalScreen
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable object HomeRoute

@Serializable data class HostEditorRoute(val hostId: String? = null)

@Serializable object TerminalRoute

@Serializable object SettingsRoute

@Serializable object KeysRoute

@Serializable object SnippetsRoute

@Serializable object KnownHostsRoute

@Serializable data class LicensesRoute(val expandApp: Boolean = false)

private val SHARED_AXIS_SLIDE = 30.dp

private val LockCoverProperties = DialogProperties(
    dismissOnBackPress = false,
    dismissOnClickOutside = false,
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = false,
)

@Composable
fun TildeRoot(activity: MainActivity, settings: Settings) {
    val container = LocalContext.current.appContainer
    val lockState by container.appLock.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    if (lockState == LockState.UNKNOWN) return
    val locked = lockState == LockState.LOCKED

    CompositionLocalProvider(LocalSnackbar provides snackbar, LocalAppLocked provides locked) {
        // Kept composed so navigation and form state survive, but not drawn, since the cover can appear a moment later.
        Box(Modifier.fillMaxSize().then(if (locked) Modifier.clearAndSetSemantics {}.drawWithContent {} else Modifier)) {
            App(activity, settings, snackbar, locked)
        }
        // Dialogs and menus are windows above the activity's, so the cover is one too. It can't cover a dialog
        // opened later; TildeDialog hides those while locked.
        if (locked) {
            Dialog(onDismissRequest = {}, properties = LockCoverProperties) {
                LockScreen(container.appLock)
            }
        }
    }
}

@Composable
private fun App(activity: MainActivity, settings: Settings, snackbar: SnackbarHostState, locked: Boolean) {
    val container = LocalContext.current.appContainer
    val resources = LocalResources.current
    val nav = rememberNavController()
    val connector = containerViewModel { Connector(it.sessions, it.hosts, it.keys, it.vault) }

    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(connector) {
        connector.events.collect { event ->
            when (event) {
                ConnectorEvent.ShowTerminal -> {
                    val granted = ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                    if (!granted) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    nav.showTerminal()
                }
                is ConnectorEvent.Message -> launch {
                    val text = event.text(resources)
                    if (event.offerReset) {
                        snackbar.offerReset(text, resources.getString(R.string.action_reset), container.secretReset)
                    } else {
                        snackbar.showSnackbar(text)
                    }
                }
            }
        }
    }
    LaunchedEffect(container) {
        container.writeFailures.collect {
            launch { snackbar.showSnackbar(resources.getString(R.string.message_save_failed)) }
        }
    }

    val showTerminal by activity.showTerminalRequest.collectAsStateWithLifecycle()
    LaunchedEffect(showTerminal, locked) {
        if (showTerminal && !locked) {
            activity.showTerminalRequest.value = false
            if (container.sessions.infos.value.isNotEmpty()) nav.showTerminal()
        }
    }

    // Material's shared axis X. BackPreview draws the back swipe, so the predictive transitions are None.
    val motion = MaterialTheme.motionScheme
    val slide = with(LocalDensity.current) { SHARED_AXIS_SLIDE.roundToPx() }
    val swipe = remember(nav) { BackSwipe(nav) }
    NavHost(
        nav,
        startDestination = HomeRoute,
        enterTransition = { slideInHorizontally(motion.defaultSpatialSpec()) { slide } + fadeIn(motion.defaultEffectsSpec()) },
        exitTransition = { slideOutHorizontally(motion.defaultSpatialSpec()) { -slide } + fadeOut(motion.fastEffectsSpec()) },
        popEnterTransition = { slideInHorizontally(motion.defaultSpatialSpec()) { -slide } + fadeIn(motion.defaultEffectsSpec()) },
        popExitTransition = { slideOutHorizontally(motion.defaultSpatialSpec()) { slide } + fadeOut(motion.fastEffectsSpec()) },
        predictivePopEnterTransition = { EnterTransition.None },
        predictivePopExitTransition = { edge ->
            swipe.edge = edge
            ExitTransition.None
        },
    ) {
        screen<HomeRoute>(swipe) {
            HomeScreen(
                connector = connector,
                onNewHost = { nav.navigate(HostEditorRoute()) },
                onEditHost = { nav.navigate(HostEditorRoute(it)) },
                onSettings = { nav.navigate(SettingsRoute) },
            )
        }
        screen<HostEditorRoute>(swipe) { entry ->
            HostEditorScreen(
                hostId = entry.toRoute<HostEditorRoute>().hostId,
                onDone = { nav.back(entry) },
                onManageKeys = { nav.navigate(KeysRoute) },
            )
        }
        screen<TerminalRoute>(swipe) {
            TerminalScreen(
                fontSizeSp = settings.fontSizeSp,
                connector = connector,
                // By route, since the terminal also closes itself, possibly while the screen above it is still current.
                onBack = { nav.popBackStack(TerminalRoute, inclusive = true) },
                onNewSession = { nav.popBackStack(HomeRoute, inclusive = false) },
                onManageSnippets = { nav.navigate(SnippetsRoute) },
            )
        }
        screen<SettingsRoute>(swipe) { entry ->
            SettingsScreen(
                onBack = { nav.back(entry) },
                onKeys = { nav.navigate(KeysRoute) },
                onSnippets = { nav.navigate(SnippetsRoute) },
                onKnownHosts = { nav.navigate(KnownHostsRoute) },
                onLicenses = { expandApp -> nav.navigate(LicensesRoute(expandApp)) },
            )
        }
        screen<KeysRoute>(swipe) { entry -> KeysScreen(onBack = { nav.back(entry) }) }
        screen<SnippetsRoute>(swipe) { entry -> SnippetsScreen(onBack = { nav.back(entry) }) }
        screen<KnownHostsRoute>(swipe) { entry -> KnownHostsScreen(onBack = { nav.back(entry) }) }
        screen<LicensesRoute>(swipe) { entry ->
            LicensesScreen(expandApp = entry.toRoute<LicensesRoute>().expandApp, onBack = { nav.back(entry) })
        }
    }

    PromptHost()
    SecretResetHost(container.secretReset)
    val lockTurnedOff by container.appLock.turnedOff.collectAsStateWithLifecycle()
    if (lockTurnedOff) {
        NoticeDialog(stringResource(R.string.lock_turned_off_title), container.appLock::acknowledgeTurnedOff) {
            Text(stringResource(R.string.lock_turned_off_body))
        }
    }
    val passwordRequest by connector.passwordRequest.collectAsStateWithLifecycle()
    passwordRequest?.let { request ->
        val host = request.host
        // Keyed so what was typed for one host never stays in the field for the next.
        key(host.id) {
            PasswordDialog(
                host = host,
                reasons = request.reasons.map { it.text(resources) },
                onReset = if (request.reasons.any { it.offerReset }) {
                    {
                        connector.dismissPasswordRequest()
                        container.secretReset.ask()
                    }
                } else {
                    null
                },
                onDismiss = connector::dismissPasswordRequest,
                onConnect = { password, remember -> connector.connectWithPassword(host, password, remember) },
            )
        }
    }
}

private fun ConnectorEvent.Message.text(resources: Resources): String =
    if (arg != null) resources.getString(text, arg) else resources.getString(text)

private inline fun <reified T : Any> NavGraphBuilder.screen(
    swipe: BackSwipe,
    noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable<T> { entry -> BackPreview(entry, swipe) { content(entry) } }
}

/** A closing screen can be tapped until its animation ends. A second pop would take the one below too. */
private fun NavHostController.back(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id) popBackStack()
}

private fun NavHostController.showTerminal() {
    if (!popBackStack(TerminalRoute, inclusive = false)) navigate(TerminalRoute) { launchSingleTop = true }
}
