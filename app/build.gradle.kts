import java.time.LocalDate
import java.time.ZoneOffset

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun signingValue(property: String, vararg environments: String): String? =
    environments.firstNotNullOfOrNull { env ->
        providers.gradleProperty(property).orElse(providers.environmentVariable(env)).orNull?.takeIf { it.isNotBlank() }
    }

val releaseStore = signingValue("flick.signing.storeFile", "FLICK_KEYSTORE_FILE", "KEYSTORE_FILE")
val releaseStorePassword = signingValue("flick.signing.storePassword", "FLICK_KEYSTORE_PASSWORD", "KEYSTORE_PASSWORD", "ANDROID_KEYSTORE_PASSWORD")
val releaseAlias = signingValue("flick.signing.keyAlias", "FLICK_KEY_ALIAS", "KEY_ALIAS", "ANDROID_KEY_ALIAS")
val releaseKeyPassword = signingValue("flick.signing.keyPassword", "FLICK_KEY_PASSWORD", "KEY_PASSWORD", "ANDROID_KEY_PASSWORD")
val releaseSigning = listOf(releaseStore, releaseStorePassword, releaseAlias, releaseKeyPassword)
val signingConfigured = releaseSigning.any { it != null }
require(!signingConfigured || releaseSigning.all { !it.isNullOrBlank() }) {
    "Provide all four Flick signing settings, or omit them to build an unsigned release."
}

val tvOnly = providers.gradleProperty("tvOnly").orNull?.toBooleanStrictOrNull() ?: false
val targetAbi = providers.gradleProperty("targetAbi").orNull?.trim()?.takeIf { it.isNotBlank() }
val overrideVersionName = providers.gradleProperty("overrideVersionName").orNull?.trim()?.takeIf { it.isNotBlank() }
val overrideVersionCode = providers.gradleProperty("overrideVersionCode").orNull?.trim()?.toIntOrNull()
val appBuildDate = LocalDate.now(ZoneOffset.UTC).toString()
val appLinkPrivateHost = providers.gradleProperty("flick.appLinkPrivateHost")
    .orElse(providers.environmentVariable("FLICK_APP_LINK_HOST"))
    .orNull?.trim()?.lowercase()?.removePrefix("https://")?.removePrefix("http://")?.trimEnd('/')
    .orEmpty()

