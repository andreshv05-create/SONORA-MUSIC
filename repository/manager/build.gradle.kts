plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.sonora.repository.manager"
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

// Los adaptadores no son dependencias de este módulo: la app decide cuáles incluye.
dependencies {
    api(project(":repository:api"))
    api(project(":core:database"))
    implementation(project(":core:security"))
    implementation(libs.work.runtime)
}
