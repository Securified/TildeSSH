package io.github.tildessh.ui.home

import io.github.tildessh.core.ssh.SshClient
import io.github.tildessh.core.ssh.SshConnection
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.NoStore
import io.github.tildessh.data.Settings
import io.github.tildessh.data.SettingsRepository
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.storage.JsonStore
import io.github.tildessh.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val web = Host(hostname = "web", username = "me")
    private val db = Host(hostname = "db", username = "me")

    private object Connection : SshConnection {
        override fun open() {}
        override fun send(bytes: ByteArray) {}
        override fun resize(cols: Int, rows: Int) {}
        override fun close() {}
    }

    private class Fixture(val vm: HomeViewModel, val hosts: HostRepository, val sessions: SessionManager) {
        val tabs get() = sessions.infos.value.map { it.host.hostname }
    }

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun TestScope.fixture(): Fixture {
        val sessions = SessionManager(
            { _, _, _ -> Connection },
            keepAlive = {},
            closedNotice = { "" },
            reconnectNotice = { "" },
            scope = backgroundScope,
            io = StandardTestDispatcher(testScheduler),
            clock = { 0L },
        )
        val hosts = savedHosts()
        hosts.upsert(web)
        hosts.upsert(db)
        sessions.open(web, null, null)
        return Fixture(viewModel(hosts, sessions), hosts, sessions)
    }

    private fun TestScope.savedHosts() =
        HostRepository(JsonStore(File(tmp.root, "hosts.json"), ListSerializer(Host.serializer())), backgroundScope)

    private fun viewModel(hosts: HostRepository, sessions: SessionManager) =
        HomeViewModel(hosts, sessions, SettingsRepository(NoStore) { true }, MutableStateFlow(Settings()))

    private suspend fun waitUntil(condition: () -> Boolean) =
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (!condition()) delay(10) } }

    @Test fun noHostsMeansNothingUntilTheyAreLoaded() = runTest {
        val sessions = fixture().sessions
        // The file can load too fast to notice, so this tries several times.
        repeat(20) {
            val vm = viewModel(savedHosts(), sessions)
            assertFalse(vm.state.value.loaded)
            assertTrue(vm.state.first { it.loaded }.hasHosts)
        }
    }

    @Test fun tabsStayUntilUndoEnds() = runTest {
        val f = fixture()
        f.vm.delete(web)
        waitUntil { f.vm.deletion.deleted.value != null }
        val deleted = f.vm.deletion.deleted.value!!
        assertEquals(1, deleted.tabs)
        assertEquals(listOf("web"), f.tabs)

        f.vm.deletion.undo(deleted)
        waitUntil { f.hosts.get(web.id) != null }
        assertEquals(listOf("web"), f.tabs)

        f.vm.delete(web)
        waitUntil { f.vm.deletion.deleted.value != null }
        f.sessions.open(web, null, null) // was still starting
        f.vm.deletion.finish()
        assertEquals(emptyList<String>(), f.tabs)
    }

    @Test fun deleteThatCantBeSavedClosesNothing() = runTest {
        val f = fixture()
        File(tmp.root, "hosts.json.tmp").mkdir() // makes the write fail
        val reported = backgroundScope.launch { f.hosts.writeFailed.first() }
        testScheduler.runCurrent()

        f.vm.delete(web)
        waitUntil { reported.isCompleted }
        assertNull(f.vm.deletion.deleted.value)
        f.vm.deletion.finish()
        assertEquals(listOf("web"), f.tabs)
        assertEquals(web, f.hosts.get(web.id))
    }
}
