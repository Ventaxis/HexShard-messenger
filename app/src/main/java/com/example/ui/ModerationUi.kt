package com.example.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ConversationType
import com.example.data.database.ChatEntity
import com.example.data.database.getConversationType
import com.example.data.database.isAiAssistant
import com.example.data.database.isSavedMessages
import com.example.ui.theme.HexDanger
import com.example.ui.theme.HexDarkSurfaceInput
import java.util.Locale

internal val ModerationPeerUuidRegex =
    Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/**
 * The peer UUID when moderation actions can be offered directly from this chat
 * (DIRECT chat backed by a real UUID peer, not Saved Messages / AI / group).
 * Legacy name-only chats return null here; their profile dialog resolves the id
 * and offers the same actions once a UUID profile is loaded.
 */
internal fun ChatEntity.moderationPeerIdOrNull(): String? {
    if (isSavedMessages || isAiAssistant) return null
    if (getConversationType() != ConversationType.DIRECT) return null
    val candidate = recipientId.trim().removePrefix("@")
    return candidate.takeIf { ModerationPeerUuidRegex.matches(it) }
}

/** Normalized key used by the ViewModel's blocked-peer cache and chat list labels. */
internal fun moderationPeerKey(peerId: String): String = peerId.trim().lowercase(Locale.ROOT)

@Composable
internal fun ModerationBlockConfirmDialog(
    isDark: Boolean,
    isBlocked: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val strings = LocalStrings.current
    val bg = if (isDark) DarkBgSurface else LightBgSurface
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = bg,
        titleContentColor = txtMain,
        textContentColor = txtSec,
        modifier = Modifier.testTag("peer_block_confirm_dialog"),
        title = {
            Text(
                text = if (isBlocked) strings.unblockConfirmTitle else strings.blockConfirmTitle,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Text(
                text = if (isBlocked) strings.unblockConfirmBody else strings.blockConfirmBody,
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("peer_block_confirm_btn")
            ) {
                Text(
                    text = if (isBlocked) strings.unblockAction else strings.blockAction,
                    color = if (isBlocked) SpotifyGreen else HexDanger,
                    fontWeight = FontWeight.Medium
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("peer_block_cancel_btn")
            ) {
                Text(strings.cancel, color = txtSec)
            }
        }
    )
}

@Composable
internal fun ModerationReportDialog(
    isDark: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String, String) -> Unit
) {
    val strings = LocalStrings.current
    val bg = if (isDark) DarkBgSurface else LightBgSurface
    val txtMain = if (isDark) DarkTxtMain else LightTxtMain
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec
    val cardBg = if (isDark) DarkBgActive else LightBgActive
    val borderColor = if (isDark) DarkBorder else LightBorder

    var selectedReason by rememberSaveable { mutableStateOf("") }
    var details by rememberSaveable { mutableStateOf("") }

    val reasonLabels = listOf(
        "spam" to strings.reportReasonSpam,
        "abuse" to strings.reportReasonAbuse,
        "scam" to strings.reportReasonScam,
        "impersonation" to strings.reportReasonImpersonation,
        "other" to strings.reportReasonOther
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = bg,
        titleContentColor = txtMain,
        textContentColor = txtSec,
        modifier = Modifier.testTag("report_user_dialog"),
        title = {
            Text(
                text = strings.reportAction,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = strings.reportChooseReason,
                    fontSize = 12.sp,
                    color = txtSec,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(4.dp))
                reasonLabels.forEach { (code, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selectedReason == code,
                                onClick = { selectedReason = code },
                                role = Role.RadioButton
                            )
                            .padding(vertical = 2.dp)
                            .testTag("report_reason_$code"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedReason == code,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = SpotifyGreen,
                                unselectedColor = txtSec
                            )
                        )
                        Text(
                            text = label,
                            color = txtMain,
                            fontSize = 14.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = details,
                    onValueChange = { value ->
                        if (value.length <= 500) details = value
                    },
                    label = {
                        Text(
                            text = strings.reportDetailsLabel,
                            fontSize = 12.sp
                        )
                    },
                    placeholder = {
                        Text(
                            text = strings.reportDetailsPlaceholder,
                            color = txtSec.copy(alpha = 0.7f),
                            fontSize = 13.sp
                        )
                    },
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = txtMain,
                        unfocusedTextColor = txtMain,
                        focusedContainerColor = HexDarkSurfaceInput,
                        unfocusedContainerColor = HexDarkSurfaceInput,
                        focusedBorderColor = SpotifyGreen,
                        unfocusedBorderColor = borderColor,
                        focusedLabelColor = SpotifyGreen,
                        unfocusedLabelColor = txtSec,
                        cursorColor = SpotifyGreen
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_details_input")
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${details.length}/500",
                    color = txtSec,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val reason = selectedReason
                    if (reason.isNotBlank()) onSubmit(reason, details.trim())
                },
                enabled = selectedReason.isNotBlank() && !busy,
                modifier = Modifier.testTag("report_submit_btn")
            ) {
                Text(
                    text = strings.reportSubmitAction,
                    color = if (selectedReason.isNotBlank() && !busy) SpotifyGreen else txtSec,
                    fontWeight = FontWeight.Medium
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("report_cancel_btn")
            ) {
                Text(
                    text = strings.cancel,
                    color = txtSec
                )
            }
        }
    )
}

/**
 * Noticeable but calm banner shown under the chat header while the open peer is
 * blocked. The input bar is replaced by [ModerationBlockedInputHint].
 */
@Composable
internal fun ModerationBlockedBanner(
    isDark: Boolean,
    busy: Boolean,
    onUnblock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalStrings.current
    val containerColor = if (isDark) HexDanger.copy(alpha = 0.16f) else HexDanger.copy(alpha = 0.10f)
    val contentColor = HexDanger

    Surface(
        color = containerColor,
        modifier = modifier
            .fillMaxWidth()
            .testTag("moderation_blocked_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Block,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = strings.blockedBannerMessage,
                color = contentColor,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(4.dp))
            TextButton(
                onClick = onUnblock,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("moderation_blocked_unblock_btn")
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = contentColor
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = strings.unblockAction,
                    color = if (busy) contentColor.copy(alpha = 0.6f) else contentColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/** Bottom-bar replacement for the message input while the peer is blocked. */
@Composable
internal fun ModerationBlockedInputHint(
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val strings = LocalStrings.current
    val bg = if (isDark) DarkBgSurface else LightBgSurface
    val border = if (isDark) DarkBorder else LightBorder
    val txtSec = if (isDark) DarkTxtSec else LightTxtSec

    Surface(
        color = bg,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            HorizontalDivider(color = border)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = txtSec,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = strings.blockedInputHint,
                    color = txtSec,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("moderation_blocked_input_hint")
                )
            }
        }
    }
}
