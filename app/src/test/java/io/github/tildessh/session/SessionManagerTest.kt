package io.github.tildessh.session

import io.github.tildessh.core.ssh.HostKeyPrompt
import io.github.tildessh.core.ssh.PtySize
import io.github.tildessh.core.ssh.SshClient
import io.github.tildessh.core.ssh.SshConnection
import io.github.tildessh.core.terminal.text
import io.github.tildessh.data.model.Host
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val CLOSED_NOTICE = "[connection closed]"
private const val LOST_NOTICE = "[connection lost]"
private const val RECONNECT_NOTICE = "[reconnecting]"

@OptIn(ExperimentalCoroutinesApi::class)
class SessionManagerTest {
    private val host = Host(hostname = "example", username = "me")
    private val prompt = HostKeyPrompt("example", "ssh-ed25519", "SHA256:x", changed = false, previous = emptyList())

    private class FakeConnection(private val onOpen: () -> Unit = {}) : SshConnection {
        val sent: MutableList<String> = Collections.synchronizedList(mutableListOf())

        /** To check that it was wiped. */
        @Volatile var lastSent: ByteArray? = null
        val sizes: MutableList<Pair<Int, Int>> = Collections.synchronizedList(mutableListOf())

        @Volatile var closed = false
        override val keyExchange = "curve25519-sha256"

        override fun open() {
            onOpen()
            check(!closed) { "closed while opening" }
        }

        override fun send(bytes: ByteArray) {
            sent += String(bytes)
            lastSent = bytes
        }

        override fun resize(cols: Int, rows: Int) {
            sizes += cols to rows
        }

        override fun close() {
            closed = true
        }
    }

    private fun TestScope.manager(
        io: CoroutineDispatcher = StandardTestDispatcher(testScheduler),
        clock: () -> Long = { 0L },
        keepAlive: KeepAlive = {},
        client: SshClient,
    ) =
        SessionManager(
            client,
            keepAlive = keepAlive,
            closedNotice = { lost -> if (lost) LOST_NOTICE else CLOSED_NOTICE },
            reconnectNotice = { RECONNECT_NOTICE },
            scope = backgroundScope,
            io = io,
            clock = clock,
        )

    /** Background jobs only run when virtual time advances. */
    private fun TestScope.settle() {
        advanceTimeBy(1_000)
        runCurrent()
    }

