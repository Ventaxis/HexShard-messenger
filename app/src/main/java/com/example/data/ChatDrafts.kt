package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide live map of per-chat composer drafts so the chat list can show
 * "Draft: ..." instead of the last message preview. Persistence across process
 * death lives in EncryptedSharedPreferences (`chat_draft_<chatId>`); this
 * object only mirrors the in-memory state for Compose.
 */
object ChatDrafts {
    private val _drafts = MutableStateFlow<Map<Int, String>>(emptyMap())
    val drafts: StateFlow<Map<Int, String>> = _drafts.asStateFlow()

    fun set(chatId: Int, text: String) {
        _drafts.update { current ->
            if (text.isBlank()) current - chatId else current + (chatId to text)
        }
    }

    fun clear(chatId: Int) {
        _drafts.update { it - chatId }
    }
}
