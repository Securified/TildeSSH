package io.github.tildessh.core.ssh

import com.jcraft.jsch.JSchException
import com.jcraft.jsch.bc.SignatureEd25519
import com.jcraft.jsch.jce.SignatureRSASHA256
import com.jcraft.jsch.jce.SignatureRSASHA512
import java.nio.ByteBuffer

/*
 * JSch verifies the host key's signature before asking the user about the key, and allocates whatever size
 * the signature claims, so anyone on the network could exhaust memory. Its ECDSA verifier has its own limit.
 *
 * JSch creates these by name, so proguard-rules.pro keeps their constructors.
 */

internal class LimitedEd25519 : SignatureEd25519() {
    override fun verify(sig: ByteArray) = isSignature(sig, "ssh-ed25519") && super.verify(sig)
}

internal class LimitedRsaSha256 : SignatureRSASHA256() {
    override fun setPubKey(e: ByteArray, n: ByteArray) {
        checkSize(e, n)
        super.setPubKey(e, n)
    }

    override fun verify(sig: ByteArray) = isSignature(sig, "rsa-sha2-256") && super.verify(sig)
}

internal class LimitedRsaSha512 : SignatureRSASHA512() {
    override fun setPubKey(e: ByteArray, n: ByteArray) {
        checkSize(e, n)
        super.setPubKey(e, n)
    }

    override fun verify(sig: ByteArray) = isSignature(sig, "rsa-sha2-512") && super.verify(sig)
}

private fun checkSize(e: ByteArray, n: ByteArray) {
    if (e.size + n.size > CryptoPolicy.MAX_HOST_KEY_BYTES) throw HostKeyTooBigException()
}

internal class HostKeyTooBigException : JSchException("The server's host key is too big")

/** Whether [blob] is the name [algorithm] and one signature whose stated length is its real one. */
internal fun isSignature(blob: ByteArray, algorithm: String): Boolean {
    val name = algorithm.toByteArray()
    val start = ByteBuffer.allocate(Int.SIZE_BYTES + name.size).putInt(name.size).put(name).array()
    val signature = start.size + Int.SIZE_BYTES
    return blob.size >= signature && blob.copyOf(start.size).contentEquals(start) &&
        ByteBuffer.wrap(blob).getInt(start.size) == blob.size - signature
}
