package io.github.tildessh.core.hostkeys

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import java.io.ByteArrayOutputStream
import java.util.Base64

internal object TestKeys {
    val ecdsa by lazy { publicKeyBlob(KeyPair.ECDSA, 256) }
    val ecdsa2 by lazy { publicKeyBlob(KeyPair.ECDSA, 256) }
    val rsa by lazy { publicKeyBlob(KeyPair.RSA, 2048) }
    val rsa2040 by lazy { publicKeyBlob(KeyPair.RSA, 2040) }

    private fun publicKeyBlob(type: Int, size: Int): ByteArray {
        val kp = KeyPair.genKeyPair(JSch(), type, size)
        try {
            val line = ByteArrayOutputStream().also { kp.writePublicKey(it, "") }.toString().trim()
            return Base64.getDecoder().decode(line.split(" ")[1])
        } finally {
            kp.dispose()
        }
    }
}
