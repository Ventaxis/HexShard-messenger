package com.example.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ActiveChatTracker
import com.example.ui.AppLanguage
import com.example.ui.LocalizationManager
import timber.log.Timber

/**
 * Keeps an audio call alive outside the Activity: a microphone foreground
 * service shows the CallStyle notification for Calling / Ringing / Active
 * states, with Accept / Decline / Hang up actions wired to [CallActionReceiver].
 *
 * [CallManager] mirrors its [CallState] into [sync]: live states start the
 * service (or, when the system forbids a background microphone FGS start, post
 * a plain notification with a full-screen intent on Ringing); Idle/Ended stop
 * the service and dismiss the notification.
 */
class CallForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val state = CallManager.state.value
        val live = state.isLiveCall()
        // startForegroundService() always requires a foreground promotion, even
        // if the call ended while this command was in flight.
        val notification: Notification =
            if (live) buildCallNotification(this, state) ?: buildPlaceholderNotification(this)
            else buildPlaceholderNotification(this)
        return try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            if (!live) {
                isRunning = false
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
                stopSelf()
            } else {
                isRunning = true
            }
            Service.START_NOT_STICKY
        } catch (e: Exception) {
            // Android 12+ background FGS start restriction or Android 14
            // while-in-use microphone rule: keep the call reachable through a
            // plain notification instead of crashing the service.
            Timber.w(e, "Unable to enter foreground for call; falling back to notification")
            try {
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
            }
            stopSelf()
            if (live) postNotification(this, notification)
            Service.START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        isRunning = false
        try {
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 4201

        private const val REQUEST_OPEN = 4202
        private const val REQUEST_ANSWER = 4203
        private const val REQUEST_DECLINE = 4204
        private const val REQUEST_HANG_UP = 4205

        private const val CHANNEL_CALL_RINGING = "hexshard_call_ringing"
        private const val CHANNEL_CALL_ONGOING = "hexshard_call_ongoing"

        @Volatile
        private var isRunning = false

        /**
         * Starts/updates/stops the call foreground service (or its notification
         * fallback) to match [state]. Safe to call from any thread.
         */
        internal fun sync(context: Context, state: CallState) {
            val appContext = context.applicationContext
            if (state.isLiveCall()) {
                showCall(appContext, state)
            } else {
                dismiss(appContext)
            }
        }

        /** Stops the service and removes the call notification (if any). */
        internal fun dismiss(context: Context) {
            if (isRunning) {
                try {
                    context.stopService(Intent(context, CallForegroundService::class.java))
                } catch (e: Exception) {
                    Timber.w(e, "Failed to stop call foreground service")
                }
            }
            try {
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            } catch (e: Exception) {
                Timber.w(e, "Failed to cancel call notification")
            }
        }

        private fun showCall(context: Context, state: CallState) {
            val notification = buildCallNotification(context, state) ?: return
            if (isRunning) {
                // The service already owns the foreground slot; refresh content.
                postNotification(context, notification)
                return
            }
            // Android 14+ only allows a microphone FGS to start while the app is
            // in use (while-in-use permission). A call arriving in the background
            // is shown as a full-screen-intent notification instead.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                !ActiveChatTracker.isAppForeground
            ) {
                Timber.i("Call arrived in background on API 34+; using notification fallback")
                postNotification(context, notification)
                return
            }
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, CallForegroundService::class.java)
                )
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException (Android 12+),
                // SecurityException (Android 14 while-in-use), or OEM equivalent.
                Timber.w(e, "Foreground service start not allowed; using notification fallback")
                postNotification(context, notification)
            }
        }

        private fun postNotification(context: Context, notification: Notification) {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) {
                Timber.w("Notifications disabled — call notification not shown")
                return
            }
            try {
                manager.notify(NOTIFICATION_ID, notification)
            } catch (e: SecurityException) {
                Timber.w(e, "Call notification rejected by system")
            }
        }

        private fun buildCallNotification(context: Context, state: CallState): Notification? {
            ensureChannels(context)
            val content = when (state) {
                is CallState.Ringing -> NotificationContent(state.peerName, incoming = true)
                is CallState.Calling -> NotificationContent(state.peerName, incoming = false)
                is CallState.Active -> NotificationContent(state.peerName, incoming = false)
                is CallState.Idle, is CallState.Ended -> return null
            }
            val isRussian = LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN
            val displayName = content.peerName.ifBlank {
                if (isRussian) "Звонок HexShard" else "HexShard call"
            }
            val channelId = if (content.incoming) CHANNEL_CALL_RINGING else CHANNEL_CALL_ONGOING
            val person = Person.Builder()
                .setName(displayName)
                .setImportant(true)
                .build()
            val launchIntent = PendingIntent.getActivity(
                context,
                REQUEST_OPEN,
                Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_MAIN
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_hexshard)
                .setContentIntent(launchIntent)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

            if (content.incoming) {
                val answerIntent = broadcastPendingIntent(context, CallActionReceiver.ACTION_ACCEPT, REQUEST_ANSWER)
                val declineIntent = broadcastPendingIntent(context, CallActionReceiver.ACTION_DECLINE, REQUEST_DECLINE)
                builder.setStyle(NotificationCompat.CallStyle.forIncomingCall(person, declineIntent, answerIntent))
                builder.setPriority(NotificationCompat.PRIORITY_HIGH)
                if (canUseFullScreenIntent(context)) {
                    builder.setFullScreenIntent(launchIntent, true)
                }
            } else {
                val hangUpIntent = broadcastPendingIntent(context, CallActionReceiver.ACTION_HANG_UP, REQUEST_HANG_UP)
                builder.setStyle(NotificationCompat.CallStyle.forOngoingCall(person, hangUpIntent))
                builder.setPriority(NotificationCompat.PRIORITY_LOW)
            }
            return builder.build()
        }

        private fun buildPlaceholderNotification(context: Context): Notification {
            ensureChannels(context)
            return NotificationCompat.Builder(context, CHANNEL_CALL_ONGOING)
                .setSmallIcon(R.drawable.ic_stat_hexshard)
                .setContentTitle(context.getString(R.string.app_name))
                .setOngoing(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }

        private fun broadcastPendingIntent(context: Context, action: String, requestCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, CallActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        private fun canUseFullScreenIntent(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                NotificationManagerCompat.from(context).canUseFullScreenIntent()
            } else {
                true
            }

        private fun ensureChannels(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val isRussian = LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN
            if (nm.getNotificationChannel(CHANNEL_CALL_RINGING) == null) {
                val channel = NotificationChannel(
                    CHANNEL_CALL_RINGING,
                    if (isRussian) "Звонки" else "Calls",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = if (isRussian) "Входящие звонки HexShard" else "Incoming HexShard calls"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    enableVibration(true)
                    val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    if (ringtoneUri != null) {
                        setSound(
                            ringtoneUri,
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                    }
                }
                nm.createNotificationChannel(channel)
            }
            if (nm.getNotificationChannel(CHANNEL_CALL_ONGOING) == null) {
                val channel = NotificationChannel(
                    CHANNEL_CALL_ONGOING,
                    if (isRussian) "Активные звонки" else "Ongoing calls",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = if (isRussian) "Текущий звонок HexShard" else "Ongoing HexShard call"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }
}

private data class NotificationContent(val peerName: String, val incoming: Boolean)

private fun CallState.isLiveCall(): Boolean =
    this is CallState.Calling || this is CallState.Ringing || this is CallState.Active
