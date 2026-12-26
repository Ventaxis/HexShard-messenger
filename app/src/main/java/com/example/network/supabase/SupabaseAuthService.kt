package com.example.network.supabase

import android.content.Context
import com.example.crypto.E2ECryptoManager
import com.example.data.AccountType
import com.example.data.SecurePrefsManager
import com.example.data.database.AppDatabase
import com.example.network.SupabaseHttp
import com.example.util.VirtualNumberGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.util.Base64
import com.example.ui.LocalizationManager
import com.example.ui.AppLanguage
import com.example.ui.EnglishStrings
import com.example.ui.RussianStrings

sealed class SignUpResult {
    data class Success(val accountId: String, val username: String, val accessToken: String) : SignUpResult()
    data class Error(val message: String, val isUsernameTaken: Boolean = false) : SignUpResult()
}

data class TelegramChallenge(
    val challengeId: String,
    val deepLink: String,
    val expiresAtMillis: Long
)

sealed class ChallengeVerifyResult {
    object Success : ChallengeVerifyResult()
    data class Error(val message: String) : ChallengeVerifyResult()
}

sealed class SignInResult {
    data class Success(
        val accountId: String,
        val username: String,
        val virtualNumber: String,
        val telegramVerified: Boolean,
        val accessToken: String
    ) : SignInResult()
    data class Error(val message: String) : SignInResult()
}

sealed class PasswordChangeResult {
    object Success : PasswordChangeResult()
    data class Error(val message: String) : PasswordChangeResult()
}

sealed class PasswordResetRequestResult {
    object Success : PasswordResetRequestResult()
    data class Error(val message: String) : PasswordResetRequestResult()
}

sealed class PasswordResetResult {
    object Success : PasswordResetResult()
    data class Error(val message: String) : PasswordResetResult()
}

sealed class DeleteAccountResult {
    data class Success(val accountId: String) : DeleteAccountResult()
    data class Error(val message: String) : DeleteAccountResult()
}

object SupabaseAuthService {

    /**
     * UX mirror of the server-side reserved_usernames registry (the server remains the
     * only authority — this list merely gives an instant hint at sign-up time).
     */
    private val RESERVED_USERNAMES = setOf(
        "ventaxis", "ventaxisai", "ventaxis_ai", "hexagon", "hexagonai", "hexagon_ai",
        "hexshard", "hexshardai", "hexshard_ai", "ventaxiscorp", "ventaxis_corp",
        "support", "help", "security", "admin", "administrator", "moderator",
        "root", "system", "official", "staff", "team", "corp",
        "ai", "ai_assistant", "bot", "noreply", "admin_hexshard"
    )

    fun validateUsername(username: String): String? {
        val clean = username.trim().removePrefix("@")
        if (clean.length < 3 || clean.length > 32) {
            return "Username must be between 3 and 32 characters"
        }
        if (!clean.matches(Regex("^[a-zA-Z0-9_]+$"))) {
            return "Username can only contain Latin letters, numbers, and underscores"
        }
        if (clean.lowercase() in RESERVED_USERNAMES) {
            return "This username is reserved by the operator"
        }
        return null
    }

    fun validatePassword(password: String): String? {
        if (password.length < 8) {
            return "Password must be at least 8 characters"
        }
        return null
    }

    /** Revokes the current server-side session before local tokens are cleared. */
    suspend fun revokeCurrentSession(context: Context): Boolean = withContext(Dispatchers.IO) {
        val token = SecurePrefsManager.getSupabaseAccessToken(context).takeIf { it.isNotBlank() }
            ?: return@withContext true
        val anonKey = SupabaseConfig.getAnonKey(context)
        if (anonKey.isBlank()) return@withContext false
        try {
            val request = SupabaseHttp.request(
                "${SupabaseConfig.getBaseUrl()}/auth/v1/logout", token, anonKey
            ).post("".toRequestBody(SupabaseHttp.JSON_MEDIA)).build()
            SupabaseHttp.client.newCall(request).execute().use { response -> response.isSuccessful }
        } catch (e: Exception) {
            Timber.w(e, "Server session revocation failed")
            false
        }
    }

