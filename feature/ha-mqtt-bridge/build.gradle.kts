plugins {
    id("com.android.library")
}

android {
    namespace = "de.faserf.hamqtt"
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
    api("de.faserf:automation-core:11.2.0")
    api("de.faserf:remote-settings-core:11.3.0")
    api("de.faserf:device-mesh-core:11.3.0")
    implementation("de.faserf:notify-core:11.2.0")
    implementation("de.faserf:notify-android:11.2.0")
    api("de.faserf:updater-core:11.2.0")
    implementation("de.faserf:updater-shizuku:11.2.0")
    implementation("de.faserf:updater-root:11.2.0")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")
    implementation("dev.mobile:dadb:1.2.10")

    testImplementation("junit:junit:4.13.2")
    testImplementation("io.mockk:mockk:1.13.13")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.json:json:20240303")
}
