package io.github.tildessh.ui.host

import io.github.tildessh.data.model.SshKey
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyLabelsTest {
    private fun key(id: String, name: String, fingerprint: String) = SshKey(
        id = id,
        name = name,
        type = "ssh-ed25519",
        fingerprint = fingerprint,
        publicKey = "",
        sealedPrivateKey = "",
    )

    @Test fun onlySharedNamesShowAFingerprint() {
        val keys = listOf(
            key("1", "Work", "SHA256:abcdefghijkl"),
            key("2", "Home", "SHA256:mnopqrstuvwx"),
            key("3", "Work", "SHA256:ABCDEFGHIJKL"),
        )
        assertEquals(
            listOf(
                "1" to "Work (ssh-ed25519, abcdefgh…)",
                "2" to "Home (ssh-ed25519)",
                "3" to "Work (ssh-ed25519, ABCDEFGH…)",
            ),
            keyLabels(keys),
        )
    }
}
