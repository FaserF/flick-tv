// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.PluginRelayRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Selects which smart-home inventory sources populate [GoogleHomeRelayDriver.structuresFlow].
 */
enum class GoogleHomeSourceMode {
    MERGED,
    GOOGLE_HOME_ONLY,
    HOME_ASSISTANT_ONLY,
}

/**
 * Optional fallback interface backed by Home Assistant entities when the Phone relay is offline
 * or when operating in [GoogleHomeSourceMode.MERGED] / [GoogleHomeSourceMode.HOME_ASSISTANT_ONLY].
 */
interface HaGoogleHomeFallbackAdapter {
    val isAvailable: Boolean
    suspend fun executeCommand(command: GoogleHomeCommand): GoogleHomeCommandResult
    suspend fun fetchStructures(): List<GoogleHomeStructure> = emptyList()
}

/**
 * Cross-device Google Home relay driver over [PluginRelayRouter] namespace `"googlehome"`.
 *
 * - On **Phone** (`isRelayHost = true`): publishes live state snapshots from [localDriver],
 *   handles remote commands, automations, and Matter commissioning requests from TV / Desktop.
 * - On **Android TV / Tablet** (`isRelayHost = false`): consumes live snapshots from the Phone
 *   and merges eagerly fetched Home Assistant structures according to [sourceModeFlow].
 */
