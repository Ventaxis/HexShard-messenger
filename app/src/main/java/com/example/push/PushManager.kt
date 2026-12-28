package com.example.push

import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R
import com.example.calls.CallManager
import com.example.calls.CallState
import com.example.data.SecurePrefsManager
import com.example.network.supabase.SupabaseConfig
import com.example.ui.AppLanguage
import com.example.ui.LocalizationManager
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import timber.log.Timber

/**
 * FCM glue: data-only pings (no message content ever reaches Firebase).
 * Token is uploaded to the account's devices row; a missed upload is retried
 * on the next token refresh / app start.
 */
object PushManager {
    private val client = OkHttpClient()

    const val CHANNEL_MESSAGE = "hexshard_messages"
    const val CHANNEL_CALL = "hexshard_calls"

    /**
     * Stable id for the content-free FCM "incoming call" ping notification.
     * Kept separate from CallForegroundService's foreground notification
     * (4201) so the real call notification can replace/cancel it.
     */
    const val NOTIFICATION_ID_CALL = 4206

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val isRu = LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MESSAGE,
                if (isRu) "Сообщения" else "Messages",
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CALL,
                if (isRu) "Звонки" else "Calls",
                NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    suspend fun uploadToken(context: Context, token: String) {
        try {
            uploadTokenInternal(context, token)
        } catch (e: Exception) {
            // Never let an encrypted-prefs/SDK failure crash the caller's scope.
            Timber.w(e, "Push token upload failed")
            try {
                SecurePrefsManager.getPrefs(context).edit().putString("fcm_token_pending", token).apply()
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun uploadTokenInternal(context: Context, token: String) {
        val uid = SecurePrefsManager.getUserId(context)
        val accessToken = SecurePrefsManager.getSupabaseAccessToken(context)
        if (uid.isBlank() || accessToken.isBlank()) {
            SecurePrefsManager.getPrefs(context).edit().putString("fcm_token_pending", token).apply()
            return
        }
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)
        val deviceId = SecurePrefsManager.getDeviceId(context)
        // POST upsert (not PATCH): PATCH updates zero rows when the device row does
        // not exist yet and still returns 2xx, silently losing the push token.
        val body = JSONObject()
            .put("account_id", uid)
            .put("device_id", deviceId)
            .put("platform", "android")
            .put("fcm_token", token)
            .put("last_seen_at", java.time.Instant.now().toString())
            .toString()
            .toRequestBody("application/json".toMediaTypeOrNull())
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/devices?on_conflict=account_id")
            .header("apikey", anonKey)
            .header("Authorization", "Bearer $accessToken")
            .header("Prefer", "resolution=merge-duplicates")
            .post(body)
            .build()
        try {
            client.newCall(request).execute().use { resp ->
                if (resp.isSuccessful) {
                    SecurePrefsManager.getPrefs(context).edit().remove("fcm_token_pending").apply()
                } else {
                    Timber.w("Push token upload: HTTP ${resp.code}")
                    SecurePrefsManager.getPrefs(context).edit().putString("fcm_token_pending", token).apply()
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "Push token upload failed")
            SecurePrefsManager.getPrefs(context).edit().putString("fcm_token_pending", token).apply()
        }
    }

    /**
     * Detach this device's FCM token from the account that is signing out, so
     * content-free pings for the old account stop arriving on a device where a
     * different account may now be logged in. Best effort: call before revoking
     * the session token.
     */
    suspend fun clearTokenOnLogout(context: Context) {
        val prefs = SecurePrefsManager.getPrefs(context)
        prefs.edit().remove("fcm_token_pending").apply()
        val uid = SecurePrefsManager.getUserId(context)
        val accessToken = SecurePrefsManager.getSupabaseAccessToken(context)
        val anonKey = SupabaseConfig.getAnonKey(context)
        val baseUrl = SupabaseConfig.getBaseUrl()
        if (uid.isBlank() || accessToken.isBlank() || anonKey.isBlank() || baseUrl.isBlank()) return
        val body = JSONObject().put("fcm_token", "").toString().toRequestBody("application/json".toMediaTypeOrNull())
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/devices?account_id=eq.$uid")
            .header("apikey", anonKey)
            .header("Authorization", "Bearer $accessToken")
            .header("Prefer", "return=minimal")
            .patch(body)
            .build()
        try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) Timber.w("Push token detach: HTTP ${resp.code}")
            }
        } catch (e: Exception) {
            Timber.w(e, "Push token detach failed")
        }
    }

