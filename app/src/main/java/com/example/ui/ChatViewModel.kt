package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ConversationType
import com.example.data.database.ChatEntity
import com.example.data.database.ChatRepository
import com.example.data.database.MessageEntity
import com.example.data.database.getConversationType
import com.example.data.database.isAiAssistant
import com.example.data.database.isSavedMessages
import com.example.data.repository.ModerationError
import com.example.data.repository.ModerationRepository
import com.example.network.AiModelOption
import com.example.network.AiResult
import com.example.network.AiAssistantService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

sealed class AiUiError {
    data class RateLimited(val retryAfterSeconds: Long) : AiUiError()
    object Unauthorized : AiUiError()
    object FunctionNotFound : AiUiError()
    object DeploymentUnavailable : AiUiError()
    object ModelUnavailable : AiUiError()
    object ConfigurationError : AiUiError()
    data class InvalidRequest(val detail: String? = null) : AiUiError()
    object NetworkError : AiUiError()
    data class UpstreamError(val message: String) : AiUiError()
    data class Custom(val message: String) : AiUiError()

    fun getLocalizedMessage(strings: AppStrings): String {
        return when (this) {
            is RateLimited -> strings.aiRateLimited.replace("%d", "$retryAfterSeconds")
            is Unauthorized -> strings.aiUnauthorized
            is FunctionNotFound -> strings.aiFunctionNotFound
            is DeploymentUnavailable -> strings.aiDeploymentUnavailable
            is ModelUnavailable -> strings.aiModelUnavailable
            is ConfigurationError -> strings.aiConfigurationError
            is InvalidRequest -> detail?.takeIf { it.isNotBlank() }?.let { "${strings.aiInvalidRequest} ($it)" } ?: strings.aiInvalidRequest
            is NetworkError -> strings.aiNetworkError
            is UpstreamError -> message.ifBlank { strings.aiUnavailable }
            is Custom -> message
        }
    }
}

data class UnifiedSearchResults(
    val users: List<com.example.data.repository.UserRepository.UserSearchResult> = emptyList(),
    val chats: List<ChatEntity> = emptyList(),
    val messages: List<MessageEntity> = emptyList(),
    val isSearching: Boolean = false
)

