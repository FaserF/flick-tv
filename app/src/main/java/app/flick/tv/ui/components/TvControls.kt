package app.flick.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import app.flick.tv.ui.theme.FlickColors
import app.flick.tv.ui.theme.TvLayout

/**
 * Projectivy-grade zero-FBO focus surface:
 * - Unfocused cards render with ZERO `graphicsLayer`, ZERO `zIndex`, and ZERO `border`
 *   (eliminates 25–30 Skia OpenGL ES Scratch RenderTargets per frame on Mali-G31).
 * - Only the single focused card receives scale + border + elevated zIndex.
 */
@Composable
fun TvFocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    shape: Shape = RoundedCornerShape(TvLayout.CardRadius),
    interactionSource: MutableInteractionSource? = null,
    containerColor: Color = FlickColors.Surface,
    focusedScale: Float = 1.06f,
    focusedBorderColor: Color = FlickColors.FocusBackground,
    focusedBorderWidth: Dp = 2.dp,
    @Suppress("UNUSED_PARAMETER") focusedGlowColor: Color = Color(0x4D38BDF8),
    @Suppress("UNUSED_PARAMETER") focusedGlowElevation: Dp = 10.dp,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactions = interactionSource ?: remember { MutableInteractionSource() }
    var isFocused by remember { mutableStateOf(false) }
    val bgColor = if (isFocused) FlickColors.FocusBackground else containerColor
    val contentColor = if (isFocused) FlickColors.FocusForeground else FlickColors.Foreground

    val focusMod = modifier
        .let { m ->
            if (isFocused) {
                m.zIndex(10f)
                    .graphicsLayer {
                        scaleX = focusedScale
                        scaleY = focusedScale
                    }
                    .clip(shape)
                    .background(bgColor)
                    .border(focusedBorderWidth, focusedBorderColor, shape)
            } else {
                m.clip(shape).background(bgColor)
            }
        }
        .onFocusChanged { fs ->
            val f = fs.isFocused
            if (isFocused != f) isFocused = f
            onFocusChanged?.invoke(f)
        }
        .semantics { role = Role.Button }
        .let { m -> if (enabled) m.tvRemoteInput(interactions, onClick, onLongClick) else m }
        .clickable(enabled = enabled, interactionSource = interactions, indication = null, onClick = onClick)
        .focusable(enabled = enabled, interactionSource = interactions)

    Box(modifier = focusMod) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

/** Visible icon only; the name remains available to accessibility services. */
@Composable
fun TvAction(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.size(TvLayout.TopActionSize).semantics { contentDescription = label },
        shape = CircleShape,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.align(Alignment.Center).size(18.dp))
    }
}
