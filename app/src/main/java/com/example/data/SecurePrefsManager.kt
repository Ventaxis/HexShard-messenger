package com.example.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.util.VirtualNumberGenerator
import timber.log.Timber

object SecurePrefsManager {
    private const val PREFS_FILE = "hexshard_user_secure_prefs"
    private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
    private const val KEY_APP_LOCK_BIOMETRIC = "app_lock_biometric_enabled"
    private const val KEY_APP_LOCK_PIN_SALT = "app_lock_pin_salt"
    private const val KEY_APP_LOCK_PIN_HASH = "app_lock_pin_hash"
    private const val KEY_APP_LOCK_TIMEOUT = "app_lock_timeout_ms"
    private const val KEY_APP_LOCK_BACKGROUND_AT = "app_lock_background_at"
    private const val KEY_BLOCK_SCREENSHOTS = "block_screenshots_enabled"
    private const val KEY_PRESENCE_SHARING = "presence_sharing_enabled"
    @Volatile
    private var cachedPrefs: SharedPreferences? = null

    @Synchronized
    fun getPrefs(context: Context): SharedPreferences {
        cachedPrefs?.let { return it }
        return try {
            val masterKey = MasterKey.Builder(context.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val prefs = EncryptedSharedPreferences.create(
                context.applicationContext,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            cachedPrefs = prefs
            prefs
        } catch (e: Exception) {
            if (isTestEnvironment()) {
                Timber.w("Test environment detected (Robolectric); using standard SharedPreferences fallback")
                val testPrefs = context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
                cachedPrefs = testPrefs
                return testPrefs
            }
            Timber.e(e, "Hardware-backed EncryptedSharedPreferences failed to initialize. Failing closed.")
            throw SecurityException("Secure hardware-backed encrypted storage is unavailable on this device", e)
        }
    }

    private fun isTestEnvironment(): Boolean {
        return try {
            Class.forName("org.robolectric.Robolectric") != null
        } catch (e: Throwable) {
            android.os.Build.FINGERPRINT.startsWith("robolectric")
        }
    }

    fun getUserId(context: Context): String {
        return getPrefs(context).getString("userId", "") ?: ""
    }

    /**
     * Internal Account ID (Server-generated UUID).
     */
    fun getAccountId(context: Context): String {
        return getUserId(context)
    }

    /**
     * Returns a stable, persistent installation device identifier.
     * Guaranteed non-empty, non-null, and unique across installs.
     */
    fun getDeviceId(context: Context): String {
        val prefs = getPrefs(context)
        val existing = prefs.getString("device_installation_id", "") ?: ""
        if (existing.isNotBlank()) return existing

        val androidId = try {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID
            )
        } catch (_: Exception) { null }

        val newId = if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            "android_$androidId"
        } else {
            "android_${java.util.UUID.randomUUID().toString().replace("-", "")}"
        }

        prefs.edit().putString("device_installation_id", newId).apply()
        return newId
    }

    fun getUsername(context: Context): String {
        return getPrefs(context).getString("username", "user") ?: "user"
    }

    fun getPhone(context: Context): String {
        return getPrefs(context).getString("phone", "") ?: ""
    }

    fun getBio(context: Context, accountId: String? = null): String {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val prefs = getPrefs(context)
        if (targetId != null) {
            return prefs.getString("profile_bio_$targetId", "") ?: ""
        }
        return prefs.getString("profile_bio", "") ?: ""
    }

    fun setBio(context: Context, bio: String, accountId: String? = null) {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val editor = getPrefs(context).edit()
        if (targetId != null) {
            editor.putString("profile_bio_$targetId", bio)
        }
        val currentActiveId = getUserId(context).trim().ifBlank { null }
        if (targetId == null || targetId == currentActiveId) {
            editor.putString("profile_bio", bio)
        }
        editor.apply()
    }

    fun getDateOfBirth(context: Context, accountId: String? = null): String {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val prefs = getPrefs(context)
        if (targetId != null) {
            return prefs.getString("profile_dob_$targetId", "") ?: ""
        }
        return prefs.getString("profile_dob", "") ?: ""
    }

