package io.github.tildessh.core.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** Just enough of an SSH server to log in to. [script] plays one connection and may break the rules. */
internal class TestSshServer(port: Int = 0, private val script: Peer.() -> Unit) : Closeable {
    private val server = ServerSocket(port, 1, InetAddress.getLoopbackAddress())
    val port: Int = server.localPort

    @Volatile var ended: Result<Unit>? = null
        private set

    init {
        thread(isDaemon = true, name = "test-server") {
            ended = runCatching { server.accept().use { Peer(it).script() } }
        }
    }

    override fun close() = server.close()
}

internal class Message(type: Int? = null) {
    private val bytes = ByteArrayOutputStream()
    private val out = DataOutputStream(bytes)

    init {
        type?.let { out.writeByte(it) }
    }

    fun byte(value: Int) = apply { out.writeByte(value) }
    fun int(value: Int) = apply { out.writeInt(value) }
    fun raw(value: ByteArray) = apply { out.write(value) }
    fun string(value: ByteArray) = int(value.size).raw(value)
    fun string(value: String) = string(value.toByteArray())
    fun toByteArray(): ByteArray = bytes.toByteArray()
}

internal fun ByteBuffer.string() = ByteArray(int).also { get(it) }
internal fun ByteBuffer.text() = String(string())

/** Only speaks curve25519-sha256 and aes256-gcm. */
internal class Peer(socket: Socket) {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = socket.getOutputStream()
    private lateinit var clientVersion: String
    private var sessionId: ByteArray? = null
    private var toClient: Gcm? = null
    private var fromClient: Gcm? = null
    private var channel = 0

    private class Gcm(private val key: ByteArray, private val iv: ByteArray) {
        fun run(mode: Int, length: ByteArray, data: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(length)
            val counter = ByteBuffer.wrap(iv)
            counter.putLong(4, counter.getLong(4) + 1)
            return cipher.doFinal(data)
        }
    }

    fun send(message: Message) {
        val payload = message.toByteArray()
        val padding = 32 - (payload.size + if (toClient == null) 5 else 1) % 16
        val body = Message(padding).raw(payload).raw(ByteArray(padding)).toByteArray()
        val length = Message().int(body.size).toByteArray()
        output.write(length + (toClient?.run(Cipher.ENCRYPT_MODE, length, body) ?: body))
        output.flush()
    }

    private fun receive(): ByteBuffer {
        val length = ByteArray(4).also(input::readFully)
        val size = ByteBuffer.wrap(length).int
        val decrypt = fromClient
        val body = ByteArray(if (decrypt == null) size else size + 16).also(input::readFully)
            .let { decrypt?.run(Cipher.DECRYPT_MODE, length, it) ?: it }
        return ByteBuffer.wrap(body, 1, body.size - 1 - body[0]).slice()
    }

    /** Skips other messages. The type byte is already read. */
    fun expect(type: Int): ByteBuffer {
        while (true) receive().let { if (it.get().toInt() == type) return it }
    }

    fun version() {
        output.write("SSH-2.0-Test\r\n".toByteArray())
        clientVersion = generateSequence { input.read().takeIf { it >= 0 }?.toChar() }.takeWhile { it != '\n' }.joinToString("").trimEnd('\r')
    }

    /**
     * Returns what the client offered. [algorithm] is agreed on, [hostKey] and [sign] are what is presented.
     * With another [cipher] or [mac], what the client sends next can't be read.
     */
    fun exchangeKeys(
        hostKey: ByteArray = ed25519.publicKeyBlob,
        algorithm: String = "ssh-ed25519",
        cipher: String = CIPHER,
        mac: String = MAC,
        sign: (ByteArray) -> ByteArray = { ed25519.getSignature(it, "ssh-ed25519") },
    ): List<String> {
        val ours = Message(20).raw(ByteArray(16))
        listOf("curve25519-sha256", algorithm, cipher, CIPHER, mac, MAC, "none", "none", "", "").forEach(ours::string)
        send(ours.byte(0).int(0))
        val theirs = expect(20)
        val clientKeyMessage = theirs.array().copyOfRange(theirs.arrayOffset(), theirs.arrayOffset() + theirs.limit())
        theirs.position(theirs.position() + 16)
        val offered = List(8) { theirs.text() }

        val theirPoint = expect(30).string()
        val private = X25519PrivateKeyParameters(SecureRandom())
        val point = private.generatePublicKey().encoded
        val shared = ByteArray(32)
        X25519Agreement().apply { init(private) }.calculateAgreement(X25519PublicKeyParameters(theirPoint), shared, 0)
        val secret = Message().string(BigInteger(1, shared).toByteArray()).toByteArray()
        val hash = sha256(
            Message().string(clientVersion).string("SSH-2.0-Test").string(clientKeyMessage).string(ours.toByteArray())
                .string(hostKey).string(theirPoint).string(point).raw(secret).toByteArray(),
        )
        send(Message(31).string(hostKey).string(point).string(sign(hash)))

        val id = sessionId ?: hash.also { sessionId = it }
        fun key(letter: Char) = sha256(secret + hash + letter.code.toByte() + id)
        send(Message(21))
        toClient = Gcm(key('D'), key('B').copyOf(12))
        expect(21)
        fromClient = Gcm(key('C'), key('A').copyOf(12))
        return offered
    }

    fun greet() {
        version()
        exchangeKeys()
        acceptService()
    }

    fun acceptService() = send(Message(6).string(expect(5).string()))

    /** The method and the rest of the request. */
    fun attempt(): Pair<String, ByteBuffer> {
        val request = expect(50)
        request.string() // user
        request.string() // service
        return request.text() to request
    }

    fun refuse(methods: String) = send(Message(51).string(methods).byte(0))

    fun acceptLogin() = send(Message(52))

    fun ask(vararg prompts: String, instruction: String = "", echo: Boolean = false): List<String> {
        val request = Message(60).string("").string(instruction).string("").int(prompts.size)
        prompts.forEach { request.string(it).byte(if (echo) 1 else 0) }
        send(request)
        val response = expect(61)
        return List(response.int) { response.text() }
    }

    fun letIn(maxPacket: Int = 32_768) {
        greet()
        attempt()
        acceptLogin()
        openShell(maxPacket)
    }

    fun openShell(maxPacket: Int = 32_768) {
        val open = expect(90)
        open.string()
        channel = open.int
        send(Message(91).int(channel).int(0).int(1 shl 21).int(maxPacket))
        while (true) {
            val request = expect(98)
            request.int
            val name = request.text()
            if (request.get().toInt() != 0) send(Message(99).int(channel))
            if (name == "shell") return
        }
    }

    fun print(text: String) = send(Message(94).int(channel).string(text))

    /** A forwarded port that nobody asked for. */
    fun openForwarded() = send(
        Message(90).string("forwarded-tcpip").int(1).int(0).int(32_768).string("localhost").int(1).string("localhost").int(2),
    )

    fun typed(): String = expect(94).run {
        int
        text()
    }

    fun waitForEnd() {
        runCatching { while (true) receive() }
    }

    companion object {
        private const val CIPHER = "aes256-gcm@openssh.com"

        /** Negotiated, but GCM doesn't use it. */
        private const val MAC = "hmac-sha2-256"
        val ed25519: KeyPair by lazy { KeyPair.genKeyPair(JSch(), KeyPair.ED25519) }

        private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
    }
}
