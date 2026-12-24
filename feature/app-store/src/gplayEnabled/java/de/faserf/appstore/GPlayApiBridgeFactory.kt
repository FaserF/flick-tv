// SPDX-License-Identifier: MIT
package de.faserf.appstore

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit

/**
 * Build-time enabled bridge wrapping `com.auroraoss:gplayapi:4.0.0`.
 * Runtime opt-in (`enable_gplayapi && gplayapi_tos_accepted`) is enforced upstream
 * by [GPlayApiPowerUserDriver] before any method here is called.
 */
object GPlayApiBridgeFactory {
    fun create(): GPlayApiBridge = ReflectiveGPlayApiBridge()
}

private class ReflectiveGPlayApiBridge(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) : GPlayApiBridge {
    override val compiledIn: Boolean = true

    override suspend fun authenticateAnonymous(dispenserUrl: String): Result<GPlayApiSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(dispenserUrl.trim())
                    .header("Accept", "application/json")
                    .header("User-Agent", "com.aurora.store-4.6.1-63")
                    .build()
                val (email, token) = http.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "Aurora dispenser HTTP ${resp.code}" }
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val e = obj.optString("email").trim()
                    val t = obj.optString("aasToken").ifBlank { obj.optString("auth") }.trim()
                    check(e.isNotEmpty() && t.isNotEmpty()) { "Aurora dispenser returned incomplete session" }
                    e to t
                }
                val authData = buildAuthData(email, token, anonymous = true)
                GPlayApiSession(email = email, authMode = StoreAuthMode.ANONYMOUS_DISPENSER, nativeAuthData = authData)
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Anonymous gplayapi auth failed: ${err.message}", err)
            }
        }

    override suspend fun authenticateAccount(email: String, aasToken: String): Result<GPlayApiSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(email.isNotBlank() && aasToken.isNotBlank()) { "Google email and AAS token required" }
                val authData = buildAuthData(email.trim(), aasToken.trim(), anonymous = false)
                GPlayApiSession(email = email.trim(), authMode = StoreAuthMode.GOOGLE_ACCOUNT, nativeAuthData = authData)
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Account gplayapi auth failed: ${err.message}", err)
            }
        }

    override suspend fun search(
        session: GPlayApiSession,
        query: String,
        limit: Int,
    ): Result<List<StoreAppListing>> = withContext(Dispatchers.IO) {
        runCatching {
            val authData = checkNotNull(session.nativeAuthData) { "Missing gplayapi authData" }
            val helper = instantiateHelper("com.aurora.gplayapi.helpers.SearchHelper", authData)
            val twoArg = helper.javaClass.methods.firstOrNull {
                it.name == "searchResults" && it.parameterCount == 2 &&
                    it.parameterTypes[0] == String::class.java &&
                    it.parameterTypes[1] == String::class.java
            }
            val oneArg = findMethod(helper.javaClass, "searchResults", 1)
            val bundle = when {
                twoArg != null -> twoArg.invoke(helper, query.trim(), "")
                oneArg != null -> oneArg.invoke(helper, query.trim())
                else -> error("SearchHelper.searchResults not found")
            } ?: return@runCatching emptyList()
            val apps = readProperty(bundle, "appList") as? Iterable<*> ?: return@runCatching emptyList()
            apps.filterNotNull().take(limit.coerceAtLeast(1)).mapNotNull(::mapNativeApp)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "gplayapi search failed: ${err.message}", err)
        }
    }

    override suspend fun details(
        session: GPlayApiSession,
        packageName: String,
    ): Result<StoreAppListing?> = withContext(Dispatchers.IO) {
        runCatching {
            val authData = checkNotNull(session.nativeAuthData) { "Missing gplayapi authData" }
            val helper = instantiateHelper("com.aurora.gplayapi.helpers.AppDetailsHelper", authData)
            val method = helper.javaClass.methods.firstOrNull {
                it.name == "getAppByPackageName" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == String::class.java
            } ?: error("AppDetailsHelper.getAppByPackageName(String) not found")
            val nativeApp = method.invoke(helper, packageName.trim()) ?: return@runCatching null
            mapNativeApp(nativeApp)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "gplayapi details failed for $packageName: ${err.message}", err)
        }
    }

    override suspend fun resolveDownloadUrls(
        session: GPlayApiSession,
        packageName: String,
        versionCode: Long,
        offerType: Int,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val authData = checkNotNull(session.nativeAuthData) { "Missing gplayapi authData" }
            val helper = instantiateHelper("com.aurora.gplayapi.helpers.PurchaseHelper", authData)
            val fourArg = helper.javaClass.methods.firstOrNull {
                it.name == "purchase" && it.parameterCount == 4
            }
            val threeArg = helper.javaClass.methods.firstOrNull {
                it.name == "purchase" && it.parameterCount == 3
            }
            val method = fourArg ?: threeArg ?: error("PurchaseHelper.purchase not found")
            val verArg: Any = if (method.parameterTypes[1] == Int::class.javaPrimitiveType) {
                versionCode.toInt()
            } else {
                versionCode
            }
            val rawResult = if (fourArg != null) {
                fourArg.invoke(helper, packageName.trim(), verArg, offerType, "")
            } else {
                method.invoke(helper, packageName.trim(), verArg, offerType)
            }
            val files = rawResult as? Iterable<*> ?: return@runCatching emptyList()
            files.filterNotNull().mapNotNull { file ->
                (readProperty(file, "url") as? String)?.takeIf { it.startsWith("https://") }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "gplayapi purchase failed for $packageName: ${err.message}", err)
        }
    }

    private fun buildAuthData(email: String, aasToken: String, anonymous: Boolean = false): Any {
        val helperCls = Class.forName("com.aurora.gplayapi.helpers.AuthHelper")
        // Kotlin object singleton (gplayapi 3.4.0+)
        val instance = runCatching { helperCls.getField("INSTANCE").get(null) }.getOrNull()
        if (instance != null) {
            val sixArg = helperCls.methods.firstOrNull {
                it.name == "build" && it.parameterCount == 6 &&
                    it.parameterTypes[0] == String::class.java &&
                    it.parameterTypes[1] == String::class.java
            }
            if (sixArg != null) {
                val tokenEnumCls = sixArg.parameterTypes[2]
                val tokenEnum = tokenEnumCls.enumConstants?.firstOrNull {
                    (it as? Enum<*>)?.name == if (anonymous) "AUTH" else "AAS"
                } ?: tokenEnumCls.enumConstants?.firstOrNull()
                val props = loadDeviceProperties()
                return checkNotNull(
                    sixArg.invoke(instance, email, aasToken, tokenEnum, anonymous, props, java.util.Locale.getDefault()),
                )
            }
        }
        val buildMethods = helperCls.methods.filter { it.name == "build" && it.parameterCount >= 2 }
        val twoArg = buildMethods.firstOrNull {
            it.parameterCount == 2 &&
                it.parameterTypes[0] == String::class.java &&
                it.parameterTypes[1] == String::class.java
        }
        if (twoArg != null) return checkNotNull(twoArg.invoke(null, email, aasToken))
        val companion = runCatching { helperCls.getField("Companion").get(null) }.getOrNull()
        val compTwoArg = companion?.javaClass?.methods?.firstOrNull {
            it.name == "build" && it.parameterCount == 2 &&
                it.parameterTypes[0] == String::class.java &&
                it.parameterTypes[1] == String::class.java
        }
        if (companion != null && compTwoArg != null) {
            return checkNotNull(compTwoArg.invoke(companion, email, aasToken))
        }
        error("Compatible AuthHelper.build overload not found in gplayapi")
    }

    private fun loadDeviceProperties(): java.util.Properties {
        val loaded = runCatching {
            val dmCls = Class.forName("com.aurora.gplayapi.DeviceManager")
            val dm = dmCls.getField("INSTANCE").get(null)
            val m = dmCls.methods.firstOrNull { it.name == "loadProperties" && it.parameterCount == 1 }
            m?.invoke(dm, "px_7a.properties") as? java.util.Properties
        }.getOrNull()
        return loaded ?: java.util.Properties()
    }

    private fun instantiateHelper(className: String, authData: Any): Any {
        val cls = Class.forName(className)
        cls.constructors.firstOrNull { it.parameterCount == 1 }?.let { ctor ->
            return ctor.newInstance(authData)
        }
        val companion = runCatching { cls.getField("Companion").get(null) }.getOrNull()
        val withMethod = companion?.javaClass?.methods?.firstOrNull {
            it.name == "with" && it.parameterCount == 1
        }
        if (companion != null && withMethod != null) {
            return checkNotNull(withMethod.invoke(companion, authData))
        }
        error("Cannot instantiate $className")
    }

    private fun findMethod(cls: Class<*>, name: String, paramCount: Int): Method? =
        cls.methods.firstOrNull { it.name == name && it.parameterCount == paramCount }

    private fun readProperty(target: Any, name: String): Any? {
        val getter = "get${name.replaceFirstChar { it.uppercaseChar() }}"
        return runCatching {
            target.javaClass.methods.firstOrNull { it.name == getter && it.parameterCount == 0 }?.invoke(target)
        }.onFailure { err ->
            FaserfLogger.d(TAG, "Property read failed for $name: ${err.message}")
        }.getOrNull()
    }

    private fun mapNativeApp(nativeApp: Any): StoreAppListing? {
        val pkg = (readProperty(nativeApp, "packageName") as? String)?.trim().orEmpty()
        if (pkg.isEmpty()) return null
        val displayName = (readProperty(nativeApp, "displayName") as? String)?.ifBlank { pkg } ?: pkg
        val versionCode = when (val raw = readProperty(nativeApp, "versionCode")) {
            is Number -> raw.toLong()
            else -> 0L
        }
        val iconObj = readProperty(nativeApp, "iconArtwork")
        val iconUrl = iconObj?.let { readProperty(it, "url") as? String }?.ifBlank { null }
        val offerType = (readProperty(nativeApp, "offerType") as? Number)?.toInt() ?: 1
        val sizeBytes = (readProperty(nativeApp, "size") as? Number)?.toLong() ?: 0L
        val ratingObj = readProperty(nativeApp, "labeledRating") as? String
        return StoreAppListing(
            id = pkg,
            title = displayName,
            developer = (readProperty(nativeApp, "developerName") as? String).orEmpty(),
            summary = (readProperty(nativeApp, "shortDescription") as? String).orEmpty(),
            description = (readProperty(nativeApp, "description") as? String).orEmpty(),
            backend = StoreBackend.GPLAY_API,
            iconUrl = iconUrl,
            versionName = (readProperty(nativeApp, "versionName") as? String).orEmpty(),
            versionCode = versionCode,
            sizeBytes = sizeBytes,
            offerType = offerType,
            rating = ratingObj?.toDoubleOrNull(),
        )
    }

    private companion object {
        const val TAG = "GPlayApiBridge"
    }
}
