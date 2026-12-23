package de.faserf.cinema.engine.mpv

import org.json.JSONArray
import org.json.JSONObject

/** Stateless parsers for mpv JSON and string properties. */
object MpvStateParser {
    fun audioDevices(deviceListJson: String?): List<AudioDeviceInfoEntry> {
        if (deviceListJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(deviceListJson)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val name = obj.optString("name").takeIf(String::isNotBlank) ?: continue
                    add(AudioDeviceInfoEntry(name, obj.optString("description", name)))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun trackList(trackListJson: String?): List<TrackInfo> {
        if (trackListJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(trackListJson)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optLong("id", -1L)
                    if (id < 0L) continue
                    add(
                        TrackInfo(
                            id = id,
                            type = obj.optString("type"),
                            title = obj.optString("title").takeIf(String::isNotBlank),
                            language = obj.optString("lang").takeIf(String::isNotBlank),
                            codec = obj.optString("codec").takeIf(String::isNotBlank),
                            selected = obj.optBoolean("selected", false),
                            isDefault = obj.optBoolean("default", false),
                            isForced = obj.optBoolean("forced", false),
                            isExternal = obj.optBoolean("external", false),
                            dolbyVisionProfile = if (obj.has("dolby-vision-profile")) {
                                obj.optInt("dolby-vision-profile")
                            } else {
                                null
                            },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun dynamicRange(gamma: String?, doviProfile: Int?): DynamicRange = when {
        doviProfile != null && doviProfile > 0 -> DynamicRange.DOLBY_VISION
        gamma.equals("pq", ignoreCase = true) -> DynamicRange.HDR10
        gamma.equals("hlg", ignoreCase = true) -> DynamicRange.HLG
        else -> DynamicRange.SDR
    }

    fun cacheBounds(demuxerCacheStateJson: String?): Pair<Double?, Double?> {
        if (demuxerCacheStateJson.isNullOrBlank()) return null to null
        return runCatching {
            val obj = JSONObject(demuxerCacheStateJson)
            val ranges = obj.optJSONArray("seekable-ranges") ?: return null to null
            if (ranges.length() == 0) return null to null
            val first = ranges.optJSONObject(0) ?: return null to null
            val last = ranges.optJSONObject(ranges.length() - 1) ?: first
            val start = first.optDouble("start").takeIf(Double::isFinite)
            val end = last.optDouble("end").takeIf(Double::isFinite)
            start to end
        }.getOrDefault(null to null)
    }

    fun videoCacheSeconds(demuxerCacheStateJson: String?): Double? {
        if (demuxerCacheStateJson.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(demuxerCacheStateJson)
            val raw = obj.optDouble("fw-bytes", Double.NaN)
            if (obj.has("cache-duration")) {
                obj.optDouble("cache-duration").takeIf(Double::isFinite)
            } else if (raw.isFinite() && raw > 0.0) {
                obj.optDouble("cache-end", Double.NaN).takeIf(Double::isFinite)
            } else {
                null
            }
        }.getOrNull()
    }
}
