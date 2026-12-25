package io.github.tildessh

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.datastore.preferences.preferencesDataStoreFile
import io.github.tildessh.core.hostkeys.KnownHostsStore
import io.github.tildessh.core.ssh.JschSshClient
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.Settings
import io.github.tildessh.data.SettingsRepository
import io.github.tildessh.data.SnippetRepository
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.Snippet
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.data.storage.JsonStore
import io.github.tildessh.security.AppClipboard
import io.github.tildessh.security.AppLock
import io.github.tildessh.security.KeystoreVault
import io.github.tildessh.security.SecretReset
import io.github.tildessh.security.hasScreenLock
import io.github.tildessh.security.screenLockRemoved
import io.github.tildessh.session.SessionManager
import io.github.tildessh.session.SessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

class AppContainer(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val vault = KeystoreVault()
    val settings = SettingsRepository(
        SettingsRepository.openStore(app.preferencesDataStoreFile("settings"), canLock = app::hasScreenLock),
        canLock = app::hasScreenLock,
    )

    /** Null until loaded, so screens never show defaults before the real values. */
    val currentSettings: StateFlow<Settings?> = settings.settings.stateIn(scope, SharingStarted.Eagerly, null)
    val hosts = HostRepository(store("hosts.json", Host.serializer()), scope)
    val keys = KeyRepository(store("keys.json", SshKey.serializer()), scope)
    val snippets = SnippetRepository(store("snippets.json", Snippet.serializer()), scope)

    val secretReset = SecretReset(vault.keyLost, vault::replaceKey, hosts, keys, scope)

    val writeFailures: Flow<Unit> =
        merge(hosts.writeFailed, keys.writeFailed, snippets.writeFailed, settings.writeFailed)

    val knownHosts = KnownHostsStore(File(app.filesDir, "known_hosts"))
    val clipboard = AppClipboard(app)
    val sessions = SessionManager(
        JschSshClient(knownHosts),
        SessionService.keepAlive(app),
        closedNotice = { lost ->
            app.getString(if (lost) R.string.terminal_connection_lost else R.string.terminal_connection_closed)
        },
        reconnectNotice = { app.getString(R.string.terminal_reconnect_divider) },
        scope = scope,
        clock = SystemClock::elapsedRealtime,
    )
    val appLock = AppLock(
        currentSettings.filterNotNull(),
        scope,
        screenLockRemoved = app::screenLockRemoved,
        turnOff = { settings.setAppLock(false) },
    )

    private fun <T> store(name: String, serializer: KSerializer<T>) =
        JsonStore(File(app.filesDir, name), ListSerializer(serializer))
}

class TildeApplication : Application() {
    lateinit var container: AppContainer
        private set
    private lateinit var runtime: AppRuntime

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        runtime = AppRuntime(this, container).also { it.start() }
    }
}

val Context.appContainer: AppContainer get() = (applicationContext as TildeApplication).container
