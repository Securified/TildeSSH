package io.github.tildessh.security

import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.data.storage.JsonStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SecretResetTest {
    @get:Rule val tmp = TemporaryFolder()

    private val vault = FakeVault()
    private val needed = MutableStateFlow(true)
    private val host = Host(name = "web", hostname = "example", username = "me", keyId = "k", sealedPassword = vault.sealed("pw"))
    private val key = SshKey("k", "laptop", "ssh-ed25519", "SHA256:x", "ssh-ed25519 AAAA", vault.sealed("key", SecretKind.PRIVATE_KEY))
    private lateinit var hosts: HostRepository
    private lateinit var keys: KeyRepository

    private var replaceKey: () -> VaultResult<Unit> = {
        vault.replaceKey()
        needed.value = false
        VaultResult.Ok(Unit)
    }

    private suspend fun TestScope.reset(): SecretReset {
        hosts = HostRepository(JsonStore(File(tmp.root, "hosts.json"), ListSerializer(Host.serializer())), backgroundScope)
        keys = KeyRepository(JsonStore(File(tmp.root, "keys.json"), ListSerializer(SshKey.serializer())), backgroundScope)
        hosts.upsert(host)
        keys.upsert(key)
        return SecretReset(needed, { replaceKey() }, hosts, keys, backgroundScope)
    }

    private suspend fun SecretReset.run(): ResetState {
        ask()
        confirm()
        return state.first { it != ResetState.Running }
    }

    @Test fun unreadableHostsPreventVaultReplacementAndResetSuccess() = runTest {
        File(tmp.root, "hosts.json").mkdir()
        hosts = HostRepository(JsonStore(File(tmp.root, "hosts.json"), ListSerializer(Host.serializer())), backgroundScope)
        keys = KeyRepository(JsonStore(File(tmp.root, "keys.json"), ListSerializer(SshKey.serializer())), backgroundScope)
        keys.upsert(key)
        var replacements = 0
        val reset = SecretReset(needed, { replacements++; VaultResult.Ok(Unit) }, hosts, keys, backgroundScope)

        assertEquals(ResetState.Failed, reset.run())
        assertEquals(0, replacements)
        assertEquals(key, keys.get(key.id))
    }

    @Test fun unreadableKeysPreventVaultReplacementAndResetSuccess() = runTest {
        File(tmp.root, "keys.json").mkdir()
        hosts = HostRepository(JsonStore(File(tmp.root, "hosts.json"), ListSerializer(Host.serializer())), backgroundScope)
        keys = KeyRepository(JsonStore(File(tmp.root, "keys.json"), ListSerializer(SshKey.serializer())), backgroundScope)
        hosts.upsert(host)
        var replacements = 0
        val reset = SecretReset(needed, { replacements++; VaultResult.Ok(Unit) }, hosts, keys, backgroundScope)

        assertEquals(ResetState.Failed, reset.run())
        assertEquals(0, replacements)
        assertEquals(host, hosts.get(host.id))
    }

    @Test fun clearsSecretsAndNamesWhatNeedsEnteringAgain() = runTest {
        assertEquals(ResetState.Done(listOf("web"), listOf("laptop")), reset().run())
        assertEquals(host.copy(sealedPassword = null), hosts.get(host.id))
        assertEquals(key.copy(sealedPrivateKey = null), keys.get(key.id))
    }

    @Test fun nothingIsClearedBeforeTheKeyIsReplaced() = runTest {
        val replace = replaceKey
        replaceKey = {
            assertEquals(host, hosts.get(host.id))
            assertEquals(key, keys.get(key.id))
            replace()
        }
        assertEquals(ResetState.Done(listOf("web"), listOf("laptop")), reset().run())
    }

    @Test fun failureToReplaceTheKeyClearsNothingAndCanBeRetried() = runTest {
        val replace = replaceKey
        replaceKey = { VaultFailure.TryAgain }
        val reset = reset()
        assertEquals(ResetState.Failed, reset.run())
        assertEquals(host, hosts.get(host.id))
        assertEquals(key, keys.get(key.id))

        replaceKey = replace
        reset.dismiss()
        assertEquals(ResetState.Done(listOf("web"), listOf("laptop")), reset.run())
    }

    @Test fun hostCleanupFailureIsRetriedWithoutReplacingTheVaultKeyAgain() = runTest {
        var replacements = 0
        val replace = replaceKey
        replaceKey = { replacements++; replace() }
        val reset = reset()
        val failed = File(tmp.root, "hosts.json.tmp").apply { mkdir() }

        val incomplete = reset.run()
        assertFalse(incomplete is ResetState.Done)
        assertFalse(incomplete is ResetState.Failed)
        assertEquals(host, hosts.get(host.id))
        assertEquals(key.copy(sealedPrivateKey = null), keys.get(key.id))
        assertEquals(1, replacements)

        assertTrue(failed.deleteRecursively())
        reset.dismiss()
        reset.ask()
        assertEquals(incomplete, reset.state.value)
        val done = reset.run()
        assertEquals(ResetState.Done(listOf("web"), listOf("laptop")), done)
        assertEquals(host.copy(sealedPassword = null), hosts.get(host.id))
        assertEquals(1, replacements)
    }

    @Test fun keyCleanupFailureIsRetriedWithoutReplacingTheVaultKeyAgain() = runTest {
        var replacements = 0
        val replace = replaceKey
        replaceKey = { replacements++; replace() }
        val reset = reset()
        val failed = File(tmp.root, "keys.json.tmp").apply { mkdir() }

        val incomplete = reset.run()
        assertFalse(incomplete is ResetState.Done)
        assertFalse(incomplete is ResetState.Failed)
        assertEquals(host.copy(sealedPassword = null), hosts.get(host.id))
        assertEquals(key, keys.get(key.id))
        assertEquals(1, replacements)

        assertTrue(failed.deleteRecursively())
        reset.dismiss()
        assertEquals(ResetState.Done(listOf("web"), listOf("laptop")), reset.run())
        assertEquals(key.copy(sealedPrivateKey = null), keys.get(key.id))
        assertEquals(1, replacements)
    }

    @Test fun passwordSavedWithTheNewKeyMeanwhileIsKept() = runTest {
        val replace = replaceKey
        var fresh: String? = null
        replaceKey = {
            replace().also {
                fresh = vault.sealed("new")
                runBlocking { hosts.modify(host.id) { it.copy(sealedPassword = fresh) } }
            }
        }
        reset().run()
        assertNotNull(fresh)
        assertEquals(fresh, hosts.get(host.id)!!.sealedPassword)
    }

    @Test fun neverRunsUnconfirmedOrWhileTheKeyWorks() = runTest {
        replaceKey = { throw AssertionError("replaced") }
        val reset = reset()
        reset.confirm()
        assertEquals(ResetState.Idle, reset.state.value)

        reset.ask()
        needed.value = false
        reset.confirm()
        assertEquals(ResetState.Idle, reset.state.value)
        reset.ask()
        assertEquals(ResetState.Idle, reset.state.value)
    }

    @Test fun importingAClearedKeyAgainRestoresItForItsHosts() = runTest {
        reset().run()
        assertNull(keys.get(host.keyId)!!.sealedPrivateKey)
        keys.save(key.copy(id = "other", name = "again", sealedPrivateKey = "new"))
        assertEquals(listOf(key.copy(name = "again", sealedPrivateKey = "new")), keys.items.value)
    }
}
