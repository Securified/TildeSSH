package io.github.tildessh.security

import java.util.Base64

/** Reversible, but bound to the kind and the current key. */
class FakeVault(@Volatile var failure: VaultFailure? = null) : SecretVault {
    private var key = 1

    /** To check that it was wiped. */
    var lastSealed: ByteArray? = null

    override fun seal(plain: ByteArray, kind: SecretKind): VaultResult<String> {
        failure?.let { return it }
        lastSealed = plain
        return VaultResult.Ok("${kind.name}:$key:${Base64.getEncoder().encodeToString(plain)}")
    }

    override fun open(sealed: String, kind: SecretKind): VaultResult<ByteArray> {
        failure?.let { return it }
        val prefix = "${kind.name}:$key:"
        if (!sealed.startsWith(prefix)) return VaultFailure.Unreadable
        return VaultResult.Ok(Base64.getDecoder().decode(sealed.removePrefix(prefix)))
    }

    fun replaceKey() {
        key++
        failure = null
    }

    fun sealed(text: String, kind: SecretKind = SecretKind.PASSWORD): String = seal(text.toByteArray(), kind).value()
}

fun <T> VaultResult<T>.value(): T = (this as VaultResult.Ok).value
