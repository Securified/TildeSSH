package io.github.tildessh.core.ssh

/**
 * The only algorithms Tilde will negotiate, in order of preference. The lists are explicit so a library
 * update can't bring back weak options.
 *
 * Refused on purpose: SHA-1 (ssh-rsa, *-sha1), CBC modes, 3DES, diffie-hellman-group1 and group14-sha1,
 * group-exchange, DSA keys and RSA keys shorter than [MIN_RSA_BITS].
 */
object CryptoPolicy {
    const val MIN_RSA_BITS = 2048

    /** The longest ssh-keygen makes. */
    const val MAX_RSA_BITS = 16384

    /** Twice the size of an RSA key of [MAX_RSA_BITS]. */
    const val MAX_HOST_KEY_BYTES = 4096

    /** Not a class, so JSch fails to load it. */
    private const val REFUSED = "refused"

    private val QUANTUM_SAFE_KEX = listOf(
        "mlkem768x25519-sha256",
        "sntrup761x25519-sha512",
        "sntrup761x25519-sha512@openssh.com",
    )

    val KEX = QUANTUM_SAFE_KEX + listOf(
        "curve25519-sha256",
        "curve25519-sha256@libssh.org",
        "ecdh-sha2-nistp256",
        "ecdh-sha2-nistp384",
        "ecdh-sha2-nistp521",
        "diffie-hellman-group16-sha512",
        "diffie-hellman-group18-sha512",
    )

    // No *-cert-v01 types: without @cert-authority support a host certificate can't be validated.
    val HOST_KEYS = listOf(
        "ssh-ed25519",
        "ecdsa-sha2-nistp256",
        "ecdsa-sha2-nistp384",
        "ecdsa-sha2-nistp521",
        "rsa-sha2-512",
        "rsa-sha2-256",
    )

    val USER_KEYS = listOf(
        "ssh-ed25519",
        "ecdsa-sha2-nistp256",
        "ecdsa-sha2-nistp384",
        "ecdsa-sha2-nistp521",
        "rsa-sha2-512",
        "rsa-sha2-256",
    )

    // AES-GCM first: Terrapin (CVE-2023-48795) can attack ChaCha20-Poly1305 if the server lacks strict KEX.
    val CIPHERS = listOf(
        "aes256-gcm@openssh.com",
        "aes128-gcm@openssh.com",
        "chacha20-poly1305@openssh.com",
        "aes256-ctr",
        "aes192-ctr",
        "aes128-ctr",
    )

    val MACS = listOf(
        "hmac-sha2-512-etm@openssh.com",
        "hmac-sha2-256-etm@openssh.com",
        "hmac-sha2-512",
        "hmac-sha2-256",
    )

    fun isQuantumSafe(kex: String) = kex in QUANTUM_SAFE_KEX

    val sessionConfig: Map<String, String> = mapOf(
        "StrictHostKeyChecking" to "yes",
        "kex" to KEX.joinToString(","),
        "server_host_key" to HOST_KEYS.joinToString(","),
        "PubkeyAcceptedAlgorithms" to USER_KEYS.joinToString(","),
        "cipher.c2s" to CIPHERS.joinToString(","),
        "cipher.s2c" to CIPHERS.joinToString(","),
        "mac.c2s" to MACS.joinToString(","),
        "mac.s2c" to MACS.joinToString(","),
        "compression.c2s" to "none",
        "compression.s2c" to "none",
        "enable_strict_kex" to "yes",
        // Requiring it would lock out servers without the Terrapin fix (OpenSSH before 9.6).
        "require_strict_kex" to "no",
        "prefer_known_host_key_types" to "yes",
        // JSch picks the verifier by the key and signature type the server sends. It should already have
        // rejected these; this makes sure.
        "ssh-rsa" to REFUSED,
        "signature.dss" to REFUSED,
        "ssh-ed25519" to LimitedEd25519::class.java.name,
        "rsa-sha2-256" to LimitedRsaSha256::class.java.name,
        "rsa-sha2-512" to LimitedRsaSha512::class.java.name,
    )
}
