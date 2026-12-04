package app.sonora.media.scanner

import app.sonora.core.database.LibraryDao
import app.sonora.core.database.RepositoryEntity
import app.sonora.core.database.TrackEntity
import app.sonora.core.security.SecretBox
import app.sonora.provider.subsonic.AuthType
import app.sonora.provider.subsonic.Problem
import app.sonora.provider.subsonic.RemoteSong
import app.sonora.provider.subsonic.SubsonicClient
import app.sonora.provider.subsonic.SubsonicException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class RepositoryForm(
    val id: Long = 0,
    val name: String = "",
    val owner: String = "",
    val description: String = "",
    val url: String = "",
    val username: String = "",
    /** Vacío al editar significa conservar el guardado. */
    val secret: String = "",
    val authType: AuthType = AuthType.PASSWORD,
    val allowHttp: Boolean = false,
)

fun folderOf(repositoryId: Long) = "repo:$repositoryId"

/** Servidores propios o compartidos que hablan Subsonic. */
class RepositoryManager internal constructor(
    private val dao: LibraryDao,
    private val scanner: FolderScanner,
    private val mutex: Mutex,
    private val scope: CoroutineScope,
) {
    private val busy = MutableStateFlow<Set<Long>>(emptySet())

    val repositories: Flow<List<RepositoryEntity>> = dao.observeRepositories()
    val syncing: StateFlow<Set<Long>> = busy.asStateFlow()

    /** Devuelve null si el servidor responde y acepta las credenciales. */
    suspend fun test(form: RepositoryForm): Problem? = withContext(Dispatchers.IO) {
        attempt { client(form, secretFor(form)).ping() }
    }

    /** Solo guarda si la prueba de conexión sale bien. */
    suspend fun save(form: RepositoryForm): Problem? = withContext(Dispatchers.IO) {
        var id = form.id
        val problem = attempt {
            val secret = secretFor(form)
            client(form, secret).ping()
            val old = if (form.id != 0L) dao.repository(form.id) else null
            val entity = RepositoryEntity(
                id = form.id,
                name = form.name.trim().ifEmpty { form.url.trim() },
                description = form.description.trim(),
                owner = form.owner.trim(),
                url = SubsonicClient.normalizeAddress(form.url, form.allowHttp),
                username = form.username.trim(),
                authType = form.authType.name,
                secret = SecretBox.seal(secret),
                allowHttp = form.allowHttp,
                enabled = true,
                lastSyncAt = old?.lastSyncAt,
                lastError = null,
            )
            val inserted = dao.upsertRepository(entity)
            if (form.id == 0L) id = inserted
        }
        if (problem == null) sync(id)
        problem
    }

    fun sync(id: Long) {
        if (id in busy.value) return
        busy.value += id
        scope.launch {
            try {
                mutex.withLock { synchronize(id) }
            } finally {
                busy.value -= id
            }
        }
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
            mutex.withLock {
                dao.deleteTracksOfFolder(folderOf(id))
                dao.deleteRepository(id)
                scanner.deleteUnusedArt(dao.tracks().mapNotNullTo(mutableSetOf()) { it.artPath })
            }
        }
    }

    /** Al abrir la app: comprueba disponibilidad y sincroniza lo que tenga más de un día. */
    internal fun refresh(all: List<RepositoryEntity>) {
        val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        all.filter { it.enabled }.forEach { repository ->
            if ((repository.lastSyncAt ?: 0) < dayAgo || repository.lastError != null) {
                sync(repository.id)
            } else {
                scope.launch {
                    val problem = attempt { client(repository).ping() }
                    if (problem != null) {
                        dao.repository(repository.id)?.let { dao.upsertRepository(it.copy(lastError = problem.name)) }
                    }
                }
            }
        }
    }

    private suspend fun synchronize(id: Long) {
        val repository = dao.repository(id) ?: return
        val folder = folderOf(id)
        val problem = attempt {
            val client = client(repository)
            val songs = client.songs()
            val known = dao.tracks().filter { it.folderUri == folder }.associateBy { it.id }
            val covers = mutableMapOf<String, String?>()
            val now = System.currentTimeMillis()
            val tracks = songs.map { song ->
                val old = known["$folder:${song.id}"]
                val art = old?.artPath ?: song.coverArt?.let { cover ->
                    covers.getOrPut(cover) {
                        runCatching { scanner.saveArt(client.coverArt(cover)) }.getOrNull()
                    }
                }
                song.toTrack(id, art, old?.addedAt ?: now)
            }
            tracks.chunked(200).forEach { dao.upsertTracks(it) }
            val present = tracks.mapTo(mutableSetOf()) { it.id }
            known.keys.filter { it !in present }.chunked(500).forEach { dao.deleteTracks(it) }
        }
        // Si falla se conserva lo que ya se había sincronizado.
        val current = dao.repository(id) ?: return
        dao.upsertRepository(
            current.copy(
                lastError = problem?.name,
                lastSyncAt = if (problem == null) System.currentTimeMillis() else current.lastSyncAt,
            ),
        )
    }

    private suspend fun secretFor(form: RepositoryForm): String {
        if (form.secret.isNotEmpty()) return form.secret
        val old = (if (form.id != 0L) dao.repository(form.id) else null)
            ?: throw SubsonicException(Problem.SECRET_MISSING)
        // La contraseña guardada nunca se envía a una dirección distinta sin volver a escribirla.
        if (SubsonicClient.normalizeAddress(form.url, form.allowHttp) != old.url) {
            throw SubsonicException(Problem.SECRET_MISSING)
        }
        return SecretBox.open(old.secret) ?: throw SubsonicException(Problem.SECRET_MISSING)
    }

    private fun client(form: RepositoryForm, secret: String) =
        SubsonicClient(form.url, form.username.trim(), secret, form.authType, form.allowHttp)

    private fun client(repository: RepositoryEntity) = SubsonicClient(
        repository.url,
        repository.username,
        SecretBox.open(repository.secret) ?: throw SubsonicException(Problem.SECRET_MISSING),
        AuthType.valueOf(repository.authType),
        repository.allowHttp,
    )

    private inline fun attempt(block: () -> Unit): Problem? = try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: SubsonicException) {
        e.problem
    } catch (e: Exception) {
        Problem.SERVER_ERROR
    }

    private fun RemoteSong.toTrack(repositoryId: Long, art: String?, addedAt: Long) = TrackEntity(
        id = "${folderOf(repositoryId)}:$id",
        // Sin credenciales: la dirección real se arma al reproducir.
        uri = "sonora://$repositoryId/" + URLEncoder.encode(id, "UTF-8").replace("+", "%20"),
        folderUri = folderOf(repositoryId),
        directoryId = albumId.orEmpty(),
        fileName = "$title.$suffix",
        title = title,
        artist = artist,
        albumArtist = albumArtist,
        album = album,
        trackNumber = track,
        discNumber = disc,
        year = year,
        durationMs = durationSeconds?.let { it * 1000L },
        sizeBytes = sizeBytes,
        modifiedAt = 0,
        addedAt = addedAt,
        artPath = art,
        genre = genre,
        sampleRate = sampleRate,
        bitDepth = bitDepth,
    )
}
