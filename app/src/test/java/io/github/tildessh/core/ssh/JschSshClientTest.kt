package io.github.tildessh.core.ssh

import com.jcraft.jsch.Cipher
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Logger
import com.jcraft.jsch.jce.AES256GCM
import io.github.tildessh.core.hostkeys.KnownHostsStore
import io.github.tildessh.session.ConnectError
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class JschSshClientTest {
    @get:Rule val tmp = TemporaryFolder()

    private val knownHosts by lazy { KnownHostsStore(tmp.root.resolve("known_hosts")) }
    private val questions: MutableList<Any> = Collections.synchronizedList(mutableListOf())
    private val output = StringBuffer()
    private val closed: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())
    private val uncaught: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())

    @Volatile private var trust = true

    /** Null cancels. */
    @Volatile private var typed: String? = "typed"

    @Volatile private var question: AuthPrompt? = null

    @Volatile private var shellOpen = false
    private val servers = mutableListOf<TestSshServer>()

    private val prompts = object : PromptHandler {
        override suspend fun confirmHostKey(prompt: HostKeyPrompt): Boolean {
            questions += prompt
            return trust
        }

        override suspend fun answer(prompt: AuthPrompt): String? {
            question = prompt
            questions += prompt.prompt
            return typed
        }
    }

    private val listener = object : SshConnection.Listener {
        override fun onOutput(text: String) {
            output.append(text)
        }

        override fun onShellOpened() {
            shellOpen = true
        }

        override fun onClosed(lost: Boolean) {
            closed += lost
        }
    }

    /** On Android an uncaught error ends the app. */
    @Before fun setUp() = Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }

    @After fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(null)
        servers.forEach { it.close() }
        assertEquals(emptyList<Throwable>(), uncaught)
    }

    private fun server(port: Int = 0, script: Peer.() -> Unit) = TestSshServer(port, script).also { servers += it }

    private fun connection(server: TestSshServer, password: String? = null, key: ByteArray? = null) = JschSshClient(knownHosts).create(
        ConnectRequest("127.0.0.1", server.port, "me", password?.toCharArray(), key) { PtySize(80, 24) },
        prompts,
        listener,
    )

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            assertTrue("Timed out waiting: $what", System.nanoTime() < end)
            Thread.sleep(10)
        }
    }

    private fun sshThreads() = Thread.getAllStackTraces().keys.filter { it.name == "ssh-read" || it.name.startsWith("Connect thread") }

    @Test fun logsInWithThePolicyAndTheSavedPassword() {
        lateinit var offered: List<String>
        lateinit var password: String
        val server = server {
            version()
            offered = exchangeKeys()
            acceptService()
            assertEquals("none", attempt().first)
            refuse("password,keyboard-interactive")
            password = attempt().second.run {
                get()
                text()
            }
            acceptLogin()
            openShell()
            print("$ ")
            assertEquals("ls\r", typed())
        }
        val connection = connection(server, "saved")
        connection.open()
        assertTrue(shellOpen)
        assertEquals("curve25519-sha256", connection.keyExchange)
        connection.send("ls\r".toByteArray())
        waitUntil("the command to arrive") { server.ended != null }
        server.ended!!.getOrThrow()
        waitUntil("the prompt") { output.toString() == "$ " }
        connection.close()

        assertEquals("saved", password)
        assertEquals(CryptoPolicy.KEX, offered[0].split(',') - setOf("ext-info-c", "kex-strict-c-v00@openssh.com"))
        assertEquals(CryptoPolicy.HOST_KEYS, offered[1].split(','))
        for (i in 2..3) assertEquals(CryptoPolicy.CIPHERS, offered[i].split(','))
        for (i in 4..5) assertEquals(CryptoPolicy.MACS, offered[i].split(','))
        for (i in 6..7) assertEquals("none", offered[i])
        assertEquals("ssh-ed25519", (questions.single() as HostKeyPrompt).keyType)
        assertEquals("ssh-ed25519", knownHosts.list().single().type)
    }

    /** RSA keys are called ssh-rsa but must sign with SHA-2. */
    @Test fun logsInWithAKey() {
        for ((type, algorithm) in listOf(KeyPair.ED25519 to "ssh-ed25519", KeyPair.RSA to "rsa-sha2-512")) {
            val pair = if (type == KeyPair.RSA) KeyPair.genKeyPair(JSch(), type, 2048) else KeyPair.genKeyPair(JSch(), type)
            val key = ByteArrayOutputStream().also { pair.writeOpenSSHv1PrivateKey(it, null) }.toByteArray()
            var used: Pair<String, String>? = null
            var signed = false
            val server = server {
                greet()
                attempt()
                refuse("publickey")
                val (method, request) = attempt()
                signed = request.get().toInt() == 1
                val offered = request.text()
                used = method to offered
                // JSch can ask first whether the key would be accepted.
                if (!signed) {
                    send(Message(60).string(offered).string(pair.publicKeyBlob))
                    val again = attempt().second
                    signed = again.get().toInt() == 1
                    used = method to again.text()
                }
                acceptLogin()
                openShell()
            }
            connection(server, key = key).run {
                open()
                close()
            }
            assertEquals("publickey" to algorithm, used)
            assertTrue(signed)
        }
    }

    @Test fun refusedKeyCanFallBackToATypedPassword() {
        val pair = KeyPair.genKeyPair(JSch(), KeyPair.ED25519)
        val key = ByteArrayOutputStream().also { pair.writeOpenSSHv1PrivateKey(it, null) }.toByteArray()
        pair.dispose()
        var password: String? = null
        val server = server {
            greet()
            attempt()
            refuse("publickey,password")
            while (password == null) {
                val (method, request) = attempt()
                when (method) {
                    "publickey" -> refuse("publickey,password")
                    "password" -> {
                        password = request.run { get(); text() }
                        acceptLogin()
                    }
                    else -> error("Unexpected authentication method: $method")
                }
            }
            openShell()
        }

        connection(server, key = key).run {
            open()
            close()
        }

        assertEquals("typed", password)
        assertTrue(question?.prompt?.contains("password", ignoreCase = true) == true)
    }

    @Test fun cancellingDirectPasswordDoesNotTryKeyboardInteractive() {
        typed = null
        val server = server {
            greet()
            attempt()
            refuse("password,keyboard-interactive")
            if (attempt().first == "keyboard-interactive") ask("Code:")
        }

        val e = assertThrows(Exception::class.java) { connection(server).open() }

        assertEquals(ConnectError.AuthFailed, ConnectError.from(e))
        assertEquals("Authentication questions after cancellation", 1, questions.drop(1).size)
    }

    @Test fun refusedHostKeyEndsTheLogin() {
        trust = false
        val server = server {
            greet()
        }
        assertThrows(Exception::class.java) { connection(server, "saved").open() }
        assertEquals(1, questions.size)
        waitUntil("the server to notice") { server.ended != null }
        assertTrue(server.ended!!.isFailure)
        assertTrue(knownHosts.list().isEmpty())
    }

    /** Only the first hidden password prompt gets it. */
    @Test fun savedPasswordIsSentOnce() {
        val answers = mutableListOf<List<String>>()
        val server = server {
            greet()
            attempt()
            refuse("keyboard-interactive")
            attempt()
            answers += ask("Password: ", echo = true)
            answers += ask("One time password: ")
            answers += ask("Password: ", instruction = "Welcome")
            answers += ask("Password: ", instruction = "Try again")
            acceptLogin()
            openShell()
        }
        connection(server, "saved").run {
            open()
            close()
        }
        assertEquals(listOf("typed", "typed", "saved", "typed"), answers.flatten())
        assertEquals(listOf("Password:", "One time password:", "Password:"), questions.drop(1))
        assertEquals("Welcome\r\n", output.toString())
    }

    /** JSch would send empty answers, and the server could go on asking. */
    @Test fun cancellingAQuestionEndsTheLogin() {
        typed = null
        val server = server {
            greet()
            attempt()
            refuse("keyboard-interactive")
            attempt()
            repeat(3) { ask("Code: ") }
        }
        val e = assertThrows(Exception::class.java) { connection(server).open() }
        assertEquals(ConnectError.AuthFailed, ConnectError.from(e))
        assertEquals(listOf("Code:"), questions.drop(1))
    }

    @Test fun questionsArePlainTextOfALimitedLength() {
        val server = server {
            greet()
            attempt()
            refuse("keyboard-interactive")
            attempt()
            ask("\u202ECode\u0007 " + "x".repeat(100_000), instruction = "Choose:\r\n\r\n 1.\tPush\u202E to phone\r\n")
            acceptLogin()
            openShell()
        }
        connection(server).run {
            open()
            close()
        }
        assertEquals(("Code " + "x".repeat(1_000)).take(1_000) + "…", question?.prompt)
        assertEquals("Choose:\n\n1. Push to phone", question?.instruction)
    }

    @Test fun messageWithoutAQuestionIsShown() {
        var answers: List<String>? = null
        val server = server {
            greet()
            attempt()
            refuse("keyboard-interactive")
            attempt()
            answers = ask(instruction = "Account locked")
            refuse("keyboard-interactive")
        }
        assertThrows(Exception::class.java) { connection(server).open() }
        assertEquals("Account locked\r\n", output.toString())
        assertEquals(emptyList<String>(), answers)
    }

    @Test fun hugePacketSizeIsHarmless() {
        var typed = ""
        val server = server {
            greet()
            attempt()
            acceptLogin()
            openShell(maxPacket = Int.MAX_VALUE)
            typed = typed()
        }
        val connection = connection(server)
        connection.open()
        connection.send("a".toByteArray())
        waitUntil("the key to arrive") { typed == "a" }
        connection.close()
    }

    /** JSch starts a thread for each of these, and they pile up when the server stops reading. */
    @Test fun channelOpenedByTheServerEndsTheSession() {
        val server = server {
            letIn()
            repeat(100) { openForwarded() }
            waitForEnd()
        }
        connection(server).open()
        waitUntil("the session to end") { closed.isNotEmpty() }
        assertEquals(listOf(true), closed)
    }

    /** With the longer MACs of the new keys nothing fits in a packet, and JSch would try forever. */
    @Test fun packetsTooSmallForTheRenewedKeysEndTheSession() {
        val server = server {
            letIn(maxPacket = 111)
            assertEquals("a", typed())
            exchangeKeys(cipher = "aes256-ctr", mac = "hmac-sha2-512")
            print("renewed")
            waitForEnd()
        }
        val connection = connection(server)
        connection.open()
        connection.send("a".toByteArray())
        waitUntil("the new keys") { output.toString() == "renewed" }
        val writer = thread(isDaemon = true) { connection.send("b".toByteArray()) }
        writer.join(5_000)
        assertFalse("send() is stuck", writer.isAlive)
        assertEquals(listOf(true), closed)
    }

    /** Fails on JSch's reading thread, then on the one that sends. */
    @Test fun anErrorEndsOnlyTheSession() {
        val cipher = "aes256-gcm@openssh.com"
        val original = JSch.getConfig(cipher)
        JSch.setConfig(cipher, FailingCipher::class.java.name)
        try {
            for (mode in listOf(Cipher.DECRYPT_MODE, Cipher.ENCRYPT_MODE)) {
                closed.clear()
                val server = server {
                    letIn()
                    assertEquals("a", typed())
                    FailingCipher.failing = mode
                    print("b")
                    waitForEnd()
                }
                val connection = connection(server)
                connection.open()
                connection.send("a".toByteArray())
                waitUntil("the cipher to fail") { FailingCipher.failing == mode }
                if (mode == Cipher.ENCRYPT_MODE) connection.send("c".toByteArray())
                waitUntil("the session to end") { closed.isNotEmpty() }
                assertEquals(listOf(true), closed)
                FailingCipher.failing = null
            }
        } finally {
            FailingCipher.failing = null
            JSch.setConfig(cipher, original)
        }
    }

    /** JSch would allocate that much before the user is asked about the key. */
    @Test fun logsInToAServerWithAnRsaKey() {
        val rsa = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 2048)
        for (algorithm in listOf("rsa-sha2-256", "rsa-sha2-512")) {
            val server = server {
                version()
                exchangeKeys(rsa.publicKeyBlob, algorithm) { rsa.getSignature(it, algorithm) }
                acceptService()
                attempt()
                acceptLogin()
                openShell()
            }
            connection(server).run {
                open()
                close()
            }
        }
        assertEquals(listOf("ssh-rsa", "ssh-rsa"), knownHosts.list().map { it.type })
    }

    @Test fun signatureOfAnImpossibleLengthIsRefused() {
        val rsa = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 2048)
        val keys = mapOf("ssh-ed25519" to Peer.ed25519, "rsa-sha2-256" to rsa, "rsa-sha2-512" to rsa)
        for ((algorithm, key) in keys) {
            val server = server {
                version()
                exchangeKeys(key.publicKeyBlob, algorithm) { impossibleSignature(algorithm) }
            }
            val e = assertThrows(algorithm, Exception::class.java) { connection(server).open() }
            assertTrue(e.toString(), "verify: false" in e.toString())
        }
        assertTrue(questions.isEmpty())
    }

    @Test fun hugeHostKeyIsRefused() {
        val key = Message().string("ssh-rsa").string(byteArrayOf(3)).string(ByteArray(5_000) { 1 }).toByteArray()
        val server = server {
            version()
            exchangeKeys(key, "rsa-sha2-512") { impossibleSignature("rsa-sha2-512") }
        }
        val e = assertThrows(Exception::class.java) { connection(server).open() }
        assertEquals(ConnectError.HostKeyTooBig, ConnectError.from(e))
        assertTrue(questions.isEmpty())
    }

    /** The keys are renewed on JSch's own thread. */
    @Test fun signatureOfAnImpossibleLengthInALaterKeyExchangeEndsTheSession() {
        val server = server {
            letIn()
            exchangeKeys()
            print("still here")
            exchangeKeys { impossibleSignature("ssh-ed25519") }
        }
        connection(server).open()
        waitUntil("the session to end") { closed.isNotEmpty() }
        assertEquals("still here", output.toString())
        assertEquals(listOf(true), closed)
    }

    private fun impossibleSignature(algorithm: String) = Message().string(algorithm).int(Int.MAX_VALUE).raw(ByteArray(64)).toByteArray()

    /** DSA keys and ssh-rsa signatures weren't offered. Checking a DSA signature can be made to take minutes. */
    @Test fun hostKeyAndSignatureMustBeWhatWasAgreedOn() {
        val dsa = KeyPair.genKeyPair(JSch(), KeyPair.DSA, 1024)
        val rsa = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 2048)
        val scripts = listOf<Peer.() -> Unit>(
            { exchangeKeys(dsa.publicKeyBlob, "ssh-ed25519") { dsa.getSignature(it) } },
            { exchangeKeys(rsa.publicKeyBlob, "rsa-sha2-512") { rsa.getSignature(it, "ssh-rsa") } },
        )
        for (script in scripts) {
            val server = server {
                version()
                script()
            }
            val e = assertThrows(Exception::class.java) { connection(server, "saved").open() }
            assertTrue(e.toString(), "does not match negotiated" in e.toString())
        }
        assertTrue(questions.isEmpty())
    }

    /** JSch can't stop before it has a connection, and with a known host key no prompt gets in the way. */
    @Test fun closingBeforeTheServerAnswersStopsTheLogin() {
        val attempts = mutableListOf<String>()
        val script: Peer.() -> Unit = {
            greet()
            attempts += attempt().first
            acceptLogin()
            openShell()
        }
        val port = server(script = script).run {
            connection(this).run {
                open()
                close()
            }
            close()
            port
        }
        assertEquals(1, attempts.size)

        val connection = connection(server(port, script), "saved")
        JSch.setLogger(object : Logger {
            override fun isEnabled(level: Int) = true

            override fun log(level: Int, message: String) {
                if (message.startsWith("Connecting to")) connection.close()
            }
        })
        try {
            assertThrows(Exception::class.java) { connection.open() }
        } finally {
            JSch.setLogger(null)
        }
        assertEquals(1, attempts.size)
    }

    @Test fun closeWorksWhenTheServerHasStoppedReading() {
        val read = CountDownLatch(1)
        val server = server {
            letIn()
            read.await(20, TimeUnit.SECONDS)
            waitForEnd()
        }
        val connection = connection(server)
        connection.open()
        val writing = java.util.concurrent.atomic.AtomicBoolean(true)
        val chunk = ByteArray(16_384)
        val writer = Thread { while (writing.get()) connection.send(chunk) }.apply { start() }
        waitUntil("the writer to get stuck") { writer.isAlive && writer.state != Thread.State.RUNNABLE && writer.isStuck() }

        val closer = Thread { connection.close() }.apply { start() }
        closer.join(5_000)
        assertFalse("close() is stuck", closer.isAlive)
        writing.set(false)
        waitUntil("the threads to end") { sshThreads().isEmpty() && !writer.isAlive }
        assertEquals(listOf(false), closed)
        read.countDown()
    }

    private fun Thread.isStuck(): Boolean {
        val before = stackTrace.toList()
        Thread.sleep(300)
        return before == stackTrace.toList()
    }
}

/** JSch creates it by name. */
internal class FailingCipher : AES256GCM() {
    private var mode = 0

    override fun init(mode: Int, key: ByteArray, iv: ByteArray) {
        this.mode = mode
        super.init(mode, key, iv)
    }

    override fun updateAAD(data: ByteArray, start: Int, length: Int) {
        if (mode == failing) throw OutOfMemoryError("for the test")
        super.updateAAD(data, start, length)
    }

    companion object {
        @Volatile var failing: Int? = null
    }
}
