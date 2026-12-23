package de.faserf.common

/**
 * Consistent device-aware interaction copy:
 * - TV uses D-Pad ("Press OK to ...") and phone-scanned QR prompts ("Scan to ...").
 * - Phone uses direct touch ("Click to ...").
 */
object DeviceCopy {
    fun openTarget(isPhone: Boolean, target: String): String =
        if (isPhone) "Click to open $target" else "Scan to open $target"

    fun inspectTarget(isPhone: Boolean, target: String): String =
        if (isPhone) "Click to inspect $target" else "Scan to inspect $target"

    fun action(isPhone: Boolean, verbAndObject: String): String =
        if (isPhone) "Click to $verbAndObject" else "Press OK to $verbAndObject"

    fun qrActionLabel(isPhone: Boolean): String =
        if (isPhone) "Click to open" else "Scan to open"

    fun connectPrompt(isPhone: Boolean, target: String): String =
        if (isPhone) "Click to connect $target" else "Scan to connect $target"
}
