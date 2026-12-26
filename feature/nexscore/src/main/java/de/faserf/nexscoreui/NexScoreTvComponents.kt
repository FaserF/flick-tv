// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object NexScorePalette {
    val Background = Color(0xFF0A0F1E)
    val SurfaceCard = Color(0xFF131B31)
    val SurfaceElevated = Color(0xFF1D2847)
    val Accent = Color(0xFF818CF8)
    val AccentStrong = Color(0xFF6366F1)
    val Emerald = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val Rose = Color(0xFFFB7185)
    val Cyan = Color(0xFF38BDF8)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val BorderIdle = Color(0xFF283558)
}

/**
 * Non-focusable static surface container for cards wrapping interactive controls.
 * Prevents Android TV D-Pad focus traps caused by empty clickable parent cards.
 */
@Composable
internal fun NexScorePanel(
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    selected: Boolean = false,
    accentColor: Color = NexScorePalette.BorderIdle,
    cornerRadius: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        color = if (selected) accentColor.copy(alpha = 0.14f) else NexScorePalette.SurfaceCard,
        border = BorderStroke(
            if (selected) 1.5.dp else 1.dp,
            if (selected) accentColor else if (accentColor == NexScorePalette.BorderIdle) NexScorePalette.BorderIdle else accentColor.copy(alpha = 0.45f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(if (isTv) 16.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/**
 * Adaptive 10-ft Android TV + Phone card with explicit D-Pad focusability,
 * focus ring glow, subtle spring-like scale animation, and Enter/Center activation.
 */
@Composable
internal fun NexScoreFocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    selected: Boolean = false,
    accentColor: Color = NexScorePalette.Accent,
    cornerRadius: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused && isTv) 1.045f else if (focused) 1.02f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "nexscore_card_scale",
    )
    val borderColor = when {
        focused -> Color.White
        selected -> accentColor
        else -> NexScorePalette.BorderIdle
    }
    val bgColor = when {
        focused -> NexScorePalette.SurfaceElevated
        selected -> accentColor.copy(alpha = 0.16f)
        else -> NexScorePalette.SurfaceCard
    }

    Surface(
        modifier = modifier
            .scale(scale)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .focusable()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(cornerRadius),
        color = bgColor,
        border = BorderStroke(if (focused) 2.5.dp else if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(if (isTv) 16.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
internal fun NexScoreFocusButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    enabled: Boolean = true,
    outlined: Boolean = false,
    containerColor: Color = NexScorePalette.AccentStrong,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused && isTv) 1.05f else 1f,
        animationSpec = tween(durationMillis = 100),
        label = "nexscore_btn_scale",
    )
    val mod = modifier
        .scale(scale)
        .onFocusChanged { focused = it.isFocused }
    if (outlined) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = mod,
            border = BorderStroke(if (focused) 2.5.dp else 1.dp, if (focused) Color.White else NexScorePalette.Accent),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = NexScorePalette.TextPrimary),
        ) {
            Text(text, fontSize = if (isTv) 16.sp else 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    } else {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = mod,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (focused) containerColor.copy(alpha = 0.95f) else containerColor,
                contentColor = Color.White,
            ),
            border = if (focused) BorderStroke(2.5.dp, Color.White) else null,
        ) {
            Text(text, fontSize = if (isTv) 16.sp else 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun NexScoreTopBar(
    title: String,
    subtitle: String? = null,
    isTv: Boolean = false,
    onBack: () -> Unit,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NexScorePalette.SurfaceCard.copy(alpha = 0.92f))
            .padding(horizontal = if (isTv) 28.dp else 16.dp, vertical = if (isTv) 16.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NexScoreFocusButton(text = "← Back", onClick = onBack, isTv = isTv, outlined = true)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = NexScorePalette.TextPrimary,
                fontSize = if (isTv) 24.sp else 18.sp,
                fontWeight = FontWeight.Bold,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = NexScorePalette.TextSecondary,
                    fontSize = if (isTv) 14.sp else 12.sp,
                )
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
internal fun NexScoreBadge(label: String, color: Color = NexScorePalette.Accent) {
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text = label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun nexScoreTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedBorderColor = NexScorePalette.Accent,
    unfocusedBorderColor = NexScorePalette.BorderIdle,
    focusedLabelColor = NexScorePalette.Accent,
    unfocusedLabelColor = NexScorePalette.TextSecondary,
)
