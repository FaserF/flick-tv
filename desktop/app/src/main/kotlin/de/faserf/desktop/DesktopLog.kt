package de.faserf.desktop

/** Lightweight desktop logger (avoids heavyweight logging framework dependencies). */
object DesktopLog {
    @Volatile var sink: (level: String, tag: String, message: String, error: Throwable?) -> Unit =
        { level, tag, message, error ->
            val line = "[$level] $tag: $message"
            if (level == "E" || level == "W") System.err.println(line) else println(line)
            if (error != null) System.err.println("  cause: ${error::class.java.simpleName}: ${error.message}")
        }

    fun d(tag: String, message: () -> String) = sink("D", tag, message(), null)

    fun i(tag: String, message: () -> String) = sink("I", tag, message(), null)

    fun w(tag: String, error: Throwable? = null, message: () -> String) = sink("W", tag, message(), error)

    fun e(tag: String, error: Throwable? = null, message: () -> String) = sink("E", tag, message(), error)
}
