package app.sonora.media.scanner

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import app.sonora.core.database.ArtCache
import app.sonora.core.database.FavoriteEntity
import app.sonora.core.database.FolderEntity
import app.sonora.core.database.PlaylistEntity
import app.sonora.core.database.PlaylistEntryEntity
import app.sonora.core.database.SonoraDatabase
import app.sonora.core.database.TrackEntity
import app.sonora.core.database.folderOf
import app.sonora.core.database.libraryMutex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class Playlist(val id: Long, val name: String, val trackIds: List<String>)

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
    private val dao = SonoraDatabase.get(appContext).libraryDao()
    private val scanner = FolderScanner(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = libraryMutex
    private val art = ArtCache(appContext)
    private val state = MutableStateFlow(ScanState())

    val scanState: StateFlow<ScanState> = state.asStateFlow()
    val folders: Flow<List<FolderEntity>> = dao.observeFolders()
    /** Las canciones de servidores desactivados se ocultan sin borrarse. */
    val index: Flow<LibraryIndex> = combine(dao.observeTracks(), dao.observeRepositories()) { tracks, repositories ->
        val hidden = repositories.filter { !it.enabled }.mapTo(mutableSetOf()) { folderOf(it.id) }
        tracks.filter { it.folderUri !in hidden }
    }
        .conflate()
        .map { LibraryIndex.from(it) }
        .flowOn(Dispatchers.Default)

    val favorites: Flow<List<String>> = dao.observeFavorites()
    val history: Flow<List<String>> = dao.observeHistory()
    val playlists: Flow<List<Playlist>> = combine(dao.observePlaylists(), dao.observePlaylistEntries()) { lists, entries ->
        val byList = entries.groupBy { it.playlistId }
        lists.map { list -> Playlist(list.id, list.name, byList[list.id].orEmpty().map { it.trackId }) }
    }

    init {
        // Tras actualizar el esquema se releen las etiquetas.
        scope.launch {
            if (dao.tracks().any { it.modifiedAt == -1L }) mutex.withLock { scanAll() }
        }
    }

    fun setFavorite(trackId: String, favorite: Boolean) {
        scope.launch {
            if (favorite) dao.addFavorite(FavoriteEntity(trackId, System.currentTimeMillis()))
            else dao.removeFavorite(trackId)
        }
    }

    fun createPlaylist(name: String, firstTrackId: String? = null) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        scope.launch {
            val id = dao.createPlaylist(PlaylistEntity(name = clean, createdAt = System.currentTimeMillis()))
            if (firstTrackId != null) dao.addEntry(PlaylistEntryEntity(playlistId = id, trackId = firstTrackId, position = 0))
        }
    }

    fun deletePlaylist(id: Long) {
        scope.launch {
            dao.clearPlaylist(id)
            dao.deletePlaylist(id)
        }
    }

    fun addToPlaylist(playlistId: Long, trackId: String) {
        scope.launch {
            dao.removeFromPlaylist(playlistId, trackId)
            dao.addEntry(PlaylistEntryEntity(playlistId = playlistId, trackId = trackId, position = dao.lastPosition(playlistId) + 1))
        }
    }

    fun removeFromPlaylist(playlistId: Long, trackId: String) {
        scope.launch { dao.removeFromPlaylist(playlistId, trackId) }
    }

    /** Letra del archivo .lrc que acompaña a la canción; vacía si no hay. */
    suspend fun lyrics(trackId: String): List<LyricLine> = withContext(Dispatchers.IO) {
        val track = dao.tracksById(listOf(trackId)).firstOrNull() ?: return@withContext emptyList()
        readLyrics(appContext, track)?.let(Lrc::parse).orEmpty()
    }

    /** Guarda favoritos y listas en el archivo elegido. No incluye audio ni contraseñas. */
    suspend fun exportBackup(target: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val tracks = dao.tracks().associateBy { it.id }
            fun refs(ids: List<String>) = ids.mapNotNull { id -> tracks[id]?.let(Backup::ref) }
            val data = BackupData(
                refs(favorites.first()),
                playlists.first().map { it.name to refs(it.trackIds) },
            )
            checkNotNull(appContext.contentResolver.openOutputStream(target, "wt")).use {
                it.write(Backup.encode(data).toByteArray())
            }
        }.isSuccess
    }

    /** Añade lo del respaldo sin borrar nada. Null si el archivo no sirve. */
    suspend fun importBackup(source: Uri): Restored? = withContext(Dispatchers.IO) {
        runCatching {
            val text = checkNotNull(appContext.contentResolver.openInputStream(source)).use { input ->
                input.reader().readText()
            }
            val data = Backup.decode(text)
            val match = Backup.matcher(dao.tracks())
            var found = 0
            var missing = 0
            fun resolve(songs: List<SongRef>) = songs.mapNotNull { song ->
                match(song).also { if (it == null) missing++ else found++ }
            }
            val now = System.currentTimeMillis()
            val liked = favorites.first().toSet()
            resolve(data.favorites).forEachIndexed { position, id ->
                if (id !in liked) dao.addFavorite(FavoriteEntity(id, now - position))
            }
            val existing = playlists.first()
            for ((name, songs) in data.playlists) {
                val current = existing.firstOrNull { it.name == name }
                val id = current?.id ?: dao.createPlaylist(PlaylistEntity(name = name, createdAt = now))
                var position = dao.lastPosition(id)
                resolve(songs).distinct().filter { it !in current?.trackIds.orEmpty() }.forEach { track ->
                    dao.addEntry(PlaylistEntryEntity(playlistId = id, trackId = track, position = ++position))
                }
            }
            Restored(found, missing)
        }.getOrNull()
    }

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
            art.clean(dao)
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
