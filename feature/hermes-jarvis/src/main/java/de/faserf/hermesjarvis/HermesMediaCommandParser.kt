// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis

/**
 * Parses media, cast-handoff, player skip, queue, and Routine Studio AI generator intents
 * extracted from [HermesCommandRouter] to keep both modules concise and maintainable.
 */
internal object HermesMediaCommandParser {
    private val routineRegex = Regex(
        "^(?:create routine|new routine|erstelle routine|neue routine|routine erstellen)\\s+(.+)$",
        RegexOption.IGNORE_CASE,
    )
    private val playNextRegex = Regex("^(?:play)\\s+(.+?)\\s+(?:next)$", RegexOption.IGNORE_CASE)
    private val queueRegex = Regex("^(?:queue|enqueue|in die warteschlange)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val nextAltRegex = Regex("^(?:als nächstes|als naechstes)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val castRegex = Regex("^(?:play|spiele|spiel)\\s+(.+?)\\s+(?:on|auf)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val videoSearchRegex = Regex("^(?:youtube|video|suche auf youtube|search youtube)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val cinemaSearchRegex = Regex("^(?:cinema|jellyfin|emby|suche film|suche serie)\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun parseExtendedIntent(q: String, lower: String): HermesCommandResult? {
        routineRegex.find(q)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }?.let { desc ->
            return HermesCommandResult(
                badge = "ROUTINE STUDIO",
                title = "Neue Routine: \"$desc\"",
                body = "Öffne Routine Studio mit KI-Generator für diese Beschreibung.",
                accentHex = "#A78BFA",
                actions = listOf(HermesActionChip("Create Routine", "create_routine", desc)),
                autoExecuted = true,
            )
        }
        if (lower.contains("skip intro") || lower.contains("intro überspringen") || lower.contains("intro ueberspringen")) {
            return HermesCommandResult(
                badge = "PLAYER",
                title = "Intro übersprungen",
                body = "Springe direkt zum nächsten Kapitel / nach dem Intro.",
                accentHex = "#38BDF8",
                actions = listOf(HermesActionChip("Skip Intro", "media_skip_intro", "")),
                autoExecuted = true,
            )
        }
        if (lower.contains("skip sponsor") || lower.contains("sponsor überspringen") || lower.contains("sponsor ueberspringen") || lower.contains("werbung überspringen")) {
            return HermesCommandResult(
                badge = "SPONSORBLOCK",
                title = "Sponsor übersprungen",
                body = "Springe über das aktuelle Sponsor-Segment.",
                accentHex = "#34D399",
                actions = listOf(HermesActionChip("Skip Sponsor", "media_skip_sponsor", "")),
                autoExecuted = true,
            )
        }
        val queueTarget = (playNextRegex.find(q) ?: queueRegex.find(q) ?: nextAltRegex.find(q))
            ?.groupValues?.getOrNull(1)?.trim()
        if (!queueTarget.isNullOrBlank()) {
            return HermesCommandResult(
                badge = "QUEUE",
                title = "In Warteschlange: \"$queueTarget\"",
                body = "Füge Titel direkt als nächstes in die Queue ein.",
                accentHex = "#818CF8",
                actions = listOf(HermesActionChip("Queue $queueTarget", "media_queue_query", queueTarget)),
                autoExecuted = true,
            )
        }
        castRegex.find(q)?.let { m ->
            val mediaTitle = m.groupValues[1].trim()
            val targetDevice = m.groupValues[2].trim()
            if (mediaTitle.isNotBlank() && targetDevice.isNotBlank()) {
                return HermesCommandResult(
                    badge = "CAST HANDOFF",
                    title = "$mediaTitle → $targetDevice",
                    body = "Starte universelle Übergabe an $targetDevice.",
                    accentHex = "#2DD4BF",
                    actions = listOf(HermesActionChip("Cast to $targetDevice", "cast_handoff", "$mediaTitle|$targetDevice")),
                    autoExecuted = true,
                )
            }
        }
        videoSearchRegex.find(q)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }?.let { videoQuery ->
            return HermesCommandResult(
                badge = "VIDEO SEARCH",
                title = "Video: \"$videoQuery\"",
                body = "Suche im nativen Video Hub (YouTube).",
                accentHex = "#FB7185",
                actions = listOf(HermesActionChip("Search Video", "search_video", videoQuery)),
                autoExecuted = true,
            )
        }
        cinemaSearchRegex.find(q)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it.isNotBlank() && !it.startsWith("mode", ignoreCase = true) && !it.startsWith("modus", ignoreCase = true) }
            ?.let { cinemaQuery ->
            return HermesCommandResult(
                badge = "CINEMA SEARCH",
                title = "Cinema: \"$cinemaQuery\"",
                body = "Durchsuche alle verbundenen Cinema-Server & Seerr.",
                accentHex = "#818CF8",
                actions = listOf(HermesActionChip("Search Cinema", "search_cinema", cinemaQuery)),
                autoExecuted = true,
            )
        }
        return null
    }
}
