package io.github.tildessh.core.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import io.github.tildessh.security.SealedBox
import io.github.tildessh.security.SecretKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import javax.crypto.KeyGenerator

class KeyToolsTest {
    private enum class Format { PEM, OPENSSH }

    private fun privateKey(type: Int, size: Int = 0, format: Format = Format.PEM, passphrase: String? = null): ByteArray {
        val kp = if (size > 0) KeyPair.genKeyPair(JSch(), type, size) else KeyPair.genKeyPair(JSch(), type)
        try {
            val out = ByteArrayOutputStream()
            val pass = passphrase?.toByteArray()
            when (format) {
                Format.PEM -> kp.writePrivateKey(out, pass)
                Format.OPENSSH -> kp.writeOpenSSHv1PrivateKey(out, pass)
            }
            return out.toByteArray()
        } finally {
            kp.dispose()
        }
    }

    @Test fun generatedEcdsaRoundTrips() =
        checkGenerated(NewKeyType.ECDSA_P384, "ecdsa-sha2-nistp384", 384, listOf("ecdsa-sha2-nistp384"))

    /** JSch gives this one's size in bytes. */
    @Test fun generatedEd25519RoundTrips() = checkGenerated(NewKeyType.ED25519, "ssh-ed25519", 32, listOf("ssh-ed25519"))

    @Test fun generatedRsaRoundTrips() =
        checkGenerated(NewKeyType.RSA_4096, "ssh-rsa", 4096, listOf("rsa-sha2-512", "rsa-sha2-256"))

    private fun checkGenerated(type: NewKeyType, name: String, size: Int, signatures: List<String>) {
        val generated = KeyTools.generate(type, "tilde-test")
        assertEquals(name, generated.type)
        assertTrue(generated.publicKey, generated.publicKey.startsWith("$name "))
        assertTrue(generated.publicKey, generated.publicKey.endsWith(" tilde-test"))
        assertEquals(generated.fingerprint, KeyTools.import(generated.privateKey, null).fingerprint)

        val aes = KeyGenerator.getInstance("AES").generateKey()
        val sealed = SealedBox.seal(aes, generated.privateKey, SecretKind.PRIVATE_KEY)
        val kp = KeyPair.load(JSch(), SealedBox.open(aes, sealed, SecretKind.PRIVATE_KEY), null)
        try {
            assertEquals(size, kp.keySize)
            val data = "login".toByteArray()
            for (algorithm in signatures) {
                assertTrue(algorithm, algorithm in CryptoPolicy.USER_KEYS)
                val verifier = kp.getVerifier(algorithm)
                verifier.update(data)
                assertTrue(algorithm, verifier.verify(kp.getSignature(data, algorithm)))
            }
        } finally {
            kp.dispose()
        }
    }

    @Test fun importedCommentCannotInjectAnotherAuthorizedKeysEntry() {
        val kp = KeyPair.genKeyPair(JSch(), KeyPair.ED25519)
        val maliciousComment = "ordinary\nssh-ed25519 AAAA attacker-backdoor"
        kp.publicKeyComment = maliciousComment
        val key = ByteArrayOutputStream().also { kp.writeOpenSSHv1PrivateKey(it, null) }.toByteArray()
        kp.dispose()

        val parsed = KeyTools.import(key, null)

        assertEquals(1, parsed.publicKey.lines().size)
        assertEquals("ordinary ssh-ed25519 AAAA attacker-backdoor", parsed.publicKey.split(' ').drop(2).joinToString(" "))
        assertFalse(parsed.publicKey, parsed.publicKey.contains(maliciousComment))
    }

    @Test fun commentsCannotHideControlsOrUnicodeLineSeparators() {
        for (bad in listOf('\r', '\n', '\u0007', '\u001b', '\u0085', '\u2028', '\u2029')) {
            val parsed = KeyTools.generate(NewKeyType.ED25519, "before${bad}after")
            assertEquals("comment ${bad.code}", 1, parsed.publicKey.lines().size)
            assertTrue(parsed.publicKey.none { it.isISOControl() || it == '\u2028' || it == '\u2029' })
            assertTrue(parsed.publicKey.endsWith(" before after"))
        }
    }

    @Test fun pemRsaImports() = assertEquals("ssh-rsa", KeyTools.import(privateKey(KeyPair.RSA, 2048), null).type)

    @Test fun openSshEcdsaImports() =
        assertEquals("ecdsa-sha2-nistp256", KeyTools.import(privateKey(KeyPair.ECDSA, 256, Format.OPENSSH), null).type)

    @Test fun encryptedPemNeedsTheRightPassphrase() =
        checkPassphrase(privateKey(KeyPair.RSA, 2048, Format.PEM, "secret"), "ssh-rsa")

