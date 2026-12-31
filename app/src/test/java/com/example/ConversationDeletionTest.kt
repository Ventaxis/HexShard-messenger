package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.SecurePrefsManager
import com.example.data.repository.SyncPolicy
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConversationDeletionTest {
    @Test
    fun `AI sent by owner is not classified as Saved Messages`() {
        val record = JSONObject()
            .put("sender_id", "owner")
            .put("recipient_id", "owner")
            .put("conversation_id", "ai_owner")
            .put("persona_id", "hexagon")
        assertTrue(SyncPolicy.isAiConversation(record, "owner"))
        assertFalse(SyncPolicy.isSavedMessages(record, "owner"))
    }

    @Test
    fun `untrusted persona_id cannot route direct message into AI plaintext branch`() {
        val record = JSONObject()
            .put("sender_id", "peer")
            .put("recipient_id", "owner")
            .put("conversation_id", "direct_peer_owner")
            .put("persona_id", "hexagon")
        assertFalse(SyncPolicy.isAiConversation(record, "owner"))
    }

    @Test
    fun `another account AI conversation is not classified as local AI`() {
        val record = JSONObject()
            .put("sender_id", "peer")
            .put("recipient_id", "ai_other")
            .put("conversation_id", "ai_other")
        assertFalse(SyncPolicy.isAiConversation(record, "owner"))
    }

    @Test
    fun `old messages cannot recreate a deleted AI conversation`() {
        assertTrue(SyncPolicy.isBeforeDeletion(4, 4))
        assertFalse(SyncPolicy.isBeforeDeletion(5, 4))
    }

    @Test
    fun `AI chat delete marker is ignored after restart`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val conversationId = "ai_owner"
        assertFalse(SecurePrefsManager.isConversationDeleted(context, "owner", conversationId))
        SecurePrefsManager.setConversationDeleteMarker(context, "owner", conversationId, 0)
        // A legacy marker for a system chat must never hide the AI assistant.
        assertFalse(SecurePrefsManager.isConversationDeleted(context, "owner", conversationId))
        SecurePrefsManager.setConversationDeleteMarker(context, "owner", conversationId, 5)
        SecurePrefsManager.setConversationDeleteMarker(context, "owner", conversationId, 3)
        assertFalse(SecurePrefsManager.isConversationDeleted(context, "owner", conversationId))
        assertTrue(SecurePrefsManager.getConversationDeleteMarker(context, "owner", conversationId) == 0L)
    }

    @Test
    fun `regular chat delete marker still persists and takes max`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val conversationId = "direct_peer_owner"
        SecurePrefsManager.setConversationDeleteMarker(context, "owner", conversationId, 0)
        assertTrue(SecurePrefsManager.isConversationDeleted(context, "owner", conversationId))
        SecurePrefsManager.setConversationDeleteMarker(context, "owner", conversationId, 5)
        SecurePrefsManager.setConversationDeleteMarker(context, "owner", conversationId, 3)
        assertTrue(SecurePrefsManager.getConversationDeleteMarker(context, "owner", conversationId) == 5L)
    }
}
