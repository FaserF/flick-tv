// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.search.InlineControl
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Interactive Home Assistant **device** search provider.
 * Strictly filters by [HaLiveStateRepository.INTERACTIVE_DEVICE_DOMAINS] so automations,
 * scenes, and scripts NEVER appear in device search. Dispatches every interaction straight
 * to [HaLiveStateRepository] (with optimistic UI + rollback).
 */
class PhoneSmartHomeSearchProvider(
    private val haLiveRepo: HaLiveStateRepository,
    private val coroutineScope: CoroutineScope,
    private val entitiesSnapshot: () -> List<HaLiveEntity> = { haLiveRepo.state.value.entities },
    private val excludedPatternsProvider: () -> Set<String> = { emptySet() },
    private val showHiddenProvider: () -> Boolean = { false },
) : UniversalSearchProvider {
    override val id: String = "smart_home_devices"
    override val scope: SearchScope = SearchScope.SMART_HOME
    override val isAsync: Boolean = false

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val q = query.cleanQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty() && !query.isExplicitCommand) return emptyList()

        val devices = filterInteractiveDevices(
            entitiesSnapshot(),
            excludedPatterns = excludedPatternsProvider(),
            showHidden = showHiddenProvider(),
        )
        if (devices.isEmpty()) return emptyList()

        val matched = devices.mapNotNull { entity ->
            val score = scoreDevice(entity, q, query.isExplicitCommand) ?: return@mapNotNull null
            entity to score
        }.sortedWith(
            compareByDescending<Pair<HaLiveEntity, Int>> { it.second }
                .thenByDescending { it.first.state == "on" || it.first.state == "playing" || it.first.state == "open" }
                .thenBy { it.first.name.lowercase(Locale.ROOT) },
        ).take(if (query.isExplicitCommand) 20 else 8)

        return matched.map { (entity, score) -> toSearchItem(entity, score) }
    }

    private fun toSearchItem(entity: HaLiveEntity, score: Int): UniversalSearchItem {
        val isOn = entity.state == "on"
        val room = entity.areaName.takeIf { it.isNotBlank() }
        val subtitle = buildList {
            if (room != null) add(room)
            add(domainLabelDe(entity.domain))
            add(entity.detail.ifBlank { entity.state.uppercase(Locale.ROOT) })
        }.joinToString(" · ")

        val control: InlineControl = when (entity.domain) {
            "light" -> {
                val pct = if (entity.brightness >= 0) (entity.brightness * 100 / 255).coerceIn(1, 100) else -1
                InlineControl.LightSlider(
                    isOn = isOn,
                    brightnessPct = pct,
                    onToggle = { coroutineScope.launch { haLiveRepo.toggle(entity.entityId) } },
                    onBrightnessChange = { next -> coroutineScope.launch { haLiveRepo.setLightBrightness(entity.entityId, next) } },
                )
            }
            "climate" -> {
                val target = entity.targetTemp ?: entity.currentTemp.toDoubleOrNull() ?: 21.0
                InlineControl.ClimateStep(
                    currentTemp = entity.currentTemp,
                    targetTemp = target,
                    mode = entity.state,
                    onDelta = { delta -> coroutineScope.launch { haLiveRepo.setClimateTemperature(entity.entityId, target + delta) } },
                    onToggle = { coroutineScope.launch { haLiveRepo.toggle(entity.entityId) } },
                )
            }
            "cover" -> InlineControl.CoverControls(
                isOpen = entity.state == "open" || entity.state == "opening",
                onOpen = { coroutineScope.launch { haLiveRepo.setCoverAction(entity.entityId, open = true) } },
                onClose = { coroutineScope.launch { haLiveRepo.setCoverAction(entity.entityId, open = false) } },
            )
            "media_player" -> InlineControl.MediaTransport(
                isPlaying = entity.state == "playing",
                onPlayPause = { coroutineScope.launch { haLiveRepo.mediaPlayPause(entity.entityId) } },
            )
            "lock" -> InlineControl.Toggle(
                checked = entity.state == "locked",
                onToggle = { coroutineScope.launch { haLiveRepo.setLockState(entity.entityId, lock = entity.state != "locked") } },
            )
            else -> InlineControl.Toggle(
                checked = isOn || entity.state == "cleaning",
                onToggle = { coroutineScope.launch { haLiveRepo.toggle(entity.entityId) } },
            )
        }

        return UniversalSearchItem(
            id = "ha:${entity.entityId}",
            kind = SearchResultKind.HA_DEVICE,
            scope = SearchScope.SMART_HOME,
            title = entity.name,
            subtitle = subtitle,
            badge = if (isOn || entity.state == "playing") "AN" else null,
            iconKey = entity.domain,
            baseScore = score.toDouble(),
            inlineControl = control,
            payload = entity,
            onPrimaryAction = { coroutineScope.launch { haLiveRepo.toggle(entity.entityId) } },
        )
    }

    companion object {
        private val domainSynonyms = mapOf(
            "light" to listOf("light", "licht", "lampe", "led", "leds", "beleuchtung", "spot"),
            "switch" to listOf("switch", "steckdose", "schalter", "plug", "strom"),
            "fan" to listOf("fan", "ventilator", "lüfter", "lufter"),
            "cover" to listOf("cover", "rollo", "rollladen", "jalousie", "vorhang", "blinds"),
            "climate" to listOf("climate", "heizung", "thermostat", "klima", "temperatur"),
            "media_player" to listOf("tv", "fernseher", "speaker", "box", "media", "player", "soundbar"),
            "lock" to listOf("lock", "schloss", "tür", "tur", "door"),
            "vacuum" to listOf("vacuum", "staubsauger", "sauger", "roborock", "valetudo"),
        )

        fun filterInteractiveDevices(
            entities: List<HaLiveEntity>,
            excludedPatterns: Set<String> = emptySet(),
            showHidden: Boolean = false,
        ): List<HaLiveEntity> = entities.filter { entity ->
            entity.domain in HaLiveStateRepository.INTERACTIVE_DEVICE_DOMAINS &&
                !entity.restored &&
                entity.disabledBy.isBlank() &&
                (showHidden || (!entity.hiddenBy.equals("user", ignoreCase = true) && !app.flick.tv.home.HaEntityFilter.matchesAnyPattern(entity.entityId, excludedPatterns)))
        }

        internal fun scoreDevice(entity: HaLiveEntity, ql: String, explicit: Boolean): Int? {
            if (ql.isEmpty()) return if (explicit) (if (entity.state == "on") 95 else 72) else null
            val nl = entity.name.lowercase(Locale.ROOT)
            val idl = entity.entityId.lowercase(Locale.ROOT)
            val area = entity.areaName.lowercase(Locale.ROOT)
            val synonyms = domainSynonyms[entity.domain].orEmpty()
            return when {
                nl == ql -> 124
                nl.startsWith(ql) -> 112
                nl.split(' ', '-', '_').any { it.startsWith(ql) } -> 102
                nl.contains(ql) -> 92
                area.isNotBlank() && area.contains(ql) -> 84
                idl.contains(ql) -> 78
                synonyms.any { it == ql || (ql.length >= 3 && it.startsWith(ql)) } -> 72
                else -> null
            }
        }

        private fun domainLabelDe(domain: String): String = when (domain) {
            "light" -> "Licht"
            "switch" -> "Schalter"
            "fan" -> "Ventilator"
            "cover" -> "Rollo"
            "climate" -> "Klima"
            "media_player" -> "Media"
            "lock" -> "Schloss"
            "vacuum" -> "Staubsauger"
            else -> domain
        }
    }
}
