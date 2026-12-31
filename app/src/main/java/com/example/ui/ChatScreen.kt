package com.example.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.example.ui.theme.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ConversationType
import com.example.data.database.ChatEntity
import com.example.data.database.MessageEntity
import com.example.data.database.getConversationType
import com.example.data.database.isAiAssistant
import com.example.data.database.isSavedMessages
import androidx.compose.ui.platform.LocalContext
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Screen-level palette aliases. Single source of truth is ui/theme/Color.kt;
// these are composable getters resolved against the active theme palette.
val SpotifyGreen: Color @Composable get() = com.example.ui.theme.HexShardTeal
val SpotifyGreenHover: Color @Composable get() = com.example.ui.theme.HexShardTealHover

// Dark Theme Colors
val DarkBg: Color @Composable get() = com.example.ui.theme.HexDarkBg
val DarkBgSurface: Color @Composable get() = com.example.ui.theme.HexDarkSurface
val DarkBgActive: Color @Composable get() = com.example.ui.theme.HexDarkSurfaceHover
val DarkBorder: Color @Composable get() = com.example.ui.theme.HexDarkBorder
val DarkTxtMain: Color @Composable get() = com.example.ui.theme.HexTextPrimary
val DarkTxtSec: Color @Composable get() = com.example.ui.theme.HexTextSecondary
val DarkBubbleMe: Color @Composable get() = com.example.ui.theme.HexDarkBubbleMe
val DarkBubbleOther: Color @Composable get() = com.example.ui.theme.HexDarkBubbleOther

// Light Theme Colors
val LightBg: Color @Composable get() = com.example.ui.theme.HexLightBg
val LightBgSurface: Color @Composable get() = com.example.ui.theme.HexLightSurface
val LightBgActive: Color @Composable get() = com.example.ui.theme.HexLightSurfaceHover
val LightBorder: Color @Composable get() = com.example.ui.theme.HexLightBorder
val LightTxtMain: Color @Composable get() = com.example.ui.theme.HexLightTextPrimary
val LightTxtSec: Color @Composable get() = com.example.ui.theme.HexLightTextSecondary
val LightBubbleMe: Color @Composable get() = com.example.ui.theme.HexLightBubbleMe
val LightBubbleOther: Color @Composable get() = com.example.ui.theme.HexLightBubbleOther

val DangerColor: Color @Composable get() = com.example.ui.theme.HexDanger

@Composable
fun HexShardApp(viewModel: ChatViewModel, onNavigateToSettings: () -> Unit = {}) {
    val isDark by viewModel.isDarkTheme.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current

    var showMissingHexShardDialog by remember { mutableStateOf(false) }
    var showClaimHexShardDialog by remember { mutableStateOf(false) }
    val currentUserId = remember { com.example.data.SecurePrefsManager.getUserId(context) }
    var currentVirtualNumber by remember {
        mutableStateOf(com.example.data.SecurePrefsManager.getPrivateVirtualNumber(context, currentUserId))
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        viewModel.onAccountChanged()
        // A token fetched before login was only stored as pending; entering the
        // authenticated app must retry the upload so pushes work on first sign-in.
        viewModel.uploadPushToken(context.applicationContext)
        val uid = com.example.data.SecurePrefsManager.getUserId(context)
        val token = com.example.data.SecurePrefsManager.getSupabaseAccessToken(context)
        if (uid.isNotBlank() && token.isNotBlank()) {
            when (val state = com.example.network.supabase.VirtualNumberService.loadActiveVirtualNumber(uid, token, context)) {
                is com.example.network.supabase.ActiveVirtualNumberState.Active -> {
                    currentVirtualNumber = state.formatted
                }
                is com.example.network.supabase.ActiveVirtualNumberState.NoActiveNumber -> {
                    currentVirtualNumber = ""
                    val dismissed = com.example.data.SecurePrefsManager.isHexShardPromptDismissed(context, uid)
                    if (!dismissed) {
                        showMissingHexShardDialog = true
                    }
                }
                is com.example.network.supabase.ActiveVirtualNumberState.TemporaryError -> {
                    // Do NOT show missing dialog on temporary server / network error!
                    timber.log.Timber.d("Active virtual number query temporary error: ${state.message}")
                }
            }
        }
    }
    
    // Choose active palette
    val bg = if (isDark) DarkBg else LightBg
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain

    // NOTE: onAccountChanged() runs once per screen entry from the LaunchedEffect
    // above (with virtual-number state); a duplicate call here previously caused
    // two parallel startup sync passes and realtime restarts (CODE-104).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.example.data.PeerAvatarStore.init(context)
    }

    // System back must navigate up (close the open chat first), not exit the app.
    val selectedIdForBack by viewModel.selectedChatId.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(enabled = selectedIdForBack != null) {
        viewModel.deselectChat()
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = bg
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            val isWide = maxWidth > 640.dp
            
            val chats by viewModel.chats.collectAsStateWithLifecycle()
            androidx.compose.runtime.LaunchedEffect(chats) {
                viewModel.refreshPeerAvatars(chats, context)
            }
            val selectedId by viewModel.selectedChatId.collectAsStateWithLifecycle()
            var wallpaperRefresh by remember { mutableIntStateOf(0) }
            val activeWallpaperChat = chats.find { it.id == selectedId }
            val activeWallpaper = remember(activeWallpaperChat?.id, wallpaperRefresh) {
                activeWallpaperChat?.let { com.example.data.ChatWallpaperStore.path(context, currentUserId, it.conversationId) }
            }
            val messages by viewModel.selectedChatMessages.collectAsStateWithLifecycle()
            val hasMoreMessages by viewModel.hasMoreMessages.collectAsStateWithLifecycle()
            val isLoadingOlderMessages by viewModel.isLoadingOlderMessages.collectAsStateWithLifecycle()
            val loadOlderFailed by viewModel.loadOlderFailed.collectAsStateWithLifecycle()
            val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
            val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
            val isSending by viewModel.isSending.collectAsStateWithLifecycle()
            val mediaUploading by viewModel.mediaUploads.collectAsStateWithLifecycle()
            val typingChatId by viewModel.typingChatId.collectAsStateWithLifecycle()
            val selectedAiModel by viewModel.selectedAiModel.collectAsStateWithLifecycle()
            val aiErrorState by viewModel.aiErrorState.collectAsStateWithLifecycle()
            val viewingPeerProfile by viewModel.viewingPeerProfile.collectAsStateWithLifecycle()
            val peerBlocked by viewModel.peerBlocked.collectAsStateWithLifecycle()
            val blockedPeerIds by viewModel.blockedPeerIds.collectAsStateWithLifecycle()
            val moderationBusy by viewModel.moderationBusy.collectAsStateWithLifecycle()
            viewingPeerProfile?.let { profile ->
                PeerProfileDialog(
                    profile = profile,
                    isDark = isDark,
                    onDismiss = { viewModel.dismissPeerProfile() },
                    isBlocked = peerBlocked == true,
                    isModerationBusy = moderationBusy,
                    onToggleBlock = {
                        if (peerBlocked == true) viewModel.unblockPeer(profile.id)
                        else viewModel.blockPeer(profile.id)
                    },
                    onReport = { reason, details -> viewModel.reportPeer(profile.id, reason, details) }
                )
            }

            if (isWide) {
                // Expanded / Tablet Canonical Layout (List-Detail in row)
                Row(modifier = Modifier.fillMaxSize()) {
                    SidebarPanel(
                        modifier = Modifier.width(360.dp).fillMaxHeight().navigationBarsPadding(),
                        chats = chats,
                        selectedId = selectedId,
                        searchQuery = searchQuery,
                        searchResults = searchResults,
                        typingChatId = typingChatId,
                        isDark = isDark,
                        virtualNumber = currentVirtualNumber,
                        onClaimHexShardId = { showClaimHexShardDialog = true },
                        onChatSelected = { viewModel.selectChat(it) },
                        onUserSelected = { viewModel.openChatWithUser(it) },
                        onQueryChanged = { viewModel.updateSearchQuery(it) },
                        onToggleTheme = { viewModel.toggleTheme() },
                        onNavigateToSettings = onNavigateToSettings,
                        onTogglePin = { viewModel.toggleChatPin(it) },
                        onMarkChatUnread = { viewModel.markChatUnread(it) },
                        onToggleMute = { viewModel.toggleChatMute(it) },
                        onToggleArchive = { viewModel.toggleChatArchive(it) },
                        onDeleteChat = { viewModel.deleteChat(it) },
                        onDeleteConversation = { id, mode -> viewModel.deleteConversation(id, mode, context) },
                        blockedPeerIds = blockedPeerIds,
                        moderationBusy = moderationBusy,
                        onChatMenuOpened = { viewModel.refreshBlockStatus(it) },
                        onToggleBlockChat = { viewModel.toggleBlockPeer(it) },
                        onReportChat = { chat, reason, details -> viewModel.reportPeerForChat(chat, reason, details) }
                    )
                    
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(1f)
                            .background(if (isDark) DarkBg else LightBg)
                    ) {
                        if (selectedId != null) {
                            val activeChat = chats.find { it.id == selectedId }
                            if (activeChat != null) {
                                // key(chat.id): without it, reply/edit/draft state of the
                                // input bar survives switching chats in the two-pane layout
                                // (a quote from chat A would be sent into chat B).
                                key(activeChat.id) {
                                    ChatArea(
                                        modifier = Modifier.fillMaxSize(),
                                        chat = activeChat,
                                        messages = messages,
                                        isSending = isSending,
                                        mediaUploading = mediaUploading,
                                        isTyping = typingChatId == selectedId,
                                        isDark = isDark,
                                        showBackButton = false,
                                        onBackClicked = { viewModel.deselectChat() },
                                        onMessageSent = { viewModel.sendMessage(it) },
                                        onReplyMessageSent = { text, reply -> viewModel.sendMessage(text, replyTo = reply) },
                                        onTyping = { viewModel.notifyTyping(activeChat.id) },
                                        onAttachmentSent = { viewModel.sendMessage("", isAttachment = true) },
                                        onSendVoiceMessage = { file, dur -> viewModel.sendVoiceMessage(file, dur) },
                                        onSendMediaMessage = { uri, type -> viewModel.sendMediaMessage(context, uri, type) },
                                        onDownloadVoice = { url, key -> viewModel.downloadVoiceMessage(url, key) },
                                        onDownloadMedia = { url, key -> viewModel.downloadMediaMessage(url, key) },
                                        onRetryMessage = { msgId, chatId, text -> viewModel.retryMessage(msgId, chatId, text) },
                                        onSendLocation = { loc -> viewModel.sendLocationMessage(context, loc) },
                                        selectedAiModel = selectedAiModel,
                                        onSwitchAiModel = { model -> viewModel.switchToAiChat(model) },
                                        aiError = aiErrorState,
                                        onDismissAiError = { viewModel.dismissAiError() },
                                        onEditMessage = { msgId, text -> viewModel.editMessage(msgId, text) },
                                        onDeleteMessage = { msgId -> viewModel.deleteMessage(msgId) },
                                        onDeleteMessageForMe = { msgId -> viewModel.deleteMessageForMe(msgId) },
                                        onHideUndecryptable = { viewModel.hideUndecryptableMessages() },
                                        onDeleteUndecryptable = { viewModel.deleteUndecryptableMessages() },
                                        onDeleteUndecryptableMessage = { msgId -> viewModel.deleteUndecryptableMessage(msgId) },
                                        onForwardMessage = { targetId, msg -> viewModel.forwardMessage(targetId, msg) },
                                        onReaction = { msgId, emoji -> viewModel.toggleReaction(msgId, emoji) },
                                        onExportChat = { chatId, onReady -> viewModel.requestChatExport(chatId, onReady) },
                                        allChats = chats,
                                        onOpenProfile = { viewModel.openPeerProfile(activeChat) },
                                        isPeerBlocked = peerBlocked == true,
                                        moderationBusy = moderationBusy,
                                        onBlockPeer = { activeChat.moderationPeerIdOrNull()?.let { viewModel.blockPeer(it) } },
                                        onUnblockPeer = { activeChat.moderationPeerIdOrNull()?.let { viewModel.unblockPeer(it) } },
                                        onReportPeer = { reason, details, messageId ->
                                            viewModel.reportPeerForChat(activeChat, reason, details, messageId)
                                        },
                                        onChangeWallpaper = { wallpaperRefresh++ },
                                        onAcceptPeerKeys = { viewModel.acceptPeerKeys(activeChat.id, context) },
                                        wallpaperUri = activeWallpaper,
                                        hasMoreMessages = hasMoreMessages,
                                        isLoadingOlder = isLoadingOlderMessages,
                                        autoLoadOlderFailed = loadOlderFailed,
                                        onLoadOlder = { viewModel.loadOlderMessages(force = true) },
                                        onAutoLoadOlder = { viewModel.loadOlderMessages() }
                                    )
                                }
                            }
                        } else {
                            EmptyStatePlaceholder(isDark = isDark)
                        }
                    }
                }
            } else {
                // Compact Screen Layout (Mobile Single-view Navigation)
                AnimatedContent(
                    targetState = selectedId,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        val opening = targetState != null
                        val enter = slideInHorizontally(
                            animationSpec = tween(durationMillis = HexMotion.SCREEN_MS, easing = HexMotion.Easing)
                        ) { width -> if (opening) width / 5 else -width / 5 } + fadeIn(
                            animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing)
                        )
                        val exit = slideOutHorizontally(
                            animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing)
                        ) { width -> if (opening) -width / 5 else width / 5 } + fadeOut(
                            animationSpec = tween(durationMillis = HexMotion.PRESS_MS, easing = HexMotion.Easing)
                        )
                        enter togetherWith exit
                    },
                    label = "mobile_screen_transition"
                ) { currentId ->
                    if (currentId == null) {
                        SidebarPanel(
                            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                            chats = chats,
                            selectedId = null,
                            searchQuery = searchQuery,
                            searchResults = searchResults,
                            typingChatId = typingChatId,
                            isDark = isDark,
                            virtualNumber = currentVirtualNumber,
                            onClaimHexShardId = { showClaimHexShardDialog = true },
                            onChatSelected = { viewModel.selectChat(it) },
                            onUserSelected = { viewModel.openChatWithUser(it) },
                            onQueryChanged = { viewModel.updateSearchQuery(it) },
                            onToggleTheme = { viewModel.toggleTheme() },
                            onNavigateToSettings = onNavigateToSettings,
                            onTogglePin = { viewModel.toggleChatPin(it) },
                            onMarkChatUnread = { viewModel.markChatUnread(it) },
                            onToggleMute = { viewModel.toggleChatMute(it) },
                            onToggleArchive = { viewModel.toggleChatArchive(it) },
                            onDeleteChat = { viewModel.deleteChat(it) },
                        onDeleteConversation = { id, mode -> viewModel.deleteConversation(id, mode, context) },
                            blockedPeerIds = blockedPeerIds,
                            moderationBusy = moderationBusy,
                            onChatMenuOpened = { viewModel.refreshBlockStatus(it) },
                            onToggleBlockChat = { viewModel.toggleBlockPeer(it) },
                            onReportChat = { chat, reason, details -> viewModel.reportPeerForChat(chat, reason, details) }
                        )
                    } else {
                        val activeChat = chats.find { it.id == currentId }
                        if (activeChat == null) {
                            // Selected chat vanished (deleted, or hidden by the active search
                            // filter, or the chat list has not loaded yet). Bounce back to the
                            // list instead of rendering an empty screen with no way out.
                            LaunchedEffect(currentId) { viewModel.deselectChat() }
                        }
                        if (activeChat != null) {
                            ChatArea(
                                modifier = Modifier.fillMaxSize(),
                                chat = activeChat,
                                messages = messages,
                                isSending = isSending,
                                mediaUploading = mediaUploading,
                                isTyping = typingChatId == currentId,
                                isDark = isDark,
                                showBackButton = true,
                                onBackClicked = { viewModel.deselectChat() },
                                onMessageSent = { viewModel.sendMessage(it) },
                                onReplyMessageSent = { text, reply -> viewModel.sendMessage(text, replyTo = reply) },
                                onTyping = { viewModel.notifyTyping(activeChat.id) },
                                onAttachmentSent = { viewModel.sendMessage("", isAttachment = true) },
                                onSendVoiceMessage = { file, dur -> viewModel.sendVoiceMessage(file, dur) },
                                onSendMediaMessage = { uri, type -> viewModel.sendMediaMessage(context, uri, type) },
                                onDownloadVoice = { url, key -> viewModel.downloadVoiceMessage(url, key) },
                                onDownloadMedia = { url, key -> viewModel.downloadMediaMessage(url, key) },
                                onRetryMessage = { msgId, chatId, text -> viewModel.retryMessage(msgId, chatId, text) },
                                onOpenProfile = { viewModel.openPeerProfile(activeChat) },
                                isPeerBlocked = peerBlocked == true,
                                moderationBusy = moderationBusy,
                                onBlockPeer = { activeChat.moderationPeerIdOrNull()?.let { viewModel.blockPeer(it) } },
                                onUnblockPeer = { activeChat.moderationPeerIdOrNull()?.let { viewModel.unblockPeer(it) } },
                                onReportPeer = { reason, details, messageId ->
                                    viewModel.reportPeerForChat(activeChat, reason, details, messageId)
                                },
                                onSendLocation = { loc -> viewModel.sendLocationMessage(context, loc) },
                                selectedAiModel = selectedAiModel,
                                onSwitchAiModel = { model -> viewModel.switchToAiChat(model) },
                                aiError = aiErrorState,
                                onDismissAiError = { viewModel.dismissAiError() },
                                onEditMessage = { msgId, text -> viewModel.editMessage(msgId, text) },
                                onDeleteMessage = { msgId -> viewModel.deleteMessage(msgId) },
                                onDeleteMessageForMe = { msgId -> viewModel.deleteMessageForMe(msgId) },
                                onHideUndecryptable = { viewModel.hideUndecryptableMessages() },
                                onDeleteUndecryptable = { viewModel.deleteUndecryptableMessages() },
                                onDeleteUndecryptableMessage = { msgId -> viewModel.deleteUndecryptableMessage(msgId) },
                                onForwardMessage = { targetId, msg -> viewModel.forwardMessage(targetId, msg) },
                                onReaction = { msgId, emoji -> viewModel.toggleReaction(msgId, emoji) },
                                onExportChat = { chatId, onReady -> viewModel.requestChatExport(chatId, onReady) },
                                allChats = chats,
                                onChangeWallpaper = { wallpaperRefresh++ },
                                        onAcceptPeerKeys = { viewModel.acceptPeerKeys(activeChat.id, context) },
                                wallpaperUri = activeWallpaper,
                                hasMoreMessages = hasMoreMessages,
                                isLoadingOlder = isLoadingOlderMessages,
                                autoLoadOlderFailed = loadOlderFailed,
                                onLoadOlder = { viewModel.loadOlderMessages(force = true) },
                                onAutoLoadOlder = { viewModel.loadOlderMessages() }
                            )
                        }
                    }
                }
            }
        }

        var pendingPreferredNumber by remember { mutableStateOf("") }

        if (showMissingHexShardDialog) {
            HexShardIdMissingDialog(
                onContinue = { preferred ->
                    pendingPreferredNumber = preferred
                    showMissingHexShardDialog = false
                    showClaimHexShardDialog = true
                },
                onDismiss = {
                    showMissingHexShardDialog = false
                    com.example.data.SecurePrefsManager.setHexShardPromptDismissed(context, currentUserId, true)
                }
            )
        }

        if (showClaimHexShardDialog) {
            HexShardIdClaimDialog(
                initialPreferred = pendingPreferredNumber,
                onDismiss = {
                    showClaimHexShardDialog = false
                    pendingPreferredNumber = ""
                },
                onSuccess = { formatted ->
                    currentVirtualNumber = formatted
                    showClaimHexShardDialog = false
                    pendingPreferredNumber = ""
                }
            )
        }
    }
}

