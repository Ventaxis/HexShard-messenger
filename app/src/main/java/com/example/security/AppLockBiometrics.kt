package com.example.security

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal

/**
 * Thin wrapper over the platform BiometricPrompt (API 28+).
 * No androidx.biometric dependency is used.
 */
object AppLockBiometrics {

    /** Whether the device currently has an enrolled, usable biometric. Never throws. */
    fun isAvailable(context: Context): Boolean {
        return try {
            val manager = context.getSystemService(BiometricManager::class.java) ?: return false
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Shows the platform BiometricPrompt. Callbacks are delivered on the main
     * thread. All failures (no hardware, cancelled, etc.) fall back to [onError]
     * so the PIN field is always usable.
     */
    fun authenticate(
        activity: Activity,
        isRussian: Boolean,
        cancellationSignal: CancellationSignal,
        onSuccess: () -> Unit,
        onError: () -> Unit
    ) {
        try {
            val builder = BiometricPrompt.Builder(activity)
                .setTitle(if (isRussian) "Разблокировка HexShard" else "Unlock HexShard")
                .setSubtitle(
                    if (isRussian) "Подтвердите личность, чтобы продолжить"
                    else "Confirm your identity to continue"
                )
                .setNegativeButton(
                    if (isRussian) "Использовать PIN" else "Use PIN",
                    activity.mainExecutor
                ) { _, _ -> onError() }
            // Match isAvailable(): canAuthenticate(BIOMETRIC_WEAK). Without an
            // explicit authenticator set, the platform prompt defaults to
            // BIOMETRIC_STRONG when a negative button is present, so a weak-only
            // face unlock would make every prompt fail immediately.
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            val prompt = builder.build()
            prompt.authenticate(
                cancellationSignal,
                activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        onError()
                    }

                    override fun onAuthenticationFailed() {
                        // Single mismatch: the system prompt stays open for retry.
                    }
                }
            )
        } catch (_: Throwable) {
            onError()
        }
    }
}
