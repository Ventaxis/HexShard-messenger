package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.repository.BlockedUser
import com.example.data.repository.ModerationError
import com.example.data.repository.ModerationRepository
import com.example.ui.theme.HexDanger
import com.example.ui.theme.HexDarkBorder
import com.example.ui.theme.HexDarkSurface
import com.example.ui.theme.HexDarkSurfaceHover
import com.example.ui.theme.HexLightBorder
import com.example.ui.theme.HexLightSurface
import com.example.ui.theme.HexLightSurfaceHover
import com.example.ui.theme.HexLightTextPrimary
import com.example.ui.theme.HexLightTextSecondary
import com.example.ui.theme.HexOnAccent
import com.example.ui.theme.HexShardTealLight
import com.example.ui.theme.HexTextPrimary
import com.example.ui.theme.HexTextSecondary
import com.example.ui.theme.SpotifyGreen
import kotlinx.coroutines.launch

/**
 * UI state for the "Blocked users" dialog. Owned by the caller (a settings
 * state holder or [BlockedUsersDialogHost]); the dialog itself is stateless.
 */
sealed interface BlockedUsersUiState {
    data object Loading : BlockedUsersUiState
    data object Empty : BlockedUsersUiState

    data class Content(
        val users: List<BlockedUser>,
        val unblockingIds: Set<String> = emptySet(),
        val actionError: ModerationError? = null
    ) : BlockedUsersUiState

    data class Error(val error: ModerationError? = null) : BlockedUsersUiState
}

/**
 * Stateless dialog listing users blocked by the signed-in account.
 *
 * Localization is passed explicitly via [isRussian] (the shared
 * LocalizationManager strings are wired later); all visible copy lives in this file.
 * Test tags: `blocked_users_dialog`, `blocked_user_item_<id>`, `blocked_user_unblock_<id>`.
 */
