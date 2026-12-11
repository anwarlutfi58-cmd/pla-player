plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Versi naik otomatis setiap rilis CI: workflow mengeset
// PLA_VERSION_CODE = 10000 + nomor run dan PLA_VERSION_NAME = 1.1.<nomor run>,
// sama seperti skema katalog PLA Store. Tanpa env (build lokal) dipakai
// identitas pengembangan 1.3 (versionCode 4).
val plaVersionCode = System.getenv("PLA_VERSION_CODE")?.toIntOrNull() ?: 4
val plaVersionName = System.getenv("PLA_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.3"

android {
    namespace = "com.pla.player"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pla.player"
        minSdk = 24
        targetSdk = 34
        versionCode = plaVersionCode
        versionName = plaVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("plaRelease") {
            val keystorePath = System.getenv("PLA_KEYSTORE_FILE")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("PLA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PLA_KEY_ALIAS")
                keyPassword = System.getenv("PLA_KEY_PASSWORD") ?: System.getenv("PLA_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("plaRelease")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    // Media3: ExoPlayer + MediaSession (background playback + media notification)
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-datasource:1.4.1")
    implementation("androidx.media3:media3-database:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    // MediaStyle untuk notifikasi pemutaran sendiri (aksi eksplisit).
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.media3:media3-common:1.4.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // HTTP + thumbnails
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil:2.6.0")

    // YouTube search + audio stream extraction (open source, no API key)
    implementation("com.github.TeamNewPipe.NewPipeExtractor:NewPipeExtractor:v0.24.8")
    implementation("com.github.TeamNewPipe:nanojson:1d9e1aea9049fc9f85e68b43ba39fe7be1c1f751")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")

    // Instrumentation tests: real MediaController -> PlaybackService
    // connection + real playback on an emulator (CI).
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test:core:1.5.0")
    androidTestImplementation("androidx.media3:media3-session:1.4.1")
    androidTestImplementation("androidx.media3:media3-common:1.4.1")
}
