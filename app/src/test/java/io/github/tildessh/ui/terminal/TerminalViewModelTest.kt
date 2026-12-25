package io.github.tildessh.ui.terminal

import androidx.lifecycle.SavedStateHandle
import io.github.tildessh.R
import io.github.tildessh.core.ssh.SshClient
import io.github.tildessh.core.ssh.SshConnection
import io.github.tildessh.core.terminal.Sticky
import io.github.tildessh.core.terminal.TerminalKey
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.NoStore
import io.github.tildessh.data.SettingsRepository
import io.github.tildessh.data.SnippetRepository
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.Snippet
import io.github.tildessh.data.storage.JsonStore
import io.github.tildessh.security.FakeVault
import io.github.tildessh.security.LockState
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.session.SessionManager
import io.github.tildessh.session.SessionStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections

private const val ESC = "\u001B"

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val vault = FakeVault()
    private val lock = MutableStateFlow(LockState.UNLOCKED)
    private val lines = Snippet(name = "two lines", command = "cd /srv\nls")

    /** By hostname. */
    private val sent: MutableMap<String, String> = Collections.synchronizedMap(mutableMapOf())
    private val listeners = mutableMapOf<String, SshConnection.Listener>()

    private val client = SshClient { request, _, listener ->
        listeners[request.hostname] = listener
        object : SshConnection {
            override fun open() {}

            override fun send(bytes: ByteArray) {
                sent.merge(request.hostname, String(bytes), String::plus)
            }

            override fun resize(cols: Int, rows: Int) {}

            override fun close() {}
        }
    }

    private class Fixture(val scope: TestScope, val vm: TerminalViewModel, val sessions: SessionManager, val hosts: HostRepository)

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun <T> store(name: String, serializer: KSerializer<T>) = JsonStore(File(tmp.root, name), ListSerializer(serializer))

    /** [open] gets a session that is still connecting. */
    private suspend fun TestScope.fixture(open: Host? = null): Fixture {
        val sessions = SessionManager(
            client,
            keepAlive = {},
            closedNotice = { "" },
            reconnectNotice = { "" },
            scope = backgroundScope,
            io = StandardTestDispatcher(testScheduler),
            clock = { 0L },
        )
        val hosts = HostRepository(store("hosts.json", Host.serializer()), backgroundScope)
        if (open != null) {
            hosts.upsert(open)
            sessions.open(open, null, null)
        }
        val snippets = SnippetRepository(store("snippets.json", Snippet.serializer()), backgroundScope)
        val vm = TerminalViewModel(
            sessions,
            lock,
            hosts,
            vault,
            snippets,
            SettingsRepository(NoStore) { true },
            SavedStateHandle(),
        )
        backgroundScope.launch { vm.current.collect {} }
        return Fixture(this, vm, sessions, hosts)
    }

    private fun Fixture.settle() {
        scope.advanceTimeBy(1_000)
        scope.runCurrent()
    }

    private suspend fun Fixture.connect(hostname: String, password: String? = null): Host {
        val host = Host(hostname = hostname, username = "me", sealedPassword = password?.let(vault::sealed))
        hosts.upsert(host)
        sessions.open(host, null, null)
        settle()
        assertEquals(SessionStatus.CONNECTED, vm.current.value?.status)
        return host
    }

    /** In real time, since unsealing runs on a real thread. */
    private suspend fun Fixture.waitUntil(condition: () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(5_000) {
            while (!condition()) {
                delay(10)
                settle()
            }
        }
    }

    private fun Fixture.useEverything() {
        vm.typed("a")
        vm.key(TerminalKey.ENTER)
        vm.scroll(1)
        vm.runSnippet(lines)
        vm.typeSnippet(lines)
        vm.paste("b")
        vm.paste("c\nd")
        vm.confirmPaste()
        vm.pasteSavedPassword {}
    }

    @Test fun aLockedAppSendsNothing() = runTest {
        val f = fixture()
        f.connect("a", password = "secret")
        for (state in listOf(LockState.LOCKED, LockState.UNKNOWN)) {
            lock.value = state
            f.useEverything()
            f.settle()
        }
        assertEquals(emptyMap<String, String>(), sent)
        assertNull(f.vm.pendingPaste.value)

        lock.value = LockState.UNLOCKED
        f.useEverything()
        f.waitUntil { "secret" in sent["a"].orEmpty() }
    }

    @Test fun lockingDropsAWaitingPaste() = runTest {
        val f = fixture()
        f.connect("a")
        f.vm.paste("a\nb")
        assertNotNull(f.vm.pendingPaste.value)
        lock.value = LockState.LOCKED
        f.settle()
        assertNull(f.vm.pendingPaste.value)
    }

    @Test fun aPasswordOpenedAfterTheAppLocksIsNotSent() = runTest {
        val f = fixture()
        f.connect("a", password = "secret")
        assertNull(f.vm.pasteSavedPassword { throw AssertionError("$it") })
        // The view model's coroutine hasn't run yet.
        lock.value = LockState.LOCKED
        withContext(Dispatchers.Default) { repeat(20) { delay(10); f.settle() } }
        assertEquals(emptyMap<String, String>(), sent)
    }

    @Test fun onlyKeysWaitForTheConnection() = runTest {
        val f = fixture(open = Host(hostname = "a", username = "me", sealedPassword = vault.sealed("secret")))
        assertEquals(SessionStatus.CONNECTING, f.vm.current.value?.status)
        f.useEverything()
        assertNull(f.vm.pendingPaste.value)
        f.settle()
        // The password is opened on a real thread.
        withContext(Dispatchers.Default) { delay(200) }
        f.settle()
        assertEquals("a\r", sent["a"])
    }

    @Test fun passwordIsOnlyForTheServerAndUserItWasSavedFor() = runTest {
        val f = fixture()
        val host = f.connect("a", password = "old")
        val edits = listOf(host.copy(hostname = "b"), host.copy(port = 2222), host.copy(username = "root"))
        for (edited in edits) {
            f.hosts.upsert(edited.copy(sealedPassword = vault.sealed("other")))
            assertEquals(R.string.terminal_password_host_changed, f.vm.pasteSavedPassword {})
        }
        f.hosts.upsert(host.copy(name = "web", sealedPassword = vault.sealed("new")))
        assertNull(f.vm.pasteSavedPassword {})
        f.waitUntil { "a" in sent }
        assertEquals(mapOf("a" to "new"), sent)

        f.hosts.upsert(host.copy(sealedPassword = null))
        assertEquals(R.string.terminal_no_password, f.vm.pasteSavedPassword {})
    }

    @Test fun aPasswordThatCannotBeReadIsReported() = runTest {
        val f = fixture()
        f.connect("a", password = "secret")
        vault.failure = VaultFailure.TryAgain
        val failure = CompletableDeferred<VaultFailure>()
        f.vm.pasteSavedPassword(failure::complete)
        f.waitUntil { failure.isCompleted }
        assertEquals(VaultFailure.TryAgain, failure.await())
        assertTrue(sent.isEmpty())
    }

    @Test fun runningASnippetPressesEnterAfterEachLine() = runTest {
        val f = fixture()
        f.connect("a")
        f.vm.runSnippet(lines)
        f.settle()
        assertEquals("cd /srv\rls\r", sent["a"])
    }

    /** Its line breaks would otherwise act as Enter. */
    @Test fun typingASnippetIsAPaste() = runTest {
        val f = fixture()
        f.connect("a")
        f.vm.typeSnippet(Snippet(name = "one line", command = "ls -l"))
        f.settle()
        assertEquals("ls -l", sent.remove("a"))

        f.vm.typeSnippet(lines)
        f.settle()
        assertTrue(sent.isEmpty())
        assertEquals(lines.command, f.vm.pendingPaste.value?.text)
        f.vm.cancelPaste()

        listeners.getValue("a").onOutput("$ESC[?2004h")
        f.vm.typeSnippet(lines)
        f.settle()
        assertNull(f.vm.pendingPaste.value)
        assertEquals("$ESC[200~cd /srv\rls$ESC[201~", sent["a"])
    }

    @Test fun stickyKeysAreForTheSessionTheyWereArmedIn() = runTest {
        val f = fixture()
        f.connect("a")
        f.connect("b")
        val a = f.sessions.infos.value.first().id
        f.vm.toggleCtrl()
        repeat(2) { f.vm.toggleAlt() }
        f.settle()
        assertEquals(Sticky.ONCE to Sticky.LOCKED, f.vm.ctrl.value to f.vm.alt.value)
        f.vm.select(a)
        f.settle()
        assertEquals(Sticky.OFF to Sticky.OFF, f.vm.ctrl.value to f.vm.alt.value)
        f.vm.typed("d")
        f.settle()
        assertEquals(mapOf("a" to "d"), sent)
    }

    @Test fun lockingReleasesStickyKeys() = runTest {
        val f = fixture()
        f.connect("a")
        f.vm.toggleCtrl()
        f.settle()
        lock.value = LockState.LOCKED
        f.settle()
        lock.value = LockState.UNLOCKED
        f.settle()
        f.vm.typed("d")
        f.settle()
        assertEquals("d", sent["a"])
    }

    /** The screen ends a selection on these. */
    @Test fun whatTheUserSendsIsAnnounced() = runTest {
        val f = fixture()
        f.connect("a", password = "secret")
        var inputs = 0
        backgroundScope.launch { f.vm.inputs.collect { inputs++ } }
        f.settle()
        val actions = listOf<() -> Unit>(
            { f.vm.typed("a") },
            { f.vm.key(TerminalKey.UP) },
            { f.vm.runSnippet(lines) },
            { f.vm.paste("text") },
            { f.vm.pasteSavedPassword {} },
        )
        for ((i, act) in actions.withIndex()) {
            act()
            f.waitUntil { inputs == i + 1 }
        }
        f.vm.toggleCtrl()
        f.vm.scroll(3)
        f.settle()
        assertEquals(actions.size, inputs)
    }
}
