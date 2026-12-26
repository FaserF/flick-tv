// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.phonelink

import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.net.InetAddress
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

/**
 * Dual-Path Phone Link client:
 * - Discovers direct LAN/Tailscale `_faserf-link._tcp.local.` peers via JmDNS.
 * - Prefers direct peer HTTP RPC/frames when paired; falls back seamlessly to Unified Hub REST/RPC.
 */
class DesktopPhoneLinkClient(
    private val http: OkHttpClient = OkHttpClient(),
    private val hubUrlProvider: () -> String = { "" },
    private val hubTokenProvider: () -> String = { "" },
    private val secretGetter: (String) -> String = { "" },
    private val secretSetter: (String, String) -> Unit = { _, _ -> },
    private val onToastNotify: (title: String, body: String) -> Unit = { _, _ -> },
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(PhoneLinkState())
    val state: StateFlow<PhoneLinkState> = _state.asStateFlow()

    private val lanPeers = ConcurrentHashMap<String, LinkedDevice>()
    private var jmdns: JmDNS? = null
    private var frameJob: Job? = null
    private val seenNotifs = ConcurrentHashMap.newKeySet<String>()

    val clipboardSync = DesktopClipboardSync(
        onLocalTextChanged = { txt -> scope.launch { pushClipboard(txt) } },
        onLocalImageChanged = { bytes -> scope.launch { pushClipboardImage(bytes) } },
    )

    fun startDiscovery() {
        if (jmdns != null) return
        scope.launch {
            runCatching {
                val dns = JmDNS.create(InetAddress.getLocalHost())
                jmdns = dns
                dns.addServiceListener(
                    SERVICE_TYPE,
                    object : ServiceListener {
                        override fun serviceAdded(event: ServiceEvent) {
                            dns.requestServiceInfo(event.type, event.name, true)
                        }

                        override fun serviceRemoved(event: ServiceEvent) {
                            lanPeers.values.firstOrNull { event.name.contains(it.deviceId) }?.let {
                                lanPeers.remove(it.deviceId)
                                mergeDevices()
                            }
                        }

                        override fun serviceResolved(event: ServiceEvent) {
                            val info = event.info
                            val host = info.inet4Addresses.firstOrNull()?.hostAddress ?: return
                            val devId = info.getPropertyString("device_id") ?: event.name
                            val model = info.getPropertyString("model") ?: devId
                            lanPeers[devId] = LinkedDevice(
                                deviceId = devId,
                                name = model,
                                platform = if (devId.contains("tv", ignoreCase = true)) "android-tv" else "android",
                                host = host,
                                port = info.port,
                                online = true,
                                directLan = true,
                            )
                            mergeDevices()
                        }
                    },
                )
            }.onFailure { err ->
                DesktopLog.d(TAG) { "Phone Link mDNS discovery unavailable: ${err.message}" }
            }
        }
    }

    fun selectDevice(deviceId: String) {
        _state.update { it.copy(selectedDeviceId = deviceId) }
        scope.launch { refreshAll() }
    }

    fun setAutoClipboard(enabled: Boolean) {
        clipboardSync.setEnabled(enabled)
        _state.update { it.copy(autoClipboardSync = enabled) }
    }

    suspend fun pairLanPeer(host: String, port: Int, pin: String): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("pin", pin.trim()).toString()
        val req = Request.Builder()
            .url("http://$host:$port/api/v1/pair")
            .post(body.toRequestBody(JSON_MT))
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val obj = JSONObject(resp.body?.string().orEmpty())
                val tok = obj.optString("token")
                val devId = obj.optString("device_id").ifBlank { "$host:$port" }
                if (tok.isBlank()) return@use false
                secretSetter("phonelink_token_$devId", tok)
                lanPeers[devId] = LinkedDevice(devId, devId, "android", host, port, online = true, directLan = true)
                _state.update { it.copy(selectedDeviceId = devId, statusNote = "Paired with $devId via LAN") }
                mergeDevices()
                true
            }
        }.onFailure { err ->
            _state.update { it.copy(statusNote = "Pairing failed: ${err.message}") }
        }.getOrDefault(false)
    }

    suspend fun sendRpc(method: String, params: JSONObject = JSONObject(), targetId: String? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val devId = targetId?.takeIf { it.isNotBlank() } ?: _state.value.selectedDeviceId
            val peer = lanPeers[devId]
            val lanToken = secretGetter("phonelink_token_$devId")
            if (peer != null && peer.host.isNotBlank() && lanToken.isNotBlank()) {
                val payload = JSONObject().put("method", method).put("params", params).toString()
                val req = Request.Builder()
                    .url("http://${peer.host}:${peer.port}/api/v1/rpc")
                    .addHeader("Authorization", "Bearer $lanToken")
                    .post(payload.toRequestBody(JSON_MT))
                    .build()
                val direct = runCatching {
                    http.newCall(req).execute().use { r -> JSONObject(r.body?.string().orEmpty()) }
                }.getOrNull()
                if (direct != null) return@withContext direct
            }
            val hubUrl = hubUrlProvider().trim().trimEnd('/')
            if (hubUrl.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "No LAN peer or Hub URL configured")
            val body = JSONObject().put("device_id", devId).put("action", method).put("params", params).toString()
            val reqB = Request.Builder()
                .url("$hubUrl/api/v1/mobile/command")
                .post(body.toRequestBody(JSON_MT))
            val tok = hubTokenProvider().trim()
            if (tok.isNotBlank()) reqB.addHeader("Authorization", "Bearer $tok")
            runCatching {
                http.newCall(reqB.build()).execute().use { r ->
                    val json = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrDefault(JSONObject())
                    if (json.optBoolean("blocked")) {
                        _state.update {
                            it.copy(
                                telegramApprovalRequired = true,
                                pendingSessionId = json.optString("session_id"),
                                statusNote = json.optString("reason", "Telegram approval required"),
                            )
                        }
                    }
                    json
                }
            }.getOrElse { err -> JSONObject().put("ok", false).put("error", err.message ?: "RPC failed") }
        }

    suspend fun refreshAll() {
        val hubUrl = hubUrlProvider().trim().trimEnd('/')
        if (hubUrl.isNotBlank()) {
            val reqB = Request.Builder().url("$hubUrl/api/v1/mobile/status").get()
            val tok = hubTokenProvider().trim()
            if (tok.isNotBlank()) reqB.addHeader("Authorization", "Bearer $tok")
            runCatching {
                withContext(Dispatchers.IO) {
                    http.newCall(reqB.build()).execute().use { r ->
                        if (!r.isSuccessful) return@use
                        val obj = JSONObject(r.body?.string().orEmpty())
                        applyHubStatus(obj)
                    }
                }
            }
        }
        val nRes = sendRpc("notification_list")
        val cRes = sendRpc("comms_threads")
        val callRes = sendRpc("call_log_list")
        val pRes = sendRpc("list_photos", JSONObject().put("limit", 24))
        val fRes = sendRpc("file_list", JSONObject().put("folder", _state.value.currentFolder))
        parseNotifications(unwrap(nRes, "notifications"))
        parseThreads(unwrap(cRes, "threads"))
        parseCalls(unwrap(callRes, "calls"))
        parsePhotos(unwrap(pRes, "photos"))
        parseFiles(unwrap(fRes, "files"), _state.value.currentFolder)
    }

    suspend fun replyNotification(key: String, text: String): Boolean {
        val res = sendRpc("notification_reply", JSONObject().put("key", key).put("text", text))
        val ok = res.optBoolean("ok")
        _state.update { it.copy(statusNote = if (ok) "Reply sent" else res.optString("error", "Reply failed")) }
        return ok
    }

    suspend fun dismissNotification(key: String): Boolean {
        val ok = sendRpc("notification_dismiss", JSONObject().put("key", key)).optBoolean("ok")
        if (ok) _state.update { s -> s.copy(notifications = s.notifications.filterNot { it.key == key }) }
        return ok
    }

    suspend fun sendSms(to: String, body: String): Boolean {
        val res = sendRpc("sms_send", JSONObject().put("to", to).put("body", body))
        val ok = res.optBoolean("ok")
        _state.update { it.copy(statusNote = if (ok) "SMS sent" else res.optString("error", "SMS failed")) }
        return ok
    }

    suspend fun dialNumber(number: String): Boolean = sendRpc("place_call", JSONObject().put("number", number)).optBoolean("ok")

    suspend fun pullClipboard(): String {
        val res = sendRpc("get_clipboard")
        val txt = res.optJSONObject("result")?.optString("text") ?: res.optString("text")
        _state.update { it.copy(clipboardText = txt, statusNote = "Clipboard synced") }
        clipboardSync.applyRemoteText(txt)
        return txt
    }

    suspend fun pushClipboard(text: String): Boolean {
        val ok = sendRpc("set_clipboard", JSONObject().put("text", text)).optBoolean("ok")
        _state.update { it.copy(clipboardText = text, statusNote = if (ok) "Clipboard pushed" else "Clipboard push failed") }
        return ok
    }

    suspend fun pushClipboardImage(pngBytes: ByteArray): Boolean {
        if (pngBytes.isEmpty()) return false
        val b64 = Base64.getEncoder().encodeToString(pngBytes)
        val ok = sendRpc(
            "set_clipboard_image",
            JSONObject().put("image_b64", b64).put("mime", "image/png"),
        ).optBoolean("ok")
        _state.update { it.copy(statusNote = if (ok) "Screenshot pushed to phone" else "Screenshot push failed") }
        return ok
    }

    fun clearIncomingCall() {
        _state.update { it.copy(incomingCall = null) }
    }

    suspend fun fetchPhotoFull(photoId: String): ByteArray? {
        val res = sendRpc("photo_get", JSONObject().put("photo_id", photoId).put("full", true))
        val b64 = res.optJSONObject("result")?.optString("data_b64") ?: res.optString("data_b64")
        return if (b64.isNotBlank()) runCatching { Base64.getDecoder().decode(b64) }.getOrNull() else null
    }

    suspend fun uploadFile(folder: String, localPath: Path): Boolean = withContext(Dispatchers.IO) {
        val bytes = runCatching { Files.readAllBytes(localPath) }.getOrNull() ?: return@withContext false
        val b64 = Base64.getEncoder().encodeToString(bytes)
        val res = sendRpc(
            "file_write_b64",
            JSONObject().put("folder", folder).put("filename", localPath.fileName.toString()).put("content_b64", b64),
        )
        val ok = res.optBoolean("ok")
        _state.update { it.copy(statusNote = if (ok) "Uploaded ${localPath.fileName}" else res.optString("error", "Upload failed")) }
        if (ok) parseFiles(unwrap(sendRpc("file_list", JSONObject().put("folder", folder)), "files"), folder)
        ok
    }

    suspend fun downloadFile(folder: String, filename: String): ByteArray? {
        val res = sendRpc("file_read_b64", JSONObject().put("folder", folder).put("filename", filename))
        val b64 = res.optJSONObject("result")?.optString("content_b64") ?: res.optString("content_b64")
        return if (b64.isNotBlank()) runCatching { Base64.getDecoder().decode(b64) }.getOrNull() else null
    }

    fun startScreenStream() {
        val sid = "desk_${System.currentTimeMillis()}"
        _state.update { it.copy(streaming = true, streamSessionId = sid, statusNote = "Starting screen stream…") }
        frameJob?.cancel()
        frameJob = scope.launch {
            sendRpc("screen_stream_start", JSONObject().put("session_id", sid).put("fps", 10))
            while (isActive && _state.value.streaming) {
                fetchLatestFrame(sid)
                delay(280L)
            }
        }
    }

    fun stopScreenStream() {
        frameJob?.cancel()
        frameJob = null
        _state.update { it.copy(streaming = false) }
        scope.launch { sendRpc("screen_stream_stop") }
    }

    private suspend fun fetchLatestFrame(sessionId: String) = withContext(Dispatchers.IO) {
        val devId = _state.value.selectedDeviceId
        val peer = lanPeers[devId]
        val lanToken = secretGetter("phonelink_token_$devId")
        if (peer != null && lanToken.isNotBlank()) {
            val req = Request.Builder()
                .url("http://${peer.host}:${peer.port}/api/v1/frame")
                .addHeader("Authorization", "Bearer $lanToken")
                .get()
                .build()
            val ok = runCatching {
                http.newCall(req).execute().use { r ->
                    if (r.header("Content-Type")?.contains("image") == true) {
                        val bytes = r.body?.bytes() ?: return@use false
                        val prot = r.header("X-Protected-App") == "true"
                        _state.update { it.copy(latestFrameBytes = bytes, frameProtected = prot) }
                        true
                    } else {
                        false
                    }
                }
            }.getOrDefault(false)
            if (ok) return@withContext
        }
        val hubUrl = hubUrlProvider().trim().trimEnd('/')
        if (hubUrl.isBlank()) return@withContext
        val enc = URLEncoder.encode(sessionId, Charsets.UTF_8)
        val reqB = Request.Builder().url("$hubUrl/api/v1/remote/webrtc/frame/$enc").get()
        val tok = hubTokenProvider().trim()
        if (tok.isNotBlank()) reqB.addHeader("Authorization", "Bearer $tok")
        runCatching {
            http.newCall(reqB.build()).execute().use { r ->
                if (!r.isSuccessful) return@use
                val obj = JSONObject(r.body?.string().orEmpty())
                val b64 = obj.optString("frame_b64")
                if (b64.isNotBlank()) {
                    _state.update {
                        it.copy(
                            latestFrameBytes = Base64.getDecoder().decode(b64),
                            frameProtected = obj.optBoolean("protected"),
                        )
                    }
                }
            }
        }
    }

    private fun unwrap(res: JSONObject, key: String): JSONArray =
        res.optJSONObject("result")?.optJSONArray(key) ?: res.optJSONArray(key) ?: JSONArray()

    private fun applyHubStatus(obj: JSONObject) {
        val devs = obj.optJSONArray("devices") ?: JSONArray()
        for (i in 0 until devs.length()) {
            val d = devs.optJSONObject(i) ?: continue
            val id = d.optString("device_id")
            if (id.isBlank()) continue
            val existing = lanPeers[id]
            lanPeers[id] = LinkedDevice(
                deviceId = id,
                name = d.optString("name", existing?.name ?: id),
                platform = d.optString("platform", existing?.platform ?: "android"),
                host = existing?.host.orEmpty(),
                port = existing?.port ?: 8766,
                online = d.optBoolean("ws_connected") || (existing?.online == true),
                directLan = existing?.directLan == true,
                batteryPct = if (d.has("battery_pct") && !d.isNull("battery_pct")) d.optInt("battery_pct") else null,
                charging = d.optBoolean("charging"),
                networkType = d.optString("network_type"),
                ringerMode = d.optString("ringer_mode", "normal"),
                dndOn = d.optString("dnd_mode") == "on",
            )
        }
        mergeDevices()
        parseNotifications(obj.optJSONArray("notifications") ?: JSONArray())
    }

    private fun mergeDevices() {
        val list = lanPeers.values.sortedWith(compareByDescending<LinkedDevice> { it.directLan }.thenByDescending { it.online }.thenBy { it.name })
        _state.update { s ->
            val sel = s.selectedDeviceId.ifBlank { list.firstOrNull()?.deviceId.orEmpty() }
            s.copy(devices = list, selectedDeviceId = sel)
        }
    }

    private fun parseNotifications(arr: JSONArray) {
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val key = o.optString("key", o.optString("id"))
            val title = o.optString("title")
            val text = o.optString("text")
            if (key.isNotBlank() && seenNotifs.add(key) && title.isNotBlank()) {
                val env = runCatching {
                    de.faserf.notify.NotificationEnvelope.fromJson(
                        JSONObject(o.toString()).put("id", key).put("message", o.optString("message").ifBlank { text }),
                    )
                }.getOrNull()
                if (env != null) {
                    de.faserf.desktop.windows.LauncherWindowsSupport.showNotificationEnvelope(
                        envelope = env,
                        fallbackTrayNotify = onToastNotify,
                    )
                } else {
                    onToastNotify(title, text)
                }
            }
            PhoneNotificationItem(
                key = key,
                pkg = o.optString("pkg", o.optString("package")),
                app = o.optString("app", o.optString("pkg")),
                title = title,
                text = text,
                timestampMs = o.optLong("timestamp", o.optLong("post_time")),
                hasInlineReply = o.optBoolean("has_inline_reply"),
            )
        }
        _state.update { it.copy(notifications = items) }
    }

    fun pollWindowsOsNotifications(deviceId: String = "windows-desktop"): List<de.faserf.notify.NotificationEnvelope> =
        de.faserf.desktop.windows.LauncherWindowsSupport.pollOsNotifications(deviceId)

    private fun parseThreads(arr: JSONArray) {
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val ch = when (o.optString("channel").lowercase()) {
                "whatsapp" -> CommsChannel.WHATSAPP
                "telegram" -> CommsChannel.TELEGRAM
                "signal" -> CommsChannel.SIGNAL
                else -> CommsChannel.SMS
            }
            UnifiedCommsThread(
                threadId = o.optString("thread_id"),
                channel = ch,
                title = o.optString("title"),
                sender = o.optString("sender"),
                preview = o.optString("preview"),
                timestampMs = o.optLong("timestamp"),
                hasInlineReply = o.optBoolean("has_inline_reply", true),
            )
        }
        _state.update { it.copy(threads = items) }
    }

    private fun parseCalls(arr: JSONArray) {
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            PhoneCallEntry(o.optString("number"), o.optString("name"), o.optString("type"), o.optLong("date"), o.optLong("duration"))
        }
        _state.update { it.copy(calls = items) }
    }

    private fun parsePhotos(arr: JSONArray) {
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val tb64 = o.optString("thumb_b64")
            PhonePhotoItem(
                id = o.optString("id"),
                name = o.optString("name", o.optString("filename")),
                mime = o.optString("mime", "image/jpeg"),
                sizeBytes = o.optLong("size"),
                dateAddedSec = o.optLong("date_added"),
                width = o.optInt("width"),
                height = o.optInt("height"),
                thumbBytes = if (tb64.isNotBlank()) runCatching { Base64.getDecoder().decode(tb64) }.getOrNull() else null,
            )
        }
        _state.update { it.copy(photos = items) }
    }

    private fun parseFiles(arr: JSONArray, folder: String) {
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            RemoteFileItem(o.optString("name"), o.optString("folder", folder), o.optLong("size"), o.optLong("modified"))
        }
        _state.update { it.copy(files = items, currentFolder = folder) }
    }

    override fun close() {
        frameJob?.cancel()
        clipboardSync.close()
        runCatching { jmdns?.close() }
        jmdns = null
        scope.cancel()
    }

    companion object {
        private const val TAG = "DesktopPhoneLinkClient"
        private const val SERVICE_TYPE = "_faserf-link._tcp.local."
        private val JSON_MT = "application/json".toMediaType()
    }
}
