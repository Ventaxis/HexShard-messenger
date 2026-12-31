package com.example.data.database

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "chats",
    indices = [
        Index("recipientId"),
        Index("conversationId"),
        Index("accountId"),
        Index("conversationType"),
        Index(value = ["accountId", "id"]),
        Index(value = ["accountId", "conversationId"]),
        Index(value = ["accountId", "conversationType"])
    ]
)
data class ChatEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val accountId: String = "", // Account ownership for strict local data isolation
    val name: String,
    val ava: String,
    val status: String, // "online" or "offline"
    val preview: String,
    val time: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isGroup: Boolean = false,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false,
    val isArchived: Boolean = false,
    val unreadCount: Int = 0,
    val recipientId: String = "", // Recipient's UID or phone
    val conversationId: String = "", // Server-side deterministic conversation ID
    val conversationType: String = com.example.data.ConversationType.DIRECT.name
)

fun isAiConversation(recipientId: String?, name: String? = null, conversationId: String? = null, conversationType: String? = null): Boolean {
    val r = recipientId ?: ""
    val c = conversationId ?: ""
    return conversationType == com.example.data.ConversationType.AI_ASSISTANT.name ||
        r == "ai_assistant" || r.startsWith("ai_") || c.startsWith("ai_")
}

fun isSelfConversation(recipientId: String?, conversationId: String? = null, id: Int? = null): Boolean {
    val r = recipientId ?: ""
    val c = conversationId ?: ""
    return r == "self" || r == "me" || c.startsWith("self_")
}

fun ChatEntity.getConversationType(): com.example.data.ConversationType {
    return when {
        conversationType == com.example.data.ConversationType.SAVED_MESSAGES.name || conversationId.startsWith("self_") || recipientId == "self" ->
            com.example.data.ConversationType.SAVED_MESSAGES
        conversationType == com.example.data.ConversationType.AI_ASSISTANT.name || conversationId.startsWith("ai_") || recipientId == "ai_assistant" || recipientId.startsWith("ai_") ->
            com.example.data.ConversationType.AI_ASSISTANT
        conversationType == com.example.data.ConversationType.GROUP.name || isGroup || conversationId.startsWith("group_") ->
            com.example.data.ConversationType.GROUP
        else ->
            com.example.data.ConversationType.DIRECT
    }
}

val ChatEntity.isSavedMessages: Boolean
    get() = getConversationType() == com.example.data.ConversationType.SAVED_MESSAGES

val ChatEntity.isAiAssistant: Boolean
    get() = getConversationType() == com.example.data.ConversationType.AI_ASSISTANT


@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatEntity::class,
            parentColumns = ["id"],
            childColumns = ["chatId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("chatId"),
        Index("idempotencyKey"),
        Index("conversationId"),
        Index("serverMessageId"),
        Index("accountId"),
        Index("personaId"),
        Index(value = ["accountId", "id"]),
        Index(value = ["accountId", "chatId", "timestamp"]),
        Index(value = ["accountId", "conversationId"]),
        Index(value = ["accountId", "serverMessageId"]),
        Index(value = ["accountId", "idempotencyKey"]),
        Index(value = ["accountId", "personaId", "timestamp"]),
        Index(value = ["accountId", "conversationId", "serverSequence"])
    ]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val accountId: String = "", // Account ownership for strict local data isolation
    val chatId: Int,
    val sender: String,
    val text: String,
    val time: String,
    val timestamp: Long,
    val isMe: Boolean,
    val isAttachment: Boolean = false,
    val type: String = "text", // "text", "voice", "attachment", "image", "video"
    val audioUrl: String? = null,
    val duration: Int? = null,
    val status: String = "sent", // "sending", "sent", "delivered", "read", "error", "tampered", "waiting_key"
    val reactions: String = "", // e.g. "❤️:3,😂:1"
    val iv: String = "", // Store IV separately for each encrypted message
    val encryptionVersion: Int = 2,
    val idempotencyKey: String = "", // For reliable deduplication
    val conversationId: String = "", // Stable conversation UUID / deterministic ID
    val serverMessageId: String = "", // Server message UUID
    val signatureValid: Boolean = true, // ECDSA digital signature verification status
    val personaId: String? = null, // "VENTAXIS", "HEXAGON", or null for peer-to-peer chats
    val serverSequence: Long = 0L, // Canonical per-conversation server sequence counter
    val editedAt: Long = 0L, // Epoch millis of the last edit (0 = never edited)
    val replyToId: String = "", // Server id / idempotency key of the replied message (inside E2EE)
    val replyToSender: String = "", // "me" or the original sender id
    val replyToText: String = "", // Preview of the replied message
    val forwardedFrom: String = "", // Display attribution for forwarded messages
    val hiddenForMe: Boolean = false // Local-only "delete for me": kept for sync, hidden from the UI
)

