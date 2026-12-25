package io.github.tildessh.core.ssh

import com.jcraft.jsch.JSch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The lists are written out in full to make every policy change deliberate. */
class CryptoPolicyTest {
    @Test fun kex() = assertEquals(
        listOf(
            "mlkem768x25519-sha256",
            "sntrup761x25519-sha512",
            "sntrup761x25519-sha512@openssh.com",
            "curve25519-sha256",
            "curve25519-sha256@libssh.org",
            "ecdh-sha2-nistp256",
            "ecdh-sha2-nistp384",
            "ecdh-sha2-nistp521",
            "diffie-hellman-group16-sha512",
            "diffie-hellman-group18-sha512",
        ),
        CryptoPolicy.KEX,
    )

    @Test fun onlyHybridKeyExchangeIsQuantumSafe() = assertEquals(
        listOf("mlkem768x25519-sha256", "sntrup761x25519-sha512", "sntrup761x25519-sha512@openssh.com"),
        CryptoPolicy.KEX.filter(CryptoPolicy::isQuantumSafe),
    )

    @Test fun keyAlgorithms() {
        val expected = listOf(
            "ssh-ed25519",
            "ecdsa-sha2-nistp256",
            "ecdsa-sha2-nistp384",
            "ecdsa-sha2-nistp521",
            "rsa-sha2-512",
            "rsa-sha2-256",
        )
        assertEquals(expected, CryptoPolicy.HOST_KEYS)
        assertEquals(expected, CryptoPolicy.USER_KEYS)
    }

    @Test fun ciphersPreferAesGcm() = assertEquals(
        listOf(
            "aes256-gcm@openssh.com",
            "aes128-gcm@openssh.com",
            "chacha20-poly1305@openssh.com",
            "aes256-ctr",
            "aes192-ctr",
            "aes128-ctr",
        ),
        CryptoPolicy.CIPHERS,
    )

    @Test fun macs() = assertEquals(
        listOf("hmac-sha2-512-etm@openssh.com", "hmac-sha2-256-etm@openssh.com", "hmac-sha2-512", "hmac-sha2-256"),
        CryptoPolicy.MACS,
    )

    /** JSch silently drops names it has no implementation for. */
    @Test fun everyAlgorithmIsKnownToJsch() {
        (CryptoPolicy.KEX + CryptoPolicy.HOST_KEYS + CryptoPolicy.USER_KEYS + CryptoPolicy.CIPHERS + CryptoPolicy.MACS)
            .forEach { assertNotNull("JSch has no implementation for $it", JSch.getConfig(it)) }
    }

    @Test fun keySizes() {
        assertEquals(2048, CryptoPolicy.MIN_RSA_BITS)
        assertEquals(16384, CryptoPolicy.MAX_RSA_BITS)
    }

    @Test fun sessionConfig() {
        val config = CryptoPolicy.sessionConfig
        assertEquals("yes", config["StrictHostKeyChecking"])
        assertEquals(CryptoPolicy.KEX.joinToString(","), config["kex"])
        assertEquals(CryptoPolicy.HOST_KEYS.joinToString(","), config["server_host_key"])
        assertEquals(CryptoPolicy.USER_KEYS.joinToString(","), config["PubkeyAcceptedAlgorithms"])
        for (direction in listOf("c2s", "s2c")) {
            assertEquals(CryptoPolicy.CIPHERS.joinToString(","), config["cipher.$direction"])
            assertEquals(CryptoPolicy.MACS.joinToString(","), config["mac.$direction"])
            assertEquals("none", config["compression.$direction"])
        }
        assertEquals("yes", config["enable_strict_kex"])
        assertEquals("no", config["require_strict_kex"])
        assertEquals("yes", config["prefer_known_host_key_types"])
        assertEquals("refused", config["ssh-rsa"])
        assertEquals("refused", config["signature.dss"])
        assertEquals(LimitedEd25519::class.java.name, config["ssh-ed25519"])
        assertEquals(LimitedRsaSha256::class.java.name, config["rsa-sha2-256"])
        assertEquals(LimitedRsaSha512::class.java.name, config["rsa-sha2-512"])
        assertEquals(18, config.size)
    }
}
