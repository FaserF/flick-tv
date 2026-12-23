package de.faserf.cinema.engine.mpv

import android.util.Log

/** Redacting logger bridge used by the mpv engine and user-config parser. */
open class EngineLog(
    private val sink: (Level, String, String, Throwable?) -> Unit = ::defaultAndroidSink,
) {
    enum class Level { DEBUG, INFO, WARN, ERROR }

    fun d(tag: String, message: String) = sink(Level.DEBUG, tag, redact(message), null)
    fun i(tag: String, message: String) = sink(Level.INFO, tag, redact(message), null)
    fun w(tag: String, message: String, error: Throwable? = null) =
        sink(Level.WARN, tag, redact(message), error)
    fun e(tag: String, message: String, error: Throwable? = null) =
        sink(Level.ERROR, tag, redact(message), error)

    companion object {
        private val SECRET_QUERY = Regex(
            """(api_key|apikey|token|access_token|authorization|password|sig)=([^&\s"']+)""",
            RegexOption.IGNORE_CASE,
        )
        private val BEARER_HEADER = Regex(
            """(Bearer\s+)[A-Za-z0-9._~+/=-]+""",
            RegexOption.IGNORE_CASE,
        )

        fun redact(text: String): String =
            text.replace(SECRET_QUERY, "$1=***")
                .replace(BEARER_HEADER, "$1***")

        private fun defaultAndroidSink(level: Level, tag: String, message: String, error: Throwable?) {
            when (level) {
                Level.DEBUG -> Log.d(tag, message, error)
                Level.INFO -> Log.i(tag, message, error)
                Level.WARN -> Log.w(tag, message, error)
                Level.ERROR -> Log.e(tag, message, error)
            }
        }
    }
}