@Entity(
    tableName = "outbox",
    indices = [
        Index("accountId"),
        Index("idempotencyKey", unique = true),
        Index("status"),
        Index("createdAt"),
        Index(value = ["accountId", "status", "createdAt"]),
        Index(value = ["accountId", "idempotencyKey"])
    ]
)
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: String = "",
    val localMessageId: Int = 0,
    val chatId: Int = 0,
    val conversationId: String = "",
    val idempotencyKey: String = "",
    val senderId: String = "",
    val recipientId: String = "",
    val payload: String = "",
    val signature: String = "",
    val type: String = "text",
    val timeStr: String = "",
    val attempts: Int = 0,
    val lastAttemptAt: Long = 0L,
    val status: String = "pending", // "pending", "sending", "failed"
    val lastError: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    // Mirror of the MessageEntity envelope metadata so the WAITING_FOR_PEER_KEY
    // flush re-encrypts the exact same structured payload.
    val replyToId: String = "",
    val replyToSender: String = "",
    val replyToText: String = "",
    val forwardedFrom: String = ""
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM chats WHERE accountId = :accountId ORDER BY isPinned DESC, timestamp DESC")
    fun getAllChatsForAccount(accountId: String): Flow<List<ChatEntity>>

    @Query("SELECT * FROM chats WHERE (conversationType = 'SAVED_MESSAGES' OR conversationId = 'self_' || :accountId OR recipientId = 'self') AND accountId = :accountId LIMIT 1")
    suspend fun getSavedMessagesChat(accountId: String): ChatEntity?

    @Query("SELECT * FROM chats WHERE (conversationType = 'SAVED_MESSAGES' OR conversationId LIKE 'self_%' OR recipientId = 'self' OR name = 'Saved Messages' OR name = 'Избранное') AND accountId = :accountId ORDER BY id ASC")
    suspend fun getAllSavedMessagesChats(accountId: String): List<ChatEntity>

    @Query("SELECT * FROM chats WHERE (conversationType = 'AI_ASSISTANT' OR conversationId = 'ai_' || :accountId OR recipientId = 'ai_assistant' OR recipientId = 'ai_' || :accountId) AND accountId = :accountId LIMIT 1")
    suspend fun getAiAssistantChat(accountId: String): ChatEntity?

    @Query("SELECT * FROM chats WHERE (conversationType = 'AI_ASSISTANT' OR conversationId = 'ai_' || :accountId OR recipientId = 'ai_assistant' OR recipientId = 'ai_' || :accountId) AND accountId = :accountId LIMIT 1")
    suspend fun getVentaxisChat(accountId: String): ChatEntity?

    @Query("SELECT * FROM chats WHERE (conversationType = 'AI_ASSISTANT' OR conversationId = 'ai_' || :accountId OR recipientId = 'ai_assistant' OR recipientId = 'ai_' || :accountId) AND accountId = :accountId LIMIT 1")
    suspend fun getHexagonChat(accountId: String): ChatEntity?

    @Query("SELECT * FROM chats WHERE (conversationType = 'AI_ASSISTANT' OR conversationId LIKE 'ai_%' OR recipientId LIKE 'ai_%' OR recipientId = 'ai_assistant') AND accountId = :accountId ORDER BY id ASC")
    suspend fun getAllAiChats(accountId: String): List<ChatEntity>

    @Query("SELECT * FROM chats WHERE accountId = :accountId ORDER BY isPinned DESC, timestamp DESC")
    suspend fun getAllChatsListForAccount(accountId: String): List<ChatEntity>

    /**
     * Newest unread chat for the signed-in account. Used to title a content-free
     * FCM ping locally (FCM no longer carries the sender name).
     */
    @Query("SELECT * FROM chats WHERE accountId = :accountId AND unreadCount > 0 ORDER BY timestamp DESC, id DESC LIMIT 1")
    suspend fun getLatestUnreadChat(accountId: String): ChatEntity?

    /** Newest unread chat the user has not muted — drives push title + mute suppression. */
    @Query("SELECT * FROM chats WHERE accountId = :accountId AND unreadCount > 0 AND isMuted = 0 ORDER BY timestamp DESC, id DESC LIMIT 1")
    suspend fun getLatestUnmutedUnreadChat(accountId: String): ChatEntity?

    @Query("SELECT COUNT(*) FROM chats WHERE accountId = :accountId AND unreadCount > 0")
    suspend fun countUnreadChats(accountId: String): Int

    @Query("SELECT * FROM chats WHERE id = :id AND accountId = :accountId LIMIT 1")
    suspend fun getChatById(id: Int, accountId: String): ChatEntity?

    @Query("SELECT * FROM chats WHERE conversationId = :conversationId AND accountId = :accountId LIMIT 1")
    suspend fun getChatByConversationId(conversationId: String, accountId: String): ChatEntity?

    @Query("SELECT * FROM chats WHERE recipientId = :recipientId AND accountId = :accountId LIMIT 1")
    suspend fun getChatByRecipientId(recipientId: String, accountId: String): ChatEntity?

    @Query("SELECT * FROM chats WHERE conversationType = :conversationType AND accountId = :accountId LIMIT 1")
    suspend fun getChatByConversationType(conversationType: String, accountId: String): ChatEntity?

    @Upsert
    suspend fun insertChat(chat: ChatEntity): Long

    @Upsert
    suspend fun insertChats(chats: List<ChatEntity>)

    @Update
    suspend fun updateChat(chat: ChatEntity)

    @Upsert
    suspend fun upsertChat(chat: ChatEntity): Long

    @Upsert
    suspend fun upsertChats(chats: List<ChatEntity>)

    @Query("DELETE FROM chats WHERE id = :id AND accountId = :accountId")
    suspend fun deleteChatById(id: Int, accountId: String)

    @Query("DELETE FROM messages WHERE chatId = :chatId AND accountId = :accountId")
    suspend fun deleteMessagesByChat(chatId: Int, accountId: String)

    @Query("UPDATE messages SET chatId = :targetChatId WHERE chatId = :sourceChatId AND accountId = :accountId")
    suspend fun reassignMessagesChatId(sourceChatId: Int, targetChatId: Int, accountId: String)

    /**
     * Re-binds a chat (and its messages) to the server-issued conversation UUID.
     * Unlike @Update on a possibly stale entity, this works by the deterministic
     * local conversation id, so it is safe right after insertChat (id == 0 case).
     */
    @Query("UPDATE chats SET conversationId = :newConversationId WHERE conversationId = :oldConversationId AND accountId = :accountId")
    suspend fun updateChatConversationId(oldConversationId: String, newConversationId: String, accountId: String)

    @Query("UPDATE messages SET conversationId = :newConversationId WHERE conversationId = :oldConversationId AND accountId = :accountId")
    suspend fun updateMessagesConversationId(oldConversationId: String, newConversationId: String, accountId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    @Query("UPDATE chats SET isPinned = NOT isPinned WHERE id = :chatId AND accountId = :accountId")
    suspend fun toggleChatPin(chatId: Int, accountId: String)

    @Query("UPDATE chats SET isMuted = NOT isMuted WHERE id = :chatId AND accountId = :accountId")
    suspend fun toggleChatMute(chatId: Int, accountId: String)

    @Query("UPDATE chats SET isArchived = NOT isArchived WHERE id = :chatId AND accountId = :accountId")
    suspend fun toggleChatArchive(chatId: Int, accountId: String)

    @Query("UPDATE chats SET isMuted = :muted WHERE id = :chatId AND accountId = :accountId")
    suspend fun setChatMuted(chatId: Int, muted: Boolean, accountId: String)

    @Query("UPDATE chats SET isArchived = :archived WHERE id = :chatId AND accountId = :accountId")
    suspend fun setChatArchived(chatId: Int, archived: Boolean, accountId: String)

    @Query("UPDATE chats SET isMuted = :muted, isArchived = :archived WHERE id = :chatId AND accountId = :accountId")
    suspend fun setChatSettings(chatId: Int, muted: Boolean, archived: Boolean, accountId: String)

    @Query("UPDATE chats SET preview = :preview, time = :time, timestamp = :timestamp WHERE id = :chatId AND accountId = :accountId")
    suspend fun updateChatPreview(chatId: Int, preview: String, time: String, timestamp: Long, accountId: String)

    @Query("UPDATE chats SET unreadCount = unreadCount + 1 WHERE id = :chatId AND accountId = :accountId")
    suspend fun incrementUnreadCount(chatId: Int, accountId: String)

    @Query("UPDATE chats SET unreadCount = 0 WHERE id = :chatId AND accountId = :accountId")
    suspend fun clearUnreadCount(chatId: Int, accountId: String)

    /** Explicit "mark as unread": raises an empty badge to 1 without touching messages. */
    @Query("UPDATE chats SET unreadCount = CASE WHEN unreadCount = 0 THEN 1 ELSE unreadCount END WHERE id = :chatId AND accountId = :accountId")
    suspend fun markChatUnread(chatId: Int, accountId: String)

    /**
     * Self-heal for chats created by older builds: attachment/outbox crypto keys
     * off recipientId, so a username stored there breaks media silently.
     */
    @Query("UPDATE chats SET recipientId = :recipientId WHERE id = :chatId AND accountId = :accountId")
    suspend fun updateChatRecipientId(chatId: Int, recipientId: String, accountId: String)

    @Query("UPDATE chats SET status = 'offline' WHERE conversationType = 'DIRECT' AND status = 'online'")
    suspend fun resetStaleOnlineStatuses()

    @Query("UPDATE chats SET status = 'offline' WHERE conversationType = 'DIRECT' AND status = 'online' AND accountId = :accountId")
    suspend fun resetStaleOnlineStatusesForAccount(accountId: String)

    @Query("UPDATE chats SET status = :status WHERE id = :chatId AND accountId = :accountId")
    suspend fun updateChatStatus(chatId: Int, status: String, accountId: String)

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND accountId = :accountId AND hiddenForMe = 0 ORDER BY timestamp ASC")
    fun getMessagesForChatForAccount(chatId: Int, accountId: String): Flow<List<MessageEntity>>

    // Keyset pagination (R3): newest page, older page before an anchor, and the
    // live visible window from the oldest loaded message to the newest.
    @Query("SELECT * FROM messages WHERE chatId = :chatId AND accountId = :accountId AND hiddenForMe = 0 ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun getLatestMessagesForChat(chatId: Int, accountId: String, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND accountId = :accountId AND hiddenForMe = 0 AND (timestamp < :beforeTimestamp OR (timestamp = :beforeTimestamp AND id < :beforeId)) ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun getMessagesBefore(chatId: Int, accountId: String, beforeTimestamp: Long, beforeId: Int, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND accountId = :accountId AND hiddenForMe = 0 AND (timestamp > :anchorTimestamp OR (timestamp = :anchorTimestamp AND id >= :anchorId)) ORDER BY timestamp ASC, id ASC")
    fun getMessagesFromAnchor(chatId: Int, accountId: String, anchorTimestamp: Long, anchorId: Int): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND accountId = :accountId ORDER BY timestamp ASC")
    suspend fun getMessagesForChatForAccountList(chatId: Int, accountId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND accountId = :accountId AND personaId = :personaId ORDER BY timestamp ASC")
    fun getMessagesForAiPersona(chatId: Int, accountId: String, personaId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE personaId IS NOT NULL AND accountId = :accountId ORDER BY timestamp ASC")
    suspend fun getAllAiMessagesForAccount(accountId: String): List<MessageEntity>

    @Upsert
    suspend fun insertMessage(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageIfNotExists(message: MessageEntity): Long

    @Query("UPDATE messages SET status = :status WHERE id = :messageId AND accountId = :accountId")
    suspend fun updateMessageStatus(messageId: Int, status: String, accountId: String)

    /** Like updateMessageStatus, but never downgrades a message the peer already read/delivered. */
    @Query("UPDATE messages SET status = CASE WHEN status IN ('read','delivered') THEN status ELSE :status END WHERE id = :messageId AND accountId = :accountId")
    suspend fun updateMessageStatusMonotonic(messageId: Int, status: String, accountId: String)

    /** Like updateMessageStatus, but never downgrades an already-sent/delivered/read message. */
    @Query("UPDATE messages SET status = CASE WHEN status IN ('sent','delivered','read') THEN status ELSE :status END WHERE id = :messageId AND accountId = :accountId")
    suspend fun updateMessageStatusIfNotSent(messageId: Int, status: String, accountId: String)

    @Query("UPDATE messages SET status = CASE WHEN status IN ('read','delivered') AND :status IN ('sent','sending','pending') THEN status ELSE :status END WHERE serverMessageId = :serverId AND accountId = :accountId")
    suspend fun updateMessageStatusByServerId(serverId: String, status: String, accountId: String)

    @Query("UPDATE messages SET status = :status WHERE idempotencyKey = :idempotencyKey AND accountId = :accountId")
    suspend fun updateMessageStatusByIdempotencyKey(idempotencyKey: String, status: String, accountId: String)

    /** Monotonic variant: a late "sent" confirmation must not overwrite "read"/"delivered". */
    @Query("UPDATE messages SET status = CASE WHEN status IN ('read','delivered') THEN status ELSE :status END WHERE idempotencyKey = :idempotencyKey AND accountId = :accountId")
    suspend fun updateMessageStatusMonotonicByIdempotencyKey(idempotencyKey: String, status: String, accountId: String)

    @Query("UPDATE messages SET reactions = :reactions WHERE id = :messageId AND accountId = :accountId")
    suspend fun updateMessageReactions(messageId: Int, reactions: String, accountId: String)

    /** Local-only "delete for me": the row stays for sync/heal but is filtered from every UI query. */
    @Query("UPDATE messages SET hiddenForMe = 1 WHERE id = :messageId AND accountId = :accountId")
    suspend fun hideMessageForMe(messageId: Int, accountId: String)

    @Query("UPDATE messages SET hiddenForMe = 1 WHERE id IN (:ids) AND accountId = :accountId")
    suspend fun hideMessagesByIds(ids: List<Int>, accountId: String)

    @Query("UPDATE messages SET editedAt = :editedAt WHERE id = :messageId AND accountId = :accountId")
    suspend fun updateMessageEditedAt(messageId: Int, editedAt: Long, accountId: String)

    @Query("UPDATE messages SET replyToId = :replyToId, replyToSender = :replyToSender, replyToText = :replyToText, forwardedFrom = :forwardedFrom WHERE id = :messageId AND accountId = :accountId")
    suspend fun updateMessageEnvelopeMeta(
        messageId: Int,
        replyToId: String,
        replyToSender: String,
        replyToText: String,
        forwardedFrom: String,
        accountId: String
    )

    @Query("UPDATE messages SET status = 'read' WHERE chatId = :chatId AND accountId = :accountId AND isMe = 0 AND status != 'read'")
    suspend fun markAllAsRead(chatId: Int, accountId: String)

    @Query("SELECT * FROM messages WHERE id = :id AND accountId = :accountId LIMIT 1")
    suspend fun getMessageById(id: Int, accountId: String): MessageEntity?

    @Query("UPDATE messages SET text = :text, timestamp = :timestamp WHERE id = :id AND accountId = :accountId")
    suspend fun editMessage(id: Int, text: String, timestamp: Long, accountId: String)

    @Query("DELETE FROM messages WHERE id = :id AND accountId = :accountId")
    suspend fun deleteMessage(id: Int, accountId: String)

    @Transaction
    suspend fun deleteMessageAndOutbox(id: Int, accountId: String, idempotencyKey: String) {
        if (idempotencyKey.isNotBlank()) deleteOutboxByIdempotencyKey(idempotencyKey, accountId)
        deleteOutboxByLocalMessageId(id, accountId)
        deleteMessage(id, accountId)
    }

    @Query("SELECT * FROM messages WHERE idempotencyKey = :key AND accountId = :accountId LIMIT 1")
    suspend fun getMessageByIdempotencyKey(key: String, accountId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE serverMessageId = :serverId AND accountId = :accountId LIMIT 1")
    suspend fun getMessageByServerId(serverId: String, accountId: String): MessageEntity?

    @Query("DELETE FROM messages WHERE serverMessageId = :serverId AND accountId = :accountId")
    suspend fun deleteMessageByServerId(serverId: String, accountId: String)

    @Query("DELETE FROM messages WHERE idempotencyKey = :key AND accountId = :accountId")
    suspend fun deleteMessageByIdempotencyKey(key: String, accountId: String)

    @Query("UPDATE messages SET text = :text, timestamp = :timestamp WHERE id = :id AND accountId = :accountId")
    suspend fun updateMessageText(id: Int, text: String, timestamp: Long, accountId: String)

    @Query("UPDATE messages SET signatureValid = :valid WHERE id = :id AND accountId = :accountId")
    suspend fun updateMessageSignatureValid(id: Int, valid: Boolean, accountId: String)

    @Query("UPDATE messages SET status = CASE WHEN isMe = 1 THEN :meStatus ELSE :otherStatus END WHERE chatId = :chatId AND accountId = :accountId AND status = 'key_rotated'")
    suspend fun acceptRotatedStatuses(chatId: Int, meStatus: String, otherStatus: String, accountId: String)

    @Query("SELECT * FROM messages WHERE accountId = :accountId AND text LIKE '%' || :query || '%' AND text != '' AND hiddenForMe = 0 ORDER BY timestamp DESC LIMIT 30")
    suspend fun searchMessages(query: String, accountId: String): List<MessageEntity>

    @Query("SELECT * FROM chats WHERE accountId = :accountId AND (name LIKE '%' || :query || '%' OR preview LIKE '%' || :query || '%') ORDER BY isPinned DESC, timestamp DESC LIMIT 20")
    suspend fun searchChats(query: String, accountId: String): List<ChatEntity>

    @Query("DELETE FROM chats WHERE accountId = :accountId")
    suspend fun clearAllChatsForAccount(accountId: String)

    @Query("DELETE FROM messages WHERE accountId = :accountId")
    suspend fun clearAllMessagesForAccount(accountId: String)

    // Durable Outbox Operations
    @Upsert
    suspend fun insertOutbox(outbox: OutboxEntity): Long

    @Transaction
    suspend fun insertMessageAndOutbox(message: MessageEntity, outbox: OutboxEntity): Pair<Long, Long> {
        val msgId = insertMessage(message)
        val outboxToInsert = if (outbox.localMessageId == 0) outbox.copy(localMessageId = msgId.toInt()) else outbox
        val outboxId = insertOutbox(outboxToInsert)
        return Pair(msgId, outboxId)
    }

    @Query("SELECT * FROM outbox WHERE accountId = :accountId AND status != 'failed' ORDER BY createdAt ASC")
    suspend fun getPendingOutboxEntries(accountId: String): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE accountId = :accountId AND status IN ('pending', 'sending') ORDER BY createdAt ASC")
    suspend fun getReadyPendingOutboxEntries(accountId: String): List<OutboxEntity>

    @Query("DELETE FROM outbox WHERE idempotencyKey = :idempotencyKey AND accountId = :accountId")
    suspend fun deleteOutboxByIdempotencyKey(idempotencyKey: String, accountId: String)

    @Query("DELETE FROM outbox WHERE localMessageId = :localMessageId AND accountId = :accountId")
    suspend fun deleteOutboxByLocalMessageId(localMessageId: Int, accountId: String)

    @Query("DELETE FROM outbox WHERE accountId = :accountId")
    suspend fun clearAllOutboxForAccount(accountId: String)

    @Query("UPDATE messages SET serverMessageId = :serverId, status = :status WHERE idempotencyKey = :idempotencyKey AND accountId = :accountId")
    suspend fun updateMessageServerIdByIdempotencyKey(idempotencyKey: String, serverId: String, status: String, accountId: String)

    @Query("UPDATE outbox SET status = :status, attempts = attempts + 1, lastAttemptAt = :timestamp, lastError = :error WHERE id = :id AND accountId = :accountId")
    suspend fun updateOutboxAttempt(id: Long, status: String, timestamp: Long, error: String, accountId: String)

    /** Marks an attempt as in-flight without counting it; updateOutboxAttempt counts the outcome once. */
    @Query("UPDATE outbox SET status = :status, lastAttemptAt = :timestamp, lastError = :error WHERE id = :id AND accountId = :accountId")
    suspend fun markOutboxAttemptStarted(id: Long, status: String, timestamp: Long, error: String, accountId: String)

    @Query("UPDATE outbox SET status = 'pending', attempts = 0 WHERE id = :id AND accountId = :accountId")
    suspend fun retryOutboxEntry(id: Long, accountId: String)

    @Query("UPDATE outbox SET status = 'pending' WHERE status = 'sending' AND accountId = :accountId")
    suspend fun recoverStaleSendingOutbox(accountId: String): Int

    @Query("UPDATE chats SET accountId = :targetAccountId WHERE accountId = ''")
    suspend fun backfillLegacyChatsAccountId(targetAccountId: String): Int

    @Query("UPDATE messages SET accountId = :targetAccountId WHERE accountId = ''")
    suspend fun backfillLegacyMessagesAccountId(targetAccountId: String): Int

    @Query("SELECT MAX(serverSequence) FROM messages WHERE conversationId = :conversationId AND accountId = :accountId")
    suspend fun getMaxSequenceForConversation(conversationId: String, accountId: String): Long?

    @Query("UPDATE messages SET serverMessageId = :serverId, serverSequence = :sequence, status = :status WHERE idempotencyKey = :idempotencyKey AND accountId = :accountId")
    suspend fun updateMessageServerInfoByIdempotencyKey(idempotencyKey: String, serverId: String, sequence: Long, status: String, accountId: String)

    /** Server metadata without downgrading a message already marked read/delivered. */
    @Query("UPDATE messages SET serverMessageId = :serverId, serverSequence = :sequence, status = CASE WHEN status IN ('read','delivered') THEN status ELSE :status END WHERE idempotencyKey = :idempotencyKey AND accountId = :accountId")
    suspend fun updateMessageServerInfoMonotonicByIdempotencyKey(idempotencyKey: String, serverId: String, sequence: Long, status: String, accountId: String)

    @Query("SELECT * FROM outbox WHERE accountId = :accountId AND status = 'WAITING_FOR_PEER_KEY'")
    suspend fun getWaitingKeyOutboxEntries(accountId: String): List<OutboxEntity>

    @Query("UPDATE outbox SET status = 'pending', payload = :payload, signature = :signature WHERE id = :id AND accountId = :accountId")
    suspend fun updateOutboxPayload(id: Long, payload: String, signature: String, accountId: String)

    @Query("UPDATE outbox SET status = :status WHERE id = :id AND accountId = :accountId")
    suspend fun updateOutboxStatus(id: Long, status: String, accountId: String)

    @Query("SELECT * FROM outbox WHERE idempotencyKey = :idempotencyKey AND accountId = :accountId LIMIT 1")
    suspend fun getOutboxByIdempotencyKey(idempotencyKey: String, accountId: String): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE accountId = :accountId ORDER BY createdAt ASC")
    suspend fun getAllOutboxEntries(accountId: String): List<OutboxEntity>

    @Query("UPDATE outbox SET accountId = :targetAccountId WHERE accountId = ''")
    suspend fun backfillLegacyOutboxAccountId(targetAccountId: String): Int
}

@Database(entities = [ChatEntity::class, MessageEntity::class, OutboxEntity::class], version = 18, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE messages ADD COLUMN iv TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN encryptionVersion INTEGER NOT NULL DEFAULT 1")
            }
        }
        
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE chats ADD COLUMN recipientId TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE messages ADD COLUMN idempotencyKey TEXT NOT NULL DEFAULT ''")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_idempotencyKey ON messages(idempotencyKey)")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Table schema alignments
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE chats ADD COLUMN conversationId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN conversationId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN serverMessageId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN signatureValid INTEGER NOT NULL DEFAULT 1")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_conversationId ON messages(conversationId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_serverMessageId ON messages(serverMessageId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_chats_recipientId ON chats(recipientId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_chats_conversationId ON chats(conversationId)")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE chats ADD COLUMN accountId TEXT NOT NULL DEFAULT ''")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_chats_accountId ON chats(accountId)")
                database.execSQL("ALTER TABLE messages ADD COLUMN accountId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN personaId TEXT DEFAULT NULL")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_accountId ON messages(accountId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_personaId ON messages(personaId)")
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS outbox (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        accountId TEXT NOT NULL DEFAULT '',
                        localMessageId INTEGER NOT NULL DEFAULT 0,
                        chatId INTEGER NOT NULL DEFAULT 0,
                        conversationId TEXT NOT NULL DEFAULT '',
                        idempotencyKey TEXT NOT NULL DEFAULT '',
                        senderId TEXT NOT NULL DEFAULT '',
                        recipientId TEXT NOT NULL DEFAULT '',
                        payload TEXT NOT NULL DEFAULT '',
                        signature TEXT NOT NULL DEFAULT '',
                        type TEXT NOT NULL DEFAULT 'text',
                        timeStr TEXT NOT NULL DEFAULT '',
                        attempts INTEGER NOT NULL DEFAULT 0,
                        lastAttemptAt INTEGER NOT NULL DEFAULT 0,
                        status TEXT NOT NULL DEFAULT 'pending',
                        lastError TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_accountId ON outbox(accountId)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_outbox_idempotencyKey ON outbox(idempotencyKey)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_status ON outbox(status)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_createdAt ON outbox(createdAt)")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE chats ADD COLUMN conversationType TEXT NOT NULL DEFAULT 'DIRECT'")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_chats_conversationType ON chats(conversationType)")
                database.execSQL("UPDATE chats SET conversationType = 'SAVED_MESSAGES' WHERE recipientId = 'self' OR conversationId LIKE 'self_%' OR id = 1")
                database.execSQL("UPDATE chats SET conversationType = 'AI_ASSISTANT' WHERE recipientId LIKE 'ai_%' OR conversationId LIKE 'ai_%' OR id = 2")
                database.execSQL("UPDATE chats SET conversationType = 'GROUP' WHERE isGroup = 1")
                database.execSQL("UPDATE messages SET personaId = 'VENTAXIS' WHERE personaId IS NULL AND (conversationId LIKE '%ventaxis%' OR sender LIKE '%ventaxis%')")
                database.execSQL("UPDATE messages SET personaId = 'HEXAGON' WHERE personaId IS NULL AND (conversationId LIKE '%hexagon%' OR sender LIKE '%hexagon%')")
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("UPDATE chats SET conversationId = 'self_' || accountId WHERE conversationType = 'SAVED_MESSAGES' AND (conversationId = '' OR conversationId = 'self' OR conversationId = 'saved_messages') AND accountId != ''")
                database.execSQL("UPDATE chats SET conversationId = 'ai_' || accountId WHERE conversationType = 'AI_ASSISTANT' AND (conversationId = '' OR conversationId = 'ai_hexshard' OR conversationId = 'ai_assistant') AND accountId != ''")
                database.execSQL("UPDATE messages SET conversationId = (SELECT conversationId FROM chats WHERE chats.id = messages.chatId) WHERE (conversationId = '' OR conversationId = 'self' OR conversationId = 'ai_hexshard') AND EXISTS (SELECT 1 FROM chats WHERE chats.id = messages.chatId)")
            }
        }

        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE INDEX IF NOT EXISTS index_chats_accountId_id ON chats(accountId, id)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_chats_accountId_conversationId ON chats(accountId, conversationId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_chats_accountId_conversationType ON chats(accountId, conversationType)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_accountId_id ON messages(accountId, id)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_accountId_chatId_timestamp ON messages(accountId, chatId, timestamp)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_accountId_conversationId ON messages(accountId, conversationId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_accountId_serverMessageId ON messages(accountId, serverMessageId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_accountId_idempotencyKey ON messages(accountId, idempotencyKey)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_accountId_personaId_timestamp ON messages(accountId, personaId, timestamp)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_accountId_status_createdAt ON outbox(accountId, status, createdAt)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_accountId_idempotencyKey ON outbox(accountId, idempotencyKey)")
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE messages ADD COLUMN serverSequence INTEGER NOT NULL DEFAULT 0")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_messages_accountId_conversationId_serverSequence ON messages(accountId, conversationId, serverSequence)")
            }
        }

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Real deduplication: insertMessageIfNotExists relied on IGNORE + a unique
                // index that never existed. Purge duplicates first so the partial unique
                // index can be created on legacy data.
                database.execSQL(
                    "DELETE FROM messages WHERE idempotencyKey != '' AND rowid NOT IN " +
                    "(SELECT MIN(rowid) FROM messages WHERE idempotencyKey != '' GROUP BY accountId, idempotencyKey)"
                )
                // Partial index: empty idempotencyKey stays unconstrained (legacy rows).
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_messages_accountId_idempotencyKey_unique " +
                    "ON messages(accountId, idempotencyKey) WHERE idempotencyKey != ''"
                )
            }
        }

        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE chats ADD COLUMN isMuted INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE chats ADD COLUMN isArchived INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE messages ADD COLUMN editedAt INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE messages ADD COLUMN replyToId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN replyToSender TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN replyToText TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN forwardedFrom TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE messages ADD COLUMN hiddenForMe INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE outbox ADD COLUMN replyToId TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE outbox ADD COLUMN replyToSender TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE outbox ADD COLUMN replyToText TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE outbox ADD COLUMN forwardedFrom TEXT NOT NULL DEFAULT ''")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val factory = SQLCipherUtils.createSupportFactory(context)
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "hexshard_messenger_database"
                )
                .openHelperFactory(factory)
                .addMigrations(
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                    MIGRATION_14_15,
                    MIGRATION_15_16,
                    MIGRATION_16_17,
                    MIGRATION_17_18
                )
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
