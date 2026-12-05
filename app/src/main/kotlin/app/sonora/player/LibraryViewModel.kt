package app.sonora.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sonora.core.database.FolderEntity
import app.sonora.core.database.RepositoryEntity
import app.sonora.core.database.folderOf
import app.sonora.core.database.TrackEntity
import app.sonora.media.scanner.Playlist
import app.sonora.media.scanner.LibraryIndex
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class LibraryUiState(
    val loading: Boolean = true,
    val index: LibraryIndex = LibraryIndex(),
    val folders: List<FolderEntity> = emptyList(),
    val favorites: List<String> = emptyList(),
    val history: List<String> = emptyList(),
    /** Reproducciones por canción, sobre las últimas 5000. */
    val plays: Map<String, Int> = emptyMap(),
    val playlists: List<Playlist> = emptyList(),
    val servers: List<RepositoryEntity> = emptyList(),
    val downloaded: Set<String> = emptySet(),
    val downloading: Set<String> = emptySet(),
    val downloadFailed: Set<String> = emptySet(),
    val paused: Set<String> = emptySet(),
) {
    private val byId by lazy { index.songs.associateBy { it.id } }

    fun track(id: String?): TrackEntity? = byId[id]

    /** Nombre del servidor de una pista; null si está en este teléfono. */
    fun sourceName(track: TrackEntity): String? = servers.firstOrNull { folderOf(it.id) == track.folderUri }?.name

    fun repositoryOf(track: TrackEntity): RepositoryEntity? =
        servers.firstOrNull { folderOf(it.id) == track.folderUri }

    /** Solo si lo permiten el repositorio (para este usuario) y la propia pista. */
    fun canDownload(track: TrackEntity): Boolean = track.downloadable &&
        repositoryOf(track)?.capabilities?.split(',')?.contains("DOWNLOAD") == true

    fun tracks(ids: List<String>): List<TrackEntity> = ids.mapNotNull { byId[it] }
}

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as SonoraApplication).library
    val servers = (application as SonoraApplication).repositories

    init {
        servers.refresh()
    }

    val state: StateFlow<LibraryUiState> = combine(
        combine(
            repository.index,
            repository.folders,
            repository.favorites,
            repository.history,
            repository.playlists,
        ) { index, folders, favorites, history, playlists ->
            LibraryUiState(
                false, index, folders, favorites, history.distinct().take(200),
                history.groupingBy { it }.eachCount(), playlists,
            )
        },
        servers.repositories,
        servers.downloads,
        servers.downloadStates,
    ) { library, repositories, downloads, states ->
        val done = downloads.mapTo(HashSet()) { it.trackId }
        library.copy(
            servers = repositories,
            downloaded = done,
            downloading = states.running - done,
            downloadFailed = states.failed - done,
            paused = states.paused - done,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    val scanState = repository.scanState

    fun addFolder(uri: Uri) = repository.addFolder(uri)

    fun removeFolder(treeUri: String) = repository.removeFolder(treeUri)

    fun rescan() = repository.rescan()

    suspend fun lyrics(trackId: String) = repository.lyrics(trackId)

    suspend fun exportBackup(target: Uri) = repository.exportBackup(target)

    suspend fun importBackup(source: Uri) = repository.importBackup(source)

    fun setFavorite(trackId: String, favorite: Boolean) = repository.setFavorite(trackId, favorite)

    fun createPlaylist(name: String, firstTrackId: String? = null) = repository.createPlaylist(name, firstTrackId)

    fun deletePlaylist(id: Long) = repository.deletePlaylist(id)

    fun addToPlaylist(playlistId: Long, trackId: String) = repository.addToPlaylist(playlistId, trackId)

    fun removeFromPlaylist(playlistId: Long, trackId: String) = repository.removeFromPlaylist(playlistId, trackId)
}
