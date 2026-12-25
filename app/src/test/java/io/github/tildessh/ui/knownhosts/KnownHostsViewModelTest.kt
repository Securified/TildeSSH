package io.github.tildessh.ui.knownhosts

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.UserInfo
import io.github.tildessh.core.hostkeys.KnownHost
import io.github.tildessh.core.hostkeys.KnownHostsStore
import io.github.tildessh.core.hostkeys.TestKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class KnownHostsViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val file get() = File(tmp.root, "known_hosts")

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = KnownHostsViewModel(KnownHostsStore(file), dispatcher)

    private fun KnownHostsViewModel.list(): List<KnownHost> = hosts.value!!.getOrThrow()

    @Test fun anUnreadableFileIsNotAnEmptyList() {
        assertEquals(emptyList<KnownHost>(), viewModel().list())
        file.mkdir()
        assertTrue(viewModel().hosts.value!!.isFailure)
    }

    @Test fun removesAndReportsOnlyAFailure() {
        KnownHostsStore(file).edit { it.add(HostKey("example", TestKeys.ecdsa), null as UserInfo?) }
        val vm = viewModel()
        val host = vm.list().single()
        var failures = 0

        file.delete()
        file.mkdir()
        vm.remove(host) { failures++ }
        assertEquals(1, failures)

        file.delete()
        vm.remove(host) { failures++ }
        assertEquals(1, failures)
        assertEquals(emptyList<KnownHost>(), vm.list())
    }
}
