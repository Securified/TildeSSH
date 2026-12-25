package io.github.tildessh.security

import android.app.KeyguardManager
import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL

fun Context.hasScreenLock(): Boolean = getSystemService(KeyguardManager::class.java).isDeviceSecure

/** [hasScreenLock] is also false when the system can't be asked, so the biometric service has to agree. */
fun Context.screenLockRemoved(): Boolean =
    screenLockRemoved(hasScreenLock(), BiometricManager.from(this).canAuthenticate(DEVICE_CREDENTIAL))

/** [credentialStatus] is a [BiometricManager.canAuthenticate] result for [DEVICE_CREDENTIAL]. */
internal fun screenLockRemoved(hasScreenLock: Boolean, credentialStatus: Int): Boolean =
    !hasScreenLock && credentialStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
