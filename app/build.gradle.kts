plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// La firma fija llega por variables de entorno; la llave nunca está en el repositorio.
val keystorePath: String? = System.getenv("SONORA_KEYSTORE_PATH")

android {
    namespace = "app.sonora.player"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.sonora.player"
        minSdk = 27
        targetSdk = 36
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
        versionName = "0.11.0"
    }
    signingConfigs {
        if (keystorePath != null) {
            create("sonora") {
                storeFile = file(keystorePath)
                storeType = "PKCS12"
                storePassword = System.getenv("SONORA_KEYSTORE_PASSWORD")
                keyAlias = "sonora"
                keyPassword = System.getenv("SONORA_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            if (keystorePath != null) {
                signingConfig = signingConfigs.getByName("sonora")
            }
        }
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":media:scanner"))
    implementation(project(":media:playback"))
    implementation(project(":repository:manager"))
    implementation(project(":repository:files"))
    // Tipos de repositorio incluidos en la app. Agregar uno nuevo es agregar una línea aquí.
    implementation(project(":repository:subsonic"))
    implementation(project(":repository:jellyfin"))
    implementation(project(":repository:jsoncatalog"))
    implementation(project(":repository:openformats"))
    implementation(project(":repository:declarative"))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.navigation.compose)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
