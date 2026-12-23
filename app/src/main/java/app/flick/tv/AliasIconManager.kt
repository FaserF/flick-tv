package app.flick.tv

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import de.faserf.common.FaserfRuntimeConfig

/**
 * Toggles side-by-side `Media Hub` and `Hermes` launcher icon aliases (`activity-alias`)
 * so non-default-HOME phone installs can launch them directly without separate companion APKs.
 */
object AliasIconManager {
    const val ALIAS_MEDIA_HUB = "app.flick.tv.MediaHubLauncherAlias"
    const val ALIAS_HERMES = "app.flick.tv.HermesLauncherAlias"
    const val EXTRA_START_SURFACE = "faserf.start_surface"

    fun sync(context: Context, config: FaserfRuntimeConfig) {
        setEnabled(context, ALIAS_MEDIA_HUB, config.mediaHubIconEnabled)
        setEnabled(context, ALIAS_HERMES, config.hermesIconEnabled)
    }

    private fun setEnabled(context: Context, className: String, enabled: Boolean) {
        val pm = context.packageManager
        val component = ComponentName(context.packageName, className)
        val desired = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            if (pm.getComponentEnabledSetting(component) != desired) {
                pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
