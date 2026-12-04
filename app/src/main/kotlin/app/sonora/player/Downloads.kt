package app.sonora.player

import androidx.annotation.StringRes
import app.sonora.core.database.TrackEntity
import app.sonora.repository.manager.RepositoryManager

class DownloadControl(@StringRes val label: Int, val failed: Boolean, val onClick: () -> Unit)

/** De [tracks], las que se pueden descargar y aún no están descargadas ni en curso. */
fun pendingDownloads(state: LibraryUiState, tracks: List<TrackEntity>): List<String> = tracks.filter {
    state.canDownload(it) && it.id !in state.downloaded && it.id !in state.downloading
}.map { it.id }

/** Null cuando la pista no se puede descargar: no se muestra ningún botón. */
fun downloadControl(state: LibraryUiState, track: TrackEntity, manager: RepositoryManager): DownloadControl? = when {
    track.id in state.downloaded -> DownloadControl(R.string.remove_download, false) { manager.removeDownload(track.id) }
    !state.canDownload(track) -> null
    track.id in state.paused -> DownloadControl(R.string.resume_download, false) {
        manager.resumeDownloads(listOf(track.id))
    }
    track.id in state.downloading -> DownloadControl(R.string.downloading, false) { manager.removeDownload(track.id) }
    else -> DownloadControl(R.string.download, track.id in state.downloadFailed) { manager.download(track.id) }
}
