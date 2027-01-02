package io.github.tildessh.core.ssh

import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import io.github.tildessh.core.hostkeys.HostKeyVerifier
import io.github.tildessh.core.hostkeys.KnownHostsStore
import kotlinx.coroutines.runBlocking
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class JschSshClient(private val knownHosts: KnownHostsStore) : SshClient {
    override fun create(
        request: ConnectRequest,
        prompts: PromptHandler,
        listener: SshConnection.Listener,
    ): SshConnection = JschConnection(knownHosts, request, prompts, listener)
}

class ConnectionCancelledException : Exception("Connection cancelled")

/** Both prompt-driven methods are allowed, so refused credentials can be replaced by the user. */
internal fun authMethods(hasKey: Boolean, hasPassword: Boolean): String = listOfNotNull(
    "publickey".takeIf { hasKey },
    "password",
    "keyboard-interactive",
).joinToString(",")

private val PASSWORD_PROMPT = Regex("""(\S+'s )?password( for \S+)?\s*:?""", RegexOption.IGNORE_CASE)

/**
 * Whether the saved password may answer [prompt]. Matches only the usual wordings, so that it is never
 * sent as a one-time code or new password. Anything else goes to the user.
 */
internal fun looksLikePassword(prompt: String) = PASSWORD_PROMPT.matches(prompt.trim())

/**
 * Whether a shell channel ended without an exit status or signal. The output stream can end before the
 * exit status arrives, so this waits up to [waitMs] for the channel to close, which always comes last.
 */
internal fun droppedBeforeExit(closed: () -> Boolean, exited: () -> Boolean, waitMs: Long = CLOSE_WAIT_MS): Boolean {
    val deadline = System.nanoTime() + waitMs * 1_000_000
    while (!closed() && System.nanoTime() < deadline) Thread.sleep(CLOSE_POLL_MS)
    return !exited()
}

private const val TERMINAL_TYPE = "xterm-256color"

/** Blocks until [input] ends. The reader keeps UTF-8 characters that are split over reads whole. */
internal fun readText(input: InputStream, onText: (String) -> Unit) {
    val reader = InputStreamReader(input, Charsets.UTF_8)
    val buf = CharArray(BUFFER_SIZE)
    while (true) {
        val n = reader.read(buf)
        if (n < 0) return
        if (n > 0) onText(String(buf, 0, n))
    }
}

/** Many login messages use bare line feeds, which don't return the cursor to the first column. */
internal fun messageLines(message: String): String = message.replace("\r\n", "\n").replace("\n", "\r\n") + "\r\n"

private const val BUFFER_SIZE = 8 * 1024
private const val CLOSE_WAIT_MS = 2_000L
private const val CLOSE_POLL_MS = 10L

