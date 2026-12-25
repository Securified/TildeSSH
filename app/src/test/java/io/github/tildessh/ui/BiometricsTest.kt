package io.github.tildessh.ui

import androidx.biometric.BiometricManager
import io.github.tildessh.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BiometricsTest {
    @Test fun noHintWhenBiometricOffered() {
        assertNull(noBiometricReason(BiometricManager.BIOMETRIC_SUCCESS))
    }

    @Test fun noHintWithoutStrongBiometricHardware() {
        assertNull(noBiometricReason(BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE))
        assertNull(noBiometricReason(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED))
    }

    @Test fun nothingEnrolled() {
        assertEquals(
            R.string.lock_biometric_none_enrolled,
            noBiometricReason(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED),
        )
    }

    @Test fun unavailableForOtherReasons() {
        listOf(
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            BiometricManager.BIOMETRIC_STATUS_UNKNOWN,
        ).forEach { assertEquals(R.string.lock_biometric_unavailable, noBiometricReason(it)) }
    }
}
