package io.github.tildessh.session

import io.github.tildessh.core.ssh.AuthPrompt
import io.github.tildessh.core.ssh.ConnectRequest
import io.github.tildessh.core.ssh.HostKeyPrompt
import io.github.tildessh.core.ssh.PromptHandler
import io.github.tildessh.core.ssh.PtySize
import io.github.tildessh.core.ssh.SshClient
import io.github.tildessh.core.ssh.SshConnection
import io.github.tildessh.core.terminal.ScreenSnapshot
import io.github.tildessh.core.terminal.Terminal
import io.github.tildessh.data.model.Host
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class SessionStatus { CONNECTING, CONNECTED, DISCONNECTED, FAILED }

data class SessionInfo(
    val id: String,
    val host: Host,
    val status: SessionStatus,
    val error: ConnectError? = null,
) {
    val isActive get() = status == SessionStatus.CONNECTING || status == SessionStatus.CONNECTED
}

/** A question from a connecting session. The UI answers them in order. */
sealed interface PendingPrompt {
    val sessionId: String
    val hostLabel: String

    class HostKey(
        override val sessionId: String,
        override val hostLabel: String,
        val prompt: HostKeyPrompt,
        val answer: CompletableDeferred<Boolean> = CompletableDeferred(),
    ) : PendingPrompt

    class Auth(
        override val sessionId: String,
        override val hostLabel: String,
        val prompt: AuthPrompt,
        val answer: CompletableDeferred<String?> = CompletableDeferred(),
    ) : PendingPrompt
}

fun interface KeepAlive {
    fun start()
}

/** A Disconnect all happened while credentials for this attempt were being prepared. */
class StaleConnectionException internal constructor() : Exception()

