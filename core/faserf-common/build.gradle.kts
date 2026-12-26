plugins {
    id("com.android.library")
}

android {
    namespace = "de.faserf.common"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}


kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api("de.faserf:cast-core:11.2.0")
    api("de.faserf:cinema-protocol-core:11.2.0")
    api("de.faserf:design-tokens:11.2.0")
    api("de.faserf:compose-designsystem:11.2.0")
    api("de.faserf:ecosystem-core:11.2.0")
    api("de.faserf:recommendation-core:11.2.0")
    api("de.faserf:wallpaper-style-core:11.2.0")
    api("de.faserf:notify-core:11.2.0")
    api("de.faserf:plugin-core:11.2.0")
    implementation("de.faserf:ai-transport-core:11.2.0")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-unit")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    implementation("org.json:json:20240303")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
