// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.launcher.GoogleClockIconRenderer
import de.faserf.designsystem.launcher.computeAnalogHandAngles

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
    val a = computeAnalogHandAngles(hour24, minute, second)
    return ClockHandAngles(a.hourDegrees, a.minuteDegrees, a.secondDegrees)
}

/**
 * Delegates directly to the centralized Google Clock M3 Expressive renderer in `repo-template`
 * so the clock icon silhouette matches sibling icons identically on Home AND inside dark folders.
 */
@Composable
fun DynamicClockIcon(
    shape: Shape,
    themed: Boolean,
    size: Dp,
    contentDesc: String,
    modifier: Modifier = Modifier,
) {
    GoogleClockIconRenderer(
        shape = shape,
        themed = themed,
        size = size,
        contentDesc = contentDesc,
        modifier = modifier,
    )
}