private class JschConnection(
    private val knownHosts: KnownHostsStore,
    private val request: ConnectRequest,
    private val prompts: PromptHandler,
    private val listener: SshConnection.Listener,
) : SshConnection {
    private val closed = AtomicBoolean(false)

    /** Lets [close] interrupt JSch while it waits for the network. */
    @Volatile private var socket: Socket? = null

    @Volatile private var session: Session? = null

    @Volatile private var channel: ChannelShell? = null

    @Volatile private var hostKeyRejected = false

    override fun open() {
        val jsch = JSch()
        jsch.hostKeyRepository = HostKeyVerifier(knownHosts) { prompt ->
            (!closed.get() && runBlocking { prompts.confirmHostKey(prompt) }).also { hostKeyRejected = !it }
        }
        val s = jsch.getSession(request.username, request.hostname, request.port)
        session = s
        CryptoPolicy.sessionConfig.forEach { (k, v) -> s.setConfig(k, v) }
        s.setConfig("PreferredAuthentications", authMethods(request.privateKey != null, request.password != null))
        // Never Session.setPassword: JSch would then answer any lone "...password:" prompt itself, including
        // ones for one-time and new passwords.
        s.userInfo = Prompts()
        s.serverAliveInterval = KEEPALIVE_MS
        s.serverAliveCountMax = KEEPALIVE_MAX_MISSED
        s.setSocketFactory(Sockets())
        // JSch reads on one thread, and would start another for each channel the server opens, without limit.
        // Refusing those ends the session. The handler is for errors such as running out of memory.
        val started = AtomicBoolean()
        s.setThreadFactory { task ->
            check(started.compareAndSet(false, true)) { "The server opened a channel of its own" }
            Thread(task).apply { setUncaughtExceptionHandler { _, _ -> close(lost = !closed.get()) } }
        }

        try {
            request.privateKey?.let { jsch.addIdentity("key", it, null, null) }
            checkOpen()
            s.connect(TIMEOUT_MS)
        } finally {
            // Drops JSch's decrypted copy of the key.
            runCatching { jsch.removeAllIdentity() }
        }
        val size = request.ptySize()
        checkOpen()

        val ch = s.openChannel("shell") as ChannelShell
        channel = ch
        ch.setPtyType(TERMINAL_TYPE)
        size?.let { ch.setPtySize(it.cols, it.rows, 0, 0) }
        val input = ch.inputStream
        ch.connect(TIMEOUT_MS)
        checkOpen()

        listener.onShellOpened()
        Thread({ pump(input) }, "ssh-read").apply { isDaemon = true }.start()
    }

    // "x@openssh.com" is the same method as "x", from before it was standardized.
    override val keyExchange get() = session?.kexAlgorithm?.substringBefore('@')

    override fun send(bytes: ByteArray) {
        try {
            // A new stream each time, because only its first write checks for room in a packet. If a rekey by
            // the server leaves none, JSch would loop forever.
            channel?.outputStream?.apply {
                write(bytes)
                flush()
            }
        } catch (_: Throwable) {
            // Also happens when the shell has exited and the server closed the channel.
            close(lost = !closed.get() && dropped())
        }
    }

    override fun resize(cols: Int, rows: Int) {
        runCatching { channel?.setPtySize(cols, rows, 0, 0) }
    }

    override fun close() = close(lost = false)

    /**
     * Closes the socket first: JSch's disconnect writes to it, which blocks if the server doesn't read.
     * That makes other threads fail and call this too, so only the first call reports how it ended.
     */
    private fun close(lost: Boolean) {
        val first = closed.compareAndSet(false, true)
        runCatching { socket?.close() }
        if (first && channel != null) listener.onClosed(lost)
        runCatching { channel?.disconnect() }
        runCatching { session?.disconnect() }
    }

    private inner class Sockets : SocketFactory {
        override fun createSocket(host: String, port: Int): Socket {
            val created = Socket()
            socket = created
            try {
                // close() may have run before the socket was set. After this check it can close it.
                checkOpen()
                created.connect(InetSocketAddress(host, port), TIMEOUT_MS)
                return created
            } catch (error: Throwable) {
                runCatching { created.close() }
                throw error
            }
        }

        override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()

        override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
    }

    private fun checkOpen() {
        if (closed.get()) throw ConnectionCancelledException()
    }

    private fun pump(input: InputStream) {
        try {
            readText(input, listener::onOutput)
        } catch (_: Throwable) {
        } finally {
            close(lost = !closed.get() && dropped())
        }
    }

    private fun dropped(): Boolean {
        val ch = channel ?: return true
        return droppedBeforeExit(
            closed = { ch.isClosed || session?.isConnected != true },
            exited = { ch.exitStatus != -1 || ch.exitSignal != null },
        )
    }

    private inner class Prompts : UserInfo, UIKeyboardInteractive {
        /** Being asked again means the saved password was refused, so it is sent only once. */
        private var passwordSent = false

        /** A password typed for this exact JSch request, never an automatic response to another prompt. */
        private var promptedPassword: String? = null

        override fun promptPassword(message: String?): Boolean {
            if (closed.get()) return false
            if (request.password != null && !passwordSent) return true
            val question = AuthPrompt("", "", plainLines(message ?: "Password:"), echo = false)
            promptedPassword = runBlocking { prompts.answer(question) } ?: throw JSchException("Auth cancel")
            return !closed.get()
        }

        override fun getPassword(): String? {
            passwordSent = true
            promptedPassword?.let {
                promptedPassword = null
                return it
            }
            return request.password?.let { String(it) }
        }

        override fun getPassphrase(): String? = null

        override fun promptPassphrase(message: String?) = false

        // HostKeyVerifier decides about host keys. Refuse any other question.
        override fun promptYesNo(message: String?) = false

        override fun showMessage(message: String?) {
            // JSch adds its own warning after a rejected host key. The dialog already covered it.
            if (hostKeyRejected) return
            message?.takeIf { it.isNotBlank() }?.let { listener.onOutput(messageLines(it)) }
        }

        override fun promptKeyboardInteractive(
            destination: String?,
            name: String?,
            instruction: String?,
            prompt: Array<out String>?,
            echo: BooleanArray?,
        ): Array<String>? {
            if (prompt == null || closed.get()) return null
            var asked = false
            val answers = Array(prompt.size) { i ->
                val shown = echo?.getOrNull(i) ?: true
                val password = request.password
                if (!shown && password != null && !passwordSent && looksLikePassword(prompt[i])) {
                    passwordSent = true
                    // JSch's keyboard-interactive API returns Strings, so this copy can't be wiped.
                    String(password)
                } else {
                    asked = true
                    val question = AuthPrompt(plainLines(name.orEmpty()), plainLines(instruction.orEmpty()), plainLines(prompt[i]), shown)
                    // Returning null would send empty answers, and the server could ask again.
                    runBlocking { prompts.answer(question) } ?: throw JSchException("Auth cancel")
                }
            }
            if (!asked) showMessage(listOfNotNull(name, instruction).filter { it.isNotBlank() }.joinToString("\n"))
            return answers
        }
    }

    private companion object {
        const val TIMEOUT_MS = 15_000
        // Keeps NAT from dropping idle sessions. A dead server is noticed within about 30 s.
        const val KEEPALIVE_MS = 10_000
        const val KEEPALIVE_MAX_MISSED = 2
    }
}