    fun setDateOfBirth(context: Context, dob: String, accountId: String? = null) {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val editor = getPrefs(context).edit()
        if (targetId != null) {
            editor.putString("profile_dob_$targetId", dob)
        }
        val currentActiveId = getUserId(context).trim().ifBlank { null }
        if (targetId == null || targetId == currentActiveId) {
            editor.putString("profile_dob", dob)
        }
        editor.apply()
    }

    fun getDisplayName(context: Context, accountId: String? = null): String {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val prefs = getPrefs(context)
        if (targetId != null) {
            val accountName = prefs.getString("profile_display_name_$targetId", "") ?: ""
            if (accountName.isNotBlank()) return accountName
        }
        return prefs.getString("profile_display_name", "") ?: ""
    }

    fun setDisplayName(context: Context, displayName: String, accountId: String? = null) {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val editor = getPrefs(context).edit()
        if (targetId != null) {
            editor.putString("profile_display_name_$targetId", displayName)
        }
        val currentActiveId = getUserId(context).trim().ifBlank { null }
        if (targetId == null || targetId == currentActiveId) {
            editor.putString("profile_display_name", displayName)
        }
        editor.apply()
    }

    /**
     * Returns the formatted private virtual +999 identity number (+999 XXXX XXXX).
     * Account-isolated: strictly loads the number bound to [accountId] (or the active session userId if omitted).
     */
    fun getPrivateVirtualNumber(context: Context, accountId: String? = null): String {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val prefs = getPrefs(context)
        if (targetId != null) {
            val accountRaw = prefs.getString("private_virtual_number_$targetId", "") ?: ""
            if (accountRaw.isNotBlank()) {
                val digits = VirtualNumberGenerator.extractRaw8Digits(accountRaw) ?: accountRaw.filter { it.isDigit() }
                if (digits.length == 8) return VirtualNumberGenerator.format8Digits(digits)
            }
            // Strict account isolation: if an accountId is resolved, NEVER fall back to another account's number
            return ""
        }
        val raw = prefs.getString("private_virtual_number", "") ?: ""
        if (raw.isNotBlank()) {
            val digits = VirtualNumberGenerator.extractRaw8Digits(raw) ?: raw.filter { it.isDigit() }
            if (digits.length == 8) return VirtualNumberGenerator.format8Digits(digits)
        }
        return ""
    }

    /**
     * Returns the canonical raw 8 digits of the private virtual identity (e.g. "67676767").
     */
    fun getRawPrivateVirtualNumber(context: Context, accountId: String? = null): String {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val prefs = getPrefs(context)
        if (targetId != null) {
            val accountRaw = prefs.getString("private_virtual_number_$targetId", "") ?: ""
            if (accountRaw.isNotBlank()) {
                val digits = VirtualNumberGenerator.extractRaw8Digits(accountRaw) ?: accountRaw.filter { it.isDigit() }
                if (digits.length == 8) return digits
            }
            // Strict account isolation: if an accountId is resolved, NEVER fall back to another account's number
            return ""
        }
        val raw = prefs.getString("private_virtual_number", "") ?: ""
        if (raw.isNotBlank()) {
            val digits = VirtualNumberGenerator.extractRaw8Digits(raw) ?: raw.filter { it.isDigit() }
            if (digits.length == 8) return digits
        }
        return ""
    }

    /**
     * Persists the private virtual number as canonical 8 raw digits.
     * Note: Does NOT pollute the regular cellular phone field.
     * Prevents empty-string wipe regressions: If [numberOrDigits] is blank,
     * existing valid cached numbers for this account are preserved.
     * Use [clearPrivateVirtualNumber] to explicitly clear.
     */
    fun setPrivateVirtualNumber(context: Context, numberOrDigits: String, accountId: String? = null) {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val rawDigits = VirtualNumberGenerator.extractRaw8Digits(numberOrDigits)
            ?: numberOrDigits.filter { it.isDigit() }.let { if (it.length == 8) it else null }

        if (rawDigits != null && rawDigits.length == 8) {
            val editor = getPrefs(context).edit()
            editor.putString("private_virtual_number", rawDigits)
            if (targetId != null) {
                editor.putString("private_virtual_number_$targetId", rawDigits)
            }
            editor.apply()
        } else if (numberOrDigits.isBlank()) {
            // DO NOT wipe existing valid number on empty string, preventing login/signup race regression.
            Timber.d("setPrivateVirtualNumber called with blank value; preserving existing record for account: $targetId")
        }
    }

