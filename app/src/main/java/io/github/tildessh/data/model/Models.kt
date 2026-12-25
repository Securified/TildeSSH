package io.github.tildessh.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

/** With both a key and a password, the key is tried first. With neither, the user is asked on connect. */
@Serializable
data class Host(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val hostname: String,
    val port: Int = DEFAULT_PORT,
    val username: String,
    val group: String? = null,
    val keyId: String? = null,
    /** Sealed by the SecretVault. Null if not remembered. */
    val sealedPassword: String? = null,
    val lastUsed: Long = 0,
) {
    val address: String get() = if (port == DEFAULT_PORT) "$username@$hostname" else "$username@$hostname:$port"
    val label: String get() = name.ifBlank { address }
    val groupName: String? get() = group?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        const val DEFAULT_PORT = 22
    }
}

/** Compares the login and not the id, since the host may have been edited after the session started. */
fun Host.sameLogin(other: Host) = hostname == other.hostname && port == other.port && username == other.username

@Serializable
data class SshKey(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: String,
    val fingerprint: String,
    val publicKey: String,
    /** Sealed by the SecretVault. Null after secure storage was reset, until the key is imported again. */
    val sealedPrivateKey: String? = null,
)

@Serializable
data class Snippet(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val command: String,
)
