package io.github.tildessh.session

import com.jcraft.jsch.JSchAlgoNegoFailException
import com.jcraft.jsch.JSchChangedHostKeyException
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.JSchSessionDisconnectException
import com.jcraft.jsch.JSchUnknownHostKeyException
import io.github.tildessh.core.hostkeys.WeakHostKeyException
import io.github.tildessh.core.ssh.HostKeyTooBigException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ConnectErrorTest {
    /** JSch's typed exceptions only have package-private constructors. */
    private fun <T : Throwable> jsch(type: Class<T>, vararg args: Any): T {
        val constructor = type.declaredConstructors.first { it.parameterCount == args.size }
        constructor.setAccessible(true)
        return type.cast(constructor.newInstance(*args))!!
    }

    @Test fun hostKeyRejectionWinsOverWordsInTheHostname() {
        val changed = jsch(JSchChangedHostKeyException::class.java, "HostKey has been changed: timeout.lan")
        val unknown = jsch(JSchUnknownHostKeyException::class.java, "reject HostKey: refused.example")
        assertEquals(ConnectError.HostKeyRejected, ConnectError.from(changed))
        assertEquals(ConnectError.HostKeyRejected, ConnectError.from(unknown))
    }

    @Test fun weakHostKey() {
        assertEquals(ConnectError.WeakHostKey, ConnectError.from(WeakHostKeyException(1024)))
    }

    @Test fun hostKeyTooBig() {
        assertEquals(ConnectError.HostKeyTooBig, ConnectError.from(HostKeyTooBigException()))
    }

    @Test fun authFailureAndCancel() {
        assertEquals(ConnectError.AuthFailed, ConnectError.from(JSchException("Auth fail for methods 'publickey,password'")))
        assertEquals(ConnectError.AuthFailed, ConnectError.from(JSchException("Auth cancel for methods 'keyboard-interactive'")))
    }

    @Test fun unknownHost() {
        val e = JSchException("java.net.UnknownHostException: nope.invalid", UnknownHostException("nope.invalid"))
        assertEquals(ConnectError.UnknownHost, ConnectError.from(e))
    }

    @Test fun timeout() {
        val e = JSchException("timeout: socket is not established", SocketTimeoutException("connect timed out"))
        assertEquals(ConnectError.Timeout, ConnectError.from(e))
    }

    @Test fun refused() {
        val cause = ConnectException("failed to connect to /192.0.2.1 (port 22): connect failed: ECONNREFUSED (Connection refused)")
        assertEquals(ConnectError.Refused, ConnectError.from(JSchException(cause.toString(), cause)))
    }

    /** Android throws a plain ConnectException for ENETUNREACH too. */
    @Test fun unreachableNetworkIsNotReportedAsRefused() {
        val cause = ConnectException("failed to connect to /192.0.2.1 (port 22): connect failed: ENETUNREACH (Network is unreachable)")
        assertEquals(ConnectError.NoNetwork, ConnectError.from(JSchException(cause.toString(), cause)))
        assertEquals(ConnectError.NoNetwork, ConnectError.from(NoRouteToHostException("No route to host")))
    }

    @Test fun algorithmsNameWhatTheServerOffers() {
        val e = jsch(JSchAlgoNegoFailException::class.java, 1, "ssh-ed25519,rsa-sha2-512", "ssh-rsa,ssh-dss")
        assertEquals(ConnectError.Algorithms("server_host_key: ssh-rsa,ssh-dss"), ConnectError.from(e))
    }

    /** Sent before the host key is checked, so anyone on the network path can forge it. */
    @Test fun serverTextIsCutToAPlainLine() {
        val text = "Bye\r\n\u202E\u0007 now " + "x".repeat(30_000)
        val disconnected = jsch(JSchSessionDisconnectException::class.java, "SSH_MSG_DISCONNECT: 11 $text en", 11, text, "en")
        val expected = ("Bye now " + "x".repeat(200)).take(200) + "…"
        assertEquals(ConnectError.Disconnected(expected), ConnectError.from(disconnected))
        val noReason = jsch(JSchSessionDisconnectException::class.java, "SSH_MSG_DISCONNECT: 11", 11, "\n", "")
        assertEquals(ConnectError.Other("SSH_MSG_DISCONNECT: 11"), ConnectError.from(noReason))
        val refused = jsch(JSchAlgoNegoFailException::class.java, 1, "ssh-ed25519", "a\n".repeat(1_000))
        assertEquals(201, (ConnectError.from(refused) as ConnectError.Algorithms).detail.length)
        assertEquals(ConnectError.Other("a b"), ConnectError.from(JSchException("a\n\n b")))
    }

    @Test fun anythingElseKeepsItsMessage() {
        assertEquals(ConnectError.Other("channel is not opened."), ConnectError.from(JSchException("channel is not opened.")))
        assertEquals(ConnectError.Other("inner"), ConnectError.from(RuntimeException(null, IllegalStateException("inner"))))
        assertEquals(ConnectError.Other("IllegalStateException"), ConnectError.from(IllegalStateException()))
    }
}
