// SPDX-License-Identifier: GPL-3.0-only
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import groovy.json.JsonSlurper
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

val isIsolatedDesktopBuild = rootProject.name == "SmartHomeLauncherDesktop"
val repoRoot: File = if (isIsolatedDesktopBuild) rootProject.projectDir.parentFile else rootProject.projectDir

val appVersion = providers.gradleProperty("smarthomelauncher.version")
    .orElse(providers.environmentVariable("APP_VERSION"))
    .getOrElse("0.5.0")
val appBuild = providers.gradleProperty("smarthomelauncher.build")
    .orElse(providers.environmentVariable("APP_BUILD"))
    .getOrElse("1")
val appFlavor = providers.gradleProperty("smarthomelauncher.flavor")
    .orElse(providers.environmentVariable("SMARTHOMELAUNCHER_FLAVOR"))
    .getOrElse("SIDELOADED")
    .uppercase()

val isWindows = System.getProperty("os.name").startsWith("Windows")
val isArm64 = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
val mpvVariant = if (isArm64) "aarch64" else "x86_64"
val mpvDir = layout.buildDirectory.dir("mpv/$mpvVariant")
val nativeAccess = "--enable-native-access=ALL-UNNAMED"

version = appVersion
group = "de.faserf.desktop"

base {
    archivesName.set("app-desktop")
}

if (isIsolatedDesktopBuild) {
    kotlin {
        jvmToolchain(25)
        compilerOptions {
            freeCompilerArgs.add("-opt-in=kotlin.ExperimentalStdlibApi")
        }
    }
} else {
    java {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_25)
            freeCompilerArgs.add("-opt-in=kotlin.ExperimentalStdlibApi")
        }
    }
}

dependencies {
    // Pure Kotlin/JVM shared protocol, Ambilight & Cast modules.
    implementation(project(":core:ambilight-core"))
    implementation("de.faserf:cinema-protocol-core:11.2.0")
    implementation("de.faserf:app-control-core:11.2.0")
    implementation("de.faserf:cast-core:11.2.0")
    implementation("de.faserf:plugin-core:11.2.0")
    implementation("de.faserf:mini-os-kernel:11.2.0")
    implementation("de.faserf:agy-core:11.2.0")
    implementation("de.faserf:streaming-hub-core:11.2.0")
    implementation("de.faserf:messaging-hub-core:11.2.0")
    implementation("de.faserf:app-store-core:11.2.0")
    implementation("de.faserf:google-home-core:11.2.0")
    implementation("de.faserf:recommendation-core:11.2.0")
    implementation("de.faserf:wallpaper-style-core:11.2.0")
    implementation("de.faserf:design-tokens:11.2.0")
    implementation("de.faserf:nexscore-core:11.2.0")
    implementation("de.faserf:desktop-shell-core:11.3.0")
    implementation("de.faserf:desktop-windows-core:11.3.0")
    implementation("de.faserf:desktop-remote-agent:11.1.0")
    implementation("de.faserf:remote-control-core:11.1.0")
    implementation("de.faserf:remote-settings-core:11.3.0")
    implementation("de.faserf:device-mesh-core:11.3.0")
    implementation("de.faserf:config-backup-core:11.3.0")
    implementation("de.faserf:notify-core:11.2.0")

    if (isIsolatedDesktopBuild) {
        implementation("dev.edde746:compose-dcomp-host:0.5.0")
    }

    // Compose Desktop Super-App UI.
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)

    // JNA bindings for Win32 APIs (DisplayConfig, Registry, WindowPlacement, XInput, DPAPI, libmpv-2.dll).
    implementation("net.java.dev.jna:jna:5.15.0")
    implementation("net.java.dev.jna:jna-platform:5.15.0")

    // mDNS discovery & advertisement for _faserf-cast._tcp.local.
    implementation("org.jmdns:jmdns:3.5.12")
    implementation("xyz.gianlu.librespot:librespot-player:1.6.5") {
        isTransitive = false
    }

    // Async HTTP client & JSON for updater, Media Hub multi-provider music, and TV companion remote.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("org.json:json:20240303")

    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation(compose.desktop.uiTestJUnit4)
}

// --- compose-dcomp ArtifactTransform: strip shimmed AWT classes from Compose/Skiko jars ---

abstract class DropShimmedClasses : TransformAction<DropShimmedClasses.Parameters> {
    interface Parameters : TransformParameters {
        @get:InputFiles
        @get:PathSensitive(PathSensitivity.NAME_ONLY)
        val shims: ConfigurableFileCollection
    }

