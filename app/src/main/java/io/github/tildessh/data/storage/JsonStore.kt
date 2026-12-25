package io.github.tildessh.data.storage

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import java.io.File

interface ListStore<T> {
    fun read(): JsonStore.Contents<T>
    fun write(items: List<T>)
}

class JsonStore<T>(private val file: File, private val serializer: KSerializer<List<T>>) : ListStore<T> {

    /** If [damaged], [items] is what could still be read and a copy of the file was kept. */
    class Contents<T>(val items: List<T>, val damaged: Boolean)

    /** Throws IOException if the file can't be read, or is damaged and can't be copied. */
    override fun read(): Contents<T> {
        if (!file.exists()) return Contents(emptyList(), damaged = false)
        val bytes = file.readBytes()
        val text = bytes.decodeToString()
        parseOrNull { json.decodeFromString(serializer, text) }?.let { return Contents(it, damaged = false) }
        file.keepDamagedCopy(bytes)
        return Contents(readableEntries(text), damaged = true)
    }

    override fun write(items: List<T>) {
        file.writeAtomically(json.encodeToString(serializer, items).toByteArray(Charsets.UTF_8))
    }

    /** Parsed one by one, so a damaged entry doesn't take the others with it. */
    private fun readableEntries(text: String): List<T> {
        val entries = parseOrNull { json.parseToJsonElement(text) } as? JsonArray ?: return emptyList()
        return entries.mapNotNull { entry ->
            parseOrNull { json.decodeFromJsonElement(serializer, JsonArray(listOf(entry))).single() }
        }
    }

    /** Drops the parser's message, because it quotes the file. */
    private inline fun <R> parseOrNull(block: () -> R): R? = try {
        block()
    } catch (_: IllegalArgumentException) { // includes SerializationException
        null
    }

    private companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
