package de.faserf.desktop

import java.nio.file.Path

/**
 * Command-line arguments for SmartHomeLauncher Desktop.
 *
 * A `faserf-app://` deep link MUST be the final argument: nothing may follow it, preventing a link
 * containing quotes from injecting extra `--mpv-opt` or `--mpv-log` arguments under Windows argument splitting.
 */
data class Cli(
    val mpvLog: Path? = null,
    val mpvOptions: Map<String, String> = emptyMap(),
    val link: String? = null,
    val minimized: Boolean = false,
) {
    class Error(message: String) : Exception(message)

    companion object {
        const val SCHEME = "faserf-app"

        val USAGE: String = """
            usage: SmartHomeLauncher [--minimized] [--mpv-log <file>] [--mpv-opt <name>=<value>]... [<$SCHEME:// link>]
              <$SCHEME:// link>
                            hand this deep link to the app once it runs; must be the last argument
              --minimized   start hidden in the system tray (used by Windows autostart)
              --mpv-log     write mpv's debug log (links redacted) to this file
              --mpv-opt     extra mpv option, repeatable (e.g. mute=yes)
        """.trimIndent()

        fun parse(
            args: Array<String>,
            extraOption: (name: String, value: () -> String) -> Boolean = { _, _ -> false },
        ): Cli {
            var mpvLog: Path? = null
            val mpvOptions = linkedMapOf<String, String>()
            var link: String? = null
            var minimized = false
            var i = 0
            fun value(name: String): String = args.getOrNull(++i) ?: throw Error("$name needs a value")
            while (i < args.size) {
                if (link != null) throw Error("nothing may follow the $SCHEME:// link, got '${args[i]}'")
                when (val arg = args[i]) {
                    "--minimized" -> minimized = true
                    "--mpv-log" -> mpvLog = Path.of(value(arg))
                    "--mpv-opt" -> {
                        val kv = value(arg)
                        val eq = kv.indexOf('=')
                        if (eq <= 0) throw Error("$arg needs <name>=<value>, got '$kv'")
                        mpvOptions[kv.substring(0, eq)] = kv.substring(eq + 1)
                    }
                    else -> when {
                        extraOption(arg) { value(arg) } -> Unit
                        arg.startsWith("$SCHEME:", ignoreCase = true) -> link = arg
                        else -> throw Error("unknown argument '$arg'")
                    }
                }
                i++
            }
            return Cli(mpvLog, mpvOptions, link, minimized)
        }
    }
}
