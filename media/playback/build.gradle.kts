plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.sonora.media.playback"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 27
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:database"))
    implementation(project(":repository:manager"))
    implementation(project(":repository:api"))
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
}