    @get:InputArtifact
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val jar: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val input = jar.get().asFile
        val shimJars = parameters.shims.files
        if (shimJars.any { it.name == input.name }) {
            outputs.file(input)
            return
        }
        val shimmed = shimJars.flatMapTo(HashSet()) { shims ->
            ZipFile(shims).use { zip ->
                zip.entries().asSequence().map { it.name }.filter { it.endsWith(".class") }.toList()
            }
        }
        val drops = ZipFile(input).use { zip -> zip.entries().asSequence().any { it.name in shimmed } }
        if (!drops) {
            outputs.file(input)
            return
        }
        ZipFile(input).use { zip ->
            ZipOutputStream(outputs.file(input.name).outputStream()).use { out ->
                for (entry in zip.entries()) {
                    if (entry.name in shimmed) continue
                    out.putNextEntry(ZipEntry(entry.name).apply { time = entry.time })
                    zip.getInputStream(entry).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
    }
}

val dcompShims = configurations.create("dcompShims") {
    isCanBeConsumed = false
    isTransitive = false
}
val dcompHost = configurations.create("dcompHost") {
    isCanBeConsumed = false
    isTransitive = false
}

if (isIsolatedDesktopBuild) {
    dependencies {
        dcompShims("dev.edde746:compose-dcomp-shims:0.5.0")
        dcompHost("dev.edde746:compose-dcomp-host:0.5.0")
    }
    val shimmedClasses = Attribute.of("de.faserf.desktop.shimmed-classes", String::class.java)
    dependencies {
        attributesSchema { attribute(shimmedClasses) }
        artifactTypes.getByName("jar").attributes.attribute(shimmedClasses, "kept")
        registerTransform(DropShimmedClasses::class) {
            from.attribute(shimmedClasses, "kept")
            to.attribute(shimmedClasses, "dropped")
            parameters.shims.from(dcompShims)
        }
    }
    configurations.matching { it.name == "runtimeClasspath" }
        .configureEach { attributes.attribute(shimmedClasses, "dropped") }
}

// --- Verified libmpv-windows artifact fetcher (SHA-256 pinned in mpv-windows.lock.json) ---

val fetchMpvWindows = tasks.register("fetchMpvWindows") {
    group = "mpv"
    description = "Downloads and SHA-256-verifies libmpv-windows ($mpvVariant) from mpv-windows.lock.json."
    val lockFile = layout.projectDirectory.file("mpv-windows.lock.json")
    val cacheDir = layout.buildDirectory.dir("mpv-downloads")
    val outDir = mpvDir
    inputs.file(lockFile)
    inputs.property("variant", mpvVariant)
    outputs.dir(outDir)

    doLast {
        @Suppress("UNCHECKED_CAST")
        val lock = JsonSlurper().parse(lockFile.asFile) as Map<String, Any>
        @Suppress("UNCHECKED_CAST")
        val assets = lock["assets"] as Map<String, Map<String, String>>
        val spec = assets[mpvVariant]
            ?: throw GradleException("No libmpv-windows entry for variant '$mpvVariant' in mpv-windows.lock.json")
        val assetName = spec.getValue("asset")
        val assetBase = spec["assetBase"] ?: (lock["assetBase"] as String)
        val expectedSha256 = spec.getValue("checksum").lowercase()

        val dlDir = cacheDir.get().asFile.apply { mkdirs() }
        val archive = File(dlDir, assetName)
        if (!archive.isFile || sha256Hex(archive) != expectedSha256) {
            val url = URI("$assetBase/$assetName").toURL()
            logger.lifecycle("Downloading $url ...")
            url.openStream().use { input -> archive.outputStream().use { output -> input.copyTo(output) } }
            val actual = sha256Hex(archive)
            if (actual != expectedSha256) {
                archive.delete()
                throw GradleException("SHA-256 mismatch for $assetName: expected $expectedSha256, got $actual")
            }
        }

        val target = outDir.get().asFile
        target.deleteRecursively()
        target.mkdirs()
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val dest = File(target, entry.name).canonicalFile
                if (!dest.path.startsWith(target.canonicalPath + File.separator) && dest != target.canonicalFile) {
                    throw GradleException("Refusing zip path traversal entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    dest.mkdirs()
                } else {
                    dest.parentFile.mkdirs()
                    zip.getInputStream(entry).use { input -> dest.outputStream().use { output -> input.copyTo(output) } }
                }
            }
        }
        logger.lifecycle("Verified and extracted $assetName into ${target.absolutePath}")
    }
}

interface Archives {
    @get:Inject val operations: ArchiveOperations
}

val packagedResources = tasks.register<Sync>("packagedResources") {
    group = "distribution"
    description = "Stages libmpv DLLs, dcomp natives, icons, GLSL shaders, and license texts for jpackage."
    into(layout.buildDirectory.dir("app-resources/common"))
    includeEmptyDirs = false

    from(mpvDir) {
        include("**/libmpv-2.dll", "**/vulkan-1.dll", "**/libmpv.so.2", "licenses/**")
        into("mpv")
    }
    if (isIsolatedDesktopBuild) {
        val dcompArch = (if (isWindows) "windows-" else "linux-") + if (isArm64) "arm64" else "x64"
        val archives = objects.newInstance<Archives>().operations
        from(dcompHost.elements.map { jars -> jars.map { archives.zipTree(it.asFile) } }) {
            include("natives/$dcompArch/*")
            eachFile { path = "dcomp/$name" }
        }
    }
    from(layout.projectDirectory.dir("icons")) {
        include("SmartHomeLauncher.ico", "SmartHomeLauncher.png", "tray.ico")
        into("icons")
    }
    for (group in listOf("common", "compose", "desktop", "windows", "subtitle-font")) {
        from(layout.projectDirectory.dir("licenses/$group")) {
            into("licenses")
        }
    }
    from(File(repoRoot, "core/cinema-engine/src/main/assets/shaders")) {
        into("shaders")
    }
    from(File(repoRoot, "plugins")) {
        into("plugins")
    }
    val bundledOmnideskDir = layout.projectDirectory.dir("omnidesk").asFile
    if (bundledOmnideskDir.isDirectory) {
        from(bundledOmnideskDir) {
            into("omnidesk")
        }
    }
    if (isWindows) {
        dependsOn(fetchMpvWindows)
    }
}

tasks.processResources {
    from(layout.projectDirectory.dir("icons")) {
        include("SmartHomeLauncher.ico", "SmartHomeLauncher.png", "tray.ico")
        into("icons")
    }
}

compose.desktop {
    application {
        mainClass = "de.faserf.desktop.MainKt"
        if (isIsolatedDesktopBuild) {
            val runtimeJdk = javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(25))
            }
            javaHome = runtimeJdk.get().metadata.installationPath.asFile.absolutePath
            jvmArgs += listOf(
                nativeAccess,
                "-XX:-UseBASE64Intrinsics",
                "-XX:+UseCompactObjectHeaders",
            )
        }
        jvmArgs += listOf("-Xms16m", "-XX:+UseG1GC", "-Djava.net.useSystemProxies=true")
        nativeDistributions {
            packageName = "SmartHomeLauncher"
            packageVersion = appVersion
            vendor = "FaserF"
            description = "Smart Home Launcher Desktop"
            modules("java.desktop", "java.management", "java.instrument", "jdk.unsupported", "jdk.httpserver")
            if (isWindows) modules("jdk.crypto.mscapi")
            appResourcesRootDir.set(layout.buildDirectory.dir("app-resources"))
            windows {
                iconFile.set(project.file("icons/SmartHomeLauncher.ico"))
            }
            linux {
                iconFile.set(project.file("icons/SmartHomeLauncher.png"))
            }
        }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(packagedResources) }