class ChatViewModel @Inject constructor(
    private val repository: ChatRepository,
    private val aiAssistantService: AiAssistantService
) : ViewModel() {

    private companion object {
        const val MESSAGE_PAGE_SIZE = 50
        private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }

    /**
     * CODE-101: SettingsScreen used to construct its own ChatRepository/SyncManager,
     * leaking a second realtime connection. It now routes through the shared instance.
     */
    fun triggerCatchUpSync() {
        repository.syncManager.triggerCatchUpSync()
    }

    suspend fun createDirectConversation(peerId: String, title: String): Result<ChatEntity> =
        repository.getOrCreateDirectConversation(peerId, title)

    private val _selectedChatId = MutableStateFlow<Int?>(null)
    val selectedChatId: StateFlow<Int?> = _selectedChatId.asStateFlow()

    // R3 keyset pagination window: latest page anchored at its oldest loaded row.
    private class MessageWindowAnchor(val chatId: Int, val timestamp: Long, val id: Int)
    private data class MessageWindowSnapshot(
        val anchor: MessageWindowAnchor?,
        val ready: Boolean,
        val emptyChat: Boolean
    )
    private val _windowAnchor = MutableStateFlow<MessageWindowAnchor?>(null)
    private val _windowReady = MutableStateFlow(false)
    private val _windowEmpty = MutableStateFlow(false)
    private val _hasMoreMessages = MutableStateFlow(false)
    val hasMoreMessages: StateFlow<Boolean> = _hasMoreMessages.asStateFlow()
    private val _isLoadingOlderMessages = MutableStateFlow(false)
    val isLoadingOlderMessages: StateFlow<Boolean> = _isLoadingOlderMessages.asStateFlow()
    private val _loadOlderFailed = MutableStateFlow(false)
    val loadOlderFailed: StateFlow<Boolean> = _loadOlderFailed.asStateFlow()
    private var windowGeneration = 0L

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow(UnifiedSearchResults())
    val searchResults: StateFlow<UnifiedSearchResults> = _searchResults.asStateFlow()

    private var searchJob: Job? = null

    private val _pendingProfileConfirmation = MutableStateFlow<com.example.util.ProfileQrData?>(null)
    val pendingProfileConfirmation: StateFlow<com.example.util.ProfileQrData?> = _pendingProfileConfirmation.asStateFlow()

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    // Media/voice uploads run in the BACKGROUND: the text input must never be
    // frozen while a large video streams to the server (owner report 2026-11-15:
    // a stuck video upload locked typing in every chat).
    private val _mediaUploads = MutableStateFlow(0)
    val mediaUploads: StateFlow<Int> = _mediaUploads.asStateFlow()

    // Peer typing hints and AI "thinking" are tracked separately: an AI reply in
    // one chat must not overwrite or prematurely clear a peer's typing indicator
    // in another (and vice versa).
    private val _peerTypingChatId = MutableStateFlow<Int?>(null)
    private val _aiTypingChatId = MutableStateFlow<Int?>(null)
    val typingChatId: StateFlow<Int?> =
        kotlinx.coroutines.flow.combine(_peerTypingChatId, _aiTypingChatId) { peer, ai -> peer ?: ai }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // Single source of truth for dark/light is ThemeManager (persisted, shared with Settings).
    val isDarkTheme: StateFlow<Boolean> = com.example.ui.theme.ThemeManager.state
        .map { it.dark }
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.example.ui.theme.ThemeManager.state.value.dark)

    private val _selectedAiModel = MutableStateFlow(AiModelOption.DEFAULT)
    val selectedAiModel: StateFlow<AiModelOption> = _selectedAiModel.asStateFlow()

    private val _aiErrorState = MutableStateFlow<AiUiError?>(null)
    val aiErrorState: StateFlow<AiUiError?> = _aiErrorState.asStateFlow()

    // One-shot user-visible messages (forward/upload/delete results) for any chat,
    // not only the AI chat. tryEmit keeps viewModelScope non-suspending call sites simple.
    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private fun emitToast(message: String) {
        if (!_toastEvents.tryEmit(message)) {
            timber.log.Timber.w("Toast event dropped: $message")
        }
    }

    private val _viewingPeerProfile = MutableStateFlow<com.example.data.repository.UserRepository.PeerProfileInfo?>(null)
    val viewingPeerProfile: StateFlow<com.example.data.repository.UserRepository.PeerProfileInfo?> = _viewingPeerProfile.asStateFlow()

    // Block state for the peer currently on screen: the selected DIRECT chat or
    // the opened profile (both share this flow). null = unknown / not loaded yet,
    // true = blocked by me, false = not blocked.
    private val _peerBlocked = MutableStateFlow<Boolean?>(null)
    val peerBlocked: StateFlow<Boolean?> = _peerBlocked.asStateFlow()

    private val _moderationBusy = MutableStateFlow(false)
    val moderationBusy: StateFlow<Boolean> = _moderationBusy.asStateFlow()

    // Known blocked state per normalized peer UUID for chat-list menu labels.
    // Absent = unknown; the list refreshes it when a chat's long-press menu opens.
    private val _blockedPeerIds = MutableStateFlow<Set<String>>(emptySet())
    val blockedPeerIds: StateFlow<Set<String>> = _blockedPeerIds.asStateFlow()

    // Normalized peer UUID of the selected chat (null for groups/AI/saved/legacy chats).
    private val _selectedChatPeerId = MutableStateFlow<String?>(null)
    private val blockStatusInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val moderationRepository by lazy {
        ModerationRepository(repository.context)
    }

    /** Real avatar URLs for peers, shown in chat list, header and overlay. */
    val peerAvatars = com.example.data.PeerAvatarStore.urls

    private val _chatCreateError = MutableStateFlow<String?>(null)
    val chatCreateError: StateFlow<String?> = _chatCreateError.asStateFlow()

    fun dismissChatCreateError() {
        _chatCreateError.value = null
    }

    /** Owner request: avatars visible everywhere and immediately. Resolves the
     *  peer profile once and caches the URL for every UI surface.
     *  CODE-103: guard against re-running the 3-endpoint lookup for the same peer
     *  on every chats emission — in-flight requests are skipped and peers that
     *  resolved to no avatar are remembered for this process. */
    private val avatarRefreshInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val avatarRefreshResolvedEmpty = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun refreshPeerAvatars(chats: List<ChatEntity>, appContext: android.content.Context) {
        viewModelScope.launch {
            for (chat in chats.filter {
                !it.isSavedMessages && !it.isAiAssistant &&
                    it.getConversationType() != ConversationType.GROUP &&
                    it.recipientId.isNotBlank()
            }) {
                val peerId = chat.recipientId
                if (com.example.data.PeerAvatarStore.get(peerId) != null) continue
                if (peerId in avatarRefreshResolvedEmpty) continue
                if (!avatarRefreshInFlight.add(peerId)) continue
                try {
                    val profile = resolvePeerProfile(chat)
                    val avatar = profile?.avatarUrl?.takeIf { it.isNotBlank() }
                    if (avatar != null) {
                        com.example.data.PeerAvatarStore.put(appContext, peerId, avatar)
                    } else {
                        avatarRefreshResolvedEmpty.add(peerId)
                    }
                } finally {
                    avatarRefreshInFlight.remove(peerId)
                }
            }
        }
    }

    private suspend fun resolvePeerProfile(chat: ChatEntity): com.example.data.repository.UserRepository.PeerProfileInfo? {
        val peerId = chat.recipientId.ifBlank { chat.name }
        return repository.fetchPeerProfile(peerId)
            ?: repository.resolveUser(chat.name)?.first?.let { repository.fetchPeerProfile(it) }
            ?: repository.searchUsers(chat.name).firstOrNull()?.let { repository.fetchPeerProfile(it.userId) }
    }

    fun openPeerProfile(chat: ChatEntity) {
        // Groups have no single peer profile (recipientId is just the first member).
        if (chat.isSavedMessages || chat.isAiAssistant ||
            chat.getConversationType() == ConversationType.GROUP) return
        _peerBlocked.value = null
        viewModelScope.launch {
            val peerId = chat.recipientId.ifBlank { chat.name }
            val profile = repository.fetchPeerProfile(peerId)
                // Chats created before recipient ids existed carry only a display
                // name ("oo"): resolve it, then fall through to global search so a
                // partial match on username/display name still opens the profile.
                ?: repository.resolveUser(chat.name)?.first?.let { repository.fetchPeerProfile(it) }
                ?: repository.searchUsers(chat.name).firstOrNull()?.let {
                    repository.fetchPeerProfile(it.userId)
                }
            if (profile != null) {
                profile.avatarUrl?.let { url -> repository.context?.let { com.example.data.PeerAvatarStore.put(it, chat.recipientId, url) } }
                // S-2: out-of-band key verification code derived from both identity keys.
                // It must cover the key outbound messages are actually encrypted to:
                // outbound follows the served key (CryptoTrustPolicy.outboundKey), so a
                // silently swapped served key changes the code and makes an out-of-band
                // comparison with the peer fail instead of showing a false match.
                // Only show it for a UUID-confirmed peer (legacy name-resolved chats are skipped).
                val identityConfirmed = chat.recipientId.isNotBlank() && chat.recipientId == profile.id
                var keyChanged = false
                val safetyNumber: String? = if (!identityConfirmed) null else try {
                    val trusted = repository.userRepository.getTrustedUserPublicKey(profile.id)
                    keyChanged = trusted?.keyChanged == true
                    val peerKey = trusted?.key ?: trusted?.pinnedKey
                    if (peerKey == null) null
                    else com.example.crypto.SafetyNumber.compute(
                        com.example.crypto.E2ECryptoManager.getMyPublicKey(repository.getCurrentUserId()).encoded,
                        peerKey.encoded
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    keyChanged = false
                    null
                }
                _viewingPeerProfile.value = profile.copy(
                    safetyNumber = safetyNumber,
                    safetyNumberKeyChanged = keyChanged
                )
                // Bug fix: the profile must reflect an already-blocked peer.
                if (ModerationPeerUuidRegex.matches(profile.id)) {
                    moderationRepository.isBlockedByMe(profile.id).onSuccess { blocked ->
                        if (_viewingPeerProfile.value?.id == profile.id) {
                            _peerBlocked.value = blocked
                        }
                        cacheBlockState(profile.id, blocked)
                    }
                }
            } else {
                _chatCreateError.value = "Не удалось загрузить профиль. Проверьте соединение и попробуйте снова."
            }
        }
    }

    /** Unanswered calls leave a local chat entry (owner request 2026-11-14). */
    fun onCallEnded(peerUid: String, incoming: Boolean, answered: Boolean) {
        if (answered) return
        viewModelScope.launch {
            val isRussian = LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN
            repository.insertLocalCallEntry(peerUid, incoming, isRussian)
        }
    }

    private fun rejectAiChatDeletion() {
        _aiErrorState.value = AiUiError.Custom(
            if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                "Чат с ИИ удалить нельзя."
            else "The AI chat cannot be deleted."
        )
    }

    /** Review SEC-002: re-pin the peer key after explicit user acceptance. */
    fun acceptPeerKeys(chatId: Int, context: android.content.Context) {
        viewModelScope.launch {
            val chat = repository.getChatById(chatId) ?: return@launch
            val myUid = com.example.data.SecurePrefsManager.getUserId(context)
            // Chats created by older builds may store a username in recipientId;
            // resolve the crypto peer UID from the deterministic conversation id.
            val peerUid = com.example.util.ConversationPeerResolver.resolvePeerUid(
                chat.conversationId, myUid, chat.recipientId
            )
            if (peerUid.isBlank() || peerUid == "self" || peerUid.startsWith("ai_")) return@launch
            repository.acceptRotatedKeys(peerUid)
            repository.acceptRotatedStatusesForChat(chatId)
            repository.refreshAccount()
        }
    }

    fun dismissPeerProfile() {
        val closedPeerId = _viewingPeerProfile.value?.id
        _viewingPeerProfile.value = null
        val selectedPeerId = _selectedChatPeerId.value
        when {
            selectedPeerId == null -> _peerBlocked.value = null
            // The profile belonged to the open chat's peer: keep its loaded state.
            closedPeerId != null && selectedPeerId == moderationPeerKey(closedPeerId) -> Unit
            else -> {
                // Restore the open chat's own block state instead of leaking the profile's.
                _peerBlocked.value = null
                val selectedId = _selectedChatId.value
                if (selectedId != null) {
                    viewModelScope.launch { loadBlockStatusForSelectedChat(selectedId) }
                }
            }
        }
    }

    /**
     * Blocks the peer identified by [userId] (a profile UUID) for the signed-in user.
     * Updates [peerBlocked] and confirms via toast.
     */
    fun blockPeer(userId: String) {
        val target = userId.trim()
        val isRussian = isRussianUi()
        viewModelScope.launch { runBlockAction(target, isRussian) }
    }

    /** Unblocks the peer identified by [userId]. */
    fun unblockPeer(userId: String) {
        val target = userId.trim()
        val isRussian = isRussianUi()
        viewModelScope.launch { runUnblockAction(target, isRussian) }
    }

    /**
     * Refreshes the blocked state of a DIRECT chat peer (e.g. when its long-press
     * menu opens) so the menu can label the toggle correctly.
     */
    fun refreshBlockStatus(chat: ChatEntity) {
        val peerId = chat.moderationPeerIdOrNull() ?: return
        val key = moderationPeerKey(peerId)
        if (!blockStatusInFlight.add(key)) return
        viewModelScope.launch {
            try {
                moderationRepository.isBlockedByMe(peerId).onSuccess { blocked ->
                    cacheBlockState(peerId, blocked)
                    if (_selectedChatPeerId.value == key) {
                        _peerBlocked.value = blocked
                    }
                }
            } finally {
                blockStatusInFlight.remove(key)
            }
        }
    }

    /**
     * Block/unblock toggle for a chat row or its header menu. Uses the open
     * profile / selected chat state when known; otherwise asks the server so a
     * list action never flips the wrong state. Legacy chats that still carry a
     * username in recipientId are resolved to a UUID first.
     */
    fun toggleBlockPeer(chat: ChatEntity) {
        if (chat.isSavedMessages || chat.isAiAssistant || chat.getConversationType() != ConversationType.DIRECT) return
        val isRussian = isRussianUi()
        viewModelScope.launch {
            if (_moderationBusy.value) return@launch
            val peerId = resolveModerationPeerId(chat)
            if (peerId == null) {
                emitToast(if (isRussian) "Не удалось определить пользователя" else "Could not identify user")
                return@launch
            }
            val peerKey = moderationPeerKey(peerId)
            val viewingPeerId = _viewingPeerProfile.value?.id
            val currentlyBlocked = when {
                _selectedChatPeerId.value == peerKey || viewingPeerId?.equals(peerId, ignoreCase = true) == true ->
                    _peerBlocked.value ?: moderationRepository.isBlockedByMe(peerId).getOrNull()
                peerKey in _blockedPeerIds.value -> true
                else -> moderationRepository.isBlockedByMe(peerId).getOrNull()
            }
            if (currentlyBlocked == true) {
                runUnblockAction(peerId, isRussian)
            } else {
                runBlockAction(peerId, isRussian)
            }
        }
    }

    /**
     * Sends a report for [userId] with a whitelisted [reason] code, optional [details]
     * and an optional [messageId] of the reported message when the report came from
     * a message's long-press menu.
     */
    fun reportPeer(userId: String, reason: String, details: String, messageId: String? = null) {
        submitPeerReport(
            target = userId.trim(),
            reason = reason,
            details = details,
            messageId = messageId,
            isRussian = isRussianUi()
        )
    }

    /** Report from a chat row / header / message menu; resolves legacy peer ids first. */
    fun reportPeerForChat(chat: ChatEntity, reason: String, details: String, messageId: String? = null) {
        if (chat.isSavedMessages || chat.isAiAssistant || chat.getConversationType() != ConversationType.DIRECT) return
        val isRussian = isRussianUi()
        viewModelScope.launch {
            val peerId = resolveModerationPeerId(chat)
            if (peerId == null) {
                emitToast(if (isRussian) "Не удалось определить пользователя" else "Could not identify user")
                return@launch
            }
            submitPeerReport(peerId, reason, details, messageId, isRussian)
        }
    }

    private fun submitPeerReport(
        target: String,
        reason: String,
        details: String,
        messageId: String?,
        isRussian: Boolean
    ) {
        val cleanReason = reason.trim()
        val cleanDetails = details.trim()
        val cleanMessageId = messageId?.trim()?.takeIf { it.isNotEmpty() }
        viewModelScope.launch {
            performModerationAction(
                isRussian = isRussian,
                action = { moderationRepository.reportUser(target, cleanReason, cleanDetails, cleanMessageId) },
                onSuccess = { emitToast(if (isRussian) "Жалоба отправлена" else "Report sent") }
            )
        }
    }

    private suspend fun resolveModerationPeerId(chat: ChatEntity): String? {
        val candidate = chat.recipientId.ifBlank { chat.name }.trim().removePrefix("@")
        if (UUID_REGEX.matches(candidate)) return candidate
        // Older chats stored a username/display name in recipientId — resolve it to a UUID.
        return resolvePeerProfile(chat)?.id?.takeIf { UUID_REGEX.matches(it) }
    }

    private suspend fun loadBlockStatusForSelectedChat(chatId: Int?) {
        _selectedChatPeerId.value = null
        if (chatId == null) {
            _peerBlocked.value = null
            return
        }
        val peerId = repository.getChatById(chatId)?.moderationPeerIdOrNull()
        if (peerId == null) {
            _peerBlocked.value = null
            return
        }
        val key = moderationPeerKey(peerId)
        _selectedChatPeerId.value = key
        _peerBlocked.value = null
        moderationRepository.isBlockedByMe(peerId).onSuccess { blocked ->
            cacheBlockState(peerId, blocked)
            if (_selectedChatPeerId.value == key) {
                _peerBlocked.value = blocked
            }
        }
    }

    private suspend fun runBlockAction(peerId: String, isRussian: Boolean) {
        performModerationAction(
            isRussian = isRussian,
            action = { moderationRepository.blockUser(peerId) },
            onSuccess = {
                applyBlockState(peerId, blocked = true)
                emitToast(if (isRussian) "Пользователь заблокирован" else "User blocked")
            }
        )
    }

    private suspend fun runUnblockAction(peerId: String, isRussian: Boolean) {
        performModerationAction(
            isRussian = isRussian,
            action = { moderationRepository.unblockUser(peerId) },
            onSuccess = {
                applyBlockState(peerId, blocked = false)
                emitToast(if (isRussian) "Пользователь разблокирован" else "User unblocked")
            }
        )
    }

    /** Updates the chat-list cache and [peerBlocked] only when that peer is on screen. */
    private fun applyBlockState(peerId: String, blocked: Boolean) {
        cacheBlockState(peerId, blocked)
        val key = moderationPeerKey(peerId)
        val isSelectedPeer = _selectedChatPeerId.value == key
        val isViewingPeer = _viewingPeerProfile.value?.id?.equals(peerId, ignoreCase = true) == true
        if (isSelectedPeer || isViewingPeer) {
            _peerBlocked.value = blocked
        }
    }

    private fun cacheBlockState(peerId: String, blocked: Boolean) {
        val key = moderationPeerKey(peerId)
        _blockedPeerIds.update { current ->
            if (blocked) current + key else current - key
        }
    }

    private suspend fun performModerationAction(
        isRussian: Boolean,
        action: suspend () -> Result<Unit>,
        onSuccess: () -> Unit
    ) {
        if (_moderationBusy.value) return
        _moderationBusy.value = true
        try {
            action().fold(
                onSuccess = { onSuccess() },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    emitToast(moderationErrorMessage(error, isRussian))
                }
            )
        } finally {
            _moderationBusy.value = false
        }
    }

    private fun moderationErrorMessage(error: Throwable, isRussian: Boolean): String = when (error) {
        is ModerationError.InvalidUserId ->
            if (isRussian) "Некорректный пользователь" else "Invalid user"
        is ModerationError.InvalidTarget ->
            if (isRussian) "Это действие недоступно для этого пользователя"
            else "This action isn't available for this user"
        is ModerationError.InvalidReason ->
            if (isRussian) "Выберите причину жалобы" else "Choose a reason for the report"
        is ModerationError.NotSignedIn ->
            if (isRussian) "Войдите в аккаунт, чтобы продолжить" else "Sign in to continue"
        is ModerationError.NoConnection ->
            if (isRussian) "Нет соединения. Проверьте интернет и попробуйте снова."
            else "No connection. Check your internet and try again."
        is ModerationError.RateLimited ->
            if (isRussian) "Слишком много запросов. Попробуйте позже."
            else "Too many requests. Try again later."
        is ModerationError.AccessDenied ->
            if (isRussian) "Нет доступа к этому действию" else "You don't have access to this action"
        is ModerationError.ServerUnavailable ->
            if (isRussian) "Сервер временно недоступен. Попробуйте позже."
            else "Server is temporarily unavailable. Try again later."
        else ->
            if (isRussian) "Не удалось выполнить действие. Попробуйте ещё раз."
            else "Action failed. Please try again."
    }

    private fun isRussianUi(): Boolean =
        LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN

    fun dismissAiError() {
        _aiErrorState.value = null
    }

    // SECURITY: Thread-safe last send time using AtomicLong
    private val lastSendTimeNano = AtomicLong(0L)
    private val MIN_SEND_INTERVAL_MS = 300L

    init {
        // Restore the last selected AI persona (HexShard AI by default) so the
        // header/split messages do not snap back after every restart.
        AiModelOption.fromPersonaIdOrNull(repository.getSelectedAiPersona())?.let { saved ->
            _selectedAiModel.value = saved
        }
        viewModelScope.launch {
            repository.populateInitialDataIfNeeded()
        }
        // Covers every _selectedChatId assignment: resets the window and loads
        // only the newest page (R3 pagination) for the selected chat. It also
        // tells SyncManager which chat is on screen so other chats can show an
        // unread badge, and clears the badge of the chat being opened.
        viewModelScope.launch {
            _selectedChatId.collectLatest { id ->
                com.example.data.ActiveChatTracker.setActiveChat(id)
                if (id != null) {
                    try {
                        repository.clearUnreadCount(id)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Badge reset is best-effort; never break window init.
                    }
                }
                initializeMessageWindow(id)
                loadBlockStatusForSelectedChat(id)
            }
        }
        // Peer typing hints travel over the existing private call pair topic
        // (CallSignalingManager); show the same indicator used for AI replies for
        // a few seconds after each hint.
        viewModelScope.launch {
            com.example.calls.CallSignalingManager.typingEvents.collect { ev ->
                try {
                    val chat = repository.getChatByRecipientId(ev.fromUid) ?: return@collect
                    if (chat.isSavedMessages || chat.isAiAssistant) return@collect
                    _peerTypingChatId.value = chat.id
                    peerTypingClearJob?.cancel()
                    peerTypingClearJob = viewModelScope.launch {
                        kotlinx.coroutines.delay(4000L)
                        if (_peerTypingChatId.value == chat.id) _peerTypingChatId.value = null
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Ephemeral hint: never let a failure break the collector.
                }
            }
        }
        // Online heartbeats from peers on the same private pair topic: mirror into
        // the chat row (the list/header already render status == "online"); go
        // offline after 60s of silence (two missed 25s ticks).
        viewModelScope.launch {
            com.example.calls.CallSignalingManager.presenceEvents.collect { ev ->
                try {
                    val chat = repository.getChatByRecipientId(ev.fromUid) ?: return@collect
                    if (chat.isSavedMessages || chat.isAiAssistant) return@collect
                    if (chat.status != "online") repository.setChatStatus(chat.id, "online")
                    peerOfflineJobs.remove(chat.id)?.cancel()
                    val job = viewModelScope.launch {
                        kotlinx.coroutines.delay(60_000L)
                        if (peerOfflineJobs[chat.id] == coroutineContext[Job]) {
                            peerOfflineJobs.remove(chat.id)
                            repository.setChatStatus(chat.id, "offline")
                        }
                    }
                    peerOfflineJobs[chat.id] = job
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Ephemeral hint: never let a failure break the collector.
                }
            }
        }
    }

    private var peerTypingClearJob: Job? = null
    private val typingThrottle = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val peerOfflineJobs = java.util.concurrent.ConcurrentHashMap<Int, Job>()

    /**
     * Called on every composer text change. Throttled per chat (2.5s) and only
     * for DIRECT chats: sends an ephemeral typing hint to the peer over the
     * already joined private pair topic.
     */
    fun notifyTyping(chatId: Int) {
        val now = System.currentTimeMillis()
        val last = typingThrottle[chatId] ?: 0L
        if (now - last < 2500L) return
        typingThrottle[chatId] = now
        viewModelScope.launch {
            try {
                val chat = repository.getChatById(chatId) ?: return@launch
                if (chat.isSavedMessages || chat.isAiAssistant) return@launch
                if (chat.getConversationType() != com.example.data.ConversationType.DIRECT) return@launch
                val peer = cryptoPeerUid(chat)
                if (peer.isBlank() || peer == "self" || peer.startsWith("ai_") || peer == repository.getCurrentUserId()) return@launch
                com.example.calls.CallSignalingManager.sendTyping(peer)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort hint only.
            }
        }
    }

    fun onAccountChanged() {
        // Account switch / sign-out: drop ephemeral typing/presence state from
        // the previous account and cancel its timers.
        typingThrottle.clear()
        peerTypingClearJob?.cancel()
        peerTypingClearJob = null
        _peerTypingChatId.value = null
        _aiTypingChatId.value = null
        peerOfflineJobs.values.forEach { it.cancel() }
        peerOfflineJobs.clear()
        repository.refreshAccount()
        viewModelScope.launch {
            repository.populateInitialDataIfNeeded()
        }
    }

    /** Activity returned to foreground: re-arm realtime and catch up missed messages. */
    fun onAppForeground() {
        com.example.data.ActiveChatTracker.setForeground(true)
        // Announce "online" to watched peers right away (the 25s tick repeats it).
        com.example.calls.CallSignalingManager.broadcastPresence()
        try {
            repository.refreshAccount()
        } catch (_: Exception) {
            // Best-effort; realtime reconnect still runs on its own.
        }
        // Messages that arrived while the app was in the background counted the
        // currently open chat as unread; clear it now that it is on screen again.
        com.example.data.ActiveChatTracker.activeChatId?.let { activeId ->
            viewModelScope.launch {
                try {
                    repository.clearUnreadCount(activeId)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort.
                }
            }
        }
    }

    /** Activity left the screen: incoming messages now count as unread. */
    fun onAppBackground() {
        com.example.data.ActiveChatTracker.setForeground(false)
        // Nobody is "online" while the app is backgrounded: clear stale dots.
        viewModelScope.launch {
            try {
                repository.markAllOnlineOffline()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort.
            }
        }
    }

    fun ensureDefaultChats() {
        viewModelScope.launch {
            repository.populateInitialDataIfNeeded()
        }
    }

    val chats: StateFlow<List<ChatEntity>> = combine(
        repository.allChats,
        _searchQuery
    ) { chatList, query ->
        if (query.isBlank()) {
            chatList
        } else {
            chatList.filter {
                it.name.contains(query, ignoreCase = true) ||
                it.preview.contains(query, ignoreCase = true)
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val selectedChatMessages: StateFlow<List<MessageEntity>> = combine(
        _selectedChatId.flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else combine(_windowAnchor, _windowReady, _windowEmpty) { anchor, ready, empty ->
                MessageWindowSnapshot(anchor, ready, empty)
            }.flatMapLatest { snapshot ->
                when {
                    !snapshot.ready -> flowOf(emptyList())
                    snapshot.anchor != null && snapshot.anchor.chatId == id ->
                        repository.getMessagesFromAnchor(id, snapshot.anchor.timestamp, snapshot.anchor.id)
                    // Confirmed-empty chat: keep the live flow so the first sent/received
                    // message appears without re-entering (bounded to a brand-new chat).
                    snapshot.emptyChat -> repository.getMessagesForChat(id)
                    else -> flowOf(emptyList())
                }
            }
        },
        _selectedChatId,
        _selectedAiModel,
        repository.allChats
    ) { messages, chatId, aiModel, allChatsList ->
        if (chatId == null) return@combine emptyList()
        val chat = allChatsList.find { it.id == chatId }
        if (chat != null && chat.isAiAssistant) {
            // Filter strictly by personaId enum identifier, completely isolated
            val validMessages = messages.filter { it.text.isNotBlank() || it.isAttachment || it.audioUrl != null }
            validMessages.filter {
                resolvePersonaId(it) == aiModel.personaId
            }
        } else {
            messages
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    fun selectChat(id: Int) {
        // Opening a chat from search must leave the search filter: otherwise the
        // selected chat is missing from the filtered `chats` flow and the screen
        // bounces straight back to the list (compact layout).
        searchJob?.cancel()
        _searchQuery.value = ""
        _searchResults.value = UnifiedSearchResults()
        _selectedChatId.value = id
        viewModelScope.launch {
            repository.markAllAsRead(id)
        }
    }

    private suspend fun initializeMessageWindow(chatId: Int?) {
        val generation = ++windowGeneration
        _isLoadingOlderMessages.value = false
        _loadOlderFailed.value = false
        _windowReady.value = false
        _windowEmpty.value = false
        _hasMoreMessages.value = false
        if (chatId == null) {
            _windowAnchor.value = null
            return
        }
        _windowAnchor.value = null
        var success = false
        try {
            val fetched = repository.getLatestMessagesForChat(chatId, MESSAGE_PAGE_SIZE + 1)
            if (_selectedChatId.value != chatId || generation != windowGeneration) return
            val page = fetched.take(MESSAGE_PAGE_SIZE)
            _hasMoreMessages.value = fetched.size > MESSAGE_PAGE_SIZE
            val oldest = page.lastOrNull()
            _windowAnchor.value = oldest?.let { MessageWindowAnchor(chatId, it.timestamp, it.id) }
            _windowEmpty.value = oldest == null
            success = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            timber.log.Timber.w(e, "Failed to load initial message page")
            // A failed initial page read must not leave the chat permanently blank:
            // fall back to the live full-history flow instead of waiting for reopen.
            if (generation == windowGeneration && _selectedChatId.value == chatId) {
                _windowAnchor.value = null
                _windowEmpty.value = true
                success = true
            }
        } finally {
            // Generation guard: an A→B→A switch must not let the cancelled A load mark
            // the second A window ready with a stale/empty anchor.
            if (generation == windowGeneration && _selectedChatId.value == chatId && success) {
                _windowReady.value = true
            }
        }
    }

    /** Loads the next older page when the user taps "Load earlier"; [force] is the manual retry. */
    fun loadOlderMessages(force: Boolean = false) {
        val chatId = _selectedChatId.value ?: return
        val anchor = _windowAnchor.value
        if (anchor == null || anchor.chatId != chatId) return
        if (!_hasMoreMessages.value || _isLoadingOlderMessages.value) return
        if (!force && _loadOlderFailed.value) return
        val generation = windowGeneration
        _loadOlderFailed.value = false
        _isLoadingOlderMessages.value = true
        viewModelScope.launch {
            try {
                val fetched = repository.getMessagesBefore(
                    chatId = chatId,
                    beforeTimestamp = anchor.timestamp,
                    beforeId = anchor.id,
                    limit = MESSAGE_PAGE_SIZE + 1
                )
                if (_selectedChatId.value != chatId || generation != windowGeneration) return@launch
                val page = fetched.take(MESSAGE_PAGE_SIZE)
                _hasMoreMessages.value = fetched.size > MESSAGE_PAGE_SIZE
                val oldest = page.lastOrNull()
                if (oldest != null) {
                    _windowAnchor.value = MessageWindowAnchor(chatId, oldest.timestamp, oldest.id)
                } else {
                    _hasMoreMessages.value = false
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.w(e, "Failed to load older messages")
                if (generation == windowGeneration && _selectedChatId.value == chatId) {
                    _loadOlderFailed.value = true
                }
            } finally {
                if (generation == windowGeneration && _selectedChatId.value == chatId) {
                    _isLoadingOlderMessages.value = false
                }
            }
        }
    }

    fun deselectChat() {
        _selectedChatId.value = null
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = UnifiedSearchResults()
            return
        }

        searchJob = viewModelScope.launch {
            _searchResults.value = _searchResults.value.copy(isSearching = true)

            // CODE-112: debounce BEFORE any query. Local LIKE scans previously ran
            // on every keystroke; waiting 250 ms keeps only the last query per burst.
            delay(250)

            // Local searches
            val matchedChats = repository.searchChats(query)
            val matchedMessages = repository.searchMessages(query)

            _searchResults.value = _searchResults.value.copy(
                chats = matchedChats,
                messages = matchedMessages
            )

            // Remote user search
            val matchedUsers = try {
                repository.searchUsers(query)
            } catch (_: Exception) {
                emptyList()
            }

            _searchResults.value = UnifiedSearchResults(
                users = matchedUsers,
                chats = matchedChats,
                messages = matchedMessages,
                isSearching = false
            )
        }
    }

    fun openChatWithUser(user: com.example.data.repository.UserRepository.UserSearchResult) {
        _searchQuery.value = ""
        _searchResults.value = UnifiedSearchResults()
        viewModelScope.launch {
            val recipientId = user.userId.ifBlank { user.username }
            val name = user.displayName.ifBlank { user.username }
            val res = repository.getOrCreateDirectConversation(recipientId, name)
            res.onSuccess { chat ->
                _selectedChatId.value = chat.id
            }.onFailure { err ->
                timber.log.Timber.e(err, "Failed to open chat with user $recipientId")
            }
        }
    }

    fun toggleTheme() {
        com.example.ui.theme.ThemeManager.toggleDark()
    }

    fun toggleChatPin(chatId: Int) {
        viewModelScope.launch {
            repository.toggleChatPin(chatId)
        }
    }

    fun toggleChatMute(chatId: Int) {
        viewModelScope.launch {
            if (!repository.toggleChatMute(chatId)) {
                emitToast(
                    if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Не удалось изменить звук чата"
                    else "Could not change chat mute"
                )
            }
        }
    }

    fun toggleChatArchive(chatId: Int) {
        viewModelScope.launch {
            if (!repository.toggleChatArchive(chatId)) {
                emitToast(
                    if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Не удалось изменить архив чата"
                    else "Could not change chat archive"
                )
            }
        }
    }

    fun deleteChat(chatId: Int) {
        viewModelScope.launch {
            val chat = repository.getChatById(chatId)
            if (chat != null && chat.isAiAssistant) {
                // The AI assistant is a system chat: never deletable.
                rejectAiChatDeletion()
                return@launch
            }
            if (chat != null && chat.isSavedMessages) {
                // Repository silently keeps Saved Messages; tell the user instead of
                // clearing the selection as if the chat had been deleted.
                emitToast(
                    if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Чат «Избранное» удалить нельзя — можно только очистить сообщения."
                    else "Saved Messages cannot be deleted — only cleared."
                )
                return@launch
            }
            if (_selectedChatId.value == chatId) {
                _selectedChatId.value = null
            }
            repository.deleteChat(chatId)
        }
    }

    /** v1.7.0 deletion modes. Errors land in _aiErrorState's sibling — a generic UI toast flow. */
    fun deleteConversation(chatId: Int, mode: String, context: android.content.Context) {
        viewModelScope.launch {
            val chat = repository.getChatById(chatId) ?: return@launch
            if (chat.isAiAssistant && mode != "clear") {
                // The AI assistant is a system chat: deletion forbidden, clearing OK.
                rejectAiChatDeletion()
                return@launch
            }
            val ok = when (mode) {
                "me" -> repository.deleteConversationForMe(chat, context)
                "both" -> repository.deleteConversationForBoth(chat, context)
                "clear" -> repository.clearConversationMessages(chat, context)
                else -> false
            }
            if (!ok) {
                val message = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                    "Не удалось выполнить удаление на сервере. Проверь соединение."
                else "Server deletion failed. Check your connection."
                _aiErrorState.value = AiUiError.Custom(message)
                emitToast(message)
                return@launch
            }
            if (_selectedChatId.value == chatId) {
                _selectedChatId.value = null
            }
            repository.refreshAccount()
        }
    }

    /**
     * Peer UID for crypto/attachment/outbox flows: parsed from the deterministic
     * conversation id, never trusting a possibly stale chat.recipientId (older
     * builds stored usernames there — media downloads and sends broke silently).
     */
    private fun cryptoPeerUid(chat: com.example.data.database.ChatEntity): String {
        val fallback = chat.recipientId.ifEmpty { chat.name }
        return com.example.util.ConversationPeerResolver.resolvePeerUid(
            chat.conversationId, repository.getCurrentUserId(), fallback
        )
    }

    suspend fun downloadVoiceMessage(url: String, idempotencyKey: String = ""): ByteArray? {
        val cid = _selectedChatId.value ?: return null
        val chat = repository.getChatById(cid) ?: return null
        // Must never throw into a LaunchedEffect — that kills the whole process
        return try {
            repository.downloadVoiceMessage(url, cryptoPeerUid(chat), idempotencyKey)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            timber.log.Timber.e(e, "Voice download failed")
            null
        }
    }

    suspend fun downloadMediaMessage(url: String, idempotencyKey: String = ""): ByteArray? {
        val cid = _selectedChatId.value ?: return null
        val chat = repository.getChatById(cid) ?: return null
        // Must never throw into a LaunchedEffect — that kills the whole process
        return try {
            repository.downloadMediaMessage(url, cryptoPeerUid(chat), idempotencyKey)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            timber.log.Timber.e(e, "Media download failed")
            null
        }
    }

    fun sendMediaMessage(context: android.content.Context, uri: android.net.Uri, type: String) {
        val cid = _selectedChatId.value ?: return
        
        // SECURITY: Check throttle atomically
        if (!shouldAllowSend()) {
            showThrottleToast()
            timber.log.Timber.w("Media send throttled")
            return
        }

        // Media uploads run in the background: a large video must NEVER disable
        // the text input (it used to gate the shared _isSending flag, freezing
        // typing in EVERY chat until the upload finished or failed).
        _mediaUploads.value += 1
        viewModelScope.launch {
            try {
                // Repository lookup, NOT the search-filtered `chats` flow:
                // a chat hidden by an active search query must still be sendable
                val chat = repository.getChatById(cid) ?: return@launch
                val timeStr = getFormattedTime()
                val idempotencyKey = generateIdempotencyKey()

                val isSelfChat = chat.isSavedMessages
                val isAiChat = chat.isAiAssistant

                val imageBytes = if (isAiChat && type == "image") {
                    // CODE-102: decode/downscale/re-encode happens off the Main thread.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        compressImageForAi(context, uri)
                    }
                } else null
                val mimeType = if (isAiChat && imageBytes != null) "image/jpeg" else null
                if (isAiChat && type == "image" && imageBytes == null) {
                    _aiErrorState.value = AiUiError.Custom(
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                            "Не удалось обработать изображение для AI."
                        else "Failed to process the image for AI."
                    )
                    return@launch
                }

                // FIX (photos never uploaded): the upload's MIME gate requires a full type
                // like image/jpeg — the bare "image"/"video" flag was rejected silently.
                val mediaMime = context.contentResolver.getType(uri)
                    ?: if (type == "image") "image/jpeg" else "video/mp4"
                val audioUrl = repository.uploadMediaMessage(context, uri, cid, mediaMime, idempotencyKey, cryptoPeerUid(chat))
                if (audioUrl == null) {
                    val message = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Не удалось отправить файл. Проверьте подключение и попробуйте ещё раз."
                    else "Could not send the attachment. Check your connection and try again."
                    _aiErrorState.value = AiUiError.Custom(message)
                    emitToast(message)
                    return@launch
                }

                val msgId = repository.sendMessage(
                    chatId = cid,
                    sender = "me",
                    // Plain words, no emoji: the SansSerif typography renders emoji
                    // as tofu on some devices, and this text is stored/synced.
                    text = if (type == "image") {
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "Фото" else "Photo"
                    } else {
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "Видео" else "Video"
                    },
                    isMe = true,
                    isAttachment = false,
                    timeStr = timeStr,
                    status = if (isSelfChat || isAiChat) "delivered" else "sending",
                    type = type,
                    audioUrl = audioUrl,
                    duration = null,
                    recipientId = cryptoPeerUid(chat),
                    idempotencyKey = idempotencyKey,
                    personaId = if (isAiChat) _selectedAiModel.value.personaId else null
                )

                if (msgId != -1L) {
                    if (isSelfChat || isAiChat) {
                        repository.updateMessageStatus(msgId.toInt(), "delivered")
                    }
                    if (isAiChat && imageBytes != null) {
                        handleAiReply(
                            chatId = cid,
                            userMsg = "Пожалуйста, посмотри и детально опиши эту фотографию. Расскажи, что на ней изображено, распознай текст или детали.",
                            originalMsgId = msgId.toInt(),
                            imageBytes = imageBytes,
                            mimeType = mimeType
                        )
                    }
                }
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to send media message")
            } finally {
                _mediaUploads.value -= 1
            }
        }
    }

    fun sendVoiceMessage(file: java.io.File, duration: Int) {
        val cid = _selectedChatId.value ?: return
        
        if (!shouldAllowSend()) {
            showThrottleToast()
            timber.log.Timber.w("Voice send throttled")
            return
        }

        // Voice uploads are background work too — never freeze the text input.
        _mediaUploads.value += 1
        viewModelScope.launch {
            try {
                // Repository lookup, NOT the search-filtered `chats` flow
                val chat = repository.getChatById(cid) ?: return@launch
                val timeStr = getFormattedTime()
                val idempotencyKey = generateIdempotencyKey()

                val audioUrl = repository.uploadVoiceMessage(file, cid, idempotencyKey, cryptoPeerUid(chat))
                file.delete()

                if (audioUrl == null) {
                    return@launch
                }

                val isSelfChat = chat.isSavedMessages
                val isAiChat = chat.isAiAssistant

                val msgId = repository.sendMessage(
                    chatId = cid,
                    sender = "me",
                    text = if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "Голосовое сообщение" else "Voice message",
                    isMe = true,
                    isAttachment = false,
                    timeStr = timeStr,
                    status = if (isSelfChat || isAiChat) "delivered" else "sending",
                    type = "voice",
                    audioUrl = audioUrl,
                    duration = duration,
                    recipientId = cryptoPeerUid(chat),
                    idempotencyKey = idempotencyKey,
                    personaId = if (isAiChat) _selectedAiModel.value.personaId else null
                )

                if (msgId != -1L) {
                    if (isSelfChat || isAiChat) {
                        repository.updateMessageStatus(msgId.toInt(), "delivered")
                    }
                }
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to send voice message")
                file.delete()
            } finally {
                _mediaUploads.value -= 1
            }
        }
    }

    fun sendLocationMessage(context: android.content.Context, preset: com.example.util.LocationPayload? = null) {
        val cid = _selectedChatId.value ?: return
        if (!shouldAllowSend()) {
            showThrottleToast()
            return
        }

        viewModelScope.launch {
            try {
                // Repository lookup, NOT the search-filtered `chats` flow
                val chat = repository.getChatById(cid) ?: return@launch
                // Send exactly the coordinates the user confirmed in the dialog;
                // re-acquiring GPS here produced different/null coordinates.
                val locationData = preset ?: com.example.util.LocationHelper.getCurrentLocation(context)
                if (locationData == null) {
                    emitToast(
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                            "Не удалось определить геопозицию. Включите GPS и попробуйте снова."
                        else "Could not get your location. Turn on GPS and try again."
                    )
                    return@launch
                }
                val timeStr = getFormattedTime()
                val idempotencyKey = generateIdempotencyKey()
                val isSelfChat = chat.isSavedMessages
                val isAiChat = chat.isAiAssistant

                val msgId = repository.sendMessage(
                    chatId = cid,
                    sender = "me",
                    text = locationData.toJson(),
                    isMe = true,
                    isAttachment = false,
                    timeStr = timeStr,
                    status = if (isSelfChat || isAiChat) "delivered" else "sending",
                    type = "location",
                    audioUrl = null,
                    duration = null,
                    recipientId = cryptoPeerUid(chat),
                    idempotencyKey = idempotencyKey,
                    personaId = if (isAiChat) _selectedAiModel.value.personaId else null
                )
                if (msgId != -1L && (isSelfChat || isAiChat)) {
                    repository.updateMessageStatus(msgId.toInt(), "delivered")
                }
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to send location message")
            }
        }
    }

    private fun applicationContext(): android.content.Context {
        // ChatRepository carries the application context (Hilt-less VM wiring).
        return repository.context ?: throw IllegalStateException("ChatRepository context is null")
    }

    /** Silent throttle rejections confused the owner — make them visible. */
    private fun showThrottleToast() {
        try {
            val isRu = LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN
            android.widget.Toast.makeText(
                applicationContext(),
                if (isRu) "Слишком быстро — подожди секунду" else "Too fast — wait a second",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        } catch (e: Exception) {
            timber.log.Timber.w(e, "Throttle toast failed")
        }
    }

    fun uploadPushToken(appContext: android.content.Context) {
        com.google.firebase.messaging.FirebaseMessaging.getInstance().token
            .addOnCompleteListener { task ->
                if (!task.isSuccessful) return@addOnCompleteListener
                val scope = kotlinx.coroutines.CoroutineScope(
                    kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
                )
                scope.launch {
                    com.example.push.PushManager.uploadToken(appContext, task.result)
                }
            }
    }

    fun sendMessage(
        text: String,
        isAttachment: Boolean = false,
        replyTo: com.example.data.database.MessageEntity? = null
    ) {
        val cid = _selectedChatId.value ?: return
        val trimmed = text.trim()
        
        if (!isAttachment && !com.example.utils.InputValidator.isValidMessage(text)) {
            return
        }

        // SECURITY: Check throttle BEFORE anything else
        if (!shouldAllowSend()) {
            showThrottleToast()
            timber.log.Timber.w("Message send throttled")
            return
        }

        // SECURITY: Atomic check-then-set
        if (!_isSending.compareAndSet(expect = false, update = true)) {
            timber.log.Timber.w("Already sending message (concurrent attempt)")
            return
        }

        viewModelScope.launch {
            try {
                // Repository lookup, NOT the search-filtered `chats` flow
                val chat = repository.getChatById(cid) ?: run {
                    _isSending.value = false
                    return@launch
                }

                val timeStr = getFormattedTime()
                val recipientId = cryptoPeerUid(chat)
                val idempotencyKey = generateIdempotencyKey(cid, recipientId, trimmed)
                val isSelfChat = chat.isSavedMessages
                val isAiChat = chat.isAiAssistant
                val activeAi = _selectedAiModel.value
                val finalRecipientId = if (isAiChat) {
                    if (chat.recipientId.isNotBlank()) chat.recipientId
                    else if (activeAi.persona == com.example.data.AiPersona.HEXAGON) "ai_hexagon"
                    else "ai_ventaxis"
                } else recipientId

                // Reply metadata travels inside the E2EE envelope (never as a
                // plaintext quote prefix in the message text). AI transcripts are
                // plain text on the server, so replies there stay unsupported.
                val replyRef = replyTo
                    ?.takeIf { !isAiChat }
                    ?.let { ref ->
                        val preview = ref.text.take(200).ifBlank {
                            when (ref.type) {
                                "image" -> "[" + (if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "фото" else "photo") + "]"
                                "video" -> "[" + (if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "видео" else "video") + "]"
                                "voice" -> "[" + (if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "голосовое" else "voice") + "]"
                                else -> "[" + (if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "вложение" else "attachment") + "]"
                            }
                        }
                        com.example.util.MediaMessagePayload.ReplyRef(
                            id = ref.serverMessageId.ifBlank { ref.idempotencyKey },
                            sender = if (ref.isMe) "me" else ref.sender,
                            text = preview
                        )
                    }

                val msgId = repository.sendMessage(
                    chatId = cid,
                    sender = "me",
                    text = trimmed.ifBlank { "Attachment" },
                    isMe = true,
                    isAttachment = isAttachment,
                    timeStr = timeStr,
                    status = if (isSelfChat || isAiChat) "delivered" else "sending",
                    recipientId = finalRecipientId,
                    idempotencyKey = idempotencyKey,
                    personaId = if (isAiChat) activeAi.personaId else null,
                    reply = replyRef
                )
                
                _isSending.value = false
                if (msgId != -1L) {
                    // Content-free push ping: Firebase only learns "ping", the
                    // body travels end-to-end encrypted through Supabase.
                    if (!isSelfChat && !isAiChat && finalRecipientId.isNotBlank()) {
                        com.example.push.PushManager.sendPing(
                            context = applicationContext(),
                            recipientUid = finalRecipientId,
                            kind = "message",
                            fromName = chat.name
                        )
                    }
                    if (isSelfChat) {
                        repository.updateMessageStatus(msgId.toInt(), "delivered")
                    } else if (isAiChat) {
                        repository.updateMessageStatus(msgId.toInt(), "delivered")
                        handleAiReply(cid, trimmed, msgId.toInt())
                    }
                }

            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to send message")
            } finally {
                _isSending.value = false
            }
        }
    }

    // SECURITY: Throttle send operations
    private fun shouldAllowSend(): Boolean {
        val now = System.nanoTime()
        val last = lastSendTimeNano.get()
        val elapsed = (now - last) / 1_000_000 // Convert to milliseconds
        
        if (elapsed < MIN_SEND_INTERVAL_MS) {
            return false
        }
        
        // Update only if we haven't been updated since
        lastSendTimeNano.compareAndSet(last, now)
        return true
    }

    // SECURITY: Generate cryptographic idempotency key (32 random bytes, URL-safe Base64 without padding)
    private fun generateIdempotencyKey(
        chatId: Int = 0,
        recipientId: String = "me",
        content: String = ""
    ): String {
        val randomBytes = ByteArray(32)
        java.security.SecureRandom().nextBytes(randomBytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes)
    }

    fun logout(context: android.content.Context, onComplete: () -> Unit) {
        viewModelScope.launch {
            repository.logout(context)
            _selectedChatId.value = null
            onAccountChanged()
            onComplete()
        }
    }

    fun deleteAccount(
        context: android.content.Context,
        onSuccess: () -> Unit,
        onError: ((String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            when (val result = repository.deleteAccount(context)) {
                is com.example.network.supabase.DeleteAccountResult.Success -> {
                    _selectedChatId.value = null
                    onAccountChanged()
                    onSuccess()
                }
                is com.example.network.supabase.DeleteAccountResult.Error -> {
                    val isRussian = com.example.ui.LocalizationManager.currentLanguage.value == com.example.ui.AppLanguage.RUSSIAN
                    val errorMsg = if (isRussian) "Не удалось удалить аккаунт на сервере. Попробуйте еще раз." else "Failed to delete account on server. Please try again."
                    onError?.invoke(errorMsg)
                }
            }
        }
    }

    fun deleteAccount(context: android.content.Context, onComplete: () -> Unit) {
        deleteAccount(context, onSuccess = onComplete)
    }
    
    fun retryMessage(msgId: Int, chatId: Int, text: String) {
        viewModelScope.launch {
            val chat = repository.getChatById(chatId) ?: return@launch
            val isSelfChat = chat.isSavedMessages
            val isAiChat = chat.isAiAssistant
            if (isSelfChat) {
                repository.updateMessageStatus(msgId, "delivered")
            } else if (isAiChat) {
                repository.updateMessageStatus(msgId, "delivered")
                handleAiReply(chatId, text, msgId)
            } else {
                repository.retryMessage(msgId, chatId, text)
            }
        }
    }

    fun selectAiModel(model: AiModelOption) {
        _selectedAiModel.value = model
        repository.setSelectedAiPersona(model.personaId)
    }

    fun switchToAiChat(model: AiModelOption) {
        _selectedAiModel.value = model
        repository.setSelectedAiPersona(model.personaId)
    }

    fun deleteMessage(messageId: Int) {
        viewModelScope.launch {
            try {
                val ok = repository.deleteMessage(messageId)
                if (!ok) {
                    emitToast(
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                            "Не удалось удалить сообщение. Проверьте соединение и попробуйте снова."
                        else "Could not delete the message. Check your connection and try again."
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to delete message $messageId")
                emitToast(
                    if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Не удалось удалить сообщение"
                    else "Could not delete the message"
                )
            }
        }
    }

    fun editMessage(messageId: Int, newText: String) {
        viewModelScope.launch {
            try {
                repository.editMessage(messageId, newText)
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to edit message $messageId")
            }
        }
    }

    /** Hides every undecryptable row of the selected chat on this device. */
    fun hideUndecryptableMessages() {
        val chatId = _selectedChatId.value ?: return
        viewModelScope.launch {
            try {
                repository.hideUndecryptableMessages(chatId)
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to hide undecryptable messages")
            }
        }
    }

    /** Deletes every undecryptable row of the selected chat locally. */
    fun deleteUndecryptableMessages() {
        val chatId = _selectedChatId.value ?: return
        viewModelScope.launch {
            try {
                repository.deleteUndecryptableMessages(chatId)
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to delete undecryptable messages")
            }
        }
    }

    /** Deletes one message that is a decryption-failure marker: local only. */
    fun deleteUndecryptableMessage(messageId: Int) {
        viewModelScope.launch {
            try {
                val uid = repository.getCurrentUserId()
                if (uid.isNotBlank()) repository.deleteLocalMessage(messageId)
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to delete undecryptable message $messageId")
            }
        }
    }

    /**
     * Builds the local plain-text transcript of a chat for the SAF export flow.
     * The user picks the destination file in [ChatArea]; this only supplies text.
     */
    fun requestChatExport(chatId: Int, onReady: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val chat = repository.getChatById(chatId)
                val messages = repository.getAllMessagesForChat(chatId).filter { !it.hiddenForMe }
                val sb = StringBuilder()
                sb.appendLine("# ${chat?.name ?: "HexShard"} — HexShard")
                for (m in messages) {
                    val who = if (m.isMe) "me" else m.sender
                    val edited = if (m.editedAt > 0L) " (edited)" else ""
                    val forwarded = if (m.forwardedFrom.isNotBlank()) " [forwarded: ${m.forwardedFrom}]" else ""
                    val reply = if (m.replyToText.isNotBlank()) " ↪ ${m.replyToText.take(60)}" else ""
                    val body = if (com.example.util.TextSanitizer.looksLikeCiphertext(m.text)) {
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "Повреждённое сообщение" else "Corrupted message"
                    } else m.text
                    sb.appendLine("[${com.example.util.MessageTime.normalize(m.time)}] $who$edited$forwarded$reply: $body")
                }
                onReady(sb.toString())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Chat export failed for chat $chatId")
                emitToast(
                    if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Не удалось экспортировать чат" else "Could not export the chat"
                )
            }
        }
    }

    /** Explicit "mark as unread" from the chat list menu. */
    fun markChatUnread(chatId: Int) {
        viewModelScope.launch {
            try {
                repository.markChatUnread(chatId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to mark chat $chatId unread")
            }
        }
    }

    /** Local-only delete: hides the message on this device, server copy untouched. */
    fun deleteMessageForMe(messageId: Int) {
        viewModelScope.launch {
            try {
                repository.hideMessageForMe(messageId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to hide message $messageId locally")
            }
        }
    }

    /** Toggles the caller's reaction on a message; the aggregate updates via the RPC response. */
    fun toggleReaction(messageId: Int, emoji: String) {
        viewModelScope.launch {
            try {
                val ok = repository.toggleMessageReaction(messageId, emoji)
                if (!ok) {
                    emitToast(
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                            "Не удалось поставить реакцию"
                        else "Could not react to the message"
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to toggle reaction on message $messageId")
            }
        }
    }

    fun forwardMessage(targetChatId: Int, message: com.example.data.database.MessageEntity) {
        viewModelScope.launch {
            try {
                val targetChat = repository.getChatById(targetChatId) ?: return@launch
                val timeStr = getFormattedTime()
                val idempotencyKey = generateIdempotencyKey()
                val targetRecipient = cryptoPeerUid(targetChat)
                // Attribution: forwarded copies carry the original author's display
                // name. Own messages use the profile name (never the sender-relative
                // "you", which the recipient would read as themselves).
                val originChat = repository.getChatById(message.chatId)
                val forwardedFrom = if (message.isMe) {
                    val ctx = applicationContext()
                    com.example.data.SecurePrefsManager.getDisplayName(ctx).trim()
                        .ifBlank { com.example.data.SecurePrefsManager.getUsername(ctx).trim() }
                        .ifBlank { if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN) "Вы" else "You" }
                } else {
                    originChat?.name?.takeIf { it.isNotBlank() } ?: message.sender
                }

                var audioUrl = message.audioUrl
                var duration = message.duration

                // Media re-encryption: the stored file is encrypted for the ORIGINAL chat's
                // key material with the ORIGINAL idempotency key. A forwarded copy must be
                // downloaded, decrypted and re-encrypted for the target chat, or neither the
                // recipient nor the sender will ever be able to decrypt it.
                val isMediaType = (message.type == "image" || message.type == "video" || message.type == "voice") &&
                        !message.audioUrl.isNullOrBlank()
                if (isMediaType) {
                    val sourceChat = repository.getChatById(message.chatId)
                    val sourcePeer = sourceChat?.let { cryptoPeerUid(it) } ?: run {
                        timber.log.Timber.w("Forward aborted: source chat ${message.chatId} not found")
                        return@launch
                    }
                    val bytes = if (message.type == "voice") {
                        repository.downloadVoiceMessage(message.audioUrl!!, sourcePeer, message.idempotencyKey)
                    } else {
                        repository.downloadMediaMessage(message.audioUrl!!, sourcePeer, message.idempotencyKey)
                    }
                    if (bytes == null) {
                        timber.log.Timber.w("Forward aborted: could not decrypt original media ${message.idempotencyKey}")
                        emitToast(
                            if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                                "Не удалось переслать файл" else "Could not forward the file"
                        )
                        return@launch
                    }
                    audioUrl = if (message.type == "voice") {
                        repository.uploadVoiceMessageBytes(bytes, targetChatId, idempotencyKey, targetRecipient)
                    } else {
                        val mime = com.example.data.repository.AttachmentRepository.sniffMimeType(bytes, message.type)
                        repository.uploadAttachmentData(bytes, targetChatId, mime, idempotencyKey, targetRecipient)
                    }
                    if (audioUrl == null) {
                        timber.log.Timber.w("Forward aborted: re-upload failed for ${message.idempotencyKey}")
                        emitToast(
                            if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                                "Не удалось переслать файл" else "Could not forward the file"
                        )
                        return@launch
                    }
                }

                val forwardedId = repository.sendMessage(
                    chatId = targetChatId,
                    sender = "me",
                    text = message.text,
                    isMe = true,
                    isAttachment = message.isAttachment,
                    timeStr = timeStr,
                    status = "sending",
                    type = message.type,
                    audioUrl = audioUrl,
                    duration = duration,
                    recipientId = targetRecipient,
                    idempotencyKey = idempotencyKey,
                    forwardedFrom = forwardedFrom
                )
                if (forwardedId == -1L) {
                    emitToast(
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                            "Не удалось переслать сообщение" else "Could not forward the message"
                    )
                } else {
                    emitToast(
                        if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                            "Переслано: ${targetChat.name}" else "Forwarded: ${targetChat.name}"
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Forward failed")
                emitToast(
                    if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Не удалось переслать сообщение" else "Could not forward the message"
                )
            }
        }
    }

    private fun handleAiReply(
        chatId: Int,
        userMsg: String,
        originalMsgId: Int,
        imageBytes: ByteArray? = null,
        mimeType: String? = null
    ) {
        viewModelScope.launch {
            delay(150)
            repository.updateMessageStatus(originalMsgId, "read")
            _aiTypingChatId.value = chatId

            val modelOption = _selectedAiModel.value
            val activePersonaId = modelOption.personaId

            try {
                // Retrieve conversation history strictly for this active persona
                val pastMessages = repository.getMessagesForChat(chatId).first()
                    .filter { msg ->
                        !msg.isAttachment && msg.text.isNotBlank() && msg.id != originalMsgId &&
                        resolvePersonaId(msg) == activePersonaId
                    }
                    .takeLast(10)

                val history = pastMessages.map { msg ->
                    Pair(if (msg.isMe) "user" else "model", msg.text)
                }

                // Guard with a generous timeout: the server may run web search (6s) plus
                // a multi-model fallback chain (up to ~66s worst case)
                val result = kotlinx.coroutines.withTimeoutOrNull(90000L) {
                    aiAssistantService.requestAssistant(
                        prompt = userMsg,
                        imageBytes = imageBytes,
                        imageMimeType = mimeType,
                        history = history,
                        modelOption = modelOption
                    )
                }

                val originalMsg = repository.getMessageById(originalMsgId)
                val userClientId = originalMsg?.idempotencyKey?.ifBlank { originalMsgId.toString() } ?: originalMsgId.toString()
                val userOriginalText = originalMsg?.text ?: userMsg

                when (result) {
                    is AiResult.Success -> {
                        _aiErrorState.value = null
                        val replyTime = getFormattedTime()
                        val replyKey = generateIdempotencyKey()
                        repository.sendMessage(
                            chatId = chatId,
                            sender = modelOption.displayName,
                            text = result.reply,
                            isMe = false,
                            isAttachment = false,
                            timeStr = replyTime,
                            status = "delivered",
                            recipientId = "ai_$activePersonaId",
                            idempotencyKey = replyKey,
                            personaId = activePersonaId
                        )
                        persistAiTranscript(
                            userClientId = userClientId,
                            userText = userOriginalText,
                            replyClientId = replyKey,
                            replyText = result.reply,
                            personaId = activePersonaId,
                            timeStr = replyTime,
                            localMessageId = originalMsgId,
                            chatId = chatId
                        )
                    }
                    is AiResult.RateLimited -> {
                        _aiErrorState.value = AiUiError.RateLimited(result.retryAfterSeconds)
                    }
                    is AiResult.Error -> {
                        _aiErrorState.value = AiUiError.Custom(result.message)
                    }
                    is AiResult.Unauthorized -> {
                        _aiErrorState.value = AiUiError.Unauthorized
                    }
                    is AiResult.ModelUnavailable -> {
                        _aiErrorState.value = AiUiError.ModelUnavailable
                    }
                    is AiResult.DeploymentUnavailable -> {
                        _aiErrorState.value = AiUiError.DeploymentUnavailable
                    }
                    is AiResult.ConfigurationError -> {
                        _aiErrorState.value = AiUiError.ConfigurationError
                    }
                    is AiResult.FunctionNotFound -> {
                        _aiErrorState.value = AiUiError.FunctionNotFound
                    }
                    is AiResult.InvalidRequest -> {
                        _aiErrorState.value = AiUiError.InvalidRequest(result.detail)
                    }
                    is AiResult.NetworkError -> {
                        _aiErrorState.value = AiUiError.NetworkError
                    }
                    is AiResult.UpstreamError -> {
                        _aiErrorState.value = AiUiError.UpstreamError(result.message)
                    }
                    is AiResult.Loading -> {
                        // In progress
                    }
                    null -> {
                        _aiErrorState.value = AiUiError.Custom("AI Assistant request timed out")
                    }
                }
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Error during handleAiReply")
                _aiErrorState.value = AiUiError.Custom(e.message ?: "Failed to process AI response")
            } finally {
                if (_aiTypingChatId.value == chatId) _aiTypingChatId.value = null
            }
        }
    }

    private suspend fun persistAiTranscript(
        userClientId: String,
        userText: String,
        replyClientId: String,
        replyText: String,
        personaId: String,
        timeStr: String,
        localMessageId: Int,
        chatId: Int
    ) {
        val currentUserId = repository.getCurrentUserId()
        if (currentUserId.isBlank()) return
        val aiConvId = "ai_$currentUserId"

        val sentOk = repository.sendAiTranscript(
            conversationId = aiConvId,
            userClientId = userClientId,
            userText = userText,
            replyClientId = replyClientId,
            replyText = replyText,
            personaId = personaId,
            timeStr = timeStr
        )

        if (!sentOk) {
            val payloadObj = org.json.JSONObject().apply {
                put("userClientId", userClientId)
                put("userText", userText)
                put("replyClientId", replyClientId)
                put("replyText", replyText)
                put("personaId", personaId)
            }
            val outboxEntry = com.example.data.database.OutboxEntity(
                accountId = currentUserId,
                localMessageId = localMessageId,
                chatId = chatId,
                conversationId = aiConvId,
                idempotencyKey = replyClientId,
                senderId = currentUserId,
                recipientId = "ai_$personaId",
                payload = payloadObj.toString(),
                signature = "",
                type = "ai_transcript",
                timeStr = timeStr,
                attempts = 0,
                status = "pending",
                createdAt = System.currentTimeMillis()
            )
            repository.insertOutbox(outboxEntry)
        }
    }

    fun createNewChat(name: String, initials: String) {
        viewModelScope.launch {
            val trimmed = name.trim()
            if (trimmed.isBlank()) return@launch

            val isHexagon = trimmed.equals("Hexagon", ignoreCase = true) || trimmed.equals("Hexagon AI", ignoreCase = true)
            val isVentaxis = trimmed.equals("Ventaxis", ignoreCase = true) || trimmed.equals("Ventaxis AI", ignoreCase = true)
            val isHexShard = trimmed.equals("HexShard", ignoreCase = true) || trimmed.equals("HexShard AI", ignoreCase = true)
            val isAi = isHexagon || isVentaxis || isHexShard || trimmed.equals("AI", ignoreCase = true) || trimmed.equals("AI Assistant", ignoreCase = true)

            if (isAi) {
                if (isVentaxis) {
                    _selectedAiModel.value = AiModelOption.VENTAXIS
                } else {
                    _selectedAiModel.value = AiModelOption.HEXAGON
                }
                val aiChat = repository.getChatByRecipientId("ai_hexagon") ?: repository.getChatByRecipientId("ai_assistant")
                if (aiChat != null) {
                    _selectedChatId.value = aiChat.id
                }
                return@launch
            }

            val resolved = repository.resolveUser(trimmed)
            // No local fake contacts: if the name/number does not resolve to a real
            // account, the "+" flow fails loudly instead of inventing a user.
            val searchList = try { repository.searchUsers(trimmed) } catch (_: Exception) { emptyList() }
            val match = searchList.firstOrNull {
                it.username.equals(trimmed.removePrefix("@"), ignoreCase = true) ||
                it.displayName.equals(trimmed, ignoreCase = true) ||
                (it.virtualNumber != null && it.virtualNumber.contains(trimmed.filter { c -> c.isDigit() }))
            }
            val finalRecipientId = resolved?.first ?: match?.userId
            val finalName = resolved?.second
                ?: match?.displayName?.ifBlank { match.username }
                ?: match?.username
                ?: trimmed
            if (finalRecipientId.isNullOrBlank() || finalRecipientId == trimmed) {
                _aiErrorState.value = AiUiError.Custom(
                    if (LocalizationManager.currentLanguage.value == AppLanguage.RUSSIAN)
                        "Пользователь «$trimmed» не найден. Ищи по юзернейму или номеру +999 в поиске."
                    else "User \"$trimmed\" not found. Search by username or +999 number."
                )
                return@launch
            }

            val res = repository.getOrCreateDirectConversation(finalRecipientId, finalName)
            res.onSuccess { chat ->
                _selectedChatId.value = chat.id
            }.onFailure { err ->
                timber.log.Timber.e(err, "Failed to create direct conversation for $finalRecipientId")
            }
        }
    }

    fun importContactFromQr(profile: com.example.util.ProfileQrData, onComplete: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            try {
                if (profile.userId.isNotBlank() && profile.publicKey.isNotBlank()) {
                    repository.registerVerifiedPeerKey(profile.userId, profile.publicKey)
                }
                val finalName = profile.displayName.ifBlank { profile.hexNumber.ifBlank { profile.userId } }
                val res = repository.getOrCreateDirectConversation(profile.userId, finalName)
                res.onSuccess { chat ->
                    _selectedChatId.value = chat.id
                    onComplete(true)
                }.onFailure { err ->
                    timber.log.Timber.e(err, "Failed to import contact from QR")
                    onComplete(false)
                }
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to import contact from QR")
                onComplete(false)
            }
        }
    }

    fun resolveAndImportQrToken(token: String, onComplete: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            try {
                val profile = repository.resolveProfileShareToken(token)
                if (profile == null) {
                    onComplete(false, "Token expired or invalid")
                    return@launch
                }
                if (profile.publicKey.isNotBlank()) {
                    repository.registerVerifiedPeerKey(profile.userId, profile.publicKey)
                }
                val finalName = profile.username.ifBlank { profile.hexNumber.ifBlank { profile.userId } }
                val res = repository.getOrCreateDirectConversation(profile.userId, finalName)
                res.onSuccess { chat ->
                    _selectedChatId.value = chat.id
                    onComplete(true, null)
                }.onFailure { err ->
                    onComplete(false, err.localizedMessage)
                }
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to resolve QR token")
                onComplete(false, e.localizedMessage)
            }
        }
    }

    fun handleIncomingDeepLink(token: String) {
        viewModelScope.launch {
            try {
                val profile = repository.resolveProfileShareToken(token)
                if (profile != null) {
                    _pendingProfileConfirmation.value = profile
                }
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to handle incoming deep link token")
            }
        }
    }

    fun confirmAddContact(profile: com.example.util.ProfileQrData, onComplete: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            try {
                if (profile.publicKey.isNotBlank()) {
                    repository.registerVerifiedPeerKey(profile.userId, profile.publicKey)
                }
                val finalName = profile.username.ifBlank { profile.hexNumber.ifBlank { profile.userId } }
                val res = repository.getOrCreateDirectConversation(profile.userId, finalName)
                res.onSuccess { chat ->
                    _selectedChatId.value = chat.id
                    _pendingProfileConfirmation.value = null
                    onComplete(true)
                }.onFailure { err ->
                    timber.log.Timber.e(err, "Failed to confirm add contact")
                    _pendingProfileConfirmation.value = null
                    onComplete(false)
                }
            } catch (e: Exception) {
                timber.log.Timber.e(e, "Failed to confirm add contact")
                _pendingProfileConfirmation.value = null
                onComplete(false)
            }
        }
    }

    fun dismissPendingProfileConfirmation() {
        _pendingProfileConfirmation.value = null
    }

    /**
     * Decodes, downscales (max 1280 px) and JPEG-re-encodes an image for the AI vision
     * request. Uncapped camera photos (4-11 MB base64) were rejected by the functions
     * gateway before the edge function ever ran — the user saw a generic "Invalid AI
     * request". Re-encoding also normalizes HEIC (default camera format) to JPEG.
     * Returns null when the image cannot be decoded at all.
     */
    private fun compressImageForAi(context: android.content.Context, uri: android.net.Uri): ByteArray? {
        return try {
            val source = android.graphics.BitmapFactory.decodeStream(context.contentResolver.openInputStream(uri))
                ?: return null
            val maxDim = 1280
            val scale = minOf(1f, maxDim.toFloat() / maxOf(source.width, source.height))
            val bitmap = if (scale < 1f) {
                android.graphics.Bitmap.createScaledBitmap(
                    source,
                    (source.width * scale).toInt().coerceAtLeast(1),
                    (source.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                source
            }
            var quality = 85
            var bytes: ByteArray
            do {
                val out = java.io.ByteArrayOutputStream()
                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, out)
                bytes = out.toByteArray()
                quality -= 15
            } while (bytes.size > 900_000 && quality > 30)
            if (bitmap !== source) bitmap.recycle()
            bytes
        } catch (e: Exception) {
            timber.log.Timber.w(e, "compressImageForAi failed")
            null
        }
    }

    private fun resolvePersonaId(msg: MessageEntity): String {
        msg.personaId?.let { return it.lowercase() }
        val sender = msg.sender
        if (sender.contains("Ventaxis", ignoreCase = true)) return "ventaxis"
        if (sender.contains("Hexagon", ignoreCase = true) || sender.contains("HexShard", ignoreCase = true)) return "hexagon"
        val text = msg.text
        if (text.contains("Ventaxis", ignoreCase = true)) return "ventaxis"
        if (text.contains("Hexagon", ignoreCase = true) || text.contains("HexShard", ignoreCase = true)) return "hexagon"
        return "hexagon"
    }

    private fun getFormattedTime(): String = com.example.util.MessageTime.now()
}
