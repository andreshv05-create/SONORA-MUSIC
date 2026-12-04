package app.sonora.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sonora.core.database.FolderEntity
import app.sonora.core.database.RepositoryEntity
import app.sonora.media.scanner.folderOf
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
    val playlists: List<Playlist> = emptyList(),
    val servers: List<RepositoryEntity> = emptyList(),
) {
    private val byId by lazy { index.songs.associateBy { it.id } }

    fun track(id: String?): TrackEntity? = byId[id]

    /** Nombre del servidor de una pista; null si está en este teléfono. */
    fun sourceName(track: TrackEntity): String? = servers.firstOrNull { folderOf(it.id) == track.folderUri }?.name

    fun tracks(ids: List<String>): List<TrackEntity> = ids.mapNotNull { byId[it] }
}

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as SonoraApplication).library

    val state: StateFlow<LibraryUiState> = combine(
        combine(
            repository.index,
            repository.folders,
            repository.favorites,
            repository.history,
            repository.playlists,
        ) { index, folders, favorites, history, playlists ->
            LibraryUiState(false, index, folders, favorites, history.distinct(), playlists)
        },
        repository.servers.repositories,
    ) { library, servers ->
        library.copy(servers = servers)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    val servers = repository.servers

    val scanState = repository.scanState

    fun addFolder(uri: Uri) = repository.addFolder(uri)

    fun removeFolder(treeUri: String) = repository.removeFolder(treeUri)

    fun rescan() = repository.rescan()

    fun setFavorite(trackId: String, favorite: Boolean) = repository.setFavorite(trackId, favorite)

    fun createPlaylist(name: String, firstTrackId: String? = null) = repository.createPlaylist(name, firstTrackId)

    fun deletePlaylist(id: Long) = repository.deletePlaylist(id)

    fun addToPlaylist(playlistId: Long, trackId: String) = repository.addToPlaylist(playlistId, trackId)

    fun removeFromPlaylist(playlistId: Long, trackId: String) = repository.removeFromPlaylist(playlistId, trackId)
}
