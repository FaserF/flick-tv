// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoCaptionTrack
import de.faserf.videoengine.VideoStreamFormat
import org.json.JSONArray
import org.json.JSONObject

/** Format, cipher, byte-range, audio-track, caption, and primitive JSON helpers shared by [InnerTubeParsers]. */
internal object InnerTubeFormatParsers {
    fun parseFormatArray(
        arr: JSONArray?,
        isMuxed: Boolean,
        videoOut: MutableList<VideoStreamFormat>,
        audioOut: MutableList<VideoAudioTrack>,
        challengeResolver: ((rawUrl: String, signatureCipher: String?) -> String?)? = null,
    ) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val directUrl = f.optString("url").trim()
            val cipher = f.optString("signatureCipher").ifBlank { f.optString("cipher") }.trim()
            val resolvedUrl = when {
                directUrl.isNotEmpty() -> challengeResolver?.invoke(directUrl, null)?.ifBlank { directUrl } ?: directUrl
                cipher.isNotEmpty() -> challengeResolver?.invoke("", cipher).orEmpty()
                else -> ""
            }
            if (resolvedUrl.isEmpty() && cipher.isEmpty()) continue

            val mimeRaw = f.optString("mimeType")
            val mimeBase = mimeRaw.substringBefore(';').trim()
            val codecs = Regex("""codecs="([^"]+)"""").find(mimeRaw)?.groupValues?.getOrNull(1).orEmpty()
            val initRange = parseByteRange(f.optJSONObject("initRange"))
            val indexRange = parseByteRange(f.optJSONObject("indexRange"))
            val audioTrackObj = f.optJSONObject("audioTrack")
            val trackId = audioTrackObj?.optString("id").orEmpty()
            val displayName = audioTrackObj?.optString("displayName").orEmpty()
            val xtags = f.optString("xtags")
            val isDefault = audioTrackObj?.optBoolean("audioIsDefault", false) ?: false
            val isDrc = f.optBoolean("isDrc", false) ||
                mimeRaw.contains("drc", ignoreCase = true) ||
                xtags.contains("drc=1", ignoreCase = true) ||
                trackId.contains("drc", ignoreCase = true) ||
                displayName.contains("drc", ignoreCase = true) ||
                (f.optDouble("loudnessDb", 0.0) != 0.0 && displayName.contains("stable", ignoreCase = true))
            val isDescriptive = displayName.contains("descriptive", ignoreCase = true) ||
                xtags.contains("acont=descriptive", ignoreCase = true) ||
                trackId.endsWith(".10")
            val isOriginal = displayName.contains("original", ignoreCase = true) ||
                xtags.contains("acont=original", ignoreCase = true) ||
                trackId.endsWith(".4") ||
                (isDefault && audioTrackObj != null && !displayName.contains("dub", ignoreCase = true))
            val langCode = trackId.substringBefore('.').ifBlank {
                if (displayName.isNotBlank()) displayName.lowercase().take(5) else ""
            }

            if (mimeBase.startsWith("audio/")) {
                audioOut.add(
                    VideoAudioTrack(
                        id = trackId.ifBlank { "itag_${f.optInt("itag")}" },
                        displayName = displayName.ifBlank { "Audio ${f.optInt("itag")}" },
                        languageCode = langCode,
                        url = resolvedUrl,
                        bitrate = f.optLong("bitrate", 0L),
                        mimeType = mimeBase,
                        isOriginal = isOriginal,
                        isDefault = isDefault,
                        codecs = codecs,
                        sampleRate = f.optString("audioSampleRate").toIntOrNull()
                            ?: f.optInt("audioSampleRate", 48_000).takeIf { it > 0 } ?: 48_000,
                        channels = f.optInt("audioChannels", 2).coerceAtLeast(1),
                        isDrc = isDrc,
                        isDescriptive = isDescriptive,
                        initRangeStart = initRange.first,
                        initRangeEnd = initRange.second,
                        indexRangeStart = indexRange.first,
                        indexRangeEnd = indexRange.second,
                        signatureCipher = if (resolvedUrl.isEmpty()) cipher else "",
                    ),
                )
            } else {
                val colorObj = f.optJSONObject("colorInfo")
                val primaries = colorObj?.optString("primaries").orEmpty()
                val transfer = colorObj?.optString("transferCharacteristics").orEmpty()
                val matrix = colorObj?.optString("matrixCoefficients").orEmpty()
                val isHdr = transfer.contains("SMPTEST2084", ignoreCase = true) ||
                    transfer.contains("ARIB_STD_B67", ignoreCase = true)
                videoOut.add(
                    VideoStreamFormat(
                        itag = f.optInt("itag"),
                        url = resolvedUrl,
                        mimeType = mimeBase,
                        width = f.optInt("width", 0),
                        height = f.optInt("height", 0),
                        fps = f.optInt("fps", 0),
                        bitrate = f.optLong("bitrate", 0L),
                        qualityLabel = f.optString("qualityLabel"),
                        codecs = codecs,
                        isHdr = isHdr,
                        isMuxed = isMuxed,
                        audioLanguage = langCode,
                        isOriginalAudio = isOriginal,
                        initRangeStart = initRange.first,
                        initRangeEnd = initRange.second,
                        indexRangeStart = indexRange.first,
                        indexRangeEnd = indexRange.second,
                        colorPrimaries = primaries,
                        colorTransfer = transfer,
                        colorMatrix = matrix,
                        signatureCipher = if (resolvedUrl.isEmpty()) cipher else "",
                    ),
                )
            }
        }
    }

    fun parseByteRange(obj: JSONObject?): Pair<Long, Long> {
        if (obj == null) return -1L to -1L
        val start = obj.optString("start").toLongOrNull() ?: obj.optLong("start", -1L)
        val end = obj.optString("end").toLongOrNull() ?: obj.optLong("end", -1L)
        return if (start >= 0L && end >= start) start to end else -1L to -1L
    }

    fun deduplicateAudioTracks(tracks: List<VideoAudioTrack>): List<VideoAudioTrack> =
        tracks.groupBy { "${it.languageCode}:${it.isOriginal}:${it.isDrc}" }
            .values
            .map { group -> group.maxByOrNull { it.bitrate } ?: group.first() }
            .sortedWith(
                compareByDescending<VideoAudioTrack> { it.isOriginal }
                    .thenBy { it.isDrc }
                    .thenByDescending { it.bitrate },
            )

    fun parseCaptions(json: JSONObject): List<VideoCaptionTrack> {
        val arr = json.optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val baseUrl = t.optString("baseUrl")
                if (baseUrl.isBlank()) continue
                add(
                    VideoCaptionTrack(
                        languageCode = t.optString("languageCode"),
                        name = readText(t.optJSONObject("name")),
                        baseUrl = baseUrl,
                        isAutoGenerated = t.optString("kind") == "asr",
                        isTranslatable = t.optBoolean("isTranslatable", true),
                    ),
                )
            }
        }
    }

    fun readText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotEmpty()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString()
    }

    fun bestThumbnailUrl(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        var bestUrl = ""
        var bestWidth = -1
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val url = t.optString("url")
            val width = t.optInt("width", 0)
            if (url.isNotBlank() && width >= bestWidth) {
                bestWidth = width
                bestUrl = url
            }
        }
        return bestUrl
    }

    fun extractBadge(badges: JSONArray?): String {
        if (badges == null) return ""
        for (i in 0 until badges.length()) {
            val label = badges.optJSONObject(i)?.optJSONObject("metadataBadgeRenderer")?.optString("label").orEmpty()
            if (label.isNotBlank()) return label
        }
        return ""
    }
}