tasks.withType<AbstractJPackageTask>().configureEach {
    inputs.files(appResourcesDir).withPropertyName("appResources").withPathSensitivity(PathSensitivity.RELATIVE)
}

tasks.named<Jar>("jar") {
    manifest {
        attributes(
            "Implementation-Title" to "SmartHomeLauncher Desktop",
            "Implementation-Version" to appVersion,
            "SmartHomeLauncher-Build" to appBuild,
            "SmartHomeLauncher-Flavor" to appFlavor,
            "Main-Class" to "de.faserf.desktop.MainKt",
        )
    }
}

tasks.withType<JavaExec>().matching { it.name == "run" }.configureEach {
    if (isIsolatedDesktopBuild) {
        jvmArgs(nativeAccess)
    }
    if (isWindows && mpvDir.get().asFile.isDirectory) {
        systemProperty("smarthomelauncher.mpv.dir", mpvDir.get().asFile.absolutePath)
    }
}

tasks.test {
    useJUnit()
    if (isIsolatedDesktopBuild) {
        jvmArgs(nativeAccess)
    }
    if (providers.gradleProperty("updateGoldens").isPresent) {
        systemProperty("smarthomelauncher.updateGoldens", "true")
    }
}

tasks.register<JavaExec>("exportControlManifest") {
    group = "verification"
    description = "Exports the canonical desktop control-manifest.json for faserf-ctl coverage."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("de.faserf.desktop.control.DesktopControlManifestMainKt")
    if (isIsolatedDesktopBuild) {
        jvmArgs(nativeAccess)
    }
    val outFile = layout.buildDirectory.file("control-manifest.json")
    outputs.file(outFile)
    args(outFile.get().asFile.absolutePath, appVersion)
}

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
