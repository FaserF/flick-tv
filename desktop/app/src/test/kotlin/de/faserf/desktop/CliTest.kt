package de.faserf.desktop

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CliTest {
    private fun parse(vararg args: String) = Cli.parse(arrayOf(*args))

    @Test
    fun mpvOptionsAndLogAreParsed() {
        assertEquals(
            Cli(mpvLog = Path.of("C:\\logs\\mpv.log"), mpvOptions = mapOf("mute" to "yes", "loop-file" to "inf")),
            parse("--mpv-log", "C:\\logs\\mpv.log", "--mpv-opt", "mute=yes", "--mpv-opt", "loop-file=inf"),
        )
        assertFailsWith<Cli.Error> { parse("--mpv-opt", "mute") }
        assertFailsWith<Cli.Error> { parse("--mpv-log") }
    }

    @Test
    fun unknownOptionsAreRejected() {
        assertFailsWith<Cli.Error> { parse("--dev") }
        assertFailsWith<Cli.Error> { parse("--report", "C:\\x.jsonl") }
    }

    @Test
    fun minimizedFlagIsParsed() {
        assertEquals(Cli(minimized = true), parse("--minimized"))
        val link = "faserf-app://phone-link"
        assertEquals(Cli(link = link, minimized = true), parse("--minimized", link))
    }

    @Test
    fun faserfAppDeepLinkMustBeLastArgument() {
        val link = "faserf-app://cinema/open?tmdb=4242"
        assertEquals(Cli(link = link), parse(link))
        assertEquals(Cli(link = "FASERF-APP://music/play?id=99"), parse("FASERF-APP://music/play?id=99"))
        assertEquals(link, parse("--mpv-opt", "mute=yes", link).link)
        assertFailsWith<Cli.Error> { parse(link, "faserf-app://music/open") }
        assertFailsWith<Cli.Error> { parse(link, "--mpv-opt", "script=x.lua") }
        assertFailsWith<Cli.Error> { parse("https://example.org/item/4242") }
    }
}
