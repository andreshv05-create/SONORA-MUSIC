package app.sonora.player

import android.app.Application
import app.sonora.media.scanner.LibraryRepository

class SonoraApplication : Application() {
    val library: LibraryRepository by lazy { LibraryRepository(this) }
}
