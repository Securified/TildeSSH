package io.github.tildessh.core.ssh

import io.github.tildessh.core.hostkeys.KnownHost

/** Either, both or neither credential may be set. With both, the key is tried first. The caller wipes them. */
class ConnectRequest(
    val hostname: String,
    val port: Int,
    val username: String,
    val password: CharArray?,
    val privateKey: ByteArray?,
    /** Null if unknown. Called after login on the connecting thread, and may block briefly. */
    val ptySize: () -> PtySize? = { null },
)

data class PtySize(val cols: Int, val rows: Int)

data class HostKeyPrompt(
    val host: String,
    val keyType: String,
    val fingerprint: String,
    /** The host already had a pinned key, of any type, that doesn't match. */
    val changed: Boolean,
    val previous: List<KnownHost>,
)

data class AuthPrompt(
    val name: String,
    val instruction: String,
    val prompt: String,
    val echo: Boolean,
)

interface PromptHandler {
    suspend fun confirmHostKey(prompt: HostKeyPrompt): Boolean

    /** Null if the user cancelled. */
    suspend fun answer(prompt: AuthPrompt): String?
}

interface SshConnection {
    fun interface Listener {
        /** Raw terminal output. Called on a background thread. */
        fun onOutput(text: String)

        /** Output before this is login messages, and after it the shell's. */
        fun onShellOpened() {}

        /** The shell ended, or with [lost] the connection dropped first. Called once, on a background thread. */
        fun onClosed(lost: Boolean = false) {}
    }

    /** Connects, authenticates and opens a shell. Blocking. Throws on failure or if [close] is called meanwhile. */
    fun open()

    /** The key exchange method agreed on, or null before [open] returns. */
    val keyExchange: String? get() = null

    fun send(bytes: ByteArray)

    fun resize(cols: Int, rows: Int)

    /** Can be called from any thread, at any time, more than once. */
    fun close()
}

fun interface SshClient {
    fun create(
        request: ConnectRequest,
        prompts: PromptHandler,
        listener: SshConnection.Listener,
    ): SshConnection
}
