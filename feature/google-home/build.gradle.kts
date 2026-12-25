// SPDX-License-Identifier: GPL-3.0-only
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

val enableGoogleHomeSdk: Boolean = providers.gradleProperty("smarthomelauncher.enableGoogleHomeSdk")
    .orNull
    ?.toBooleanStrictOrNull()
    ?: false

android {
    namespace = "de.faserf.googlehome"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 26
    }
    buildFeatures {
        compose = true
    }
    sourceSets {
        getByName("main") {
            val dir = if (enableGoogleHomeSdk) "src/homeSdkEnabled/java" else "src/homeSdkDisabled/java"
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
    api(project(":feature:ha-mqtt-bridge"))
    api(project(":feature:pixel-ai"))
    api("de.faserf:google-home-core:11.1.0")
    api("de.faserf:plugin-core:11.1.0")
    implementation("de.faserf:compose-designsystem:11.1.0")
    implementation("com.google.android.gms:play-services-home:16.0.0")
    // Optional local/private HomeClient & play-services-home-types SDK bindings plug into src/homeSdkEnabled/java.
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
