plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.sonora.extension"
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
    // Reutiliza las reglas de direcciones y errores de las fuentes.
    api(project(":repository:api"))
    testImplementation(libs.junit)
    // En el teléfono org.json lo aporta Android; en las pruebas JVM hace falta el real.
    testImplementation(libs.json)
}

// Cada prueba queda a la vista en el registro de compilación.
tasks.withType<Test>().configureEach {
    testLogging { events("passed", "failed", "skipped") }
}
