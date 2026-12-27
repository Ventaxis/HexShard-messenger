package com.example.network

import android.content.Context
import com.example.data.SecurePrefsManager
import com.example.network.supabase.SupabaseConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

sealed class AiResult {
    data class Success(val reply: String, val persona: String = "") : AiResult()
    object Unauthorized : AiResult()
    object FunctionNotFound : AiResult()
    object DeploymentUnavailable : AiResult()
    object ModelUnavailable : AiResult()
    object ConfigurationError : AiResult()
    data class RateLimited(val retryAfterSeconds: Long = 2) : AiResult()
    data class InvalidRequest(val detail: String? = null) : AiResult()
    object NetworkError : AiResult()
    data class UpstreamError(val code: String, val message: String) : AiResult()
    data class Error(val code: String, val message: String) : AiResult()
    object Loading : AiResult()
}

@Singleton
class AiAssistantService @Inject constructor(
    @param:ApplicationContext private val context: Context
) {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            // Server worst case: web search (6s) + a multi-model fallback chain (3 x 20s)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val lastRequestTimestamp = AtomicLong(0L)
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    companion object {
        private const val MAX_PROMPT_LENGTH = 4000
        // Server-side cooldown is 1200 ms — the client interval must exceed it, or quick
        // sends are guaranteed to bounce off the server limiter.
        private const val MIN_INTERVAL_MS = 1300L
        /** The server refreshes the model capability map at most once per 5 hours. */
        const val CAPABILITIES_TTL_MS = 5L * 60L * 60L * 1000L

        /** Cached capability map when fresher than 5 hours, else null. */
        fun cachedCapabilities(context: Context): AiCapabilities? {
            return try {
                val at = SecurePrefsManager.getAiCapabilitiesAt(context)
                val json = SecurePrefsManager.getAiCapabilitiesJson(context) ?: return null
                if (at <= 0L || System.currentTimeMillis() - at > CAPABILITIES_TTL_MS) return null
                AiCapabilities.parse(JSONObject(json), at)
            } catch (_: Exception) {
                null
            }
        }

        /** Last cached map of any age (offline fallback), else the static defaults. */
        fun capabilitiesOrDefaults(context: Context): AiCapabilities {
            try {
                val json = SecurePrefsManager.getAiCapabilitiesJson(context)
                if (json != null) {
                    val at = SecurePrefsManager.getAiCapabilitiesAt(context)
                    AiCapabilities.parse(JSONObject(json), at)?.let { return it }
                }
            } catch (_: Exception) {
                // fall through to defaults
            }
            return AiCapabilities.defaults()
        }
    }

    /**
     * Returns the per-persona model capability map. A fresh server response is
     * cached in secure prefs for 5 hours; when the network or the `ai-models`
     * endpoint is unavailable the last cached map (or the static defaults) is
     * returned instead. Never throws.
     */
    suspend fun fetchCapabilities(forceRefresh: Boolean = false): AiCapabilities = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            cachedCapabilities(context)?.let { return@withContext it }
        }
        val token = SecurePrefsManager.getSupabaseAccessToken(context)
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)
        if (token.isBlank() || anonKey.isBlank()) return@withContext capabilitiesOrDefaults(context)

        val req = Request.Builder()
            .url("$baseUrl/functions/v1/ai-models")
            .header("apikey", anonKey)
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .post(JSONObject().apply { put("action", "capabilities") }.toString().toRequestBody(JSON_MEDIA))
            .build()
        try {
            httpClient.newCall(req).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Timber.w("ai-models responded with HTTP ${response.code}")
                    return@withContext capabilitiesOrDefaults(context)
                }
                val now = System.currentTimeMillis()
                val parsed = try { AiCapabilities.parse(JSONObject(body), now) } catch (_: Exception) { null }
                if (parsed != null) {
                    SecurePrefsManager.setAiCapabilities(context, body, now)
                    parsed
                } else {
                    capabilitiesOrDefaults(context)
                }
            }
        } catch (e: IOException) {
            Timber.w(e, "Network error calling ai-models edge function")
            capabilitiesOrDefaults(context)
        } catch (e: Exception) {
            Timber.w(e, "Unexpected error calling ai-models edge function")
            capabilitiesOrDefaults(context)
        }
    }

    suspend fun requestAssistant(
        prompt: String,
        imageBytes: ByteArray? = null,
        imageMimeType: String? = null,
        history: List<Pair<String, String>> = emptyList(),
        modelOption: AiModelOption = AiModelOption.DEFAULT
    ): AiResult = withContext(Dispatchers.IO) {
        val sanitizedPrompt = prompt.trim().take(MAX_PROMPT_LENGTH)
        if (sanitizedPrompt.isBlank() && (imageBytes == null || imageBytes.isEmpty())) {
            return@withContext AiResult.InvalidRequest(detail = "Prompt is empty")
        }
        val effectivePrompt = if (sanitizedPrompt.isNotBlank()) sanitizedPrompt else "Пожалуйста, посмотри и проанализируй эту фотографию. Расскажи подробно, что на ней изображено."

        val now = System.currentTimeMillis()
        val last = lastRequestTimestamp.get()
        if (now - last < MIN_INTERVAL_MS) {
            val retrySec = ((MIN_INTERVAL_MS - (now - last)) / 1000).coerceAtLeast(1)
            return@withContext AiResult.RateLimited(retryAfterSeconds = retrySec)
        }
        lastRequestTimestamp.set(now)

        // Cloud-first: the edge function owns model choice, persona prompts and keys.
        val userToken = SecurePrefsManager.getSupabaseAccessToken(context)
        if (userToken.isBlank()) {
            return@withContext AiResult.Unauthorized
        }

        callSupabaseEdgeFunction(effectivePrompt, imageBytes, imageMimeType, history, modelOption)
    }

    private suspend fun callSupabaseEdgeFunction(
        prompt: String,
        imageBytes: ByteArray?,
        imageMimeType: String?,
        history: List<Pair<String, String>>,
        modelOption: AiModelOption
    ): AiResult = withContext(Dispatchers.IO) {
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)
        val userToken = SecurePrefsManager.getSupabaseAccessToken(context)

        if (userToken.isBlank()) {
            return@withContext AiResult.Unauthorized
        }

        val authHeader = "Bearer $userToken"

        val messagesArray = JSONArray()
        val recentHistory = history.takeLast(10)
        for ((role, text) in recentHistory) {
            val cleanText = text.trim().take(MAX_PROMPT_LENGTH)
            if (cleanText.isBlank()) continue
            val roleStr = if (role.equals("model", ignoreCase = true) || role.equals("assistant", ignoreCase = true)) {
                "model"
            } else {
                "user"
            }
            messagesArray.put(JSONObject().apply {
                put("role", roleStr)
                put("text", cleanText)
            })
        }

        val currentMsgObj = JSONObject().apply {
            put("role", "user")
            put("text", prompt)
            if (imageBytes != null && imageBytes.isNotEmpty()) {
                val b64 = android.util.Base64.encodeToString(imageBytes, android.util.Base64.NO_WRAP)
                put("image", b64)
                put("mime_type", imageMimeType ?: "image/jpeg")
            }
        }
        messagesArray.put(currentMsgObj)

        val requestPayload = JSONObject().apply {
            put("persona_id", modelOption.personaId.lowercase())
            put("messages", messagesArray)
            // Optional per-user tuning. Every value is clamped server-side; sending
            // nothing keeps the persona defaults exactly as before. Settings are
            // stored per persona: HexShard AI ("hexagon") and Ventaxis AI
            // ("ventaxis") do not share temperature, reasoning level or extra prompt.
            val aiUserId = SecurePrefsManager.getUserId(context)
            val personaId = modelOption.personaId.lowercase()
            val aiTemperature = SecurePrefsManager.getAiTemperature(context, aiUserId, personaId)
            val aiReasoning = SecurePrefsManager.getAiReasoningEffort(context, aiUserId, personaId)
            val aiExtraPrompt = SecurePrefsManager.getAiExtraPrompt(context, aiUserId, personaId)
            val settings = JSONObject()
            if (aiTemperature >= 0f) settings.put("temperature", aiTemperature.toDouble())
            // Only send a level the persona's model accepts (according to the
            // cached 5-hour capability map); the server enforces the same rule.
            val cachedCaps = cachedCapabilities(context)
            if (aiReasoning != "auto" && (cachedCaps == null || cachedCaps.supportsLevel(personaId, aiReasoning))) {
                settings.put("reasoning_effort", aiReasoning)
            }
            if (aiExtraPrompt.isNotBlank()) settings.put("extra_instructions", aiExtraPrompt.trim())
            if (settings.length() > 0) put("settings", settings)
        }

        val edgeFunctionUrl = "$baseUrl/functions/v1/ai-assistant"
        val req = Request.Builder()
            .url(edgeFunctionUrl)
            .header("apikey", anonKey)
            .header("Authorization", authHeader)
            .header("Content-Type", "application/json")
            .post(requestPayload.toString().toRequestBody(JSON_MEDIA))
            .build()

        try {
            httpClient.newCall(req).execute().use { response ->
                val respString = response.body?.string().orEmpty()
                val code = response.code

                if (response.isSuccessful && respString.isNotBlank()) {
                    val json = JSONObject(respString)
                    val ok = if (json.has("ok")) json.getBoolean("ok") else true
                    val reply = json.optString("reply", "")
                    if (ok && reply.isNotBlank()) {
                        val persona = json.optString("persona_id", json.optString("persona", modelOption.personaId))
                        return@withContext AiResult.Success(reply.trim(), persona)
                    }
                }

                Timber.w("AI edge function responded with HTTP $code: $respString")
                val jsonError = try { JSONObject(respString) } catch (_: Exception) { null }
                val errorCode = jsonError?.optString("code")?.ifBlank { null } ?: "HTTP_$code"
                val errorMsg = jsonError?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: jsonError?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "AI error ($code)"

                when {
                    code == 404 || errorCode == "NOT_FOUND" -> AiResult.FunctionNotFound
                    code == 401 || errorCode == "AI_UNAUTHORIZED" -> AiResult.Unauthorized
                    code == 429 || errorCode == "AI_RATE_LIMITED" || errorCode == "AI_QUOTA_EXCEEDED" -> {
                        val retrySec = jsonError?.optLong("retry_after_seconds", 5L) ?: 5L
                        AiResult.RateLimited(retrySec)
                    }
                    errorCode == "AI_MODEL_UNAVAILABLE" -> AiResult.ModelUnavailable
                    errorCode == "AI_UNAVAILABLE" || code == 503 -> AiResult.DeploymentUnavailable
                    errorCode == "AI_CONFIG_ERROR" -> AiResult.ConfigurationError
                    code == 400 || errorCode == "AI_INVALID_REQUEST" || errorCode == "UNKNOWN_PERSONA" -> AiResult.InvalidRequest(detail = errorMsg.takeIf { it != "AI error ($code)" })
                    code == 502 || errorCode == "AI_UPSTREAM_ERROR" -> AiResult.UpstreamError(errorCode, errorMsg)
                    else -> AiResult.Error(errorCode, errorMsg)
                }
            }
        } catch (e: IOException) {
            Timber.e(e, "Network error calling ai-assistant edge function")
            AiResult.NetworkError
        } catch (e: Exception) {
            Timber.e(e, "Unexpected error calling ai-assistant edge function")
            AiResult.Error("CLIENT_ERROR", e.message ?: "Client processing error")
        }
    }
}
