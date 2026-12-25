package io.github.tildessh.security

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretsTest {
    @Test fun encodesLikeStringEncoding() {
        listOf("", "hunter2", "pässwörd€", "key 🔑 emoji").forEach {
            assertArrayEquals(it, it.toByteArray(Charsets.UTF_8), it.toCharArray().toUtf8Bytes())
        }
    }

    @Test fun loneSurrogateIsReplacedNotDropped() {
        assertEquals("a?b", String(charArrayOf('a', '\uD83D', 'b').toUtf8Bytes(), Charsets.UTF_8))
    }

    @Test fun decodeRoundTripsAndWipesInput() {
        val bytes = "pässwörd€".toByteArray(Charsets.UTF_8)
        assertEquals("pässwörd€", String(bytes.decodeUtf8AndWipe()))
        assertTrue(bytes.all { it == 0.toByte() })
    }

    @Test fun sealPasswordSealsUtf8AsPassword() = runTest {
        val vault = FakeVault()
        val sealed = vault.sealPassword("pässwörd".toCharArray()).value()
        assertTrue(sealed.startsWith(SecretKind.PASSWORD.name))
        assertArrayEquals("pässwörd".toByteArray(Charsets.UTF_8), vault.open(sealed, SecretKind.PASSWORD).value())
        assertTrue(vault.lastSealed!!.all { it == 0.toByte() })
    }

    @Test fun failuresKeepTheirReason() = runTest {
        val sealed = FakeVault().sealed("k", SecretKind.PRIVATE_KEY)
        VaultFailure.entries.forEach { failure ->
            assertEquals(failure, FakeVault(failure).sealPassword("x".toCharArray()))
            assertEquals(failure, FakeVault(failure).unseal(sealed, SecretKind.PRIVATE_KEY))
        }
    }

    @Test fun unsealsOnlyAsTheSameKind() = runTest {
        val vault = FakeVault()
        val sealed = vault.sealed("k", SecretKind.PRIVATE_KEY)
        assertArrayEquals("k".toByteArray(), vault.unseal(sealed, SecretKind.PRIVATE_KEY).value())
        assertEquals(VaultFailure.Unreadable, vault.unseal(sealed, SecretKind.PASSWORD))
    }
}
