package io.github.tildessh.security

import androidx.biometric.BiometricManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLockTest {
    @Test fun screenLockIsGoneOnlyWhenBothServicesSaySo() {
        assertTrue(screenLockRemoved(hasScreenLock = false, BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED))
        assertFalse(screenLockRemoved(hasScreenLock = true, BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED))
        listOf(
            BiometricManager.BIOMETRIC_SUCCESS,
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
            BiometricManager.BIOMETRIC_STATUS_UNKNOWN,
        ).forEach { assertFalse(screenLockRemoved(hasScreenLock = false, it)) }
    }
}
