// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** CLI entrypoint invoked by Gradle `exportControlManifest` task. */
fun main(args: Array<String>) {
    val outPath = Path.of(args.getOrElse(0) { "build/control-manifest.json" })
    val version = args.getOrElse(1) { "0.5.0" }
    outPath.parent?.let { Files.createDirectories(it) }
    val json = DesktopControlRegistry.build(version).manifestJson().toString(2)
    Files.writeString(outPath, json, StandardCharsets.UTF_8)
    println("Wrote control manifest to ${outPath.toAbsolutePath()}")
}
