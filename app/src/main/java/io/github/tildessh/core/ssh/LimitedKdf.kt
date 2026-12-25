package io.github.tildessh.core.ssh

import com.jcraft.jsch.Buffer
import com.jcraft.jsch.JSch
import com.jcraft.jsch.asn1.ASN1
import com.jcraft.jsch.bc.Argon2
import com.jcraft.jsch.bc.SCrypt
import com.jcraft.jsch.jbcrypt.JBCrypt
import com.jcraft.jsch.jce.PBKDF2
import java.math.BigInteger

/*
 * A key file sets the cost of its own passphrase protection, so a hostile one could hang the import or
 * exhaust memory. JSch only caps bcrypt, at hours of work. These limits allow about a minute on a phone,
 * far above ssh-keygen's and PuTTYgen's defaults.
 */

internal const val MAX_BCRYPT_ROUNDS = 4096
internal const val MAX_PBKDF2_ITERATIONS = 10_000_000

/** Has to fit in an app's heap. */
internal const val MAX_KDF_MEMORY_KIB = 128L * 1024

/** Memory times passes over it. */
internal const val MAX_KDF_WORK_KIB = 8L * 1024 * 1024

/** Not an Exception: JSch swallows those while decrypting PKCS#8 and reports a wrong passphrase. */
internal class KdfTooCostly : Throwable()

/** JSch creates these by name, so proguard-rules.pro keeps their constructors. */
internal fun limitKdfCosts() {
    JSch.setConfig("bcrypt", LimitedBcrypt::class.java.name)
    for (variant in listOf("Argon2d", "Argon2i", "Argon2id")) JSch.setConfig(variant, LimitedArgon2::class.java.name)
    JSch.setConfig("pbkdf2", LimitedPbkdf2::class.java.name)
    JSch.setConfig("scrypt", LimitedScrypt::class.java.name)
}

/** OpenSSH format. */
internal class LimitedBcrypt : JBCrypt() {
    override fun initWithOpenSSHv1KDFOptions(options: ByteArray) {
        val buffer = Buffer(options)
        buffer.getString() // the salt
        val rounds = buffer.getInt()
        if (rounds !in 0..MAX_BCRYPT_ROUNDS) throw KdfTooCostly()
        super.initWithOpenSSHv1KDFOptions(options)
    }
}

/** PuTTY v3 format. */
internal class LimitedArgon2 : Argon2() {
    override fun initWithPPKv3Header(header: Map<String, String>) {
        fun value(name: String) = header[name]?.toInt()?.toLong() ?: 0
        // Every lane needs at least 8 KiB, whatever the memory setting says.
        val memory = maxOf(value("Argon2-Memory"), 8 * value("Argon2-Parallelism"))
        if (memory > MAX_KDF_MEMORY_KIB || memory * value("Argon2-Passes") > MAX_KDF_WORK_KIB) throw KdfTooCostly()
        super.initWithPPKv3Header(header)
    }

    override fun getKey(passphrase: ByteArray, size: Int): ByteArray = inHeap { super.getKey(passphrase, size) }
}

/** PKCS#8 format. */
internal class LimitedPbkdf2 : PBKDF2() {
    override fun initWithASN1(params: ByteArray) {
        if (integers(params, 1..1).single() > MAX_PBKDF2_ITERATIONS.toBigInteger()) throw KdfTooCostly()
        super.initWithASN1(params)
    }
}

/** PKCS#8 format. */
internal class LimitedScrypt : SCrypt() {
    override fun initWithASN1(params: ByteArray) {
        val (n, r, p) = integers(params, 1..3)
        // In scrypt's 128-byte units, 8 to a KiB.
        val memory = r * (n + p)
        val work = r * n * p
        if (memory > (MAX_KDF_MEMORY_KIB * 8).toBigInteger() || work > (MAX_KDF_WORK_KIB * 8).toBigInteger()) throw KdfTooCostly()
        super.initWithASN1(params)
    }

    override fun getKey(passphrase: ByteArray, size: Int): ByteArray = inHeap { super.getKey(passphrase, size) }
}

/** The phone may not have that much memory even within the limits. */
private inline fun inHeap(derive: () -> ByteArray): ByteArray = try {
    derive()
} catch (_: OutOfMemoryError) {
    throw KdfTooCostly()
}

/** BigInteger, since JSch reports a number too big for an Int as a malformed key. */
private fun integers(params: ByteArray, fields: IntRange) = ASN1(params).contents.slice(fields).map { BigInteger(it.content) }
