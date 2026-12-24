// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Right-edge A–Z fast scroller with a finger-tracking floating pill bubble
 * positioned vertically at the active touch offset instead of the screen center.
 */
@Composable
internal fun PhoneDrawerFastScroller(
    letters: List<Char>,
    onSelectLetter: (Char) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (letters.size <= 3) return
    val view = LocalView.current
    val density = LocalDensity.current
    val bubbleHeightPx = with(density) { 38.dp.roundToPx() }
    val bubbleOffsetXPx = with(density) { (-34).dp.roundToPx() }

    var trackHeightPx by remember { mutableIntStateOf(1) }
    var activeLetter by remember { mutableStateOf<Char?>(null) }
    var activePointerY by remember { mutableFloatStateOf(0f) }

    Box(modifier = modifier.fillMaxHeight().padding(top = 12.dp, bottom = 24.dp, end = 2.dp)) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(22.dp)
                .fillMaxHeight()
                .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
                .pointerInput(letters) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            val y = offset.y.coerceIn(0f, trackHeightPx.toFloat())
                            activePointerY = y
                            val frac = (y / trackHeightPx).coerceIn(0f, 0.999f)
                            val letter = letters[(frac * letters.size).toInt().coerceIn(0, letters.lastIndex)]
                            activeLetter = letter
                            PhoneHaptics.segmentTick(view)
                            onSelectLetter(letter)
                        },
                        onDragEnd = { activeLetter = null; PhoneHaptics.gestureEnd(view) },
                        onDragCancel = { activeLetter = null },
                    ) { change, _ ->
                        val y = change.position.y.coerceIn(0f, trackHeightPx.toFloat())
                        activePointerY = y
                        val frac = (y / trackHeightPx).coerceIn(0f, 0.999f)
                        val letter = letters[(frac * letters.size).toInt().coerceIn(0, letters.lastIndex)]
                        if (letter != activeLetter) {
                            activeLetter = letter
                            PhoneHaptics.segmentTick(view)
                            onSelectLetter(letter)
                        }
                    }
                },
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            letters.forEach { ch ->
                val active = ch == activeLetter
                Text(
                    text = ch.toString(),
                    color = if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    fontSize = if (active) 11.sp else 9.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }

        activeLetter?.let { ch ->
            val maxY = (trackHeightPx - bubbleHeightPx).coerceAtLeast(0)
            val bubbleY = (activePointerY - bubbleHeightPx / 2f).roundToInt().coerceIn(0, maxY)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = bubbleOffsetXPx, y = bubbleY) }
                    .height(44.dp)
                    .widthIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = ch.toString(),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
