package io.github.tildessh.core.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.KeyPair
import java.io.ByteArrayOutputStream
import java.io.IOException

enum class NewKeyType(internal val jschType: Int, internal val bits: Int) {
    ECDSA_P384(KeyPair.ECDSA, 384),
    ED25519(KeyPair.ED25519, 256),
    RSA_4096(KeyPair.RSA, 4096),
}

object KeyTools {
    init {
        limitKdfCosts()
    }

    class Parsed(
        val type: String,
        val fingerprint: String,
        val publicKey: String,
        /** Unencrypted, in OpenSSH format. The caller wipes it. */
        val privateKey: ByteArray,
    )

    class NeedsPassphrase : Exception("This key is protected by a passphrase")

    class UnsupportedKey(cause: Throwable?) : Exception("Not a supported private key", cause)

    class CostlyPassphrase : Exception("The key's passphrase protection takes too much work to undo")

    fun generate(type: NewKeyType, comment: String): Parsed {
        val kp = KeyPair.genKeyPair(JSch(), type.jschType, type.bits)
        try {
            return export(kp, comment)
        } finally {
            kp.dispose()
        }
    }

    /**
     * Reads OpenSSH, PEM and PuTTY keys. Throws [NeedsPassphrase] if [passphrase] is missing or wrong,
     * [CostlyPassphrase] or [UnsupportedKey].
     */
    fun import(text: ByteArray, passphrase: ByteArray?): Parsed = try {
        parse(text, passphrase)
    } catch (_: KdfTooCostly) {
        throw CostlyPassphrase()
    }

    private fun parse(text: ByteArray, passphrase: ByteArray?): Parsed {
        val kp = try {
            KeyPair.load(JSch(), text, null)
        } catch (e: Exception) {
            throw UnsupportedKey(e)
        } catch (e: OutOfMemoryError) {
            // JSch allocates whatever the lengths in the file ask for.
            throw UnsupportedKey(e)
        }
        try {
            // Refuses a type before asking for its passphrase. An encrypted PKCS#8 key is UNKNOWN until it
            // is decrypted, so it is checked again below.
            val typeKnown = !(kp.isEncrypted && kp.keyType == KeyPair.UNKNOWN)
            if (typeKnown && kp.keyType in REFUSED_TYPES) throw UnsupportedKey(null)
            if (kp.isEncrypted && (passphrase == null || passphrase.isEmpty() || !unlock(kp, passphrase))) {
                throw NeedsPassphrase()
            }
            val badRsaSize = kp.keyType == KeyPair.RSA && kp.keySize !in CryptoPolicy.MIN_RSA_BITS..CryptoPolicy.MAX_RSA_BITS
            if (kp.keyType in REFUSED_TYPES || badRsaSize) throw UnsupportedKey(null)
            checkHalvesMatch(kp)
            return export(kp, kp.publicKeyComment?.takeIf { it.isNotBlank() } ?: "imported")
        } finally {
            kp.dispose()
        }
    }

    /**
     * JSch doesn't check this. The fingerprint covers only the public half, so a damaged file could replace
     * a working key.
     */
    private fun checkHalvesMatch(kp: KeyPair) {
        val algorithm = if (kp.keyType == KeyPair.RSA) "rsa-sha2-256" else kp.keyTypeString
        val matches = try {
            val verifier = kp.getVerifier(algorithm)
            verifier.update(CHECK_MESSAGE)
            verifier.verify(kp.getSignature(CHECK_MESSAGE, algorithm))
        } catch (e: Exception) {
            throw UnsupportedKey(e)
        }
        if (!matches) throw UnsupportedKey(null)
    }

    /** JSch doesn't check a PuTTY key's MAC, so a wrong passphrase can cause any exception or a huge allocation. */
    private fun unlock(kp: KeyPair, passphrase: ByteArray): Boolean = try {
        kp.decrypt(passphrase)
    } catch (_: Exception) {
        false
    } catch (_: OutOfMemoryError) {
        false
    }

    private fun export(kp: KeyPair, comment: String): Parsed {
        // JSch writes comments verbatim. Keep one exported key from becoming multiple authorized_keys entries.
        val safeComment = comment.map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }.joinToString("")
        val pub = ByteArrayOutputStream().also { kp.writePublicKey(it, safeComment) }
        val prv = WipeableOutputStream()
        try {
            kp.writeOpenSSHv1PrivateKey(prv, null)
            return Parsed(
                type = kp.keyTypeString,
                fingerprint = kp.fingerPrint,
                publicKey = pub.toString(Charsets.UTF_8.name()).trim(),
                privateKey = prv.toByteArray(),
            )
        } catch (e: JSchException) {
            throw UnsupportedKey(e)
        } finally {
            prv.wipe()
        }
    }

    /**
     * Holds the plaintext private key. It never grows, because that would leave unwiped copies behind.
     * JSch makes copies of its own, which last until garbage collection.
     */
    private class WipeableOutputStream : ByteArrayOutputStream(PRIVATE_KEY_CAPACITY) {
        override fun write(b: Int) {
            reserve(1)
            super.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            reserve(len)
            super.write(b, off, len)
        }

        private fun reserve(len: Int) {
            if (len > buf.size - count) throw IOException("Private key too big")
        }

        fun wipe() {
            buf.fill(0)
            reset()
        }
    }

    private val CHECK_MESSAGE = "tilde key check".toByteArray()

    private val REFUSED_TYPES = setOf(KeyPair.DSA, KeyPair.ED448, KeyPair.UNKNOWN)

    /** An RSA-16384 private key takes about 13 KiB. */
    private const val PRIVATE_KEY_CAPACITY = 32 * 1024
}
