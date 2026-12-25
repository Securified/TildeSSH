package io.github.tildessh.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class SealedBoxTest {
    private val key = newKey()
    private val secret = "pässwörd".toByteArray()

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun modified(sealed: String, index: (Int) -> Int): String {
        val bytes = Base64.getDecoder().decode(sealed)
        val i = index(bytes.size)
        bytes[i] = (bytes[i].toInt() xor 1).toByte()
        return Base64.getEncoder().encodeToString(bytes)
    }

    @Test fun roundTrip() {
        val sealed = SealedBox.seal(key, secret, SecretKind.PASSWORD)
        assertArrayEquals(secret, SealedBox.open(key, sealed, SecretKind.PASSWORD))
    }

    @Test fun eachSealUsesAFreshIv() {
        assertNotEquals(SealedBox.seal(key, secret, SecretKind.PASSWORD), SealedBox.seal(key, secret, SecretKind.PASSWORD))
    }

    @Test fun privateKeyCannotBeOpenedAsPassword() {
        val sealed = SealedBox.seal(key, secret, SecretKind.PRIVATE_KEY)
        assertThrows(AEADBadTagException::class.java) { SealedBox.open(key, sealed, SecretKind.PASSWORD) }
    }

    @Test fun otherKeyCannotOpen() {
        val sealed = SealedBox.seal(key, secret, SecretKind.PASSWORD)
        assertThrows(AEADBadTagException::class.java) { SealedBox.open(newKey(), sealed, SecretKind.PASSWORD) }
    }

    @Test fun tamperedCiphertextIsRejected() {
        val sealed = modified(SealedBox.seal(key, secret, SecretKind.PASSWORD)) { it - 1 }
        assertThrows(AEADBadTagException::class.java) { SealedBox.open(key, sealed, SecretKind.PASSWORD) }
    }

    @Test fun unknownVersionIsRejected() {
        val sealed = modified(SealedBox.seal(key, secret, SecretKind.PASSWORD)) { 0 }
        assertThrows(IllegalArgumentException::class.java) { SealedBox.open(key, sealed, SecretKind.PASSWORD) }
    }

    @Test fun truncatedInputIsAFormatError() {
        val short = Base64.getEncoder().encodeToString(byteArrayOf(1, 12, 0, 0))
        assertThrows(IllegalArgumentException::class.java) { SealedBox.open(key, short, SecretKind.PASSWORD) }
        assertThrows(IllegalArgumentException::class.java) { SealedBox.open(key, "", SecretKind.PASSWORD) }
        assertThrows(IllegalArgumentException::class.java) { SealedBox.open(key, "not base64!", SecretKind.PASSWORD) }
    }
}
