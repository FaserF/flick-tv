// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.flick.tv.apps.AppEntry
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class ClockHandAngles(
    val hourDegrees: Float,
    val minuteDegrees: Float,
    val secondDegrees: Float,
)

private val KNOWN_CLOCK_PACKAGES = setOf(
    "com.google.android.deskclock",
    "com.android.deskclock",
    "com.sec.android.app.clockpackage",
    "com.oneplus.deskclock",
    "com.miui.clock",
    "com.coloros.alarmclock",
    "com.oplus.alarmclock",
    "com.htc.android.worldclock",
    "com.sonyericsson.organizer",
    "com.asus.deskclock",
)

fun isDynamicClockPackage(packageName: String, componentName: String = ""): Boolean {
    val pkg = packageName.trim().lowercase()
    if (pkg in KNOWN_CLOCK_PACKAGES) return true
    val comp = componentName.trim().lowercase()
    return comp.contains("deskclock") || comp.endsWith(".clockactivity")
}

fun isDynamicClockApp(entry: AppEntry): Boolean =
    isDynamicClockPackage(entry.packageName, entry.componentName)

/**
 * Computes clockwise hand angles in degrees (0° = 12 o'clock, 90° = 3 o'clock).
 */
fun computeClockHandAngles(hour24: Int, minute: Int, second: Int): ClockHandAngles {
    val normSec = ((second % 60) + 60) % 60
    val normMin = ((minute % 60) + 60) % 60
    val normHour = ((hour24 % 12) + 12) % 12
    val secondDeg = normSec * 6f
    val minuteDeg = normMin * 6f + normSec * 0.1f
    val hourDeg = normHour * 30f + normMin * 0.5f + normSec * (0.5f / 60f)
    return ClockHandAngles(
        hourDegrees = hourDeg,
        minuteDegrees = minuteDeg,
        secondDegrees = secondDeg,
    )
}

/**
 * Pixel-Launcher-style real-time analog Clock icon clipped to the active adaptive icon shape.
 * Pauses its 1s ticker automatically whenever the host lifecycle leaves RESUMED.
 */
@Composable
fun DynamicClockIcon(
    shape: Shape,
    themed: Boolean,
    size: Dp,
    contentDesc: String,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isResumed) {
        if (!isResumed) return@LaunchedEffect
        while (true) {
            val t = System.currentTimeMillis()
            nowMs = t
            val delayMs = (1000L - (t % 1000L)).coerceIn(100L, 1000L)
            delay(delayMs)
        }
    }

    val cal = remember(nowMs) {
        Calendar.getInstance().apply { timeInMillis = nowMs }
    }
    val angles = computeClockHandAngles(
        hour24 = cal.get(Calendar.HOUR_OF_DAY),
        minute = cal.get(Calendar.MINUTE),
        second = cal.get(Calendar.SECOND),
    )

    val faceColor = if (themed) MaterialTheme.colorScheme.secondaryContainer else Color(0xFF1A1F2B)
    val dialTickColor = if (themed) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.22f)
    val hourHandColor = if (themed) MaterialTheme.colorScheme.onSecondaryContainer else Color(0xFFF5F7FA)
    val minuteHandColor = if (themed) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f) else Color(0xFFD5DCE8)
    val secondHandColor = if (themed) MaterialTheme.colorScheme.primary else Color(0xFFFF6D5A)
    val centerCapColor = if (themed) MaterialTheme.colorScheme.primary else Color(0xFFFF6D5A)

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(faceColor)
            .semantics { contentDescription = contentDesc },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val r = (minOf(this.size.width, this.size.height) / 2f) * 0.84f
            val center = Offset(cx, cy)

            // Inner Pixel dial disc for crisp separation inside Squircle / Rounded shapes
            drawCircle(
                color = if (themed) faceColor else Color(0xFF232A38),
                radius = r * 0.96f,
                center = center,
            )

            // Subtle 12-hour cardinal ticks
            for (i in 0 until 12) {
                val isCardinal = i % 3 == 0
                val rad = ((i * 30f) - 90f) * (PI / 180.0)
                val inner = r * (if (isCardinal) 0.72f else 0.80f)
                val outer = r * 0.88f
                drawLine(
                    color = dialTickColor,
                    start = Offset(cx + (cos(rad) * inner).toFloat(), cy + (sin(rad) * inner).toFloat()),
                    end = Offset(cx + (cos(rad) * outer).toFloat(), cy + (sin(rad) * outer).toFloat()),
                    strokeWidth = r * (if (isCardinal) 0.065f else 0.038f),
                    cap = StrokeCap.Round,
                )
            }

            fun drawHand(deg: Float, lengthRatio: Float, strokeRatio: Float, color: Color, tailRatio: Float = 0f) {
                val rad = (deg - 90f) * (PI / 180.0)
                val dx = cos(rad).toFloat()
                val dy = sin(rad).toFloat()
                val start = Offset(cx - dx * (r * tailRatio), cy - dy * (r * tailRatio))
                val end = Offset(cx + dx * (r * lengthRatio), cy + dy * (r * lengthRatio))
                drawLine(
                    color = color,
                    start = start,
                    end = end,
                    strokeWidth = r * strokeRatio,
                    cap = StrokeCap.Round,
                )
            }

            drawHand(angles.hourDegrees, lengthRatio = 0.48f, strokeRatio = 0.135f, color = hourHandColor)
            drawHand(angles.minuteDegrees, lengthRatio = 0.70f, strokeRatio = 0.098f, color = minuteHandColor)
            drawHand(angles.secondDegrees, lengthRatio = 0.78f, strokeRatio = 0.046f, color = secondHandColor, tailRatio = 0.18f)

            drawCircle(color = hourHandColor, radius = r * 0.095f, center = center)
            drawCircle(color = centerCapColor, radius = r * 0.048f, center = center)
        }
    }
}
