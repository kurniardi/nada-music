plugins {
    id("com.android.application")
}

base {
    // The APK is nada-<variant>.apk, not app-<variant>.apk.
    archivesName = "nada"
}

android {
    namespace = "id.nada.music"
    compileSdk = 36

    defaultConfig {
        applicationId = "id.nada.music"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.5.3-android"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // The Rust library is built with its symbols; Gradle strips the copy in the APK.
        jniLibs.useLegacyPackaging = false
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.1")
    // Must match the GameActivity glue inside the android-activity crate (see its README).
    implementation("androidx.games:games-activity:4.4.0")
}
