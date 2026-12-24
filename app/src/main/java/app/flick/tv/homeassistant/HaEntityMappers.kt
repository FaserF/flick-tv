package app.flick.tv.homeassistant

import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.ha.HaLiveEntity
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Pure JSON parsing, state-mapping, and HTTP helper routines extracted from [HomeAssistantRepository]. */
internal fun parseHaJsonArray(value: String): JSONArray = try {
    JSONArray(value)
} catch (error: Exception) {
    FaserfLogger.w("HaEntityMappers", "Invalid Home Assistant JSON array response", error)
    throw HaException("Home Assistant returned an invalid response")
}

internal fun mapHaDiscoveredEntities(
    values: JSONArray,
    domainFor: (String) -> String?,
    include: (JSONObject) -> Boolean,
): List<HaEntity> = (0 until values.length()).mapNotNull { index ->
    val item = values.optJSONObject(index) ?: return@mapNotNull null
    if (!include(item)) return@mapNotNull null
    val id = item.optString("entity_id")
    val domain = domainFor(id) ?: return@mapNotNull null
    val name = HaPolicy.text(item.optJSONObject("attributes")?.optString("friendly_name").orEmpty())
        .ifEmpty { id.substringAfter('.').replace('_', ' ') }
    HaEntity(id, name, domain)
}.distinctBy { it.entityId }.sortedWith(compareBy({ it.domain }, { it.name.lowercase() }))

internal fun mapHaStateObservation(
    spec: HaControlSpec,
    current: HaControl?,
    value: JSONObject?,
): HaControl {
    val state = value?.optString("state")?.let { HaPolicy.text(it, 80) }?.takeIf { it.isNotEmpty() }
    val brightness = value?.optJSONObject("attributes")?.optInt("brightness", -1)?.takeIf { it in 0..255 }
        ?.let { ((it / 255.0) * 100).toInt() }
    val error = if (state == null || state in setOf("unknown", "unavailable")) "Unavailable" else null
    return (current ?: haInitialControl(spec)).copy(
        name = spec.name,
        state = state,
        brightness = brightness,
        error = error,
    )
}

internal fun haInitialControl(spec: HaControlSpec): HaControl =
    HaControl(spec.entityId, spec.name, spec.entityId.substringBefore('.'))

internal fun haErrorMessage(error: Exception): String =
    (error as? HaException)?.message ?: "Home Assistant is unavailable"

internal fun isValidHaApiResponse(response: String): Boolean = runCatching {
    JSONObject(response).optString("message") == "API running."
}.onFailure { err ->
    FaserfLogger.w("HaEntityMappers", "Failed parsing Home Assistant /api/ response", err)
}.getOrDefault(false)

/** Converts a live repository entity into [HaControl] for Universal Search and legacy views. */
fun HaLiveEntity.toHaControl(): HaControl = HaControl(
    id = entityId,
    name = name,
    kind = domain,
    state = state,
    brightness = brightness.takeIf { it in 0..255 }?.let { ((it / 255.0) * 100).toInt() },
    error = if (state in setOf("unknown", "unavailable")) "Unavailable" else null,
)

internal suspend fun fetchHaEntityStateJson(
    transport: HaTransport,
    connection: HaCredentials,
    entityId: String,
): JSONObject {
    val response = transport.request(connection, "/api/states/$entityId")
    return withContext(Dispatchers.Default) { JSONObject(response) }
}

internal suspend fun sendHaServiceRequest(
    transport: HaTransport,
    connection: HaCredentials,
    domain: String,
    service: String,
    entityId: String,
) {
    transport.request(connection, "/api/services/$domain/$service", JSONObject().put("entity_id", entityId).toString())
}

internal suspend fun validateHaApiEndpoint(transport: HaTransport, connection: HaCredentials) {
    if (!isValidHaApiResponse(transport.request(connection, "/api/", maximumBytes = 16 * 1024))) {
        throw HaException("The server did not return a Home Assistant API response")
    }
}

internal suspend fun discoverHaEntities(
    transport: HaTransport,
    connection: HaCredentials,
    domainFor: (String) -> String?,
    include: (JSONObject) -> Boolean,
    onHttpResult: (available: Boolean, rejected: Boolean) -> Unit,
): List<HaEntity> {
    val values = try {
        parseHaJsonArray(transport.request(connection, "/api/states", maximumBytes = 4 * 1024 * 1024))
    } catch (error: HaException) {
        if (error.authenticationRejected) onHttpResult(false, true)
        throw error
    }
    onHttpResult(true, false)
    return mapHaDiscoveredEntities(values, domainFor, include)
}

internal suspend fun readHaControlOnce(
    transport: HaTransport,
    connection: HaCredentials,
    spec: HaControlSpec,
    versions: Map<String, AtomicLong>,
    onHttpResult: (available: Boolean, rejected: Boolean) -> Unit,
    onObserved: (JSONObject, Long) -> Unit,
    onError: (String, Long) -> Unit,
) {
    val version = versions[spec.entityId]?.get() ?: 0L
    try {
        val state = fetchHaEntityStateJson(transport, connection, spec.entityId)
        onHttpResult(true, false)
        onObserved(state, version)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        if ((error as? HaException)?.authenticationRejected == true) onHttpResult(false, true)
        onError(haErrorMessage(error), version)
    }
}
