package com.example.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*

/**
 * Physical reaction on touch: a tiny scale-down that answers a press
 * (120ms ease-out) and restores on release. No bounce, no overshoot.
 */
fun Modifier.hexPressEffect(
    pressedScale: Float = 0.97f,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = tween(durationMillis = HexMotion.PRESS_MS, easing = HexMotion.Easing),
        label = "hex_press_scale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = HexShardTeal.copy(alpha = 0.18f)),
                    onClick = onClick
                )
            } else {
                Modifier
            }
        )
}

/**
 * Soft layered surface card: surface step + hairline, no shadow.
 */
@Composable
fun HexCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    containerColor: Color = HexDarkSurface,
    borderColor: Color = HexDarkBorder,
    borderWidth: Dp = 1.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val cardModifier = if (onClick != null) {
        modifier.hexPressEffect(onClick = onClick)
    } else {
        modifier
    }

    Card(
        modifier = cardModifier,
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(borderWidth, borderColor)
    ) {
        Column(content = content)
    }
}

/**
 * Primary action. One accent, used rarely; height 50dp keeps it comfortable.
 */
@Composable
fun HexButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    leadingIcon: ImageVector? = null,
    containerColor: Color = HexShardTeal,
    contentColor: Color = HexOnAccent
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.97f else 1f,
        animationSpec = tween(durationMillis = HexMotion.PRESS_MS, easing = HexMotion.Easing),
        label = "btn_press"
    )

    Button(
        onClick = onClick,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(50.dp),
        enabled = enabled && !isLoading,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = containerColor.copy(alpha = 0.35f),
            disabledContentColor = contentColor.copy(alpha = 0.5f)
        ),
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = contentColor,
                strokeWidth = 2.dp
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.sp
                )
            }
        }
    }
}

/**
 * Icon button: 40dp visual box with a 48dp touch target via minimumInteractive size.
 */
@Composable
fun HexIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = HexTextPrimary,
    containerColor: Color = HexDarkSurfaceHover,
    size: Dp = 40.dp,
    iconSize: Dp = 18.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = tween(durationMillis = HexMotion.PRESS_MS, easing = HexMotion.Easing),
        label = "hex_icon_press"
    )
    IconButton(
        onClick = onClick,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(containerColor, CircleShape),
        interactionSource = interactionSource
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Section label: sentence case, secondary color, no tracked uppercase.
 */
@Composable
fun HexSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = HexTextSecondary,
            letterSpacing = 0.sp
        )
        trailingContent?.invoke()
    }
}

/**
 * Empty state: a quiet surface circle, one short line, one action.
 */
@Composable
fun HexEmptyState(
    title: String,
    subtitle: String,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .background(HexDarkSurfaceElevated, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = HexShardTeal,
                    modifier = Modifier.size(26.dp)
                )
            } else {
                HexagonLogo(size = 30.dp)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = HexTextPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = HexTextSecondary,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp
        )

        if (actionText != null && onActionClick != null) {
            Spacer(modifier = Modifier.height(20.dp))
            HexButton(
                text = actionText,
                onClick = onActionClick,
                modifier = Modifier.wrapContentWidth()
            )
        }
    }
}

/**
 * Avatar: initials on a tinted surface (real photo is rendered by the caller when available).
 */
@Composable
fun HexAvatar(
    initials: String,
    isOnline: Boolean = false,
    size: Dp = 46.dp,
    modifier: Modifier = Modifier,
    brush: Brush? = null,
    onClick: (() -> Unit)? = null
) {
    val clickModifier = if (onClick != null) {
        modifier.hexPressEffect(onClick = onClick)
    } else {
        modifier
    }

    Box(modifier = clickModifier.size(size)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(brush ?: SolidColor(HexShardTealDim), CircleShape)
                .clip(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initials.take(2).uppercase(),
                color = HexShardOnTealContainer,
                fontWeight = FontWeight.Medium,
                fontSize = (size.value * 0.34f).sp
            )
        }

        if (isOnline) {
            Box(
                modifier = Modifier
                    .size(size * 0.28f)
                    .align(Alignment.BottomEnd)
                    .background(HexDarkSurface, CircleShape)
                    .padding(1.5.dp)
                    .background(HexOnlineGreen, CircleShape)
            )
        }
    }
}

/**
 * Quiet badge: small, tinted surface with accent text instead of a solid block.
 */
@Composable
fun HexBadge(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = HexShardTealContainer,
    textColor: Color = HexShardOnTealContainer
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

/**
 * Switch with explicit state colours. Material defaults paint the unchecked
 * thumb with `outline`, which on our dark ramp is the same tone as the track —
 * the control read as one grey blob. Here the unchecked thumb is a clearly
 * visible secondary-tone dot on a darker track, and the checked state fills
 * the track with the theme accent.
 */
@Composable
fun HexSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val palette = LocalHexPalette.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = palette.onAccent,
            checkedTrackColor = palette.accent,
            checkedBorderColor = palette.accent,
            checkedIconColor = palette.onAccent,
            uncheckedThumbColor = palette.textSecondary,
            uncheckedTrackColor = palette.surfaceHover,
            uncheckedBorderColor = palette.textTertiary.copy(alpha = 0.45f),
            uncheckedIconColor = palette.surfaceHover,
            disabledCheckedThumbColor = palette.onAccent.copy(alpha = 0.7f),
            disabledCheckedTrackColor = palette.accent.copy(alpha = 0.35f),
            disabledCheckedBorderColor = palette.accent.copy(alpha = 0.25f),
            disabledCheckedIconColor = palette.onAccent.copy(alpha = 0.7f),
            disabledUncheckedThumbColor = palette.textTertiary.copy(alpha = 0.6f),
            disabledUncheckedTrackColor = palette.surfaceElevated,
            disabledUncheckedBorderColor = palette.borderSubtle,
            disabledUncheckedIconColor = palette.surfaceElevated
        )
    )
}
