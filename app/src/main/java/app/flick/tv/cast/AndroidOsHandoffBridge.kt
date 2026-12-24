// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.app.Activity
import android.os.Build
import de.faserf.common.FaserfLogger
import org.json.JSONObject

/**
 * Safe reflection-based compatibility wrapper for Android OS Handoff APIs (API 36/37+):
 * `Activity.setHandoffEnabled(Boolean)` and `HandoffActivityData`.
 * Gracefully degrades to a no-op returning `false` on older Android releases.
 */
object AndroidOsHandoffBridge {
    private const val TAG = "OsHandoffBridge"
    private const val HANDOFF_DATA_CLASS = "android.app.HandoffActivityData"

    interface ReflectInvoker {
        fun setEnabled(activity: Any, enabled: Boolean): Boolean
        fun publishActivityData(activity: Any, appId: String, title: String, extrasJson: String?): Boolean
    }

    internal val defaultInvoker = object : ReflectInvoker {
        override fun setEnabled(activity: Any, enabled: Boolean): Boolean {
            val method = runCatching {
                activity.javaClass.getMethod("setHandoffEnabled", java.lang.Boolean.TYPE)
            }.getOrNull() ?: return false
            return runCatching {
                method.invoke(activity, enabled)
                true
            }.onFailure { err ->
                FaserfLogger.d(TAG, "setHandoffEnabled unavailable: ${err.message}")
            }.getOrDefault(false)
        }

        override fun publishActivityData(
            activity: Any,
            appId: String,
            title: String,
            extrasJson: String?,
        ): Boolean {
            val dataClass = runCatching { Class.forName(HANDOFF_DATA_CLASS) }.getOrNull() ?: return false
            val builderClass = runCatching {
                Class.forName("$HANDOFF_DATA_CLASS\$Builder")
            }.getOrNull() ?: return false
            return runCatching {
                val builder = builderClass.getDeclaredConstructor().newInstance()
                builderClass.getMethod("setTitle", CharSequence::class.java).invoke(builder, title)
                val data = builderClass.getMethod("build").invoke(builder)
                val setter = activity.javaClass.getMethod("setHandoffActivityData", dataClass)
                setter.invoke(activity, data)
                true
            }.onFailure { err ->
                FaserfLogger.d(TAG, "HandoffActivityData update skipped for $appId: ${err.message}")
            }.getOrDefault(false)
        }
    }

    fun isSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= 36

    fun setHandoffEnabled(
        activity: Activity,
        enabled: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT,
        invoker: ReflectInvoker = defaultInvoker,
    ): Boolean {
        if (!isSupported(sdkInt)) return false
        return invoker.setEnabled(activity, enabled)
    }

    fun updateActivityData(
        activity: Activity,
        appId: String,
        title: String,
        stateJson: String? = null,
        sdkInt: Int = Build.VERSION.SDK_INT,
        invoker: ReflectInvoker = defaultInvoker,
    ): Boolean {
        if (!isSupported(sdkInt)) return false
        val safeExtras = stateJson?.let { raw ->
            runCatching { JSONObject(raw).toString() }.getOrNull()
        }
        return invoker.publishActivityData(activity, appId, title, safeExtras)
    }

    /** Pure test-friendly entry point avoiding Android [Activity] instantiation in JVM tests. */
    internal fun tryEnableAny(
        host: Any,
        enabled: Boolean,
        sdkInt: Int,
        invoker: ReflectInvoker,
    ): Boolean = if (isSupported(sdkInt)) invoker.setEnabled(host, enabled) else false
}
