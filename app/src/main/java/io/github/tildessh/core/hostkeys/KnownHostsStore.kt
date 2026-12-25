package io.github.tildessh.core.hostkeys

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.UserInfo
import io.github.tildessh.data.storage.writeAtomically
import java.io.File
import java.util.Base64

data class KnownHost(val host: String, val type: String, val fingerprint: String)

internal fun HostKey.toKnownHost(jsch: JSch) = KnownHost(host, type, getFingerPrint(jsch))

/**
 * The known_hosts file. Every access loads it under one lock, so sessions can't erase each other's pins.
 * JSch only gets an in-memory copy, because its own file writes aren't atomic and swallow errors.
 */
class KnownHostsStore(private val file: File) {
    private val lock = Any()

    /** Changes made by [block] are discarded. */
    fun <T> read(block: (HostKeyRepository) -> T): T = synchronized(lock) { block(load()) }

    fun <T> edit(block: (HostKeyRepository) -> T): T = synchronized(lock) {
        val repo = load()
        block(repo).also { save(repo) }
    }

    fun list(): List<KnownHost> {
        val jsch = JSch()
        return read { repo -> repo.hostKey.orEmpty().map { it.toKnownHost(jsch) } }
    }

    fun remove(host: String, type: String) = edit { repo -> repo.remove(host, type) }

    /** JSch's own reader cuts off long lines and then gives up on the whole file. */
    private fun load(): HostKeyRepository {
        val repo = JSch().hostKeyRepository
        if (file.exists()) file.readLines().filter { it.isNotBlank() }.forEach { repo.add(parse(it), null as UserInfo?) }
        return repo
    }

    /** An unreadable pin is kept without its key, so its host gets the changed-key warning. */
    private fun parse(line: String): HostKey {
        val fields = line.split(' ')
        return try {
            HostKey(fields[0], Base64.getDecoder().decode(fields[2]))
        } catch (_: Exception) {
            HostKey(fields[0], UNREADABLE, ByteArray(0))
        }
    }

    private fun save(repo: HostKeyRepository) {
        val text = repo.hostKey.orEmpty().joinToString("") { it.toLine() }
        file.writeAtomically(text.toByteArray(Charsets.UTF_8))
    }

    private fun HostKey.toLine() = "$host $type $key\n"

    private companion object {
        /** Not HostKey.UNKNOWN: JSch leaves those keys out of its answers. */
        const val UNREADABLE = 99
    }
}
