package io.github.tildessh.core.hostkeys

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.UserInfo
import io.github.tildessh.core.ssh.CryptoPolicy
import io.github.tildessh.core.ssh.HostKeyPrompt
import io.github.tildessh.core.ssh.HostKeyTooBigException
import java.math.BigInteger
import java.nio.ByteBuffer

class WeakHostKeyException(val bits: Int) : JSchException("RSA host key is too short ($bits bits)")

/**
 * Trust-on-first-use host key checking that asks the user.
 *
 * JSch only compares keys of the same type, so an attacker offering another type would look like a new
 * host. Here any pinned key that doesn't match counts as a change. JSch also falls back from "[host]:port"
 * to "host", which would mix up the pins of different ports.
 *
 * Needs StrictHostKeyChecking=yes, with which JSch rejects anything that this doesn't return OK for.
 */
class HostKeyVerifier(
    private val store: KnownHostsStore,
    /** Blocks until the user answers. */
    private val decide: (HostKeyPrompt) -> Boolean,
) : HostKeyRepository {

    override fun check(host: String, key: ByteArray): Int {
        if (key.size > CryptoPolicy.MAX_HOST_KEY_BYTES) throw HostKeyTooBigException()
        val offered = HostKey(canonical(host), key)
        if (offered.type == RSA) {
            val bits = rsaModulusBits(key)
            if (bits < CryptoPolicy.MIN_RSA_BITS) throw WeakHostKeyException(bits)
        }
        val jsch = JSch()
        while (true) {
            val pinned = store.read { pinsFor(it, host) }
            if (pinned.any { it.key == offered.key }) return HostKeyRepository.OK

            val changed = pinned.isNotEmpty()
            val prompt = HostKeyPrompt(
                host = host,
                keyType = offered.type,
                fingerprint = offered.getFingerPrint(jsch),
                changed = changed,
                previous = pinned.map { it.toKnownHost(jsch) },
            )
            // Not under the file lock, since the user may take a while.
            if (!decide(prompt)) {
                return if (changed) HostKeyRepository.CHANGED else HostKeyRepository.NOT_INCLUDED
            }
            val saved = store.edit { repo ->
                // If another session changed these pins meanwhile, the answer was about the old ones.
                if (pinsFor(repo, host).map { it.key } != pinned.map { it.key }) return@edit false
                pinsFor(repo, host).forEach { repo.remove(it.host, it.type) }
                repo.add(offered, null as UserInfo?)
                true
            }
            if (saved) return HostKeyRepository.OK
        }
    }

    override fun add(hostkey: HostKey, ui: UserInfo?) =
        store.edit { repo -> repo.add(hostkey, ui) }

    override fun remove(host: String, type: String?) =
        store.edit { repo -> repo.remove(host, type) }

    override fun remove(host: String, type: String?, key: ByteArray?) =
        store.edit { repo -> repo.remove(host, type, key) }

    override fun getKnownHostsRepositoryID(): String = "tilde-known-hosts"

    override fun getHostKey(): Array<HostKey> = getHostKey(null, null)

    override fun getHostKey(host: String?, type: String?): Array<HostKey> = store.read { repo ->
        val pins = if (host == null) repo.hostKey.orEmpty().toList() else pinsFor(repo, host)
        pins.filter { type == null || it.type == type }.toTypedArray()
    }

    private fun pinsFor(repo: HostKeyRepository, host: String): List<HostKey> =
        repo.hostKey.orEmpty().filter { canonical(it.host) == canonical(host) }

    /** Capitals and a final dot don't make it another server. */
    private fun canonical(host: String) = host.lowercase().replace(".]:", "]:").removeSuffix(".")

    private companion object {
        const val RSA = "ssh-rsa"

        /** An ssh-rsa key blob is string type, mpint e, mpint n. */
        fun rsaModulusBits(blob: ByteArray): Int {
            val buf = ByteBuffer.wrap(blob)
            fun field(): ByteArray {
                val length = buf.int
                if (length < 0 || length > buf.remaining()) throw JSchException("Malformed RSA host key")
                return ByteArray(length).also { buf.get(it) }
            }
            field()
            field()
            return BigInteger(1, field()).bitLength()
        }
    }
}
