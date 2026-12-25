package io.github.tildessh.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import io.github.tildessh.R

/**
 * Why the unlock prompt will only offer the screen lock, which the system doesn't say. Null if there is
 * nothing to explain.
 */
@StringRes
fun Context.noBiometricReason(): Int? =
    noBiometricReason(BiometricManager.from(this).canAuthenticate(BIOMETRIC_STRONG))

@StringRes
internal fun noBiometricReason(status: Int): Int? = when (status) {
    BiometricManager.BIOMETRIC_SUCCESS,
    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
    BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
    -> null
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> R.string.lock_biometric_none_enrolled
    // Lockout, a pending security update, or the sensor turned off in system settings.
    else -> R.string.lock_biometric_unavailable
}

/** Asks for a Class 3 biometric or the screen lock. Cancelling doesn't call [onError]. */
fun FragmentActivity.authenticate(
    title: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
) {
    val prompt = BiometricPrompt(
        this,
        ContextCompat.getMainExecutor(this),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                if (!cancelled) onError(errString.toString())
            }
        },
    )
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build(),
    )
}
