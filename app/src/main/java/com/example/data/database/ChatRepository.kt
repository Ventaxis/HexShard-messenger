package com.example.data.database

import android.content.Context
import android.net.Uri
import com.example.crypto.E2ECryptoManager
import com.example.data.SecurePrefsManager
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.CryptoRepository
import com.example.data.repository.MessageRepository
import com.example.data.repository.SyncManager
import com.example.data.repository.UserRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.security.PublicKey

open class ChatRepository(
    private val chatDao: ChatDao,
    val context: Context? = null
) {
    val userRepository = UserRepository(context)
    val cryptoRepository = CryptoRepository(userRepository)
    val attachmentRepository = AttachmentRepository(context, userRepository)
    val conversationRepository = ConversationRepository(chatDao, context)
    val messageRepository = MessageRepository(chatDao, cryptoRepository, conversationRepository, context)
    val syncManager = SyncManager(chatDao, cryptoRepository, conversationRepository, messageRepository, context)

    val allChats: Flow<List<ChatEntity>> = conversationRepository.allChats

    init {
        try {
            val uid = getCurrentUserId()
            if (uid.isNotBlank() && context != null) {
                com.example.crypto.CryptoBackupManager.loadCachedKeysIfAvailable(context, uid)
            }
            E2ECryptoManager.generateKeyPairIfNeeded(uid)
            syncManager.startRealtimeSync()
        } catch (e: Throwable) {
            Timber.e(e, "ChatRepository initialization: crypto or sync error")
        }
    }

    fun getCurrentUserId(): String {
        return context?.let { SecurePrefsManager.getUserId(it) } ?: ""
    }

    fun computeConversationId(myUid: String, recipientId: String): String =
        conversationRepository.computeConversationId(myUid, recipientId)

    fun registerVerifiedPeerKey(userId: String, publicKeyBase64: String): Boolean =
        userRepository.registerVerifiedPeerKey(userId, publicKeyBase64)

    fun startRealtimeSync() {
        syncManager.startRealtimeSync()
    }

    fun stopRealtimeSync() {
        syncManager.stopRealtimeSync()
    }

    fun getMessagesForChat(chatId: Int): Flow<List<MessageEntity>> =
        messageRepository.getMessagesForChat(chatId)

    suspend fun getLatestMessagesForChat(chatId: Int, limit: Int): List<MessageEntity> =
        messageRepository.getLatestMessagesForChat(chatId, limit)

    suspend fun getMessagesBefore(chatId: Int, beforeTimestamp: Long, beforeId: Int, limit: Int): List<MessageEntity> =
        messageRepository.getMessagesBefore(chatId, beforeTimestamp, beforeId, limit)

    fun getMessagesFromAnchor(chatId: Int, anchorTimestamp: Long, anchorId: Int): Flow<List<MessageEntity>> =
        messageRepository.getMessagesFromAnchor(chatId, anchorTimestamp, anchorId)

    open suspend fun getChatById(chatId: Int): ChatEntity? =
        conversationRepository.getChatById(chatId)

    open suspend fun getChatByConversationId(conversationId: String): ChatEntity? =
        conversationRepository.getChatByConversationId(conversationId)

    open suspend fun getChatByRecipientId(recipientId: String): ChatEntity? =
        conversationRepository.getChatByRecipientId(recipientId)

    open suspend fun getOrCreateDirectConversation(peerId: String, title: String = ""): Result<ChatEntity> =
        conversationRepository.getOrCreateDirectConversation(peerId, title)

    open suspend fun getOrCreateSavedMessagesConversation(): Result<ChatEntity> =
        conversationRepository.getOrCreateSavedMessagesConversation()

    open suspend fun getOrCreateAiConversation(): Result<ChatEntity> =
        conversationRepository.getOrCreateAiConversation()

    open suspend fun insertChat(chat: ChatEntity): Long =
        conversationRepository.insertChat(chat)

    open suspend fun insertChats(chats: List<ChatEntity>) =
        conversationRepository.insertChats(chats)

    open suspend fun toggleChatPin(chatId: Int) =
        conversationRepository.toggleChatPin(chatId)

    open suspend fun toggleChatMute(chatId: Int): Boolean =
        conversationRepository.toggleChatMute(chatId)

    open suspend fun toggleChatArchive(chatId: Int): Boolean =
        conversationRepository.toggleChatArchive(chatId)

    open suspend fun setChatStatus(chatId: Int, status: String) =
        conversationRepository.setChatStatus(chatId, status)

    open suspend fun markAllOnlineOffline() =
        conversationRepository.markAllOnlineOffline()

    open suspend fun markChatUnread(chatId: Int) =
        conversationRepository.markChatUnread(chatId)

    /**
     * Full local history of one chat for the user-initiated text export.
     * Unfiltered by hiddenForMe — the caller filters deleted-for-me rows.
     */
    open suspend fun getAllMessagesForChat(chatId: Int): List<MessageEntity> = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId()
        if (uid.isBlank()) emptyList() else chatDao.getMessagesForChatForAccountList(chatId, uid)
    }

    open suspend fun toggleMessageReaction(messageId: Int, reaction: String): Boolean =
        messageRepository.toggleMessageReaction(messageId, reaction)

    open suspend fun deleteChat(chatId: Int) =
        conversationRepository.deleteChat(chatId)

    open suspend fun updateChatPreview(chatId: Int, preview: String, time: String, timestamp: Long) =
        conversationRepository.updateChatPreview(chatId, preview, time, timestamp)

    open suspend fun getMessageById(messageId: Int): MessageEntity? =
        messageRepository.getMessageById(messageId)

    open suspend fun getMessageByServerId(serverId: String): MessageEntity? =
        messageRepository.getMessageByServerId(serverId)

    open suspend fun getMessageByIdempotencyKey(key: String): MessageEntity? =
        messageRepository.getMessageByIdempotencyKey(key)

    open suspend fun insertMessage(message: MessageEntity): Long =
        messageRepository.insertMessage(message)

    open suspend fun insertMessageIfNotExists(message: MessageEntity): Long =
        messageRepository.insertMessageIfNotExists(message)

    open suspend fun updateMessageStatus(messageId: Int, status: String) =
        messageRepository.updateMessageStatus(messageId, status)

    open suspend fun updateMessageStatusByServerId(serverId: String, status: String) =
        messageRepository.updateMessageStatusByServerId(serverId, status)

    open suspend fun markAllAsRead(chatId: Int) =
        messageRepository.markAllAsRead(chatId)

    /** Clears the unread badge when a chat is opened (cheap, local only). */
    suspend fun clearUnreadCount(chatId: Int) {
        val accountId = getCurrentUserId()
        if (accountId.isNotBlank()) chatDao.clearUnreadCount(chatId, accountId)
    }

    /**
     * Name of the newest unread chat for the current account, read from the
     * encrypted local database only. Content-free FCM pings (kind only) use it
     * to title the notification without sending any name through Firebase.
     */
    open suspend fun getLatestUnreadChatName(): String? = withContext(Dispatchers.IO) {
        val accountId = getCurrentUserId()
        if (accountId.isBlank()) return@withContext null
        chatDao.getLatestUnreadChat(accountId)?.name?.takeIf { it.isNotBlank() }
    }

    /**
     * Newest unread chat whose notifications are enabled (isMuted = 0). Used by
     * the FCM handler: a muted-only unread state suppresses the message alert.
     */
    open suspend fun getLatestUnmutedUnreadChatForPush(): ChatEntity? = withContext(Dispatchers.IO) {
        val accountId = getCurrentUserId()
        if (accountId.isBlank()) return@withContext null
        chatDao.getLatestUnmutedUnreadChat(accountId)
    }

    /** True when the account has at least one unread chat (muted or not). */
    open suspend fun hasAnyUnreadChat(): Boolean = withContext(Dispatchers.IO) {
        val accountId = getCurrentUserId()
        if (accountId.isBlank()) return@withContext false
        chatDao.countUnreadChats(accountId) > 0
    }

    open suspend fun editMessage(messageId: Int, newText: String) =
        messageRepository.editMessage(messageId, newText)

    open suspend fun deleteMessage(messageId: Int) =
        messageRepository.deleteMessage(messageId)

    open suspend fun hideMessageForMe(messageId: Int): Boolean =
        messageRepository.hideMessageForMe(messageId)

    /**
     * Hides every undecryptable row of a chat on this device (kept for sync,
     * filtered from the UI). Returns the number of rows hidden.
     */
    open suspend fun hideUndecryptableMessages(chatId: Int): Int = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId()
        if (uid.isBlank()) 0
        else chatDao.getMessagesForChatForAccountList(chatId, uid)
            .filter { com.example.util.UndecryptableMessages.isUndecryptable(it.text, it.status) }
            .map { it.id }
            .takeIf { it.isNotEmpty() }
            ?.also { ids -> chatDao.hideMessagesByIds(ids, uid) }
            ?.size ?: 0
    }

    /** Deletes undecryptable rows locally (no server RPC — they cannot be decrypted anyway). */
    open suspend fun deleteUndecryptableMessages(chatId: Int): Int = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId()
        if (uid.isBlank()) 0
        else chatDao.getMessagesForChatForAccountList(chatId, uid)
            .filter { com.example.util.UndecryptableMessages.isUndecryptable(it.text, it.status) }
            .map { it.id }
            .takeIf { it.isNotEmpty() }
            ?.also { ids -> ids.forEach { id -> chatDao.deleteMessage(id, uid) } }
            ?.size ?: 0
    }

    /** Local-only removal of a single decryption-failure row (and its outbox entry if any). */
    open suspend fun deleteLocalMessage(messageId: Int): Boolean = withContext(Dispatchers.IO) {
        val uid = getCurrentUserId()
        if (uid.isBlank()) return@withContext false
        val msg = chatDao.getMessageById(messageId, uid) ?: return@withContext false
        chatDao.deleteMessageAndOutbox(messageId, uid, msg.idempotencyKey)
        true
    }

    open suspend fun sendMessage(
        chatId: Int,
        sender: String,
        text: String,
        isMe: Boolean,
        isAttachment: Boolean = false,
        timeStr: String,
        status: String = "sending",
        type: String = "text",
        audioUrl: String? = null,
        duration: Int? = null,
        recipientId: String,
        idempotencyKey: String = "",
        personaId: String? = null,
        reply: com.example.util.MediaMessagePayload.ReplyRef? = null,
        forwardedFrom: String = ""
    ): Long = messageRepository.sendMessage(
        chatId = chatId,
        sender = sender,
        text = text,
        isMe = isMe,
        isAttachment = isAttachment,
        timeStr = timeStr,
        status = status,
        type = type,
        audioUrl = audioUrl,
        duration = duration,
        recipientId = recipientId,
        idempotencyKey = idempotencyKey,
        personaId = personaId,
        reply = reply,
        forwardedFrom = forwardedFrom
    )

    suspend fun uploadVoiceMessage(file: File, chatId: Int, idempotencyKey: String = "", recipientId: String): String? {
        val conversationId = getChatById(chatId)?.conversationId?.takeIf { it.isNotBlank() }
            ?: computeConversationId(getCurrentUserId(), recipientId)
        return attachmentRepository.uploadVoiceFile(file, conversationId, idempotencyKey, recipientId)
    }

    suspend fun uploadVoiceMessageBytes(data: ByteArray, chatId: Int, idempotencyKey: String = "", recipientId: String): String? {
        val conversationId = getChatById(chatId)?.conversationId?.takeIf { it.isNotBlank() }
            ?: computeConversationId(getCurrentUserId(), recipientId)
        val ctx = context ?: return null
        val temp = File.createTempFile("fwd_voice_", ".ogg", ctx.cacheDir)
        try {
            temp.writeBytes(data)
            return attachmentRepository.uploadVoiceFile(temp, conversationId, idempotencyKey, recipientId)
        } finally {
            temp.delete()
        }
    }

    suspend fun uploadMediaMessage(
        context: Context,
        uri: Uri,
        chatId: Int,
        type: String,
        idempotencyKey: String,
        recipientId: String
    ): String? {
        val conversationId = getChatById(chatId)?.conversationId?.takeIf { it.isNotBlank() }
            ?: computeConversationId(getCurrentUserId(), recipientId)
        return attachmentRepository.uploadAttachment(
            inputUri = uri,
            conversationId = conversationId,
            fileType = type,
            idempotencyKey = idempotencyKey,
            recipientId = recipientId
        )
    }

    suspend fun downloadMediaMessage(url: String, partnerId: String, idempotencyKey: String = ""): ByteArray? =
        attachmentRepository.downloadAttachmentBytes(url, partnerId, idempotencyKey)

    suspend fun uploadAttachmentData(
        data: ByteArray,
        chatId: Int,
        type: String,
        idempotencyKey: String,
        recipientId: String
    ): String? {
        val conversationId = getChatById(chatId)?.conversationId?.takeIf { it.isNotBlank() }
            ?: computeConversationId(getCurrentUserId(), recipientId)
        return attachmentRepository.uploadAttachmentData(data, conversationId, type, idempotencyKey, recipientId)
    }

    suspend fun downloadVoiceMessage(url: String, partnerId: String, idempotencyKey: String = ""): ByteArray? {
        if (url.startsWith("file://")) {
            // Peer-supplied audioUrl comes from the encrypted payload: never read an
            // arbitrary sandbox path. Only this app's own cache voice recordings.
            val ctx = context ?: return null
            return try {
                val candidate = File(java.net.URI(url)).canonicalFile
                val cacheRoot = ctx.cacheDir.canonicalFile
                val allowedName = candidate.name.startsWith("voice_msg_") || candidate.name.startsWith("fwd_voice_")
                if (candidate.parentFile == cacheRoot && allowedName) candidate.readBytes() else null
            } catch (e: Exception) {
                null
            }
        }
        return attachmentRepository.downloadAttachmentBytes(url, partnerId, idempotencyKey)
    }

    suspend fun retryMessage(msgId: Int, chatId: Int, text: String) {
        messageRepository.retryMessage(msgId, chatId, text)
    }

    fun refreshAccount() {
        val uid = getCurrentUserId()
        if (uid.isNotBlank() && context != null) {
            com.example.crypto.CryptoBackupManager.loadCachedKeysIfAvailable(context, uid)
        }
        conversationRepository.refreshAccount()
        if (uid.isNotBlank()) {
            // CODE-104: do not tear down and rebuild the realtime connection when
            // the same account is already syncing (onAccountChanged is called from
            // several startup effects). startRealtimeSync() self-guards on re-entry
            // and only triggers a catch-up pass.
            if (!syncManager.isRealtimeStarted()) {
                syncManager.startRealtimeSync()
            } else {
                // Re-entry on resume / push wakeup must still catch up: the socket
                // may have silently died in Doze while the process stayed alive.
                syncManager.triggerCatchUpSync()
                syncManager.triggerOutboxFlush()
            }
        } else {
            syncManager.stopRealtimeSync()
        }
    }

    suspend fun insertOutbox(entry: OutboxEntity): Long = chatDao.insertOutbox(entry)

    suspend fun sendAiTranscript(
        conversationId: String,
        userClientId: String,
        userText: String,
        replyClientId: String,
        replyText: String,
        personaId: String,
        timeStr: String
    ): Boolean = messageRepository.sendAiTranscript(
        conversationId = conversationId,
        userClientId = userClientId,
        userText = userText,
        replyClientId = replyClientId,
        replyText = replyText,
        personaId = personaId,
        timeStr = timeStr
    )

    open suspend fun populateInitialDataIfNeeded() =
        conversationRepository.populateInitialDataIfNeeded()

    open suspend fun populateInitialDataIfNeeded(accountId: String) =
        conversationRepository.populateInitialDataIfNeeded(accountId)

    /**
     * Local-only record of an unanswered call. Not synced to the server: the
     * entry lives in the chat that dialed the peer.
     */
    suspend fun insertLocalCallEntry(peerUid: String, incoming: Boolean, isRussian: Boolean) =
        withContext(Dispatchers.IO) {
            val accountId = getCurrentUserId()
            if (accountId.isBlank() || peerUid.isBlank()) return@withContext
            val chat = chatDao.getChatByRecipientId(peerUid, accountId) ?: return@withContext
            val now = System.currentTimeMillis()
            // No emoji: the SansSerif typography renders emoji as tofu boxes on
            // some devices, and this text is both bubble and chat-list preview.
            val text = when {
                incoming -> if (isRussian) "Пропущенный звонок" else "Missed call"
                else -> if (isRussian) "Не дозвонился" else "No answer"
            }
            val timeStr = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(now))
            chatDao.insertMessage(MessageEntity(
                accountId = accountId,
                chatId = chat.id,
                sender = peerUid,
                text = text,
                time = timeStr,
                timestamp = now,
                isMe = !incoming,
                type = "call",
                status = "read",
                conversationId = chat.conversationId,
                signatureValid = true
            ))
        }

    fun getSelectedAiPersona(): String? =
        context?.let { SecurePrefsManager.getSelectedAiPersona(it, getCurrentUserId()) }

    fun setSelectedAiPersona(personaId: String) {
        context?.let { SecurePrefsManager.setSelectedAiPersona(it, getCurrentUserId(), personaId) }
    }

    /** Re-pin the peer key after the user accepted a rotation (review SEC-002). */
    suspend fun acceptRotatedKeys(peerId: String) = withContext(Dispatchers.IO) {
        userRepository.acceptRotatedKeys(peerId)
    }

    /**
     * Clear KEY_ROTATED flags after the user confirmed the peer's new key: those
     * rows were already decrypted with the served key, so they become normal
     * sent/delivered messages and the confirmation banner disappears.
     */
    suspend fun acceptRotatedStatusesForChat(chatId: Int) = withContext(Dispatchers.IO) {
        chatDao.acceptRotatedStatuses(chatId, "sent", "delivered", getCurrentUserId())
    }

    suspend fun resolveUser(identifier: String): Pair<String, String>? =
        userRepository.resolveUser(identifier)

    suspend fun searchUsers(query: String): List<UserRepository.UserSearchResult> =
        userRepository.searchUsers(query)

    suspend fun fetchPeerProfile(peerIdOrUsername: String): UserRepository.PeerProfileInfo? =
        userRepository.fetchPeerProfile(peerIdOrUsername)

    suspend fun searchChats(query: String): List<ChatEntity> =
        chatDao.searchChats(query, getCurrentUserId())

    suspend fun searchMessages(query: String): List<MessageEntity> =
        chatDao.searchMessages(query, getCurrentUserId())

    suspend fun createProfileShareToken(expiresInDays: Int = 7): String? =
        userRepository.createProfileShareToken(expiresInDays)

    suspend fun resolveProfileShareToken(token: String): com.example.util.ResolvedProfile? =
        userRepository.resolveProfileShareToken(token)

    suspend fun revokeProfileShareTokens(): Boolean =
        userRepository.revokeProfileShareTokens()

    suspend fun logout(context: Context) {
        stopRealtimeSync()
        // The signaling socket must not keep announcing the old uid as online.
        com.example.calls.CallSignalingManager.stop()
        // Detach this device's push token from the account while the session is
        // still valid, then revoke server-side; local sign-out is unconditional
        // even if offline.
        com.example.push.PushManager.clearTokenOnLogout(context)
        com.example.network.supabase.SupabaseAuthService.revokeCurrentSession(context)
        userRepository.clearCache()
        com.example.network.supabase.SessionManager.clearSessionHard(context)
        // The in-memory draft mirror is keyed by local chat id: drop it so a
        // draft from this account never shows up for the next account on the device.
        com.example.data.ChatDrafts.clearAll()
        refreshAccount()
    }

    suspend fun deleteAccount(context: Context): com.example.network.supabase.DeleteAccountResult {
        stopRealtimeSync()
        com.example.calls.CallSignalingManager.stop()
        val currentAccount = getCurrentUserId()
        val result = com.example.network.supabase.SupabaseAuthService.deleteAccount(context)
        if (result is com.example.network.supabase.DeleteAccountResult.Success) {
            userRepository.clearCache()
            if (currentAccount.isNotBlank()) {
                E2ECryptoManager.deleteKeys(currentAccount)
                // SECURITY: drop the cached exportable key material too; deleteKeys()
                // only wipes Keystore aliases and in-memory caches.
                com.example.crypto.CryptoBackupManager.clearCachedKeys(context, currentAccount)
                com.example.data.PeerKeyTrustStore.clearForAccount(context, currentAccount)
                chatDao.clearAllChatsForAccount(currentAccount)
                chatDao.clearAllMessagesForAccount(currentAccount)
                chatDao.clearAllOutboxForAccount(currentAccount)
                com.example.data.ChatDrafts.clearAll()
                // Account deletion must not leave a stale local PIN behind; done
                // here so a failed server deletion keeps the lock intact.
                com.example.data.SecurePrefsManager.clearAppLock(context)
                com.example.data.repository.AttachmentRepository.clearCacheForAccount(context, currentAccount)
            }
            refreshAccount()
            return result
        }
        Timber.w("Server account deletion failed; preserving local encryption keys and messages.")
        startRealtimeSync()
        return result
    }

    /**
     * Server-authorized conversation deletion helpers (v1.7.0). Each calls its
     * SECURITY DEFINER RPC (membership-checked server-side) and mirrors the result
     * locally. Markers let the sync catch-up skip everything up to the deletion point.
     */
    private suspend fun callConversationRpc(rpc: String, conversationId: String, token: String, baseUrl: String, anonKey: String): Long? =
        withContext(Dispatchers.IO) {
            try {
                val req = com.example.network.SupabaseHttp.jsonRequest(
                    "$baseUrl/rest/v1/rpc/$rpc", token, anonKey, "POST",
                    org.json.JSONObject().put("p_conversation_id", conversationId).toString()
                ).build()
                val resp = com.example.network.SupabaseHttp.client.newCall(req).execute()
                val body = resp.body?.string().orEmpty()
                val ok = resp.isSuccessful
                resp.close()
                if (!ok) {
                    Timber.w("Conversation RPC $rpc failed: $body")
                    return@withContext null
                }
                // RPCs return a scalar BIGINT (e.g. "5"); tolerate JSON object form too.
                val trimmed = body.trim()
                if (trimmed.startsWith("{")) {
                    val obj = org.json.JSONObject(trimmed)
                    obj.optLong("$rpc", obj.optLong("result", 0L))
                } else {
                    trimmed.toLongOrNull() ?: 0L
                }
            } catch (e: Exception) {
                Timber.w(e, "Conversation RPC $rpc exception")
                null
            }
        }

    suspend fun deleteConversationForMe(chat: ChatEntity, context: Context): Boolean =
        withContext(Dispatchers.IO) {
            val accountId = getCurrentUserId()
            val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
            val baseUrl = com.example.network.supabase.SupabaseConfig.getBaseUrl()
            val anonKey = com.example.network.supabase.SupabaseConfig.getAnonKey(context)
            // Local-only rows (offline creations) have no server conversation: delete
            // locally instead of routing invented ids ("self_<uid>", recipientId) into
            // the RPC — that used to fail server-side and leave the chat undeletable.
            if (chat.conversationId.isBlank()) {
                if (accountId.isNotBlank()) {
                    chatDao.deleteMessagesByChat(chat.id, accountId)
                    chatDao.deleteChatById(chat.id, accountId)
                }
                return@withContext true
            }
            val marker = callConversationRpc(
                "delete_conversation_for_me", chat.conversationId,
                token, baseUrl, anonKey
            ) ?: return@withContext false
            if (accountId.isNotBlank()) {
                com.example.data.SecurePrefsManager.setConversationDeleteMarker(context, accountId, chat.conversationId, marker)
                chatDao.deleteMessagesByChat(chat.id, accountId)
                chatDao.deleteChatById(chat.id, accountId)
            }
            refreshAccount()
            true
        }

    suspend fun deleteConversationForBoth(chat: ChatEntity, context: Context): Boolean =
        withContext(Dispatchers.IO) {
            val accountId = getCurrentUserId()
            val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
            val baseUrl = com.example.network.supabase.SupabaseConfig.getBaseUrl()
            val anonKey = com.example.network.supabase.SupabaseConfig.getAnonKey(context)
            if (chat.conversationId.isBlank()) {
                // Nothing shared server-side — "both" degenerates to a local delete.
                if (accountId.isNotBlank()) {
                    chatDao.deleteMessagesByChat(chat.id, accountId)
                    chatDao.deleteChatById(chat.id, accountId)
                }
                return@withContext true
            }
            callConversationRpc(
                "delete_conversation_for_both", chat.conversationId,
                token, baseUrl, anonKey
            ) ?: return@withContext false
            if (accountId.isNotBlank()) {
                chatDao.deleteMessagesByChat(chat.id, accountId)
                chatDao.deleteChatById(chat.id, accountId)
            }
            refreshAccount()
            true
        }

    suspend fun clearConversationMessages(chat: ChatEntity, context: Context): Boolean =
        withContext(Dispatchers.IO) {
            val accountId = getCurrentUserId()
            val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
            val baseUrl = com.example.network.supabase.SupabaseConfig.getBaseUrl()
            val anonKey = com.example.network.supabase.SupabaseConfig.getAnonKey(context)
            // AI transcripts are local-first: clearing them must never depend on a
            // server round-trip (the owner could not clear AI history offline).
            if (chat.isAiAssistant) {
                if (accountId.isNotBlank()) chatDao.deleteMessagesByChat(chat.id, accountId)
                if (!token.isNullOrBlank() && chat.conversationId.isNotBlank() && anonKey.isNotBlank()) {
                    val marker = callConversationRpc(
                        "clear_conversation_messages", chat.conversationId,
                        token, baseUrl, anonKey
                    )
                    if (marker != null) {
                        com.example.data.SecurePrefsManager.setConversationClearMarker(context, accountId, chat.conversationId, marker)
                    }
                }
                return@withContext true
            }
            if (chat.conversationId.isBlank()) {
                if (accountId.isNotBlank()) chatDao.deleteMessagesByChat(chat.id, accountId)
                return@withContext true
            }
            val marker = callConversationRpc(
                "clear_conversation_messages", chat.conversationId,
                token, baseUrl, anonKey
            ) ?: return@withContext false
            if (accountId.isNotBlank()) {
                // A clear is NOT a delete: set the separate clear marker. The old
                // delete marker made syncConversationsFromServer drop the chat row
                // (the AI assistant vanished after "clear messages").
                com.example.data.SecurePrefsManager.setConversationClearMarker(context, accountId, chat.conversationId, marker)
                chatDao.deleteMessagesByChat(chat.id, accountId)
            }
            true
        }
}
