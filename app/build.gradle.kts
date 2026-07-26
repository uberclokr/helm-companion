import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.xterra.helmcompanion"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.xterra.helmcompanion"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        // Modern phones + the Edge2 are all arm64; strips LibVLC/MapLibre's
        // other ABIs (~4× smaller APK).
        ndk { abiFilters += "arm64-v8a" }

        // Shared API auth token from the gitignored secret.properties — must
        // match the head unit's value, or the API rejects this app with 401.
        val secret = Properties()
        val sp = rootProject.file("secret.properties")
        if (sp.exists()) secret.load(sp.inputStream())
        buildConfigField("String", "API_TOKEN",
            "\"${secret.getProperty("HELM_API_TOKEN", "")}\"")
    }
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // JSON from the head unit API.
    implementation("com.google.code.gson:gson:2.10.1")
    // Background threshold alerts (battery/temp) when the app is closed.
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Camera: LibVLC plays the head unit's RTSP relay (TCP interleaved).
    implementation("org.videolan.android:libvlc-all:3.6.0")
    // MapLibre for the location view — same engine as the head unit.
    implementation("org.maplibre.gl:android-sdk:11.13.0")
}
