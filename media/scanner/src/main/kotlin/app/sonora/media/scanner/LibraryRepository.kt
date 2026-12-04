package app.sonora.media.scanner

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import app.sonora.core.database.FolderEntity
import app.sonora.core.database.SonoraDatabase
import app.sonora.core.database.TrackEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ScanState(
    val running: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    /** Carpetas que no se pudieron leer en el último escaneo. */
    val failedFolders: List<String> = emptyList(),
    /** Archivos cuyas etiquetas no se pudieron leer. */
    val unreadableFiles: Int = 0,
)

/** Único punto de escritura de la biblioteca. Los escaneos sobreviven a la rotación de pantalla. */
class LibraryRepository(context: Context) {
    private val appContext = context.applicationContext
    private val dao = SonoraDatabase.create(appContext).libraryDao()
    private val scanner = FolderScanner(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val state = MutableStateFlow(ScanState())

    val scanState: StateFlow<ScanState> = state.asStateFlow()
    val folders: Flow<List<FolderEntity>> = dao.observeFolders()
    val index: Flow<LibraryIndex> = dao.observeTracks()
        .conflate()
        .map { LibraryIndex.from(it) }
        .flowOn(Dispatchers.Default)

    fun addFolder(treeUri: Uri) {
        appContext.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        scope.launch {
            mutex.withLock {
                dao.upsertFolder(FolderEntity(treeUri.toString(), folderName(treeUri), null))
                scanAll()
            }
        }
    }

    fun removeFolder(treeUri: String) {
        scope.launch {
            mutex.withLock {
                dao.deleteTracksOfFolder(treeUri)
                dao.deleteFolder(treeUri)
                runCatching {
                    appContext.contentResolver.releasePersistableUriPermission(
                        Uri.parse(treeUri),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                // Recupera pistas que también pertenezcan a otra carpeta solapada.
                scanAll()
            }
        }
    }

    fun rescan() {
        if (state.value.running) return
        scope.launch { mutex.withLock { scanAll() } }
    }

    private suspend fun scanAll() {
        val failed = mutableListOf<String>()
        var unreadable = 0
        state.value = ScanState(running = true)
        try {
            val seen = mutableSetOf<String>()
            for (folder in dao.folders()) {
                try {
                    val files = scanner.listAudio(Uri.parse(folder.treeUri)).filter { seen.add(it.id) }
                    val known = dao.tracks().associateBy { it.id }
                    state.value = state.value.copy(processed = 0, total = files.size)
                    val batch = mutableListOf<TrackEntity>()
                    files.forEachIndexed { position, file ->
                        val old = known[file.id]
                        val unchanged = old != null && old.sizeBytes == file.sizeBytes &&
                            old.modifiedAt == file.modifiedAt && old.folderUri == folder.treeUri
                        if (!unchanged) {
                            val (track, readable) = scanner.read(file, folder.treeUri, old?.addedAt ?: System.currentTimeMillis())
                            if (!readable) unreadable++
                            batch += track
                        }
                        if (batch.size >= BATCH) {
                            dao.upsertTracks(batch.toList())
                            batch.clear()
                        }
                        state.value = state.value.copy(processed = position + 1)
                    }
                    if (batch.isNotEmpty()) dao.upsertTracks(batch)
                    val present = files.mapTo(mutableSetOf()) { it.id }
                    known.values
                        .filter { it.folderUri == folder.treeUri && it.id !in present }
                        .map { it.id }
                        .chunked(500)
                        .forEach { dao.deleteTracks(it) }
                    dao.upsertFolder(folder.copy(lastScanAt = System.currentTimeMillis()))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed += folder.name
                }
            }
            scanner.deleteUnusedArt(dao.tracks().mapNotNullTo(mutableSetOf()) { it.artPath })
        } finally {
            state.value = ScanState(failedFolders = failed, unreadableFiles = unreadable)
        }
    }

    private fun folderName(treeUri: Uri): String {
        val id = DocumentsContract.getTreeDocumentId(treeUri)
        return id.substringAfter(':').substringAfterLast('/').ifBlank { id }
    }

    private companion object {
        const val BATCH = 25
    }
}
