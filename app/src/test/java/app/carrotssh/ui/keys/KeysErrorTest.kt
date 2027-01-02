package app.carrotssh.ui.keys

import app.carrotssh.core.ssh.KeyTools
import app.carrotssh.security.VaultFailure
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class KeysErrorTest {
    @Test fun wrongPassphrase() = assertEquals(KeysEvent.WrongPassphrase, keysError(KeyTools.NeedsPassphrase()))

    @Test fun unsupportedKey() = assertEquals(KeysEvent.Unsupported, keysError(KeyTools.UnsupportedKey(null)))

    @Test fun onlyALostVaultKeyNeedsAReset() {
        assertEquals(KeysEvent.StorageLost, keysError(SealFailed(VaultFailure.KeyLost)))
        assertEquals(KeysEvent.Failed, keysError(SealFailed(VaultFailure.TryAgain)))
    }

    @Test fun costlyPassphrase() = assertEquals(KeysEvent.CostlyPassphrase, keysError(KeyTools.CostlyPassphrase()))

    @Test fun anythingElseFails() = assertEquals(KeysEvent.Failed, keysError(IOException()))
}
