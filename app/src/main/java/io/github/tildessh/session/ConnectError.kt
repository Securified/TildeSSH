package io.github.tildessh.session

import com.jcraft.jsch.JSchAlgoNegoFailException
import com.jcraft.jsch.JSchHostKeyException
import com.jcraft.jsch.JSchSessionDisconnectException
import io.github.tildessh.core.hostkeys.WeakHostKeyException
import io.github.tildessh.core.ssh.HostKeyTooBigException
import io.github.tildessh.core.ssh.plainLine
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed interface ConnectError {
    data object AuthFailed : ConnectError
    data object HostKeyRejected : ConnectError
    data object WeakHostKey : ConnectError
    data object HostKeyTooBig : ConnectError
    data object UnknownHost : ConnectError
    data object Timeout : ConnectError
    data object Refused : ConnectError
    data object NoNetwork : ConnectError

    data object ConnectionLost : ConnectError

    data class Algorithms(val detail: String) : ConnectError

    /** [reason] is the server's own text. */
    data class Disconnected(val reason: String) : ConnectError
    data class Other(val detail: String) : ConnectError

    companion object {
        /**
         * Exception types are checked before message text, because JSch's host key messages contain the hostname,
         * which could be a word like "timeout". Android reports most connect() errors as a plain ConnectException,
         * so only the message tells those apart.
         */
        fun from(e: Throwable): ConnectError {
            val chain = generateSequence(e) { it.cause }.toList()
            val message = e.message.orEmpty()
            val algorithms = chain.firstNotNullOfOrNull { it as? JSchAlgoNegoFailException }
            val disconnected = chain.firstNotNullOfOrNull { (it as? JSchSessionDisconnectException)?.description?.let(::plainLine) }.orEmpty()
            return when {
                chain.any { it is JSchHostKeyException } -> HostKeyRejected
                chain.any { it is WeakHostKeyException } -> WeakHostKey
                chain.any { it is HostKeyTooBigException } -> HostKeyTooBig
                algorithms != null -> Algorithms(plainLine("${algorithms.algorithmName}: ${algorithms.serverProposal}"))
                disconnected.isNotEmpty() -> Disconnected(disconnected)
                chain.any { it is UnknownHostException } -> UnknownHost
                chain.any { it is NoRouteToHostException || it.hasMessage("ENETUNREACH", "Network is unreachable") } -> NoNetwork
                chain.any { it is SocketTimeoutException } || message.startsWith("timeout") -> Timeout
                chain.any { it is ConnectException && it.hasMessage("ECONNREFUSED", "Connection refused") } -> Refused
                message.startsWith("Auth fail") || message.startsWith("Auth cancel") -> AuthFailed
                else -> Other(plainLine(chain.firstNotNullOfOrNull { it.message?.takeIf(String::isNotBlank) } ?: e.javaClass.simpleName))
            }
        }

        private fun Throwable.hasMessage(vararg parts: String): Boolean {
            val text = message ?: return false
            return parts.any { text.contains(it, ignoreCase = true) }
        }
    }
}
