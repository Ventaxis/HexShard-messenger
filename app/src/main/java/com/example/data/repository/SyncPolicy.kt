package com.example.data.repository

import org.json.JSONObject

/** Conversation routing shared by catch-up sync and deletion regression tests. */
internal object SyncPolicy {
    fun isAiConversation(record: JSONObject, accountId: String): Boolean {
        if (accountId.isBlank()) return false
        val conversationId = record.optString("conversation_id")
        val senderId = record.optString("sender_id")
        // AI rows are only trusted in the caller's canonical AI conversation and
        // only when attributed to that caller. Never trust persona_id or recipient_id
        // alone: either field can be chosen in a normal direct-message RPC.
        return conversationId == "ai_$accountId" && senderId == accountId
    }

    fun isSavedMessages(record: JSONObject, accountId: String): Boolean =
        !isAiConversation(record, accountId) && record.optString("sender_id") == accountId &&
            record.optString("recipient_id").let { it == accountId || it == "self" || it.isBlank() }

    fun isBeforeDeletion(sequence: Long, deletedThrough: Long): Boolean =
        deletedThrough >= 0 && sequence <= deletedThrough
}
