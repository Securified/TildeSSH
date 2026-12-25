package io.github.tildessh.core.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthMethodsTest {
    /** A refused key or an OTP step still needs a prompt, including on password-only servers. */
    @Test fun keyOnly() = assertEquals("publickey,password,keyboard-interactive", authMethods(hasKey = true, hasPassword = false))

    @Test fun passwordOnly() = assertEquals("password,keyboard-interactive", authMethods(hasKey = false, hasPassword = true))

    @Test fun neitherAsksTheUser() = assertEquals("password,keyboard-interactive", authMethods(hasKey = false, hasPassword = false))

    @Test fun bothTriesKeyFirst() =
        assertEquals("publickey,password,keyboard-interactive", authMethods(hasKey = true, hasPassword = true))

    @Test fun savedPasswordAnswersPasswordPrompts() {
        listOf("Password:", "password: ", "Password for alice@example:", "alice@example's password:", "Password for user1@web10:")
            .forEach { assertTrue(it, looksLikePassword(it)) }
    }

    @Test fun savedPasswordNeverAnswersOtherPrompts() {
        listOf(
            "One-time password:",
            "One time password:",
            "OTP password:",
            "SMS password:",
            "Password 026:",
            "New password:",
            "Retype new password:",
            "Enter new UNIX password:",
            "Verification code:",
            "Password verification code:",
            "Passcode:",
            "Enter PASSCODE:",
        ).forEach { assertFalse(it, looksLikePassword(it)) }
    }
}