    /**
     * Explicitly clears the virtual number for an account and active session.
     */
    fun clearPrivateVirtualNumber(context: Context, accountId: String? = null) {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val editor = getPrefs(context).edit()
        editor.remove("private_virtual_number")
        editor.remove("virtual_number")
        if (targetId != null) {
            editor.remove("private_virtual_number_$targetId")
        }
        editor.apply()
    }

    fun isTelegramVerified(context: Context, accountId: String? = null): Boolean {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val prefs = getPrefs(context)
        if (targetId != null) {
            return prefs.getBoolean("telegram_verified_$targetId", false)
        }
        return prefs.getBoolean("telegram_verified", false)
    }

    fun setTelegramVerified(context: Context, verified: Boolean, accountId: String? = null) {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val editor = getPrefs(context).edit()
        if (targetId != null) {
            editor.putBoolean("telegram_verified_$targetId", verified)
        }
        // commit() so the flag survives an immediate process kill after the success toast.
        editor.putBoolean("telegram_verified", verified).commit()
    }

    fun saveSupabaseTokens(context: Context, accessToken: String, refreshToken: String) {
        val cleanAccess = accessToken.trim()
        val cleanRefresh = refreshToken.trim()
        if (cleanAccess.isBlank() && cleanRefresh.isBlank()) {
            Timber.w("saveSupabaseTokens called with blank tokens; ignoring")
            return
        }
        getPrefs(context).edit()
            .putString("supabase_access_token", cleanAccess)
            .putString("supabase_refresh_token", cleanRefresh)
            .commit()
    }

    fun clearTokensOnly(context: Context) {
        getPrefs(context).edit()
            .remove("supabase_access_token")
            .remove("supabase_refresh_token")
            .commit()
    }

    fun getSupabaseAccessToken(context: Context): String {
        return getPrefs(context).getString("supabase_access_token", "") ?: ""
    }

    fun getSupabaseRefreshToken(context: Context): String {
        return getPrefs(context).getString("supabase_refresh_token", "") ?: ""
    }

    fun getCustomSupabaseAnonKey(context: Context): String? {
        return getPrefs(context).getString("custom_supabase_anon_key", null)?.takeIf { it.isNotBlank() }
    }

    fun setCustomSupabaseAnonKey(context: Context, key: String?) {
        if (key.isNullOrBlank()) {
            getPrefs(context).edit().remove("custom_supabase_anon_key").apply()
        } else {
            getPrefs(context).edit().putString("custom_supabase_anon_key", key.trim()).apply()
        }
    }

    fun isLegacyMigrationDone(context: Context): Boolean {
        return getPrefs(context).getBoolean("legacy_migration_reconciliation_done", false)
    }

    fun setLegacyMigrationDone(context: Context, done: Boolean) {
        getPrefs(context).edit().putBoolean("legacy_migration_reconciliation_done", done).apply()
    }

    fun clearSession(context: Context) {
        clearTokensOnly(context)
    }

    fun getAccountType(context: Context): AccountType {
        val stored = getPrefs(context).getString("accountType", null)
        return AccountType.fromId(stored)
    }

    fun getAvatarUri(context: Context, accountId: String? = null): String? {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val prefs = getPrefs(context)
        if (targetId != null) {
            return prefs.getString("avatarUri_$targetId", null)?.takeIf { it.isNotBlank() }
        }
        return prefs.getString("avatarUri", null)?.takeIf { it.isNotBlank() }
    }

    fun saveProfile(
        context: Context,
        userId: String,
        username: String,
        phone: String,
        avatarUri: String? = null,
        accountType: AccountType = AccountType.PHONE
    ) {
        val editor = getPrefs(context).edit()
            .putString("userId", userId)
            .putString("username", username)
            .putString("phone", phone)
            .putString("accountType", accountType.id)
        if (avatarUri != null) {
            editor.putString("avatarUri", avatarUri)
            if (userId.isNotBlank()) {
                editor.putString("avatarUri_$userId", avatarUri)
            }
        } else if (userId.isBlank()) {
            editor.remove("avatarUri")
        }
        editor.commit()
    }

