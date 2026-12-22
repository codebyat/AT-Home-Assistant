plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.at.robot"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.at.robot"
        minSdk = 30          // the Echo Show 5 runs LineageOS 18.1 (Android 11)
        targetSdk = 30
        versionCode = 7
        versionName = "0.7"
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
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
    }
    defaultConfig {
        ndk { abiFilters += listOf("armeabi-v7a") }     // the Echo's Android is 32-bit ARM
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    // the wake word, on the Echo and offline (Apache 2.0); its model is copied to the Echo apart from the app
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")         // Gemini Live's WebSocket
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("org.linphone:linphone-sdk-android:5.3.92")
}
