package app.sonora.repository.manager

import android.content.Context
import android.net.Uri
import app.sonora.core.database.DownloadTaskEntity
import app.sonora.repository.api.DownloadSource
import app.sonora.repository.api.transfer
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlin.coroutines.coroutineContext
import app.sonora.core.database.ArtCache
import app.sonora.core.database.DownloadEntity
import app.sonora.core.database.RepositoryEntity
import app.sonora.core.database.SonoraDatabase
import app.sonora.core.database.TrackEntity
import app.sonora.core.database.folderOf
import app.sonora.core.database.libraryMutex
import app.sonora.core.security.SecretBox
import app.sonora.repository.api.Analysis
import app.sonora.repository.api.Analyzer
import app.sonora.repository.api.ArtworkSource
import app.sonora.repository.api.AudioStream
import app.sonora.repository.api.Documents
import app.sonora.repository.api.IndexSource
import app.sonora.repository.api.audio
import app.sonora.repository.api.ImportedRepository
import app.sonora.repository.api.Rejection
import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.CatalogSource
import app.sonora.repository.api.ChangeAwareSource
import app.sonora.repository.api.ConfigImport
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.HttpRequest
import app.sonora.repository.api.MediaRequest
import app.sonora.repository.api.Problem
import app.sonora.repository.api.ProviderRegistry
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.StreamingSource
import app.sonora.repository.api.TrackRef
import app.sonora.repository.api.UrlPolicy
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class RepositoryForm(
    val id: Long = 0,
    /** Vacío = detectar por la dirección. */
    val type: String = "",
    val name: String = "",
    val owner: String = "",
    val description: String = "",
    val url: String = "",
    val imageUrl: String = "",
    val username: String = "",
    /** Vacío al editar significa conservar el guardado. */
    val secret: String = "",
    val auth: AuthMethod = AuthMethod.NONE,
    val allowHttp: Boolean = false,
    val priority: Int = 5,
)

class RepositoryManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val dao = SonoraDatabase.get(appContext).libraryDao()
    private val art = ArtCache(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = HttpClient()
    private val busy = MutableStateFlow<Set<Long>>(emptySet())

    val registry = ProviderRegistry.installed()
    val repositories: Flow<List<RepositoryEntity>> = dao.observeRepositories()
    val downloads: Flow<List<DownloadEntity>> = dao.observeDownloads()
    val syncing: StateFlow<Set<Long>> = busy.asStateFlow()
    val queue: Flow<List<DownloadTaskEntity>> = dao.observeQueue()
    val downloadStates: Flow<DownloadStates> = queue.map { tasks ->
        fun ids(status: (String) -> Boolean) = tasks.filter { status(it.status) }.mapTo(HashSet()) { it.trackId }
        DownloadStates(ids { it == QUEUED || it == RUNNING }, ids { it == FAILED }, ids { it == PAUSED })
    }
    private val preferences by lazy { appContext.getSharedPreferences("repositories", Context.MODE_PRIVATE) }

    fun scheduleDailySync() = SyncWorker.schedule(appContext)

    private val deviceId: String by lazy {
        preferences.getString("device", null)
            ?: UUID.randomUUID().toString().also { preferences.edit().putString("device", it).apply() }
    }

    // ---- alta y edición ----

    /** Identifica qué hay en la dirección. No guarda nada. */
    suspend fun analyze(form: RepositoryForm): Analysis = withContext(Dispatchers.IO) {
        try {
            val result = Analyzer(registry, http).analyze(configOf(form), form.type)
            if (result is Analysis.Found) duplicateOf(form, result) ?: result else result
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            Analysis.Rejected(Rejection.PROBLEM, e.problem)
        } catch (e: Exception) {
            Analysis.Rejected(Rejection.PROBLEM, Problem.SERVER_ERROR)
        }
    }

    private suspend fun configOf(form: RepositoryForm): SourceConfig {
        var secret = form.secret
        if (secret.isEmpty() && form.id != 0L && form.auth != AuthMethod.NONE) {
            val old = dao.repository(form.id)
            // La contraseña guardada nunca se envía a una dirección distinta sin volver a escribirla.
            val address = UrlPolicy.key(withScheme(form.url))
            if (old != null && old.secret.isNotEmpty() && address == UrlPolicy.key(old.url)) {
                secret = SecretBox.open(old.secret) ?: throw SourceException(Problem.SECRET_MISSING)
            }
        }
        return SourceConfig(form.url, form.username.trim(), secret, form.auth, form.allowHttp, deviceId)
    }

    private fun withScheme(url: String): String =
        UrlPolicy.extract(url).let { if ("://" in it) it else "https://$it" }

    private suspend fun duplicateOf(form: RepositoryForm, found: Analysis.Found): Analysis.Duplicate? {
        val username = if (found.auth == AuthMethod.PASSWORD) form.username.trim() else ""
        val same = dao.repositories().firstOrNull {
            it.id != form.id && it.username == username && (
                UrlPolicy.key(it.url) == UrlPolicy.key(found.url) ||
                    (found.info.identifier != null && it.identifier == found.info.identifier &&
                        UrlPolicy.sameOrigin(it.url, found.url))
                )
        }
        return same?.let { Analysis.Duplicate(it.name) }
    }

    /** Guarda lo que mostró la vista previa y lo sincroniza. Devuelve null o el duplicado que lo impide. */
    suspend fun add(form: RepositoryForm, found: Analysis.Found): Analysis.Duplicate? = withContext(Dispatchers.IO) {
        duplicateOf(form, found)?.let { return@withContext it }
        val old = if (form.id != 0L) dao.repository(form.id) else null
        val config = configOf(form)
        val imageUrl = form.imageUrl.trim().ifEmpty { found.info.imageUrl.orEmpty() }
        val image = imageUrl.takeIf { it.isNotEmpty() }?.let { address ->
            runCatching {
                art.save(http.image(HttpRequest(UrlPolicy.document(address, form.allowHttp))))
            }.getOrNull()
        }
        val id = libraryMutex.withLock {
            val inserted = dao.upsertRepository(
                RepositoryEntity(
                    id = form.id,
                    name = form.name.trim().ifEmpty { found.info.name ?: hostOf(found.url) },
                    description = form.description.trim().ifEmpty { found.info.description.orEmpty() },
                    owner = form.owner.trim().ifEmpty { found.info.owner.orEmpty() },
                    url = found.url,
                    username = if (found.auth == AuthMethod.PASSWORD) config.username else "",
                    authType = found.auth.name,
                    secret = if (found.auth == AuthMethod.NONE) "" else SecretBox.seal(config.secret),
                    allowHttp = form.allowHttp,
                    enabled = true,
                    lastSyncAt = null,
                    lastError = null,
                    type = found.factory.type,
                    priority = form.priority.coerceIn(1, 9),
                    imagePath = image ?: old?.imagePath,
                    capabilities = found.capabilities.joinToString(",") { it.name },
                    version = found.info.version,
                    originalUrl = form.url.trim().take(2048),
                    identifier = found.info.identifier ?: found.url,
                ),
            )
            if (form.id == 0L) inserted else form.id
        }
        sync(id)
        null
    }

    private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url

    /** Guarda el índice (se revisa cada día) y agrega sus repositorios. Devuelve null o el duplicado. */
    suspend fun addIndex(form: RepositoryForm, found: Analysis.Index): Analysis.Duplicate? = withContext(Dispatchers.IO) {
        dao.repositories().firstOrNull { it.id != form.id && UrlPolicy.key(it.url) == UrlPolicy.key(found.url) }
            ?.let { return@withContext Analysis.Duplicate(it.name) }
        val old = if (form.id != 0L) dao.repository(form.id) else null
        val config = configOf(form)
        val inserted = dao.upsertRepository(
            RepositoryEntity(
                id = form.id,
                name = form.name.trim().ifEmpty { hostOf(found.url) },
                description = form.description.trim(),
                owner = form.owner.trim(),
                url = found.url,
                username = if (found.auth == AuthMethod.PASSWORD) config.username else "",
                authType = found.auth.name,
                secret = if (found.auth == AuthMethod.NONE) "" else SecretBox.seal(config.secret),
                allowHttp = form.allowHttp,
                enabled = true,
                lastSyncAt = null,
                lastError = null,
                type = found.factory.type,
                priority = form.priority.coerceIn(1, 9),
                capabilities = Capability.INDEX.name,
                revision = old?.revision,
                originalUrl = form.url.trim().take(2048),
                identifier = found.url,
            ),
        )
        synchronize(if (form.id == 0L) inserted else form.id, force = true)
        null
    }

    /** Todos los repositorios, sin credenciales. */
    suspend fun export(): String = withContext(Dispatchers.IO) {
        ConfigImport.write(
            dao.repositories().map {
                ImportedRepository(it.url, it.type, it.name, it.owner, it.description, it.priority)
            },
        )
    }

    /** Las entradas importadas quedan desactivadas hasta que el usuario las pruebe y guarde. */
    suspend fun import(text: String): Int = addEntries(ConfigImport.parse(text))

    /** Los repositorios de un índice. */
    suspend fun addEntries(entries: List<ImportedRepository>): Int = withContext(Dispatchers.IO) {
        val known = dao.repositories().mapTo(HashSet()) { UrlPolicy.key(it.url) }
        entries.filter { known.add(UrlPolicy.key(it.url)) }.onEach { entry ->
            val factory = registry.factory(entry.type)
            dao.upsertRepository(
                RepositoryEntity(
                    id = 0, name = entry.name, description = entry.description, owner = entry.owner,
                    url = entry.url, username = "", authType = AuthMethod.NONE.name, secret = "",
                    allowHttp = false, enabled = false, lastSyncAt = null, lastError = null,
                    type = factory?.type.orEmpty(), priority = entry.priority,
                    originalUrl = entry.url, identifier = entry.url,
                ),
            )
        }.size
    }

    fun setEnabled(id: Long, enabled: Boolean) {
        scope.launch {
            val repository = dao.repository(id) ?: return@launch
            dao.upsertRepository(repository.copy(enabled = enabled))
            if (enabled) sync(id)
        }
    }

    fun delete(id: Long) {
        scope.launch {
            libraryMutex.withLock {
                val folder = folderOf(id)
                dao.queue().filter { it.trackId.startsWith("$folder:") }.forEach { discardTask(it.trackId) }
                dao.downloads().filter { it.trackId.startsWith("$folder:") }.forEach { forget(it) }
                dao.deleteTracksOfFolder(folder)
                dao.deleteRepository(id)
                art.clean(dao)
            }
        }
    }

    // ---- sincronización ----

    fun sync(id: Long, force: Boolean = true) {
        scope.launch { synchronize(id, force) }
    }

    suspend fun syncAll() = withContext(Dispatchers.IO) {
        dao.repositories().filter { it.enabled }.forEach { synchronize(it.id, force = false) }
    }

    /** Al abrir la app: sincroniza lo atrasado o con error y comprueba que el resto responda. */
    fun refresh() {
        scope.launch {
            val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            dao.repositories().filter { it.enabled }.forEach { repository ->
                if ((repository.lastSyncAt ?: 0) < dayAgo || repository.lastError != null) {
                    synchronize(repository.id, force = false)
                } else {
                    val problem = attempt { open(repository).connect() }
                    if (problem != null) {
                        dao.repository(repository.id)?.let { dao.upsertRepository(it.copy(lastError = problem.name)) }
                    }
                }
            }
        }
    }

    private suspend fun synchronize(id: Long, force: Boolean) {
        if (id in busy.getAndUpdate { it + id }) return
        try {
            val repository = identified(dao.repository(id) ?: return) ?: return
            var capabilities = repository.capabilities
            var revision = repository.revision
            var version = repository.version
            val problem = attempt {
                val source = open(repository)
                version = source.connect().version
                val supported = source.capabilities()
                capabilities = supported.joinToString(",") { it.name }
                if (source is IndexSource) {
                    revision = addNew(repository.revision, source.entries())
                    return@attempt
                }
                val latest = (source as? ChangeAwareSource)?.revision()
                val unchanged = !force && latest != null && latest == repository.revision &&
                    repository.lastSyncAt != null
                if (!unchanged) libraryMutex.withLock { replaceCatalog(repository, source) }
                revision = latest
            }
            // Si falla se conserva lo que ya se había sincronizado.
            val current = dao.repository(id) ?: return
            dao.upsertRepository(
                current.copy(
                    lastError = problem?.name,
                    lastSyncAt = if (problem == null) System.currentTimeMillis() else current.lastSyncAt,
                    capabilities = capabilities,
                    revision = if (problem == null) revision else current.revision,
                    version = version,
                ),
            )
        } finally {
            busy.update { it - id }
        }
    }

    /**
     * Agrega (desactivadas) las entradas que el índice no había anunciado antes, así lo que el usuario
     * borró no vuelve. Devuelve la lista de ya vistas.
     */
    private suspend fun addNew(seen: String?, entries: List<ImportedRepository>): String {
        val known = LinkedHashSet(seen.orEmpty().split('\n').filter { it.isNotEmpty() })
        val fresh = entries.filter { Documents.stableId(UrlPolicy.key(it.url)) !in known }
        addEntries(fresh)
        fresh.forEach { known.add(Documents.stableId(UrlPolicy.key(it.url))) }
        return known.toList().takeLast(MAX_SEEN).joinToString("\n")
    }

    /** Lo importado sin tipo se identifica al activarlo (sin enviar credenciales). */
    private suspend fun identified(repository: RepositoryEntity): RepositoryEntity? {
        if (repository.type.isNotEmpty()) return repository
        val found = runCatching {
            Analyzer(registry, http).analyze(SourceConfig(repository.url, allowHttp = repository.allowHttp))
        }.getOrNull()
        val updated = when (found) {
            is Analysis.Found -> repository.copy(type = found.factory.type, url = found.url, lastError = null)
            is Analysis.Index -> repository.copy(type = found.factory.type, url = found.url, lastError = null)
            else -> {
                val problem = if (found is Analysis.NeedsAuth) Problem.WRONG_CREDENTIALS else Problem.NOT_RECOGNIZED
                dao.upsertRepository(repository.copy(lastError = problem.name))
                return null
            }
        }
        dao.upsertRepository(updated)
        return updated
    }

    private suspend fun replaceCatalog(repository: RepositoryEntity, source: CatalogSource) {
        // Pudo borrarse mientras esperaba el turno.
        if (dao.repository(repository.id) == null) return
        val folder = folderOf(repository.id)
        val found = LinkedHashMap<String, RemoteTrack>()
        // Una fuente solo de metadatos no aporta canciones reproducibles.
        if (source is StreamingSource) {
            var page: String? = null
            val visited = HashSet<String?>()
            do {
                if (!visited.add(page) || visited.size > MAX_PAGES) break
                val result = source.catalog(page)
                result.tracks.forEach { found[it.id] = it }
                if (found.size > MAX_TRACKS) throw SourceException(Problem.TOO_LARGE)
                page = result.next
            } while (page != null)
        }
        val known = dao.tracksOfFolder(folder).associateBy { it.id }
        val covers = HashMap<String, String?>()
        val now = System.currentTimeMillis()
        val tracks = found.values.map { remote ->
            val old = known["$folder:${remote.id}"]
            val cover = old?.artPath ?: remote.artworkRef?.takeIf { source is ArtworkSource }?.let { ref ->
                if (ref !in covers && covers.size < MAX_COVERS) {
                    covers[ref] = runCatching { art.save((source as ArtworkSource).artwork(ref)) }.getOrNull()
                }
                covers[ref]
            }
            remote.toEntity(repository.id, cover, old?.addedAt ?: now)
        }
        tracks.chunked(200).forEach { dao.upsertTracks(it) }
        val present = tracks.mapTo(HashSet()) { it.id }
        val gone = known.keys.filter { it !in present }
        gone.chunked(500).forEach { dao.deleteTracks(it) }
        val removed = gone.toHashSet()
        dao.queue().filter { it.trackId in removed }.forEach { discardTask(it.trackId) }
        dao.downloads().filter { it.trackId in removed }.forEach { forget(it) }
    }

    private fun RemoteTrack.toEntity(repositoryId: Long, cover: String?, addedAt: Long) = TrackEntity(
        id = "${folderOf(repositoryId)}:$id",
        // Sin credenciales: la dirección real se arma al reproducir.
        uri = "sonora://$repositoryId/" + URLEncoder.encode(id, "UTF-8").replace("+", "%20"),
        folderUri = folderOf(repositoryId),
        directoryId = albumId.orEmpty(),
        fileName = "$title.${quality.format}",
        title = title,
        artist = artist,
        albumArtist = albumArtist,
        album = album,
        trackNumber = trackNumber,
        discNumber = discNumber,
        year = year,
        durationMs = durationMs,
        sizeBytes = quality.sizeBytes ?: 0,
        modifiedAt = 0,
        addedAt = addedAt,
        artPath = cover,
        genre = genre,
        sampleRate = quality.sampleRate,
        bitDepth = quality.bitDepth,
        locator = locator,
        bitrate = quality.bitrateKbps,
        downloadable = downloadable,
        license = license,
    )

    // ---- reproducción y descargas ----

    /** Para el hilo de carga del reproductor. Una copia descargada funciona sin conexión. */
    fun resolve(repositoryId: Long, songId: String): MediaRequest {
        val trackId = "${folderOf(repositoryId)}:$songId"
        val local = dao.downloadBlocking(trackId)?.let { File(it.path) }
        if (local != null && local.isFile) return MediaRequest(local.toURI().toString())
        val repository = dao.repositoryBlocking(repositoryId)
        if (repository == null || !repository.enabled) throw SourceException(Problem.UNREACHABLE)
        val source = open(repository) as? StreamingSource ?: throw SourceException(Problem.FORBIDDEN)
        return source.stream(TrackRef(songId, dao.trackBlocking(trackId)?.locator))
    }

    /** Audio remoto con las reglas del repositorio: permiso de HTTP y redirecciones validadas. */
    fun audio(repositoryId: Long, request: MediaRequest, position: Long, length: Long): AudioStream =
        http.audio(request, dao.repositoryBlocking(repositoryId)?.allowHttp == true, position, length)

    // ---- cola de descargas ----

    /** Cuántas descargas se hacen a la vez. */
    var downloadLimit: Int
        get() = preferences.getInt("download_limit", DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)
        set(value) = preferences.edit().putInt("download_limit", value.coerceIn(1, MAX_LIMIT)).apply()

    fun download(trackId: String) = downloadAll(listOf(trackId))

    /** Pone en la cola lo que aún no está descargado; lo pausado o fallido vuelve a intentarse. */
    fun downloadAll(trackIds: List<String>) {
        if (trackIds.isEmpty()) return
        scope.launch {
            val done = dao.downloads().mapTo(HashSet()) { it.trackId }
            val wanted = trackIds.filter { it !in done }
            val now = System.currentTimeMillis()
            dao.addTasks(wanted.mapIndexed { index, id -> DownloadTaskEntity(id, QUEUED, createdAt = now + index) })
            wanted.chunked(500).forEach { dao.resumeTasks(it) }
            DownloadWorker.start(appContext)
        }
    }

    fun pauseDownloads(trackIds: List<String>) {
        scope.launch { trackIds.chunked(500).forEach { dao.pauseTasks(it) } }
    }

    /** Continúa las pausadas y reintenta las fallidas. */
    fun resumeDownloads(trackIds: List<String>) {
        scope.launch {
            trackIds.chunked(500).forEach { dao.resumeTasks(it) }
            DownloadWorker.start(appContext)
        }
    }

    fun cancelDownloads(trackIds: List<String>) {
        scope.launch { libraryMutex.withLock { trackIds.forEach { discardTask(it) } } }
    }

    /** Cancela lo pendiente o borra el archivo ya descargado. */
    fun removeDownload(trackId: String) {
        scope.launch {
            libraryMutex.withLock {
                discardTask(trackId)
                dao.downloads().firstOrNull { it.trackId == trackId }?.let { forget(it) }
            }
        }
    }

    internal suspend fun interruptedDownloads() = dao.requeueInterrupted()

    internal suspend fun queuedDownloads(): List<DownloadTaskEntity> = dao.queue().filter { it.status == QUEUED }

    /** Solo lo llama [DownloadWorker]. */
    internal suspend fun runDownload(trackId: String) {
        if (dao.startTask(trackId) == 0) return
        try {
            performDownload(trackId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val problem = (e as? SourceException)?.problem ?: Problem.SERVER_ERROR
            val attempts = (dao.task(trackId)?.attempts ?: 0) + 1
            if (problem == Problem.UNREACHABLE && attempts < MAX_ATTEMPTS) {
                delay(RETRY_DELAY_MS * attempts)
                dao.stopTask(trackId, QUEUED, problem.name, attempts)
            } else {
                dao.stopTask(trackId, FAILED, problem.name, attempts)
            }
        }
    }

    private suspend fun performDownload(trackId: String) = withContext(Dispatchers.IO) {
        val task = dao.task(trackId) ?: return@withContext
        val track = dao.tracksById(listOf(trackId)).firstOrNull() ?: throw SourceException(Problem.NOT_RECOGNIZED)
        val repositoryId = trackId.split(':')[1].toLong()
        val repository = dao.repository(repositoryId)?.takeIf { it.enabled }
            ?: throw SourceException(Problem.UNREACHABLE)
        val source = open(repository)
        source.connect()
        // Tienen que autorizarlo las dos cosas: la fuente para este usuario y la propia pista.
        if (!track.downloadable || Capability.DOWNLOAD !in source.capabilities()) {
            throw SourceException(Problem.FORBIDDEN)
        }
        val songId = trackId.removePrefix("${folderOf(repositoryId)}:")
        val request = (source as DownloadSource).download(TrackRef(songId, track.locator))
        val extension = track.fileName.substringAfterLast('.').filter { it.isLetterOrDigit() }.take(5)
        val partial = partialFile(trackId)
        val target = File(downloadDirectory(), "${fileKey(trackId)}.$extension")
        // Con credenciales no se siguen redirecciones.
        val redirect: ((String, String) -> String)? = if (repository.authType == AuthMethod.NONE.name) {
            { from, to -> UrlPolicy.child(from, to, repository.allowHttp) }
        } else {
            null
        }
        val job = coroutineContext.job
        var markTime = 0L
        var markBytes = 0L
        var speed = 0L
        var stopped = false
        val complete = http.transfer(
            request, partial, task.validator, redirect, MAX_DOWNLOAD,
            freeSpace = { downloadDirectory().usableSpace - SPARE_SPACE },
        ) { bytes, total, validator ->
            val now = System.nanoTime() / 1_000_000
            val first = markTime == 0L
            if (first || now - markTime >= PROGRESS_MS || bytes == total) {
                if (!first && now > markTime) speed = (bytes - markBytes) * 1000 / (now - markTime)
                markTime = now
                markBytes = bytes
                stopped = dao.taskProgressBlocking(trackId, bytes, total, speed, validator) == 0
            }
            !stopped && job.isActive
        }
        job.ensureActive()
        if (!complete) return@withContext
        libraryMutex.withLock {
            // Pudo cancelarse justo al terminar.
            if (dao.task(trackId) == null) {
                partial.delete()
            } else {
                if (!partial.renameTo(target)) throw SourceException(Problem.SERVER_ERROR)
                dao.upsertDownload(DownloadEntity(trackId, target.absolutePath, target.length(), System.currentTimeMillis()))
                dao.deleteTask(trackId)
            }
        }
    }

    private fun downloadDirectory() = File(appContext.filesDir, "downloads").apply { mkdirs() }

    private fun fileKey(trackId: String) = UUID.nameUUIDFromBytes(trackId.toByteArray()).toString()

    private fun partialFile(trackId: String) = File(downloadDirectory(), "${fileKey(trackId)}.part")

    private suspend fun discardTask(trackId: String) {
        dao.deleteTask(trackId)
        partialFile(trackId).delete()
    }

    private suspend fun forget(download: DownloadEntity) {
        File(download.path).delete()
        dao.deleteDownload(download.trackId)
    }

    // ---- respaldo ----

    /** Copia lo descargado, con carátulas y metadatos, a la carpeta que elija el usuario. */
    suspend fun exportDownloads(tree: Uri): ExportResult = withContext(Dispatchers.IO) {
        LibraryExport(appContext, dao).export(tree)
    }

    // ---- utilidades ----

    private fun open(repository: RepositoryEntity): CatalogSource {
        val factory = registry.factory(repository.type) ?: throw SourceException(Problem.NOT_RECOGNIZED)
        val auth = AuthMethod.valueOf(repository.authType)
        val secret = if (auth == AuthMethod.NONE) {
            ""
        } else {
            repository.secret.takeIf { it.isNotEmpty() }?.let(SecretBox::open)
                ?: throw SourceException(Problem.SECRET_MISSING)
        }
        return factory.create(
            SourceConfig(repository.url, repository.username, secret, auth, repository.allowHttp, deviceId),
            http,
        )
    }

    private inline fun attempt(block: () -> Unit): Problem? = try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceException) {
        e.problem
    } catch (e: Exception) {
        Problem.SERVER_ERROR
    }

    companion object {
        private const val MAX_PAGES = 500
        private const val MAX_TRACKS = 50_000
        private const val MAX_COVERS = 3_000
        private const val MAX_SEEN = 2_000
        private const val MAX_DOWNLOAD = 2L * 1024 * 1024 * 1024
        private const val SPARE_SPACE = 200L * 1024 * 1024
        private const val DEFAULT_LIMIT = 2
        const val MAX_LIMIT = 4
        private const val MAX_ATTEMPTS = 3
        private const val RETRY_DELAY_MS = 4_000L
        private const val PROGRESS_MS = 500L
        const val QUEUED = "QUEUED"
        const val RUNNING = "RUNNING"
        const val PAUSED = "PAUSED"
        const val FAILED = "FAILED"

        @Volatile
        private var instance: RepositoryManager? = null

        fun get(context: Context): RepositoryManager = instance ?: synchronized(this) {
            instance ?: RepositoryManager(context).also { instance = it }
        }
    }
}