@Composable
fun SidebarPanel(
    modifier: Modifier = Modifier,
    chats: List<ChatEntity>,
    selectedId: Int?,
    searchQuery: String,
    searchResults: UnifiedSearchResults = UnifiedSearchResults(),
    typingChatId: Int?,
    isDark: Boolean,
    virtualNumber: String = "",
    onClaimHexShardId: () -> Unit = {},
    onChatSelected: (Int) -> Unit,
    onUserSelected: (com.example.data.repository.UserRepository.UserSearchResult) -> Unit = {},
    onQueryChanged: (String) -> Unit,
    onToggleTheme: () -> Unit,
    onNavigateToSettings: () -> Unit = {},
    onTogglePin: (Int) -> Unit = {},
    onMarkChatUnread: (Int) -> Unit = {},
    onToggleMute: (Int) -> Unit = {},
    onToggleArchive: (Int) -> Unit = {},
    onDeleteChat: (Int) -> Unit = {},
    onDeleteConversation: (Int, String) -> Unit = {_, _ ->},
    blockedPeerIds: Set<String> = emptySet(),
    moderationBusy: Boolean = false,
    onChatMenuOpened: (ChatEntity) -> Unit = {},
    onToggleBlockChat: (ChatEntity) -> Unit = {},
    onReportChat: (ChatEntity, String, String) -> Unit = { _, _, _ -> }
) {
    val bg = if (isDark) DarkBg else LightBg
    val border = if (isDark) DarkBorder else LightBorder
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec

    val strings = LocalStrings.current
    val isRu = com.example.ui.LocalizationManager.currentLanguage.value == com.example.ui.AppLanguage.RUSSIAN
    val peerAvatars by com.example.data.PeerAvatarStore.urls.collectAsStateWithLifecycle()
    // Folders (like Telegram's chat tabs): All / Personal / Groups / AI / Unread / Archived.
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val chatTabs = remember(isRu) {
        listOf(
            0 to (if (isRu) "Все" else "All"),
            1 to (if (isRu) "Личные" else "Personal"),
            2 to (if (isRu) "Группы" else "Groups"),
            3 to (if (isRu) "ИИ" else "AI"),
            4 to (if (isRu) "Непрочитанные" else "Unread"),
            5 to (if (isRu) "Архив" else "Archive")
        )
    }
    val nonArchived = remember(chats) { chats.filter { !it.isArchived } }
    val sortedChats = remember(chats, selectedTab) {
        nonArchived.filter { chat ->
            when (selectedTab) {
                1 -> chat.getConversationType() == ConversationType.DIRECT
                2 -> chat.getConversationType() == ConversationType.GROUP
                3 -> chat.getConversationType() == ConversationType.AI_ASSISTANT
                4 -> chat.unreadCount > 0
                else -> true
            }
        }.sortedByDescending { it.isPinned }
    }
    val archivedChats = remember(chats) { chats.filter { it.isArchived }.sortedByDescending { it.timestamp } }
    val visibleChats = if (selectedTab == 5) archivedChats else sortedChats

    Column(
        modifier = modifier
            .background(bg)
            .imePadding()
            .drawBehind {
                // Draw sleek dividing line on right of sidebar
                drawLine(
                    color = border,
                    start = Offset(size.width, 0f),
                    end = Offset(size.width, size.height),
                    strokeWidth = 1.dp.toPx()
                )
            }
    ) {
        // SB-Head
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                HexagonLogo(size = 38.dp)
                Text(
                    text = "HexShard",
                    color = txtMain,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = HexFontFamily,
                    letterSpacing = (-0.2).sp,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // +999 Virtual number claim button if not yet claimed (compact header badge)
                if (virtualNumber.isBlank()) {
                    Surface(
                        onClick = onClaimHexShardId,
                        shape = RoundedCornerShape(16.dp),
                        color = HexShardTealContainer,
                        modifier = Modifier
                            .height(32.dp)
                            .widthIn(max = 72.dp)
                            .testTag("claim_hexshard_id_header_btn")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhoneAndroid,
                                contentDescription = null,
                                tint = HexShardOnTealContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "+999 ID",
                                fontSize = 11.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Medium,
                                color = HexShardOnTealContainer
                            )
                        }
                    }
                }

                // Settings IconButton
                IconButton(
                    onClick = onNavigateToSettings
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = strings.settings,
                        tint = txtSec,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Theme ToggleIconButton
                IconButton(
                    onClick = onToggleTheme,
                    modifier = Modifier.testTag("theme_toggle_btn")
                ) {
                    Icon(
                        imageVector = if (isDark) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                        contentDescription = strings.toggleTheme,
                        tint = txtSec,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Search: Pill-shape
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onQueryChanged,
                placeholder = {
                    Text(
                        strings.searchMessages,
                        fontSize = 14.sp,
                        color = txtSec
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = strings.searchMessages,
                        tint = txtSec,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onQueryChanged("") }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = strings.clear,
                                tint = txtSec,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = if (isDark) HexDarkSurfaceElevated else LightBg,
                    unfocusedContainerColor = if (isDark) HexDarkSurfaceInput else HexLightSurfaceInput,
                    focusedBorderColor = SpotifyGreen,
                    unfocusedBorderColor = border,
                    focusedTextColor = txtMain,
                    unfocusedTextColor = txtMain
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("search_input")
            )
        }

        if (searchQuery.isNotBlank() && searchResults.isSearching) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .height(2.dp),
                color = SpotifyGreen,
                trackColor = border
            )
        }

        // Folder tabs under the search bar (Telegram-style chat folders).
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .testTag("chat_tabs_row"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 6.dp)
        ) {
            itemsIndexed(chatTabs, key = { _, item -> "tab_${item.first}" }) { _, item ->
                val isSelected = selectedTab == item.first
                Surface(
                    onClick = { selectedTab = item.first },
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) HexShardTealContainer else if (isDark) HexDarkSurfaceInput else HexLightSurfaceInput,
                    modifier = Modifier
                        .animateContentSize()
                        .testTag("chat_tab_${item.first}")
                ) {
                    Text(
                        text = item.second,
                        color = if (isSelected) HexShardOnTealContainer else txtSec,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        if (searchQuery.isNotBlank()) {
            // Unified Search Results (Users from Supabase profiles, Local Chats, and Messages)
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("unified_search_results")
            ) {
                val hasUsers = searchResults.users.isNotEmpty()
                val hasChats = searchResults.chats.isNotEmpty()
                val hasMessages = searchResults.messages.isNotEmpty()

                if (!hasUsers && !hasChats && !hasMessages && !searchResults.isSearching) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 60.dp, start = 24.dp, end = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = txtSec.copy(alpha = 0.5f),
                                modifier = Modifier.size(54.dp)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = strings.noSearchResults,
                                color = txtMain,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = strings.noSearchResultsFor.replace("%s", searchQuery),
                                color = txtSec,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                // 1. Users Section (From Supabase profiles)
                if (hasUsers) {
                    item {
                        SearchSectionHeader(
                            title = strings.searchUsers,
                            count = searchResults.users.size,
                            icon = Icons.Default.Person,
                            isDark = isDark
                        )
                    }
                    // userId can legitimately be blank (VM falls back to username):
                    // combine both fields so two identical results never collide and
                    // crash LazyColumn with duplicate keys.
                    items(searchResults.users, key = { "user_${it.userId}_${it.username}" }) { user ->
                        SearchUserResultItem(
                            user = user,
                            isDark = isDark,
                            onClick = { onUserSelected(user) }
                        )
                    }
                }

                // 2. Chats Section
                if (hasChats) {
                    item {
                        SearchSectionHeader(
                            title = strings.searchChats,
                            count = searchResults.chats.size,
                            icon = Icons.Default.ChatBubble,
                            isDark = isDark
                        )
                    }
                    items(searchResults.chats, key = { "chat_${it.id}" }) { chat ->
                        ChatListItem(
                            chat = chat,
                            isSelected = chat.id == selectedId,
                            isTyping = typingChatId == chat.id,
                            isDark = isDark,
                            onClick = { onChatSelected(chat.id) },
                            onPin = { onTogglePin(chat.id) },
                            onMarkUnread = { onMarkChatUnread(chat.id) },
                            onMute = { onToggleMute(chat.id) },
                            onArchive = { onToggleArchive(chat.id) },
                            onDelete = { onDeleteChat(chat.id) },
                            onDeleteConversation = onDeleteConversation,
                            peerAvatarUrl = peerAvatars[chat.recipientId].takeIf { chat.getConversationType() != ConversationType.GROUP },
                            isPeerBlocked = chat.moderationPeerIdOrNull()
                                ?.let { moderationPeerKey(it) in blockedPeerIds } == true,
                            moderationBusy = moderationBusy,
                            onMenuOpened = { onChatMenuOpened(chat) },
                            onToggleBlock = { onToggleBlockChat(chat) },
                            onReport = { reason, details -> onReportChat(chat, reason, details) }
                        )
                    }
                }

                // 3. Messages Section
                if (hasMessages) {
                    item {
                        SearchSectionHeader(
                            title = strings.searchUnifiedMessages,
                            count = searchResults.messages.size,
                            icon = Icons.Default.Email,
                            isDark = isDark
                        )
                    }
                    items(searchResults.messages, key = { "msg_${it.id}" }) { msg ->
                        val chat = chats.find { it.id == msg.chatId }
                        val chatName = chat?.name ?: strings.chatFallbackTitle
                        SearchMessageResultItem(
                            message = msg,
                            chatName = chatName,
                            query = searchQuery,
                            isDark = isDark,
                            onClick = { onChatSelected(msg.chatId) }
                        )
                    }
                }
            }
        } else {
            // Chat list
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("chat_list")
            ) {
                if (visibleChats.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 80.dp, start = 16.dp, end = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(modifier = Modifier.clearAndSetSemantics { }) {
                                AnimatedCrystalLogo(size = 140.dp)
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = strings.noConversationsYet,
                                color = txtSec,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    items(visibleChats, key = { it.id }) { chat ->
                        val isSelected = chat.id == selectedId
                        val isTyping = typingChatId == chat.id

                        ChatListItem(
                            chat = chat,
                            isSelected = isSelected,
                            isTyping = isTyping,
                            isDark = isDark,
                            onClick = { onChatSelected(chat.id) },
                            onPin = { onTogglePin(chat.id) },
                            onMarkUnread = { onMarkChatUnread(chat.id) },
                            onMute = { onToggleMute(chat.id) },
                            onArchive = { onToggleArchive(chat.id) },
                            onDelete = { onDeleteChat(chat.id) },
                            onDeleteConversation = onDeleteConversation,
                            peerAvatarUrl = peerAvatars[chat.recipientId].takeIf { chat.getConversationType() != ConversationType.GROUP },
                            isPeerBlocked = chat.moderationPeerIdOrNull()
                                ?.let { moderationPeerKey(it) in blockedPeerIds } == true,
                            moderationBusy = moderationBusy,
                            onMenuOpened = { onChatMenuOpened(chat) },
                            onToggleBlock = { onToggleBlockChat(chat) },
                            onReport = { reason, details -> onReportChat(chat, reason, details) }
                        )
                    }
                }
            }
        }
    }

}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatListItem(
    chat: ChatEntity,
    isSelected: Boolean,
    isTyping: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
    onPin: () -> Unit,
    onMarkUnread: () -> Unit = {},
    onDelete: () -> Unit = {},
    onDeleteConversation: (Int, String) -> Unit = { _, _ -> },
    onMute: () -> Unit = {},
    onArchive: () -> Unit = {},
    peerAvatarUrl: String? = null,
    isPeerBlocked: Boolean = false,
    moderationBusy: Boolean = false,
    onMenuOpened: () -> Unit = {},
    onToggleBlock: () -> Unit = {},
    onReport: (String, String) -> Unit = { _, _ -> }
) {
    val strings = LocalStrings.current
    var expanded by remember { mutableStateOf(false) }
    var showBlockConfirm by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    val canModerate = chat.moderationPeerIdOrNull() != null

    val activeBg = if (isDark) DarkBgActive else LightBgActive
    val bg = if (isSelected) activeBg else Color.Transparent
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec

    val isSelfChat = chat.isSavedMessages
    val isAiChat = chat.isAiAssistant

    val displayName = if (isSelfChat) strings.savedMessages else chat.name
    val displayAva = if (isSelfChat) strings.savedMessagesInitials else if (isAiChat) "HA" else chat.ava
    val draftCtx = androidx.compose.ui.platform.LocalContext.current
    val draftFlow = com.example.data.ChatDrafts.drafts.collectAsStateWithLifecycle().value
    // Cold start: the live map is empty until a chat is opened, so fall back to
    // the persisted per-account per-chat draft in encrypted prefs.
    val draftAccountId = remember(draftCtx) { com.example.data.SecurePrefsManager.getUserId(draftCtx) }
    // Not remember-cached: after a draft is sent/cleared the live map is empty
    // again and the persisted value must be re-read (it is already "" by then),
    // otherwise the row keeps showing a stale "Draft: ..." forever.
    val draftFallback = runCatching {
        com.example.data.SecurePrefsManager.getPrefs(draftCtx)
            .getString("chat_draft_${draftAccountId}_${chat.id}", "")
    }.getOrNull().orEmpty()
    val draftText = draftFlow[chat.id] ?: draftFallback
    val hasDraft = draftText.isNotBlank()
    val previewText = when {
        hasDraft -> (if (strings == RussianStrings) "Черновик: " else "Draft: ") + draftText
        isSelfChat && (chat.preview == "Добро пожаловать в Избранное!" || chat.preview == "Welcome to Saved Messages!") ->
            strings.welcomeSavedMessages
        else -> chat.preview
    }
    // A row stored before decryption (or a legacy encrypted AI reply) must not
    // show its Base64 envelope as the preview line.
    val displayPreview = if (previewText.isNotBlank() && !hasDraft &&
        com.example.util.TextSanitizer.looksLikeCiphertext(previewText)
    ) strings.corruptedPreview else previewText

    val itemAvatarBrush = SolidColor(HexShardTealContainer)
    val hasUnread = chat.unreadCount > 0 && !isSelected
    val selectedIndicator = SpotifyGreen

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        expanded = true
                        if (canModerate) onMenuOpened()
                    }
                )
                .background(bg)
                .drawBehind {
                    if (isSelected) {
                        drawRect(
                            color = selectedIndicator,
                            topLeft = Offset(0f, 0f),
                            size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height)
                        )
                    }
                }
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .testTag("chat_item_${chat.id}"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(44.dp)) {
                if (peerAvatarUrl != null) {
                    coil.compose.AsyncImage(
                        model = peerAvatarUrl,
                        contentDescription = chat.name,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop
                    )
                } else Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            brush = itemAvatarBrush,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = displayAva.uppercase(),
                        color = HexShardOnTealContainer,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp
                    )
                }

                if (chat.status == "online" && !isSelfChat && !isAiChat) {
                    OnlinePulseDot(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = 1.dp, end = 1.dp),
                        isDark = isDark
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = displayName,
                            color = txtMain,
                            fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isAiChat) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = Color.Transparent,
                                border = BorderStroke(1.dp, if (isDark) DarkBorder else LightBorder)
                            ) {
                                Text(
                                    text = "AI",
                                    color = txtSec,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (chat.isPinned) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Default.PushPin, contentDescription = strings.pinnedLabel, tint = txtSec, modifier = Modifier.size(12.dp).graphicsLayer(rotationZ = 45f))
                        }
                        if (chat.isMuted) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Default.NotificationsOff, contentDescription = strings.muteNotifications, tint = txtSec, modifier = Modifier.size(12.dp))
                        }
                    }
                    Text(
                        text = com.example.util.MessageTime.normalize(chat.time),
                        color = txtSec,
                        fontSize = 11.sp,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                
                if (isTyping) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = strings.typing,
                            color = SpotifyGreen,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        JumpingTypingIndicator(color = SpotifyGreen)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = displayPreview,
                            color = if (hasUnread) txtMain else txtSec,
                            fontSize = 13.sp,
                            fontWeight = if (hasUnread || hasDraft) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (hasUnread) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = HexUnreadBadge
                            ) {
                                Text(
                                    text = if (chat.unreadCount > 99) "99+" else chat.unreadCount.toString(),
                                    color = HexOnUnreadBadge,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .widthIn(min = 20.dp)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("chat_unread_badge_${chat.id}")
                                )
                            }
                        }
                    }
                }
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(if (isDark) HexDarkSurfaceElevated else LightBgSurface)
        ) {
            DropdownMenuItem(
                text = { Text(if (chat.isPinned) strings.unpinChat else strings.pinChat) },
                onClick = {
                    expanded = false
                    onPin()
                },
                leadingIcon = { Icon(Icons.Default.PushPin, null) }
            )
            if (!isSelfChat && !isAiChat && !chat.isArchived) {
                DropdownMenuItem(
                    text = { Text(strings.markAsUnread) },
                    onClick = {
                        expanded = false
                        onMarkUnread()
                    },
                    leadingIcon = { Icon(Icons.Default.MarkChatUnread, null) },
                    modifier = Modifier.testTag("chat_list_menu_mark_unread")
                )
            }
            DropdownMenuItem(
                text = { Text(if (chat.isMuted) strings.unmuteNotifications else strings.muteNotifications) },
                onClick = {
                    expanded = false
                    onMute()
                },
                leadingIcon = {
                    Icon(
                        if (chat.isMuted) Icons.Default.NotificationsActive else Icons.Default.NotificationsOff,
                        contentDescription = null
                    )
                },
                modifier = Modifier.testTag("chat_list_menu_mute")
            )
            DropdownMenuItem(
                text = { Text(if (chat.isArchived) strings.unarchive else strings.archive) },
                onClick = {
                    expanded = false
                    onArchive()
                },
                leadingIcon = {
                    Icon(
                        if (chat.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                        contentDescription = null
                    )
                },
                modifier = Modifier.testTag("chat_list_menu_archive")
            )
            if (canModerate) {
                DropdownMenuItem(
                    text = { Text(if (isPeerBlocked) strings.unblockAction else strings.blockAction) },
                    onClick = {
                        expanded = false
                        if (isPeerBlocked) {
                            onToggleBlock()
                        } else {
                            showBlockConfirm = true
                        }
                    },
                    enabled = !moderationBusy,
                    leadingIcon = { Icon(Icons.Default.Block, contentDescription = null) },
                    modifier = Modifier.testTag("chat_list_menu_block")
                )
                DropdownMenuItem(
                    text = { Text(strings.reportAction) },
                    onClick = {
                        expanded = false
                        showReportDialog = true
                    },
                    enabled = !moderationBusy,
                    leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                    modifier = Modifier.testTag("chat_list_menu_report")
                )
            }
            if (!isSelfChat && !isAiChat) {
                DropdownMenuItem(
                    text = { Text(strings.deleteForMe, color = HexDanger) },
                    onClick = {
                        expanded = false
                        onDeleteConversation(chat.id, "me")
                    },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = HexDanger) }
                )
                DropdownMenuItem(
                    text = { Text(strings.deleteForBoth, color = HexDanger) },
                    onClick = {
                        expanded = false
                        onDeleteConversation(chat.id, "both")
                    },
                    leadingIcon = { Icon(Icons.Default.DeleteForever, null, tint = HexDanger) }
                )
                DropdownMenuItem(
                    text = { Text(strings.clearMessages, color = HexDanger) },
                    onClick = {
                        expanded = false
                        onDeleteConversation(chat.id, "clear")
                    },
                    leadingIcon = { Icon(Icons.Default.CleaningServices, null, tint = HexDanger) }
                )
            } else {
                // AI chat and Saved Messages: clearing messages is fine, deleting the chat is not.
                DropdownMenuItem(
                    text = { Text(strings.clearMessages, color = HexDanger) },
                    onClick = {
                        expanded = false
                        onDeleteConversation(chat.id, "clear")
                    },
                    leadingIcon = { Icon(Icons.Default.CleaningServices, null, tint = HexDanger) }
                )
            }
        }

        if (showBlockConfirm) {
            ModerationBlockConfirmDialog(
                isDark = isDark,
                isBlocked = false,
                onDismiss = { showBlockConfirm = false },
                onConfirm = {
                    showBlockConfirm = false
                    onToggleBlock()
                }
            )
        }
        if (showReportDialog) {
            ModerationReportDialog(
                isDark = isDark,
                busy = moderationBusy,
                onDismiss = { showReportDialog = false },
                onSubmit = { reason, details ->
                    showReportDialog = false
                    onReport(reason, details)
                }
            )
        }
    }
}

