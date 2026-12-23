package de.faserf.cinema.engine.mpv

/** Shared mpv option defaults and HTTP header formatting helpers. */
object MpvOptions {
    val COMMON_OPTIONS: Map<String, String> = linkedMapOf(
        "tls-verify" to "yes",
        "keep-open" to "yes",
        "idle" to "yes",
        "force-window" to "no",
        "audio-pitch-correction" to "yes",
        "sub-auto" to "no",
        "sub-visibility" to "yes",
        "demuxer-seekable-cache" to "yes",
    )

    fun formatHeaders(headers: Map<String, String>): String =
        headers.entries
            .filter { (key, _) -> key.isNotBlank() }
            .joinToString(",") { (key, value) -> "${key.trim()}: ${value.trim()}" }

    fun applyAndroidStartupDefaults(
        options: MutableMap<String, String>,
        tv: Boolean,
        tlsCaFile: String?,
        shaderCacheDir: String?,
    ) {
        options.putAll(COMMON_OPTIONS)
        options["vo"] = "mediacodec,gpu"
        options["hwdec"] = "mediacodec,mediacodec-copy,no"
        options["ao"] = "audiotrack"
        options["vd-lavc-film-grain"] = "cpu"
        options["sub-use-margins"] = if (tv) "yes" else "no"
        options["osd-level"] = "0"
        if (!tlsCaFile.isNullOrBlank()) {
            options["tls-ca-file"] = tlsCaFile
        }
        if (!shaderCacheDir.isNullOrBlank()) {
            options["gpu-shader-cache-dir"] = shaderCacheDir
        }
    }

    fun cacheOptions(budget: DemuxerBudget): Map<String, String> = mapOf(
        "demuxer-max-bytes" to budget.maxBytes.toString(),
        "demuxer-max-back-bytes" to budget.maxBackBytes.toString(),
    )
}
