package com.example.security

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.util.Base64
import android.view.Window
import android.view.WindowManager
import com.example.data.SecurePrefsManager
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * App lock (S-1) + screenshot protection (P2-4) helper.
 *
 * The PIN is never stored in plaintext: only a random 16-byte salt and a
 * 256-bit PBKDF2-HMAC-SHA256 hash are persisted in EncryptedSharedPreferences
 * (see [SecurePrefsManager]). Verification uses a constant-time comparison.
 */
object AppLockManager {

    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    const val PIN_MIN_LENGTH = 4
    const val PIN_MAX_LENGTH = 6

    private val secureRandom = SecureRandom()

    /** PIN must be 4-6 ASCII digits. */
    fun isValidPin(pin: String): Boolean {
        return pin.length in PIN_MIN_LENGTH..PIN_MAX_LENGTH && pin.all { it.isDigit() }
    }

    /**
     * True only when the user enabled app lock AND a usable PIN hash exists.
     * Failures (broken Keystore/prefs) fail open on the UI check so a corrupt
     * preference can never brick startup.
     */
    fun isLockEnabled(context: Context): Boolean {
        return try {
            SecurePrefsManager.isAppLockEnabled(context) && SecurePrefsManager.hasAppLockPin(context)
        } catch (_: Throwable) {
            false
        }
    }

    fun isBiometricEnabled(context: Context): Boolean {
        return try {
            isLockEnabled(context) && SecurePrefsManager.isAppLockBiometricEnabled(context)
        } catch (_: Throwable) {
            false
        }
    }

    fun setBiometricEnabled(context: Context, enabled: Boolean) {
        SecurePrefsManager.setAppLockBiometricEnabled(context, enabled)
    }

    /**
     * Generates a fresh salt, derives the PBKDF2 hash and persists only
     * salt + hash (Base64) in EncryptedSharedPreferences, enabling the lock.
     * @return true when the PIN was accepted and stored.
     */
    fun setPin(context: Context, pin: String): Boolean {
        if (!isValidPin(pin)) return false
        return try {
            val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
            val hash = derive(pin, salt)
            SecurePrefsManager.setAppLockPin(
                context,
                Base64.encodeToString(salt, Base64.NO_WRAP),
                Base64.encodeToString(hash, Base64.NO_WRAP)
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Constant-time verification of [pin] against the stored salt + hash. */
    fun verifyPin(context: Context, pin: String): Boolean {
        if (!isValidPin(pin)) return false
        return try {
            val saltB64 = SecurePrefsManager.getAppLockPinSalt(context) ?: return false
            val hashB64 = SecurePrefsManager.getAppLockPinHash(context) ?: return false
            val salt = Base64.decode(saltB64, Base64.NO_WRAP)
            val expected = Base64.decode(hashB64, Base64.NO_WRAP)
            val actual = derive(pin, salt)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Throwable) {
            false
        }
    }

    /** Removes the PIN hash/salt, biometric flag and disables the lock. */
    fun disable(context: Context) {
        SecurePrefsManager.clearAppLock(context)
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /**
     * Applies or clears FLAG_SECURE and, on API 33+, the recents screenshot flag.
     */
    fun applyScreenshotProtection(window: Window, enabled: Boolean) {
        if (enabled) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    /**
     * Applies or clears screenshot protection on the hosting Activity: FLAG_SECURE
     * on its window plus, on API 33+, hiding the content in the recents switcher.
     */
    fun applyScreenshotProtection(activity: Activity, enabled: Boolean) {
        applyScreenshotProtection(activity.window, enabled)
        if (Build.VERSION.SDK_INT >= 33) {
            activity.setRecentsScreenshotEnabled(!enabled)
        }
    }

    /** Applies screenshot protection to the hosting Activity, if there is one. */
    fun applyScreenshotProtection(context: Context, enabled: Boolean) {
        try {
            context.findActivity()?.let { applyScreenshotProtection(it, enabled) }
        } catch (_: Throwable) {
            // No window (application context / test) - nothing to protect here.
        }
    }
}

/**
 * Process-local unlock flag. It survives Activity recreation (rotation, theme
 * switch) but resets with the process, so a cold start always locks again.
 */
object AppLockSession {
    @Volatile
    private var unlockedInProcess: Boolean = false

    fun isUnlocked(): Boolean = unlockedInProcess

    fun markUnlocked() {
        unlockedInProcess = true
    }

    fun markLocked() {
        unlockedInProcess = false
    }
}

/** Walks ContextWrappers to find the hosting Activity, if any. */
fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
