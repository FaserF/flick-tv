// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import androidx.core.content.res.ResourcesCompat
import de.faserf.common.FaserfLogger
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.concurrent.ConcurrentHashMap

data class InstalledIconPack(
    val packageName: String,
    val label: String,
)

/**
 * Third-party Android Icon Pack engine (Nova, ADW, Lawnicons, Apex, Go Launcher compatible).
 * Discovers installed icon pack APKs and parses `appfilter.xml` (both `res/xml` and `assets`)
 * with in-memory caching for zero-jank Home, Dock, Folder, and App Drawer rendering.
 */
object PhoneIconPackManager {
    private val THEME_ACTIONS = listOf(
        "org.adw.launcher.THEMES",
        "com.novalauncher.THEME",
        "com.anddoes.launcher.THEME",
        "com.gau.go.launcherex.theme",
    )

    private val componentMapCache = ConcurrentHashMap<String, Map<String, String>>()
    private val packageMapCache = ConcurrentHashMap<String, Map<String, String>>()

    fun listInstalledIconPacks(context: Context): List<InstalledIconPack> {
        val pm = context.packageManager
        val found = LinkedHashMap<String, InstalledIconPack>()
        for (action in THEME_ACTIONS) {
            val resolved = runCatching {
                pm.queryIntentActivities(Intent(action), PackageManager.GET_META_DATA)
            }.getOrDefault(emptyList())
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || found.containsKey(pkg)) continue
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                found[pkg] = InstalledIconPack(packageName = pkg, label = label)
            }
        }
        return found.values.sortedBy { it.label.lowercase() }
    }

    fun clearCache() {
        componentMapCache.clear()
        packageMapCache.clear()
    }

    fun resolveIconDrawable(
        context: Context,
        iconPackPkg: String,
        targetPackage: String,
        targetComponent: String? = null,
    ): Drawable? {
        if (iconPackPkg.isBlank() || targetPackage.isBlank()) return null
        ensureLoaded(context, iconPackPkg)
        val byComp = componentMapCache[iconPackPkg].orEmpty()
        val byPkg = packageMapCache[iconPackPkg].orEmpty()
        val drawableName = targetComponent?.let { comp ->
            byComp[normalizeComponent(comp)]
        } ?: byPkg[targetPackage] ?: return null

        return runCatching {
            val res = context.packageManager.getResourcesForApplication(iconPackPkg)
            val id = res.getIdentifier(drawableName, "drawable", iconPackPkg)
                .takeIf { it != 0 }
                ?: res.getIdentifier(drawableName, "mipmap", iconPackPkg)
            if (id != 0) ResourcesCompat.getDrawable(res, id, null) else null
        }.onFailure { err ->
            FaserfLogger.d("PhoneIconPack", "Drawable lookup failed ($iconPackPkg/$drawableName): ${err.message}")
        }.getOrNull()
    }

    /** Pure-JVM testable `appfilter.xml` parser returning `(componentMap, packageMap)`. */
    fun parseAppFilterXml(parser: XmlPullParser): Pair<Map<String, String>, Map<String, String>> {
        val byComponent = LinkedHashMap<String, String>()
        val byPackage = LinkedHashMap<String, String>()
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && parser.name == "item") {
                val componentRaw = parser.getAttributeValue(null, "component").orEmpty()
                val drawable = parser.getAttributeValue(null, "drawable").orEmpty().trim()
                if (componentRaw.startsWith("ComponentInfo{") && drawable.isNotEmpty()) {
                    val inner = componentRaw.removePrefix("ComponentInfo{").removeSuffix("}")
                    val norm = normalizeComponent(inner)
                    if (norm.isNotEmpty()) {
                        byComponent[norm] = drawable
                        val pkg = norm.substringBefore('/')
                        if (pkg.isNotEmpty() && !byPackage.containsKey(pkg)) {
                            byPackage[pkg] = drawable
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return byComponent to byPackage
    }

    private fun ensureLoaded(context: Context, iconPackPkg: String) {
        if (componentMapCache.containsKey(iconPackPkg)) return
        val loaded = runCatching {
            val res = context.packageManager.getResourcesForApplication(iconPackPkg)
            loadFromXmlOrAssets(res, iconPackPkg)
        }.onFailure { err ->
            FaserfLogger.d("PhoneIconPack", "Failed loading appfilter for $iconPackPkg: ${err.message}")
        }.getOrDefault(emptyMap<String, String>() to emptyMap())
        componentMapCache[iconPackPkg] = loaded.first
        packageMapCache[iconPackPkg] = loaded.second
    }

    private fun loadFromXmlOrAssets(res: Resources, pkg: String): Pair<Map<String, String>, Map<String, String>> {
        val xmlId = res.getIdentifier("appfilter", "xml", pkg)
        if (xmlId != 0) {
            res.getXml(xmlId).use { parser -> return parseAppFilterXml(parser) }
        }
        return res.assets.open("appfilter.xml").use { stream ->
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(stream, "UTF-8")
            parseAppFilterXml(parser)
        }
    }

    private fun normalizeComponent(raw: String): String = raw.trim().replace("//", "/")
}
