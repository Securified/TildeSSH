package io.github.tildessh.ui

import androidx.lifecycle.viewModelScope
import io.github.tildessh.R
import io.github.tildessh.core.ssh.SshClient
import io.github.tildessh.core.ssh.SshConnection
import io.github.tildessh.core.terminal.text
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.data.storage.JsonStore
import io.github.tildessh.security.FakeVault
import io.github.tildessh.security.SecretKind
import io.github.tildessh.security.SecretVault
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.session.SessionManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectorTest {
    @get:Rule val tmp = TemporaryFolder()

    private val vault = FakeVault()

    /** The password and whether there was a key, copied before the wipe. */
    private val logins: MutableList<Pair<String?, Boolean>> = Collections.synchronizedList(mutableListOf())
    private val events: MutableList<ConnectorEvent> = Collections.synchronizedList(mutableListOf())

    private var unlock = CompletableDeferred(Unit)
    private val slowVault = object : SecretVault by vault {
        override fun open(sealed: String, kind: SecretKind) = runBlocking { unlock.await() }.let { vault.open(sealed, kind) }
    }

    private var finishLogin = CompletableDeferred(Unit)

    private val client = SshClient { request, _, _ ->
        logins += request.password?.concatToString() to (request.privateKey != null)
        object : SshConnection {
            override fun open() = runBlocking { finishLogin.await() }

            override fun send(bytes: ByteArray) {}

            override fun resize(cols: Int, rows: Int) {}

            override fun close() {}
        }
    }

    private class Fixture(val connector: Connector, val sessions: SessionManager, val hosts: HostRepository, val keys: KeyRepository)

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun <T> store(name: String, serializer: KSerializer<T>) = JsonStore(File(tmp.root, name), ListSerializer(serializer))

    private fun TestScope.fixture(): Fixture {
        val sessions = SessionManager(
            client,
            keepAlive = {},
            closedNotice = { "" },
            reconnectNotice = { "[reconnecting]" },
            scope = backgroundScope,
            io = Dispatchers.IO,
            clock = { 0L },
        )
        val hosts = HostRepository(store("hosts.json", Host.serializer()), backgroundScope)
        val keys = KeyRepository(store("keys.json", SshKey.serializer()), backgroundScope)
        val connector = Connector(sessions, hosts, keys, slowVault)
        backgroundScope.launch { connector.events.collect { events += it } }
        return Fixture(connector, sessions, hosts, keys)
    }

    /** In real time, since unsealing runs on IO threads. */
    private suspend fun waitUntil(condition: () -> Boolean) =
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (!condition()) delay(10) } }

    private fun Fixture.starting() = connector.viewModelScope.coroutineContext.job.children

    private suspend fun Fixture.saveHostWithKey(sealedPrivateKey: String?, sealedPassword: String? = null): Host {
        keys.upsert(SshKey("k", "laptop", "ssh-ed25519", "SHA256:x", "ssh-ed25519 AAAA", sealedPrivateKey))
        return Host(hostname = "example", username = "me", keyId = "k", sealedPassword = sealedPassword).also { hosts.upsert(it) }
    }

    @Test fun missingKeyFallsBackToTheSavedPassword() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me", keyId = "deleted", sealedPassword = vault.sealed("pw"))
        f.hosts.upsert(host)
        f.connector.open(host)
        waitUntil { logins.isNotEmpty() }
        assertEquals(listOf<Pair<String?, Boolean>>("pw" to false), logins)
        assertTrue(ConnectorEvent.Message(R.string.message_key_missing) in events)
    }

    @Test fun reconnectReplacesTheOldTabOnlyOnceTheNewSessionStarts() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me")
        f.hosts.upsert(host)
        val old = f.sessions.open(host, null, null)

        f.connector.reconnect(old)
        assertEquals(host, f.connector.passwordRequest.value?.host)
        assertTrue(f.sessions.infos.value.any { it.id == old })

        f.connector.connectWithPassword(host, "pw".toCharArray(), remember = true)
        waitUntil { f.hosts.get(host.id)!!.lastUsed != 0L }
        assertEquals(1, f.sessions.infos.value.size)
        assertTrue(f.sessions.infos.value.none { it.id == old })
        assertEquals(vault.sealed("pw"), f.hosts.get(host.id)!!.sealedPassword)
    }

    @Test fun reconnectKeepsTheOldTranscript() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me", sealedPassword = vault.sealed("pw"))
        f.hosts.upsert(host)
        val old = f.sessions.open(host, null, null)
        f.sessions.disconnect(old, "[idle]")

        f.connector.reconnect(old)
        waitUntil { f.sessions.infos.value.singleOrNull()?.id?.let { it != old } == true }
        val id = f.sessions.infos.value.single().id
        assertEquals("[idle]\n[reconnecting]", f.sessions.screen(id)!!.value.text())
    }

    @Test fun reconnectingTwiceStartsOneSession() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me", sealedPassword = vault.sealed("pw"))
        f.hosts.upsert(host)
        val old = f.sessions.open(host, null, null)
        f.sessions.disconnect(old, "[idle]")

        repeat(2) { f.connector.reconnect(old) }
        waitUntil { f.starting().none() }
        val id = f.sessions.infos.value.single().id
        assertEquals(id, f.sessions.currentId.value)
        assertEquals("[idle]\n[reconnecting]", f.sessions.screen(id)!!.value.text())
    }

    /** A session keeps the host as it was when it started. */
    @Test fun newSessionFromAnOldSessionUsesTheHostAsSavedNow() = runTest {
        val f = fixture()
        val before = Host(hostname = "example", username = "me", sealedPassword = vault.sealed("old"))
        f.hosts.upsert(before.copy(sealedPassword = vault.sealed("new")))
        f.connector.newSession(before)
        waitUntil { logins.isNotEmpty() }
        assertEquals(listOf<Pair<String?, Boolean>>("new" to false), logins)
    }

    @Test fun unsealableSavedPasswordIsAskedForAndForgottenIfNotRemembered() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me", sealedPassword = "unreadable")
        f.hosts.upsert(host)

        f.connector.open(host)
        waitUntil { f.connector.passwordRequest.value != null }
        assertEquals(listOf(ConnectorEvent.Message(R.string.message_password_unreadable)), f.connector.passwordRequest.value?.reasons)
        assertTrue(logins.isEmpty())

        f.connector.connectWithPassword(host, "pw".toCharArray(), remember = false)
        waitUntil { f.hosts.get(host.id)!!.lastUsed != 0L }
        assertEquals(listOf<Pair<String?, Boolean>>("pw" to false), logins)
        assertNull(f.hosts.get(host.id)!!.sealedPassword)
    }

    /** It may open the next time, and the user wasn't told it would be lost. */
    @Test fun passwordLockedForNowSurvivesALoginWithoutRemember() = runTest {
        val f = fixture()
        val saved = vault.sealed("saved")
        val host = Host(hostname = "example", username = "me", sealedPassword = saved)
        f.hosts.upsert(host)
        vault.failure = VaultFailure.TryAgain
        f.connector.open(host)
        waitUntil { f.connector.passwordRequest.value != null }
        vault.failure = null
        f.connector.connectWithPassword(host, "pw".toCharArray(), remember = false)
        waitUntil { f.hosts.get(host.id)!!.lastUsed != 0L }
        assertEquals(saved, f.hosts.get(host.id)!!.sealedPassword)
    }

    /** What the editor saved is newer than what the login was given. */
    @Test fun lateLoginLeavesAnEditedHostAlone() = runTest {
        val f = fixture()
        val host = Host(hostname = "old", username = "me", sealedPassword = "unreadable")
        val edits = listOf(
            host.copy(hostname = "new"),
            host.copy(sealedPassword = vault.sealed("new")),
            host.copy(sealedPassword = null),
        )
        for (edited in edits) for (remember in listOf(true, false)) {
            f.hosts.upsert(host)
            finishLogin = CompletableDeferred()
            f.connector.newSession(host)
            waitUntil { f.connector.passwordRequest.value != null }
            f.connector.connectWithPassword(host, "typed".toCharArray(), remember)
            waitUntil { f.starting().none() }
            f.hosts.upsert(edited)
            finishLogin.complete(Unit)
            waitUntil { f.hosts.get(host.id)!!.lastUsed != 0L }
            assertEquals(edited, f.hosts.get(host.id)!!.copy(lastUsed = 0))
        }
    }

    @Test fun disconnectAllCancelsAnAttemptWaitingForTheVault() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me", sealedPassword = vault.sealed("pw"))
        f.hosts.upsert(host)
        unlock = CompletableDeferred()

        f.connector.open(host)
        f.sessions.closeAll()
        unlock.complete(Unit)
        waitUntil { f.starting().none() }

        assertTrue(logins.isEmpty())
        assertTrue(f.sessions.infos.value.isEmpty())
    }

    @Test fun disconnectAllCancelsAPendingTypedPassword() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me")
        f.hosts.upsert(host)
        f.connector.open(host)
        waitUntil { f.connector.passwordRequest.value != null }
        f.sessions.closeAll()
        val password = "secret".toCharArray()

        f.connector.connectWithPassword(host, password, remember = false)
        waitUntil { f.starting().none() }

        assertTrue(logins.isEmpty())
        assertTrue(f.sessions.infos.value.isEmpty())
        assertTrue(password.all { it == '\u0000' })
    }

    @Test fun doubleTapOpensOneSession() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me", sealedPassword = vault.sealed("pw"))
        f.hosts.upsert(host)
        unlock = CompletableDeferred()
        repeat(2) { f.connector.open(host) }
        unlock.complete(Unit)
        waitUntil { f.starting().none() }
        assertEquals(1, f.sessions.infos.value.size)
        f.connector.open(host)
        f.connector.newSession(host)
        waitUntil { f.starting().none() }
        assertEquals(2, f.sessions.infos.value.size)
    }

    @Test fun editedHostIsNotTakenToTheOldServer() = runTest {
        val f = fixture()
        val host = Host(hostname = "old", username = "me", sealedPassword = vault.sealed("pw"))
        f.hosts.upsert(host)
        val old = f.sessions.open(host, null, null)
        f.connector.open(host.copy(name = "renamed"))
        assertEquals(old, f.sessions.infos.value.single().id)

        val edited = host.copy(hostname = "new")
        f.hosts.upsert(edited)
        f.connector.open(edited)
        waitUntil { f.sessions.infos.value.size == 2 }
        assertEquals("new", f.sessions.infos.value.single { it.id == f.sessions.currentId.value }.host.hostname)
    }

    /** A password typed for one host must not go to another. */
    @Test fun passwordRequestsWaitForEachOther() = runTest {
        val f = fixture()
        val slow = Host(hostname = "slow", username = "me", sealedPassword = "unreadable")
        val other = Host(hostname = "other", username = "me")
        listOf(slow, other).forEach { f.hosts.upsert(it) }
        unlock = CompletableDeferred()
        f.connector.open(slow)
        f.connector.open(other)
        assertEquals(other, f.connector.passwordRequest.value?.host)
        unlock.complete(Unit)
        waitUntil { f.starting().none() }
        assertEquals(other, f.connector.passwordRequest.value?.host)
        f.connector.dismissPasswordRequest()
        assertEquals(slow, f.connector.passwordRequest.value?.host)
        f.connector.dismissPasswordRequest()
        assertNull(f.connector.passwordRequest.value)
    }

    @Test fun hostDeletedWhileItsPasswordIsOpenedDoesNotConnect() = runTest {
        val f = fixture()
        val host = Host(hostname = "example", username = "me", sealedPassword = vault.sealed("pw"))
        f.hosts.upsert(host)
        unlock = CompletableDeferred()
        f.connector.open(host)
        f.hosts.delete(host.id)
        unlock.complete(Unit)
        waitUntil { f.starting().none() }
        assertTrue(f.sessions.infos.value.isEmpty())
        assertTrue(logins.isEmpty())
        // Its open tabs still work until Undo is gone.
        f.connector.newSession(host)
        waitUntil { logins.size == 1 }
    }

    @Test fun connectsAndSaysSoWhenThePasswordCantBeSaved() = runTest {
        val f = fixture()
        val saved = vault.sealed("old")
        val host = Host(hostname = "example", username = "me", sealedPassword = saved)
        f.hosts.upsert(host)
        val messages = mapOf(
            VaultFailure.TryAgain to ConnectorEvent.Message(R.string.message_connected_not_saved),
            VaultFailure.KeyLost to ConnectorEvent.Message(R.string.message_connected_storage_lost, offerReset = true),
        )
        messages.forEach { (failure, message) ->
            vault.failure = failure
            f.connector.connectWithPassword(host, "pw".toCharArray(), remember = true)
            waitUntil { message in events }
        }
        assertEquals(List(2) { "pw" to false }, logins)
        assertTrue(f.hosts.get(host.id)!!.lastUsed != 0L)
        assertEquals(saved, f.hosts.get(host.id)!!.sealedPassword)
    }

    @Test fun lockedKeyIsNamedAndCanBeTriedAgain() = runTest {
        val f = fixture()
        val host = f.saveHostWithKey(vault.sealed("key", SecretKind.PRIVATE_KEY))
        vault.failure = VaultFailure.TryAgain
        f.connector.open(host)
        waitUntil { f.connector.passwordRequest.value?.host == host }
        assertEquals(listOf(ConnectorEvent.Message(R.string.message_key_locked, "laptop")), f.connector.passwordRequest.value?.reasons)

        f.connector.dismissPasswordRequest()
        vault.failure = null
        f.connector.open(host)
        waitUntil { logins.isNotEmpty() }
        assertEquals(listOf<Pair<String?, Boolean>>(null to true), logins)
    }

    @Test fun lostVaultKeyIsReportedOnceWithAReset() = runTest {
        val f = fixture()
        val host = f.saveHostWithKey(vault.sealed("key", SecretKind.PRIVATE_KEY), vault.sealed("pw"))
        vault.failure = VaultFailure.KeyLost
        f.connector.open(host)
        waitUntil { f.connector.passwordRequest.value?.host == host }
        // Only in the dialog, which covers the snackbar.
        val message = ConnectorEvent.Message(R.string.message_key_storage_lost, "laptop", offerReset = true)
        assertEquals(listOf(message), f.connector.passwordRequest.value?.reasons)
        assertTrue(events.isEmpty())
        assertTrue(logins.isEmpty())
    }

    @Test fun keyFromADamagedFileIsNotCalledDeleted() = runTest {
        File(tmp.root, "keys.json").writeText("[{")
        val f = fixture()
        waitUntil { f.keys.loadError.value != null }
        f.connector.open(Host(hostname = "example", username = "me", keyId = "k"))
        assertEquals(listOf(ConnectorEvent.Message(R.string.message_keys_unreadable)), f.connector.passwordRequest.value?.reasons)
    }

    @Test fun keyClearedByAResetIsNamedAndThePasswordUsed() = runTest {
        val f = fixture()
        val host = f.saveHostWithKey(sealedPrivateKey = null, vault.sealed("pw"))
        f.connector.open(host)
        waitUntil { logins.isNotEmpty() }
        assertEquals(listOf<Pair<String?, Boolean>>("pw" to false), logins)
        waitUntil { ConnectorEvent.Message(R.string.message_key_unreadable, "laptop") in events }
    }
}