android {
    namespace = "app.flick.tv"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "de.fabiseitz.launcher"
        minSdk = 26
        targetSdk = 37
        versionCode = overrideVersionCode ?: 8002
        versionName = overrideVersionName ?: "0.8.2"
        androidResources {
            localeFilters += listOf("en", "de")
        }
        buildConfigField("Boolean", "TV_ONLY", tvOnly.toString())
        buildConfigField("String", "TARGET_ABI", "\"${targetAbi ?: "universal"}\"")
        buildConfigField("String", "APP_LINK_PRIVATE_HOST", "\"$appLinkPrivateHost\"")
        buildConfigField("String", "BUILD_DATE", "\"$appBuildDate\"")
        manifestPlaceholders["appLinkPrivateHost"] = appLinkPrivateHost.ifBlank { "smarthome-launcher.invalid" }
        manifestPlaceholders["appLinkPrivateWildcardHost"] = if (appLinkPrivateHost.isNotBlank()) "*.$appLinkPrivateHost" else "*.smarthome-launcher.invalid"
        if (targetAbi != null) {
            ndk {
                abiFilters += targetAbi
            }
        }
    }
    if (tvOnly) {
        sourceSets {
            getByName("debug").manifest.srcFile("src/tvOnly/AndroidManifest.xml")
            getByName("release").manifest.srcFile("src/tvOnly/AndroidManifest.xml")
        }
    }
    flavorDimensions += "tier"
    productFlavors {
        create("standard") {
            dimension = "tier"
            buildConfigField("Boolean", "FULL_FLEET", "false")
        }
        create("fullFleet") {
            dimension = "tier"
            isDefault = true
            buildConfigField("Boolean", "FULL_FLEET", "true")
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = false
            if (tvOnly) {
                excludes += setOf("**/libonnxruntime*.so", "**/libonnxruntime4j_jni.so")
            }
        }
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/io.netty.versions.properties",
                "log4j2.xml",
            )
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    signingConfigs {
        if (signingConfigured) create("release") {
            storeFile = file(releaseStore!!)
            storePassword = releaseStorePassword
            keyAlias = releaseAlias
            keyPassword = releaseKeyPassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

val bundledPluginsRoot = layout.buildDirectory.dir("generated/bundled-plugins")
val syncBundledPlugins = tasks.register<Sync>("syncBundledPlugins") {
    from(rootProject.file("plugins"))
    into(bundledPluginsRoot.map { it.dir("plugins") })
}

android.sourceSets.getByName("main").assets.srcDir(bundledPluginsRoot.get().asFile)
tasks.named("preBuild").configure { dependsOn(syncBundledPlugins) }

tasks.register<Test>("exportAndroidControlManifest") {
    group = "verification"
    description = "Exports app/build/control-manifest.json from AndroidControlTarget."
    val debugTest = tasks.named<Test>("testStandardDebugUnitTest")
    dependsOn(debugTest)
    testClassesDirs = debugTest.get().testClassesDirs
    classpath = debugTest.get().classpath
    filter {
        includeTestsMatching("app.flick.tv.control.AndroidControlTargetTest.exportsManifestJson")
    }
    systemProperty("control.manifest.out", layout.buildDirectory.file("control-manifest.json").get().asFile.absolutePath)
}

configurations.all {
    exclude(group = "com.google.protobuf", module = "protobuf-javalite")
}


kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_stability.conf"))
}

dependencies {
    implementation(project(":core:ambilight-core"))
    implementation(project(":core:faserf-common"))
    implementation(project(":core:cinema-engine"))
    implementation(project(":core:video-engine"))
    implementation(project(":feature:ha-mqtt-bridge"))
    implementation(project(":feature:hermes-jarvis"))
    implementation(project(":feature:media-hub-ecosystem"))
    implementation(project(":feature:cinema"))
    implementation(project(":feature:video-hub"))
    implementation(project(":feature:shorts-hub"))
    implementation(project(":feature:plugin-store"))
    implementation(project(":feature:antigravity"))
    implementation(project(":feature:launcher-ux"))
    implementation(project(":feature:privatedns"))
    implementation(project(":feature:pixel-ai"))
    implementation(project(":feature:integrations"))
    implementation(project(":feature:streaming-hub"))
    implementation(project(":feature:messaging-hub"))
    implementation(project(":feature:app-store"))
    implementation(project(":feature:google-home"))
    implementation(project(":feature:nexscore"))
    implementation(project(":feature:tv-remote"))
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.6")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("de.faserf:updater-core:11.2.0")
    implementation("de.faserf:ai-transport-core:11.2.0")
    implementation("de.faserf:updater-ui:11.2.0")
    implementation("de.faserf:updater-shizuku:11.2.0")
    implementation("de.faserf:updater-root:11.2.0")
    implementation("de.faserf:virtual-apps-core:11.2.0")
    implementation("de.faserf:settings-ui:11.2.0")
    implementation("de.faserf:tv-remote-core:11.2.0")
    implementation("de.faserf:hermes-virtual-apps:11.2.0")
    implementation("de.faserf:automation-core:11.2.0")
    implementation("de.faserf:cast-core:11.2.0")
    implementation("de.faserf:cinema-protocol-core:11.2.0")
    implementation("de.faserf:video-bridge-core:11.2.0")
    implementation("de.faserf:wellbeing-core:11.2.0")
    implementation("de.faserf:shorts-core:11.2.0")
    implementation("de.faserf:media-core:11.2.0")
    implementation("de.faserf:plugin-core:11.2.0")
    implementation("de.faserf:mini-os-kernel:11.2.0")
    implementation("de.faserf:wallpaper-style-core:11.2.0")
    implementation("de.faserf:notify-core:11.2.0")
    implementation("de.faserf:notify-android:11.2.0")
    implementation("de.faserf:issue-reporter-core:11.2.0")
    implementation("de.faserf:integration-core:11.2.0")
    implementation("de.faserf:universal-search-core:11.2.0")
    implementation("de.faserf:pwa-engine-core:11.2.0")
    implementation("de.faserf:app-control-core:11.2.0")
    implementation("de.faserf:config-backup-core:11.3.0")
    implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.32.0")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.6.1")
    implementation("androidx.media3:media3-session:1.6.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.6.1")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("io.github.webrtc-sdk:android:150.7871.04")
    implementation("com.google.zxing:core:3.5.4")
    if (!tvOnly) {
        "fullFleetImplementation"("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
