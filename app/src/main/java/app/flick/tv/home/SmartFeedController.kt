package app.flick.tv.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.SmartFeedCard
import de.faserf.common.SmartFeedEngine
import de.faserf.common.TuningConfig
import kotlinx.coroutines.delay

/**
 * Remembers the live Smart Feed list and refreshes HA/Hermes/OmniRoute cards every 5 minutes.
 * Extracted from MainActivity to keep the activity concise.
 */
@Composable
internal fun rememberSmartFeedCards(
    ecoCfg: FaserfRuntimeConfig,
    tuning: TuningConfig,
    isPhoneMode: Boolean,
    installedPackages: Set<String>,
): List<SmartFeedCard> {
    var haCards by remember { mutableStateOf<List<SmartFeedCard>>(emptyList()) }
    var hermesHubCard by remember { mutableStateOf<SmartFeedCard?>(null) }
    var omniTip by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(
        ecoCfg.haUrl,
        ecoCfg.haToken,
        ecoCfg.hermesHubEnabled,
        ecoCfg.hermesHubUrl,
        ecoCfg.omniRouteUrl,
        isPhoneMode,
    ) {
        while (true) {
            haCards = SmartFeedEngine.fetchHaBriefingCards(ecoCfg)
            hermesHubCard = SmartFeedEngine.fetchHermesHubTip(ecoCfg, isPhoneMode)
            omniTip = SmartFeedEngine.fetchOmniRouteTip(ecoCfg, isPhoneMode)
            delay(5 * 60 * 1000L)
        }
    }

    return remember(ecoCfg, tuning.ambilightEnabled, tuning.ambilightSegmentEntities, tuning.ambilightWholeEntities, isPhoneMode, installedPackages, haCards, hermesHubCard, omniTip) {
        val base = SmartFeedEngine.buildLocalFeed(
            cfg = ecoCfg,
            isPhone = isPhoneMode,
            installedPackages = installedPackages,
            ambilightConfigured = tuning.segmentEntityList().isNotEmpty() || tuning.wholeEntityList().isNotEmpty(),
            ambilightEnabled = tuning.ambilightEnabled,
        )
        val extras = buildList {
            addAll(haCards)
            hermesHubCard?.let(::add)
            if (!omniTip.isNullOrBlank()) {
                add(
                    SmartFeedCard(
                        id = "omni_tip",
                        badge = "OMNIROUTE AI",
                        title = omniTip!!,
                        subtitle = "Dynamic suggestion for right now",
                        actionType = "tab_hermes",
                        accentHex = "#A78BFA",
                        iconKey = "hermes",
                    ),
                )
            }
        }
        extras + base
    }
}