@Composable
fun BlockedUsersDialog(
    state: BlockedUsersUiState,
    isRussian: Boolean,
    isDark: Boolean,
    onUnblock: (String) -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    // Palette-backed tokens: both branches resolve to the active theme's roles,
    // kept behind isDark to match PeerProfileDialog's colour convention.
    val bg = if (isDark) HexDarkSurface else HexLightSurface
    val txtMain = if (isDark) HexTextPrimary else HexLightTextPrimary
    val txtSec = if (isDark) HexTextSecondary else HexLightTextSecondary
    val itemBg = if (isDark) HexDarkSurfaceHover else HexLightSurfaceHover
    val border = if (isDark) HexDarkBorder else HexLightBorder

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = bg,
            modifier = modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 420.dp)
                .wrapContentHeight()
                .padding(vertical = 24.dp)
                .testTag("blocked_users_dialog")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = null,
                        tint = SpotifyGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isRussian) "Заблокированные" else "Blocked",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        color = txtMain,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("blocked_users_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = if (isRussian) "Закрыть" else "Close",
                            tint = txtSec,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                when (state) {
                    BlockedUsersUiState.Loading -> BlockedUsersLoading(
                        isRussian = isRussian,
                        txtSec = txtSec
                    )

                    BlockedUsersUiState.Empty -> BlockedUsersEmpty(
                        isRussian = isRussian,
                        txtMain = txtMain,
                        txtSec = txtSec
                    )

                    is BlockedUsersUiState.Error -> BlockedUsersError(
                        isRussian = isRussian,
                        error = state.error,
                        txtMain = txtMain,
                        txtSec = txtSec,
                        onRetry = onRetry
                    )

                    is BlockedUsersUiState.Content -> BlockedUsersContent(
                        state = state,
                        isRussian = isRussian,
                        txtMain = txtMain,
                        txtSec = txtSec,
                        itemBg = itemBg,
                        border = border,
                        onUnblock = onUnblock
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SpotifyGreen,
                        contentColor = HexOnAccent
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(48.dp)
                        .testTag("blocked_users_done_btn")
                ) {
                    Text(
                        text = if (isRussian) "Готово" else "Done",
                        color = HexOnAccent,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

/**
 * Stateful wrapper for Settings: loads the blocked list through
 * [ModerationRepository] and handles per-row unblocking. The host takes the
 * current account from the repository's stored Supabase session, so callers only
 * supply localization/theme flags and a dismiss callback.
 */
@Composable
fun BlockedUsersDialogHost(
    isRussian: Boolean,
    onDismiss: () -> Unit,
    isDark: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val repository = remember { ModerationRepository(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var reloadToken by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<BlockedUsersUiState>(BlockedUsersUiState.Loading) }

    LaunchedEffect(reloadToken) {
        state = BlockedUsersUiState.Loading
        repository.listBlockedUsers()
            .onSuccess { users ->
                state = if (users.isEmpty()) {
                    BlockedUsersUiState.Empty
                } else {
                    BlockedUsersUiState.Content(users = users)
                }
            }
            .onFailure { error ->
                state = BlockedUsersUiState.Error(error as? ModerationError)
            }
    }

    fun unblock(userId: String) {
        val current = state as? BlockedUsersUiState.Content ?: return
        if (userId in current.unblockingIds) return
        state = current.copy(
            unblockingIds = current.unblockingIds + userId,
            actionError = null
        )
        scope.launch {
            repository.unblockUser(userId)
                .onSuccess {
                    val latest = state as? BlockedUsersUiState.Content ?: return@onSuccess
                    val remaining = latest.users.filterNot { it.id.equals(userId, ignoreCase = true) }
                    state = if (remaining.isEmpty()) {
                        BlockedUsersUiState.Empty
                    } else {
                        latest.copy(
                            users = remaining,
                            unblockingIds = latest.unblockingIds - userId,
                            actionError = null
                        )
                    }
                }
                .onFailure { error ->
                    val latest = state as? BlockedUsersUiState.Content ?: return@onFailure
                    state = latest.copy(
                        unblockingIds = latest.unblockingIds - userId,
                        actionError = error as? ModerationError ?: ModerationError.ActionFailed
                    )
                }
        }
    }

    BlockedUsersDialog(
        state = state,
        isRussian = isRussian,
        isDark = isDark,
        onUnblock = { userId -> unblock(userId) },
        onDismiss = onDismiss,
        onRetry = { reloadToken++ },
        modifier = modifier
    )
}

@Composable
private fun BlockedUsersLoading(
    isRussian: Boolean,
    txtSec: Color
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp)
            .testTag("blocked_users_loading"),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = SpotifyGreen,
                strokeWidth = 2.dp,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = if (isRussian) "Загрузка…" else "Loading…",
                fontSize = 13.sp,
                color = txtSec
            )
        }
    }
}

@Composable
private fun BlockedUsersEmpty(
    isRussian: Boolean,
    txtMain: Color,
    txtSec: Color
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp)
            .padding(horizontal = 24.dp)
            .testTag("blocked_users_empty"),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(SpotifyGreen.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Block,
                    contentDescription = null,
                    tint = txtSec,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = if (isRussian) "Здесь пока пусто" else "Nobody is blocked",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = txtMain,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isRussian) "Заблокированные пользователи появятся здесь."
                else "People you block will show up here.",
                fontSize = 13.sp,
                color = txtSec,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun BlockedUsersError(
    isRussian: Boolean,
    error: ModerationError?,
    txtMain: Color,
    txtSec: Color,
    onRetry: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp)
            .padding(horizontal = 24.dp)
            .testTag("blocked_users_error"),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = HexDanger,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = if (isRussian) "Не удалось загрузить список" else "Couldn't load the list",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = txtMain,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = moderationErrorText(error, isRussian),
                fontSize = 13.sp,
                color = txtSec,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(
                onClick = onRetry,
                modifier = Modifier.testTag("blocked_users_retry")
            ) {
                Text(
                    text = if (isRussian) "Повторить" else "Try again",
                    color = SpotifyGreen,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun BlockedUsersContent(
    state: BlockedUsersUiState.Content,
    isRussian: Boolean,
    txtMain: Color,
    txtSec: Color,
    itemBg: Color,
    border: Color,
    onUnblock: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        val actionError = state.actionError
        if (actionError != null) {
            Text(
                text = moderationErrorText(actionError, isRussian),
                fontSize = 12.sp,
                color = HexDanger,
                lineHeight = 16.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 4.dp)
                    .testTag("blocked_users_action_error")
            )
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .testTag("blocked_users_list"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
        ) {
            items(items = state.users, key = { it.id }) { user ->
                BlockedUserRow(
                    user = user,
                    isRussian = isRussian,
                    isBusy = user.id in state.unblockingIds,
                    txtMain = txtMain,
                    txtSec = txtSec,
                    itemBg = itemBg,
                    border = border,
                    onUnblock = { onUnblock(user.id) }
                )
            }
        }
    }
}

@Composable
private fun BlockedUserRow(
    user: BlockedUser,
    isRussian: Boolean,
    isBusy: Boolean,
    txtMain: Color,
    txtSec: Color,
    itemBg: Color,
    border: Color,
    onUnblock: () -> Unit
) {
    val label = user.displayName?.takeIf { it.isNotBlank() }
        ?: user.username?.takeIf { it.isNotBlank() }
        ?: if (isRussian) "Пользователь" else "User"
    val username = user.username?.takeIf { it.isNotBlank() }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = itemBg,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("blocked_user_item_${user.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(border.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = txtSec,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = txtMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (username != null) {
                    Text(
                        text = "@$username",
                        fontSize = 12.sp,
                        color = HexShardTealLight,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(
                onClick = onUnblock,
                enabled = !isBusy,
                modifier = Modifier.testTag("blocked_user_unblock_${user.id}")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = SpotifyGreen,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = if (isRussian) "Разблокировать" else "Unblock",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isBusy) txtSec else SpotifyGreen
                )
            }
        }
    }
}

/** Local RU/EN copy for moderation failures until LocalizationManager keys land. */
private fun moderationErrorText(error: ModerationError?, isRussian: Boolean): String {
    if (error == null) {
        return if (isRussian) "Что-то пошло не так. Попробуйте ещё раз."
        else "Something went wrong. Try again."
    }
    return when (error) {
        ModerationError.NotSignedIn -> if (isRussian) "Войдите в аккаунт, чтобы управлять блокировками."
        else "Sign in to manage blocked users."

        ModerationError.NoConnection -> if (isRussian) "Нет соединения. Проверьте интернет и попробуйте снова."
        else "No internet connection. Check your network and try again."

        ModerationError.RateLimited -> if (isRussian) "Слишком много запросов. Попробуйте чуть позже."
        else "Too many requests. Try again a bit later."

        ModerationError.ServerUnavailable -> if (isRussian) "Сервер недоступен. Попробуйте позже."
        else "The server is unavailable. Try again later."

        ModerationError.AccessDenied -> if (isRussian) "Доступ запрещён." else "Access denied."

        ModerationError.InvalidTarget -> if (isRussian) "Действие недоступно для этого пользователя."
        else "This action isn't available for that user."

        ModerationError.InvalidUserId -> if (isRussian) "Некорректный пользователь." else "Invalid user."

        ModerationError.InvalidReason -> if (isRussian) "Некорректная причина жалобы."
        else "Invalid report reason."

        ModerationError.ActionFailed -> if (isRussian) "Не удалось выполнить действие. Попробуйте ещё раз."
        else "Couldn't complete the action. Try again."
    }
}