    suspend fun changePassword(context: Context, newPassword: String): PasswordChangeResult = withContext(Dispatchers.IO) {
        validatePassword(newPassword)?.let { return@withContext PasswordChangeResult.Error(it) }
        val token = SecurePrefsManager.getSupabaseAccessToken(context).takeIf { it.isNotBlank() }
            ?: return@withContext PasswordChangeResult.Error("Сессия истекла. Войдите снова.")
        val anonKey = SupabaseConfig.getAnonKey(context)
        if (anonKey.isBlank()) return@withContext PasswordChangeResult.Error("Supabase не настроен")
        try {
            val request = SupabaseHttp.jsonRequest(
                "${SupabaseConfig.getBaseUrl()}/auth/v1/user", token, anonKey, "PUT",
                JSONObject().put("password", newPassword).toString()
            ).build()
            SupabaseHttp.client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) return@withContext PasswordChangeResult.Success
                val serverMessage = try {
                    JSONObject(body).optString("msg").ifBlank { JSONObject(body).optString("error_description") }
                } catch (_: Exception) { "" }
                PasswordChangeResult.Error(
                    if (response.code == 401 || response.code == 403) "Сессия истекла. Войдите снова."
                    else serverMessage.ifBlank { "Не удалось изменить пароль. Попробуйте позже." }
                )
            }
        } catch (_: Exception) {
            PasswordChangeResult.Error("Нет соединения с сервером. Проверьте интернет.")
        }
    }

    private fun localizedAuthText(ru: String, en: String): String =
        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) ru else en

    /**
     * Asks telegram-recovery to send a single-use recovery ticket to the account's
     * linked Telegram chat ("Forgot password?" flow). Unauthenticated by design: the
     * ticket delivered to Telegram is the credential. The server answers uniformly
     * so this cannot be used to probe whether a username exists or has Telegram linked.
     * Neither the username nor the response body is logged.
     */
    suspend fun requestPasswordReset(username: String, context: Context): PasswordResetRequestResult = withContext(Dispatchers.IO) {
        val cleanUsername = username.trim().removePrefix("@").filterNot { it.isWhitespace() }
        if (cleanUsername.isBlank()) {
            return@withContext PasswordResetRequestResult.Error(
                localizedAuthText("Введите имя пользователя", "Enter your username")
            )
        }
        if (validateUsername(cleanUsername) != null) {
            return@withContext PasswordResetRequestResult.Error(
                localizedAuthText(
                    "Имя пользователя: 3–32 символа, латиница, цифры и _",
                    "Username must be 3–32 characters: Latin letters, digits and _"
                )
            )
        }
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)
        if (anonKey.isBlank() || anonKey.contains("placeholder", ignoreCase = true)) {
            return@withContext PasswordResetRequestResult.Error(
                localizedAuthText(
                    "Приложение не сконфигурировано. Пересоберите APK с SUPABASE_ANON_KEY.",
                    "Application is not configured. Please rebuild APK with SUPABASE_ANON_KEY."
                )
            )
        }
        try {
            val payload = JSONObject().put("username", cleanUsername).toString()
            val request = SupabaseHttp.jsonRequest(
                "$baseUrl/functions/v1/telegram-recovery",
                null,
                anonKey,
                "POST",
                payload
            ).build()
            val response = SupabaseHttp.client.newCall(request).execute()
            val httpCode = response.code
            val ok = response.isSuccessful
            response.close()
            when {
                ok -> PasswordResetRequestResult.Success
                httpCode == 400 -> PasswordResetRequestResult.Error(
                    localizedAuthText(
                        "Проверьте имя пользователя и попробуйте снова.",
                        "Check your username and try again."
                    )
                )
                httpCode == 429 -> PasswordResetRequestResult.Error(
                    localizedAuthText(
                        "Слишком много запросов. Подождите несколько минут и попробуйте снова.",
                        "Too many requests. Please wait a few minutes and try again."
                    )
                )
                httpCode == 503 -> PasswordResetRequestResult.Error(
                    localizedAuthText(
                        "Сервис восстановления временно недоступен. Попробуйте позже.",
                        "Recovery service is temporarily unavailable. Please try again later."
                    )
                )
                else -> PasswordResetRequestResult.Error(
                    localizedAuthText(
                        "Не удалось отправить код. Попробуйте позже.",
                        "Could not send the code. Please try again later."
                    )
                )
            }
        } catch (_: Exception) {
            PasswordResetRequestResult.Error(
                localizedAuthText(
                    "Нет соединения с сервером. Проверьте интернет.",
                    "Unable to connect to the server. Please check your internet connection."
                )
            )
        }
    }

    /**
     * Changes the password using a single-use Telegram recovery ticket. Only stable
     * server error codes are mapped to friendly localized text; raw server bodies
     * and the password/ticket are never surfaced or logged.
     */
    suspend fun resetPassword(
        username: String,
        ticketCode: String,
        newPassword: String,
        context: Context
    ): PasswordResetResult = withContext(Dispatchers.IO) {
        val cleanUsername = username.trim().removePrefix("@").filterNot { it.isWhitespace() }
        if (cleanUsername.isBlank()) {
            return@withContext PasswordResetResult.Error(
                localizedAuthText("Введите имя пользователя", "Enter your username")
            )
        }
        if (validateUsername(cleanUsername) != null) {
            return@withContext PasswordResetResult.Error(
                localizedAuthText(
                    "Имя пользователя: 3–32 символа, латиница, цифры и _",
                    "Username must be 3–32 characters: Latin letters, digits and _"
                )
            )
        }
        if (validatePassword(newPassword) != null) {
            return@withContext PasswordResetResult.Error(
                localizedAuthText("Пароль должен быть не менее 8 символов", "Password must be at least 8 characters")
            )
        }
        if (newPassword.length > 128) {
            return@withContext PasswordResetResult.Error(
                localizedAuthText("Пароль слишком длинный (максимум 128 символов)", "Password is too long (max 128 characters)")
            )
        }
        val cleanTicket = ticketCode.trim().lowercase(java.util.Locale.ROOT)
        if (!cleanTicket.matches(Regex("^[a-f0-9]{24,64}$"))) {
            return@withContext PasswordResetResult.Error(
                localizedAuthText(
                    "Неверный формат кода. Вставьте код из Telegram целиком.",
                    "Invalid code format. Paste the complete code from Telegram."
                )
            )
        }
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)
        if (anonKey.isBlank() || anonKey.contains("placeholder", ignoreCase = true)) {
            return@withContext PasswordResetResult.Error(
                localizedAuthText(
                    "Приложение не сконфигурировано. Пересоберите APK с SUPABASE_ANON_KEY.",
                    "Application is not configured. Please rebuild APK with SUPABASE_ANON_KEY."
                )
            )
        }
        try {
            val payload = JSONObject().apply {
                put("ticket_id", cleanTicket)
                put("username", cleanUsername)
                put("new_password", newPassword)
            }.toString()
            val request = SupabaseHttp.jsonRequest(
                "$baseUrl/functions/v1/reset-password",
                null,
                anonKey,
                "POST",
                payload
            ).build()
            val response = SupabaseHttp.client.newCall(request).execute()
            val httpCode = response.code
            val ok = response.isSuccessful
            val body = response.body?.string().orEmpty()
            response.close()
            if (ok) return@withContext PasswordResetResult.Success

            val errorCode = try {
                JSONObject(body).optString("error")
            } catch (_: Exception) { "" }
            val message = when (httpCode) {
                400 -> when (errorCode) {
                    "ticket_used" -> localizedAuthText(
                        "Этот код уже использован. Запросите новый код в Telegram.",
                        "This code has already been used. Request a new code in Telegram."
                    )
                    "ticket_expired" -> localizedAuthText(
                        "Срок действия кода истёк (10 минут). Запросите новый код в Telegram.",
                        "This code has expired (10 minutes). Request a new code in Telegram."
                    )
                    "username_mismatch" -> localizedAuthText(
                        "Код не подходит к этому имени пользователя. Проверьте имя или запросите новый код.",
                        "This code does not match this username. Check the username or request a new code."
                    )
                    "invalid_password" -> localizedAuthText(
                        "Пароль должен быть от 8 до 128 символов",
                        "Password must be 8–128 characters"
                    )
                    "invalid_username" -> localizedAuthText(
                        "Имя пользователя: 3–32 символа, латиница, цифры и _",
                        "Username must be 3–32 characters: Latin letters, digits and _"
                    )
                    "invalid_ticket_format" -> localizedAuthText(
                        "Неверный формат кода. Вставьте код из Telegram целиком.",
                        "Invalid code format. Paste the complete code from Telegram."
                    )
                    else -> localizedAuthText(
                        "Не удалось сменить пароль. Проверьте данные и попробуйте снова.",
                        "Could not change the password. Check your details and try again."
                    )
                }
                401 -> localizedAuthText("Введите код из Telegram", "Enter the code from Telegram")
                403 -> localizedAuthText(
                    "К этому аккаунту не привязан Telegram — восстановление пароля через бота недоступно.",
                    "This account is not linked to Telegram — password recovery via the bot is unavailable."
                )
                404 -> localizedAuthText(
                    "Код не найден. Проверьте код из Telegram или запросите новый.",
                    "Code not found. Check the code from Telegram or request a new one."
                )
                429 -> localizedAuthText(
                    "Слишком много попыток. Подождите несколько минут и попробуйте снова.",
                    "Too many attempts. Please wait a few minutes and try again."
                )
                else -> localizedAuthText(
                    "Сервис восстановления временно недоступен. Попробуйте позже.",
                    "Recovery service is temporarily unavailable. Please try again later."
                )
            }
            PasswordResetResult.Error(message)
        } catch (_: Exception) {
            PasswordResetResult.Error(
                localizedAuthText(
                    "Нет соединения с сервером. Проверьте интернет.",
                    "Unable to connect to the server. Please check your internet connection."
                )
            )
        }
    }

    /**
     * Requests the server-side Edge Function to create a cryptographically secure Telegram challenge.
     * ZERO client-side simulation. Returns server challenge ID and bot deep link.
     */
    suspend fun createTelegramChallenge(accountId: String, context: Context? = null): TelegramChallenge? = withContext(Dispatchers.IO) {
        val token = SessionManager.currentSession.value?.accessToken?.takeIf { it.isNotBlank() }
            ?: (context?.let { SecurePrefsManager.getSupabaseAccessToken(it) }?.takeIf { it.isNotBlank() })
            ?: ""
        if (token.isBlank()) {
            Timber.w("Cannot create Telegram challenge: no active access token found")
            return@withContext null
        }
        val result = TelegramService.createChallenge(token, context)
        when (result) {
            is TelegramChallengeResult.Success -> result.challenge
            is TelegramChallengeResult.Error -> {
                Timber.w("Telegram challenge creation failed: ${result.message}")
                null
            }
        }
    }

    /**
     * Calls server-side verify-telegram Edge Function.
     * Server verifies the 6-digit code sent by the bot and binds the Telegram identity.
     */
    suspend fun verifyTelegramChallenge(challengeToken: String, code: String, context: Context): ChallengeVerifyResult = withContext(Dispatchers.IO) {
        val token = SessionManager.currentSession.value?.accessToken?.takeIf { it.isNotBlank() }
            ?: (context.let { SecurePrefsManager.getSupabaseAccessToken(it) }.takeIf { it.isNotBlank() })
            ?: ""
        val result = TelegramService.verifyChallenge(
            accessToken = token,
            challengeId = challengeToken,
            code = code,
            context = context
        )
        when (result) {
            is TelegramVerifyResult.Success -> ChallengeVerifyResult.Success
            is TelegramVerifyResult.Error -> ChallengeVerifyResult.Error(result.message)
        }
    }

    /**
     * Calls server-side unlink-telegram Edge Function: removes the verified Telegram
     * link of the current account so this Telegram chat can be bound to another
     * HexShard account (or nothing at all).
     */
    suspend fun unlinkTelegram(context: Context): Boolean = withContext(Dispatchers.IO) {
        try {
            val baseUrl = SupabaseConfig.getBaseUrl()
            val anonKey = SupabaseConfig.getAnonKey(context)
            val token = SessionManager.currentSession.value?.accessToken?.takeIf { it.isNotBlank() }
                ?: SecurePrefsManager.getSupabaseAccessToken(context).takeIf { it.isNotBlank() }
                ?: ""
            if (token.isBlank() || anonKey.isBlank()) return@withContext false
            val req = SupabaseHttp.jsonRequest(
                "$baseUrl/functions/v1/unlink-telegram",
                token,
                anonKey,
                "POST",
                "{}"
            ).build()
            val resp = SupabaseHttp.client.newCall(req).execute()
            val body = resp.body?.string().orEmpty()
            val ok = resp.isSuccessful
            resp.close()
            if (!ok) Timber.w("unlink-telegram failed: HTTP ${resp.code} ${body.take(200)}")
            ok
        } catch (e: Exception) {
            Timber.w(e, "unlinkTelegram failed")
            false
        }
    }

    /**
     * Atomically checks server and reserves a virtual number.
     * STRICT NO-FAIL-OPEN: If server fails, returns null. Never generates a fake client number.
     */
    suspend fun reserveVirtualNumber(accountId: String, context: Context, preferred: String? = null): VirtualNumberReservationResult = withContext(Dispatchers.IO) {
        val token = SecurePrefsManager.getSupabaseAccessToken(context)
        VirtualNumberService.reserveCandidateNumber(accountId, token, preferred, context)
    }

    suspend fun savePrivateVirtualNumber(accountId: String, formattedOrRaw: String, context: Context): Boolean = withContext(Dispatchers.IO) {
        val cleanDigits = formattedOrRaw.filter { it.isDigit() }
        val token = SecurePrefsManager.getSupabaseAccessToken(context)
        if (token.isBlank()) return@withContext false
        VirtualNumberService.confirmVirtualNumber(accountId, token, cleanDigits, context)
    }

    /**
     * Authenticates registration strictly through Supabase Auth (GoTrue).
     * Server-authoritative: returns error if registration fails.
     * No fake tokens or offline fallback accounts.
     */
    suspend fun signUp(
        username: String,
        password: String,
        context: Context
    ): SignUpResult = withContext(Dispatchers.IO) {
        val cleanUsername = username.trim().removePrefix("@")
        val normalized = cleanUsername.lowercase(java.util.Locale.ROOT)

        val uError = validateUsername(cleanUsername)
        if (uError != null) return@withContext SignUpResult.Error(uError)

        val pError = validatePassword(password)
        if (pError != null) return@withContext SignUpResult.Error(pError)

        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)
        if (anonKey.isBlank() || anonKey.contains("placeholder", ignoreCase = true)) {
            val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                "Приложение не сконфигурировано (нет Supabase anon key). Пересоберите APK с SUPABASE_ANON_KEY."
            } else {
                "Application is not configured (missing Supabase anon key). Please rebuild APK with SUPABASE_ANON_KEY."
            }
            return@withContext SignUpResult.Error(msg)
        }

        val signupPayload = JSONObject().apply {
            put("email", "$normalized@hexshard.app")
            put("password", password)
            put("data", JSONObject().apply {
                put("username", cleanUsername)
                put("normalized_username", normalized)
            })
        }

        val request = SupabaseHttp.jsonRequest(
            "$baseUrl/auth/v1/signup",
            null,
            anonKey,
            "POST",
            signupPayload.toString()
        ).build()

        try {
            Timber.i("Supabase signUp attempt for @$cleanUsername ($normalized@hexshard.app)")
            val response = SupabaseHttp.client.newCall(request).execute()
            val respBody = response.body?.string() ?: ""

            if (!response.isSuccessful) {
                Timber.w("Supabase signUp error HTTP ${response.code} from ${request.url} - body: $respBody")
                val parsedErrorMsg = try {
                    val j = JSONObject(respBody)
                    j.optString("msg", j.optString("error_description", j.optString("message", "")))
                } catch (_: Exception) { "" }
                val fullErr = (parsedErrorMsg + " " + respBody).lowercase()

                if (response.code == 422 || fullErr.contains("already registered") || fullErr.contains("already exists") || fullErr.contains("user already exists")) {
                    val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                        "Пользователь с таким именем уже существует. Попробуйте войти."
                    } else {
                        "Username @$cleanUsername is already registered. Please sign in."
                    }
                    return@withContext SignUpResult.Error(msg, isUsernameTaken = true)
                }
                if (response.code == 429 || fullErr.contains("rate limit") || fullErr.contains("too many requests")) {
                    val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                        "Слишком много попыток регистрации (rate limit). Подождите пару минут или смените IP/VPN."
                    } else {
                        "Too many registration attempts (rate limit). Please wait a couple minutes or switch IP/VPN."
                    }
                    return@withContext SignUpResult.Error(msg)
                }
                val rawReason = if (parsedErrorMsg.isNotBlank()) parsedErrorMsg else respBody.take(200)
                val fallback = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                    "Ошибка регистрации (HTTP ${response.code}): $rawReason"
                } else {
                    "Registration failed (HTTP ${response.code}): $rawReason"
                }
                return@withContext SignUpResult.Error(fallback)
            }

            val json = JSONObject(respBody)
            val userObj = json.optJSONObject("user") ?: json
            val accountId = userObj.optString("id")
            val accessToken = json.optString("access_token")
            val refreshToken = json.optString("refresh_token")

            if (accountId.isBlank()) {
                return@withContext SignUpResult.Error("Server response did not include a valid user account ID")
            }

            if (accessToken.isBlank()) {
                val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                    "Аккаунт создан, но вход пока недоступен. Попробуйте войти позже или обратитесь в поддержку."
                } else {
                    "Account created, but sign-in is not available yet. Try again later or contact support."
                }
                return@withContext SignUpResult.Error(msg, isUsernameTaken = false)
            }

            // Store server-authoritative session via SessionManager IMMEDIATELY so active session is established
            SessionManager.onLoginSuccess(
                context = context,
                userId = accountId,
                username = cleanUsername,
                accessToken = accessToken,
                refreshToken = refreshToken,
                virtualNumber = "",
                isTelegramVerified = false
            )

            // Ensure cryptographic keypair is generated in hardware Keystore scoped to accountId
            try {
                E2ECryptoManager.generateKeyPairIfNeeded(accountId)
            } catch (e: Exception) {
                Timber.w(e, "Keystore key generation deferred in signUp: ${e.message}")
            }
            val identityPubKey = try {
                Base64.getEncoder().encodeToString(E2ECryptoManager.getMyPublicKey(accountId).encoded)
            } catch (_: Exception) { "" }
            val signingPubKey = try {
                Base64.getEncoder().encodeToString(E2ECryptoManager.getMySigningPublicKey(accountId).encoded)
            } catch (_: Exception) { "" }

            // The profile and device use the same generated public keys but independent
            // rows. Register them concurrently to remove one network round-trip wait.
            val deviceRegistration = async(Dispatchers.IO) {
                // Never write a device row with blank keys: it would overwrite a
                // previously published key pair with empty strings. The post-signup
                // heal below retries generation/publishing when keys are missing.
                if (identityPubKey.isBlank() || signingPubKey.isBlank()) return@async
                try {
                    val deviceId = SecurePrefsManager.getDeviceId(context)
                    val devPayload = JSONObject().apply {
                        put("account_id", accountId)
                        put("device_id", deviceId)
                        put("public_key", identityPubKey)
                        put("signing_key", signingPubKey)
                        put("platform", "android")
                        put("device_name", "Android Device")
                        put("last_seen_at", java.time.Instant.now().toString())
                    }
                    val devReq = SupabaseHttp.request("$baseUrl/rest/v1/devices?on_conflict=account_id", accessToken, anonKey)
                        .header("Prefer", "resolution=merge-duplicates")
                        .post(devPayload.toString().toRequestBody(SupabaseHttp.JSON_MEDIA))
                        .build()
                    SupabaseHttp.client.newCall(devReq).execute().use { devResp ->
                        if (!devResp.isSuccessful) Timber.w("Device registration returned HTTP ${devResp.code}")
                    }
                } catch (e: Exception) {
                    Timber.d("Device registration deferred: ${e.message}")
                }
            }

            // 1. Create public profile row in profiles table
            try {
                val profilePayload = JSONObject().apply {
                    put("id", accountId)
                    put("username", cleanUsername)
                    put("display_name", cleanUsername)
                    put("normalized_username", normalized)
                    put("public_key", identityPubKey)
                    put("signing_key", signingPubKey)
                }
                val profReq = SupabaseHttp.request("$baseUrl/rest/v1/profiles", accessToken, anonKey)
                    .header("Prefer", "resolution=merge-duplicates")
                    .post(profilePayload.toString().toRequestBody(SupabaseHttp.JSON_MEDIA))
                    .build()
                SupabaseHttp.client.newCall(profReq).execute().use { profResp ->
                    val pBody = profResp.body?.string().orEmpty()
                    if (!profResp.isSuccessful) {
                        Timber.w("Profile initial sync returned HTTP ${profResp.code}")
                        deviceRegistration.await()
                        cleanupIncompleteSignUp(context, baseUrl, anonKey, accessToken)
                        return@withContext if (pBody.contains("23505")) {
                            SignUpResult.Error("Username is already taken or reserved by the operator. Please choose another.", isUsernameTaken = true)
                        } else {
                            SignUpResult.Error("Account created, but profile initialization failed (HTTP ${profResp.code}). Please try signing in.")
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "Profile initial sync exception")
                deviceRegistration.await()
                cleanupIncompleteSignUp(context, baseUrl, anonKey, accessToken)
                return@withContext SignUpResult.Error("Account created, but profile initialization failed. Please try signing in.")
            }
            deviceRegistration.await()

            // Post-registration backstop: if the Keystore read failed above, the
            // profile row was created with blank public keys and every peer's sends
            // to this account would wait for a key forever. Retry generation and
            // publish while the served row is still blank (never clobber existing).
            if (identityPubKey.isBlank() || signingPubKey.isBlank()) {
                try {
                    com.example.data.repository.UserRepository(context).ensureMyKeysPublished(accountId)
                } catch (e: Exception) {
                    Timber.w(e, "Post-signup identity key heal deferred")
                }
            }

            SignUpResult.Success(
                accountId = accountId,
                username = cleanUsername,
                accessToken = accessToken
            )
        } catch (e: Exception) {
            Timber.e(e, "Network error during signUp")
            SignUpResult.Error("Unable to connect to server. Please check your network connection.")
        }
    }

    /**
     * A session was committed right after /auth/v1/signup, before the profiles
     * row existed. If profile initialization fails the auth user must not stay
     * logged in (or keep the username reserved with no profile), so delete the
     * half-created account and clear local tokens before returning the error.
     */
    private suspend fun cleanupIncompleteSignUp(
        context: Context,
        baseUrl: String,
        anonKey: String,
        accessToken: String
    ) {
        try {
            val req = SupabaseHttp.jsonRequest(
                "$baseUrl/functions/v1/delete-account",
                accessToken,
                anonKey,
                "POST",
                "{}"
            ).build()
            SupabaseHttp.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Timber.w("Incomplete signup cleanup returned HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "Incomplete signup cleanup failed")
        }
        SessionManager.clearSessionHard(context)
    }

    /**
     * Authenticates login strictly through Supabase Auth (GoTrue).
     * Server-authoritative: returns error if credentials fail.
     * No offline local fallback or fake token creation.
     */
    suspend fun signIn(
        username: String,
        password: String,
        context: Context
    ): SignInResult = withContext(Dispatchers.IO) {
        val cleanUsername = username.trim().removePrefix("@")
        val normalized = cleanUsername.lowercase(java.util.Locale.ROOT)

        if (cleanUsername.isBlank() || password.isBlank()) {
            return@withContext SignInResult.Error("Please enter username and password")
        }

        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)
        if (anonKey.isBlank() || anonKey.contains("placeholder", ignoreCase = true)) {
            val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                "Приложение не сконфигурировано (нет Supabase anon key). Пересоберите APK с SUPABASE_ANON_KEY."
            } else {
                "Application is not configured (missing Supabase anon key). Please rebuild APK with SUPABASE_ANON_KEY."
            }
            return@withContext SignInResult.Error(msg)
        }

        val loginPayload = JSONObject().apply {
            put("email", "$normalized@hexshard.app")
            put("password", password)
        }

        val request = SupabaseHttp.jsonRequest(
            "$baseUrl/auth/v1/token?grant_type=password",
            null,
            anonKey,
            "POST",
            loginPayload.toString()
        ).build()

        try {
            Timber.i("Supabase signIn attempt for @$cleanUsername ($normalized@hexshard.app)")
            val response = SupabaseHttp.client.newCall(request).execute()
            val respBody = response.body?.string() ?: ""

            if (!response.isSuccessful) {
                Timber.w("Supabase signIn failed: HTTP ${response.code} from ${request.url} - body: $respBody")
                val parsedErrorMsg = try {
                    val j = JSONObject(respBody)
                    j.optString("error_description", j.optString("msg", j.optString("message", "")))
                } catch (_: Exception) { "" }
                val fullErr = (parsedErrorMsg + " " + respBody).lowercase()

                if (fullErr.contains("email not confirmed") || fullErr.contains("email_not_confirmed")) {
                    val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                        "Вход пока недоступен: аккаунт ещё не активен. Попробуйте позже или обратитесь в поддержку."
                    } else {
                        "Sign-in is not available yet: the account is not active. Try again later or contact support."
                    }
                    return@withContext SignInResult.Error(msg)
                }
                if (response.code == 429 || fullErr.contains("rate limit") || fullErr.contains("too many requests") || fullErr.contains("too many")) {
                    val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                        "Слишком много попыток входа (rate limit). Подождите пару минут или смените IP/VPN."
                    } else {
                        "Too many login attempts (rate limit). Please wait a couple minutes or switch IP/VPN."
                    }
                    return@withContext SignInResult.Error(msg)
                }
                if (fullErr.contains("invalid login credentials") || fullErr.contains("invalid_grant") || fullErr.contains("invalid credentials")) {
                    val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                        RussianStrings.invalidCredentials
                    } else {
                        EnglishStrings.invalidCredentials
                    }
                    return@withContext SignInResult.Error(msg)
                }

                val rawReason = if (parsedErrorMsg.isNotBlank()) parsedErrorMsg else respBody.take(200)
                val fallback = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                    "Ошибка авторизации (HTTP ${response.code}): $rawReason"
                } else {
                    "Authentication failed (HTTP ${response.code}): $rawReason"
                }
                return@withContext SignInResult.Error(fallback)
            }

            val json = JSONObject(respBody)
            val userObj = json.optJSONObject("user") ?: json
            val accountId = userObj.optString("id")
            val accessToken = json.optString("access_token")
            val refreshToken = json.optString("refresh_token")

            if (accountId.isBlank() || accessToken.isBlank()) {
                return@withContext SignInResult.Error("Server response did not include valid session tokens")
            }

            // Fetch active virtual number and verified Telegram status from Supabase
            var vNumber = ""
            var isTgVerified = com.example.data.SecurePrefsManager.isTelegramVerified(context, accountId)

            val userMeta = userObj.optJSONObject("user_metadata")
            val metaHex = userMeta?.optString("hex_number", userMeta.optString("virtual_number", "")) ?: ""
            var cleanMeta = metaHex.filter { it.isDigit() }
            if (cleanMeta.length == 11 && cleanMeta.startsWith("999")) {
                cleanMeta = cleanMeta.substring(3)
            }
            if (cleanMeta.length == 8) {
                vNumber = cleanMeta
                SecurePrefsManager.setPrivateVirtualNumber(context, cleanMeta, accountId)
            }

            // 1. Fetch and restore server-authoritative profile (display_name, bio, DOB, avatar, background, hex_number)
            try {
                val profileRepo = com.example.data.repository.ProfileRepository(context)
                profileRepo.fetchProfileFromServer(accountId, accessToken)
            } catch (e: Exception) {
                Timber.w(e, "Profile sync exception on sign-in")
            }

            // 2. Fetch server-authoritative active +999 HexShard ID via canonical RPC
            try {
                when (val activeState = VirtualNumberService.loadActiveVirtualNumber(accountId, accessToken, context)) {
                    is ActiveVirtualNumberState.Active -> {
                        vNumber = activeState.raw8Digits
                    }
                    is ActiveVirtualNumberState.NoActiveNumber -> {
                        vNumber = ""
                        SecurePrefsManager.clearPrivateVirtualNumber(context, accountId)
                    }
                    is ActiveVirtualNumberState.TemporaryError -> {
                        // Server temporarily unreachable; preserve existing valid account cache as offline fallback
                        val cached = SecurePrefsManager.getRawPrivateVirtualNumber(context, accountId)
                        if (cached.length == 8) {
                            vNumber = cached
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "Error loading active virtual number on sign-in")
            }

            try {
                val tgReq = SupabaseHttp.request("$baseUrl/rest/v1/telegram_links?account_id=eq.$accountId&select=verified&limit=1", accessToken, anonKey)
                    .get()
                    .build()
                val tgResp = SupabaseHttp.client.newCall(tgReq).execute()
                val tgBody = tgResp.body?.string() ?: ""
                if (tgResp.isSuccessful && tgBody.isNotEmpty()) {
                    val arr = JSONArray(tgBody)
                    if (arr.length() > 0) {
                        isTgVerified = arr.getJSONObject(0).optBoolean("verified", false)
                    }
                }
            } catch (e: Exception) {
                // Network/RLS hiccup: keep the last known per-account status instead of
                // overwriting it with false and showing "Not connected" forever.
                Timber.d("Error fetching telegram_links: ${e.message}")
            }

            // Ensure cryptographic keypair exists in Keystore
            try {
                E2ECryptoManager.generateKeyPairIfNeeded(accountId)
            } catch (e: Exception) {
                Timber.w(e, "Keystore key generation deferred in signIn: ${e.message}")
            }
            val identityPubKey = try {
                Base64.getEncoder().encodeToString(E2ECryptoManager.getMyPublicKey(accountId).encoded)
            } catch (_: Exception) { "" }
            val signingPubKey = try {
                Base64.getEncoder().encodeToString(E2ECryptoManager.getMySigningPublicKey(accountId).encoded)
            } catch (_: Exception) { "" }

            // Identity key publication. The device Keystore keys are generated on the
            // device that is signing in now (for example after a reinstall), and the
            // devices key directory is what peers read first. The legacy profiles
            // mirror is kept aligned too — leaving old profile keys behind made any
            // reader falling back to profiles encrypt to a key this device no longer
            // owns. Only a successful row read may decide; a failed fetch never
            // clobbers the published keys.
            if (identityPubKey.isNotBlank() && signingPubKey.isNotBlank()) {
                try {
                    val servedUrl = "$baseUrl/rest/v1/profiles?id=eq.$accountId&select=public_key,signing_key"
                    val servedReq = SupabaseHttp.request(servedUrl, accessToken, anonKey).get().build()
                    val servedBody = SupabaseHttp.client.newCall(servedReq).execute().use { it.body?.string().orEmpty() }
                    val servedArr = try { org.json.JSONArray(servedBody) } catch (_: Exception) { null }
                    val servedObj = servedArr?.optJSONObject(0)
                    val servedPub = servedObj?.optString("public_key", "") ?: ""
                    val servedSign = servedObj?.optString("signing_key", "") ?: ""
                    val rowRead = servedObj != null
                    if (rowRead && (servedPub != identityPubKey || servedSign != signingPubKey)) {
                        val profileKeys = JSONObject().apply {
                            put("public_key", identityPubKey)
                            put("signing_key", signingPubKey)
                        }.toString().toRequestBody(SupabaseHttp.JSON_MEDIA)
                        SupabaseHttp.request("$baseUrl/rest/v1/profiles?id=eq.$accountId", accessToken, anonKey)
                            .patch(profileKeys).build().let {
                                SupabaseHttp.client.newCall(it).execute().use { resp ->
                                    if (!resp.isSuccessful) Timber.w("Profile public-key sync returned HTTP ${resp.code}")
                                }
                            }
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Profile public-key sync deferred")
                }

                // Sync device public keys to the devices key directory (never blank).
                try {
                    val deviceId = SecurePrefsManager.getDeviceId(context)
                    val devPayload = JSONObject().apply {
                        put("account_id", accountId)
                        put("device_id", deviceId)
                        put("public_key", identityPubKey)
                        put("signing_key", signingPubKey)
                        put("platform", "android")
                        put("device_name", "Android Device")
                        put("last_seen_at", java.time.Instant.now().toString())
                    }
                    val devReq = SupabaseHttp.request("$baseUrl/rest/v1/devices?on_conflict=account_id", accessToken, anonKey)
                        .header("Prefer", "resolution=merge-duplicates")
                        .post(devPayload.toString().toRequestBody(SupabaseHttp.JSON_MEDIA))
                        .build()
                    SupabaseHttp.client.newCall(devReq).execute().close()
                } catch (e: Exception) {
                    Timber.d("Device key update deferred: ${e.message}")
                }
            } else {
                // Keystore read failed in this session: retry generation and publish
                // while the served row is still blank, so the account is not keyless.
                try {
                    com.example.data.repository.UserRepository(context).ensureMyKeysPublished(accountId)
                } catch (e: Exception) {
                    Timber.w(e, "Sign-in identity key heal deferred")
                }
            }

            // Commit verified session
            SessionManager.onLoginSuccess(
                context = context,
                userId = accountId,
                username = cleanUsername,
                accessToken = accessToken,
                refreshToken = refreshToken,
                virtualNumber = vNumber,
                isTelegramVerified = isTgVerified
            )

            // With the fresh session persisted, retry the keyless-account heal using
            // the stored access token (it ran above before the token was saved).
            if (identityPubKey.isBlank() || signingPubKey.isBlank()) {
                try {
                    com.example.data.repository.UserRepository(context).ensureMyKeysPublished(accountId)
                } catch (e: Exception) {
                    Timber.w(e, "Post-login identity key heal deferred")
                }
            }

            val formattedVNum = if (vNumber.isNotBlank()) com.example.util.VirtualNumberGenerator.format8Digits(vNumber) else ""

            SignInResult.Success(
                accountId = accountId,
                username = cleanUsername,
                virtualNumber = formattedVNum,
                telegramVerified = isTgVerified,
                accessToken = accessToken
            )
        } catch (e: Exception) {
            Timber.e(e, "Network exception during Supabase signIn: ${e.message}")
            val msg = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) {
                "Ошибка подключения к серверу. Проверьте интернет или VPN."
            } else {
                "Unable to connect to server. Please check your internet or VPN."
            }
            SignInResult.Error(msg)
        }
    }

    /**
     * Completely and permanently deletes the account from Supabase and wipes all local data.
     * Server deletion calls Supabase Edge Function / RPC to delete user from auth.users and all tables.
     * Client deletion cleans Room database, hardware Keystore keys, and EncryptedSharedPreferences.
     */
    suspend fun deleteAccount(context: Context, client: OkHttpClient = SupabaseHttp.client): DeleteAccountResult = withContext(Dispatchers.IO) {
        val accountId = SecurePrefsManager.getUserId(context)
        val accessToken = SecurePrefsManager.getSupabaseAccessToken(context)
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)

        if (accountId.isBlank()) {
            return@withContext DeleteAccountResult.Error("No authenticated account to delete")
        }

        var serverDeleted = false
        if (accountId.isNotBlank() && accessToken.isNotBlank() && anonKey.isNotBlank()) {
            // 1. Request server-side complete account deletion via Edge Function
            try {
                val edgePayload = JSONObject().apply {
                    put("user_id", accountId)
                    put("account_id", accountId)
                }
                val deleteReq = SupabaseHttp.jsonRequest(
                    "$baseUrl/functions/v1/delete-account",
                    accessToken,
                    anonKey,
                    "POST",
                    edgePayload.toString()
                ).build()
                val resp = client.newCall(deleteReq).execute()
                val edgeBody = resp.body?.string() ?: ""
                if (resp.isSuccessful) {
                    serverDeleted = true
                } else {
                    Timber.w("Edge function delete-account returned HTTP ${resp.code}: $edgeBody, trying RPC fallback")
                }
                resp.close()
            } catch (e: Exception) {
                Timber.w(e, "Edge function delete-account call failed, attempting RPC delete")
            }

            // 2. RPC fallback delete_user_account with schema resilience
            if (!serverDeleted) {
                val rpcPayloads = listOf(
                    JSONObject().apply { put("p_user_id", accountId) },
                    JSONObject().apply { put("p_account_id", accountId) },
                    JSONObject()
                )
                for (payload in rpcPayloads) {
                    try {
                        val rpcReq = SupabaseHttp.jsonRequest(
                            "$baseUrl/rest/v1/rpc/delete_user_account",
                            accessToken,
                            anonKey,
                            "POST",
                            payload.toString()
                        ).build()
                        val rpcResp = client.newCall(rpcReq).execute()
                        val rpcBody = rpcResp.body?.string() ?: ""
                        if (rpcResp.isSuccessful) {
                            serverDeleted = true
                            rpcResp.close()
                            break
                        }
                        rpcResp.close()
                    } catch (e: Exception) {
                        Timber.d("RPC delete_user_account with payload $payload: ${e.message}")
                    }
                }
            }

            // 3. Direct RLS table deletion for devices and profile only after server deletion confirmation
            if (serverDeleted) {
                try {
                    com.example.data.repository.ProfileBackgroundManager.removeProfileBackground(context)
                } catch (bgEx: Exception) {
                    Timber.w(bgEx, "Failed to remove profile background during account deletion")
                }

                try {
                    val delDev = SupabaseHttp.request("$baseUrl/rest/v1/devices?account_id=eq.$accountId", accessToken, anonKey)
                        .delete()
                        .build()
                    client.newCall(delDev).execute().close()

                    val delProf = SupabaseHttp.request("$baseUrl/rest/v1/profiles?id=eq.$accountId", accessToken, anonKey)
                        .delete()
                        .build()
                    client.newCall(delProf).execute().close()
                } catch (e: Exception) {
                    Timber.w(e, "Direct RLS cleanup during account deletion exception")
                }
            }
        }

        if (!serverDeleted) {
            Timber.e("Server account deletion failed. Failing closed to preserve local state and allow retry.")
            return@withContext DeleteAccountResult.Error("Server account deletion failed; local state preserved for retry.")
        }

        // 4. Wipe local Room encrypted database specifically for the target account
        try {
            val db = AppDatabase.getDatabase(context)
            if (accountId.isNotBlank()) {
                db.chatDao().clearAllOutboxForAccount(accountId)
                db.chatDao().clearAllMessagesForAccount(accountId)
                db.chatDao().clearAllChatsForAccount(accountId)
            }
        } catch (e: Exception) {
            Timber.w(e, "Error clearing local Room database for account $accountId")
        }

        // 5. Delete hardware-backed cryptographic keys for target account
        try {
            E2ECryptoManager.deleteKeys(accountId)
        } catch (e: Exception) {
            Timber.w(e, "Error deleting cryptographic keys for account $accountId")
        }

        // 6. Clear active session state
        SessionManager.clearSession(context)

        DeleteAccountResult.Success(accountId)
    }
}
