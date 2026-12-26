package com.example.data

/**
 * Tracks which chat is currently on screen and whether the UI is in the
 * foreground, so [com.example.data.repository.SyncManager] can decide whether
 * an incoming message should increment the chat's unread badge.
 *
 * Deliberately a tiny process-wide object: SyncManager is constructed per
 * repository instance while the foreground chat lives in ChatViewModel, and a
 * BroadcastFlow/Lifecycle dependency here would be overkill for two volatile
 * fields written on the main thread and read on IO threads.
 */
object ActiveChatTracker {
    /** Messages older than this are history being re-synced, not new unread. */
    const val UNREAD_WINDOW_MS: Long = 48L * 60 * 60 * 1000

    @Volatile
    var activeChatId: Int? = null
        private set

    @Volatile
    var isAppForeground: Boolean = false
        private set

    fun setActiveChat(chatId: Int?) {
        activeChatId = chatId
    }

    fun setForeground(foreground: Boolean) {
        isAppForeground = foreground
    }

    /** True only when the user is looking at this exact chat right now. */
    fun isChatActive(chatId: Int): Boolean = isAppForeground && activeChatId == chatId

    /** New unread only for messages received recently, never for old history. */
    fun isWithinUnreadWindow(createdAtMillis: Long?, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (createdAtMillis == null) return false
        return (nowMillis - createdAtMillis) <= UNREAD_WINDOW_MS
    }
}
