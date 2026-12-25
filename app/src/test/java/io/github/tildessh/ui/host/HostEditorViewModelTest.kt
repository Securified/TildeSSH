package io.github.tildessh.ui.host

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.SavedStateHandle
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.KeyRepository
import io.github.tildessh.data.storage.ListStore
import io.github.tildessh.data.LoadError
import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.data.storage.JsonStore
import io.github.tildessh.security.FakeVault
import io.github.tildessh.security.VaultFailure
import io.github.tildessh.ui.keys.deleteKeyAndDetachHosts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class HostEditorViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val vault = FakeVault()
    private val host = Host(name = "old", hostname = "example", username = "me", sealedPassword = vault.sealed("old"))
    private val folder by lazy { tmp.newFolder() }
    private lateinit var hosts: HostRepository
    private lateinit var keys: KeyRepository
    private val savedState = SavedStateHandle()

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun TestScope.editor(host: Host = this@HostEditorViewModelTest.host): HostEditorViewModel {
        hosts = HostRepository(JsonStore(File(folder, "hosts.json"), ListSerializer(Host.serializer())), backgroundScope)
        keys = KeyRepository(JsonStore(File(folder, "keys.json"), ListSerializer(SshKey.serializer())), backgroundScope)
        hosts.upsert(host)
        return HostEditorViewModel(hosts, keys, vault, host.id, savedState).apply { edit { it.copy(name = "new") } }
    }

    /** Null once saved. */
    private suspend fun HostEditorViewModel.save(): VaultFailure? {
        val result = CompletableDeferred<VaultFailure?>()
        save(onDone = { result.complete(null) }, onSealFailed = { result.complete(it) })
        return result.await()
    }

    @Test fun recreationRestoresTheFormButRequiresPasswordReentry() = runTest {
        val first = editor()
        keys.upsert(SshKey("k2", "other", "ssh-ed25519", "SHA256:y", "ssh-ed25519 BBBB", null))
        first.edit {
            it.copy(
                hostname = "new.example",
                port = "2222",
                username = "newuser",
                group = "servers",
                keyId = "k2",
                removeSavedPassword = true,
                showErrors = true,
            )
        }
        first.password.setTextAndPlaceCursorAtEnd("not saved")
        val expected = first.form.value

        val recreated = editor()
        assertEquals(expected, recreated.form.value)
        assertEquals("", recreated.password.text.toString())
        assertEquals(PasswordAction.Remove, recreated.form.value.passwordAction(recreated.password.text.isNotEmpty()))

        assertNull(recreated.save())
        assertEquals(host.copy(
            name = "new",
            hostname = "new.example",
            port = 2222,
            username = "newuser",
            group = "servers",
            keyId = "k2",
            sealedPassword = null,
        ), hosts.get(host.id))
    }

    @Test fun nothingIsSavedWhenThePasswordCantBeSealed() = runTest {
        VaultFailure.entries.forEach { failure ->
            val editor = editor()
            editor.password.setTextAndPlaceCursorAtEnd("typed")
            vault.failure = failure
            assertEquals(failure, editor.save())
            assertEquals(host, hosts.get(host.id))
        }
    }

    @Test fun canSaveAgainWithoutTypingThePasswordAgain() = runTest {
        val editor = editor()
        editor.password.setTextAndPlaceCursorAtEnd("typed")
        vault.failure = VaultFailure.TryAgain
        editor.save()

        vault.failure = null
        assertNull(editor.save())
        assertEquals(host.copy(name = "new", sealedPassword = vault.sealed("typed")), hosts.get(host.id))
        assertEquals("", editor.password.text.toString())
    }

    @Test fun aFailedWriteKeepsTheTypedPassword() = runTest {
        val editor = editor()
        editor.password.setTextAndPlaceCursorAtEnd("typed")
        val failed = async(start = CoroutineStart.UNDISPATCHED) { hosts.writeFailed.first() }
        assertTrue(folder.deleteRecursively())
        editor.save(onDone = { error("nothing was saved") }, onSealFailed = { error("the vault works") })
        failed.await()

        folder.mkdir()
        assertNull(editor.save())
        assertEquals(vault.sealed("typed"), hosts.get(host.id)?.sealedPassword)
    }

    /** The editor can stay open after saving when another screen has opened over it. */
    @Test fun canSaveAgainAfterSaving() = runTest {
        val editor = editor()
        editor.save()
        editor.edit { it.copy(name = "newer") }
        editor.save()
        assertEquals("newer", hosts.get(host.id)?.name)
    }

    /** A second tap on Save while the editor closes. */
    @Test fun savingTwiceKeepsThePasswordTypedAfterRemovingTheOldOne() = runTest {
        val editor = editor()
        editor.edit { it.copy(removeSavedPassword = true) }
        editor.password.setTextAndPlaceCursorAtEnd("typed")
        repeat(2) { editor.save() }
        assertEquals(vault.sealed("typed"), hosts.get(host.id)?.sealedPassword)
    }

    @Test fun aKeyMissingFromAnUnreadableListStaysWithItsHost() = runTest {
        File(folder, "keys.json").mkdir()
        val withKey = host.copy(keyId = "lost")
        val editor = editor(withKey)
        keys.loaded.first { it }
        assertEquals(LoadError.UNREADABLE, keys.loadError.value)
        editor.save()
        assertEquals("lost", hosts.get(host.id)?.keyId)
    }

    @Test fun aHostSaveCannotRaceKeyDeletionIntoADanglingReference() = runTest {
        val key = SshKey("k", "laptop", "ssh-ed25519", "SHA256:x", "ssh-ed25519 AAAA", null)
        val detachCompleted = CountDownLatch(1)
        val finishDeletion = CountDownLatch(1)
        val file = File(folder, "keys.json")
        val delegate = JsonStore(file, ListSerializer(SshKey.serializer()))
        val blockingStore = object : ListStore<SshKey> {
            override fun read() = delegate.read()
            override fun write(items: List<SshKey>) {
                if (items.none { it.id == key.id }) {
                    detachCompleted.countDown()
                    check(finishDeletion.await(5, TimeUnit.SECONDS)) { "Timed out waiting to finish deletion" }
                }
                delegate.write(items)
            }
        }
        hosts = HostRepository(JsonStore(File(folder, "hosts.json"), ListSerializer(Host.serializer())), backgroundScope)
        keys = KeyRepository(blockingStore, backgroundScope)
        hosts.upsert(host.copy(keyId = key.id))
        keys.upsert(key)
        val editor = HostEditorViewModel(hosts, keys, vault, host.id, SavedStateHandle()).apply {
            edit { it.copy(name = "new") }
        }
        val deleting = async(Dispatchers.IO) { deleteKeyAndDetachHosts(key.id, keys, hosts) }
        try {
            assertTrue(detachCompleted.await(5, TimeUnit.SECONDS))
            val saving = async { editor.save() }
            runCurrent()
            finishDeletion.countDown()
            assertTrue(deleting.await())
            assertNull(saving.await())
        } finally {
            finishDeletion.countDown()
        }

        assertNull(keys.get(key.id))
        assertNull(hosts.get(host.id)?.keyId)
    }

    @Test fun aDeletedKeyIsRemovedFromItsHost() = runTest {
        val editor = editor(host.copy(keyId = "deleted"))
        keys.loaded.first { it }
        editor.save()
        assertNull(hosts.get(host.id)?.keyId)
    }

    @Test fun savingWithoutANewPasswordDoesntNeedTheVault() = runTest {
        val editor = editor()
        vault.failure = VaultFailure.KeyLost
        assertNull(editor.save())
        assertEquals(host.copy(name = "new"), hosts.get(host.id))
    }
}
