// SPDX-License-Identifier: MIT
package app.flick.tv.phone

enum class PhoneIconShape(val label: String) {
    CIRCLE("Circle"),
    SQUIRCLE("Squircle"),
    ROUNDED_SQUARE("Rounded"),
    TEARDROP("Teardrop"),
}

enum class PhoneSwipeDownAction(val label: String) {
    NOTIFICATIONS("Notifications"),
    UNIVERSAL_SEARCH("Universal Search"),
    QUICK_SETTINGS("Quick Settings"),
    SMART_HOME("Smart Home"),
}

enum class PhoneGestureSensitivity(val label: String) {
    HIGH("High"),
    BALANCED("Balanced"),
    LOW("Low"),
}

enum class PhoneDoubleTapAction(val label: String) {
    LOCK_SCREEN("Lock Screen"),
    HERMES_AI("Ask Hermes / Gemini"),
    HA_QUICK_CONTROL("Smart Home"),
    NONE("Disabled"),
}

enum class PhoneClockStyle(val label: String) {
    AT_A_GLANCE("At a Glance"),
    PIXEL_LARGE("Pixel Large"),
    COMPACT("Compact"),
}

enum class PhoneDockStyle(val label: String) {
    PIXEL_TRANSPARENT("Pixel Clear"),
    FLOATING_GLASS("Frosted Glass"),
    PILL_OUTLINE("Pill Outline"),
}

enum class PhoneFolderStyle(val label: String) {
    FROSTED_GLASS("Frosted Glass"),
    MONET_TINTED("Monet Tinted"),
    MINIMAL_CLEAR("Minimal Clear"),
}

enum class PhoneBadgeStyle(val label: String) {
    COUNT("Number"),
    DOT("Dot"),
    OFF("Hidden"),
}

enum class PhoneIconSpacing(
    val label: String,
    val drawerHorizontalDp: Float,
    val drawerVerticalDp: Float,
) {
    COMPACT("Compact", 4f, 12f),
    PIXEL("Pixel Default", 8f, 18f),
    SPACIOUS("Spacious", 12f, 24f),
}

enum class PhoneQsbAiTarget(val label: String) {
    GOOGLE_AI_SEARCH("Google AI Search"),
    HERMES_AI("Hermes AI"),
    GEMINI_APP("Gemini App"),
}

enum class PhoneSearchBarPosition(val label: String) {
    BOTTOM("Bottom (Thumb-first)"),
    TOP("Top (Pixel)"),
    HIDDEN("Hidden"),
}
