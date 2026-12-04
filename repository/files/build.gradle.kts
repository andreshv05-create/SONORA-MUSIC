plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.sonora.repository.files"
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
    // Descarga de archivos de repositorios: direcciones, errores y transferencia de las fuentes.
    api(project(":repository:api"))
    implementation(project(":core:security"))
    implementation(libs.work.runtime)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    // En el teléfono org.json lo aporta Android; en las pruebas JVM hace falta el real.
    testImplementation(libs.json)
}

// Cada prueba queda a la vista en el registro de compilación.
tasks.withType<Test>().configureEach {
    testLogging { events("passed", "failed", "skipped") }
}