    fun setAvatarUri(context: Context, avatarUri: String?, accountId: String? = null) {
        val targetId = accountId?.trim()?.ifBlank { null } ?: getUserId(context).trim().ifBlank { null }
        val editor = getPrefs(context).edit()
        val currentActiveId = getUserId(context).trim().ifBlank { null }
        if (avatarUri.isNullOrBlank()) {
            if (targetId != null) {
                editor.remove("avatarUri_$targetId")
            }
            if (targetId == null || targetId == currentActiveId) {
                editor.remove("avatarUri")
            }
        } else {
            if (targetId != null) {
                editor.putString("avatarUri_$targetId", avatarUri)
            }
            if (targetId == null || targetId == currentActiveId) {
                editor.putString("avatarUri", avatarUri)
            }
        }
        editor.apply()
    }

    /**
     * One-time deterministic reconciliation migration from legacy global profile keys
     * to account-scoped profile keys. Eliminates cross-account data leakage.
     */
    fun reconcileLegacyProfileDataIfNeeded(context: Context, activeAccountId: String) {
        val cleanId = activeAccountId.trim()
        if (cleanId.isBlank()) return
        val prefs = getPrefs(context)
        val isReconciled = prefs.getBoolean("profile_account_isolation_reconciled_$cleanId", false)
        if (isReconciled) return

        val editor = prefs.edit()
        val globalBio = prefs.getString("profile_bio", "") ?: ""
        val accountBio = prefs.getString("profile_bio_$cleanId", "") ?: ""
        if (accountBio.isBlank() && globalBio.isNotBlank()) {
            editor.putString("profile_bio_$cleanId", globalBio)
        }

        val globalDob = prefs.getString("profile_dob", "") ?: ""
        val accountDob = prefs.getString("profile_dob_$cleanId", "") ?: ""
        if (accountDob.isBlank() && globalDob.isNotBlank()) {
            editor.putString("profile_dob_$cleanId", globalDob)
        }

        val globalAvatar = prefs.getString("avatarUri", "") ?: ""
        val accountAvatar = prefs.getString("avatarUri_$cleanId", "") ?: ""
        if (accountAvatar.isBlank() && globalAvatar.isNotBlank()) {
            editor.putString("avatarUri_$cleanId", globalAvatar)
        }

        val legacyName = prefs.getString("name", "") ?: ""
        val accountName = prefs.getString("profile_display_name_$cleanId", "") ?: ""
        if (accountName.isBlank() && legacyName.isNotBlank()) {
            editor.putString("profile_display_name_$cleanId", legacyName)
        }

        // Clean dangerous legacy global keys
        editor.remove("profile_bio")
        editor.remove("profile_dob")
        editor.remove("avatarUri")
        editor.remove("name")
        editor.putBoolean("profile_account_isolation_reconciled_$cleanId", true)
        editor.apply()
    }

    fun getProfileBackgroundPath(context: Context, accountId: String): String? {
        val cleanId = accountId.trim()
        if (cleanId.isBlank()) return null
        return getPrefs(context).getString("profile_bg_path_${cleanId}", null)
    }

    fun getProfileBackgroundType(context: Context, accountId: String): String? {
        val cleanId = accountId.trim()
        if (cleanId.isBlank()) return null
        return getPrefs(context).getString("profile_bg_type_${cleanId}", null)
    }

    fun setProfileBackground(context: Context, accountId: String, path: String?, type: String?) {
        val cleanId = accountId.trim()
        if (cleanId.isBlank()) return
        val editor = getPrefs(context).edit()
        if (path != null) {
            editor.putString("profile_bg_path_${cleanId}", path)
        } else {
            editor.remove("profile_bg_path_${cleanId}")
        }
        if (type != null) {
            editor.putString("profile_bg_type_${cleanId}", type)
        } else {
            editor.remove("profile_bg_type_${cleanId}")
        }
        editor.apply()
    }

    fun clearProfileBackground(context: Context, accountId: String) {
        setProfileBackground(context, accountId, null, null)
    }

