package app.sonora.player

import android.app.Application
import app.sonora.media.scanner.LibraryRepository
import app.sonora.repository.manager.RepositoryManager

class SonoraApplication : Application() {
    val library: LibraryRepository by lazy { LibraryRepository(this) }
    val repositories: RepositoryManager by lazy { RepositoryManager.get(this) }

    override fun onCreate() {
        super.onCreate()
        repositories.scheduleDailySync()
    }
}
