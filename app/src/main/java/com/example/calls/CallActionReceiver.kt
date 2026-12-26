package com.example.calls

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import timber.log.Timber

/**
 * Handles Accept / Decline / Hang up buttons of the call notification.
 * Every action is dispatched to [CallManager]; the call state flow then
 * refreshes or stops [CallForegroundService].
 */
class CallActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val appContext = context?.applicationContext ?: return
        when (intent?.action) {
            ACTION_ACCEPT -> {
                CallManager.acceptIncomingCall()
                // A broadcast that cold-starts the process has no live call
                // state — drop the stale notification instead of leaving it.
                when (CallManager.state.value) {
                    is CallState.Idle, is CallState.Ended -> CallForegroundService.dismiss(appContext)
                    is CallState.Calling, is CallState.Ringing, is CallState.Active -> Unit
                }
            }
            ACTION_DECLINE -> {
                CallManager.declineIncomingCall()
                when (CallManager.state.value) {
                    is CallState.Ringing, is CallState.Idle, is CallState.Ended ->
                        CallForegroundService.dismiss(appContext)
                    is CallState.Calling, is CallState.Active -> Unit
                }
            }
            ACTION_HANG_UP -> {
                CallManager.hangUp()
                CallForegroundService.dismiss(appContext)
            }
            else -> Timber.w("Unknown call action: ${intent?.action}")
        }
    }

    companion object {
        const val ACTION_ACCEPT = "com.example.calls.action.ACCEPT"
        const val ACTION_DECLINE = "com.example.calls.action.DECLINE"
        const val ACTION_HANG_UP = "com.example.calls.action.HANG_UP"
    }
}
