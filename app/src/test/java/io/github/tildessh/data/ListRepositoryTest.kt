package io.github.tildessh.data

import io.github.tildessh.data.model.Snippet
import io.github.tildessh.data.model.SshKey
import io.github.tildessh.data.storage.JsonStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ListRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val snippet = Snippet(name = "a", command = "ls")

    private fun store(file: File) = JsonStore(file, ListSerializer(Snippet.serializer()))

    private fun TestScope.repository(file: File) =
        ListRepository(store(file), backgroundScope, StandardTestDispatcher(testScheduler), idOf = Snippet::id)
            .also { runCurrent() }

    @Test fun changesAreWrittenThrough() = runTest {
        val f = File(tmp.root, "s.json")
        val repo = repository(f)
        repo.upsert(snippet)
        assertEquals(listOf(snippet), store(f).read().items)
        repo.delete(snippet.id)
        assertEquals(emptyList<Snippet>(), store(f).read().items)
        assertNull(repo.loadError.value)
    }

    @Test fun modifyChangesOnlyAnItemThatIsStillThere() = runTest {
        val f = File(tmp.root, "s.json")
        val repo = repository(f)
        val other = Snippet(name = "a", command = "df")
        repo.upsert(snippet)
        repo.upsert(other)
        assertTrue(repo.modify(snippet.id) { it.copy(name = "b") })
        assertEquals(listOf(snippet.copy(name = "b"), other), store(f).read().items)
        repo.delete(snippet.id)
        repo.modify(snippet.id) { it.copy(name = "c") }
        assertEquals(listOf(other), store(f).read().items)
    }

    @Test fun aDeletedItemIsRestoredWhereItWas() = runTest {
        val f = File(tmp.root, "s.json")
        val repo = repository(f)
        val all = listOf("ls", "df", "ps").map { Snippet(name = it, command = it) }
        all.forEach { repo.upsert(it) }
        repo.delete(all[1].id)
        repo.restore(all[1], 1)
        assertEquals(all, store(f).read().items)
        // The list is now shorter than the old position.
        repo.delete(all[2].id)
        repo.delete(all[0].id)
        repo.restore(all[2], 2)
        assertEquals(all.drop(1), store(f).read().items)
    }

    @Test fun corruptFileIsReportedAndItsCopyOutlivesNewSaves() = runTest {
        val f = File(tmp.root, "s.json").apply { writeText("{not json") }
        val repo = repository(f)
        assertEquals(LoadError.DAMAGED, repo.loadError.value)
        repo.upsert(snippet)
        assertEquals("{not json", tmp.root.listFiles { file -> ".corrupt-" in file.name }!!.single().readText())
        assertEquals(listOf(snippet), store(f).read().items)
    }

    @Test fun savingAKeyAgainRestoresEveryCopyUnderItsId() = runTest {
        val keys = KeyRepository(JsonStore(File(tmp.root, "k.json"), ListSerializer(SshKey.serializer())), backgroundScope)
        fun key(id: String, fingerprint: String, sealed: String?) = SshKey(id, "laptop", "ssh-ed25519", fingerprint, "ssh-ed25519 AAAA", sealed)
        val other = key("c", "SHA256:y", null)
        listOf(key("a", "SHA256:x", null), key("b", "SHA256:x", null), other).forEach { keys.upsert(it) }

        keys.save(key("new", "SHA256:x", "sealed"))
        assertEquals(listOf(key("a", "SHA256:x", "sealed"), key("b", "SHA256:x", "sealed"), other), keys.items.value)
        val added = key("d", "SHA256:z", "sealed")
        keys.save(added)
        assertEquals(added, keys.items.value.last())
        assertEquals(4, keys.items.value.size)
    }

    /** A missing directory makes every write fail. */
    @Test fun failedSaveIsReportedAndDropped() = runTest {
        val repo = repository(File(tmp.root, "missing/s.json"))
        var reported = false
        backgroundScope.launch { repo.writeFailed.collect { reported = true } }
        runCurrent()
        assertFalse(repo.upsert(snippet))
        runCurrent()
        assertTrue(reported)
        assertEquals(emptyList<Snippet>(), repo.items.value)
    }

    /** The cancel lands after the file is written and before the caller hears of it. */
    @Test fun aSaveWhoseScreenIsClosedStillReachesTheList() = runTest {
        val f = File(tmp.root, "s.json")
        val repo = repository(f)
        repo.upsert(snippet)
        val deleting = launch { repo.delete(snippet.id) }
        launch {
            yield()
            deleting.cancel()
        }
        runCurrent()
        assertEquals(emptyList<Snippet>(), store(f).read().items)
        assertEquals(emptyList<Snippet>(), repo.items.value)
    }

    /** A directory stands in for a file that exists but can't be read. */
    @Test fun unreadableFileIsNeverOverwrittenAndChangesAreReportedAsUnsaved() = runTest {
        val f = File(tmp.root, "s.json").apply { mkdir() }
        val repo = repository(f)
        assertEquals(LoadError.UNREADABLE, repo.loadError.value)
        var reported = false
        backgroundScope.launch { repo.writeFailed.collect { reported = true } }
        runCurrent()
        assertTrue(repo.upsert(snippet))
        runCurrent()
        assertTrue(reported)
        assertEquals(listOf(snippet), repo.items.value)
        assertTrue(f.isDirectory)
    }
}
