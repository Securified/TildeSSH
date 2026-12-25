package io.github.tildessh.core.hostkeys

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.UserInfo
import io.github.tildessh.core.hostkeys.TestKeys.ecdsa
import io.github.tildessh.core.hostkeys.TestKeys.ecdsa2
import io.github.tildessh.core.hostkeys.TestKeys.rsa
import io.github.tildessh.core.hostkeys.TestKeys.rsa2040
import io.github.tildessh.core.ssh.HostKeyPrompt
import io.github.tildessh.core.ssh.HostKeyTooBigException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class HostKeyVerifierTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = KnownHostsStore(tmp.newFile("known_hosts"))

    private fun verifier(store: KnownHostsStore, answer: Boolean, seen: MutableList<HostKeyPrompt> = mutableListOf()) =
        HostKeyVerifier(store) { seen += it; answer }

    @Test fun unknownHostTrustedThenPinned() {
        val store = store()
        val prompts = mutableListOf<HostKeyPrompt>()
        assertEquals(HostKeyRepository.OK, verifier(store, true, prompts).check("example", ecdsa))
        assertFalse(prompts.single().changed)
        assertEquals(HostKeyRepository.OK, verifier(store, true, prompts).check("example", ecdsa))
        assertEquals(1, prompts.size)
    }

    @Test fun rejectedUnknownHostIsNotPinned() {
        val store = store()
        assertEquals(HostKeyRepository.NOT_INCLUDED, verifier(store, false).check("example", ecdsa))
        assertTrue(store.list().isEmpty())
    }

    @Test fun rejectedChangeKeepsTheOldPin() {
        val store = store()
        verifier(store, true).check("example", ecdsa)
        val pinned = store.list()
        val prompts = mutableListOf<HostKeyPrompt>()
        assertEquals(HostKeyRepository.CHANGED, verifier(store, false, prompts).check("example", ecdsa2))
        assertTrue(prompts.single().changed)
        assertEquals(pinned, store.list())
        assertEquals(HostKeyRepository.OK, verifier(store, false, prompts).check("example", ecdsa))
        assertEquals(1, prompts.size)
    }

    /** JSch alone would call this "new host"; a MITM could exploit that. */
    @Test fun differentKeyTypeForKnownHostIsAChange() {
        val store = store()
        verifier(store, true).check("example", ecdsa)
        val prompts = mutableListOf<HostKeyPrompt>()
        assertEquals(HostKeyRepository.CHANGED, verifier(store, false, prompts).check("example", rsa))
        assertTrue(prompts.single().changed)
        assertEquals("ecdsa-sha2-nistp256", prompts.single().previous.single().type)
        assertEquals(store.list(), prompts.single().previous)
    }

    @Test fun reTrustReplacesOldPin() {
        val store = store()
        verifier(store, true).check("example", ecdsa)
        verifier(store, true).check("example", rsa)
        assertEquals(listOf("ssh-rsa"), store.list().map { it.type })
    }

    @Test fun twoStoresDoNotLoseEachOthersPins() {
        val file = tmp.newFile("known_hosts")
        verifier(KnownHostsStore(file), true).check("a", ecdsa)
        verifier(KnownHostsStore(file), true).check("b", rsa)
        assertEquals(setOf("a", "b"), KnownHostsStore(file).list().map { it.host }.toSet())
    }

    /** JSch's own lookups for "[host]:port" also return the pins of plain "host". */
    @Test fun otherPortIsANewHostAndKeepsThePort22Pin() {
        val store = store()
        verifier(store, true).check("example", ecdsa)
        val prompts = mutableListOf<HostKeyPrompt>()
        assertEquals(HostKeyRepository.OK, verifier(store, true, prompts).check("[example]:2222", ecdsa2))
        assertFalse(prompts.single().changed)
        assertTrue(prompts.single().previous.isEmpty())
        assertEquals(setOf("example", "[example]:2222"), store.list().map { it.host }.toSet())
        assertEquals(HostKeyRepository.OK, verifier(store, false, prompts).check("example", ecdsa))
        assertEquals(HostKeyRepository.CHANGED, verifier(store, false, prompts).check("example", ecdsa2))
    }

    @Test fun port22PinDoesNotVouchForOtherPorts() {
        val store = store()
        verifier(store, true).check("example", ecdsa)
        val prompts = mutableListOf<HostKeyPrompt>()
        assertEquals(HostKeyRepository.NOT_INCLUDED, verifier(store, false, prompts).check("[example]:2222", ecdsa))
        assertEquals(1, prompts.size)
    }

    @Test fun pinsChangedWhileTheUserDecidedAreAskedAboutAgain() {
        val store = store()
        val prompts = mutableListOf<HostKeyPrompt>()
        val slow = HostKeyVerifier(store) { prompt ->
            prompts += prompt
            // Another session pins a different key while this prompt is open.
            if (prompts.size == 1) verifier(store, true).check("example", rsa)
            true
        }
        assertEquals(HostKeyRepository.OK, slow.check("example", ecdsa))
        assertEquals(2, prompts.size)
        assertTrue(prompts[1].changed)
        assertEquals(listOf("ecdsa-sha2-nistp256"), store.list().map { it.type })
    }

    @Test fun shortRsaHostKeyIsRefusedWithoutAsking() {
        val store = store()
        val prompts = mutableListOf<HostKeyPrompt>()
        val e = assertThrows(WeakHostKeyException::class.java) { verifier(store, true, prompts).check("example", rsa2040) }
        assertEquals(2040, e.bits)
        assertTrue(prompts.isEmpty())
        assertTrue(store.list().isEmpty())
    }

    /** JSch ignores extra fields, so a server could add any amount. */
    @Test fun oversizedHostKeyIsRefusedWithoutAsking() {
        val store = store()
        val prompts = mutableListOf<HostKeyPrompt>()
        assertThrows(HostKeyTooBigException::class.java) { verifier(store, true, prompts).check("example", ecdsa + ByteArray(4096)) }
        assertTrue(prompts.isEmpty())
        assertTrue(store.list().isEmpty())
    }

    @Test fun capitalsAndAFinalDotDontMakeANewHost() {
        val store = store()
        // Older files can have names in any case.
        store.edit { it.add(HostKey("Example.com", ecdsa), null as UserInfo?) }
        store.edit { it.add(HostKey("[example.com]:2222", rsa), null as UserInfo?) }
        val prompts = mutableListOf<HostKeyPrompt>()
        val verifier = verifier(store, false, prompts)
        for (host in listOf("example.com", "EXAMPLE.COM", "example.com.")) {
            assertEquals(HostKeyRepository.OK, verifier.check(host, ecdsa))
            assertEquals(HostKeyRepository.CHANGED, verifier.check(host, ecdsa2))
            assertEquals(host, prompts.last().host)
            assertEquals("ecdsa-sha2-nistp256", verifier.getHostKey(host, null).single().type)
        }
        assertTrue(prompts.all { it.changed })
        assertEquals(HostKeyRepository.OK, verifier.check("[Example.com.]:2222", rsa))

        verifier(store, true).check("EXAMPLE.com", ecdsa2)
        assertEquals(setOf("example.com", "[example.com]:2222"), store.list().map { it.host }.toSet())
        assertEquals(2, store.list().size)
    }

    @Test fun failedSaveIsReported() {
        val store = KnownHostsStore(File(tmp.newFile("not-a-directory"), "known_hosts"))
        assertThrows(IOException::class.java) { verifier(store, true).check("example", ecdsa) }
    }
}
