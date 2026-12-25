plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

composeCompiler {
    stabilityConfigurationFile = rootProject.layout.projectDirectory.file("compose_stability.conf")
}

android {
    namespace = "de.faserf.hermesjarvis"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    flavorDimensions += "tier"
    productFlavors {
        create("standard") { dimension = "tier" }
        create("fullFleet") { dimension = "tier" }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    api(project(":core:faserf-common"))
    implementation(project(":feature:ha-mqtt-bridge"))
    implementation("de.faserf:automation-core:10.0.0")
    implementation("de.faserf:integration-core:10.0.0")
    implementation("de.faserf:privatedns-core:10.0.0")
    implementation("de.faserf:virtual-apps-core:10.0.0")
    implementation("de.faserf:hermes-virtual-apps:10.0.0")
    implementation("de.faserf:notify-core:10.0.0")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
