package io.github.tildessh.core.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.EncryptedPrivateKeyInfo
import org.bouncycastle.asn1.pkcs.EncryptionScheme
import org.bouncycastle.asn1.pkcs.KeyDerivationFunc
import org.bouncycastle.asn1.pkcs.PBES2Parameters
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64

/** A key with allowed costs gets as far as the passphrase check. */
class LimitedKdfTest {
    private val passphrase = "secret".toByteArray()

    private fun assertAllowed(key: ByteArray, passphrase: ByteArray? = null) {
        assertThrows(KeyTools.NeedsPassphrase::class.java) { KeyTools.import(key, passphrase) }
    }

    private fun assertRefused(key: ByteArray, passphrase: ByteArray? = null) {
        assertThrows(KeyTools.CostlyPassphrase::class.java) { KeyTools.import(key, passphrase) }
    }

    @Test fun usualOpenSshKeyStillDecrypts() {
        assertEquals("ssh-ed25519", KeyTools.import(openSsh(rounds = 100), passphrase).type)
    }

    @Test fun bcryptRounds() {
        assertAllowed(openSsh(rounds = 16, claimed = MAX_BCRYPT_ROUNDS))
        assertRefused(openSsh(rounds = 16, claimed = MAX_BCRYPT_ROUNDS + 1))
        assertRefused(openSsh(rounds = 16, claimed = -1))
    }

    @Test fun argon2Costs() {
        // PuTTYgen's defaults, then RFC 9106's setting for low memory.
        assertAllowed(putty(memory = 8192, passes = 34, parallelism = 1))
        assertAllowed(putty(memory = 65536, passes = 3, parallelism = 4))
        assertAllowed(putty(MAX_KDF_MEMORY_KIB, MAX_KDF_WORK_KIB / MAX_KDF_MEMORY_KIB, parallelism = 1))
        assertRefused(putty(MAX_KDF_MEMORY_KIB, MAX_KDF_WORK_KIB / MAX_KDF_MEMORY_KIB + 1, parallelism = 1))
        assertRefused(putty(MAX_KDF_MEMORY_KIB + 1, passes = 1, parallelism = 1))
        assertRefused(putty(memory = 8192, passes = 1, parallelism = 1 shl 20))
        assertRefused(putty(memory = 8, passes = Int.MAX_VALUE.toLong(), parallelism = 1))
    }

    @Test fun everyArgon2VariantIsLimited() {
        limitKdfCosts()
        for (variant in listOf("Argon2d", "Argon2i", "Argon2id")) {
            assertEquals(LimitedArgon2::class.java.name, JSch.getConfig(variant))
        }
    }

    /** With a wrong passphrase JSch reads garbage lengths, some of them huge or negative. */
    @Test fun wrongPuttyPassphraseIsNeverAnotherError() {
        val key = putty(memory = 8, passes = 1, parallelism = 1)
        repeat(50) { assertAllowed(key, "wrong $it".toByteArray()) }
    }

    @Test fun pbkdf2Iterations() {
        assertAllowed(pbkdf2(2048), passphrase)
        assertRefused(pbkdf2(MAX_PBKDF2_ITERATIONS + 1L), passphrase)
        assertRefused(pbkdf2(1L shl 40), passphrase)
    }

    @Test fun scryptCosts() {
        // openssl pkcs8 -scrypt's default.
        assertAllowed(scrypt(n = 16384, r = 8, p = 1), passphrase)
        assertRefused(scrypt(n = 1 shl 20, r = 8, p = 1), passphrase)
        assertRefused(scrypt(n = 16384, r = 8, p = 1024), passphrase)
        assertRefused(scrypt(n = 2, r = 1, p = 1 shl 22), passphrase)
    }

    /** Encrypted with [rounds], but the file says [claimed]. */
    private fun openSsh(rounds: Int, claimed: Int = rounds): ByteArray {
        val kp = KeyPair.genKeyPair(JSch(), KeyPair.ED25519)
        val pem = ByteArrayOutputStream().also { kp.writeOpenSSHv1PrivateKey(it, passphrase, rounds) }.toString()
        kp.dispose()
        val lines = pem.trim().lines()
        val body = Base64.getDecoder().decode(lines.drop(1).dropLast(1).joinToString(""))
        // After "bcrypt": the options' length, then the salt with its own length.
        val at = String(body, Charsets.ISO_8859_1).indexOf("bcrypt") + "bcrypt".length + 4 + 4 + 16
        ByteBuffer.wrap(body).run {
            assertEquals(rounds, getInt(at))
            putInt(at, claimed)
        }
        return pem("OPENSSH PRIVATE KEY", body)
    }

    private fun putty(memory: Long, passes: Long, parallelism: Int): ByteArray {
        val public = KeyTools.generate(NewKeyType.ED25519, "test").publicKey.split(' ')[1]
        return """
            PuTTY-User-Key-File-3: ssh-ed25519
            Encryption: aes256-cbc
            Comment: test
            Public-Lines: 1
            $public
            Key-Derivation: Argon2id
            Argon2-Memory: $memory
            Argon2-Passes: $passes
            Argon2-Parallelism: $parallelism
            Argon2-Salt: 00112233445566778899aabbccddeeff
            Private-Lines: 1
            ${Base64.getEncoder().encodeToString(ByteArray(48))}
            Private-MAC: ${"00".repeat(32)}

        """.trimIndent().toByteArray()
    }

    private fun pbkdf2(iterations: Long) = pkcs8(
        KeyDerivationFunc(
            PKCSObjectIdentifiers.id_PBKDF2,
            DERSequence(
                arrayOf<ASN1Encodable>(
                    DEROctetString(ByteArray(16)),
                    ASN1Integer(iterations),
                    AlgorithmIdentifier(PKCSObjectIdentifiers.id_hmacWithSHA256, DERNull.INSTANCE),
                ),
            ),
        ),
    )

    private fun scrypt(n: Long, r: Long, p: Long) = pkcs8(
        KeyDerivationFunc(
            ASN1ObjectIdentifier("1.3.6.1.4.1.11591.4.11"),
            DERSequence(arrayOf<ASN1Encodable>(DEROctetString(ByteArray(16)), ASN1Integer(n), ASN1Integer(r), ASN1Integer(p))),
        ),
    )

    private fun pkcs8(kdf: KeyDerivationFunc): ByteArray {
        val cipher = EncryptionScheme(NISTObjectIdentifiers.id_aes256_CBC, DEROctetString(ByteArray(16)))
        val scheme = PBES2Parameters(kdf, cipher)
        val der = EncryptedPrivateKeyInfo(AlgorithmIdentifier(PKCSObjectIdentifiers.id_PBES2, scheme), ByteArray(64)).encoded
        return pem("ENCRYPTED PRIVATE KEY", der)
    }

    private fun pem(label: String, body: ByteArray) =
        "-----BEGIN $label-----\n${Base64.getEncoder().encodeToString(body).chunked(64).joinToString("\n")}\n-----END $label-----\n"
            .toByteArray()
}
