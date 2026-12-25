package io.github.tildessh.security

import android.security.KeyStoreException
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Bound into the ciphertext, so one kind can't be opened as another. */
enum class SecretKind(internal val label: String) {
    PASSWORD("password"),
    PRIVATE_KEY("private-key"),
}

sealed interface VaultResult<out T> {
    /** Not a data class, whose toString would print the secret. */
    class Ok<out T>(val value: T) : VaultResult<T>
}

enum class VaultFailure : VaultResult<Nothing> {
    /** The phone was locked or the Keystore didn't answer properly. The secret may still be fine. */
    TryAgain,

    /** This secret can't be opened any more, but new ones can be sealed. */
    Unreadable,

    /** Nothing can be opened or sealed until the key is replaced. */
    KeyLost,
}

interface SecretVault {
    /** Blocking. Call off the main thread. */
    fun seal(plain: ByteArray, kind: SecretKind): VaultResult<String>

    /** Blocking. Call off the main thread. The caller wipes the result. */
    fun open(sealed: String, kind: SecretKind): VaultResult<ByteArray>
}

/**
 * AES-256-GCM with a non-exportable Android Keystore key, in StrongBox if the device has it and in the TEE
 * otherwise.
 *
 * The key needs an unlocked device, so nothing can be decrypted while the phone is locked. It doesn't need
 * user authentication for each use: that is App lock's job.
 */
class KeystoreVault : SecretVault {
    private val _keyLost = MutableStateFlow(false)

    val keyLost: StateFlow<Boolean> = _keyLost.asStateFlow()

    // Synchronized, so replaceKey can't delete the key during another operation.
    @Synchronized
    override fun seal(plain: ByteArray, kind: SecretKind): VaultResult<String> =
        attempt { SealedBox.seal(storedKey() ?: generate(), plain, kind) }

    @Synchronized
    override fun open(sealed: String, kind: SecretKind): VaultResult<ByteArray> = attempt {
        // Not KeyLost: the next seal makes a new key.
        val key = storedKey() ?: return VaultFailure.Unreadable
        SealedBox.open(key, sealed, kind)
    }

    /** Creates the key before it is needed, and notices a lost one early. */
    fun warmUp() {
        seal(ByteArray(0), SecretKind.PASSWORD)
    }

    /** Blocking. Nothing sealed before can ever be opened again. */
    @Synchronized
    fun replaceKey(): VaultResult<Unit> = attempt {
        keyStore().deleteEntry(ALIAS)
        generate()
    }

    /** Catches only what the Keystore and ciphers are documented to throw. Anything else is a bug. */
    private inline fun <T> attempt(block: () -> T): VaultResult<T> {
        val result: VaultResult<T> = try {
            VaultResult.Ok(block())
        } catch (e: GeneralSecurityException) {
            vaultFailure(e)
        } catch (e: ProviderException) {
            vaultFailure(e)
        } catch (_: IllegalArgumentException) {
            VaultFailure.Unreadable // not in SealedBox's format
        }
        when (result) {
            is VaultResult.Ok -> _keyLost.value = false
            VaultFailure.KeyLost -> _keyLost.value = true
            else -> Unit
        }
        return result
    }

    private fun keyStore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun storedKey() = keyStore().getKey(ALIAS, null) as? SecretKey

    private fun generate(): SecretKey = try {
        generate(strongBox = true)
    } catch (_: StrongBoxUnavailableException) {
        generate(strongBox = false)
    }

    private fun generate(strongBox: Boolean): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_BITS)
                    .setRandomizedEncryptionRequired(true)
                    .setUnlockedDeviceRequired(true)
                    .setIsStrongBoxBacked(strongBox)
                    .build(),
            )
        }.generateKey()

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"

        // Renaming this loses every saved secret.
        const val ALIAS = "tilde-vault-v1"
        const val KEY_BITS = 256
    }
}

/** The exception with the Keystore's error code is somewhere in the cause chain. */
internal fun vaultFailure(e: Exception): VaultFailure {
    val causes = generateSequence<Throwable>(e) { it.cause }.take(MAX_CAUSES).toList()
    val code = causes.firstNotNullOfOrNull { it as? KeyStoreException }?.numericErrorCode
    return when {
        causes.any { it is KeyPermanentlyInvalidatedException } -> VaultFailure.KeyLost
        code == KeyStoreException.ERROR_KEY_CORRUPTED || code == KeyStoreException.ERROR_KEY_DOES_NOT_EXIST -> VaultFailure.KeyLost
        // How KeyStore.getKey reports an invalidated key. For other failures it gives a cause.
        e is UnrecoverableKeyException && e.cause == null -> VaultFailure.KeyLost
        e is AEADBadTagException -> VaultFailure.Unreadable
        else -> VaultFailure.TryAgain
    }
}

private const val MAX_CAUSES = 8

/**
 * base64( version(1) | iv(12) | ciphertext+tag(16) ). The version and the [SecretKind] are authenticated as
 * associated data. Separate from the Keystore so it can be tested on the JVM.
 */
internal object SealedBox {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val VERSION: Byte = 1
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16
    private const val HEADER_BYTES = 1 + IV_BYTES

    fun seal(key: SecretKey, plain: ByteArray, kind: SecretKind): String {
        // The Keystore insists on generating the IV itself.
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "Unexpected GCM IV size ${iv.size}" }
        cipher.updateAAD(associatedData(kind))
        val body = cipher.doFinal(plain)
        val out = ByteBuffer.allocate(HEADER_BYTES + body.size).put(VERSION).put(iv).put(body)
        return Base64.getEncoder().encodeToString(out.array())
    }

    /** Throws IllegalArgumentException for malformed input, AEADBadTagException if tampered with or of another kind. */
    fun open(key: SecretKey, sealed: String, kind: SecretKind): ByteArray {
        val bytes = Base64.getDecoder().decode(sealed)
        require(bytes.size >= HEADER_BYTES + TAG_BYTES && bytes[0] == VERSION) { "Not a sealed secret" }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * Byte.SIZE_BITS, bytes, 1, IV_BYTES))
        }
        cipher.updateAAD(associatedData(kind))
        return cipher.doFinal(bytes, HEADER_BYTES, bytes.size - HEADER_BYTES)
    }

    private fun associatedData(kind: SecretKind) = byteArrayOf(VERSION) + kind.label.toByteArray(Charsets.UTF_8)
}
