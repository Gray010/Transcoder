import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.transcoder.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.transcoder.app"
        minSdk = 29
        targetSdk = 35
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    // shortcut: key is public in the repo (owner's choice, personal use); move it to CI secrets before sharing the app widely.
    signingConfigs {
        create("release") {
            storeFile = file("transcoder.keystore")
            storePassword = "eKODBy1AqfoM0qvtoIVsstiW"
            keyAlias = "transcoder"
            keyPassword = "eKODBy1AqfoM0qvtoIVsstiW"
        }
    }

    buildTypes {
        release { signingConfig = signingConfigs.getByName("release") }
    }

    buildFeatures { compose = true }

    // Compresses the 48 MB of FFmpeg libraries inside the APK.
    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation("com.antonkarpenko:ffmpeg-kit-full-gpl:3.0.0")
    implementation(platform("androidx.compose:compose-bom:2025.07.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