    /**
     * Fire-and-forget content-free ping to the recipient via send-push. The
     * server forwards only `kind` to FCM; `fromName` is retained for call-site
     * compatibility and is never included in the request payload.
     */
    @Suppress("UNUSED_PARAMETER")
    fun sendPing(context: Context, recipientUid: String, kind: String, fromName: String) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val token = SecurePrefsManager.getSupabaseAccessToken(context)
                val anonKey = SupabaseConfig.getAnonKey(context)
                val baseUrl = SupabaseConfig.getBaseUrl()
                if (token.isBlank() || baseUrl.isBlank()) return@launch
                val payload = JSONObject()
                    .put("recipient", recipientUid)
                    .put("kind", kind)
                val request = Request.Builder()
                    .url("$baseUrl/functions/v1/send-push")
                    .header("apikey", anonKey)
                    .header("Authorization", "Bearer $token")
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull()))
                    .build()
                client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) Timber.w("Push ping ($kind): HTTP ${resp.code}")
                }
            } catch (e: Exception) {
                // Covers both request failures and encrypted-prefs/SDK failures.
                Timber.w(e, "Push ping failed")
            }
        }
    }

    /** True while the calls layer already owns a live-call UI/notification. */
    internal fun isCallUiActive(): Boolean = when (CallManager.state.value) {
        is CallState.Ringing,
        is CallState.Calling,
        is CallState.Active -> true
        is CallState.Idle,
        is CallState.Ended -> false
    }

    fun showLocalNotification(context: Context, channelId: String, title: String, text: String) {
        if (!SecurePrefsManager.isNotificationsEnabled(context)) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_hexshard)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(if (channelId == CHANNEL_CALL) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(if (channelId == CHANNEL_CALL) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        val notificationId = if (channelId == CHANNEL_CALL) {
            NOTIFICATION_ID_CALL
        } else {
            System.currentTimeMillis().toInt()
        }
        try {
            nm.notify(notificationId, notification)
        } catch (e: Exception) {
            Timber.w(e, "Local push notification rejected by system")
        }
    }
}

class HexShardMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch { PushManager.uploadToken(applicationContext, token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        try {
            handleMessage(message)
        } catch (e: Exception) {
            // An encrypted-prefs/Keystore failure must not crash the FCM worker.
            Timber.w(e, "FCM message handling failed")
        }
    }

    private fun handleMessage(message: RemoteMessage) {
        val data = message.data
        val kind = if (data["kind"] == "call") "call" else "message"
        val context = applicationContext
        val currentUid = SecurePrefsManager.getUserId(context)
        // No signed-in account: there is nothing legitimate to notify, and this
        // also drops any stale ping left over from a previous account.
        if (currentUid.isBlank()) return
        // Wake the sync pass: a data-only ping should pull the waiting message even
        // if the process was alive with a dead WebSocket.
        val repo = (application as? com.example.HexShardApplication)?.chatRepository
        try {
            repo?.refreshAccount()
        } catch (_: Exception) { /* best-effort */ }
        // Respect both the in-app toggle and the Android 13+ runtime permission.
        if (!SecurePrefsManager.isNotificationsEnabled(context)) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        PushManager.ensureChannels(context)
        // S-10: FCM carries only `kind` (no sender name/UID or recipient UUID).
        // Resolve a friendly title from the current account's encrypted local DB;
        // if nothing unread is there yet, show a generic, content-free title.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val foundName = try {
                    withTimeoutOrNull(1500L) { repo?.getLatestUnreadChatName() }
                } catch (e: Exception) {
                    Timber.w(e, "Unread chat lookup for push title failed")
                    null
                }
                val unmutedChat = try {
                    withTimeoutOrNull(1500L) { repo?.getLatestUnmutedUnreadChatForPush() }
                } catch (e: Exception) {
                    Timber.w(e, "Unmuted unread chat lookup for push failed")
                    null
                }
                val anyUnread = try {
                    withTimeoutOrNull(1500L) { repo?.hasAnyUnreadChat() } ?: false
                } catch (e: Exception) {
                    Timber.w(e, "Unread count lookup for push failed")
                    false
                }
                val chatName = foundName?.takeIf { it.isNotBlank() }
                val isRu = LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN
                // Muted chat: suppress the message alert when every unread chat is muted
                // (calls are never suppressed — same as WhatsApp/Telegram).
                if (kind != "call" && unmutedChat == null && anyUnread) {
                    return@launch
                }
                if (kind == "call") {
                    // If signaling already delivered the offer, the calls layer shows
                    // the real CallStyle notification — do not stack a second alert.
                    if (!PushManager.isCallUiActive()) {
                        PushManager.showLocalNotification(
                            context, PushManager.CHANNEL_CALL,
                            if (isRu) "Входящий звонок" else "Incoming call",
                            chatName ?: "HexShard"
                        )
                    }
                } else if (unmutedChat != null) {
                    PushManager.showLocalNotification(
                        context, PushManager.CHANNEL_MESSAGE,
                        unmutedChat.name.takeIf { it.isNotBlank() } ?: "HexShard",
                        if (isRu) "Новое сообщение" else "New message"
                    )
                } else {
                    PushManager.showLocalNotification(
                        context, PushManager.CHANNEL_MESSAGE,
                        if (isRu) "Новое сообщение" else "New message",
                        "HexShard"
                    )
                }
            } catch (e: Exception) {
                Timber.w(e, "Push notification failed")
            }
        }
    }
}
