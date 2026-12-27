package com.example.data.repository

import android.content.Context
import com.example.data.SecurePrefsManager
import com.example.network.SupabaseHttp
import com.example.network.supabase.SupabaseConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Client-side moderation actions backed by the SECURITY DEFINER PostgREST RPCs:
 * `block_user`, `unblock_user`, `report_user`, `list_blocked_users`, plus the
 * owner-scoped `blocked_users` read used for the per-peer blocked-state check.
 *
 * The caller identity is derived server-side from the user's Supabase access token
 * (Authorization: Bearer); the client never sends an actor id. All validation is
 * repeated here before the request so malformed input never reaches the backend.
 */
class ModerationRepository(
    private val context: Context? = null
) {
    // Same small-request timeouts as UserRepository key/profile lookups.
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** Blocks [userId] for the signed-in user. RPC `block_user` → `{ "blocked": true }`. */
    suspend fun blockUser(userId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val target = userId.trim()
        if (!UUID_REGEX.matches(target)) return@withContext Result.failure(ModerationError.InvalidUserId)
        if (isSelf(target)) return@withContext Result.failure(ModerationError.InvalidTarget)
        val payload = JSONObject().apply { put("p_blocked", target) }
        executeRpc("block_user", payload).toUnit("blocked", expected = true)
    }

    /** Unblocks [userId]. RPC `unblock_user` → `{ "blocked": false }`. */
    suspend fun unblockUser(userId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val target = userId.trim()
        if (!UUID_REGEX.matches(target)) return@withContext Result.failure(ModerationError.InvalidUserId)
        if (isSelf(target)) return@withContext Result.failure(ModerationError.InvalidTarget)
        val payload = JSONObject().apply { put("p_blocked", target) }
        executeRpc("unblock_user", payload).toUnit("blocked", expected = false)
    }

    /**
     * Reports [userId] with a whitelisted [reason] code, optional [details]
     * (truncated to [MAX_DETAILS_LENGTH] characters defensively) and an optional
     * [messageId] of the reported message (truncated to [MAX_MESSAGE_ID_LENGTH];
     * blank becomes SQL NULL).
     * RPC `report_user` → `{ "reported": true, "id": "..." }`.
     */
    suspend fun reportUser(
        userId: String,
        reason: String,
        details: String,
        messageId: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val target = userId.trim()
        if (!UUID_REGEX.matches(target)) return@withContext Result.failure(ModerationError.InvalidUserId)
        if (isSelf(target)) return@withContext Result.failure(ModerationError.InvalidTarget)
        val cleanReason = reason.trim().lowercase(Locale.ROOT)
        if (cleanReason !in ALLOWED_REPORT_REASONS) return@withContext Result.failure(ModerationError.InvalidReason)
        val cleanMessageId = messageId
            ?.trim()
            ?.take(MAX_MESSAGE_ID_LENGTH)
            ?.takeIf { it.isNotEmpty() }
        val payload = JSONObject().apply {
            put("p_target", target)
            put("p_reason", cleanReason)
            put("p_details", details.trim().take(MAX_DETAILS_LENGTH))
            put("p_message_id", cleanMessageId ?: JSONObject.NULL)
        }
        executeRpc("report_user", payload).toUnit("reported", expected = true)
    }

    /**
     * Lists users blocked by the signed-in user via RPC `list_blocked_users`.
     * A set-returning PostgREST function answers with a top-level JSON array
     * (not an object), so the response is parsed with [JSONArray].
     */
    suspend fun listBlockedUsers(): Result<List<BlockedUser>> = withContext(Dispatchers.IO) {
        val raw = executeRpcRaw("list_blocked_users", JSONObject())
        val error = raw.exceptionOrNull()
        if (error != null) return@withContext Result.failure(error)
        parseBlockedUsers(raw.getOrDefault(""))
    }

    /**
     * Returns whether the signed-in user currently blocks [userId].
     *
     * Reads `public.blocked_users` directly through PostgREST GET (RLS policy
     * `blocked_users_select_own` restricts rows to `blocker_id = auth.uid()`; the
     * query also filters by the locally stored user id). Any network/HTTP failure
     * is returned as `Result.failure` so callers can keep the state unknown
     * instead of showing a wrong "Blocked" label.
     */
    suspend fun isBlockedByMe(userId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val target = userId.trim()
        if (!UUID_REGEX.matches(target)) return@withContext Result.failure(ModerationError.InvalidUserId)
        val ctx = context ?: return@withContext Result.failure(ModerationError.NotSignedIn)
        val me = SecurePrefsManager.getUserId(ctx).trim()
        if (!UUID_REGEX.matches(me)) return@withContext Result.failure(ModerationError.NotSignedIn)
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(ctx)
        val token = SecurePrefsManager.getSupabaseAccessToken(ctx)
        if (anonKey.isBlank()) return@withContext Result.failure(ModerationError.ActionFailed)
        if (token.isBlank()) return@withContext Result.failure(ModerationError.NotSignedIn)

        val url = "$baseUrl/rest/v1/blocked_users" +
            "?blocker_id=eq.$me&blocked_id=eq.$target&select=blocked_id&limit=1"
        try {
            val request = SupabaseHttp.request(url, token, anonKey).get().build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    // Status code only: never log bodies, tokens or user ids.
                    Timber.w("Moderation blocked-state query failed with HTTP ${response.code}")
                    Result.failure(httpError(response.code, body))
                } else {
                    val trimmed = body.trim()
                    val blocked = trimmed.isNotEmpty() && trimmed != "null" && JSONArray(trimmed).length() > 0
                    Result.success(blocked)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            Timber.w(e, "Moderation blocked-state query network error")
            Result.failure(ModerationError.NoConnection)
        } catch (e: Exception) {
            // Class name only: exception messages may carry response fragments.
            Timber.w("Moderation blocked-state query failed (${e.javaClass.simpleName})")
            Result.failure(ModerationError.ActionFailed)
        }
    }

    private fun isSelf(userId: String): Boolean {
        val ctx = context ?: return false
        val current = SecurePrefsManager.getUserId(ctx)
        return current.isNotBlank() && current.equals(userId, ignoreCase = true)
    }

    /** Maps a successful RPC body into `Result<Unit>`, rejecting a contradictory flag. */
    private fun Result<JSONObject?>.toUnit(flag: String, expected: Boolean): Result<Unit> {
        val error = exceptionOrNull()
        if (error != null) return Result.failure(error)
        val body = getOrNull()
        if (body != null && body.has(flag) && body.optBoolean(flag, expected) != expected) {
            return Result.failure(ModerationError.ActionFailed)
        }
        return Result.success(Unit)
    }

    /**
     * Executes a PostgREST RPC and returns the raw successful body, so callers can
     * decode either a JSON object (`block_user`, ...) or a JSON array
     * (`list_blocked_users`).
     */
    private suspend fun executeRpcRaw(rpcName: String, payload: JSONObject): Result<String> {
        val ctx = context ?: return Result.failure(ModerationError.NotSignedIn)
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(ctx)
        val token = SecurePrefsManager.getSupabaseAccessToken(ctx)
        if (anonKey.isBlank()) return Result.failure(ModerationError.ActionFailed)
        if (token.isBlank()) return Result.failure(ModerationError.NotSignedIn)

        return try {
            val request = SupabaseHttp.jsonRequest(
                "$baseUrl/rest/v1/rpc/$rpcName",
                token,
                anonKey,
                "POST",
                payload.toString()
            ).build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    // Status code only: never log payloads, tokens or user ids.
                    Timber.w("Moderation RPC $rpcName failed with HTTP ${response.code}")
                    Result.failure(httpError(response.code, body))
                } else {
                    Result.success(body)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            Timber.w(e, "Moderation RPC $rpcName network error")
            Result.failure(ModerationError.NoConnection)
        } catch (e: Exception) {
            Timber.w("Moderation RPC $rpcName failed (${e.javaClass.simpleName})")
            Result.failure(ModerationError.ActionFailed)
        }
    }

    private suspend fun executeRpc(rpcName: String, payload: JSONObject): Result<JSONObject?> {
        val raw = executeRpcRaw(rpcName, payload)
        val error = raw.exceptionOrNull()
        if (error != null) return Result.failure(error)
        return parseBody(raw.getOrDefault(""))
    }

    private fun parseBody(body: String): Result<JSONObject?> {
        val trimmed = body.trim()
        if (trimmed.isEmpty() || trimmed == "null") return Result.success(null)
        return try {
            Result.success(JSONObject(trimmed))
        } catch (e: Exception) {
            Timber.w("Moderation RPC returned an unreadable body (${e.javaClass.simpleName})")
            Result.failure(ModerationError.ActionFailed)
        }
    }

    private fun parseBlockedUsers(body: String): Result<List<BlockedUser>> {
        val trimmed = body.trim()
        if (trimmed.isEmpty() || trimmed == "null") return Result.success(emptyList())
        return try {
            val array = JSONArray(trimmed)
            val users = buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = if (obj.isNull("blocked_id")) "" else obj.optString("blocked_id").trim()
                    if (id.isEmpty()) continue
                    add(
                        BlockedUser(
                            id = id,
                            displayName = obj.optNullableString("display_name"),
                            username = obj.optNullableString("username"),
                            blockedAt = obj.optNullableString("blocked_at")
                        )
                    )
                }
            }
            Result.success(users)
        } catch (e: Exception) {
            Timber.w("Moderation list_blocked_users returned an unreadable body (${e.javaClass.simpleName})")
            Result.failure(ModerationError.ActionFailed)
        }
    }

    /** org.json.optString turns JSON null into "null", so check [isNull] explicitly. */
    private fun JSONObject.optNullableString(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name).trim().takeIf { it.isNotEmpty() }

    /**
     * Maps PostgREST HTTP failures to typed moderation errors. PostgREST sends
     * `{ "code": "...", "message": "...", ... }`; the client inspects that body
     * only to pick an error type and never logs or exposes it.
     */
    private fun httpError(code: Int, body: String): ModerationError {
        val (pgCode, pgMessage) = parsePostgrestError(body)
        val loweredMessage = pgMessage.lowercase(Locale.ROOT)
        val loweredBody = body.take(MAX_ERROR_BODY_INSPECT).lowercase(Locale.ROOT)

        // report_user raises SQLSTATE PT429 / 'report_rate_limit_exceeded';
        // depending on the gateway/proxy version it can surface as 400 or 429.
        if (code == 429 || pgCode == "PT429" ||
            loweredBody.contains("pt429") ||
            loweredBody.contains("report_rate_limit_exceeded")
        ) {
            return ModerationError.RateLimited
        }
        // 42501 also covers 'authentication required' when auth.uid() is null.
        if (pgCode == "42501" && loweredMessage.contains("authentication")) {
            return ModerationError.NotSignedIn
        }
        // Invalid parameter value / malformed uuid from the server-side guards.
        if (pgCode == "22023" || pgCode == "22P02") {
            return if (loweredMessage.contains("reason")) {
                ModerationError.InvalidReason
            } else {
                ModerationError.ActionFailed
            }
        }
        return when (code) {
            401 -> ModerationError.NotSignedIn
            403 -> ModerationError.AccessDenied
            409 -> ModerationError.ActionFailed
            in 500..599 -> ModerationError.ServerUnavailable
            else -> ModerationError.ActionFailed
        }
    }

    /** Extracts PostgREST `{code, message}` fields without retaining the body. */
    private fun parsePostgrestError(body: String): Pair<String, String> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return "" to ""
        return try {
            val obj = JSONObject(trimmed)
            obj.optString("code").trim().uppercase(Locale.ROOT) to obj.optString("message").trim()
        } catch (e: Exception) {
            // Non-JSON gateway/proxy error page: inspect a short capped prefix only.
            "" to trimmed.take(MAX_ERROR_BODY_INSPECT).lowercase(Locale.ROOT)
        }
    }

    companion object {
        const val MAX_DETAILS_LENGTH = 500
        const val MAX_MESSAGE_ID_LENGTH = 128
        private const val MAX_ERROR_BODY_INSPECT = 1024
        val ALLOWED_REPORT_REASONS: Set<String> = setOf("spam", "abuse", "scam", "impersonation", "other")
        private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}

/**
 * One row from the `list_blocked_users` RPC. [id] is the blocked user's UUID;
 * profile labels are nullable because a profile row/field may be absent.
 */
data class BlockedUser(
    val id: String,
    val displayName: String?,
    val username: String?,
    val blockedAt: String?
)

/**
 * Typed moderation failures so the UI layer can show a human-readable message
 * without parsing raw HTTP/JSON content.
 */
sealed class ModerationError(message: String) : Exception(message) {
    object InvalidUserId : ModerationError("Invalid user id")
    object InvalidTarget : ModerationError("Action is not available for this user")
    object InvalidReason : ModerationError("Invalid report reason")
    object NotSignedIn : ModerationError("Sign in required")
    object NoConnection : ModerationError("No connection")
    object RateLimited : ModerationError("Too many requests")
    object AccessDenied : ModerationError("Access denied")
    object ServerUnavailable : ModerationError("Server unavailable")
    object ActionFailed : ModerationError("Action failed")
}
