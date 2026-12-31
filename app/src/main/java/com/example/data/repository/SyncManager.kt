package com.example.data.repository

import android.content.Context
import com.example.data.SecurePrefsManager
import com.example.util.TextSanitizer
import com.example.data.database.ChatDao
import com.example.data.database.ChatEntity
import com.example.data.database.MessageEntity
import com.example.data.database.isSavedMessages
import com.example.network.SupabaseHttp
import com.example.network.supabase.RealtimeConnectionState
import com.example.network.supabase.SupabaseConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

class SyncManager(
    private val chatDao: ChatDao,
    private val cryptoRepository: CryptoRepository,
    private val conversationRepository: ConversationRepository,
    private val messageRepository: MessageRepository,
    private val context: Context? = null
) {
    private val syncJob = SupervisorJob()
    private val syncScope = CoroutineScope(Dispatchers.IO + syncJob)
    private var syncJobInstance: Job? = null
    private var realtimeWorker: Job? = null
    private val syncMutex = Mutex()
    private val flushMutex = Mutex()

    @Volatile
    private var realtimeStarted = false

    fun isRealtimeStarted(): Boolean = realtimeStarted

    // Identity-key self-heal covers accounts registered with blank published keys
    // (Keystore glitch during signUp) that would otherwise strand every peer send
    // in WAITING_FOR_PEER_KEY. It is retried until the server holds both keys —
    // a failed attempt (network blip, empty profile read) must not disable the
    // heal for the whole process lifetime.
    @Volatile
    private var keyHealDone = false

    // Server-derived ids are interpolated into PostgREST filter URLs; anything outside
    // this shape must never reach the query string (filter-injection guard).
    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")

    private var realtimeManager: com.example.network.supabase.SupabaseRealtimeManager? = null
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private val realtimeQueue = kotlinx.coroutines.channels.Channel<JSONObject>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    fun startRealtimeSync() {
        val currentUserId = context?.let { SecurePrefsManager.getUserId(it) } ?: ""
        if (currentUserId.isBlank()) return

        // Re-entry guard: ChatRepository calls this from init and public API paths;
        // a second call without stopRealtimeSync would pile up workers and collectors.
        if (realtimeStarted) {
            triggerCatchUpSync()
            return
        }
        realtimeStarted = true

        // 1. Recover stale sending outbox entries on startup
        syncScope.launch {
            try {
                val recovered = chatDao.recoverStaleSendingOutbox(currentUserId)
                if (recovered > 0) {
                    Timber.i("Recovered $recovered stale outbox entries to pending on startup")
                }
            } catch (e: Exception) {
                Timber.w("Failed to recover stale outbox: ${e.message}")
            }
            // 1b. Publish identity keys if the served profile row is still blank
            // (keyless accounts make every peer's sends wait for a key forever).
            if (!keyHealDone) {
                val healed = try {
                    cryptoRepository.userRepository.ensureMyKeysPublished(currentUserId)
                } catch (e: Exception) {
                    Timber.w("Identity key heal deferred: ${e.message}")
                    false
                }
                if (healed) keyHealDone = true
            }
            // 2. Perform initial catch-up sync once upon startup
            performCatchUpSync(currentUserId)
        }

        // Sequential message worker processing realtime messages in strict arrival order.
        // Keep its Job so stopRealtimeSync can cancel in-flight work on account switch.
        realtimeWorker?.cancel()
        realtimeWorker = syncScope.launch {
            for (record in realtimeQueue) {
                if (!isActive || context?.let { SecurePrefsManager.getUserId(it) } != currentUserId) break
                try {
                    processSingleMessageRecord(record, currentUserId)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Error processing queued realtime message")
                }
            }
        }

        // 3. Connect Supabase Realtime WebSocket with explicit state machine
        if (context != null) {
            realtimeManager?.disconnect()
            realtimeManager = com.example.network.supabase.SupabaseRealtimeManager(
                context = context,
                onMessageRecordReceived = { record ->
                    realtimeQueue.trySend(record)
                },
                onConnectionStateChanged = { state ->
                    Timber.d("Realtime state update in SyncManager: $state")
                },
                onChannelJoined = {
                    Timber.i("Supabase Realtime channel joined, triggering cursor-based catch-up sync")
                    syncScope.launch { performCatchUpSync(currentUserId) }
                }
            ).also { it.connect() }
        }

        // 4. Background maintenance job for durable outbox retry. Kept short (5s):
        // a message the user just sent must not sit in the queue for a whole
        // minute when the network is actually available. The Room read is cheap
        // and the exponential backoff inside flushOutbox gates real retries.
        syncJobInstance?.cancel()
        syncJobInstance = syncScope.launch {
            while (isActive) {
                delay(5_000)
                try {
                    flushOutbox(currentUserId)
                } catch (e: Throwable) {
                    Timber.d("Outbox retry check error: ${e.message}")
                }
                if (!keyHealDone) {
                    try {
                        if (cryptoRepository.userRepository.ensureMyKeysPublished(currentUserId)) {
                            keyHealDone = true
                        }
                    } catch (e: Exception) {
                        Timber.d("Identity key heal retry deferred: ${e.message}")
                    }
                }
            }
        }

        // 4b. Network callback: the moment connectivity returns, flush the outbox
        // and catch up — otherwise a message queued while offline waited for the
        // next maintenance tick (or stayed stuck until the app was reopened).
        if (context != null) {
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                if (cm != null) {
                    networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
                    val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: android.net.Network) {
                            val uid = context.let { SecurePrefsManager.getUserId(it) }
                            if (uid.isBlank() || uid != currentUserId) return
                            triggerOutboxFlush()
                            triggerCatchUpSync()
                        }
                    }
                    networkCallback = cb
                    cm.registerDefaultNetworkCallback(cb)
                }
            } catch (e: Exception) {
                Timber.d("Network callback registration skipped: ${e.message}")
            }
        }

        // 5. Propagate session token updates and auth state changes to Realtime gateway
        syncScope.launch {
            com.example.network.supabase.SessionManager.currentSession.collect { session ->
                if (session == null || session.accessToken.isBlank()) {
                    realtimeManager?.disconnect()
                } else {
                    realtimeManager?.updateAccessToken(session.accessToken)
                }
            }
        }
    }

    /**
     * Triggered on app startup, WebSocket reconnect, push notification wakeup, or network restore.
     */
    fun triggerCatchUpSync() {
        val currentUserId = context?.let { SecurePrefsManager.getUserId(it) } ?: ""
        if (currentUserId.isBlank()) return
        syncScope.launch {
            performCatchUpSync(currentUserId)
        }
    }

    private suspend fun performCatchUpSync(currentUserId: String) {
        try {
            // 1. Authoritative cloud-first sync of conversations from Supabase
            conversationRepository.syncConversationsFromServer(currentUserId)
            // 2. Fetch messages by cursor
            syncIncomingMessages(currentUserId)
            syncSentStatus(currentUserId)
            flushOutbox(currentUserId)
        } catch (e: Throwable) {
            Timber.d("Catch-up sync error: ${e.message}")
        }
    }

    fun triggerOutboxFlush() {
        val currentUserId = context?.let { SecurePrefsManager.getUserId(it) } ?: ""
        if (currentUserId.isBlank()) return
        syncScope.launch {
            try {
                flushOutbox(currentUserId)
            } catch (e: Exception) {
                Timber.w("Manual outbox flush error: ${e.message}")
            }
        }
    }

    fun stopRealtimeSync() {
        realtimeStarted = false
        keyHealDone = false
        realtimeManager?.disconnect()
        realtimeManager = null
        try {
            networkCallback?.let { cb ->
                (context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager)
                    ?.unregisterNetworkCallback(cb)
            }
        } catch (_: Exception) {
        }
        networkCallback = null
        syncJobInstance?.cancel()
        syncJobInstance = null
        realtimeWorker?.cancel()
        realtimeWorker = null
        syncJob.cancelChildren()
        // SECURITY: drain records queued for the previous account — a stale record
        // must never be processed into the next account's database after a switch.
        while (realtimeQueue.tryReceive().isSuccess) {
            // discard
        }
    }

    private suspend fun syncIncomingMessages(currentUserId: String) = withContext(Dispatchers.IO) {
        val ctx = context ?: return@withContext
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(ctx)
        val token = SecurePrefsManager.getSupabaseAccessToken(ctx).takeIf { it.isNotBlank() }
            ?: return@withContext
        if (anonKey.isBlank()) return@withContext

        // 1. Authoritative per-conversation sequence sync (prevents cross-conversation cursor starvation)
        val userChats = try {
            chatDao.getAllChatsListForAccount(currentUserId)
        } catch (_: Exception) {
            emptyList()
        }

        for (chat in userChats) {
            val convId = chat.conversationId.ifBlank {
                if (chat.isSavedMessages) "self_$currentUserId"
                else conversationRepository.computeConversationId(currentUserId, chat.recipientId)
            }
            if (convId.isBlank()) continue
            if (!SAFE_ID_REGEX.matches(convId)) {
                Timber.w("Skipping chat with non-conforming conversationId")
                continue
            }

            // Heal previously failed rows (tampered ciphertext / unaccepted rotation):
            // sequence cursors never revisit old rows, so re-fetch them by server id and
            // let processSingleMessageRecord re-decrypt them now that the key policy is fixed.
            healFailedMessages(chat.id, currentUserId, baseUrl, anonKey, token)

            var maxSeq = chatDao.getMaxSequenceForConversation(convId, currentUserId) ?: 0L
            if (SecurePrefsManager.isConversationDeleted(ctx, currentUserId, convId)) {
                maxSeq = maxOf(maxSeq, SecurePrefsManager.getConversationDeleteMarker(ctx, currentUserId, convId))
            }
            maxSeq = maxOf(maxSeq, SecurePrefsManager.getConversationClearMarker(ctx, currentUserId, convId))

            // Page cap mirrors the global-stream loop below: a malformed full page (missing/zero
            // sequence values) would otherwise repeat the same URL forever and hang the sync pass.
            var convPageCount = 0
            while (convPageCount < 100) {
                convPageCount++
                val pageStartSeq = maxSeq
                val url = "$baseUrl/rest/v1/messages?conversation_id=eq.$convId&sequence=gt.$maxSeq&order=sequence.asc&limit=50"
                val req = SupabaseHttp.request(url, token, anonKey)
                    .get()
                    .build()

                val resp = try { SupabaseHttp.client.newCall(req).execute() } catch (_: Exception) { null } ?: break
                val body = resp.body?.string().orEmpty()
                val ok = resp.isSuccessful
                resp.close()

                if (!ok || body.isBlank() || body == "[]") break

                val arr = try { JSONArray(body) } catch (_: Exception) { JSONArray() }
                if (arr.length() == 0) break

                var highestInBatch = maxSeq
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val s = obj.optLong("sequence", 0L)
                    val processed = processSingleMessageRecord(obj, currentUserId)
                    if (!processed) {
                        // Keep the cursor before this record; later records must not
                        // leapfrog a transient MISSING_KEY and make it disappear forever.
                        break
                    }
                    if (s > highestInBatch) highestInBatch = s
                }

                if (highestInBatch > maxSeq) {
                    maxSeq = highestInBatch
                }

                // Full page that did not advance the cursor: the same URL would be fetched
                // again and again. Stop instead of spinning on malformed server rows.
                if (arr.length() == 50 && maxSeq == pageStartSeq) {
                    Timber.w("Per-conversation catch-up stalled for $convId (full page, cursor not advancing); stopping")
                    break
                }

                if (arr.length() < 50) break
            }
        }

        // 2. Global stream catch-up using global_sequence for new conversations or missed events
        var globalCursor = SecurePrefsManager.getSyncCursor(ctx, currentUserId)
        val filter = "or=(recipient_id.eq.$currentUserId,sender_id.eq.$currentUserId)"
        var pageCount = 0

        while (pageCount < 100) {
            pageCount++
            val globalUrl = if (globalCursor > 0L) {
                "$baseUrl/rest/v1/messages?$filter&global_sequence=gt.$globalCursor&order=global_sequence.asc&limit=50"
            } else {
                "$baseUrl/rest/v1/messages?$filter&order=global_sequence.asc&limit=50"
            }

            val req = SupabaseHttp.request(globalUrl, token, anonKey)
                .get()
                .build()

            val resp = try { SupabaseHttp.client.newCall(req).execute() } catch (_: Exception) { null } ?: break
            val body = resp.body?.string().orEmpty()
            val ok = resp.isSuccessful
            resp.close()

            if (!ok || body.isBlank() || body == "[]") break

            val arr = try { JSONArray(body) } catch (_: Exception) { JSONArray() }
            if (arr.length() == 0) break

            var maxGlob = globalCursor
            for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val gSeq = obj.optLong("global_sequence", 0L)
                    val processed = processSingleMessageRecord(obj, currentUserId)
                    // A transient missing key must stop this ordered page. Do not
                    // persist a cursor beyond it or later rows will be skipped.
                    if (!processed) break
                    if (gSeq > maxGlob) maxGlob = gSeq
            }

            if (maxGlob > globalCursor) {
                globalCursor = maxGlob
                SecurePrefsManager.setSyncCursor(ctx, currentUserId, maxGlob)
            } else {
                break
            }

            if (arr.length() < 50) break
        }
    }

    /**
     * Returns false when the record was NOT persisted (e.g. MISSING_KEY transient) so
     * the caller does not advance the sync cursor past it — otherwise the first
     * message from a new peer is lost until their second message arrives.
     *
     * Split into phases called strictly in order: [parseIncomingRecord]
     * (parsing/classification), [resolveMessageContent] (decryption + signature
     * verification), [resolveOrCreateChat] (chat resolution) and
     * [persistMessageRecord] (persistence, under [syncMutex]).
     */
    /**
     * Re-fetches the server copies of locally failed rows (integrity_error /
     * key_rotated) of one chat and runs them through the normal decrypt+persist path.
     * [persistMessageRecord] rewrites such rows when decryption now succeeds.
     */
    private suspend fun healFailedMessages(
        chatId: Int,
        currentUserId: String,
        baseUrl: String,
        anonKey: String,
        token: String
    ) = withContext(Dispatchers.IO) {
        val failedIds = try {
            chatDao.getMessagesForChatForAccountList(chatId, currentUserId)
                .filter {
                    (it.status == com.example.crypto.CryptoTrustPolicy.STATUS_INTEGRITY_ERROR ||
                        it.status == com.example.crypto.CryptoTrustPolicy.STATUS_KEY_ROTATED) &&
                        it.serverMessageId.isNotBlank() &&
                        SAFE_ID_REGEX.matches(it.serverMessageId)
                }
                .map { it.serverMessageId }
                .distinct()
        } catch (_: Exception) {
            emptyList()
        }
        if (failedIds.isEmpty()) return@withContext

        for (batch in failedIds.chunked(50)) {
            val ids = batch.joinToString(",")
            val url = "$baseUrl/rest/v1/messages?id=in.($ids)&order=sequence.asc&limit=50"
            val req = try {
                SupabaseHttp.request(url, token, anonKey).get().build()
            } catch (_: Exception) { continue }
            val resp = try { SupabaseHttp.client.newCall(req).execute() } catch (_: Exception) { null } ?: continue
            val body = resp.body?.string().orEmpty()
            val ok = resp.isSuccessful
            resp.close()
            if (!ok || body.isBlank() || body == "[]") continue
            val arr = try { JSONArray(body) } catch (_: Exception) { continue }
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                try {
                    processSingleMessageRecord(obj, currentUserId)
                } catch (e: Exception) {
                    Timber.w(e, "Heal pass failed for a record in chat $chatId")
                }
            }
        }
    }

    private suspend fun processSingleMessageRecord(obj: JSONObject, currentUserId: String): Boolean = withContext(Dispatchers.IO) {
        val ctx = context
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = ctx?.let { SupabaseConfig.getAnonKey(it) } ?: ""
        val token = ctx?.let { SecurePrefsManager.getSupabaseAccessToken(it) }?.takeIf { it.isNotBlank() } ?: ""

        // Phase 1: record parsing/classification — blank sender, tombstone and empty
        // payload records are fully handled inside and report as processed
        val record = parseIncomingRecord(obj, currentUserId) ?: return@withContext true
        val deletionMarker = ctx?.let {
            if (SecurePrefsManager.isConversationDeleted(it, currentUserId, record.conversationId)) {
                SecurePrefsManager.getConversationHideMarker(it, currentUserId, record.conversationId)
            } else {
                val cleared = SecurePrefsManager.getConversationClearMarker(it, currentUserId, record.conversationId)
                if (cleared > 0L) cleared else -1L
            }
        } ?: -1L
        if (SyncPolicy.isBeforeDeletion(record.sequence, deletionMarker)) return@withContext true

        // P0-04: Existing message detection: update server metadata and check if edited
        val existingMsg = (if (record.docId.isNotBlank()) chatDao.getMessageByServerId(record.docId, currentUserId) else null)
            ?: (if (record.idempotencyKey.isNotBlank()) chatDao.getMessageByIdempotencyKey(record.idempotencyKey, currentUserId) else null)

        if (existingMsg != null) {
            val statusProgresses = (record.serverStatus == "read" && existingMsg.status != "read") ||
                (record.serverStatus == "delivered" && existingMsg.status != "read" && existingMsg.status != "delivered")
            if ((existingMsg.serverMessageId.isBlank() && record.docId.isNotBlank()) ||
                (existingMsg.serverSequence == 0L && record.sequence > 0L) ||
                statusProgresses
            ) {
                chatDao.updateMessageServerInfoMonotonicByIdempotencyKey(
                    idempotencyKey = record.idempotencyKey,
                    serverId = record.docId,
                    sequence = record.sequence,
                    status = record.serverStatus,
                    accountId = currentUserId
                )
            }
            // Reactions aggregate changed on the server (someone reacted/unreacted,
            // possibly on another device): mirror it into the local row before the
            // "nothing else to do" early return below. Null = field absent in this
            // payload (older row shape) — never wipe local reactions then.
            if (record.reactions != null && record.reactions != existingMsg.reactions) {
                chatDao.updateMessageReactions(existingMsg.id, record.reactions, currentUserId)
            }
            if (record.editedAt == null &&
                !com.example.crypto.CryptoTrustPolicy.canHeal(existingMsg.status, newContentIsGood = true)
            ) {
                // Not edited, already present and healthy — nothing to do.
                // Failed-decryption rows fall through so a later sync pass with
                // restored/rotated keys can re-decrypt and heal them: the server
                // still holds the ciphertext.
                return@withContext true
            }
        }

        // Phase 2: decryption + signature verification. A MISSING_KEY result is
        // persisted as a healable integrity_error placeholder so the sync cursor
        // advances past it (a permanently keyless peer must not stall catch-up for
        // every other conversation); healFailedMessages re-fetches and re-decrypts
        // it once the sender publishes a key.
        val content = resolveMessageContent(record, currentUserId, ctx)

        val messageStatus = com.example.crypto.CryptoTrustPolicy.messageStatusFor(content.trustStatus, content.isMe)

        // Phases 3+4: chat resolution and persistence, serialized under syncMutex
        syncMutex.withLock {
            persistMessageRecord(record, content, messageStatus, currentUserId, baseUrl, anonKey, token)
        }
        true
    }

    /** Parsed and classified fields of one incoming message record. */
    private data class IncomingRecord(
        val obj: JSONObject,
        val docId: String,
        val sender: String,
        val recipient: String,
        val sequence: Long,
        val payloadString: String,
        val type: String,
        val timeStr: String,
        val idempotencyKey: String,
        val personaId: String?,
        val editedAt: String?,
        /** Aggregated reactions JSON (`emoji -> [uids]`) or null when the field is absent. */
        val reactions: String?,
        val serverStatus: String,
        val isSelfMessage: Boolean,
        val isOutboundFromAnotherDevice: Boolean,
        val isAiConversation: Boolean,
        val encryptionVersion: Int,
        val peerId: String,
        val conversationId: String
    )

    /** Decryption/verification outcome shared by the AI and E2EE branches. */
    private data class ResolvedContent(
        val isMe: Boolean,
        val resolvedSender: String,
        val resolvedText: String,
        val resolvedAudioUrl: String?,
        val resolvedDuration: Int?,
        val resolvedType: String,
        val signatureValid: Boolean,
        val isDecryptionError: Boolean,
        val trustStatus: DecryptionTrustStatus,
        val replyToId: String = "",
        val replyToSender: String = "",
        val replyToText: String = "",
        val forwardedFrom: String = ""
    )

    /** JSON null must never leak into strings as the literal "null". */
    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key)
        return value.takeIf { it.isNotBlank() && it != "null" }
    }

    /**
     * Phase 1: record parsing/classification. Returns null when the record needs no
     * persistence — blank sender, tombstone (deletes applied here), or blank payload.
     */
    private suspend fun parseIncomingRecord(obj: JSONObject, currentUserId: String): IncomingRecord? {
        val docId = obj.optStringOrNull("id") ?: ""
        val sender = obj.optStringOrNull("sender_id") ?: return null
        val recipient = obj.optStringOrNull("recipient_id") ?: ""
        val sequence = obj.optLong("sequence", 0L)

        // P0-03: Process tombstones FIRST before checking payload, as server sets payload='' on delete
        val isDeleted = obj.optBoolean("is_deleted", false)
        if (isDeleted) {
            if (docId.isNotBlank()) {
                chatDao.deleteMessageByServerId(docId, currentUserId)
            }
            val clientMsgId = obj.optStringOrNull("client_message_id") ?: obj.optStringOrNull("idempotency_key") ?: ""
            if (clientMsgId.isNotBlank()) {
                chatDao.deleteMessageByIdempotencyKey(clientMsgId, currentUserId)
            }
            return null
        }

        val payloadString = obj.optStringOrNull("payload") ?: return null

        val type = obj.optStringOrNull("type") ?: "text"
        val timeStr = obj.optStringOrNull("time_str") ?: ""
        val idempotencyKey = (obj.optStringOrNull("client_message_id") ?: obj.optStringOrNull("idempotency_key") ?: docId).ifBlank { docId }
        val personaId = obj.optStringOrNull("persona_id")
        val editedAt = obj.optStringOrNull("edited_at")
        val reactions = when {
            !obj.has("reactions") || obj.isNull("reactions") -> null
            else -> obj.opt("reactions")?.let { value ->
                when (value) {
                    is JSONObject, is JSONArray -> value.toString()
                    is String -> value.takeIf { it.isNotBlank() }
                    else -> null
                }
            }
        }
        val serverStatus = obj.optStringOrNull("status") ?: "sent"

        val isSelfMessage = SyncPolicy.isSavedMessages(obj, currentUserId)
        val isOutboundFromAnotherDevice = (sender == currentUserId && recipient != currentUserId && recipient.isNotBlank())
        val isAiConversation = SyncPolicy.isAiConversation(obj, currentUserId)
        val encryptionVersion = obj.optInt("encryption_version", 2)

        val peerId = when {
            isSelfMessage -> "self"
            isAiConversation -> "ai_assistant"
            isOutboundFromAnotherDevice -> recipient
            else -> sender
        }

        val conversationId = obj.optStringOrNull("conversation_id") ?: when {
            isSelfMessage -> "self_$currentUserId"
            isAiConversation -> "ai_$currentUserId"
            else -> conversationRepository.computeConversationId(currentUserId, peerId)
        }

        return IncomingRecord(
            obj = obj,
            docId = docId,
            sender = sender,
            recipient = recipient,
            sequence = sequence,
            payloadString = payloadString,
            type = type,
            timeStr = timeStr,
            idempotencyKey = idempotencyKey,
            personaId = personaId,
            editedAt = editedAt,
            reactions = reactions,
            serverStatus = serverStatus,
            isSelfMessage = isSelfMessage,
            isOutboundFromAnotherDevice = isOutboundFromAnotherDevice,
            isAiConversation = isAiConversation,
            encryptionVersion = encryptionVersion,
            peerId = peerId,
            conversationId = conversationId
        )
    }

    /**
     * Phase 2: decryption + signature verification (or the AI-author branch, which
     * needs no crypto). Returns null for the transient MISSING_KEY case — the caller
     * must not persist a stub row and must report the record as unprocessed.
     */
    private suspend fun resolveMessageContent(record: IncomingRecord, currentUserId: String, ctx: Context?): ResolvedContent {
        var isMe = record.sender == currentUserId
        var resolvedSender = record.sender
        var resolvedText = record.payloadString
        var resolvedAudioUrl: String? = null
        var resolvedDuration: Int? = null
        var resolvedType = record.type
        var signatureValid = true
        var isDecryptionError = false
        var trustStatus = DecryptionTrustStatus.VERIFIED
        var replyToId = ""
        var replyToSender = ""
        var replyToText = ""
        var forwardedFrom = ""

        // Only the server-seeded Saved Messages welcome of THIS account is plaintext.
        // Never bypass E2EE for another sender/chat merely because encryption_version=0
        // is attacker-controllable via send_message_idempotent.
        val isPlaintextServerRow = record.isSelfMessage &&
            record.idempotencyKey.startsWith("init_saved_msg_")
        if (record.isAiConversation) {
            // AI transcript RPC stores the user's prompt with recipient_id=ai_<persona>
            // and the reply with recipient_id=<account UUID>; sender_id is the account
            // for both rows. This field only selects the local display role after the
            // canonical account/conversation classification above.
            isMe = record.recipient.startsWith("ai_") || record.recipient == "ai_assistant"
            resolvedSender = if (isMe) "me" else {
                if (record.personaId?.lowercase() == "ventaxis") "Ventaxis AI" else "HexShard AI"
            }
            // Older builds wrote E2EE envelopes into AI conversations too. Never
            // persist or preview that ciphertext as if it were plain model text.
            if (TextSanitizer.looksLikeCiphertext(record.payloadString)) {
                isDecryptionError = true
                trustStatus = DecryptionTrustStatus.DECRYPTION_FAILED
            }
        } else if (isPlaintextServerRow) {
            // Server-seeded Saved Messages welcome is stored with encryption_version=0
            // (plaintext identifier). Treating it as ciphertext produced a permanent
            // "[Corrupt payload: invalid encoding]" row that healing could not repair.
            resolvedSender = if (isMe) "me" else record.sender
        } else {
            // E2EE message decryption
            // P0-06: For outbound message from another device of same account,
            // the ECDH shared secret was derived with peerId (recipient), not self.
            val effectiveCryptoPeer = when {
                record.isSelfMessage -> currentUserId
                record.isOutboundFromAnotherDevice -> record.recipient
                else -> record.sender
            }

            val signatureStr = record.obj.optStringOrNull("signature")
            val decryptedResult = cryptoRepository.decryptInboundMessage(
                senderId = effectiveCryptoPeer,
                recipientId = currentUserId,
                conversationId = record.conversationId,
                idempotencyKey = record.idempotencyKey,
                base64Payload = record.payloadString,
                base64Signature = signatureStr,
                // The canonical envelope/AAD was built with the identities as recorded
                // server-side at send time; for this account's own outbound messages
                // (sender == me) the crypto peer and the envelope pair are reversed.
                envelopeSenderId = if (record.isOutboundFromAnotherDevice) currentUserId else record.sender,
                envelopeRecipientId = if (record.isOutboundFromAnotherDevice) record.recipient else currentUserId,
                // CODE-004: own messages synced from another device are signed by US,
                // not by the peer whose key established the ECDH shared secret.
                signatureUserId = if (record.isOutboundFromAnotherDevice) currentUserId else null
            )

            // Missing sender key, corrupt payload, failed decryption and withheld
            // signatures are all non-content outcomes: never mark delivered and never
            // show them as plaintext previews. MISSING_KEY rows are healable later
            // (healFailedMessages re-fetches them by server id once the key exists).
            isDecryptionError = decryptedResult.trustStatus != DecryptionTrustStatus.VERIFIED &&
                decryptedResult.trustStatus != DecryptionTrustStatus.KEY_ROTATED &&
                decryptedResult.trustStatus != DecryptionTrustStatus.UNVERIFIED_LEGACY
            resolvedText = decryptedResult.plainText
            signatureValid = decryptedResult.isSignatureValid
            trustStatus = decryptedResult.trustStatus

            // TOFU: the served key differs from the pinned one. Verification above used
            // the pinned key; warn the user once per peer so a server-side substitution
            // never passes silently.
            if (decryptedResult.senderKeyChanged && ctx != null) {
                val alertKey = "tofu_alert_${effectiveCryptoPeer}_$currentUserId"
                val prefs = SecurePrefsManager.getPrefs(ctx)
                if (!prefs.getBoolean(alertKey, false)) {
                    prefs.edit().putBoolean(alertKey, true).apply()
                    Timber.w("SECURITY: identity key of peer $effectiveCryptoPeer changed vs pinned key!")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        try {
                            android.widget.Toast.makeText(
                                ctx.applicationContext,
                                "⚠️ Security: $effectiveCryptoPeer's identity key changed. Verify this contact!",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        } catch (e: Exception) {
                            Timber.w(e, "Failed to show key-change alert")
                        }
                    }
                }
            }

            if (!isDecryptionError) {
                // Structured E2EE envelope: media URL, reply reference and forward
                // attribution travel inside the ciphertext. parse() returns null for
                // ordinary text and malformed JSON, leaving the plaintext untouched.
                val envelope = com.example.util.MediaMessagePayload.parse(decryptedResult.plainText, record.type)
                if (envelope != null) {
                    resolvedText = envelope.text
                    resolvedAudioUrl = envelope.audioUrl
                    resolvedDuration = envelope.duration
                    resolvedType = envelope.type
                    replyToId = envelope.replyToId
                    replyToSender = envelope.replyToSender
                    replyToText = envelope.replyToText
                    forwardedFrom = envelope.forwardedFrom
                }
            }
        }

        return ResolvedContent(
            isMe = isMe,
            resolvedSender = resolvedSender,
            resolvedText = resolvedText,
            resolvedAudioUrl = resolvedAudioUrl,
            resolvedDuration = resolvedDuration,
            resolvedType = resolvedType,
            signatureValid = signatureValid,
            isDecryptionError = isDecryptionError,
            trustStatus = trustStatus,
            replyToId = replyToId,
            replyToSender = replyToSender,
            replyToText = replyToText,
            forwardedFrom = forwardedFrom
        )
    }

    /**
     * Phase 3: chat resolution — finds the existing chat for the classified record
     * or creates the appropriate stub (Saved Messages / AI assistant / direct peer).
     */
    private suspend fun resolveOrCreateChat(record: IncomingRecord, content: ResolvedContent, currentUserId: String): ChatEntity? {
        var chat = when {
            record.isSelfMessage -> chatDao.getSavedMessagesChat(currentUserId)
            record.isAiConversation -> chatDao.getAiAssistantChat(currentUserId)
            else -> chatDao.getChatByConversationId(record.conversationId, currentUserId) ?: chatDao.getChatByRecipientId(record.peerId, currentUserId)
        }

        if (chat == null) {
            val newChat = when {
                record.isSelfMessage -> ChatEntity(
                    accountId = currentUserId,
                    name = "Saved Messages",
                    ava = "🔖",
                    status = "",
                    preview = if (content.isDecryptionError) "⚠️ Corrupted message" else TextSanitizer.stripMarkdown(content.resolvedText),
                    time = record.timeStr,
                    recipientId = "self",
                    conversationId = "self_$currentUserId",
                    conversationType = com.example.data.ConversationType.SAVED_MESSAGES.name
                )
                record.isAiConversation -> ChatEntity(
                    accountId = currentUserId,
                    name = "HexShard AI",
                    ava = "HX",
                    status = "online",
                    preview = TextSanitizer.stripMarkdown(content.resolvedText),
                    time = record.timeStr,
                    recipientId = "ai_assistant",
                    conversationId = "ai_$currentUserId",
                    conversationType = com.example.data.ConversationType.AI_ASSISTANT.name
                )
                else -> ChatEntity(
                    accountId = currentUserId,
                    name = record.peerId,
                    ava = record.peerId.take(2).uppercase(),
                    status = "offline",
                    preview = if (content.isDecryptionError) "⚠️ Corrupted message" else TextSanitizer.stripMarkdown(content.resolvedText),
                    time = record.timeStr,
                    recipientId = record.peerId,
                    conversationId = record.conversationId,
                    conversationType = com.example.data.ConversationType.DIRECT.name
                )
            }
            val newChatId = chatDao.insertChat(newChat).toInt()
            chat = chatDao.getChatById(newChatId, currentUserId)
        }

        // Self-heal: chats created by older builds may carry a username (or blank)
        // in recipientId — attachment/outbox crypto keys off this field and fails
        // silently. The server-side peer id is authoritative for direct chats.
        if (chat != null && !record.isSelfMessage && !record.isAiConversation &&
            chat.recipientId != record.peerId &&
            com.example.util.ConversationPeerResolver.isUuid(record.peerId)
        ) {
            chatDao.updateChatRecipientId(chat.id, record.peerId, currentUserId)
            chat = chat.copy(recipientId = record.peerId)
        }
        return chat
    }

    /**
     * Phase 4: persistence — deduplicated insert of the message row, chat preview
     * refresh and delivery receipt. Returns true when the record is fully handled.
     */
    private suspend fun persistMessageRecord(
        record: IncomingRecord,
        content: ResolvedContent,
        messageStatus: String,
        currentUserId: String,
        baseUrl: String,
        anonKey: String,
        token: String
    ): Boolean {
        val existing = (if (record.docId.isNotBlank()) chatDao.getMessageByServerId(record.docId, currentUserId) else null)
            ?: (if (record.idempotencyKey.isNotBlank()) chatDao.getMessageByIdempotencyKey(record.idempotencyKey, currentUserId) else null)

        if (existing != null) {
            if (record.reactions != null && record.reactions != existing.reactions) {
                chatDao.updateMessageReactions(existing.id, record.reactions, currentUserId)
            }
            // Healing: a row persisted as a decryption failure is overwritten when a
            // later pass decrypts it successfully (keys restored, rotation accepted).
            // A failed pass must never replace readable content with a stub.
            val healFailedRow = com.example.crypto.CryptoTrustPolicy.canHeal(existing.status, !content.isDecryptionError)
            if (healFailedRow || (record.editedAt != null && !content.isDecryptionError)) {
                chatDao.updateMessageText(existing.id, content.resolvedText, existing.timestamp, currentUserId)
                chatDao.updateMessageEnvelopeMeta(
                    existing.id,
                    content.replyToId,
                    content.replyToSender,
                    content.replyToText,
                    content.forwardedFrom,
                    currentUserId
                )
                if (record.editedAt != null) {
                    val editedMillis = parseServerTimestampMillis(record.editedAt)
                    if (editedMillis > 0L) chatDao.updateMessageEditedAt(existing.id, editedMillis, currentUserId)
                }
                chatDao.updateMessageStatus(existing.id, messageStatus, currentUserId)
                chatDao.updateMessageSignatureValid(existing.id, content.signatureValid, currentUserId)
                conversationRepository.updateChatPreview(existing.chatId, buildLocalizedPreview(content), record.timeStr, System.currentTimeMillis())
            }
            return true
        }

        val chat = resolveOrCreateChat(record, content, currentUserId)
        // Never persist under a default chat id: if the chat row cannot be read back
        // after creation, skip the message (and log) instead of filing it into chat 1.
        if (chat == null) {
            Timber.w("Chat resolution failed for conversation ${record.conversationId} (server id ${record.docId}); skipping message persistence")
            return true
        }
        val resolvedChatId = chat.id

        val msg = MessageEntity(
            accountId = currentUserId,
            chatId = resolvedChatId,
            sender = if (content.isMe) "me" else content.resolvedSender,
            text = content.resolvedText,
            time = record.timeStr,
            timestamp = System.currentTimeMillis(),
            isMe = content.isMe,
            isAttachment = content.resolvedType != "text",
            type = content.resolvedType,
            audioUrl = content.resolvedAudioUrl,
            duration = content.resolvedDuration,
            status = messageStatus,
            reactions = record.reactions ?: "",
            idempotencyKey = record.idempotencyKey,
            conversationId = record.conversationId,
            serverMessageId = record.docId,
            signatureValid = content.signatureValid,
            encryptionVersion = if (record.isSelfMessage && record.idempotencyKey.startsWith("init_saved_msg_")) 0 else 2,
            personaId = record.personaId,
            serverSequence = record.sequence,
            editedAt = parseServerTimestampMillis(record.editedAt),
            replyToId = content.replyToId,
            replyToSender = content.replyToSender,
            replyToText = content.replyToText,
            forwardedFrom = content.forwardedFrom
        )
        val rowId = chatDao.insertMessageIfNotExists(msg)
        return if (rowId > 0) {
            // Previews are plain localized words: emoji in persisted strings render
            // as tofu boxes under the app's SansSerif typography on some devices.
            val previewText = buildLocalizedPreview(content)
            chatDao.updateChatPreview(resolvedChatId, previewText, record.timeStr, System.currentTimeMillis(), currentUserId)
            // Unread badge: only brand-new incoming peer messages in a chat the
            // user is not currently looking at; old history re-synced after
            // login/reinstall is not counted as unread.
            if (!content.isMe && !record.isSelfMessage && !record.isAiConversation &&
                !content.isDecryptionError &&
                !com.example.data.ActiveChatTracker.isChatActive(resolvedChatId) &&
                com.example.data.ActiveChatTracker.isWithinUnreadWindow(parseCreatedAtMillis(record.obj))
            ) {
                chatDao.incrementUnreadCount(resolvedChatId, currentUserId)
            }
            if (token.isNotBlank() && !content.isMe && !content.isDecryptionError && content.signatureValid && !record.isAiConversation) {
                markDeliveredOnRemote(record.docId, baseUrl, anonKey, token)
            }
            true
        } else {
            // Deduplicated insert (row already present): still a successful process
            true
        }
    }

    /** Server `created_at` (Postgres `2026-12-25 15:00:32.445+00` / ISO) as epoch millis. */
    private fun parseCreatedAtMillis(obj: org.json.JSONObject): Long? {
        return try {
            val raw = obj.optString("created_at")
            if (raw.isBlank()) return null
            var iso = raw.replace(' ', 'T')
            if (iso.endsWith("+00")) iso = iso.dropLast(3) + "Z"
            if (iso.endsWith("-00")) iso = iso.dropLast(3) + "Z"
            java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    /** Server `edited_at` timestamp string as epoch millis (0 when absent/unparseable). */
    private fun parseServerTimestampMillis(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        return try {
            var iso = raw.replace(' ', 'T')
            if (iso.endsWith("+00")) iso = iso.dropLast(3) + "Z"
            if (iso.endsWith("-00")) iso = iso.dropLast(3) + "Z"
            java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        } catch (_: Exception) {
            0L
        }
    }

    /** Localized plain-word chat preview (never raw ciphertext/error markers). */
    private fun buildLocalizedPreview(content: ResolvedContent): String {
        val isRu = com.example.ui.LocalizationManager.currentLanguage.value == com.example.ui.AppLanguage.RUSSIAN
        if (content.isDecryptionError || TextSanitizer.looksLikeCiphertext(content.resolvedText)) {
            return if (isRu) "Повреждённое сообщение" else "Corrupted message"
        }
        return when (content.resolvedType) {
            "voice" -> if (isRu) "Голосовое сообщение" else "Voice message"
            "image" -> if (isRu) "Фото" else "Photo"
            "video" -> if (isRu) "Видео" else "Video"
            "location" -> if (isRu) "Геолокация" else "Location"
            else -> TextSanitizer.stripMarkdown(content.resolvedText)
        }
    }

    private suspend fun markDeliveredOnRemote(
        docId: String,
        baseUrl: String,
        anonKey: String,
        token: String
    ) = withContext(Dispatchers.IO) {
        if (!SAFE_ID_REGEX.matches(docId)) {
            Timber.w("Skipping delivery receipt for non-conforming message id")
            return@withContext
        }
        try {
            val ackBody = JSONObject().apply {
                put("status", "delivered")
            }.toString()

            val ackReq = SupabaseHttp.jsonRequest(
                "$baseUrl/rest/v1/messages?id=eq.$docId",
                token,
                anonKey,
                "PATCH",
                ackBody
            ).build()

            SupabaseHttp.client.newCall(ackReq).execute().close()
        } catch (e: Exception) {
            Timber.d("Failed to send delivery receipt: ${e.message}")
        }
    }

    private suspend fun syncSentStatus(currentUserId: String) = withContext(Dispatchers.IO) {
        val baseUrl = SupabaseConfig.getBaseUrl()
        val anonKey = SupabaseConfig.getAnonKey(context)
        val token = context?.let { SecurePrefsManager.getSupabaseAccessToken(it) }?.takeIf { it.isNotBlank() }
            ?: return@withContext

        val url = "$baseUrl/rest/v1/messages?sender_id=eq.$currentUserId&select=id,status&order=created_at.desc&limit=30"
        val req = SupabaseHttp.request(url, token, anonKey)
            .get()
            .build()

        try {
            val resp = SupabaseHttp.client.newCall(req).execute()
            val body = resp.body?.string() ?: "[]"
            if (!resp.isSuccessful) return@withContext

            val arr = JSONArray(body)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val docId = obj.optString("id")
                val status = obj.optString("status")
                if (docId.isNotBlank() && status.isNotBlank()) {
                    chatDao.updateMessageStatusByServerId(docId, status, currentUserId)
                }
            }
        } catch (e: Exception) {
            Timber.d("Status sync failed: ${e.message}")
        }
    }

    private suspend fun resolveWaitingKeyOutboxEntries(currentUserId: String) = withContext(Dispatchers.IO) {
        val waiting = try {
            chatDao.getWaitingKeyOutboxEntries(currentUserId)
        } catch (_: Exception) {
            emptyList()
        }
        if (waiting.isEmpty()) return@withContext

        for (entry in waiting) {
            try {
                // AI rows never belong in the generic outbox (their transcript has a
                // dedicated RPC); drop stale ones instead of encrypting them as DMs.
                val isAiEntry = entry.conversationId.startsWith("ai_") ||
                    entry.recipientId == "ai_assistant" || entry.recipientId.startsWith("ai_")
                if (isAiEntry) {
                    chatDao.deleteOutboxByIdempotencyKey(entry.idempotencyKey, currentUserId)
                    continue
                }
                // Saved Messages are encrypted with the device self-storage HMAC key
                // and must NOT require a peer public key. Chats from older builds may
                // carry a username in recipientId — resolve the real peer uid off the
                // deterministic conversation id.
                val isSelfEntry = entry.conversationId.startsWith("self_") ||
                    entry.recipientId == "self" || entry.recipientId == currentUserId
                val peerId = if (isSelfEntry) currentUserId else
                    com.example.util.ConversationPeerResolver.resolvePeerUid(
                        entry.conversationId, currentUserId, entry.recipientId
                    )
                val pubKey = if (isSelfEntry) null else
                    cryptoRepository.userRepository.getTrustedUserPublicKey(peerId, forceRefresh = true)
                if (isSelfEntry || pubKey != null) {
                    val localMsg = chatDao.getMessageByIdempotencyKey(entry.idempotencyKey, currentUserId)
                    if (localMsg != null) {
                        // Media rows and structured replies/forwards must re-encrypt
                        // the SAME envelope the immediate path would build.
                        val replyRef = if (localMsg.replyToText.isNotBlank()) {
                            com.example.util.MediaMessagePayload.ReplyRef(
                                localMsg.replyToId, localMsg.replyToSender, localMsg.replyToText
                            )
                        } else null
                        val plainText = com.example.util.MediaMessagePayload.plaintextForOutgoing(
                            text = localMsg.text,
                            audioUrl = localMsg.audioUrl,
                            type = localMsg.type,
                            duration = localMsg.duration,
                            reply = replyRef,
                            forwardedFrom = localMsg.forwardedFrom
                        )
                        if (com.example.util.MediaMessagePayload.hasEncodableContent(localMsg.text, localMsg.audioUrl)) {
                            val enc = cryptoRepository.encryptOutboundMessage(
                                currentUserId = currentUserId,
                                recipientId = if (isSelfEntry) currentUserId else peerId,
                                conversationId = entry.conversationId,
                                idempotencyKey = entry.idempotencyKey,
                                plainText = plainText,
                                isSelfOrAi = isSelfEntry
                            )
                            chatDao.updateOutboxPayload(entry.id, enc.base64Payload, enc.base64Signature, currentUserId)
                            chatDao.updateMessageStatusIfNotSent(localMsg.id, "sending", currentUserId)
                            Timber.i("Resolved outbound encryption for waiting entry ${entry.idempotencyKey.take(8)} (self=$isSelfEntry)")
                        } else {
                            Timber.w("Waiting outbox entry ${entry.idempotencyKey.take(8)} has no encodable content; skipping")
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.d("Waiting peer key resolution check: ${e.message}")
            }
        }
    }

    private suspend fun flushOutbox(currentUserId: String) = withContext(Dispatchers.IO) {
        // Single-flight: maintenance loop, catch-up sync and manual triggers can all
        // reach this concurrently; two flushers would send the same entries twice.
        flushMutex.withLock {
            flushOutboxLocked(currentUserId)
        }
    }

    private suspend fun flushOutboxLocked(currentUserId: String) = withContext(Dispatchers.IO) {
        // 1. Resolve any outbox entries waiting for recipient's public key
        resolveWaitingKeyOutboxEntries(currentUserId)

        // 2. Fetch pending entries ready for delivery (excluding unencrypted WAITING_FOR_PEER_KEY)
        val pendingEntries = try {
            chatDao.getReadyPendingOutboxEntries(currentUserId)
        } catch (e: Exception) {
            emptyList()
        }
        if (pendingEntries.isEmpty()) return@withContext

        val now = System.currentTimeMillis()
        for (entry in pendingEntries) {
            if (entry.status == "failed" || entry.status == "WAITING_FOR_PEER_KEY") continue

            if (entry.attempts >= 20) {
                chatDao.updateOutboxAttempt(entry.id, "failed", now, "Max retry attempts reached", currentUserId)
                chatDao.updateMessageStatusByIdempotencyKey(entry.idempotencyKey, "error", currentUserId)
                continue
            }

            // Exponential backoff: 2s, 4s, 8s, 16s, 32s then capped at 30s
            val backoffMs = (1000L * (1 shl (entry.attempts.coerceAtMost(5)))).coerceAtMost(30_000L)
            if (entry.lastAttemptAt > 0 && now - entry.lastAttemptAt < backoffMs) {
                continue
            }

            // In-flight marker WITHOUT incrementing attempts: the outcome below is
            // counted once (previously the same attempt incremented twice and hit the
            // terminal "failed" state after only two real retries).
            chatDao.markOutboxAttemptStarted(entry.id, "sending", now, "", currentUserId)

            var terminalFailure = false
            val success = try {
                when (entry.type) {
                    "ai_transcript" -> {
                        val json = JSONObject(entry.payload)
                        messageRepository.sendAiTranscript(
                            conversationId = entry.conversationId,
                            userClientId = json.optString("userClientId"),
                            userText = json.optString("userText"),
                            replyClientId = json.optString("replyClientId"),
                            replyText = json.optString("replyText"),
                            personaId = json.optString("personaId", "hexagon"),
                            timeStr = entry.timeStr
                        )
                    }
                    "create_conversation" -> {
                        val json = JSONObject(entry.payload)
                        val pType = json.optString("p_type", "DIRECT")
                        val pRecipientId = json.optString("p_recipient_id", entry.recipientId)
                        val pTitle = json.optString("p_title", "")
                        val convId = conversationRepository.createOrGetConversationRemote(pType, pRecipientId, pTitle)
                        if (convId != null) {
                            val localChat = chatDao.getChatById(entry.chatId, currentUserId)
                            if (localChat != null && localChat.conversationId != convId) {
                                if (localChat.conversationId.isNotBlank()) {
                                    // Rebind BOTH the chat and its messages, or per-conversation
                                    // sync/read-receipts keep using the stale deterministic id.
                                    chatDao.updateChatConversationId(localChat.conversationId, convId, currentUserId)
                                    chatDao.updateMessagesConversationId(localChat.conversationId, convId, currentUserId)
                                } else {
                                    chatDao.updateChat(localChat.copy(conversationId = convId))
                                }
                            }
                            true
                        } else {
                            false
                        }
                    }
                    else -> {
                        val sendResult = messageRepository.sendRemoteMessage(
                            idempotencyKey = entry.idempotencyKey,
                            conversationId = entry.conversationId,
                            senderId = entry.senderId,
                            // Entries from older builds may carry a username in
                            // recipientId; the conversation id is authoritative.
                            recipientId = com.example.util.ConversationPeerResolver.resolvePeerUid(
                                entry.conversationId, currentUserId, entry.recipientId
                            ),
                            payloadBase64 = entry.payload,
                            signatureBase64 = entry.signature,
                            type = entry.type,
                            timeStr = entry.timeStr
                        )
                        if (sendResult is RemoteMessageSendResult.Failure && !sendResult.isRetryable) {
                            terminalFailure = true
                        }
                        sendResult is RemoteMessageSendResult.Success
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "Outbox delivery failed for key ${entry.idempotencyKey}")
                false
            }

            if (success) {
                chatDao.deleteOutboxByIdempotencyKey(entry.idempotencyKey, currentUserId)
                chatDao.updateMessageStatusMonotonicByIdempotencyKey(entry.idempotencyKey, "sent", currentUserId)
            } else {
                val newAttempts = entry.attempts + 1
                val newStatus = if (terminalFailure || newAttempts >= 20) "failed" else "pending"
                chatDao.updateOutboxAttempt(entry.id, newStatus, System.currentTimeMillis(), "Delivery attempt $newAttempts failed", currentUserId)
                // Roll the message status back out of "sending" so it doesn't hang there
                // between retries; "failed" marks the terminal state.
                if (newStatus == "failed") {
                    chatDao.updateMessageStatusByIdempotencyKey(entry.idempotencyKey, "error", currentUserId)
                } else {
                    chatDao.updateMessageStatusByIdempotencyKey(entry.idempotencyKey, "pending", currentUserId)
                }
            }
        }
    }
}
