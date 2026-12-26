package de.faserf.hamqtt.companion

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import de.faserf.common.EcosystemConfigStore
import de.faserf.hamqtt.LoopbackAdbClient
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CompanionSecurityTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }

    private fun newAuthContext(prefs: SharedPreferences): Context = mockk(relaxed = true) {
        every { getSharedPreferences(any(), any()) } returns prefs
    }

    @Test
    fun pairingStartsClosedAndRejectsCredentialsUntilOpened() {
        val prefs = InMemorySharedPreferences()
        val store = CompanionAuthStore(newAuthContext(prefs))
        assertFalse(store.isPairingActive())
        assertNull(store.pairWithCredential("000000", "Phone", "127.0.0.1"))
        val (pin, _) = store.openPairingWindow()
        assertTrue(pin.length == 6)
        assertTrue(store.isPairingActive())
    }

    @Test
    fun fiveWrongPinsLockOutAndClosePairingWindow() {
        val prefs = InMemorySharedPreferences()
        val store = CompanionAuthStore(newAuthContext(prefs))
        val (pin, _) = store.openPairingWindow()
        val wrong = if (pin == "000000") "999999" else "000000"
        repeat(5) {
            assertNull(store.pairWithCredential(wrong, "Attacker", "127.0.0.1"))
        }
        assertTrue(store.isLockedOut())
        assertFalse(store.isPairingActive())
        assertNull(store.pairWithCredential(pin, "Legit", "127.0.0.1"))
    }

    @Test
    fun validPinIsSingleUseStoresHashedTokenAndSupportsRevocation() {
        val prefs = InMemorySharedPreferences()
        val store = CompanionAuthStore(newAuthContext(prefs))
        val (pin, _) = store.openPairingWindow()

        val issued = store.pairWithCredential(pin, "Tablet", "127.0.0.1")
        assertNotNull(issued)
        assertFalse(store.isPairingActive())
        assertNull(store.pairWithCredential(pin, "Replay", "127.0.0.1"))

        val rawJson = prefs.getString("paired_devices", "").orEmpty()
        assertFalse("Raw bearer token must never be persisted", rawJson.contains(issued!!.bearerToken))
        assertTrue(rawJson.contains(CompanionAuthStore.sha256Hex(issued.bearerToken)))

        assertNotNull(store.authenticate(issued.bearerToken, "127.0.0.1"))
        assertTrue(store.revoke(issued.deviceId))
        assertNull(store.authenticate(issued.bearerToken, "127.0.0.1"))
    }

    @Test
    fun resolveSafePathConfinesAppDropsAndBlocksTraversal() {
        val tmpFilesDir = Files.createTempDirectory("companion-files").toFile()
        try {
            val audioManager = mockk<AudioManager>(relaxed = true)
            val context = mockk<Context>(relaxed = true) {
                every { filesDir } returns tmpFilesDir
                every { getSharedPreferences(any(), any()) } returns InMemorySharedPreferences()
                every { getSystemService(Context.AUDIO_SERVICE) } returns audioManager
            }
            val configStore = mockk<EcosystemConfigStore>(relaxed = true)
            val adb = mockk<LoopbackAdbClient>(relaxed = true)
            val auth = CompanionAuthStore(context)
            val actions = TvCompanionActions(context, configStore, adb, auth)

            val allowed = actions.resolveSafePath("app/test.apk")
            assertNotNull(allowed)
            val expectedRoot = File(tmpFilesDir, "companion_drops").canonicalFile
            assertEquals(File(expectedRoot, "test.apk").canonicalPath, allowed!!.canonicalPath)

            assertNull(actions.resolveSafePath("app/../../shared_prefs/secret.xml"))
            assertNull(actions.resolveSafePath("app/../private.db"))
        } finally {
            tmpFilesDir.deleteRecursively()
        }
    }
}