    fun isNotificationsEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean("notifications_enabled", true)
    }

    fun setNotificationsEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean("notifications_enabled", enabled).apply()
    }

    fun isInAppSoundsEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean("in_app_sounds_enabled", true)
    }

    fun setInAppSoundsEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean("in_app_sounds_enabled", enabled).apply()
    }

    // ---- Privacy shield: app lock (S-1) & screenshot protection (P2-4) ----

    fun isAppLockEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_APP_LOCK_ENABLED, false)
    }

    fun setAppLockEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_APP_LOCK_ENABLED, enabled).apply()
    }

    fun isAppLockBiometricEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_APP_LOCK_BIOMETRIC, true)
    }

    fun setAppLockBiometricEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_APP_LOCK_BIOMETRIC, enabled).apply()
    }

    /**
     * Auto-lock delay after the app goes to background. 0 = lock immediately,
     * -1 = never lock while the process is alive. Stored in milliseconds.
     */
    fun getAppLockTimeoutMs(context: Context): Long {
        return getPrefs(context).getLong(KEY_APP_LOCK_TIMEOUT, -2L)
    }

    fun setAppLockTimeoutMs(context: Context, timeoutMs: Long) {
        getPrefs(context).edit().putLong(KEY_APP_LOCK_TIMEOUT, timeoutMs).apply()
    }

    /** Epoch millis when the app was last sent to background (0 = unknown). */
    fun getAppLockBackgroundAt(context: Context): Long {
        return getPrefs(context).getLong(KEY_APP_LOCK_BACKGROUND_AT, 0L)
    }

    fun setAppLockBackgroundAt(context: Context, at: Long) {
        getPrefs(context).edit().putLong(KEY_APP_LOCK_BACKGROUND_AT, at).apply()
    }

    /** Base64-encoded random salt for the PIN hash; null when no PIN is set. */
    fun getAppLockPinSalt(context: Context): String? {
        return getPrefs(context).getString(KEY_APP_LOCK_PIN_SALT, null)?.takeIf { it.isNotBlank() }
    }

    /** Base64-encoded PBKDF2-HMAC-SHA256 hash of the PIN; null when no PIN is set. */
    fun getAppLockPinHash(context: Context): String? {
        return getPrefs(context).getString(KEY_APP_LOCK_PIN_HASH, null)?.takeIf { it.isNotBlank() }
    }

    fun hasAppLockPin(context: Context): Boolean {
        return getAppLockPinSalt(context) != null && getAppLockPinHash(context) != null
    }

    /**
     * Persists only the salt and the derived hash (never the plaintext PIN)
     * and enables the lock. Uses commit() so the lock cannot be lost on kill.
     */
    fun setAppLockPin(context: Context, saltBase64: String, hashBase64: String) {
        getPrefs(context).edit()
            .putString(KEY_APP_LOCK_PIN_SALT, saltBase64)
            .putString(KEY_APP_LOCK_PIN_HASH, hashBase64)
            .putBoolean(KEY_APP_LOCK_ENABLED, true)
            .commit()
    }

    /**
     * Removes the PIN hash/salt, biometric preference and disables app lock.
     * Call on logout / account deletion (SettingsScreen already does this).
     */
    fun clearAppLock(context: Context) {
        try {
            getPrefs(context).edit()
                .remove(KEY_APP_LOCK_PIN_SALT)
                .remove(KEY_APP_LOCK_PIN_HASH)
                .remove(KEY_APP_LOCK_ENABLED)
                .remove(KEY_APP_LOCK_BIOMETRIC)
                .remove(KEY_APP_LOCK_TIMEOUT)
                .remove(KEY_APP_LOCK_BACKGROUND_AT)
                .commit()
        } catch (e: Exception) {
            Timber.w(e, "Error clearing app lock preferences")
        }
    }

    fun isBlockScreenshotsEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_BLOCK_SCREENSHOTS, false)
    }

    fun setBlockScreenshotsEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_BLOCK_SCREENSHOTS, enabled).apply()
    }

    /** Whether this device announces online presence and typing hints to peers (default on). */
    fun isPresenceSharingEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_PRESENCE_SHARING, true)
    }

    fun setPresenceSharingEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_PRESENCE_SHARING, enabled).apply()
    }

    fun getSelectedAiPersona(context: Context, accountId: String): String {
        return getPrefs(context).getString("ai_persona_${accountId}", "hexagon") ?: "hexagon"
    }

    fun setSelectedAiPersona(context: Context, accountId: String, personaId: String) {
        getPrefs(context).edit().putString("ai_persona_${accountId}", personaId).apply()
    }

    /**
     * Per-account, per-persona AI tuning. -1f means "keep the persona default";
     * the server clamps anything out of range, so a corrupted value can never
     * break requests. HexShard AI (persona "hexagon") and Ventaxis AI
     * (persona "ventaxis") keep completely separate settings.
     */
    private fun aiPersonaKey(base: String, accountId: String, personaId: String): String =
        "${base}_${accountId}_${personaId.trim().lowercase()}"

    private fun aiReasoningKey(accountId: String, personaId: String): String =
        aiPersonaKey("ai_reasoning", accountId, personaId)

    private fun aiTemperatureKey(accountId: String, personaId: String): String =
        aiPersonaKey("ai_temperature", accountId, personaId)

    private fun aiExtraPromptKey(accountId: String, personaId: String): String =
        aiPersonaKey("ai_extra_prompt", accountId, personaId)

    /**
     * Per-persona temperature. Falls back to the legacy shared value (set by
     * builds before per-persona settings) when this persona has no own value.
     */
    fun getAiTemperature(context: Context, accountId: String, personaId: String): Float {
        val prefs = getPrefs(context)
        val key = aiTemperatureKey(accountId, personaId)
        return if (prefs.contains(key)) prefs.getFloat(key, -1f)
        else prefs.getFloat("ai_temperature_${accountId}", -1f)
    }

    fun setAiTemperature(context: Context, accountId: String, personaId: String, value: Float) {
        getPrefs(context).edit().putFloat(aiTemperatureKey(accountId, personaId), value).apply()
    }

    /** Per-persona reasoning level: "auto" | "low" | "medium" | "high" (validated against capabilities in the UI/server). */
    fun getAiReasoningEffort(context: Context, accountId: String, personaId: String): String {
        val prefs = getPrefs(context)
        val key = aiReasoningKey(accountId, personaId)
        if (prefs.contains(key)) return prefs.getString(key, "auto") ?: "auto"
        return prefs.getString("ai_reasoning_${accountId}", "auto") ?: "auto"
    }

    fun setAiReasoningEffort(context: Context, accountId: String, personaId: String, value: String) {
        getPrefs(context).edit().putString(aiReasoningKey(accountId, personaId), value).apply()
    }

    /** Per-persona extra instructions appended to the persona prompt; never replaces it. */
    fun getAiExtraPrompt(context: Context, accountId: String, personaId: String): String {
        val prefs = getPrefs(context)
        val key = aiExtraPromptKey(accountId, personaId)
        if (prefs.contains(key)) return prefs.getString(key, "") ?: ""
        return prefs.getString("ai_extra_prompt_${accountId}", "") ?: ""
    }

    fun setAiExtraPrompt(context: Context, accountId: String, personaId: String, value: String) {
        getPrefs(context).edit().putString(aiExtraPromptKey(accountId, personaId), value).apply()
    }

    /** Cached model-capability JSON returned by the ai-models endpoint (5-hour TTL). */
    fun getAiCapabilitiesJson(context: Context): String? =
        getPrefs(context).getString("ai_capabilities_json", null)?.takeIf { it.isNotBlank() }

    fun getAiCapabilitiesAt(context: Context): Long =
        getPrefs(context).getLong("ai_capabilities_at", 0L)

    fun setAiCapabilities(context: Context, json: String, fetchedAtMillis: Long) {
        getPrefs(context).edit()
            .putString("ai_capabilities_json", json)
            .putLong("ai_capabilities_at", fetchedAtMillis)
            .apply()
    }

    /** Legacy shared AI tuning (pre-per-persona builds). Kept for data migration/read-only use. */
    fun getAiTemperature(context: Context, accountId: String): Float =
        getPrefs(context).getFloat("ai_temperature_${accountId}", -1f)

    fun setAiTemperature(context: Context, accountId: String, value: Float) {
        getPrefs(context).edit().putFloat("ai_temperature_${accountId}", value).apply()
    }

    /** "auto" | "low" | "medium" | "high" */
    fun getAiReasoningEffort(context: Context, accountId: String): String =
        getPrefs(context).getString("ai_reasoning_${accountId}", "auto") ?: "auto"

    fun setAiReasoningEffort(context: Context, accountId: String, value: String) {
        getPrefs(context).edit().putString("ai_reasoning_${accountId}", value).apply()
    }

    /** Extra instructions appended to the persona prompt; never replaces it. */
    fun getAiExtraPrompt(context: Context, accountId: String): String =
        getPrefs(context).getString("ai_extra_prompt_${accountId}", "") ?: ""

    fun setAiExtraPrompt(context: Context, accountId: String, value: String) {
        getPrefs(context).edit().putString("ai_extra_prompt_${accountId}", value).apply()
    }

    fun getConversationSyncCursor(context: Context, accountId: String, conversationId: String): Long {
        val cleanAcc = accountId.trim()
        val cleanConv = conversationId.trim()
        if (cleanAcc.isBlank() || cleanConv.isBlank()) return 0L
        return getPrefs(context).getLong("sync_cursor_${cleanAcc}_${cleanConv}", 0L)
    }

    fun setConversationSyncCursor(context: Context, accountId: String, conversationId: String, cursor: Long) {
        val cleanAcc = accountId.trim()
        val cleanConv = conversationId.trim()
        if (cleanAcc.isBlank() || cleanConv.isBlank()) return
        getPrefs(context).edit().putLong("sync_cursor_${cleanAcc}_${cleanConv}", cursor).apply()
    }

    /** Per-account "deleted for me up to sequence" markers used by the sync catch-up. */
    fun setConversationDeleteMarker(context: Context, accountId: String, conversationId: String, maxSequence: Long) {
        val cleanAcc = accountId.trim()
        val cleanConv = conversationId.trim()
        if (cleanAcc.isBlank() || cleanConv.isBlank()) return
        // System conversations (AI assistant / Saved Messages) are not deletable:
        // drop any legacy marker instead of writing a new one.
        if (cleanConv.startsWith("ai_") || cleanConv.startsWith("self_")) {
            getPrefs(context).edit().remove("conv_del_${cleanAcc}_${cleanConv}").apply()
            return
        }
        val key = "conv_del_${cleanAcc}_${cleanConv}"
        val previous = getPrefs(context).getLong(key, 0L)
        getPrefs(context).edit().putLong(key, maxOf(previous, maxSequence)).apply()
    }

    fun isConversationDeleted(context: Context, accountId: String, conversationId: String): Boolean {
        val cleanAcc = accountId.trim()
        val cleanConv = conversationId.trim()
        // System conversations (AI assistant / Saved Messages) can never be deleted
        // from the UI. A stale delete marker for them (from the old "clear" bug or a
        // legacy server row) must never hide them.
        if (cleanConv.startsWith("ai_") || cleanConv.startsWith("self_")) return false
        return cleanAcc.isNotBlank() && cleanConv.isNotBlank() &&
            getPrefs(context).contains("conv_del_${cleanAcc}_${cleanConv}")
    }

    /** Removes lingering delete markers for system conversations (ai_ / self_). */
    fun clearSystemConversationDeleteMarkers(context: Context, accountId: String) {
        val cleanAcc = accountId.trim()
        if (cleanAcc.isBlank()) return
        val prefix = "conv_del_${cleanAcc}_"
        val prefs = getPrefs(context)
        val stale = prefs.all.keys.filter {
            it.startsWith(prefix) && (
                it.removePrefix(prefix).startsWith("ai_") ||
                it.removePrefix(prefix).startsWith("self_")
            )
        }
        if (stale.isNotEmpty()) {
            val editor = prefs.edit()
            for (key in stale) editor.remove(key)
            editor.apply()
        }
    }

    /**
     * "Cleared messages up to sequence" marker — distinct from a conversation
     * delete. Clearing a chat must keep its row (especially the AI assistant
     * and Saved Messages, whose rows used to vanish after a clear because the
     * delete marker hid them from re-creation and made sync drop the row).
     */
    fun setConversationClearMarker(context: Context, accountId: String, conversationId: String, maxSequence: Long) {
        val cleanAcc = accountId.trim()
        val cleanConv = conversationId.trim()
        if (cleanAcc.isBlank() || cleanConv.isBlank()) return
        val key = "conv_clr_${cleanAcc}_${cleanConv}"
        val previous = getPrefs(context).getLong(key, 0L)
        getPrefs(context).edit().putLong(key, maxOf(previous, maxSequence)).apply()
    }

    fun getConversationClearMarker(context: Context, accountId: String, conversationId: String): Long {
        val cleanAcc = accountId.trim()
        val cleanConv = conversationId.trim()
        if (cleanAcc.isBlank() || cleanConv.isBlank()) return 0L
        return getPrefs(context).getLong("conv_clr_${cleanAcc}_${cleanConv}", 0L)
    }

    /** Highest sequence to skip on sync: deleted or cleared, whichever is newer. */
    fun getConversationHideMarker(context: Context, accountId: String, conversationId: String): Long {
        val deleted = getConversationDeleteMarker(context, accountId, conversationId)
        val cleared = getConversationClearMarker(context, accountId, conversationId)
        return maxOf(deleted, cleared)
    }

    fun getConversationDeleteMarker(context: Context, accountId: String, conversationId: String): Long {
        val cleanAcc = accountId.trim()
        val cleanConv = conversationId.trim()
        if (cleanAcc.isBlank() || cleanConv.isBlank()) return 0L
        return getPrefs(context).getLong("conv_del_${cleanAcc}_${cleanConv}", 0L)
    }

    fun getAllConversationDeleteMarkers(context: Context, accountId: String): Map<String, Long> {
        val cleanAcc = accountId.trim()
        if (cleanAcc.isBlank()) return emptyMap()
        val prefix = "conv_del_${cleanAcc}_"
        val prefs = getPrefs(context)
        return prefs.all.filterKeys { it.startsWith(prefix) }
            .mapKeys { it.key.removePrefix(prefix) }
            .filterValues { it is Long } as Map<String, Long>
    }

    fun isLegacyReconciliationDone(context: Context, accountId: String): Boolean {
        val cleanId = accountId.trim()
        if (cleanId.isBlank()) return true
        return getPrefs(context).getBoolean("legacy_reconciled_$cleanId", false)
    }

    fun markLegacyReconciliationDone(context: Context, accountId: String) {
        val cleanId = accountId.trim()
        if (cleanId.isNotBlank()) {
            getPrefs(context).edit().putBoolean("legacy_reconciled_$cleanId", true).apply()
        }
    }

    fun getSyncCursor(context: Context, accountId: String): Long {
        return getPrefs(context).getLong("sync_cursor_${accountId}", 0L)
    }

    fun setSyncCursor(context: Context, accountId: String, cursor: Long) {
        getPrefs(context).edit().putLong("sync_cursor_${accountId}", cursor).apply()
    }

    fun isHexShardPromptDismissed(context: Context, accountId: String): Boolean {
        return getPrefs(context).getBoolean("hexshard_prompt_dismissed_${accountId}", false)
    }

    fun setHexShardPromptDismissed(context: Context, accountId: String, dismissed: Boolean) {
        getPrefs(context).edit().putBoolean("hexshard_prompt_dismissed_${accountId}", dismissed).apply()
    }

    fun clear(context: Context) {
        try {
            val prefs = getPrefs(context)
            val customKey = getCustomSupabaseAnonKey(context)
            // App lock is a device-level protection, not an account secret: a full
            // prefs wipe must not silently strip the PIN / biometric preference.
            val lockEnabled = prefs.getBoolean(KEY_APP_LOCK_ENABLED, false)
            val lockSalt = prefs.getString(KEY_APP_LOCK_PIN_SALT, null)
            val lockHash = prefs.getString(KEY_APP_LOCK_PIN_HASH, null)
            val lockBiometric = prefs.getBoolean(KEY_APP_LOCK_BIOMETRIC, false)
            val editor = prefs.edit().clear()
            if (!customKey.isNullOrBlank()) {
                editor.putString("custom_supabase_anon_key", customKey)
            }
            if (lockEnabled) editor.putBoolean(KEY_APP_LOCK_ENABLED, true)
            if (lockSalt != null) editor.putString(KEY_APP_LOCK_PIN_SALT, lockSalt)
            if (lockHash != null) editor.putString(KEY_APP_LOCK_PIN_HASH, lockHash)
            if (lockBiometric) editor.putBoolean(KEY_APP_LOCK_BIOMETRIC, true)
            editor.commit()
        } catch (e: Exception) {
            Timber.w(e, "Error clearing encrypted preferences")
        }
        cachedPrefs = null
    }
}
