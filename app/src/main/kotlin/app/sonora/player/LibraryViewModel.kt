package app.sonora.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sonora.core.database.FolderEntity
import app.sonora.media.scanner.LibraryIndex
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class LibraryUiState(
    val loading: Boolean = true,
    val index: LibraryIndex = LibraryIndex(),
    val folders: List<FolderEntity> = emptyList(),
)

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as SonoraApplication).library

    val state: StateFlow<LibraryUiState> =
        combine(repository.index, repository.folders) { index, folders -> LibraryUiState(false, index, folders) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    val scanState = repository.scanState

    fun addFolder(uri: Uri) = repository.addFolder(uri)

    fun removeFolder(treeUri: String) = repository.removeFolder(treeUri)

    fun rescan() = repository.rescan()
}
