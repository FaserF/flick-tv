val enableTdlib: Boolean = providers.gradleProperty("smarthomelauncher.enableTdlib")
    .orNull
    ?.toBooleanStrictOrNull()
    ?: false

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.faserf.messaginghub"
    compileSdk = 35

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
            java.srcDir(if (enableTdlib) "src/tdlibEnabled/java" else "src/tdlibDisabled/java")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(project(":core:faserf-common"))
    api(project(":feature:ha-mqtt-bridge"))
    api("de.faserf:messaging-hub-core:10.0.0")
    api("de.faserf:plugin-core:10.0.0")
    implementation("de.faserf:compose-designsystem:10.0.0")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.json:json:20240303")

    if (enableTdlib) {
        implementation("io.github.tdlib-android:core:0.1.1")
        implementation("io.github.tdlib-android:ktx:0.1.1")
    }

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
