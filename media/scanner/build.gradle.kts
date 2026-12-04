plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.sonora.media.scanner"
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
    api(project(":provider:subsonic"))
    implementation(project(":core:security"))
    testImplementation(libs.junit)
}
