// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

/**
 * Compile-safe bridge target used by `.github/workflows/update-mediaservicecore.yml`
 * when stripping `libj2v8.so` / `V8ChallengeProvider` for 16 KB ELF page alignment.
 * JS challenges should be routed through [JsChallengeSolver] instead.
 */
object JsChallengeBridge {
    @JvmStatic
    fun unavailable(script: String, fnName: String, input: String): String {
        throw UnsupportedOperationException(
            "j2v8 is stripped for 16 KB ELF compliance; route JS challenge '$fnName' via JsChallengeSolver",
        )
    }
}