class GoogleHomeRelayDriver(
    private val isRelayHost: Boolean,
    private val deviceId: String = if (isRelayHost) "phone" else "tv",
    private val localDriver: GoogleHomeDriver? = null,
    private val haFallback: HaGoogleHomeFallbackAdapter? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    initialSourceMode: GoogleHomeSourceMode = GoogleHomeSourceMode.MERGED,
) : GoogleHomeDriver {
    private val _sourceMode = MutableStateFlow(initialSourceMode)
    val sourceModeFlow: StateFlow<GoogleHomeSourceMode> = _sourceMode.asStateFlow()

    @Volatile private var googleHomeStructures: List<GoogleHomeStructure> = emptyList()
    @Volatile private var haStructures: List<GoogleHomeStructure> = emptyList()

    private val _structures = MutableStateFlow<List<GoogleHomeStructure>>(emptyList())
    private val _automations = MutableStateFlow<List<GoogleHomeAutomation>>(emptyList())
    private val _events = MutableStateFlow<List<CameraEventEntry>>(emptyList())
    private val _capabilities = MutableStateFlow(
        GoogleHomeCapabilities(
            nativeSdkAvailable = localDriver?.capabilities?.value?.nativeSdkAvailable == true,
            relayConnected = false,
            haFallbackAvailable = haFallback?.isAvailable == true,
            matterCommissioningSupported = localDriver?.capabilities?.value?.matterCommissioningSupported == true,
            driverKind = if (isRelayHost) "relay_host" else "relay_client",
        ),
    )

    override val structuresFlow: StateFlow<List<GoogleHomeStructure>> = _structures.asStateFlow()
    override val automationsFlow: StateFlow<List<GoogleHomeAutomation>> = _automations.asStateFlow()
    override val cameraEventsFlow: StateFlow<List<CameraEventEntry>> = _events.asStateFlow()
    override val capabilities: StateFlow<GoogleHomeCapabilities> = _capabilities.asStateFlow()

    @Volatile
    private var lastAck: GoogleHomeCommandResult? = null
    private val started = AtomicBoolean(false)
    private val collectorJobs = mutableListOf<Job>()

    fun setSourceMode(mode: GoogleHomeSourceMode) {
        if (_sourceMode.value == mode) return
        _sourceMode.value = mode
        recomputeStructures()
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        PluginRelayRouter.registerHandler(GoogleHomeRelayProtocol.NAMESPACE) { topic, payload ->
            handleRelayMessage(topic, payload)
        }
        _capabilities.value = _capabilities.value.copy(relayConnected = true)
        if (isRelayHost && localDriver != null) {
            collectorJobs += scope.launch {
                localDriver.structuresFlow.collect {
                    googleHomeStructures = it
                    recomputeStructures()
                    publishSnapshot()
                }
            }
            collectorJobs += scope.launch { localDriver.automationsFlow.collect { _automations.value = it; publishSnapshot() } }
            collectorJobs += scope.launch { localDriver.cameraEventsFlow.collect { _events.value = it; publishSnapshot() } }
        }
        collectorJobs += scope.launch { refreshStructures() }
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        collectorJobs.forEach { it.cancel() }
        collectorJobs.clear()
        PluginRelayRouter.unregisterHandler(GoogleHomeRelayProtocol.NAMESPACE)
        _capabilities.value = _capabilities.value.copy(relayConnected = false)
    }

    /**
     * Eagerly refreshes inventory from BOTH the local Google Home SDK/driver (when host)
     * and the Home Assistant adapter whenever available.
     */
    suspend fun refreshStructures() {
        if (isRelayHost && localDriver != null) {
            if (localDriver is AndroidGoogleHomeSdkDriver) {
                localDriver.refresh()
            }
            googleHomeStructures = localDriver.structuresFlow.value
        }
        val ha = haFallback
        if (ha != null && ha.isAvailable) {
            haStructures = runCatching { ha.fetchStructures() }
                .onFailure { err -> FaserfLogger.w("GoogleHomeRelay", "HA fetchStructures failed", err) }
                .getOrDefault(emptyList())
            _capabilities.value = _capabilities.value.copy(haFallbackAvailable = true)
        }
        recomputeStructures()
    }

    private fun recomputeStructures() {
        _structures.value = mergeStructures(
            googleHome = googleHomeStructures,
            homeAssistant = haStructures,
            mode = _sourceMode.value,
        )
    }

    fun publishSnapshot(): Boolean {
        val snapshot = GoogleHomeSnapshot(
            structures = _structures.value,
            automations = _automations.value,
            cameraEvents = _events.value,
            updatedAtMs = System.currentTimeMillis(),
            sourceDeviceId = deviceId,
        )
        val encoded = GoogleHomeRelayProtocol.encodeSnapshot(snapshot, deviceId)
        return PluginRelayRouter.publish(
            GoogleHomeRelayProtocol.NAMESPACE,
            GoogleHomeRelayProtocol.SUBTOPIC_STATE_SYNC,
            encoded,
        )
    }

    fun handleRelayMessage(topic: String, payload: String) {
        when {
            topic.endsWith("/${GoogleHomeRelayProtocol.SUBTOPIC_STATE_SYNC}") && !isRelayHost -> {
                GoogleHomeRelayProtocol.decodeSnapshot(payload).onSuccess { snap ->
                    googleHomeStructures = snap.structures
                    recomputeStructures()
                    _automations.value = snap.automations
                    _events.value = snap.cameraEvents
                    _capabilities.value = _capabilities.value.copy(relayConnected = true)
                }.onFailure { err ->
                    FaserfLogger.w("GoogleHomeRelay", "Invalid state_sync payload", err)
                }
            }
            topic.endsWith("/${GoogleHomeRelayProtocol.SUBTOPIC_EVENT_PUSH}") && !isRelayHost -> {
                GoogleHomeRelayProtocol.decodeEvent(payload).onSuccess { event ->
                    _events.value = (listOf(event) + _events.value).distinctBy { it.id }.take(50)
                }.onFailure { err ->
                    FaserfLogger.w("GoogleHomeRelay", "Invalid event_push payload", err)
                }
            }
            topic.endsWith("/${GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_ACK}") && !isRelayHost -> {
                GoogleHomeRelayProtocol.decodeCommandResult(payload).onSuccess { ack ->
                    lastAck = ack
                }.onFailure { err ->
                    FaserfLogger.w("GoogleHomeRelay", "Invalid command_ack payload", err)
                }
            }
            topic.endsWith("/${GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_REQ}") && isRelayHost -> {
                GoogleHomeRelayProtocol.decodeCommand(payload).onSuccess { cmd ->
                    scope.launch {
                        val result = localDriver?.executeCommand(cmd)
                            ?: GoogleHomeCommandResult(false, "No local Home driver on host", cmd.deviceId, cmd.requestId)
                        PluginRelayRouter.publish(
                            GoogleHomeRelayProtocol.NAMESPACE,
                            GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_ACK,
                            GoogleHomeRelayProtocol.encodeCommandResult(result),
                        )
                    }
                }.onFailure { err ->
                    FaserfLogger.w("GoogleHomeRelay", "Invalid command_req payload", err)
                }
            }
            topic.endsWith("/${GoogleHomeRelayProtocol.SUBTOPIC_AUTOMATION_REQ}") && isRelayHost -> {
                scope.launch {
                    val result = localDriver?.triggerAutomation(payload.trim())
                        ?: GoogleHomeCommandResult(false, "No local Home driver on host")
                    PluginRelayRouter.publish(
                        GoogleHomeRelayProtocol.NAMESPACE,
                        GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_ACK,
                        GoogleHomeRelayProtocol.encodeCommandResult(result),
                    )
                }
            }
            topic.endsWith("/$SUBTOPIC_AUTOMATION_CREATE_REQ") && isRelayHost -> {
                decodeAutomationDraft(payload).onSuccess { (draft, requestId) ->
                    scope.launch {
                        val driver = localDriver
                        val result = if (driver == null) {
                            GoogleHomeCommandResult(false, "No local Home driver on host", requestId = requestId)
                        } else {
                            driver.createAutomation(draft).fold(
                                onSuccess = { created ->
                                    GoogleHomeCommandResult(
                                        success = true,
                                        message = "Created automation: ${created.name}",
                                        deviceId = created.id,
                                        requestId = requestId,
                                    )
                                },
                                onFailure = { err ->
                                    GoogleHomeCommandResult(
                                        success = false,
                                        message = err.message ?: "Failed to create automation",
                                        requestId = requestId,
                                    )
                                },
                            )
                        }
                        PluginRelayRouter.publish(
                            GoogleHomeRelayProtocol.NAMESPACE,
                            GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_ACK,
                            GoogleHomeRelayProtocol.encodeCommandResult(result),
                        )
                    }
                }.onFailure { err ->
                    FaserfLogger.w("GoogleHomeRelay", "Invalid automation_create_req payload", err)
                    scope.launch {
                        val ack = GoogleHomeCommandResult(false, "Invalid automation draft payload")
                        PluginRelayRouter.publish(
                            GoogleHomeRelayProtocol.NAMESPACE,
                            GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_ACK,
                            GoogleHomeRelayProtocol.encodeCommandResult(ack),
                        )
                    }
                }
            }
            topic.endsWith("/${GoogleHomeRelayProtocol.SUBTOPIC_COMMISSIONING_REQ}") && isRelayHost -> {
                scope.launch {
                    val setupPayload = payload.trim().ifEmpty { null }
                    val result = localDriver?.startCommissioning(setupPayload)
                        ?: GoogleHomeCommandResult(false, "No local Home driver on host for Matter commissioning")
                    PluginRelayRouter.publish(
                        GoogleHomeRelayProtocol.NAMESPACE,
                        GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_ACK,
                        GoogleHomeRelayProtocol.encodeCommandResult(result),
                    )
                }
            }
            else -> FaserfLogger.d("GoogleHomeRelay", "Ignored relay message on topic $topic")
        }
    }

    override suspend fun executeCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
        if (isRelayHost && localDriver != null) return localDriver.executeCommand(command)
        val req = if (command.requestId.isBlank()) command.copy(requestId = UUID.randomUUID().toString().take(8)) else command
        if (_sourceMode.value == GoogleHomeSourceMode.HOME_ASSISTANT_ONLY) {
            val ha = haFallback?.takeIf { it.isAvailable }
            return ha?.executeCommand(req)
                ?: GoogleHomeCommandResult(false, "Home Assistant adapter unavailable", req.deviceId, req.requestId)
        }
        val sent = PluginRelayRouter.publish(
            GoogleHomeRelayProtocol.NAMESPACE,
            GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_REQ,
            GoogleHomeRelayProtocol.encodeCommand(req, deviceId),
        )
        if (sent) return GoogleHomeCommandResult(true, "Dispatched to paired Phone", req.deviceId, req.requestId)
        val fallback = haFallback?.takeIf { it.isAvailable }
        if (fallback != null) {
            FaserfLogger.i("GoogleHomeRelay", "Relay unavailable; routing ${req.deviceId} via Home Assistant fallback")
            return fallback.executeCommand(req)
        }
        return GoogleHomeCommandResult(false, "Phone relay offline and no Home Assistant fallback", req.deviceId, req.requestId)
    }

    override suspend fun triggerAutomation(automationId: String): GoogleHomeCommandResult {
        if (isRelayHost && localDriver != null) return localDriver.triggerAutomation(automationId)
        val sent = PluginRelayRouter.publish(GoogleHomeRelayProtocol.NAMESPACE, GoogleHomeRelayProtocol.SUBTOPIC_AUTOMATION_REQ, automationId)
        return if (sent) GoogleHomeCommandResult(true, "Automation requested on paired Phone")
        else GoogleHomeCommandResult(false, "Phone relay offline")
    }

    override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> {
        if (isRelayHost && localDriver != null) return localDriver.createAutomation(draft)
        if (!draft.isValid) {
            return Result.failure(IllegalArgumentException("Automation draft requires a name and at least one action"))
        }
        val requestId = "auto-pending-${UUID.randomUUID().toString().take(8)}"
        val sent = PluginRelayRouter.publish(
            GoogleHomeRelayProtocol.NAMESPACE,
            SUBTOPIC_AUTOMATION_CREATE_REQ,
            encodeAutomationDraft(draft, deviceId, requestId),
        )
        return if (sent) {
            val structureId = _structures.value.firstOrNull()?.id ?: "pending"
            Result.success(
                GoogleHomeAutomation(
                    id = requestId,
                    name = draft.name,
                    structureId = structureId,
                    enabled = false,
                    trigger = draft.trigger,
                    actions = draft.actions,
                ),
            )
        } else {
            Result.failure(IllegalStateException("Phone relay offline"))
        }
    }

    override suspend fun startCommissioning(setupPayload: String?): GoogleHomeCommandResult {
        if (isRelayHost && localDriver != null) return localDriver.startCommissioning(setupPayload)
        val sent = PluginRelayRouter.publish(
            GoogleHomeRelayProtocol.NAMESPACE,
            GoogleHomeRelayProtocol.SUBTOPIC_COMMISSIONING_REQ,
            setupPayload.orEmpty(),
        )
        return if (sent) GoogleHomeCommandResult(true, "Commissioning opened on paired Phone")
        else GoogleHomeCommandResult(false, "Matter commissioning requires the paired Phone")
    }

    fun lastAckResult(): GoogleHomeCommandResult? = lastAck

    companion object {
        const val SUBTOPIC_AUTOMATION_CREATE_REQ = "automation_create_req"

        internal fun encodeAutomationDraft(
            draft: GoogleHomeAutomationDraft,
            senderId: String = "",
            requestId: String = "",
        ): String = JSONObject().apply {
            put("v", GoogleHomeRelayProtocol.PROTOCOL_VERSION)
            put("type", SUBTOPIC_AUTOMATION_CREATE_REQ)
            put("senderId", senderId)
            put("requestId", requestId)
            put("name", draft.name)
            put("originalPrompt", draft.originalPrompt)
            put("locale", draft.locale)
            put("confidence", draft.confidence)
            put("warnings", JSONArray(draft.warnings))
            put("trigger", JSONObject().apply {
                put("type", draft.trigger.type)
                put("description", draft.trigger.description)
                draft.trigger.cronOrTime?.let { put("cronOrTime", it) }
                draft.trigger.deviceId?.let { put("deviceId", it) }
            })
            put("actions", JSONArray().apply {
                draft.actions.forEach { act ->
                    put(JSONObject().apply {
                        put("targetId", act.targetId)
                        put("targetName", act.targetName)
                        put("traitName", act.traitName)
                        put("command", act.command)
                        put("params", JSONObject().apply { act.params.forEach { (k, v) -> put(k, v) } })
                    })
                }
            })
        }.toString()

        internal fun decodeAutomationDraft(raw: String): Result<Pair<GoogleHomeAutomationDraft, String>> = runCatching {
            val obj = JSONObject(raw)
            val requestId = obj.optString("requestId", "")
            val tr = obj.optJSONObject("trigger") ?: JSONObject()
            val warningsArr = obj.optJSONArray("warnings")
            val warnings = buildList {
                if (warningsArr != null) {
                    for (i in 0 until warningsArr.length()) add(warningsArr.optString(i))
                }
            }
            val actionsArr = obj.optJSONArray("actions")
            val actions = buildList {
                if (actionsArr != null) {
                    for (i in 0 until actionsArr.length()) {
                        val a = actionsArr.optJSONObject(i) ?: continue
                        val pObj = a.optJSONObject("params")
                        val params = buildMap<String, String> {
                            pObj?.keys()?.forEach { k -> put(k, pObj.optString(k, "")) }
                        }
                        add(
                            GoogleHomeActionSpec(
                                targetId = a.optString("targetId", ""),
                                targetName = a.optString("targetName", ""),
                                traitName = a.optString("traitName", "on_off"),
                                command = a.optString("command", ""),
                                params = params,
                            ),
                        )
                    }
                }
            }
            val draft = GoogleHomeAutomationDraft(
                name = obj.getString("name"),
                originalPrompt = obj.optString("originalPrompt", ""),
                locale = obj.optString("locale", "en"),
                trigger = GoogleHomeTrigger(
                    type = tr.optString("type", "manual"),
                    description = tr.optString("description", ""),
                    cronOrTime = tr.optString("cronOrTime", "").ifBlank { null },
                    deviceId = tr.optString("deviceId", "").ifBlank { null },
                ),
                actions = actions,
                warnings = warnings,
                confidence = obj.optDouble("confidence", 0.0),
            )
            draft to requestId
        }

        /**
         * Combines Google Home and Home Assistant structures according to [mode].
         * In [GoogleHomeSourceMode.MERGED] mode, devices are deduplicated by normalized
         * `(name, roomName, deviceType)` keeping Google Home entries ahead of HA duplicates.
         */
        fun mergeStructures(
            googleHome: List<GoogleHomeStructure>,
            homeAssistant: List<GoogleHomeStructure>,
            mode: GoogleHomeSourceMode,
        ): List<GoogleHomeStructure> = when (mode) {
            GoogleHomeSourceMode.GOOGLE_HOME_ONLY -> googleHome
            GoogleHomeSourceMode.HOME_ASSISTANT_ONLY -> homeAssistant
            GoogleHomeSourceMode.MERGED -> {
                val seenKeys = mutableSetOf<Triple<String, String, GoogleHomeDeviceType>>()
                val mergedRooms = LinkedHashMap<String, GoogleHomeRoom>()
                var primaryStructureId = googleHome.firstOrNull()?.id ?: homeAssistant.firstOrNull()?.id ?: "merged"
                var primaryStructureName = googleHome.firstOrNull()?.name ?: homeAssistant.firstOrNull()?.name ?: "Home"
                fun addAll(source: List<GoogleHomeStructure>) {
                    source.forEach { structure ->
                        structure.rooms.forEach { room ->
                            val roomKey = room.name.trim().lowercase()
                            val uniqueDevices = room.devices.filter { dev ->
                                seenKeys.add(Triple(dev.name.trim().lowercase(), roomKey, dev.type))
                            }
                            if (uniqueDevices.isEmpty() && mergedRooms.containsKey(roomKey)) return@forEach
                            val existing = mergedRooms[roomKey]
                            mergedRooms[roomKey] = if (existing == null) {
                                room.copy(devices = uniqueDevices)
                            } else {
                                existing.copy(devices = existing.devices + uniqueDevices)
                            }
                        }
                    }
                }
                addAll(googleHome)
                addAll(homeAssistant)
                if (mergedRooms.isEmpty()) emptyList()
                else listOf(GoogleHomeStructure(primaryStructureId, primaryStructureName, mergedRooms.values.toList()))
            }
        }
    }
}
