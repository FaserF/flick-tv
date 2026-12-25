import groovy.json.JsonSlurper
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipFile
import org.gradle.api.GradleException

plugins {
    id("com.android.library")
}

data class LockedArtifact(
    val asset: String,
    val url: String,
    val sha256: String,
    val abis: List<String> = emptyList(),
    val assetsPrefix: String = "",
)

@Suppress("UNCHECKED_CAST")
fun readLockArtifacts(lockFile: File): Map<String, LockedArtifact> {
    val parsed = JsonSlurper().parse(lockFile) as Map<String, Any>
    val artifacts = parsed["artifacts"] as Map<String, Map<String, Any>>
    return artifacts.mapValues { (_, entry) ->
        LockedArtifact(
            asset = entry["asset"] as String,
            url = entry["url"] as String,
            sha256 = (entry["sha256"] as String).lowercase(),
            abis = (entry["abis"] as? List<String>) ?: emptyList(),
            assetsPrefix = (entry["assetsPrefix"] as? String) ?: "",
        )
    }
}

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            digest.update(buf, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun crc32Of(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

fun fetchVerifiedAar(downloadUrl: String, expectedSha256: String, target: File) {
    val expected = expectedSha256.lowercase()
    if (target.isFile && sha256Hex(target) == expected) {
        return
    }
    target.parentFile.mkdirs()
    val temp = File(target.parentFile, "${target.name}.tmp")
    try {
        URI(downloadUrl).toURL().openStream().buffered().use { input ->
            temp.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        val actual = sha256Hex(temp)
        if (actual != expected) {
            throw GradleException("SHA-256 mismatch for ${target.name}: expected $expected, got $actual")
        }
        if (target.exists() && !target.delete()) {
            throw GradleException("Could not replace cached artifact ${target.absolutePath}")
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
        }
    } finally {
        if (temp.exists()) temp.delete()
    }
}

fun extractNativeLibs(aarFile: File, allowedAbis: Set<String>, dest: File): Int {
    if (dest.exists()) dest.deleteRecursively()
    dest.mkdirs()
    var extracted = 0
    ZipFile(aarFile).use { zip ->
        zip.entries().asSequence()
            .filter { !it.isDirectory && it.name.startsWith("jni/") && it.name.endsWith(".so") }
            .forEach { entry ->
                val relative = entry.name.removePrefix("jni/")
                val abi = relative.substringBefore('/')
                if (abi !in allowedAbis) return@forEach
                val out = File(dest, relative)
                out.parentFile.mkdirs()
                // Raw byte copy preserves the AAR's 16 KB ELF LOAD segment alignment unchanged.
                zip.getInputStream(entry).use { input ->
                    out.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                extracted++
            }
    }
    if (extracted == 0) {
        throw GradleException("No native .so libraries extracted for ABIs $allowedAbis")
    }
    return extracted
}

fun extractAarAssets(aarFile: File, prefix: String, subdir: String, dest: File): Int {
    if (dest.exists()) dest.deleteRecursively()
    dest.mkdirs()
    var count = 0
    ZipFile(aarFile).use { zip ->
        zip.entries().asSequence()
            .filter { !it.isDirectory && it.name.startsWith(prefix) }
            .forEach { entry ->
                val rel = entry.name.removePrefix(prefix)
                val out = File(dest, if (subdir.isEmpty()) rel else "$subdir/$rel")
                out.parentFile.mkdirs()
                zip.getInputStream(entry).use { input ->
                    out.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                count++
            }
    }
    if (count == 0) {
        throw GradleException("No entries matching '$prefix' found in ${aarFile.name}")
    }
    return count
}

fun verifyExtractedLicenseTexts(aarFile: File, extractedLicensesRoot: File): Int {
    val licensesDir = File(extractedLicensesRoot, "licenses")
    if (!licensesDir.isDirectory) {
        throw GradleException("Extracted licenses directory missing: ${licensesDir.absolutePath}")
    }
    val expected = ZipFile(aarFile).use { zip ->
        zip.entries().asSequence()
            .filter { !it.isDirectory && it.name.startsWith("assets/licenses/") }
            .map { it.name.removePrefix("assets/licenses/") to it.crc }
            .toList()
    }
    if (expected.isEmpty()) {
        throw GradleException("${aarFile.name} contains no assets/licenses/ entries")
    }
    val mismatched = expected.filter { (rel, expectedCrc) ->
        val file = File(licensesDir, rel)
        !file.isFile || crc32Of(file.readBytes()) != expectedCrc
    }
    if (mismatched.isNotEmpty()) {
        throw GradleException("License text CRC-32 mismatch or missing file(s): ${mismatched.joinToString { it.first }}")
    }
    return expected.size
}

val lockFile = layout.projectDirectory.file("mpv-native.lock.json").asFile
val locked = readLockArtifacts(lockFile)
val mpvAarSpec = locked.getValue("androidAar")
val fontsAarSpec = locked.getValue("subtitleFontsAar")

val nativeCacheDir = layout.buildDirectory.dir("mpv-native-cache")
val generatedJniDir = layout.buildDirectory.dir("generated/mpvJniLibs")
val generatedLicensesDir = layout.buildDirectory.dir("generated/mpvLicensesAssets")
val generatedFontsDir = layout.buildDirectory.dir("generated/mpvFontsAssets")

val mpvAarFileProvider = nativeCacheDir.map { it.file(mpvAarSpec.asset) }
val fontsAarFileProvider = nativeCacheDir.map { it.file(fontsAarSpec.asset) }

val fetchMpvAndroidAar = tasks.register("fetchMpvAndroidAar") {
    group = "cinema engine"
    description = "Download and SHA-256 verify pinned mpv-android AAR."
    inputs.property("url", mpvAarSpec.url)
    inputs.property("sha256", mpvAarSpec.sha256)
    outputs.file(mpvAarFileProvider)
    doLast {
        val target = mpvAarFileProvider.get().asFile
        fetchVerifiedAar(mpvAarSpec.url, mpvAarSpec.sha256, target)
        logger.lifecycle("Verified ${target.name} (${mpvAarSpec.sha256})")
    }
}

val extractMpvNativeLibs = tasks.register("extractMpvNativeLibs") {
    group = "cinema engine"
    description = "Extract arm64-v8a, armeabi-v7a, x86_64 native .so files preserving 16 KB ELF alignment."
    dependsOn(fetchMpvAndroidAar)
    inputs.file(mpvAarFileProvider)
    inputs.property("abis", mpvAarSpec.abis)
    outputs.dir(generatedJniDir)
    doLast {
        val count = extractNativeLibs(mpvAarFileProvider.get().asFile, mpvAarSpec.abis.toSet(), generatedJniDir.get().asFile)
        logger.lifecycle("Extracted $count native library file(s) for ABIs ${mpvAarSpec.abis}")
    }
}

val extractMpvLicenses = tasks.register("extractMpvLicenses") {
    group = "cinema engine"
    description = "Extract per-library license texts from mpv-android AAR."
    dependsOn(fetchMpvAndroidAar)
    inputs.file(mpvAarFileProvider)
    inputs.property("sourcePrefix", "assets/licenses/")
    inputs.property("targetSubdir", "licenses")
    outputs.dir(generatedLicensesDir)
    doLast {
        val count = extractAarAssets(mpvAarFileProvider.get().asFile, "assets/licenses/", "licenses", generatedLicensesDir.get().asFile)
        logger.lifecycle("Extracted $count license text file(s)")
    }
}

val fetchMpvSubtitleFontsAar = tasks.register("fetchMpvSubtitleFontsAar") {
    group = "cinema engine"
    description = "Download and SHA-256 verify pinned mpv-subtitle-fonts AAR."
    inputs.property("url", fontsAarSpec.url)
    inputs.property("sha256", fontsAarSpec.sha256)
    outputs.file(fontsAarFileProvider)
    doLast {
        val target = fontsAarFileProvider.get().asFile
        fetchVerifiedAar(fontsAarSpec.url, fontsAarSpec.sha256, target)
        logger.lifecycle("Verified ${target.name} (${fontsAarSpec.sha256})")
    }
}

val extractMpvSubtitleFonts = tasks.register("extractMpvSubtitleFonts") {
    group = "cinema engine"
    description = "Extract bundled Go Noto subtitle fallback fonts into assets."
    dependsOn(fetchMpvSubtitleFontsAar)
    inputs.file(fontsAarFileProvider)
    inputs.property("sourcePrefix", fontsAarSpec.assetsPrefix)
    inputs.property("targetSubdir", "cinema-engine/subtitle-fonts")
    outputs.dir(generatedFontsDir)
    doLast {
        val count = extractAarAssets(
            fontsAarFileProvider.get().asFile,
            fontsAarSpec.assetsPrefix,
            "cinema-engine/subtitle-fonts",
            generatedFontsDir.get().asFile,
        )
        logger.lifecycle("Extracted $count subtitle font asset file(s)")
    }
}

val checkLicenseTexts = tasks.register("checkLicenseTexts") {
    group = "verification"
    description = "Validate extracted assets/licenses/ entries against mpv-android AAR CRC-32 checksums."
    dependsOn(fetchMpvAndroidAar, extractMpvLicenses)
    inputs.file(mpvAarFileProvider)
    inputs.dir(generatedLicensesDir)
    doLast {
        val count = verifyExtractedLicenseTexts(mpvAarFileProvider.get().asFile, generatedLicensesDir.get().asFile)
        logger.lifecycle("Verified $count bundled license file(s) via CRC-32")
    }
}

android {
    namespace = "de.faserf.cinema.engine"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters.addAll(mpvAarSpec.abis)
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDir(generatedJniDir.get().asFile)
            assets.srcDir(generatedLicensesDir.get().asFile)
            assets.srcDir(generatedFontsDir.get().asFile)
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

tasks.named("preBuild") {
    dependsOn(extractMpvNativeLibs, extractMpvLicenses, extractMpvSubtitleFonts)
}

tasks.matching { it.name == "check" }.configureEach {
    dependsOn(checkLicenseTexts)
}


kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("de.faserf:compose-designsystem:11.1.0")
    implementation("de.faserf:media-core:11.1.0")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.json:json:20240303")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
