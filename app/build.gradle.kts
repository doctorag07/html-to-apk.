plugins { id("com.android.application") }
val ksFile = rootProject.file("release.jks")
android {
    namespace = "com.doctorag.agmediaplayer"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.doctorag.agmediaplayer"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.2.0"
    }
    signingConfigs {
        if (ksFile.exists()) {
            create("release") {
                storeFile = ksFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = "doctorag"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (ksFile.exists()) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    packaging { jniLibs { useLegacyPackaging = false } }
}
dependencies {
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // FFmpeg audio decoders for ExoPlayer (AC3, E-AC3, DTS, TrueHD, MP2 …) — Jellyfin's published build
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.+")
}
