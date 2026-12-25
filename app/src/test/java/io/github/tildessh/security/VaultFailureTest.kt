package io.github.tildessh.security

import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException

class VaultFailureTest {
    @Test fun onlyADeadKeyIsLost() {
        assertEquals(VaultFailure.KeyLost, vaultFailure(UnrecoverableKeyException()))
        assertEquals(VaultFailure.TryAgain, vaultFailure(UnrecoverableKeyException().apply { initCause(ProviderException()) }))
    }

    @Test fun tamperedOrForeignSecretIsUnreadable() = assertEquals(VaultFailure.Unreadable, vaultFailure(AEADBadTagException()))

    @Test fun anythingUnclearCanBeTriedAgain() {
        listOf(ProviderException(), KeyStoreException(), InvalidKeyException()).forEach {
            assertEquals(VaultFailure.TryAgain, vaultFailure(it))
        }
    }
}