/** Owns every open SSH session, so they survive screen changes and rotation. */
class SessionManager(
    private val client: SshClient,
    private val keepAlive: KeepAlive,
    private val closedNotice: (lost: Boolean) -> String,
    private val reconnectNotice: () -> String,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** In milliseconds. Must keep counting while the phone sleeps, for the idle timeout. */
    private val clock: () -> Long,
) {
    /** Also guards each session's status and error, so transitions and [publish] stay in order. */
    private val sessions = LinkedHashMap<String, Session>()

    /** Incremented by Disconnect all so attempts that have no tab yet can be invalidated. */
    private var epoch = 0L
    val connectionEpoch: Long get() = synchronized(sessions) { epoch }

    private val _infos = MutableStateFlow<List<SessionInfo>>(emptyList())
    val infos: StateFlow<List<SessionInfo>> = _infos.asStateFlow()

    private val _currentId = MutableStateFlow<String?>(null)
    val currentId: StateFlow<String?> = _currentId.asStateFlow()

    private val _prompts = MutableStateFlow<List<PendingPrompt>>(emptyList())
    val prompts: StateFlow<List<PendingPrompt>> = _prompts.asStateFlow()

    private val _bells = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Ids of sessions that ring the bell, each at most once per [BELL_INTERVAL_MS]. */
    val bells: SharedFlow<String> = _bells.asSharedFlow()

    /** The last size of any session, for a shell that opens before its own is measured. */
    @Volatile private var lastSize: PtySize? = null

    fun screen(id: String): StateFlow<ScreenSnapshot>? = synchronized(sessions) { sessions[id]?.screen }

    /** Asked for when it's shown, since renewing the keys can change it. */
    fun keyExchange(id: String): String? = synchronized(sessions) { sessions[id] }?.connection?.keyExchange

    fun select(id: String) {
        if (synchronized(sessions) { id in sessions }) _currentId.value = id
    }

    /**
     * Opens a tab and connects in the background. Takes ownership of the credential arrays and wipes them once
     * the attempt ends. [onConnected] runs on [scope] after login, and never for a closed tab. The output of the
     * ended session [continuing] is kept above the new one's.
     */
    fun open(
        host: Host,
        password: CharArray?,
        privateKey: ByteArray?,
        continuing: String? = null,
        expectedEpoch: Long? = null,
        onConnected: suspend () -> Unit = {},
    ): String {
        val session = Session(UUID.randomUUID().toString(), host, lastSize, ::ring)
        continuing?.let { id -> synchronized(sessions) { sessions[id] } }?.let { old ->
            val transcript = synchronized(old.terminal) { old.terminal.transcript() }
            synchronized(session.terminal) { session.terminal.continueFrom(transcript, reconnectNotice()) }
            publishNow(session)
        }
        synchronized(sessions) {
            if (expectedEpoch != null && expectedEpoch != epoch) {
                password?.fill('\u0000')
                privateKey?.fill(0)
                throw StaleConnectionException()
            }
            // Validation and insertion share this lock, so Disconnect all cannot slip between them.
            sessions[session.id] = session
        }
        _currentId.value = session.id
        publish()

        // UNDISPATCHED, so the credentials are wiped in connect() even if the tab is closed right away.
        session.job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            launch { publishOutput(session) }
            val deadline = launch(io) { failWhenOverdue(session) }
            val connection = connect(session, password, privateKey)
            deadline.cancel()
            if (connection == null) return@launch
            ensureActive()
            session.touch(clock())
            if (transition(session, CONNECTING_ONLY, SessionStatus.CONNECTED)) {
                launch(io) { writeOutbox(session, connection) }
                launch(io) {
                    var applied = session.openedSize
                    for (size in session.resizes) {
                        if (size != applied) connection.resize(size.cols, size.rows)
                        applied = size
                    }
                }
            }
            try {
                onConnected()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Failing to save the password, for example, must not end a working session.
            }
        }
        keepAlive.start()
        return session.id
    }

    /** Android may refuse the service if the app has just left the screen. Call this when it is back. */
    fun resumeKeepAlive() {
        if (infos.value.any { it.isActive }) keepAlive.start()
    }

    fun sendText(id: String, text: String) = send(id, text.toByteArray(Charsets.UTF_8))

    /** Takes ownership of [bytes], which may hold a password, and wipes them once written or dropped. */
    fun send(id: String, bytes: ByteArray) {
        val s = synchronized(sessions) { sessions[id] }
        if (s == null) {
            bytes.fill(0)
            return
        }
        s.touch(clock())
        synchronized(s.terminal) { s.terminal.userHasTyped = true }
        if (!s.outbox.trySend(Outgoing(bytes, reply = false)).isSuccess) bytes.fill(0)
    }

    fun bracketedPaste(id: String): Boolean {
        val s = synchronized(sessions) { sessions[id] } ?: return false
        return synchronized(s.terminal) { s.terminal.bracketedPaste }
    }

    fun applicationCursorKeys(id: String): Boolean {
        val s = synchronized(sessions) { sessions[id] } ?: return false
        return synchronized(s.terminal) { s.terminal.applicationCursorKeys }
    }

    /**
     * Only the latest size matters, so requests made while one is being applied are merged. Ended sessions are
     * resized too.
     */
    fun resize(id: String, cols: Int, rows: Int) {
        val s = synchronized(sessions) { sessions[id] } ?: return
        val size = PtySize(cols, rows)
        lastSize = size
        // The terminal first, so a shell waiting for this size never writes to one of another size.
        synchronized(s.terminal) { s.terminal.resize(cols, rows) }
        publishNow(s)
        s.size.value = size
        s.resizes.trySend(size)
    }

    fun close(id: String) {
        val s = synchronized(sessions) { sessions.remove(id) } ?: return
        s.closedLocally.set(true)
        cancelPrompts(id)
        s.job?.cancel()
        stop(s)
        s.connection?.let { c -> scope.launch(io) { c.close() } }
        if (_currentId.value == id) {
            _currentId.value = synchronized(sessions) { sessions.keys.lastOrNull() }
        }
        publish()
    }

    fun closeAll() {
        val ids = synchronized(sessions) {
            epoch++
            sessions.keys.toList()
        }
        ids.forEach(::close)
    }

    fun closeHost(hostId: String) =
        synchronized(sessions) { sessions.values.filter { it.host.id == hostId }.map { it.id } }.forEach(::close)

    fun disconnect(id: String, notice: String) {
        val s = synchronized(sessions) { sessions[id] } ?: return
        s.closedLocally.set(true)
        if (!transition(s, ACTIVE, SessionStatus.DISCONNECTED)) return
        synchronized(s.terminal) { s.terminal.appendNotice(notice) }
        stop(s)
        s.connection?.let { c -> scope.launch(io) { c.close() } }
    }

    fun idleSessions(idleMillis: Long): List<String> {
        val now = clock()
        return synchronized(sessions) {
            sessions.values.filter { it.status == SessionStatus.CONNECTED && now - it.lastActivity >= idleMillis }
                .map { it.id }
        }
    }

    /** Returns null on failure and marks the tab failed, unless it was closed. */
    private suspend fun connect(session: Session, password: CharArray?, privateKey: ByteArray?): SshConnection? {
        var connection: SshConnection? = null
        try {
            val c = client.create(
                ConnectRequest(session.host.hostname, session.host.port, session.host.username, password, privateKey) {
                    ptySize(session)
                },
                promptsFor(session),
                listenerFor(session),
            )
            connection = c
            session.connection = c
            withContext(io) { c.open() }
            return c
        } catch (e: CancellationException) {
            connection?.let { closeOffMain(it) }
            throw e
        } catch (e: Throwable) {
            // Errors too: running out of memory must end only this session, not the app.
            if (!session.closedLocally.get()) transition(session, CONNECTING_ONLY, SessionStatus.FAILED, ConnectError.from(e))
            stop(session)
            connection?.let { closeOffMain(it) }
            return null
        } finally {
            password?.fill('\u0000')
            privateKey?.fill(0)
        }
    }

    /** JSch only limits each read, so a server could keep a session connecting forever. */
    private suspend fun failWhenOverdue(session: Session) {
        var left = CONNECT_LIMIT_S
        while (left > 0) {
            delay(1_000)
            if (_prompts.value.none { it.sessionId == session.id }) left--
        }
        if (!transition(session, CONNECTING_ONLY, SessionStatus.FAILED, ConnectError.Timeout)) return
        stop(session)
        session.connection?.close()
    }

    /** A quick login can finish before the terminal's first layout, so this waits briefly for it. */
    private fun ptySize(session: Session): PtySize? {
        val size = runBlocking { withTimeoutOrNull(SIZE_WAIT_MS) { session.size.filterNotNull().first() } } ?: lastSize
        session.openedSize = size
        return size
    }

    // JSch writes to the socket while closing, which Android forbids on the main thread.
    private suspend fun closeOffMain(connection: SshConnection) = withContext(NonCancellable + io) { connection.close() }

    private suspend fun writeOutbox(session: Session, connection: SshConnection) {
        for (out in session.outbox) {
            try {
                connection.send(out.bytes)
            } finally {
                out.bytes.fill(0)
                if (out.reply) session.pendingReplies.decrementAndGet()
            }
        }
    }

    private fun promptsFor(session: Session) = object : PromptHandler {
        override suspend fun confirmHostKey(prompt: HostKeyPrompt): Boolean {
            val p = PendingPrompt.HostKey(session.id, session.host.label, prompt)
            return ask(session, p) { p.answer.await() }
        }

        override suspend fun answer(prompt: AuthPrompt): String? {
            val p = PendingPrompt.Auth(session.id, session.host.label, prompt)
            return ask(session, p) { p.answer.await() }
        }
    }

    private suspend fun <T> ask(session: Session, prompt: PendingPrompt, await: suspend () -> T): T {
        _prompts.update { it + prompt }
        // close() may have cleared this session's prompts just before this one was added.
        if (session.closedLocally.get()) dismiss(prompt)
        try {
            return await()
        } finally {
            _prompts.update { list -> list.filterNot { it === prompt } }
        }
    }

    private fun cancelPrompts(sessionId: String) {
        _prompts.value.filter { it.sessionId == sessionId }.forEach(::dismiss)
    }

    private fun dismiss(prompt: PendingPrompt) {
        when (prompt) {
            is PendingPrompt.HostKey -> prompt.answer.complete(false)
            is PendingPrompt.Auth -> prompt.answer.complete(null)
        }
    }

    private fun listenerFor(session: Session) = object : SshConnection.Listener {
        override fun onOutput(text: String) {
            synchronized(session.terminal) { session.terminal.feed(text) }
            session.touch(clock())
            // stop() may have closed the signal after this chunk was received. Don't leave that terminal
            // mutation invisible just because the publisher already took its final snapshot.
            if (session.outputReady.trySend(Unit).isFailure) publishNow(session)
        }

        override fun onShellOpened() {
            session.answering = true
        }

        override fun onClosed(lost: Boolean) {
            if (session.closedLocally.get()) return
            // ACTIVE because a shell can exit before open() has returned.
            val error = if (lost) ConnectError.ConnectionLost else null
            if (!transition(session, ACTIVE, SessionStatus.DISCONNECTED, error)) return
            synchronized(session.terminal) { session.terminal.appendNotice(closedNotice(lost)) }
            stop(session)
        }
    }

    /** Called under the session's terminal lock, which also guards [Session.lastBell]. */
    private fun ring(session: Session) {
        val now = clock()
        if (session.lastBell?.let { now - it in 0 until BELL_INTERVAL_MS } == true) return
        session.lastBell = now
        _bells.tryEmit(session.id)
    }

    // Output can arrive in thousands of small chunks, so publish at most about once a frame.
    private suspend fun publishOutput(session: Session) {
        while (session.outputReady.receiveCatching().isSuccess) {
            publishNow(session)
            delay(OUTPUT_FRAME_MS)
        }
        publishNow(session)
    }

    // Under the lock, or an older snapshot could replace a newer one.
    private fun publishNow(session: Session) {
        synchronized(session.terminal) { session.screen.value = session.terminal.snapshot() }
    }

    /** Wipes queued input and lets the screen get a final update. */
    private fun stop(session: Session) {
        session.outbox.cancel()
        session.resizes.cancel()
        session.outputReady.close()
    }

    /** Does nothing and returns false if [session] isn't in one of [from]. */
    private fun transition(
        session: Session,
        from: Set<SessionStatus>,
        status: SessionStatus,
        error: ConnectError? = null,
    ): Boolean {
        synchronized(sessions) {
            if (session.status !in from) return false
            session.status = status
            session.error = error
            publish()
        }
        return true
    }

    private fun publish() {
        synchronized(sessions) {
            _infos.value = sessions.values.map { SessionInfo(it.id, it.host, it.status, it.error) }
        }
    }

    /** Typed input, or a [reply] to a terminal query. */
    private class Outgoing(val bytes: ByteArray, val reply: Boolean)

    private class Session(val id: String, val host: Host, size: PtySize?, onBell: (Session) -> Unit) {
        /** Anything dropped unsent is wiped, as it may hold a password. */
        val outbox = Channel<Outgoing>(Channel.UNLIMITED) { it.bytes.fill(0) }

        /** Set once the shell is open. A reply to a query in a login banner would reach the shell as typed input. */
        @Volatile var answering = false

        /** Queued replies. Capped, so a server that stops reading can't fill memory. */
        val pendingReplies = AtomicInteger()

        // Starts at the size the shell gets if this session isn't measured in time.
        val terminal = Terminal(
            cols = size?.cols ?: Terminal.DEFAULT_COLS,
            rows = size?.rows ?: Terminal.DEFAULT_ROWS,
            reply = ::answer,
            bell = { onBell(this) },
        )
        val screen = MutableStateFlow(ScreenSnapshot.EMPTY)

        val size = MutableStateFlow<PtySize?>(null)

        @Volatile var openedSize: PtySize? = null
        val resizes = Channel<PtySize>(Channel.CONFLATED)
        val outputReady = Channel<Unit>(Channel.CONFLATED)

        /** Closed by the app and not by the server. */
        val closedLocally = AtomicBoolean(false)

        var status = SessionStatus.CONNECTING
        var error: ConnectError? = null

        @Volatile var connection: SshConnection? = null

        @Volatile var job: Job? = null

        @Volatile var lastActivity = 0L

        var lastBell: Long? = null

        fun touch(now: Long) {
            lastActivity = now
        }

        /** Runs under the terminal lock, so it must not block. Not user activity, so it doesn't reset the idle timeout. */
        private fun answer(text: String) {
            if (!answering) return
            if (pendingReplies.incrementAndGet() > MAX_PENDING_REPLIES ||
                !outbox.trySend(Outgoing(text.toByteArray(Charsets.US_ASCII), reply = true)).isSuccess
            ) {
                pendingReplies.decrementAndGet()
            }
        }
    }

    private companion object {
        const val OUTPUT_FRAME_MS = 16L
        const val MAX_PENDING_REPLIES = 16
        const val BELL_INTERVAL_MS = 1_000L
        const val CONNECT_LIMIT_S = 60

        /** Long enough for the terminal screen to open and lay out. */
        const val SIZE_WAIT_MS = 1_000L
        val CONNECTING_ONLY = setOf(SessionStatus.CONNECTING)
        val ACTIVE = setOf(SessionStatus.CONNECTING, SessionStatus.CONNECTED)
    }
}