    /** In real time, since connections block real threads as JSch does. */
    private suspend fun <T> StateFlow<T>.awaitReal(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    private suspend fun waitUntil(condition: () -> Boolean) =
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (!condition()) delay(10) } }

    private fun SessionManager.lines(id: String) = screen(id)!!.value.text().split('\n')

    private fun wiped(password: CharArray, key: ByteArray) = password.all { it == '\u0000' } && key.all { it == 0.toByte() }

    @Test fun connectsAndWipesCredentials() = runTest {
        var connection: FakeConnection? = null
        val m = manager { _, _, _ -> FakeConnection().also { connection = it } }
        val password = "secret".toCharArray()
        val key = byteArrayOf(1, 2, 3)
        var connected = false
        m.open(host, password, key) { connected = true }
        settle()
        assertTrue(connected)
        assertEquals(SessionStatus.CONNECTED, m.infos.value.single().status)
        assertEquals("curve25519-sha256", m.keyExchange(m.infos.value.single().id))
        assertTrue(wiped(password, key))
        assertFalse(connection!!.closed)
    }

    @Test fun inputForAClosedSessionIsWiped() = runTest {
        val m = manager { _, _, _ -> FakeConnection() }
        val bytes = "secret".toByteArray()
        m.send("gone", bytes)
        assertTrue(bytes.all { it == 0.toByte() })
    }

    @Test fun writesAreSentInOrder() = runTest {
        var connection: FakeConnection? = null
        val m = manager { _, _, _ -> FakeConnection().also { connection = it } }
        val id = m.open(host, null, null)
        settle()
        repeat(20) { m.sendText(id, "$it,") }
        settle()
        assertEquals((0 until 20).joinToString("") { "$it," }, connection!!.sent.joinToString(""))
    }

    @Test fun failedConnectReportsErrorShowsOutputAndWipesCredentials() = runTest {
        var connection: FakeConnection? = null
        val m = manager { _, _, listener ->
            FakeConnection {
                listener.onOutput("Account locked\r\n")
                throw UnknownHostException("nope")
            }.also { connection = it }
        }
        val password = "secret".toCharArray()
        val key = byteArrayOf(1, 2, 3)
        val id = m.open(host, password, key)
        settle()
        val info = m.infos.value.single()
        assertEquals(SessionStatus.FAILED, info.status)
        assertEquals(ConnectError.UnknownHost, info.error)
        assertTrue(m.lines(id).contains("Account locked"))
        assertTrue(wiped(password, key))
        assertTrue(connection!!.closed)
    }

    @Test fun clientFailureStillWipesCredentials() = runTest {
        val m = manager { _, _, _ -> throw IllegalStateException("no client") }
        val password = "secret".toCharArray()
        val key = byteArrayOf(1, 2, 3)
        m.open(host, password, key)
        settle()
        assertEquals(ConnectError.Other("no client"), m.infos.value.single().error)
        assertTrue(wiped(password, key))
    }

    /** An uncaught error would end the app and every other session. */
    @Test fun runningOutOfMemoryFailsOnlyThatSession() = runTest {
        var next = {}
        val m = manager { _, _, _ -> FakeConnection(next) }
        m.open(host, null, null)
        settle()
        next = { throw OutOfMemoryError("2 GB") }
        val password = "secret".toCharArray()
        m.open(host, password, null)
        settle()
        assertEquals(listOf(SessionStatus.CONNECTED, SessionStatus.FAILED), m.infos.value.map { it.status })
        assertEquals(ConnectError.Other("2 GB"), m.infos.value.last().error)
        assertTrue(password.all { it == '\u0000' })
    }

    /** A server can keep a login going for good by sending a little now and then. */
    @Test fun connectingEndsAfterAMinute() = runTest {
        val seen = mutableListOf<SessionStatus>()
        lateinit var connection: FakeConnection
        lateinit var m: SessionManager
        fun wait(millis: Long) {
            advanceTimeBy(millis)
            seen += m.infos.value.single().status
        }
        m = manager { _, p, _ ->
            FakeConnection {
                wait(50_000)
                // Only the server is timed, not the user.
                backgroundScope.launch { p.confirmHostKey(prompt) }
                wait(600_000)
                (m.prompts.value.single() as PendingPrompt.HostKey).answer.complete(true)
                wait(9_000)
                wait(3_000)
            }.also { connection = it }
        }
        var connected = false
        m.open(host, null, null) { connected = true }
        settle()
        assertEquals(List(3) { SessionStatus.CONNECTING } + SessionStatus.FAILED, seen)
        assertEquals(ConnectError.Timeout, m.infos.value.single().error)
        assertTrue(connection.closed)
        assertFalse(connected)
    }

    /** Android can refuse the service that keeps a session alive when it starts in the background. */
    @Test fun keepAliveIsAskedForAgainWhileASessionIsActive() = runTest {
        var starts = 0
        val m = manager(keepAlive = { starts++ }) { _, _, _ -> FakeConnection() }
        m.resumeKeepAlive()
        assertEquals(0, starts)
        val id = m.open(host, null, null)
        settle()
        m.resumeKeepAlive()
        assertEquals(2, starts)
        m.disconnect(id, "idle")
        m.resumeKeepAlive()
        assertEquals(2, starts)
    }

    @Test fun writtenAndQueuedInputIsWiped() = runTest {
        lateinit var connection: FakeConnection
        val m = manager { _, _, _ -> FakeConnection().also { connection = it } }
        val id = m.open(host, null, null)
        settle()
        val written = "secret".toByteArray()
        m.send(id, written)
        settle()
        assertEquals("secret", connection.sent.single())
        assertTrue(connection.lastSent === written && written.all { it == 0.toByte() })

        val queued = "secret".toByteArray()
        m.send(id, queued)
        m.close(id)
        settle()
        assertTrue(queued.all { it == 0.toByte() })
        assertEquals(1, connection.sent.size)
        assertTrue(connection.closed)
    }

    @Test fun idleSessionsAreThoseWithoutInputOrOutput() = runTest {
        var now = 0L
        val listeners = mutableListOf<SshConnection.Listener>()
        val m = manager(clock = { now }) { _, _, l -> FakeConnection().also { listeners += l } }
        val (typing, printing, idle) = List(3) { m.open(host, null, null) }
        settle()
        now = 99
        assertTrue(m.idleSessions(100).isEmpty())
        m.sendText(typing, "x")
        listeners[1].onOutput("x")
        now = 100
        assertEquals(listOf(idle), m.idleSessions(100))
        now = 199
        assertEquals(listOf(typing, printing, idle), m.idleSessions(100))
    }

    /** For example with a ForceCommand. */
    @Test fun shellThatExitsWhileOpeningEndsDisconnected() = runTest {
        val m = manager { _, _, listener ->
            FakeConnection {
                listener.onOutput("no shell access\r\n")
                listener.onClosed()
            }
        }
        val id = m.open(host, null, null)
        settle()
        assertEquals(SessionStatus.DISCONNECTED, m.infos.value.single().status)
        assertTrue(m.lines(id).contains(CLOSED_NOTICE))
    }

    @Test fun failingOnConnectedKeepsTheSession() = runTest {
        var connection: FakeConnection? = null
        val m = manager { _, _, _ -> FakeConnection().also { connection = it } }
        m.open(host, null, null) { throw IOException("disk full") }
        settle()
        assertEquals(SessionStatus.CONNECTED, m.infos.value.single().status)
        assertFalse(connection!!.closed)
    }

    @Test fun outputThatLosesTheCloseRaceIsPublishedSynchronously() = runTest {
        lateinit var listener: SshConnection.Listener
        val m = manager { _, _, l -> FakeConnection().also { listener = l } }
        val id = m.open(host, null, null)
        settle()
        listener.onClosed()
        settle()
        assertEquals(SessionStatus.DISCONNECTED, m.infos.value.single().status)

        // The reader had already received this chunk, but its channel send lost to stop().
        listener.onOutput("final output")

        assertTrue(m.screen(id)!!.value.text().contains("final output"))
        settle()
        assertTrue(m.lines(id).indexOf("final output") > m.lines(id).indexOf(CLOSED_NOTICE))
    }

    @Test fun outputBeforeCloseRemainsBeforeItsNotice() = runTest {
        lateinit var listener: SshConnection.Listener
        val m = manager { _, _, l -> FakeConnection().also { listener = l } }
        val id = m.open(host, null, null)
        settle()

        listener.onOutput("last line")
        listener.onClosed()
        settle()

        assertTrue(m.lines(id).indexOf("last line") < m.lines(id).indexOf(CLOSED_NOTICE))
    }

    @Test fun inputAfterTheServerClosesIsWipedNotSent() = runTest {
        var listener: SshConnection.Listener? = null
        var connection: FakeConnection? = null
        val m = manager { _, _, l ->
            listener = l
            FakeConnection().also { connection = it }
        }
        val id = m.open(host, null, null)
        settle()
        listener!!.onClosed()
        settle()
        val input = "secret".toByteArray()
        m.send(id, input)
        settle()
        assertEquals(SessionStatus.DISCONNECTED, m.infos.value.single().status)
        assertTrue(input.all { it == 0.toByte() })
        assertTrue(connection!!.sent.isEmpty())
    }

    @Test fun onlyTheLatestSizeIsApplied() = runTest {
        var connection: FakeConnection? = null
        val m = manager { _, _, _ -> FakeConnection().also { connection = it } }
        val id = m.open(host, null, null)
        m.resize(id, 80, 24)
        m.resize(id, 100, 30)
        settle()
        m.resize(id, 120, 40)
        settle()
        assertEquals(listOf(100 to 30, 120 to 40), connection!!.sizes)
    }

    /** Its keyboard closes, which leaves more room. */
    @Test fun endedSessionTakesTheNewSize() = runTest {
        lateinit var listener: SshConnection.Listener
        lateinit var connection: FakeConnection
        val m = manager { _, _, l ->
            listener = l
            FakeConnection().also { connection = it }
        }
        val id = m.open(host, null, null)
        m.resize(id, 40, 10)
        settle()
        val sent = connection.sizes.size
        listener.onClosed()
        settle()
        m.resize(id, 40, 20)
        assertEquals(20, m.screen(id)!!.value.rows)
        settle()
        assertEquals(sent, connection.sizes.size)
    }

    @Test fun newSessionStartsAtTheLastKnownSize() = runTest {
        lateinit var listener: SshConnection.Listener
        val m = manager { _, _, l -> FakeConnection().also { listener = l } }
        m.resize(m.open(host, null, null), 100, 30)
        val id = m.open(host, null, null)
        settle()
        listener.onOutput("$ ")
        settle()
        assertEquals(100 to 30, m.screen(id)!!.value.let { it.cols to it.rows })
    }

    @Test fun reportsWhatTheProgramWantsFromKeysAndPastes() = runTest {
        lateinit var listener: SshConnection.Listener
        val m = manager { _, _, l -> FakeConnection().also { listener = l } }
        val id = m.open(host, null, null)
        settle()
        assertFalse(m.applicationCursorKeys(id))
        listener.onOutput("\u001B[?1h\u001B[?2004h")
        assertTrue(m.applicationCursorKeys(id))
        assertTrue(m.bracketedPaste(id))
        assertFalse(m.applicationCursorKeys("gone"))
    }

    @Test fun shellOpensWithTheMeasuredSize() = runTest {
        var opened: PtySize? = null
        lateinit var connection: FakeConnection
        val m = manager { request, _, _ -> FakeConnection { opened = request.ptySize() }.also { connection = it } }
        val id = m.open(host, null, null)
        m.resize(id, 100, 30)
        settle()
        assertEquals(PtySize(100, 30), opened)
        assertTrue(connection.sizes.isEmpty())
        m.resize(id, 100, 20)
        settle()
        assertEquals(listOf(100 to 20), connection.sizes)
    }

    @Test fun shellWaitsForAFirstMeasurement() = runTest {
        val loggedIn = CountDownLatch(1)
        val opened = CompletableDeferred<PtySize?>()
        val m = manager(io = Dispatchers.IO) { request, _, _ ->
            FakeConnection {
                loggedIn.countDown()
                opened.complete(request.ptySize())
            }
        }
        val id = m.open(host, null, null)
        assertTrue(loggedIn.await(5, TimeUnit.SECONDS))
        m.resize(id, 100, 30)
        assertEquals(PtySize(100, 30), withContext(Dispatchers.Default) { withTimeout(5_000) { opened.await() } })
    }

    /** For example when the app went to the background before the terminal was laid out. */
    @Test fun unmeasuredShellUsesTheLastKnownSize() = runTest {
        val opened = mutableListOf<PtySize?>()
        val m = manager { request, _, _ -> FakeConnection { opened += request.ptySize() } }
        val first = m.open(host, null, null)
        m.resize(first, 100, 30)
        settle()
        m.open(host, null, null)
        settle()
        assertEquals(listOf<PtySize?>(PtySize(100, 30), PtySize(100, 30)), opened)
    }

    @Test fun reconnectKeepsTheTranscriptAndResetsModes() = runTest {
        lateinit var listener: SshConnection.Listener
        val m = manager { _, _, l -> FakeConnection().also { listener = l } }
        val old = m.open(host, null, null)
        settle()
        listener.onOutput("\u001B[?2004h$ vim\u001B[?1049h~")
        assertTrue(m.bracketedPaste(old))
        listener.onClosed(lost = true)
        settle()

        val id = m.open(host, null, null, continuing = old)
        m.close(old)
        val kept = listOf("$ vim", LOST_NOTICE, RECONNECT_NOTICE)
        assertEquals(kept, m.lines(id))
        assertFalse(m.bracketedPaste(id))
        settle()
        // A login script's clear keeps what is above it.
        listener.onOutput("\u001B[H\u001B[2J\u001B[3J$ ")
        settle()
        assertEquals(kept + "$", m.lines(id))
        m.sendText(id, "clear\r")
        listener.onOutput("\u001B[H\u001B[2J\u001B[3J# ")
        settle()
        assertEquals(listOf("#"), m.lines(id))
    }

    @Test fun bellIsRateLimitedPerSession() = runTest {
        var now = 0L
        val listeners = mutableListOf<SshConnection.Listener>()
        val m = manager(clock = { now }) { _, _, l -> FakeConnection().also { listeners += l } }
        val rung = mutableListOf<String>()
        backgroundScope.launch { m.bells.collect { rung += it } }
        val a = m.open(host, null, null)
        val b = m.open(host, null, null)
        settle()
        listeners[0].onOutput("\u0007".repeat(1_000))
        listeners[1].onOutput("\u001B]0;title\u0007\u0007")
        now = 999
        listeners[0].onOutput("\u0007")
        now = 1_000
        listeners[0].onOutput("\u0007")
        settle()
        assertEquals(listOf(a, b, a), rung)
    }

    @Test fun idleDisconnectKeepsTheTabWithANotice() = runTest {
        var connection: FakeConnection? = null
        val m = manager { _, _, _ -> FakeConnection().also { connection = it } }
        val id = m.open(host, null, null)
        settle()
        m.disconnect(id, "idle")
        settle()
        assertEquals(SessionStatus.DISCONNECTED, m.infos.value.single().status)
        assertTrue(m.lines(id).contains("idle"))
        assertFalse(m.lines(id).contains(CLOSED_NOTICE))
        assertTrue(connection!!.closed)
    }

    @Test fun lostConnectionIsReportedAsLost() = runTest {
        var listener: SshConnection.Listener? = null
        val m = manager { _, _, l -> FakeConnection().also { listener = l } }
        val id = m.open(host, null, null)
        settle()
        listener!!.onClosed(lost = true)
        settle()
        val info = m.infos.value.single()
        assertEquals(SessionStatus.DISCONNECTED, info.status)
        assertEquals(ConnectError.ConnectionLost, info.error)
        assertTrue(m.lines(id).contains(LOST_NOTICE))
        assertFalse(m.lines(id).contains(CLOSED_NOTICE))
    }

    @Test fun shellExitIsReportedAsClosed() = runTest {
        var listener: SshConnection.Listener? = null
        val m = manager { _, _, l -> FakeConnection().also { listener = l } }
        val id = m.open(host, null, null)
        settle()
        listener!!.onClosed()
        settle()
        val info = m.infos.value.single()
        assertEquals(SessionStatus.DISCONNECTED, info.status)
        assertEquals(null, info.error)
        assertTrue(m.lines(id).contains(CLOSED_NOTICE))
        assertFalse(m.lines(id).contains(LOST_NOTICE))
    }

    /** Closing the socket ourselves can look like a lost connection. */
    @Test fun idleDisconnectIsNeverReportedAsLost() = runTest {
        var listener: SshConnection.Listener? = null
        val m = manager { _, _, l -> FakeConnection().also { listener = l } }
        val idle = m.open(host, null, null)
        settle()
        m.disconnect(idle, "idle")
        listener!!.onClosed(lost = true)
        settle()
        assertEquals(null, m.infos.value.single().error)
        assertFalse(m.lines(idle).contains(LOST_NOTICE))
    }

    @Test fun terminalQueriesAreAnsweredWithTheScreenSize() = runTest {
        var listener: SshConnection.Listener? = null
        var connection: FakeConnection? = null
        val m = manager { _, _, l ->
            listener = l
            FakeConnection { l.onShellOpened() }.also { connection = it }
        }
        val id = m.open(host, null, null)
        settle()
        m.resize(id, 10, 5)
        listener!!.onOutput("\u001B[c" + "line\r\n".repeat(20) + "$ " + "x".repeat(10) + "\u001B[6n")
        settle()
        assertEquals(listOf("\u001B[?1;2c", "\u001B[5;3R"), connection!!.sent.toList())
        assertEquals(listOf("line", "$ xxxxxxxxxx"), m.lines(id).takeLast(2))
    }

    /** A reply queued during login would reach the shell as typed input. */
    @Test fun queriesInTheLoginBannerAreNotAnswered() = runTest {
        var connection: FakeConnection? = null
        val m = manager { _, _, l ->
            FakeConnection {
                l.onOutput("Welcome\u001B[c\u001B[6n\r\n")
                l.onShellOpened()
                l.onOutput("\u001B[5n")
            }.also { connection = it }
        }
        val id = m.open(host, null, null)
        settle()
        assertEquals(listOf("\u001B[0n"), connection!!.sent.toList())
        assertTrue(m.lines(id).contains("Welcome"))
    }

    /** A server could keep asking without reading the replies. */
    @Test fun unsentRepliesAreCapped() = runTest {
        var listener: SshConnection.Listener? = null
        var connection: FakeConnection? = null
        val m = manager { _, _, l ->
            listener = l
            FakeConnection { l.onShellOpened() }.also { connection = it }
        }
        val id = m.open(host, null, null)
        settle()
        // Nothing is sent until settle().
        listener!!.onOutput("\u001B[c".repeat(1_000))
        m.sendText(id, "typed")
        settle()
        assertEquals(17, connection!!.sent.size)
        assertEquals("typed", connection.sent.last())

        listener.onOutput("\u001B[c")
        settle()
        assertEquals(18, connection.sent.size)
    }

    @Test fun closeHostClosesOnlyThatHostsTabs() = runTest {
        val m = manager { _, _, _ -> FakeConnection() }
        val a = host.copy(id = "a")
        val b = host.copy(id = "b")
        m.open(a, null, null)
        val other = m.open(b, null, null)
        m.open(a, null, null)
        settle()

        m.closeHost("a")
        settle()

        assertEquals(listOf(other), m.infos.value.map { it.id })
        assertEquals(other, m.currentId.value)
    }

    @Test fun closingWhileConnectingClosesTheConnectionAndSkipsOnConnected() = runTest {
        var connection: FakeConnection? = null
        val m = manager(io = Dispatchers.IO) { _, p, _ ->
            FakeConnection { runBlocking { p.confirmHostKey(prompt) } }.also { connection = it }
        }
        val password = "secret".toCharArray()
        val key = byteArrayOf(1, 2, 3)
        var connected = false
        val id = m.open(host, password, key) { connected = true }
        m.prompts.awaitReal { it.size == 1 }

        m.close(id)
        m.prompts.awaitReal { it.isEmpty() }
        waitUntil { connection?.closed == true && wiped(password, key) }
        settle()

        assertFalse(connected)
        assertTrue(m.infos.value.isEmpty())
    }

    /** close() only clears the prompts it sees. */
    @Test fun promptRaisedAfterCloseIsRefused() = runTest {
        val opening = CountDownLatch(1)
        val tabClosed = CountDownLatch(1)
        val trusted = CompletableDeferred<Boolean>()
        val m = manager(io = Dispatchers.IO) { _, p, _ ->
            FakeConnection {
                opening.countDown()
                tabClosed.await(5, TimeUnit.SECONDS)
                trusted.complete(runBlocking { p.confirmHostKey(prompt) })
            }
        }
        val id = m.open(host, null, null)
        // Closing any earlier would cancel the connection before it asks.
        assertTrue(opening.await(5, TimeUnit.SECONDS))
        m.close(id)
        tabClosed.countDown()

        assertFalse(withContext(Dispatchers.Default) { withTimeout(5_000) { trusted.await() } })
        assertTrue(m.prompts.value.isEmpty())
    }

    /** Replacing the first prompt would leave it waiting forever. */
    @Test fun promptsFromTwoSessionsAreQueued() = runTest {
        val m = manager(io = Dispatchers.IO) { _, p, _ -> FakeConnection { runBlocking { p.confirmHostKey(prompt) } } }
        m.open(host, null, null)
        m.open(host.copy(id = "other"), null, null)
        val queued = m.prompts.awaitReal { it.size == 2 }

        queued.forEach { (it as PendingPrompt.HostKey).answer.complete(true) }
        m.infos.awaitReal { list -> list.all { it.status == SessionStatus.CONNECTED } }
        assertEquals(2, m.infos.value.size)
    }
}
