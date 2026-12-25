// SPDX-License-Identifier: GPL-3.0-only
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Opt-in override for fullFleet (defaults to true for fullFleet; false disables gplayapi everywhere).
// standard flavor NEVER bundles gplayapi so OTA remains <= 64 MiB.
val enableGplayApi: Boolean = providers.gradleProperty("smarthomelauncher.enableGplayApi")
    .orNull
    ?.toBooleanStrictOrNull()
    ?: true

android {
    namespace = "de.faserf.appstore.feature"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 26
    }
    flavorDimensions += "tier"
    productFlavors {
        create("standard") {
            dimension = "tier"
        }
        create("fullFleet") {
            dimension = "tier"
        }
    }
    buildFeatures {
        compose = true
    }
    sourceSets {
        getByName("standard") {
            java.srcDir("src/gplayDisabled/java")
            kotlin.srcDir("src/gplayDisabled/java")
        }
        getByName("fullFleet") {
            val dir = if (enableGplayApi) "src/gplayEnabled/java" else "src/gplayDisabled/java"
            java.srcDir(dir)
            kotlin.srcDir(dir)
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


kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core:faserf-common"))
    implementation(project(":feature:ha-mqtt-bridge"))
    api("de.faserf:app-store-core:11.0.0")
    implementation("de.faserf:plugin-core:11.0.0")
    implementation("de.faserf:updater-core:11.0.0")
    implementation("de.faserf:updater-shizuku:11.0.0")
    implementation("de.faserf:updater-root:11.0.0")
    implementation("de.faserf:compose-designsystem:11.0.0")
    if (enableGplayApi) {
        "fullFleetImplementation"("com.auroraoss:gplayapi:3.4.0")
    }
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
