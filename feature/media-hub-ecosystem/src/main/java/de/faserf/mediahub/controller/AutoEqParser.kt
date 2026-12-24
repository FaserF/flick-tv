package de.faserf.mediahub.controller

/**
 * Parser for AutoEQ `ParametricEQ.txt` profiles:
 * `Filter N: ON PK Fc <freq> Hz Gain <gain> dB Q <q>`
 */
object AutoEqParser {
    private val FILTER_REGEX = Regex(
        """Filter\s+\d+:\s+ON\s+\w+\s+Fc\s+([\d.]+)\s*Hz\s+Gain\s+([-\d.]+)\s*dB\s+Q\s+([\d.]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(text: String): List<EqBandGain> =
        text.lineSequence()
            .mapNotNull { line ->
                val match = FILTER_REGEX.find(line) ?: return@mapNotNull null
                val freq = match.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
                val gain = (match.groupValues[2].toFloatOrNull() ?: 0f).coerceIn(-12f, 12f)
                val q = (match.groupValues[3].toFloatOrNull() ?: 1.4f).coerceIn(0.2f, 10f)
                EqBandGain(frequencyHz = freq, gainDb = gain, q = q)
            }
            .toList()

    fun fitToTenBands(parsed: List<EqBandGain>): List<EqBandGain> =
        AudioLabDefaults.EQ_FREQUENCIES_HZ.mapIndexed { idx, freq ->
            parsed.getOrNull(idx)?.let { EqBandGain(freq, it.gainDb, it.q) } ?: EqBandGain(freq, 0f, 1.4f)
        }
}
