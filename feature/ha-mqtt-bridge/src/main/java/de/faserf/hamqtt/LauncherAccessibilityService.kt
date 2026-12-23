package de.faserf.hamqtt

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Opt-in AccessibilityService supporting global navigation, remote text input,
 * foreground package tracking, and UI button clicking for Play Store / OTA updates.
 */
class LauncherAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                event.packageName?.toString()?.let { pkg ->
                    foregroundPackage = pkg
                    onForegroundChanged?.invoke(pkg)
                    AutomationRuntimeBridge.dispatchForegroundApp(pkg)
                }
                checkInputFocusState()
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            -> checkInputFocusState()
        }
    }

    private fun checkInputFocusState() {
        val focused = if (isProtectedForeground()) {
            null
        } else {
            runCatching { rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        }
        val isEditable = focused != null && focused.isEditable && !focused.isPassword
        val hint = if (isEditable) {
            (focused?.hintText?.toString() ?: focused?.contentDescription?.toString() ?: "").trim().take(40)
        } else {
            ""
        }
        if (isEditable != lastInputFocused || hint != lastInputHint) {
            lastInputFocused = isEditable
            lastInputHint = hint
            onInputFocusChanged?.invoke(isEditable, hint)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun isProtectedForeground(): Boolean {
        val pkg = foregroundPackage.lowercase()
        return SENSITIVE_TOKENS.any { pkg.contains(it) }
    }

    fun performGlobalKey(action: String): Boolean {
        if (isProtectedForeground()) return false
        return when (action.lowercase()) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            "lock_screen" -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            } else {
                false
            }
            "power_dialog" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            else -> false
        }
    }

    fun injectText(text: String): Boolean {
        if (isProtectedForeground()) return false
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun clickNodeByText(candidates: List<String>): Boolean {
        if (isProtectedForeground()) return false
        val root = rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val label = (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
            if (label.isNotEmpty() && candidates.any { label.equals(it, ignoreCase = true) || label.contains(it, ignoreCase = true) }) {
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    fun performTap(xPct: Float, yPct: Float): Boolean {
        if (isProtectedForeground()) return false
        val dm = resources.displayMetrics
        val path = Path().apply {
            moveTo(xPct.coerceIn(0f, 1f) * dm.widthPixels, yPct.coerceIn(0f, 1f) * dm.heightPixels)
        }
        return dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 45L)).build(),
            null,
            null,
        )
    }

    companion object {
        @Volatile
        var instance: LauncherAccessibilityService? = null
            private set

        @Volatile
        var foregroundPackage: String = ""

        @Volatile
        var onForegroundChanged: ((String) -> Unit)? = null

        @Volatile
        var onInputFocusChanged: ((focused: Boolean, hint: String) -> Unit)? = null

        @Volatile
        private var lastInputFocused: Boolean = false

        @Volatile
        private var lastInputHint: String = ""

        private val SENSITIVE_TOKENS = listOf("bank", "sparkasse", "paypal", "bitwarden", "keepass", "1password", "authenticator")
    }
}
