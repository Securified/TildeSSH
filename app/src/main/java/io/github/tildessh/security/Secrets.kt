package io.github.tildessh.security

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Encodes without an intermediate String. The caller wipes both arrays. */
fun CharArray.toUtf8Bytes(): ByteArray {
    val encoder = Charsets.UTF_8.newEncoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    // Sized for the worst case: growing would leave an unwiped copy behind.
    val out = ByteBuffer.allocate((size * encoder.maxBytesPerChar()).toInt())
    try {
        encoder.encode(CharBuffer.wrap(this), out, true)
        encoder.flush(out)
        return ByteArray(out.position()).also {
            out.flip()
            out.get(it)
        }
    } finally {
        out.array().fill(0)
    }
}

/** Decodes into a new array and wipes this one. */
fun ByteArray.decodeUtf8AndWipe(): CharArray {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    // UTF-8 never yields more chars than bytes.
    val out = CharBuffer.allocate(size)
    try {
        decoder.decode(ByteBuffer.wrap(this), out, true)
        decoder.flush(out)
        return CharArray(out.position()).also {
            out.flip()
            out.get(it)
        }
    } finally {
        out.array().fill('\u0000')
        fill(0)
    }
}

/** The caller wipes [password]. */
suspend fun SecretVault.sealPassword(password: CharArray): VaultResult<String> = withContext(Dispatchers.IO) {
    val bytes = password.toUtf8Bytes()
    try {
        seal(bytes, SecretKind.PASSWORD)
    } finally {
        bytes.fill(0)
    }
}

/** The caller wipes the result. If the caller is cancelled, withContext drops it, so it is wiped here instead. */
suspend fun SecretVault.unseal(sealed: String, kind: SecretKind): VaultResult<ByteArray> {
    var result: VaultResult<ByteArray>? = null
    try {
        return withContext(Dispatchers.IO) { open(sealed, kind).also { result = it } }
    } catch (e: CancellationException) {
        (result as? VaultResult.Ok)?.value?.fill(0)
        throw e
    }
}