@Composable
fun SearchSectionHeader(
    title: String,
    count: Int,
    icon: ImageVector,
    isDark: Boolean
) {
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = txtSec,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = txtSec
            )
        }
        Text(
            text = "$count",
            style = TextStyle(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = txtSec,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

@Composable
fun SearchUserResultItem(
    user: com.example.data.repository.UserRepository.UserSearchResult,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val strings = LocalStrings.current
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(SolidColor(HexShardTealContainer)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = user.displayName.ifBlank { user.username }.take(2).uppercase(),
                color = HexShardOnTealContainer,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = user.displayName.ifBlank { user.username },
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = txtMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (user.username.isNotBlank()) {
                Text(
                    text = "@${user.username}",
                    fontSize = 13.sp,
                    color = txtSec,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onClick) {
            Icon(
                imageVector = Icons.Default.ChatBubble,
                contentDescription = strings.messageUser,
                tint = SpotifyGreen,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun SearchMessageResultItem(
    message: MessageEntity,
    chatName: String,
    query: String,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (isDark) DarkBgActive else LightBgActive),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Chat,
                contentDescription = null,
                tint = txtSec,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = chatName,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = txtMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = com.example.util.MessageTime.normalize(message.time),
                    fontSize = 11.sp,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    color = txtSec
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = message.text,
                fontSize = 13.sp,
                color = txtSec,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatArea(
    modifier: Modifier = Modifier,
    chat: ChatEntity,
    messages: List<MessageEntity>,
    isSending: Boolean,
    mediaUploading: Int = 0,
    isTyping: Boolean,
    isDark: Boolean,
    showBackButton: Boolean,
    onBackClicked: () -> Unit,
    onMessageSent: (String) -> Unit,
    onReplyMessageSent: (String, MessageEntity) -> Unit = { text, _ -> onMessageSent(text) },
    onTyping: () -> Unit = {},
    onAttachmentSent: () -> Unit,
    onSendVoiceMessage: (java.io.File, Int) -> Unit,
    onSendMediaMessage: (android.net.Uri, String) -> Unit = { _, _ -> },
    onDownloadVoice: suspend (String, String) -> ByteArray? = { _, _ -> null },
    onDownloadMedia: suspend (String, String) -> ByteArray? = { _, _ -> null },
    onRetryMessage: (Int, Int, String) -> Unit = { _, _, _ -> },
    onSendLocation: (com.example.util.LocationPayload) -> Unit = {},
    selectedAiModel: com.example.network.AiModelOption = com.example.network.AiModelOption.DEFAULT,
    onSwitchAiModel: (com.example.network.AiModelOption) -> Unit = {},
    aiError: AiUiError? = null,
    onDismissAiError: () -> Unit = {},
    onEditMessage: (Int, String) -> Unit = { _, _ -> },
    onDeleteMessage: (Int) -> Unit = {},
    onDeleteMessageForMe: (Int) -> Unit = {},
    onHideUndecryptable: () -> Unit = {},
    onDeleteUndecryptable: () -> Unit = {},
    onDeleteUndecryptableMessage: (Int) -> Unit = {},
    onExportChat: (Int, (String) -> Unit) -> Unit = { _, _ -> },
    onForwardMessage: (Int, MessageEntity) -> Unit = { _, _ -> },
    onReaction: (Int, String) -> Unit = { _, _ -> },
    allChats: List<ChatEntity> = emptyList(),
    onOpenProfile: () -> Unit = {},
    isPeerBlocked: Boolean = false,
    moderationBusy: Boolean = false,
    onBlockPeer: () -> Unit = {},
    onUnblockPeer: () -> Unit = {},
    onReportPeer: (reason: String, details: String, messageId: String?) -> Unit = { _, _, _ -> },
    onChangeWallpaper: () -> Unit = {},
    onAcceptPeerKeys: () -> Unit = {},
    wallpaperUri: String? = null,
    hasMoreMessages: Boolean = false,
    isLoadingOlder: Boolean = false,
    autoLoadOlderFailed: Boolean = false,
    onLoadOlder: () -> Unit = {},
    onAutoLoadOlder: () -> Unit = onLoadOlder
) {
    var replyingToMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var editingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var messageToDelete by remember { mutableStateOf<MessageEntity?>(null) }
    var messageToForward by remember { mutableStateOf<MessageEntity?>(null) }
    var showWallpaperMenu by remember { mutableStateOf(false) }
    var showAiSettingsDialog by remember { mutableStateOf(false) }
    var showChatMenu by remember { mutableStateOf(false) }
    var showChatBlockConfirm by remember { mutableStateOf(false) }
    var showChatReportDialog by remember { mutableStateOf(false) }
    var reportTargetMessageId by remember { mutableStateOf<String?>(null) }

    val bg = if (isDark) DarkBg else LightBg
    val headBg = if (isDark) DarkBgSurface else LightBgSurface
    val border = if (isDark) DarkBorder else LightBorder
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec

    val strings = LocalStrings.current
    val isRussian = strings == RussianStrings
    val context = androidx.compose.ui.platform.LocalContext.current
    val wallpaperPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            val result = com.example.data.ChatWallpaperStore.set(
                context,
                com.example.data.SecurePrefsManager.getUserId(context),
                chat.conversationId,
                uri
            )
            if (result.isSuccess) {
                onChangeWallpaper()
            } else {
                val reason = result.exceptionOrNull()?.message
                Toast.makeText(context, reason ?: strings.wallpaperSetFailed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    // Local plain-text chat export: ViewModel builds the transcript, the user
    // picks the destination file through the system document picker (SAF).
    var exportContent by remember { mutableStateOf<String?>(null) }
    // The transcript is built asynchronously; if the chat was closed before it
    // arrived, the SAF launcher is already unregistered and launch() would throw.
    val chatAreaDisposed = remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { chatAreaDisposed.value = true } }
    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val content = exportContent
        exportContent = null
        if (uri != null && content != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                Toast.makeText(context, strings.chatExported, Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(context, strings.chatExportFailed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val isSelfChat = chat.isSavedMessages
    val isAiChat = chat.isAiAssistant
    val isHexagonActive = isAiChat && (selectedAiModel == com.example.network.AiModelOption.HEXAGON)
    val canCallRecipient = canInitiateCall(chat)
    val canModerateChat = chat.moderationPeerIdOrNull() != null
    val isChatBlocked = canModerateChat && isPeerBlocked
    val displayName = if (isSelfChat) strings.savedMessages else if (isAiChat) selectedAiModel.displayName else chat.name
    val displayAva = if (isSelfChat) strings.savedMessagesInitials else if (isAiChat) (if (isHexagonActive) "HX" else "VX") else chat.ava
    // Peer avatar URL shared by the header and the incoming message bubbles
    // (initials remain the fallback while the URL is unknown).
    val peerAvatars by com.example.data.PeerAvatarStore.urls.collectAsStateWithLifecycle()
    val peerAvatarUrl = if (
        isSelfChat || isAiChat ||
        chat.getConversationType() == ConversationType.GROUP
    ) null else peerAvatars[chat.recipientId]

    // Reset one-shot moderation UI when the chat changes; blocked chats also drop
    // any in-progress reply/edit quote so the disabled input never looks active.
    LaunchedEffect(chat.id) {
        showChatMenu = false
        showChatBlockConfirm = false
        showChatReportDialog = false
        reportTargetMessageId = null
    }
    LaunchedEffect(isChatBlocked) {
        if (isChatBlocked) {
            replyingToMessage = null
            editingMessage = null
        }
    }

    // 1:1 audio call: RECORD_AUDIO is requested BEFORE dialing, then the WebRTC
    // flow is started through the call engine (CallManager).
    val micPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            com.example.calls.CallManager.startOutgoingCall(chat.recipientId, displayName)
        } else {
            Toast.makeText(context, strings.microphoneAccessDenied, Toast.LENGTH_SHORT).show()
        }
    }
    val statusText = if (isSelfChat) {
        strings.savedMessagesDesc
    } else if (isAiChat) {
        if (isHexagonActive) {
            strings.hexagonDesc
        } else {
            strings.ventaxisDesc
        }
    } else if (chat.status == "online" || isTyping) {
        strings.online
    } else {
        strings.offline
    }

    val topAvatarBrush = SolidColor(HexShardTealContainer)

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var isSearching by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val filteredMessages = (if (searchQuery.isBlank()) {
        messages
    } else {
        messages.filter { it.text.contains(searchQuery, ignoreCase = true) }
    }).filter { it.text.isNotBlank() || it.isAttachment || it.audioUrl != null }

    // Lazy-list indices are NOT message indices: every calendar-day header occupies
    // its own item. The list also ends with a tiny anchor item: scrolling to the
    // anchor aligns the true bottom of the last (possibly multi-screen AI) message
    // with the viewport bottom, whereas scrolling to the last message item itself
    // placed its TOP at the top and looked like a jump back to the start of the chat.
    val groupedMessages = remember(filteredMessages, strings) {
        val todayCal = java.util.Calendar.getInstance()
        val yesterdayCal = (todayCal.clone() as java.util.Calendar).apply {
            add(java.util.Calendar.DAY_OF_YEAR, -1)
        }
        val locale = java.util.Locale.getDefault()
        filteredMessages.groupBy { msg ->
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = msg.timestamp }
            val sameYear = cal.get(java.util.Calendar.YEAR) == todayCal.get(java.util.Calendar.YEAR)
            val sameDayOfYear = cal.get(java.util.Calendar.DAY_OF_YEAR) == todayCal.get(java.util.Calendar.DAY_OF_YEAR)
            val isYesterday = cal.get(java.util.Calendar.YEAR) == yesterdayCal.get(java.util.Calendar.YEAR) &&
                cal.get(java.util.Calendar.DAY_OF_YEAR) == yesterdayCal.get(java.util.Calendar.DAY_OF_YEAR)
            when {
                sameYear && sameDayOfYear -> strings.today
                isYesterday -> strings.yesterday
                // Include the year for older messages so 25 December of different
                // years never collapse into the same group.
                sameYear -> java.text.SimpleDateFormat("MMMM d", locale).format(java.util.Date(msg.timestamp))
                else -> java.text.SimpleDateFormat("d MMMM yyyy", locale).format(java.util.Date(msg.timestamp))
            }
        }
    }
    // First LazyColumn item is the "load earlier" slot (kept even when hidden so
    // the index math below is stable); then date headers, messages, typing, anchor.
    val bottomAnchorIndex = 1 + groupedMessages.size + filteredMessages.size + if (isTyping) 1 else 0

    // Follow new messages only when the user is already reading at the bottom, so
    // scrolling through history is never yanked away. Your own message always scrolls.
    // Keyed on the newest message id (not item count): loading older pages prepends
    // items above and must not trigger a jump to the bottom.
    val userNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 4
        }
    }
    val lastMessageIsMine = filteredMessages.lastOrNull()?.isMe == true
    val newestMessageId = filteredMessages.lastOrNull()?.id
    val showScrollToBottom by remember {
        derivedStateOf { listState.canScrollForward }
    }

    LaunchedEffect(newestMessageId) {
        if (newestMessageId == null || filteredMessages.isEmpty()) return@LaunchedEffect
        if (!userNearBottom && !lastMessageIsMine) return@LaunchedEffect
        // Long jumps (chat opens with a full history) go instantly; short ones animate.
        if (bottomAnchorIndex - listState.firstVisibleItemIndex > 12) {
            listState.scrollToItem(bottomAnchorIndex)
        } else {
            listState.animateScrollToItem(bottomAnchorIndex)
        }
    }
    LaunchedEffect(isTyping) {
        if (isTyping && filteredMessages.isNotEmpty() && userNearBottom) {
            listState.animateScrollToItem(bottomAnchorIndex)
        }
    }
    // Auto-load older pages while searching in-chat or when the active AI persona
    // has no messages in the current page yet.
    LaunchedEffect(filteredMessages.size, hasMoreMessages, isLoadingOlder, searchQuery, autoLoadOlderFailed) {
        if (hasMoreMessages && !isLoadingOlder && !autoLoadOlderFailed &&
            (filteredMessages.isEmpty() || searchQuery.isNotBlank())
        ) {
            onAutoLoadOlder()
        }
    }

    val isImeVisible = WindowInsets.isImeVisible
    LaunchedEffect(isImeVisible) {
        if (isImeVisible && filteredMessages.isNotEmpty() && (userNearBottom || lastMessageIsMine)) {
            listState.animateScrollToItem(bottomAnchorIndex)
        }
    }

    Column(
        modifier = modifier
            .background(bg)
            .fillMaxSize()
            .imePadding()
    ) {
        // Chat Header
        AnimatedContent(
            targetState = isSearching,
            transitionSpec = {
                val enter = slideInVertically(
                    animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing)
                ) { -it } + fadeIn(
                    animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing)
                )
                val exit = slideOutVertically(
                    animationSpec = tween(durationMillis = HexMotion.PRESS_MS, easing = HexMotion.Easing)
                ) { -it } + fadeOut(
                    animationSpec = tween(durationMillis = HexMotion.PRESS_MS, easing = HexMotion.Easing)
                )
                enter togetherWith exit
            },
            label = "search_header"
        ) { searching ->
            if (searching) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { isSearching = false; searchQuery = "" }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.closeSearch, tint = txtMain)
                    }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        placeholder = { Text(strings.searchMessages, color = txtSec) },
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        textStyle = TextStyle(fontSize = 14.sp, fontFamily = HexFontFamily),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = txtMain,
                            unfocusedTextColor = txtMain,
                            focusedContainerColor = if (isDark) HexDarkSurfaceInput else HexLightSurfaceInput,
                            unfocusedContainerColor = if (isDark) HexDarkSurfaceInput else HexLightSurfaceInput,
                            focusedBorderColor = HexShardTeal,
                            unfocusedBorderColor = border
                        )
                    )
                    Text(
                        text = strings.resultsCount.replace("%d", "${filteredMessages.size}"),
                        color = txtSec,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headBg)
                        .drawBehind {
                            drawLine(
                                color = border,
                                start = Offset(0f, size.height),
                                end = Offset(size.width, size.height),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showBackButton) {
                        IconButton(
                            onClick = onBackClicked,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .testTag("back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = strings.back,
                                tint = txtMain
                            )
                        }
                    }

                    // Compact Avatar
                    Box(modifier = Modifier.size(40.dp).clickable(enabled = !isSelfChat && !isAiChat, onClick = onOpenProfile)) {
        // Owner request: real avatar in the chat header (initials fallback).
        if (peerAvatarUrl != null) {
            coil.compose.AsyncImage(
                model = peerAvatarUrl,
                contentDescription = chat.name,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
        } else Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = topAvatarBrush,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = displayAva.uppercase(),
                color = HexShardOnTealContainer,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp
            )
        }
        if (chat.status == "online" && !isSelfChat && !isAiChat) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(10.dp)
                    .background(headBg, shape = CircleShape)
                    .padding(1.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(HexOnlineGreen, shape = CircleShape)
                )
            }
        }
    }

    Spacer(modifier = Modifier.width(10.dp))

    // User Info
    Column(modifier = Modifier.weight(1f).clickable(enabled = !isSelfChat && !isAiChat, onClick = onOpenProfile)) {
        Text(
            text = displayName,
            color = txtMain,
            fontWeight = FontWeight.Medium,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        val statusLabel = when {
            isHexagonActive -> strings.hexagonDesc
            isAiChat -> strings.ventaxisDesc
            else -> statusText
        }
        Text(
            text = statusLabel,
            color = when {
                isTyping -> HexShardTeal
                !isSelfChat && !isAiChat && chat.status == "online" -> HexOnlineGreen
                else -> txtSec
            },
            fontSize = 12.sp,
            fontWeight = if (isTyping) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }

    // Quick action items icons
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // Real calls are 1:1 — group chats have no single peer to dial.
        if (canCallRecipient && chat.getConversationType() != ConversationType.GROUP) {
            IconButton(onClick = { micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO) }) {
                Icon(
                    Icons.Default.PhoneInTalk,
                    contentDescription = strings.audioCall,
                    tint = txtSec,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Box {
            IconButton(onClick = { showWallpaperMenu = true }) {
                Icon(Icons.Default.Wallpaper, contentDescription = strings.chatWallpaper, tint = txtSec, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(expanded = showWallpaperMenu, onDismissRequest = { showWallpaperMenu = false }) {
                DropdownMenuItem(
                    text = { Text(strings.chooseImage) },
                    onClick = { showWallpaperMenu = false; wallpaperPicker.launch(arrayOf("image/*")) }
                )
                if (!wallpaperUri.isNullOrBlank()) {
                    DropdownMenuItem(
                        text = { Text(strings.resetWallpaper) },
                        onClick = {
                            showWallpaperMenu = false
                            com.example.data.ChatWallpaperStore.clear(context, com.example.data.SecurePrefsManager.getUserId(context), chat.conversationId)
                            onChangeWallpaper()
                        }
                    )
                }
            }
        }
        IconButton(onClick = { isSearching = true }) {
            Icon(Icons.Default.Search, contentDescription = strings.searchMessages, tint = txtSec, modifier = Modifier.size(20.dp))
        }
        run {
            Box {
                IconButton(
                    onClick = { showChatMenu = true },
                    modifier = Modifier.testTag("chat_menu_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = strings.chatActionsMenu,
                        tint = txtSec,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(
                    expanded = showChatMenu,
                    onDismissRequest = { showChatMenu = false },
                    modifier = Modifier.background(if (isDark) HexDarkSurfaceElevated else LightBgSurface)
                ) {
                    DropdownMenuItem(
                        text = { Text(strings.exportChat) },
                        onClick = {
                            showChatMenu = false
                            onExportChat(chat.id) { text ->
                                if (chatAreaDisposed.value) return@onExportChat
                                exportContent = text
                                val safeName = chat.name
                                    .replace(Regex("[^\\p{L}\\p{N}._-]+"), "_")
                                    .trim('_')
                                    .take(40)
                                    .ifBlank { "chat" }
                                exportLauncher.launch("hexshard_$safeName.txt")
                            }
                        },
                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                        modifier = Modifier.testTag("chat_menu_export")
                    )
                    if (canModerateChat) {
                        DropdownMenuItem(
                            text = { Text(if (isChatBlocked) strings.unblockAction else strings.blockAction) },
                            onClick = {
                                showChatMenu = false
                                if (isChatBlocked) {
                                    onUnblockPeer()
                                } else {
                                    showChatBlockConfirm = true
                                }
                            },
                            enabled = !moderationBusy,
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isChatBlocked) Icons.Default.LockOpen else Icons.Default.Block,
                                    contentDescription = null
                                )
                            },
                            modifier = Modifier.testTag("chat_menu_block")
                        )
                        DropdownMenuItem(
                            text = { Text(strings.reportAction) },
                            onClick = {
                                showChatMenu = false
                                reportTargetMessageId = null
                                showChatReportDialog = true
                            },
                            enabled = !moderationBusy,
                            leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                            modifier = Modifier.testTag("chat_menu_report")
                        )
                    }
                }
            }
        }
    }
        }
            }
        }

        // Blocked-peer banner sits directly under the header so it is always visible.
        if (isChatBlocked) {
            ModerationBlockedBanner(
                isDark = isDark,
                busy = moderationBusy,
                onUnblock = onUnblockPeer
            )
        }

        // AI Model Switcher Bar for AI chats (HexShard AI & Ventaxis AI)
        if (isAiChat) {
            Surface(
                color = if (isDark) DarkBgSurface else LightBgSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Quiet segmented control: one recessed track, the active model
                    // gets a soft accent-container step instead of a solid block.
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isDark) HexDarkSurfaceInput else HexLightSurface)
                            .border(1.dp, if (isDark) DarkBorder else LightBorder, RoundedCornerShape(10.dp))
                            .padding(2.dp)
                    ) {
                        listOf(
                            com.example.network.AiModelOption.HEXAGON to "HexShard AI",
                            com.example.network.AiModelOption.VENTAXIS to "Ventaxis AI"
                        ).forEach { (option, label) ->
                            val active = selectedAiModel == option
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) HexShardTealContainer else Color.Transparent)
                                    .clickable { onSwitchAiModel(option) }
                                    .padding(vertical = 8.dp, horizontal = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) HexShardOnTealContainer else txtSec,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    // Tuning lives one tap away from the place it affects.
                    IconButton(
                        onClick = { showAiSettingsDialog = true },
                        modifier = Modifier.testTag("ai_settings_btn")
                    ) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = strings.aiSettings,
                            tint = txtSec,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // SEC-002: rotation banner — served-key content is flagged until accepted.
        val hasRotatedKeys = !isSelfChat && !isAiChat && messages.any { it.status == "key_rotated" }
        if (hasRotatedKeys) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HexWarning.copy(alpha = 0.12f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.peerKeyChanged,
                    color = HexWarning,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onAcceptPeerKeys) {
                    Text(strings.accept, color = HexWarning, fontSize = 12.sp)
                }
            }
        }

        // Old history encrypted with a device key that no longer exists (e.g. before
        // an app reinstall) cannot be decrypted; say so once instead of showing raw markers.
        // The user can hide them all or delete them locally — they are undecryptable
        // forever, so leaving them in place only clutters the chat.
        var showUndecryptableDeleteConfirm by remember { mutableStateOf(false) }
        val hasUndecryptable = !isAiChat && messages.any { isUndecryptableMessage(it) }
        if (hasUndecryptable) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HexWarning.copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.messagesUndecryptableBanner,
                    color = HexWarning,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onHideUndecryptable, modifier = Modifier.testTag("hide_undecryptable_btn")) {
                    Text(strings.hideUndecryptable, color = HexWarning, fontSize = 12.sp)
                }
                TextButton(onClick = { showUndecryptableDeleteConfirm = true }) {
                    Text(strings.deleteUndecryptable, color = HexDanger, fontSize = 12.sp)
                }
            }
        }
        if (showUndecryptableDeleteConfirm) {
            AlertDialog(
                onDismissRequest = { showUndecryptableDeleteConfirm = false },
                title = { Text(strings.deleteUndecryptableTitle, fontWeight = FontWeight.Medium) },
                text = { Text(strings.deleteUndecryptableBody, fontSize = 14.sp) },
                confirmButton = {
                    TextButton(onClick = {
                        showUndecryptableDeleteConfirm = false
                        onDeleteUndecryptable()
                    }) {
                        Text(strings.deleteUndecryptable, color = HexDanger)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showUndecryptableDeleteConfirm = false }) {
                        Text(strings.cancel)
                    }
                }
            )
        }

        // Messages Feed
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            // Default chat backdrop: a quiet vertical wash so the chat never looks
            // like a bare black slab. A user wallpaper replaces it (an absolute
            // filesystem path must be wrapped in a File — Coil does not resolve
            // bare paths, which silently left the image unloaded).
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                if (isDark) HexDarkSurfaceElevated.copy(alpha = 0.55f) else HexLightSurfaceElevated.copy(alpha = 0.55f),
                                bg,
                                bg
                            )
                        )
                    )
            )
            if (!wallpaperUri.isNullOrBlank()) {
                Image(
                    painter = coil.compose.rememberAsyncImagePainter(model = java.io.File(wallpaperUri)),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().testTag("chat_wallpaper"),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
                // Quiet scrim: keeps bubbles, date chips and meta legible on any photo.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = if (isDark) 0.35f else 0.22f))
                )
            }
            if (filteredMessages.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(modifier = Modifier.clearAndSetSemantics { }) {
                        AnimatedCrystalLogo(size = 120.dp)
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = if (searchQuery.isNotBlank()) strings.noMessagesFound.replace("%s", searchQuery) else strings.sayHiTo.replace("%s", chat.name),
                        color = txtSec,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                    if (hasMoreMessages) {
                        Spacer(modifier = Modifier.height(8.dp))
                        if (isLoadingOlder) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = SpotifyGreen, strokeWidth = 2.dp)
                        } else {
                            TextButton(onClick = onLoadOlder, modifier = Modifier.testTag("load_earlier_btn")) {
                                Text(strings.loadEarlier, color = SpotifyGreen, fontSize = 13.sp)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    // MessageBubble owns the inter-message spacing (10dp for a new
                    // sender group, 2dp inside it); the list only adds a hairline.
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("messages_scroll_container")
                ) {
                    item(key = "load_earlier") {
                        if (hasMoreMessages) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isLoadingOlder) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = SpotifyGreen,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    TextButton(
                                        onClick = onLoadOlder,
                                        modifier = Modifier.testTag("load_earlier_btn")
                                    ) {
                                        Text(
                                            text = strings.loadEarlier,
                                            color = SpotifyGreen,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }
                    groupedMessages.forEach { (dateStr, msgs) ->
                    item(key = "date_$dateStr") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(
                                        color = if (isDark) HexDarkSurfaceElevated else HexLightSurfaceElevated,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .border(
                                        1.dp,
                                        if (isDark) HexDarkBorderSubtle else LightBorder,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = dateStr,
                                    color = txtSec,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    itemsIndexed(msgs, key = { _, msg -> msg.id }) { index, msg ->
                        val prevMsg = msgs.getOrNull(index - 1)
                        val isSameSenderAsPrev = prevMsg != null && prevMsg.sender == msg.sender && prevMsg.isMe == msg.isMe
                        MessageBubble(
                            message = msg,
                            isDark = isDark,
                            searchQuery = searchQuery,
                            isGroupedWithPrevious = isSameSenderAsPrev,
                            senderAva = chat.ava,
                            peerAvatarUrl = peerAvatarUrl,
                            peerName = chat.name,
                            allowReply = !isAiChat,
                            wideBubbles = isAiChat,
                            animateAppearance = searchQuery.isBlank() && msg.id == newestMessageId,
                            onDownloadVoice = onDownloadVoice,
                            onDownloadMedia = onDownloadMedia,
                            onRetry = { onRetryMessage(msg.id, msg.chatId, msg.text) },
                            onReply = {
                                replyingToMessage = it
                                // Reply and edit are mutually exclusive; both active
                                // sent edit first and left the stale reply armed.
                                editingMessage = null
                            },
                            onEdit = {
                                editingMessage = it
                                replyingToMessage = null
                            },
                            onDelete = { messageToDelete = it },
                            onDeleteForMe = { onDeleteMessageForMe(it.id) },
                            onDeleteUndecryptable = { onDeleteUndecryptableMessage(it.id) },
                            onForward = { messageToForward = it },
                            onReaction = { msg, emoji -> onReaction(msg.id, emoji) },
                            onReplyTap = { replied ->
                                // Jump to the original: map the reply reference to the
                                // LazyColumn item index (date headers + load-earlier slot
                                // are separate items, see ChatListIndex).
                                val targetId = replied.replyToId
                                if (targetId.isNotBlank()) {
                                    val groupLists = groupedMessages.values.toList()
                                    val sizes = groupLists.map { it.size }
                                    var jumpIndex = -1
                                    for (g in groupLists.indices) {
                                        val pos = groupLists[g].indexOfFirst {
                                            it.serverMessageId == targetId || it.idempotencyKey == targetId
                                        }
                                        if (pos >= 0) {
                                            jumpIndex = com.example.util.ChatListIndex.indexOf(sizes, g, pos)
                                            break
                                        }
                                    }
                                    if (jumpIndex >= 0) {
                                        coroutineScope.launch { listState.animateScrollToItem(jumpIndex) }
                                    }
                                }
                            },
                            canReport = canModerateChat,
                            onReport = { reported ->
                                // Server messages.id is opaque TEXT: synced rows carry it in
                                // serverMessageId, local/optimistic rows in idempotencyKey.
                                reportTargetMessageId = reported.serverMessageId
                                    .ifBlank { reported.idempotencyKey }
                                    .takeIf { it.isNotBlank() }
                                showChatReportDialog = true
                            }
                        )
                    }
                }
                
                if (isTyping) {
                    item {
                        TypingBubble(isDark = isDark, name = chat.name)
                    }
                }
                // Tiny bottom anchor so scroll-to-bottom lands on the actual end of
                // the last message, even when an AI answer is taller than the screen.
                item(key = "bottom_anchor") {
                    Spacer(modifier = Modifier.height(1.dp))
                }
            }
            }

            // Jump back to the newest message whenever the user has scrolled up.
            ScrollToBottomButton(
                visible = showScrollToBottom && filteredMessages.isNotEmpty(),
                onClick = {
                    coroutineScope.launch {
                        listState.animateScrollToItem(bottomAnchorIndex)
                    }
                },
                headBg = headBg,
                border = border,
                txtMain = txtMain,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 10.dp)
            )
        }

        // AI Error Banner
        if (isAiChat && aiError != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(12.dp),
                color = HexDanger.copy(alpha = 0.15f),
                border = BorderStroke(1.dp, HexDanger.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = strings.aiErrorTitle,
                            tint = HexDanger,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = aiError.getLocalizedMessage(strings),
                            color = HexDanger,
                            fontSize = 13.sp,
                            lineHeight = 16.sp
                        )
                    }
                    IconButton(
                        onClick = onDismissAiError,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = strings.dismissError,
                            tint = HexDanger.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Replying quote bar preview
        if (replyingToMessage != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                color = if (isDark) DarkBgActive else LightBgActive,
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(28.dp)
                            .background(SpotifyGreen, RoundedCornerShape(2.dp))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            // Incoming rows carry the peer uid in `sender`; show the
                            // human name instead of a raw uid in the reply bar.
                            text = replyingToMessage?.let { msg ->
                                when {
                                    msg.isMe -> strings.you
                                    else -> chat.name.ifBlank { displayName }
                                }
                            }.orEmpty(),
                            color = SpotifyGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = replyingToMessage?.let { m ->
                                m.text.take(60).ifBlank {
                                    when (m.type) {
                                        "image" -> strings.photo
                                        "video" -> strings.video
                                        "voice" -> strings.voiceMessage
                                        else -> strings.attachment
                                    }
                                }
                            }.orEmpty(),
                            color = txtSec,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { replyingToMessage = null },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = strings.cancelReply,
                            tint = txtSec,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Editing banner preview
        if (editingMessage != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                color = if (isDark) HexShardTealContainer else LightBgActive,
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = null,
                        tint = SpotifyGreen,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = strings.editingMessage,
                        color = SpotifyGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { editingMessage = null },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = strings.cancelEdit,
                            tint = txtSec,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        val isImeVisible = WindowInsets.isImeVisible
        val bottomBarModifier = if (!isImeVisible) Modifier.navigationBarsPadding() else Modifier

        // Bottom Input bar (blocked chats show a calm hint instead of the composer)
        if (isChatBlocked) {
            ModerationBlockedInputHint(
                isDark = isDark,
                modifier = bottomBarModifier
            )
        } else {
            InputBarLayout(
                modifier = bottomBarModifier,
                isSending = isSending,
                mediaUploading = mediaUploading,
                isDark = isDark,
                chatId = chat.id,
                onSend = { sentText ->
                    val editMsg = editingMessage
                    if (editMsg != null) {
                        onEditMessage(editMsg.id, sentText)
                        editingMessage = null
                    } else {
                        val replyMsg = replyingToMessage
                        if (replyMsg != null) {
                            // Reply metadata travels inside the E2EE envelope: no
                            // plaintext "> @sender" prefix is inlined into the text.
                            onReplyMessageSent(sentText, replyMsg)
                            replyingToMessage = null
                        } else {
                            onMessageSent(sentText)
                        }
                    }
                },
                onTyping = onTyping,
                onAttachment = onAttachmentSent,
                onSendVoice = onSendVoiceMessage,
                onSendMedia = onSendMediaMessage,
                onSendLocation = onSendLocation,
                initialText = editingMessage?.text.orEmpty()
            )
        }
    }

    if (messageToDelete != null) {
        AlertDialog(
            onDismissRequest = { messageToDelete = null },
            title = { Text(strings.delete) },
            text = { Text(strings.deleteMessageConfirm) },
            confirmButton = {
                TextButton(onClick = {
                    messageToDelete?.let { onDeleteMessage(it.id) }
                    messageToDelete = null
                }) {
                    Text(strings.delete, color = HexDanger)
                }
            },
            dismissButton = {
                TextButton(onClick = { messageToDelete = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showAiSettingsDialog) {
        AiSettingsDialog(
            isRussian = isRussian,
            onDismiss = { showAiSettingsDialog = false },
            initialPersona = selectedAiModel
        )
    }

    if (messageToForward != null) {
        AlertDialog(
            onDismissRequest = { messageToForward = null },
            title = { Text(strings.forward) },
            text = {
                val forwardableChats = allChats.filter { it.id != chat.id }
                if (forwardableChats.isEmpty()) {
                    Text(strings.noOtherChatsAvailable)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                        items(forwardableChats, key = { it.id }) { targetChat ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val msg = messageToForward ?: return@clickable
                                        onForwardMessage(targetChat.id, msg)
                                        messageToForward = null
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(HexShardTealContainer, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = targetChat.name.take(2).uppercase(),
                                        color = HexShardOnTealContainer,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = targetChat.name,
                                    color = txtMain,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { messageToForward = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showChatBlockConfirm && canModerateChat) {
        ModerationBlockConfirmDialog(
            isDark = isDark,
            isBlocked = false,
            onDismiss = { showChatBlockConfirm = false },
            onConfirm = {
                showChatBlockConfirm = false
                onBlockPeer()
            }
        )
    }

    if (showChatReportDialog && canModerateChat) {
        ModerationReportDialog(
            isDark = isDark,
            busy = moderationBusy,
            onDismiss = { showChatReportDialog = false },
            onSubmit = { reason, details ->
                showChatReportDialog = false
                val messageId = reportTargetMessageId
                reportTargetMessageId = null
                onReportPeer(reason, details, messageId)
            }
        )
    }
}

private val UNDECRYPTABLE_MARKERS = listOf(
    "[Corrupt payload:",
    "[Decryption Error:",
    "[Message integrity verification failed:",
    "[⚠️ Security Alert:",
    "[Waiting for sender public key"
)

/** True when a row is a persisted decryption-failure marker rather than plaintext. */
internal fun isUndecryptableMessage(message: MessageEntity): Boolean =
    message.status == "integrity_error" || message.status == "tampered" ||
        com.example.util.TextSanitizer.looksLikeCiphertext(message.text) ||
        UNDECRYPTABLE_MARKERS.any { message.text.startsWith(it) }

/** Human explanation shown instead of raw ciphertext/error markers. */
internal fun undecryptableMessageText(message: MessageEntity, isRussian: Boolean): String {
    val strings = LocalizationManager.getStrings(if (isRussian) AppLanguage.RUSSIAN else AppLanguage.ENGLISH)
    return when {
        message.text.startsWith("[⚠️ Security Alert:") -> strings.messageSignatureInvalid
        message.text.startsWith("[Waiting for sender public key") -> strings.waitingForSenderKey
        else -> strings.messageDecryptFailed
    }
}

@Composable
fun MessageBubble(
    message: MessageEntity,
    isDark: Boolean,
    searchQuery: String = "",
    isGroupedWithPrevious: Boolean = false,
    senderAva: String = "",
    peerAvatarUrl: String? = null,
    peerName: String = "",
    // AI transcripts are plaintext rows without envelope support: replying there
    // would silently drop the quote, so the action is hidden for AI chats.
    allowReply: Boolean = true,
    // AI answers carry code blocks and tables; 280dp squeezed them into a
    // vertical sliver, so assistant chats get a wider bubble.
    wideBubbles: Boolean = false,
    animateAppearance: Boolean = false,
    onDownloadVoice: suspend (String, String) -> ByteArray? = { _, _ -> null },
    onDownloadMedia: suspend (String, String) -> ByteArray? = { _, _ -> null },
    onRetry: () -> Unit = {},
    onReply: (MessageEntity) -> Unit = {},
    onCopy: (MessageEntity) -> Unit = {},
    onForward: (MessageEntity) -> Unit = {},
    onReaction: (MessageEntity, String) -> Unit = { _, _ -> },
    onEdit: (MessageEntity) -> Unit = {},
    onDelete: (MessageEntity) -> Unit = {},
    onDeleteForMe: (MessageEntity) -> Unit = {},
    onDeleteUndecryptable: (MessageEntity) -> Unit = {},
    onReplyTap: (MessageEntity) -> Unit = {},
    canReport: Boolean = false,
    onReport: (MessageEntity) -> Unit = {}
) {
    var expanded by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val strings = LocalStrings.current
    val context = LocalContext.current
    val undecryptable = isUndecryptableMessage(message)
    val myUid = remember(context) { com.example.data.SecurePrefsManager.getUserId(context) }
    val reactionChips = remember(message.reactions, myUid) {
        com.example.util.MessageReactions.parse(message.reactions, myUid)
    }

    val bubbleColor = if (message.isMe) {
        if (isDark) DarkBubbleMe else LightBubbleMe
    } else {
        if (isDark) DarkBubbleOther else LightBubbleOther
    }
    
    val txtColor = if (message.isMe) {
        HexOnBubbleMe
    } else {
        if (isDark) DarkTxtMain else LightTxtMain
    }
    val metaColor = if (message.isMe) {
        HexOnBubbleMe.copy(alpha = 0.82f)
    } else {
        if (isDark) DarkTxtSec else LightTxtSec
    }

    val bubbleShape = when {
        isGroupedWithPrevious -> RoundedCornerShape(16.dp)
        message.isMe -> RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 16.dp,
            bottomStart = 16.dp,
            bottomEnd = 4.dp
        )
        else -> RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 16.dp,
            bottomStart = 4.dp,
            bottomEnd = 16.dp
        )
    }

    val bubbleAlignment = if (message.isMe) Alignment.CenterEnd else Alignment.CenterStart

    // Animate only genuinely new messages; history and LazyColumn recycles stay still.
    val shouldAnimateOnAppear = remember(message.id) { animateAppearance }
    var appeared by rememberSaveable(message.id) { mutableStateOf(!shouldAnimateOnAppear) }
    LaunchedEffect(message.id) {
        if (shouldAnimateOnAppear) appeared = true
    }
    val animatedAlpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing),
        label = "bubble_fade"
    )
    val bubbleLift by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing),
        label = "bubble_rise"
    )

    val topPadding = if (isGroupedWithPrevious) 2.dp else 10.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding)
            .graphicsLayer(alpha = animatedAlpha, translationY = (1f - bubbleLift) * 8f),
        contentAlignment = bubbleAlignment
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            if (!message.isMe) {
                if (!isGroupedWithPrevious) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(
                                color = HexShardTealContainer,
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (peerAvatarUrl != null) {
                            coil.compose.AsyncImage(
                                model = peerAvatarUrl,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop
                            )
                        } else {
                            Text(
                                text = senderAva.ifBlank { message.sender.take(2).uppercase() },
                                color = HexShardOnTealContainer,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                } else {
                    Spacer(modifier = Modifier.width(36.dp))
                }
            }

            Column(
                modifier = Modifier.widthIn(max = if (wideBubbles) 340.dp else 280.dp),
                horizontalAlignment = if (message.isMe) Alignment.End else Alignment.Start
            ) {
                Box {
                    Box(
                        modifier = Modifier
                            .border(
                                1.dp,
                                if (message.isMe) HexDarkBubbleMeBorder else HexDarkBubbleOtherBorder,
                                bubbleShape
                            )
                            .background(bubbleColor, shape = bubbleShape)
                            .semantics {
                                onLongClick(label = strings.more) {
                                    expanded = true
                                    true
                                }
                            }
                            .pointerInput(Unit) {
                                // Custom long-press that ignores child gesture consumption:
                                // clickable/link children inside the bubble (MarkdownText)
                                // otherwise swallow the press and the context menu never
                                // opens on text messages.
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    var longPressFired = false
                                    try {
                                        withTimeout(viewConfiguration.longPressTimeoutMillis) {
                                            waitForUpOrCancellation()
                                        }
                                    } catch (_: PointerEventTimeoutCancellationException) {
                                        longPressFired = true
                                    }
                                    if (longPressFired) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        expanded = true
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                    Column {
                        if (message.forwardedFrom.isNotBlank()) {
                            Text(
                                text = "${strings.forwardedFrom} ${message.forwardedFrom}",
                                color = txtColor.copy(alpha = 0.78f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                        if (message.replyToText.isNotBlank()) {
                            // replyToSender is relative to the reply's author: "me" means
                            // the replier quoted their own message; otherwise it is the
                            // peer's uid. Resolve it from the reader's side so both
                            // devices show the real author (previously the peer saw "You"
                            // on every incoming quote of their own message).
                            val replyAuthor = when {
                                message.replyToSender == "me" ->
                                    if (message.isMe) strings.you else peerName.ifBlank { message.sender }
                                message.replyToSender.isNotBlank() && message.replyToSender == myUid -> strings.you
                                else -> peerName.ifBlank { message.replyToSender }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (message.isMe) HexOnBubbleMe.copy(alpha = 0.14f)
                                        else if (isDark) HexDarkSurfaceElevated else LightBgActive
                                    )
                                    .clickable { onReplyTap(message) }
                                    .padding(horizontal = 6.dp, vertical = 5.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.dp)
                                            .height(30.dp)
                                            .background(
                                                if (message.isMe) HexOnBubbleMe.copy(alpha = 0.85f) else SpotifyGreen,
                                                RoundedCornerShape(2.dp)
                                            )
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Column {
                                        Text(
                                            text = replyAuthor,
                                            color = if (message.isMe) HexOnBubbleMe else SpotifyGreen,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = message.replyToText,
                                            color = txtColor.copy(alpha = 0.85f),
                                            fontSize = 11.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(5.dp))
                        }
                        if (message.type == "call") {
                            // System-style centered entry: no bubble, no icons.
                            Text(
                                text = message.text,
                                color = com.example.ui.theme.HexTextSecondary,
                                fontSize = 12.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            )
                        } else if (message.type == "voice" && message.audioUrl != null) {
                            VoiceMessagePayload(
                                audioUrl = message.audioUrl,
                                duration = message.duration ?: 0,
                                isDark = isDark,
                                txtColor = txtColor,
                                onDownloadVoice = { url -> onDownloadVoice(url, message.idempotencyKey) }
                            )
                        } else if (message.type == "location") {
                            LocationMessagePayload(
                                rawText = message.text,
                                isDark = isDark,
                                txtColor = txtColor
                            )
                        } else if ((message.type == "image" || message.type == "video") && message.audioUrl != null) {
                            MediaPayload(
                                type = message.type,
                                url = message.audioUrl,
                                isDark = isDark,
                                txtColor = txtColor,
                                onDownloadMedia = { url -> onDownloadMedia(url, message.idempotencyKey) }
                            )
                        } else {
                            // Media rows whose URL never made it into the encrypted
                            // envelope (senders before v1.16.1) render as a labeled
                            // stub card; their raw "📷 Photo" text is suppressed —
                            // emoji turn to tofu under the SansSerif typography.
                            val mediaStubType = when (message.type) {
                                "image", "video", "voice" -> message.type
                                else -> null
                            }
                            val isMediaStub = mediaStubType != null &&
                                message.isAttachment && message.audioUrl == null
                            if (isMediaStub) {
                                AttachmentPayload(
                                    label = when (mediaStubType) {
                                        "image" -> strings.photo
                                        "video" -> strings.video
                                        else -> strings.voiceMessage
                                    },
                                    subtitle = strings.mediaUnavailable,
                                    isDark = isDark,
                                    textColor = txtColor
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            } else if (message.isAttachment) {
                                AttachmentPayload(
                                    label = strings.attachment,
                                    subtitle = message.text.takeIf { it.isNotBlank() && it != "Attachment" }.orEmpty(),
                                    isDark = isDark,
                                    textColor = txtColor
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                            if (message.text.isNotBlank() && !isMediaStub &&
                                (!message.isAttachment || message.text != "Attachment")
                            ) {
                                val rawText = message.text
                                val displayText = when {
                                    message.idempotencyKey.startsWith("init_saved_msg_") -> strings.welcomeSavedMessages
                                    message.idempotencyKey.startsWith("init_ai_welcome_hexagon_") -> strings.welcomeAiHexagon
                                    message.idempotencyKey.startsWith("init_ai_welcome_ventaxis_") -> strings.welcomeAiVentaxis
                                    undecryptable -> undecryptableMessageText(message, strings == RussianStrings)
                                    else -> rawText
                                }
                                if (searchQuery.isNotBlank() && displayText.contains(searchQuery, ignoreCase = true)) {
                                    val startIndex = displayText.indexOf(searchQuery, ignoreCase = true)
                                    val endIndex = startIndex + searchQuery.length
                                    val highlightBg = HexShardTeal.copy(alpha = 0.35f)
                                    val annotatedString = buildAnnotatedString {
                                        append(displayText.substring(0, startIndex))
                                        withStyle(style = SpanStyle(background = highlightBg)) {
                                            append(displayText.substring(startIndex, endIndex))
                                        }
                                        append(displayText.substring(endIndex))
                                    }
                                    Text(
                                        text = annotatedString,
                                        color = txtColor,
                                        fontSize = 14.sp,
                                        lineHeight = 19.sp
                                    )
                                } else {
                                    MarkdownText(
                                        text = displayText,
                                        color = txtColor,
                                        isDark = isDark
                                    )
                                }
                            }
                        }
                    }
                }
                
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier.background(if (isDark) HexDarkSurfaceElevated else LightBgSurface)
                ) {
                    // Quick reactions: one tap places/replaces/removes the caller's reaction.
                    if (!undecryptable) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            com.example.util.MessageReactions.QUICK_EMOJIS.forEach { emoji ->
                                val mineEmoji = reactionChips.any { it.emoji == emoji && it.mine }
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(if (mineEmoji) HexShardTealContainer else Color.Transparent)
                                        .clickable {
                                            expanded = false
                                            onReaction(message, emoji)
                                        }
                                        .testTag("message_quick_reaction_$emoji"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(emoji, fontSize = 18.sp)
                                }
                            }
                        }
                    }
                    // Reply/copy/forward/edit on an undecryptable marker would copy or
                    // re-encrypt the placeholder text; only deletion makes sense there.
                    if (!undecryptable) {
                        if (allowReply) {
                            DropdownMenuItem(
                                text = { Text(strings.reply) },
                                onClick = {
                                    expanded = false
                                    onReply(message)
                                },
                                leadingIcon = { Icon(Icons.Default.Reply, null) }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(strings.copy) },
                            onClick = {
                                expanded = false
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = ClipData.newPlainText("HexShard message", message.text)
                                clipboard.setPrimaryClip(clip)
                                Toast.makeText(context, strings.copy, Toast.LENGTH_SHORT).show()
                                onCopy(message)
                            },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null) }
                        )
                        DropdownMenuItem(
                            text = { Text(strings.forward) },
                            onClick = {
                                expanded = false
                                onForward(message)
                            },
                            leadingIcon = { Icon(Icons.Default.ArrowForward, null) }
                        )
                    }
                    if (message.isMe) {
                        // Editing only applies to the text part: voice/location/media
                        // payloads would lose their structured rendering after an edit.
                        val canEditMessage = message.type == "text"
                        if (canEditMessage && !undecryptable) {
                            DropdownMenuItem(
                                text = { Text(strings.edit) },
                                onClick = {
                                    expanded = false
                                    onEdit(message)
                                },
                                leadingIcon = { Icon(Icons.Default.Edit, null) }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(strings.delete, color = HexDanger) },
                            onClick = {
                                expanded = false
                                onDelete(message)
                            },
                            leadingIcon = { Icon(Icons.Default.Delete, null, tint = HexDanger) }
                        )
                    }
                    // Incoming peer messages can be reported from the same long-press menu.
                    if (canReport && !message.isMe) {
                        DropdownMenuItem(
                            text = { Text(strings.reportAction) },
                            onClick = {
                                expanded = false
                                onReport(message)
                            },
                            leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                            modifier = Modifier.testTag("message_report_action")
                        )
                    }
                    // Local-only delete works for own and peer messages alike.
                    // Undecryptable rows: no server delete (the ciphertext is useless),
                    // just drop the local row.
                    DropdownMenuItem(
                        text = { Text(if (undecryptable) strings.delete else strings.deleteMessageForMe) },
                        onClick = {
                            expanded = false
                            if (undecryptable) onDeleteUndecryptable(message) else onDeleteForMe(message)
                        },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        modifier = Modifier.testTag("message_delete_for_me")
                    )
                }
            }
            if (reactionChips.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    reactionChips.take(4).forEach { chip ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (chip.mine) HexShardTealContainer
                                    else if (isDark) HexDarkSurface else LightBgSurface
                                )
                                .clickable { onReaction(message, chip.emoji) }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                .testTag("reaction_chip_${message.id}_${chip.emoji}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(chip.emoji, fontSize = 12.sp)
                            if (chip.count > 1) {
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = chip.count.toString(),
                                    color = if (chip.mine) HexShardOnTealContainer else (if (isDark) DarkTxtMain else LightTxtMain),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (message.isMe) {
                    when (message.status) {
                        "sending" -> {
                            val infiniteTransition = rememberInfiniteTransition(label = "sending_pulse")
                            val alpha by infiniteTransition.animateFloat(
                                initialValue = 0.3f,
                                targetValue = 1f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(800, easing = LinearEasing),
                                    repeatMode = RepeatMode.Reverse
                                ),
                                label = "sending_alpha"
                            )
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = strings.messageSending,
                                tint = metaColor.copy(alpha = alpha),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        "sent" -> {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = strings.messageSent,
                                tint = metaColor,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        "delivered" -> {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = strings.messageDelivered,
                                tint = metaColor,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        "read" -> {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = strings.messageRead,
                                tint = if (message.isMe) HexOnBubbleMe else HexShardTeal,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        "error" -> {
                            Text(
                                "${strings.failedToSend} - ${strings.retry}",
                                color = HexDanger,
                                fontSize = 11.sp,
                                modifier = Modifier.clickable { onRetry() }
                            )
                        }
                        "pending", "waiting_key" -> {
                            // Offline queue / waiting for the peer's public key: the user
                            // must see the message is NOT delivered yet.
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = strings.messageQueued,
                                tint = metaColor.copy(alpha = 0.55f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    if (message.status != "error") {
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                }
                if (message.status != "error") {
                    Text(
                        text = com.example.util.MessageTime.normalize(message.time),
                        color = metaColor,
                        fontSize = 11.sp,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                if (message.editedAt > 0L) {
                    Text(
                        text = strings.edited,
                        color = metaColor,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                }
                if (!message.isMe && (!message.signatureValid || message.status == "integrity_error" || message.status == "key_rotated")) {
                    Spacer(modifier = Modifier.width(4.dp))
                    val unverifiedLabel = strings.unverified
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = unverifiedLabel,
                        tint = HexWarning,
                        modifier = Modifier.size(11.dp)
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = unverifiedLabel,
                        color = HexWarning,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        }
    }
}

@Composable
fun AttachmentPayload(
    label: String,
    subtitle: String,
    isDark: Boolean,
    textColor: Color = if (isDark) Color.White else Color.Black
) {
    val strings = LocalStrings.current
    // Elegant attachment banner frame — real data only (vector icon + label),
    // never a hardcoded mockup: a leaked placeholder looked like a fake PDF card.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.05f))
            .padding(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.InsertDriveFile,
                contentDescription = strings.attachmentDocument,
                tint = textColor,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = label,
                    color = textColor,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = textColor.copy(alpha = 0.72f),
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
fun LocationMessagePayload(
    rawText: String,
    isDark: Boolean,
    txtColor: Color
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val locationData = remember(rawText) { com.example.util.LocationPayload.fromJson(rawText) }
    val strings = LocalStrings.current

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.05f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = locationData != null) {
                locationData?.let { loc ->
                    try {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(loc.geoUri)
                        ).apply {
                            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        timber.log.Timber.w(e, "Cannot open map application for geo uri")
                        android.widget.Toast.makeText(
                            context,
                            strings.noMapAppFound,
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.LocationOn,
                    contentDescription = null,
                    tint = txtColor,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.sharedLocation,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = txtColor
                )
                if (locationData != null) {
                    Text(
                        text = String.format(
                            java.util.Locale.US,
                            strings.locationShortCoordinatesFormat,
                            locationData.latitude,
                            locationData.longitude,
                            locationData.accuracy
                        ),
                        fontSize = 11.sp,
                        color = txtColor.copy(alpha = 0.82f)
                    )
                } else {
                    Text(
                        text = strings.invalidLocationData,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            if (locationData != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = strings.openInMaps,
                    tint = txtColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun InputBarLayout(
    modifier: Modifier = Modifier,
    isSending: Boolean,
    mediaUploading: Int = 0,
    isDark: Boolean,
    chatId: Int,
    onSend: (String) -> Unit,
    onAttachment: () -> Unit,
    onSendVoice: (java.io.File, Int) -> Unit,
    onSendMedia: (android.net.Uri, String) -> Unit = { _, _ -> },
    onSendLocation: (com.example.util.LocationPayload) -> Unit = {},
    onTyping: () -> Unit = {},
    initialText: String = ""
) {
    // Per-chat drafts: persisted so switching chats / closing the app never loses
    // half-typed text. Editing mode (initialText non-empty) never overwrites drafts.
    val draftContext = androidx.compose.ui.platform.LocalContext.current
    val draftPrefs = remember(draftContext) { com.example.data.SecurePrefsManager.getPrefs(draftContext) }
    // Chat ids are local to an account, so the persisted key must carry the
    // account id: otherwise a draft from account A could surface in account B's
    // chat with the same local id after an account switch on one device.
    val draftAccountId = remember(draftContext) { com.example.data.SecurePrefsManager.getUserId(draftContext) }
    val draftKey = "chat_draft_${draftAccountId}_$chatId"
    var text by rememberSaveable(chatId) { mutableStateOf("") }
    LaunchedEffect(chatId, initialText) {
        if (initialText.isNotEmpty()) {
            text = initialText
        } else {
            // Restore the saved draft — also when leaving edit mode: editing
            // never overwrites or drops the draft.
            val restored = draftPrefs.getString(draftKey, "") ?: ""
            text = restored
            com.example.data.ChatDrafts.set(chatId, restored)
        }
    }
    // Persist the draft off the keystroke path: EncryptedSharedPreferences
    // encrypts on every put, which jankes typing in long drafts. The live
    // in-memory mirror (chat list preview) updates immediately.
    LaunchedEffect(chatId, text, initialText) {
        if (initialText.isEmpty()) {
            if (text.isBlank()) {
                // Clearing must hit prefs immediately: the chat list falls back to
                // prefs when the live map has no entry, and nothing would re-emit
                // for the row to recompose.
                draftPrefs.edit().remove(draftKey).apply()
            } else {
                delay(250)
                draftPrefs.edit().putString(draftKey, text).apply()
            }
        }
    }
    // Flush the latest typing on dispose (switching chats / leaving the screen)
    // so the 250ms debounce never drops the tail of a draft.
    val latestDraftText by androidx.compose.runtime.rememberUpdatedState(text)
    val latestInitialText by androidx.compose.runtime.rememberUpdatedState(initialText)
    androidx.compose.runtime.DisposableEffect(chatId) {
        onDispose {
            if (latestInitialText.isEmpty()) {
                if (latestDraftText.isBlank()) draftPrefs.edit().remove(draftKey).apply()
                else draftPrefs.edit().putString(draftKey, latestDraftText).apply()
            }
        }
    }
    val strings = LocalStrings.current
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec
    val border = if (isDark) DarkBorder else LightBorder
    val bg = if (isDark) DarkBgSurface else LightBgSurface

    val kbController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val isImeVisible = WindowInsets.isImeVisible

    LaunchedEffect(isImeVisible) {
        if (isImeVisible) {
            bringIntoViewRequester.bringIntoView()
        }
    }
    
    val voiceHelper = remember { VoiceMessageHelper(context) }
    var isRecording by remember { mutableStateOf(false) }
    var recordDuration by remember { mutableIntStateOf(0) }

    var showLocationConfirmDialog by remember { mutableStateOf(false) }
    var previewLocation by remember { mutableStateOf<com.example.util.LocationPayload?>(null) }
    var isFetchingLocation by remember { mutableStateOf(false) }
    var locationJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun triggerLocationFlow() {
        locationJob?.cancel()
        showLocationConfirmDialog = true
        isFetchingLocation = true
        previewLocation = null
        locationJob = coroutineScope.launch {
            val loc = try {
                com.example.util.LocationHelper.getCurrentLocation(context)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                timber.log.Timber.w(e, "Location preview failed")
                null
            }
            previewLocation = loc
            isFetchingLocation = false
        }
    }

    DisposableEffect(Unit) {
        onDispose { locationJob?.cancel() }
    }

    val mediaPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val mimeType = context.contentResolver.getType(uri)
            val type = if (mimeType?.startsWith("video") == true) "video" else "image"
            onSendMedia(uri, type)
        }
    }

    val locationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[android.Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                      perms[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            triggerLocationFlow()
        } else {
            android.widget.Toast.makeText(
                context,
                strings.locationPermissionRequired,
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    var showAttachmentMenu by remember { mutableStateOf(false) }
    var showEmojiPicker by remember { mutableStateOf(false) }

    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            // The long-press gesture that opened the permission dialog is already
            // over; recording must only start on an active hold, never automatically.
            android.widget.Toast.makeText(
                context,
                strings.micPermissionGrantedHoldAgain,
                android.widget.Toast.LENGTH_SHORT
            ).show()
        } else {
            android.widget.Toast.makeText(context, strings.micPermissionRequired, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun startVoiceRecording() {
        if (!isRecording) {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) {
                isRecording = true
                recordDuration = 0
                voiceHelper.startRecording()
            } else {
                permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    fun stopVoiceRecording(send: Boolean) {
        if (isRecording) {
            isRecording = false
            if (send) {
                val file = voiceHelper.stopRecording()
                if (file != null) {
                    onSendVoice(file, recordDuration)
                }
            } else {
                voiceHelper.cancelRecording()
            }
        }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            while (recordDuration < 120) {
                kotlinx.coroutines.delay(1000)
                recordDuration++
            }
            // Auto stop at 120 seconds
            stopVoiceRecording(send = true)
        }
    }

    val voiceButtonLabel = if (isRecording) strings.stopRecording else strings.recordVoice

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoViewRequester)
            .drawBehind {
                drawLine(
                    color = border,
                    start = Offset(0f, 0f),
                    end = Offset(size.width, 0f),
                    strokeWidth = 1.dp.toPx()
                )
            },
        color = bg
    ) {
        // Media uploads stream in the background — show a non-blocking chip so the
        // owner knows the file is on its way while typing stays fully available.
        if (mediaUploading > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, start = 12.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = SpotifyGreen
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = strings.mediaUploading,
                    color = txtSec,
                    fontSize = 12.sp
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Quiet ghost actions: no filled circles competing with the composer.
            // Clip / Paperclip button with Dropdown menu
            Box {
                IconButton(
                    onClick = { showAttachmentMenu = true },
                    modifier = Modifier.testTag("attachment_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.AttachFile,
                        contentDescription = strings.attachFile,
                        tint = txtSec,
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = showAttachmentMenu,
                    onDismissRequest = { showAttachmentMenu = false },
                    modifier = Modifier.background(if (isDark) HexDarkSurfaceElevated else LightBgSurface)
                ) {
                    DropdownMenuItem(
                        text = { Text("${strings.photo} / ${strings.video}", color = txtMain) },
                        leadingIcon = { Icon(Icons.Default.Image, contentDescription = null, tint = SpotifyGreen) },
                        onClick = {
                            showAttachmentMenu = false
                            mediaPickerLauncher.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo
                                )
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.sharedLocation, color = txtMain) },
                        leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null, tint = SpotifyGreen) },
                        onClick = {
                            showAttachmentMenu = false
                            if (com.example.util.LocationHelper.hasLocationPermission(context)) {
                                triggerLocationFlow()
                            } else {
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                                        android.Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            }
                        }
                    )
                }
            }

            // Emoji panel: one-tap insert into the composer (drafts + typing hint included).
            Box {
                IconButton(
                    onClick = { showEmojiPicker = true },
                    modifier = Modifier.testTag("emoji_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.EmojiEmotions,
                        contentDescription = strings.emoji,
                        tint = txtSec,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(
                    expanded = showEmojiPicker,
                    onDismissRequest = { showEmojiPicker = false },
                    modifier = Modifier.background(if (isDark) HexDarkSurfaceElevated else LightBgSurface)
                ) {
                    val emojis = listOf(
                        "😀", "😂", "😊", "😍", "😘", "😎", "🤔", "😅",
                        "😢", "😡", "😭", "🤯", "🥳", "😱", "🤩", "😇",
                        "👍", "👎", "👏", "🙏", "💪", "🤝", "👌", "❤️",
                        "🔥", "🎉", "✨", "💯", "🥰", "😉", "🤗", "😴"
                    )
                    emojis.chunked(8).forEach { rowEmojis ->
                        Row {
                            rowEmojis.forEach { emoji ->
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            val updated = (text + emoji).take(500)
                                            text = updated
                                            if (initialText.isEmpty()) {
                                                com.example.data.ChatDrafts.set(chatId, updated)
                                            }
                                            onTyping()
                                        }
                                        .testTag("emoji_pick_$emoji"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(emoji, fontSize = 18.sp)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            // Text field: soft rounded rect (not a full pill) with a hairline that
            // warms up to the accent only while there is something to send.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (isDark) HexDarkSurfaceInput else HexLightSurfaceInput)
                    .border(
                        width = 1.dp,
                        color = if (text.isNotBlank() || isRecording) SpotifyGreen.copy(alpha = 0.5f) else border,
                        shape = RoundedCornerShape(20.dp)
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (isRecording) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val infiniteTransition = rememberInfiniteTransition(label = "recording_pulse")
                        val alpha by infiniteTransition.animateFloat(
                            initialValue = 0.2f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(600, easing = LinearEasing),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "recording_alpha"
                        )
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(HexDanger.copy(alpha = alpha), CircleShape)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${strings.recording} ${recordDuration / 60}:${(recordDuration % 60).toString().padStart(2, '0')}",
                            color = HexDanger,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = strings.slideToCancel,
                            color = txtSec,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    if (text.isEmpty()) {
                        Text(
                            text = strings.messagePlaceholder,
                            color = if (isDark) DarkTxtSec else LightTxtSec,
                            fontSize = 14.sp
                        )
                    }

                    BasicTextField(
                        value = text,
                        onValueChange = { newValue ->
                            if (newValue.length <= 500) {
                                val changed = newValue != text
                                text = newValue
                                if (initialText.isEmpty()) {
                                    com.example.data.ChatDrafts.set(chatId, newValue)
                                }
                                // Throttled upstream: fire a peer typing hint while text grows.
                                if (changed && newValue.isNotBlank()) onTyping()
                            }
                        },
                        textStyle = TextStyle(
                            color = txtMain,
                            fontSize = 14.sp,
                            fontFamily = HexFontFamily
                        ),
                        cursorBrush = SolidColor(HexShardTeal),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Send
                        ),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (text.isNotBlank() && !isSending) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSend(text)
                                    text = ""
                                    if (initialText.isEmpty()) {
                                        draftPrefs.edit().remove(draftKey).apply()
                                        com.example.data.ChatDrafts.clear(chatId)
                                    }
                                }
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 100.dp)
                            .bringIntoViewRequester(bringIntoViewRequester)
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused) {
                                    coroutineScope.launch {
                                        bringIntoViewRequester.bringIntoView()
                                    }
                                }
                            }
                            .testTag("message_input_box")
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            // Send button or Microphone
            val isEnabled = text.isNotBlank() && !isSending
            if (text.isNotBlank()) {
                val animScale by animateFloatAsState(
                    targetValue = if (isEnabled) 1.0f else 0.85f,
                    animationSpec = tween(durationMillis = HexMotion.ENTER_MS, easing = HexMotion.Easing),
                    label = "btn_scale"
                )

                IconButton(
                    onClick = {
                        if (isEnabled) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSend(text)
                            text = ""
                            if (initialText.isEmpty()) {
                                draftPrefs.edit().remove(draftKey).apply()
                                com.example.data.ChatDrafts.clear(chatId)
                            }
                            kbController?.hide()
                            focusManager.clearFocus()
                        }
                    },
                    enabled = isEnabled,
                    modifier = Modifier
                        .graphicsLayer(scaleX = animScale, scaleY = animScale)
                        .testTag("send_message_btn")
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(
                                if (isEnabled) SpotifyGreen else if (isDark) HexDarkSurfaceHover else HexLightBorder,
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = strings.sendMessage,
                            tint = if (isEnabled) HexOnAccent else if (isDark) HexTextTertiary else HexLightTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = voiceButtonLabel
                            role = Role.Button
                            onClick(label = voiceButtonLabel) {
                                if (isRecording) {
                                    stopVoiceRecording(send = true)
                                } else {
                                    startVoiceRecording()
                                }
                                true
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { startVoiceRecording() },
                                onDrag = { change: PointerInputChange, dragAmount: Offset ->
                                    if (isRecording && change.position.x < -100f) {
                                        stopVoiceRecording(send = false)
                                    }
                                },
                                onDragEnd = { stopVoiceRecording(send = true) },
                                onDragCancel = { stopVoiceRecording(send = false) }
                            )
                        }
                        .testTag("voice_message_btn"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(if (isRecording) HexDanger else SpotifyGreen, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = null,
                            tint = HexOnAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    if (showLocationConfirmDialog) {
        AlertDialog(
            onDismissRequest = {
                locationJob?.cancel()
                isFetchingLocation = false
                showLocationConfirmDialog = false
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = SpotifyGreen)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = strings.sharedLocation,
                        fontWeight = FontWeight.Medium
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isFetchingLocation) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(vertical = 12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = SpotifyGreen,
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = strings.acquiringGpsCoordinates,
                                fontSize = 13.sp
                            )
                        }
                    } else if (previewLocation != null) {
                        previewLocation?.let { loc ->
                            Text(
                                text = String.format(
                                    java.util.Locale.US,
                                    strings.locationCoordinatesFormat,
                                    loc.latitude,
                                    loc.longitude,
                                    loc.accuracy
                                ),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = strings.locationPrivacyNotice,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Text(
                            text = strings.locationAcquireFailed,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val loc = previewLocation
                        if (loc != null) {
                            showLocationConfirmDialog = false
                            onSendLocation(loc)
                        }
                    },
                    enabled = previewLocation != null && !isFetchingLocation,
                    colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen)
                ) {
                    Text(
                        text = strings.sendLocationAction,
                        color = HexOnAccent,
                        fontWeight = FontWeight.Medium
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    locationJob?.cancel()
                    isFetchingLocation = false
                    showLocationConfirmDialog = false
                }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@Composable
fun EmptyStatePlaceholder(isDark: Boolean) {
    val strings = LocalStrings.current
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Display beautiful custom generated hero banner
        Image(
            painter = painterResource(id = R.drawable.img_chat_empty_hero_1782160410030),
            contentDescription = null,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .height(168.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, HexDarkBorder, RoundedCornerShape(16.dp)),
            contentScale = ContentScale.Crop
        )

        Spacer(modifier = Modifier.height(28.dp))

        HexagonLogo(size = 48.dp)

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = strings.welcomeHexShard,
            color = txtMain,
            fontSize = 20.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = HexFontFamily,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = strings.welcomeHexShardDesc,
            color = txtSec,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 340.dp),
            lineHeight = 20.sp
        )
    }
}

@Composable
fun OnlinePulseDot(
    modifier: Modifier = Modifier,
    isDark: Boolean = true
) {
    val borderColor = if (isDark) DarkBg else LightBg
    Box(
        modifier = modifier
            .size(11.dp)
            .background(borderColor, shape = CircleShape)
            .padding(1.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(HexOnlineGreen, shape = CircleShape)
        )
    }
}

@Composable
private fun ScrollToBottomButton(
    visible: Boolean,
    onClick: () -> Unit,
    headBg: Color,
    border: Color,
    txtMain: Color,
    modifier: Modifier = Modifier
) {
    val strings = LocalStrings.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(HexMotion.ENTER_MS)) + scaleIn(tween(HexMotion.ENTER_MS)),
        exit = fadeOut(tween(HexMotion.PRESS_MS)) + scaleOut(tween(HexMotion.PRESS_MS)),
        modifier = modifier
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = headBg,
            border = BorderStroke(1.dp, border),
            shadowElevation = 4.dp,
            modifier = Modifier
                .size(48.dp)
                .testTag("scroll_to_bottom_btn")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = strings.jumpToLatestMessage,
                    tint = txtMain,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
fun HexagonLogo(size: Dp = 24.dp) {
    val strings = LocalStrings.current
    Box(modifier = Modifier.clearAndSetSemantics { }) {
        BrandLogo(size = size, contentDescription = strings.appName)
    }
}

@Composable
fun JumpingTypingIndicator(color: Color, modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "jumping")

    @Composable
    fun Dot(delayMillis: Int) {
        val translationY by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = -3f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = 900
                    0f at 0 with HexMotion.Easing
                    -3f at 220 with HexMotion.Easing
                    0f at 440 with HexMotion.Easing
                    0f at 900
                },
                repeatMode = RepeatMode.Restart,
                initialStartOffset = StartOffset(delayMillis)
            ),
            label = "translationY"
        )
        Box(
            modifier = Modifier
                .padding(horizontal = 1.dp)
                .size(4.dp)
                .graphicsLayer(translationY = translationY)
                .background(color, CircleShape)
        )
    }

    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Dot(0)
        Dot(150)
        Dot(300)
    }
}

@Composable
fun TypingBubble(isDark: Boolean, name: String) {
    val strings = LocalStrings.current
    val bubbleColor = if (isDark) DarkBubbleOther else LightBubbleOther
    
    val bubbleShape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomStart = 4.dp,
        bottomEnd = 16.dp
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Column(modifier = Modifier.padding(start = 36.dp)) {
            Text(
                "$name ${strings.typing}",
                color = if (isDark) DarkTxtSec else LightTxtSec,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
            )
            Box(
                modifier = Modifier
                    .border(1.dp, HexDarkBubbleOtherBorder, bubbleShape)
                    .background(bubbleColor, shape = bubbleShape)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                JumpingTypingIndicator(color = HexShardTeal)
            }
        }
    }
}

@Composable
fun VoiceMessagePayload(
    audioUrl: String, 
    duration: Int, 
    isDark: Boolean, 
    txtColor: Color,
    onDownloadVoice: suspend (String) -> ByteArray? = { null }
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val playerHelper = remember { AudioPlayerHelper(context) }
    val isPlaying by playerHelper.isPlaying.collectAsStateWithLifecycle()
    val currentPosition by playerHelper.currentPosition.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val strings = LocalStrings.current
    
    var isLoading by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            playerHelper.stopAudio()
        }
    }

    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            playerHelper.updateProgress()
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.widthIn(min = 160.dp).padding(8.dp)
    ) {
        if (isLoading) {
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.size(48.dp).padding(8.dp),
                color = txtColor,
                strokeWidth = 2.dp
            )
        } else {
            IconButton(
                onClick = {
                    if (isPlaying) {
                        playerHelper.pauseAudio()
                    } else {
                        isLoading = true
                        coroutineScope.launch {
                            val bytes = onDownloadVoice(audioUrl)
                            isLoading = false
                            if (bytes != null) {
                                playerHelper.playAudio(bytes) {
                                    // Complete
                                }
                            } else {
                                val reason = com.example.data.repository.AttachmentRepository.DownloadDiagnostics.lastReason
                                android.widget.Toast.makeText(
                                    context,
                                    strings.audioLoadFailed + (reason?.let { " ($it)" } ?: ""),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) strings.pause else strings.play,
                    tint = txtColor,
                    modifier = Modifier.size(32.dp)
                )
            }
        }
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Row(verticalAlignment = Alignment.Bottom) {
            // Simple Waveform visualization
            Row(
                modifier = Modifier.weight(1f).height(32.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val barsCount = 20
                val progressPercent = if (duration > 0) currentPosition / (duration * 1000f) else 0f
                
                for (i in 0 until barsCount) {
                    val barProgress = i.toFloat() / barsCount
                    val barColor = if (barProgress <= progressPercent) txtColor else txtColor.copy(alpha = 0.3f)
                    val heightPercent = 0.3f + 0.7f * Math.abs(Math.sin((i + 1) * 1.5))
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight(heightPercent.toFloat())
                            .background(barColor, CircleShape)
                    )
                }
            }
            
            Spacer(modifier = Modifier.width(12.dp))
            
            // Timer
            val displayTime = if (isPlaying) (currentPosition / 1000) else duration
            Text(
                text = "${displayTime / 60}:${(displayTime % 60).toString().padStart(2, '0')}",
                color = txtColor,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun MediaPayload(
    type: String,
    url: String,
    isDark: Boolean,
    txtColor: Color,
    onDownloadMedia: suspend (String) -> ByteArray? = { null }
) {
    var mediaFile by remember { mutableStateOf<java.io.File?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var showViewer by remember { mutableStateOf(false) }
    var saveStatus by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var imageAspect by remember { mutableStateOf<Float?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val strings = LocalStrings.current

    LaunchedEffect(url) {
        isLoading = true
        mediaFile?.delete()
        mediaFile = null
        imageAspect = null
        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            var tempFile: java.io.File? = null
            try {
                val bytes = onDownloadMedia(url)
                if (bytes == null) null else {
                    val ext = if (type == "image") ".jpg" else ".mp4"
                    // Dedicated subfolder so the FileProvider path can stay narrow.
                    val mediaDir = java.io.File(context.cacheDir, "decrypted_media").apply { mkdirs() }
                    val file = java.io.File.createTempFile("decrypted_", ext, mediaDir)
                    tempFile = file
                    file.writeBytes(bytes)
                    // Owner report 2026-11-14: vertical photos were cropped into a fixed
                    // 200dp box. Decode the real dimensions off the main thread and let the
                    // bubble keep the image's own aspect ratio (clamped for usability).
                    val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                    val aspect = if (opts.outWidth > 0 && opts.outHeight > 0) {
                        opts.outWidth.toFloat() / opts.outHeight.toFloat()
                    } else null
                    tempFile = null
                    Pair(file, aspect)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                tempFile?.delete()
                throw e
            } catch (e: Exception) {
                tempFile?.delete()
                timber.log.Timber.w(e, "Failed to prepare downloaded media")
                null
            }
        }
        if (result != null) {
            mediaFile = result.first
            imageAspect = result.second
        } else {
            // Short failure code (KEY / DECRYPT / HTTP_403...) from the download
            // path, shown under the broken-image icon for the owner's diagnostics.
            loadError = com.example.data.repository.AttachmentRepository.DownloadDiagnostics.lastReason
        }
        isLoading = false
    }

    DisposableEffect(url) {
        onDispose {
            // Decrypted media must not accumulate in cacheDir forever.
            mediaFile?.delete()
        }
    }
    val aspectValue = imageAspect
    val bubbleHeight = when {
        type != "image" -> 200.dp
        aspectValue != null && aspectValue >= 1f -> (320.dp / aspectValue).coerceIn(120.dp, 320.dp)
        aspectValue != null -> (420.dp * aspectValue).coerceIn(200.dp, 420.dp)
        else -> 200.dp
    }

    if (showViewer && mediaFile != null && type == "image") {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showViewer = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable { showViewer = false },
                contentAlignment = Alignment.Center
            ) {
                coil.compose.AsyncImage(
                    model = mediaFile,
                    contentDescription = strings.fullScreenImage,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )
                Text(
                    text = saveStatus ?: strings.tapToClose,
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp)
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(bubbleHeight)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.06f)),
        contentAlignment = Alignment.Center
    ) {
        if (isLoading) {
            androidx.compose.material3.CircularProgressIndicator(color = txtColor)
        } else if (mediaFile != null) {
            if (type == "image") {
                coil.compose.AsyncImage(
                    model = mediaFile,
                    contentDescription = strings.photo,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { showViewer = true },
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
            } else {
                // Video placeholder (Thumbnail with play button)
                coil.compose.AsyncImage(
                    model = coil.request.ImageRequest.Builder(context)
                        .data(mediaFile)
                        .decoderFactory(coil.decode.VideoFrameDecoder.Factory())
                        .build(),
                    contentDescription = strings.video,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                        .clickable {
                            val file = mediaFile ?: return@clickable
                            try {
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.provider",
                                    file
                                )
                                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "video/*")
                                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                timber.log.Timber.e(e, "Failed to open video")
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = strings.playVideo,
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            // Save button: MediaStore on API 29+ (no permission), app dir fallback.
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(40.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .clickable {
                        val file = mediaFile ?: return@clickable
                        coroutineScope.launch {
                            saveStatus = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                saveMediaToGallery(context, file, type)
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = if (saveStatus != null) saveStatus else strings.saveMedia,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.BrokenImage,
                    contentDescription = strings.mediaLoadFailed,
                    tint = txtColor
                )
                Text(
                    text = strings.mediaLoadFailed + (loadError?.let { " ($it)" } ?: ""),
                    color = txtColor.copy(alpha = 0.82f),
                    fontSize = 11.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

/** Saves a decrypted media file to the device gallery (MediaStore) with a
 *  fallback to the app's external files dir. Returns a short user-facing status. */
fun saveMediaToGallery(context: android.content.Context, file: java.io.File, type: String): String {
    val strings = LocalizationManager.getStrings(LocalizationManager.currentLanguage.value)
    val savedToGallery = strings.savedToGallery
    val savedToAppFolder = strings.savedToAppFolder
    val saveFailed = strings.saveFailed
    return try {
        val isImage = type == "image"
        val collection = if (android.os.Build.VERSION.SDK_INT >= 29) {
            if (isImage) android.provider.MediaStore.Images.Media.getContentUri(
                android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY
            ) else android.provider.MediaStore.Video.Media.getContentUri(
                android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY
            )
        } else {
            if (isImage) android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            else android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "HexShard_${System.currentTimeMillis()}.${if (isImage) "jpg" else "mp4"}")
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, if (isImage) "image/jpeg" else "video/mp4")
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(collection, values)
        if (uri != null) {
            try {
                val out = context.contentResolver.openOutputStream(uri)
                    ?: throw java.io.IOException("MediaStore returned no output stream")
                out.use { stream ->
                    file.inputStream().use { it.copyTo(stream) }
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val done = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    context.contentResolver.update(uri, done, null, null)
                }
            } catch (e: Exception) {
                try { context.contentResolver.delete(uri, null, null) } catch (_: Exception) {}
                throw e
            }
            savedToGallery
        } else {
            val dir = java.io.File(context.getExternalFilesDir(null), "media").apply { mkdirs() }
            file.copyTo(java.io.File(dir, file.name), overwrite = true)
            savedToAppFolder
        }
    } catch (e: Exception) {
        timber.log.Timber.e(e, "Failed to save media")
        saveFailed
    }
}

/**
 * Central restriction check determining if calls are permissible for a given conversation.
 * Strictly blocks audio & video calls to:
 * 1. Saved Messages / Self
 * 2. HexShard AI / AI Assistant
 * 3. System announcements
 * 4. Empty / Invalid recipients
 */
fun canInitiateCall(chat: ChatEntity): Boolean {
    val type = chat.getConversationType()
    if (type == ConversationType.SAVED_MESSAGES ||
        type == ConversationType.AI_ASSISTANT ||
        type == ConversationType.SYSTEM
    ) {
        return false
    }
    return chat.recipientId.isNotBlank() && (type == ConversationType.DIRECT || type == ConversationType.GROUP)
}

