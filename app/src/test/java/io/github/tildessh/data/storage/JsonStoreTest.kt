package io.github.tildessh.data.storage

import io.github.tildessh.data.model.Host
import io.github.tildessh.data.model.Snippet
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JsonStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(file: File) = JsonStore(file, ListSerializer(Snippet.serializer()))

    private fun copies() = tmp.root.listFiles { file -> file.name.startsWith("s.json.corrupt-") }!!.map { it.readText() }

    @Test fun missingFileIsEmpty() {
        val contents = store(File(tmp.root, "none.json")).read()
        assertEquals(emptyList<Snippet>(), contents.items)
        assertFalse(contents.damaged)
    }

    @Test fun roundTrip() {
        val f = File(tmp.root, "s.json")
        val items = listOf(Snippet(name = "a", command = "uptime"))
        store(f).write(items)
        assertEquals(items, store(f).read().items)
        assertFalse(File(tmp.root, "s.json.tmp").exists())
    }

    @Test fun damagedFileIsReportedAndCopiedOnce() {
        val f = File(tmp.root, "s.json").apply { writeText("{not json") }
        repeat(2) {
            val contents = store(f).read()
            assertTrue(contents.damaged)
            assertEquals(emptyList<Snippet>(), contents.items)
        }
        assertEquals(listOf("{not json"), copies())
    }

    @Test fun damagedEntryDoesNotHideTheOthers() {
        val text = """[{"id":"1","name":"a","command":"ls"},{"id":"2","name":"b"},null,{"id":"3","name":"c","command":"df"}]"""
        val f = File(tmp.root, "s.json").apply { writeText(text) }
        val contents = store(f).read()
        assertEquals(listOf("1", "3"), contents.items.map { it.id })
        assertTrue(contents.damaged)
        assertEquals(listOf(text), copies())
    }

    @Test fun unknownFieldsAreIgnored() {
        val f = File(tmp.root, "s.json").apply {
            writeText("""[{"id":"1","name":"a","command":"ls","future":true}]""")
        }
        assertEquals("ls", store(f).read().items.single().command)
    }

    @Test fun oldHostWithAuthFieldLoads() {
        val f = File(tmp.root, "h.json").apply {
            writeText("""[{"id":"1","hostname":"h","username":"u","auth":"KEY","keyId":"k"}]""")
        }
        val host = JsonStore(f, ListSerializer(Host.serializer())).read().items.single()
        assertEquals("k", host.keyId)
        assertNull(host.sealedPassword)
    }
}
