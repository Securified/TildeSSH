package io.github.tildessh.ui.host

import io.github.tildessh.data.model.Host
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostFormTest {
    private val valid = HostForm(hostname = "example.com", username = "root")

    @Test fun typedPasswordWinsOverPendingRemove() {
        assertEquals(PasswordAction.Replace, HostForm().passwordAction(typed = true))
        assertEquals(PasswordAction.Replace, HostForm(removeSavedPassword = true).passwordAction(typed = true))
    }

    @Test fun removeClearsSavedPasswordOnlyWhenNothingTyped() {
        assertEquals(PasswordAction.Remove, HostForm(removeSavedPassword = true).passwordAction(typed = false))
    }

    @Test fun blankPasswordKeepsSavedOne() {
        assertEquals(PasswordAction.Keep, HostForm().passwordAction(typed = false))
    }

    @Test fun portRange() {
        assertEquals(22, HostForm().portNumber)
        assertEquals(65535, HostForm(port = "65535").portNumber)
        assertNull(HostForm(port = "0").portNumber)
        assertNull(HostForm(port = "65536").portNumber)
        assertNull(HostForm(port = "").portNumber)
        assertTrue(HostForm(port = "").portError)
    }

    @Test fun hostAndUsernameRequired() {
        val blank = HostForm(hostname = "  ", username = " ")
        assertEquals(FieldError.Required, blank.hostnameError)
        assertTrue(blank.usernameError)
        assertFalse(blank.isValid)
        assertNull(valid.hostnameError)
        assertFalse(valid.usernameError)
        assertTrue(valid.isValid)
    }

    @Test fun hostnameRejectsWhatIsNotAnAddress() {
        listOf("root@example.com", "example.com:2222", "exa mple.com", "example.com/x", "host\u0000").forEach {
            assertEquals(it, FieldError.Invalid, HostForm(hostname = it).hostnameError)
        }
    }

    @Test fun hostnameAcceptsNamesAndIpAddresses() {
        listOf("example.com", " example.com ", "192.0.2.1", "2001:db8::1", "::1", "fe80::1%wlan0").forEach {
            assertNull(it, HostForm(hostname = it).hostnameError)
        }
    }

    @Test fun applyToTrimsAndKeepsTheRest() {
        val base = Host(hostname = "old", username = "old", sealedPassword = "sealed", lastUsed = 5L)
        val form = HostForm(name = " Box ", hostname = " example.com ", port = "2222", username = " me ", group = "  ")
        val host = form.applyTo(base)
        assertEquals(base.id, host.id)
        assertEquals("Box", host.name)
        assertEquals("example.com", host.hostname)
        assertEquals(2222, host.port)
        assertEquals("me", host.username)
        assertNull(host.group)
        assertEquals("sealed", host.sealedPassword)
        assertEquals(5L, host.lastUsed)
    }
}
