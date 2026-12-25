package io.github.tildessh.core.hostkeys

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.UserInfo
import io.github.tildessh.core.hostkeys.TestKeys.ecdsa
import io.github.tildessh.core.hostkeys.TestKeys.rsa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64

class KnownHostsStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun KnownHostsStore.pin(host: String, key: ByteArray) = edit { it.add(HostKey(host, key), null as UserInfo?) }

    @Test fun writesOpenSshFormatAndNoTempFile() {
        val file = tmp.newFile("known_hosts")
        KnownHostsStore(file).pin("example", ecdsa)
        assertEquals("example ecdsa-sha2-nistp256 ${Base64.getEncoder().encodeToString(ecdsa)}\n", file.readText())
        assertEquals(listOf("known_hosts"), tmp.root.list()?.toList())
    }

    @Test fun listsWhatItWrote() {
        val file = tmp.newFile("known_hosts")
        KnownHostsStore(file).pin("example", ecdsa)
        val host = KnownHostsStore(file).list().single()
        assertEquals("example", host.host)
        assertEquals("ecdsa-sha2-nistp256", host.type)
        assertTrue(host.fingerprint, host.fingerprint.startsWith("SHA256:"))
    }

    @Test fun removeDeletesOnlyThatPin() {
        val store = KnownHostsStore(tmp.newFile("known_hosts"))
        store.pin("a", ecdsa)
        store.pin("b", rsa)
        store.remove("a", "ecdsa-sha2-nistp256")
        assertEquals(listOf("b"), store.list().map { it.host })
    }

    @Test fun readDiscardsChanges() {
        val store = KnownHostsStore(tmp.newFile("known_hosts"))
        store.pin("example", ecdsa)
        store.read { it.remove("example", null) }
        assertEquals(1, store.list().size)
    }

    /** JSch's own reader gives up on the whole file at a line this long. */
    @Test fun hugeKeyDoesNotHideTheOthers() {
        val store = KnownHostsStore(tmp.newFile("known_hosts"))
        store.pin("bad", ecdsa + ByteArray(14_000))
        store.pin("good", rsa)
        assertEquals(listOf("bad", "good"), store.list().map { it.host })
        store.remove("bad", "ecdsa-sha2-nistp256")
        assertEquals(listOf("good"), store.list().map { it.host })
    }

    /** Treating it as a new host would show the milder prompt. */
    @Test fun unreadablePinCountsAsAChangedKey() {
        val file = tmp.newFile("known_hosts").apply { writeText("example ecdsa-sha2-nistp256 AAAA\n\nother\n") }
        val store = KnownHostsStore(file)
        store.pin("good", rsa)
        assertEquals(listOf("example", "other", "good"), store.list().map { it.host })
        var changed = false
        HostKeyVerifier(store) { prompt ->
            changed = prompt.changed
            true
        }.check("example", ecdsa)
        assertTrue(changed)
        store.remove("other", store.list().first { it.host == "other" }.type)
        assertEquals(setOf("good", "example"), store.list().map { it.host }.toSet())
    }

    @Test fun missingFileIsEmptyAndNotCreatedByReading() {
        val file = tmp.root.resolve("known_hosts")
        assertTrue(KnownHostsStore(file).list().isEmpty())
        assertFalse(file.exists())
    }
}
