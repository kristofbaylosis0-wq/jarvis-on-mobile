plugins {
    id("com.android.application")
}

android {
    namespace = "com.voicelauncher"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.voicelauncher"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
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
}

dependencies {
    implementation("androidx.core:core:1.20.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime:2.11.1")

    // Silent offline wake-word & STT (raw AudioRecord, zero Android mic chime)
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")

    // Offline Whisper STT + Piper TTS via sherpa-onnx
    implementation("com.k2fsa.sherpa:sherpa-onnx:1.13.8@aar")
    implementation("org.apache.commons:commons-compress:1.28.0")

    // Shizuku privileged shell bridge
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
