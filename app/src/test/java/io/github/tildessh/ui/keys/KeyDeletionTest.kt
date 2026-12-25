package io.github.tildessh.ui.keys

import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.data.storage.JsonStore
import io.github.tildessh.data.LoadError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KeyDeletionTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = SshKey("k", "laptop", "ssh-ed25519", "SHA256:x", "ssh-ed25519 AAAA", "sealed")
    private val host = Host(name = "web", hostname = "example", username = "me", keyId = key.id)
    private lateinit var hosts: HostRepository
    private lateinit var keys: KeyRepository

    private suspend fun TestScope.fixture() {
        hosts = HostRepository(JsonStore(File(tmp.root, "hosts.json"), ListSerializer(Host.serializer())), backgroundScope)
        keys = KeyRepository(JsonStore(File(tmp.root, "keys.json"), ListSerializer(SshKey.serializer())), backgroundScope)
        hosts.upsert(host)
        keys.upsert(key)
    }

    @Test fun unreadableHostsLeaveBothRepositoriesUntouched() = runTest {
        File(tmp.root, "hosts.json").mkdir()
        fixture()
        hosts.loaded.first { it }
        assertEquals(LoadError.UNREADABLE, hosts.loadError.value)

        assertFalse(deleteKeyAndDetachHosts(key.id, keys, hosts))
        assertEquals(host, hosts.get(host.id))
        assertEquals(key, keys.get(key.id))
    }

    @Test fun unreadableKeysDoNotPartiallyDetachHosts() = runTest {
        File(tmp.root, "keys.json").mkdir()
        fixture()
        keys.loaded.first { it }
        assertEquals(LoadError.UNREADABLE, keys.loadError.value)

        assertFalse(deleteKeyAndDetachHosts(key.id, keys, hosts))
        assertEquals(host, hosts.get(host.id))
        assertEquals(key, keys.get(key.id))
    }

    @Test fun failedHostDetachDeletesNothingAndCanBeRetried() = runTest {
        fixture()
        val failed = File(tmp.root, "hosts.json.tmp").apply { mkdir() }

        assertFalse(deleteKeyAndDetachHosts(key.id, keys, hosts))
        assertEquals(host, hosts.get(host.id))
        assertEquals(key, keys.get(key.id))

        assertTrue(failed.deleteRecursively())
        assertTrue(deleteKeyAndDetachHosts(key.id, keys, hosts))
        assertEquals(null, keys.get(key.id))
        assertEquals(null, hosts.get(host.id)?.keyId)
    }

    @Test fun failedKeyDeleteLeavesAnOrphanInsteadOfDanglingHostReferences() = runTest {
        fixture()
        val failed = File(tmp.root, "keys.json.tmp").apply { mkdir() }

        assertFalse(deleteKeyAndDetachHosts(key.id, keys, hosts))
        assertEquals(null, hosts.get(host.id)?.keyId)
        assertEquals(key, keys.get(key.id))

        assertTrue(failed.deleteRecursively())
        assertTrue(deleteKeyAndDetachHosts(key.id, keys, hosts))
        assertEquals(null, keys.get(key.id))
    }
}