    @Test fun encryptedOpenSshNeedsTheRightPassphrase() =
        checkPassphrase(privateKey(KeyPair.ED25519, format = Format.OPENSSH, passphrase = "secret"), "ssh-ed25519")

    private fun checkPassphrase(key: ByteArray, type: String) {
        for (wrong in listOf(null, "", "wrong")) {
            assertThrows(KeyTools.NeedsPassphrase::class.java) { KeyTools.import(key, wrong?.toByteArray()) }
        }
        assertEquals(type, KeyTools.import(key, "secret".toByteArray()).type)
    }

    @Test fun damagedEcdsaIsRefused() = checkDamaged(KeyPair.ECDSA, 384, privateField = 3)

    @Test fun damagedEd25519IsRefused() = checkDamaged(KeyPair.ED25519, 0, privateField = 2)

    @Test fun damagedRsaIsRefused() = checkDamaged(KeyPair.RSA, 2048, privateField = 3)

    private fun checkDamaged(type: Int, size: Int, privateField: Int) {
        val key = privateKey(type, size, Format.OPENSSH)
        KeyTools.import(key, null)
        val damaged = damage(key, privateField)
        assertEquals(fingerprint(key), fingerprint(damaged))
        assertThrows(KeyTools.UnsupportedKey::class.java) { KeyTools.import(damaged, null) }
    }

    private fun fingerprint(key: ByteArray): String = KeyPair.load(JSch(), key, null).fingerPrint

    /** Flips a bit in the [field]th value of an unencrypted OpenSSH key's private section. */
    private fun damage(key: ByteArray, field: Int): ByteArray {
        val lines = String(key).trim().lines()
        val blob = Base64.getMimeDecoder().decode(lines.drop(1).dropLast(1).joinToString(""))
        val data = ByteBuffer.wrap(blob).apply { position("openssh-key-v1\u0000".length) }
        fun skip() = data.position(data.int + data.position())
        repeat(3) { skip() } // cipher, KDF, KDF options
        data.int // number of keys
        skip() // public key
        data.position(data.position() + 12) // section length and two check values
        repeat(field) { skip() }
        val at = data.position() + 4 + 16
        blob[at] = (blob[at].toInt() xor 1).toByte()
        return (listOf(lines.first()) + Base64.getEncoder().encodeToString(blob).chunked(70) + lines.last())
            .joinToString("\n", postfix = "\n").toByteArray()
    }

    @Test fun dsaIsRefused() {
        assertThrows(KeyTools.UnsupportedKey::class.java) { KeyTools.import(privateKey(KeyPair.DSA, 1024), null) }
    }

    @Test fun shortRsaIsRefused() {
        assertThrows(KeyTools.UnsupportedKey::class.java) { KeyTools.import(privateKey(KeyPair.RSA, 2040), null) }
    }

    @Test fun shortRsaIsRefusedAfterDecrypting() {
        val key = privateKey(KeyPair.RSA, 1024, Format.OPENSSH, "secret")
        assertThrows(KeyTools.UnsupportedKey::class.java) { KeyTools.import(key, "secret".toByteArray()) }
    }

    /** The comment is written into the private key, whose buffer never grows. */
    @Test fun keyTooBigForTheWipedBufferIsRefused() {
        val kp = KeyPair.genKeyPair(JSch(), KeyPair.ED25519)
        kp.publicKeyComment = "x".repeat(40_000)
        val key = ByteArrayOutputStream().also { kp.writeOpenSSHv1PrivateKey(it, null) }.toByteArray()
        kp.dispose()
        assertThrows(KeyTools.UnsupportedKey::class.java) { KeyTools.import(key, null) }
    }

    /** ssh-ed448 isn't in CryptoPolicy.USER_KEYS. */
    @Test fun ed448IsRefused() {
        assertThrows(KeyTools.UnsupportedKey::class.java) {
            KeyTools.import(privateKey(KeyPair.ED448, format = Format.OPENSSH), null)
        }
    }

    /** JSch allocates whatever the length says, here that of the first number in an RSA key. */
    @Test fun impossibleLengthIsRefused() {
        val der = byteArrayOf(0x30, 0x0A, 0x02, 0x01, 0x00, 0x02, 0x84.toByte(), 0x7F, -1, -1, -1, 0x01)
        val pem = "-----BEGIN RSA PRIVATE KEY-----\n${Base64.getEncoder().encodeToString(der)}\n-----END RSA PRIVATE KEY-----\n"
        val e = assertThrows(KeyTools.UnsupportedKey::class.java) { KeyTools.import(pem.toByteArray(), null) }
        assertTrue("${e.cause}", e.cause is OutOfMemoryError)
    }

    @Test fun garbageIsRefused() {
        assertThrows(KeyTools.UnsupportedKey::class.java) { KeyTools.import("not a key".toByteArray(), null) }
    }
}
