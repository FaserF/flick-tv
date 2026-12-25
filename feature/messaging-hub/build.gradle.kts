val enableTdlib: Boolean = providers.gradleProperty("smarthomelauncher.enableTdlib")
    .orNull
    ?.toBooleanStrictOrNull()
    ?: false

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.faserf.messaginghub"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 26
        buildConfigField("boolean", "TDLIB_ENABLED", enableTdlib.toString())
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            val dir = if (enableTdlib) "src/tdlibEnabled/java" else "src/tdlibDisabled/java"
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
    api("de.faserf:messaging-hub-core:10.0.0")
    api("de.faserf:plugin-core:10.0.0")
    implementation("de.faserf:compose-designsystem:10.0.0")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.json:json:20240303")

    if (enableTdlib) {
        implementation("io.github.tdlib-android:core:0.1.1")
        implementation("io.github.tdlib-android:ktx:0.1.1")
    }

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
