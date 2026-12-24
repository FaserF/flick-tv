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
    val controlApiEnabled: Boolean = false,
    val controlApiPort: Int = 0,
    val dataDir: Path? = null,
    val ctlCommand: String? = null,
    val ctlArgsJson: String? = null,
) {
    class Error(message: String) : Exception(message)

    companion object {
        const val SCHEME = "faserf-app"

        val USAGE: String = """
            usage: SmartHomeLauncher [--minimized] [--data-dir <dir>] [--control-api [port]] [--mpv-log <file>] [--mpv-opt <name>=<value>]... [<$SCHEME:// link>]
                   SmartHomeLauncher [--data-dir <dir>] ctl <cmd> [json]
              <$SCHEME:// link>
                            hand this deep link to the app once it runs; must be the last argument
              --minimized   start hidden in the system tray (used by Windows autostart)
              --data-dir    override profile data directory (isolated profile for tests)
              --control-api enable localhost-only Control API on optional TCP port (0 = auto)
              ctl <cmd>     send a control command to the running instance and print JSON response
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
            var controlApiEnabled = false
            var controlApiPort = 0
            var dataDir: Path? = null
            var ctlCommand: String? = null
            var ctlArgsJson: String? = null
            var i = 0
            fun value(name: String): String = args.getOrNull(++i) ?: throw Error("$name needs a value")
            while (i < args.size) {
                if (link != null) throw Error("nothing may follow the $SCHEME:// link, got '${args[i]}'")
                when (val arg = args[i]) {
                    "--minimized" -> minimized = true
                    "--data-dir" -> dataDir = Path.of(value(arg))
                    "--control-api" -> {
                        controlApiEnabled = true
                        val next = args.getOrNull(i + 1)
                        val parsedPort = next?.toIntOrNull()
                        if (parsedPort != null && parsedPort in 0..65535) {
                            controlApiPort = parsedPort
                            i++
                        }
                    }
                    "ctl" -> {
                        if (ctlCommand != null) throw Error("duplicate 'ctl' subcommand")
                        ctlCommand = value("ctl")
                        val maybeJson = args.getOrNull(i + 1)
                        if (maybeJson != null && !maybeJson.startsWith("--") && !maybeJson.startsWith("$SCHEME:", ignoreCase = true)) {
                            ctlArgsJson = maybeJson
                            i++
                        }
                    }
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
            return Cli(
                mpvLog = mpvLog,
                mpvOptions = mpvOptions,
                link = link,
                minimized = minimized,
                controlApiEnabled = controlApiEnabled,
                controlApiPort = controlApiPort,
                dataDir = dataDir,
                ctlCommand = ctlCommand,
                ctlArgsJson = ctlArgsJson,
            )
        }
    }
}
