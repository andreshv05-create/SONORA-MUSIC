package app.sonora.repository.files

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.sonora.core.security.SecretBox
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.safeName
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Un archivo pendiente de la cola. */
internal data class Pending(val repositoryId: String, val path: String)

/** Administrador de repositorios de archivos: analizar, descargar, extraer y exportar. Nada se ejecuta ni se instala. */
class FileRepositories private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val store = FileStore(File(appContext.filesDir, "file-repositories"))
    private val http = HttpClient()
    private val analyzer = RepositoryAnalyzer(http)
    private val downloader = FileDownloader(http)
    private val state = MutableStateFlow(store.all())

    val repositories: StateFlow<List<FileRepository>> = state.asStateFlow()

    internal val limit: Int
        get() = appContext.getSharedPreferences("repositories", Context.MODE_PRIVATE).getInt("download_limit", 2).coerceIn(1, 4)

    private fun changed() {
        state.value = store.all()
    }

    private fun change(id: String, persist: Boolean = true, block: (FileRepository) -> FileRepository) {
        store.update(id, persist, block)
        changed()
    }

    private fun changeFile(id: String, path: String, persist: Boolean = true, block: (RemoteFile) -> RemoteFile) =
        change(id, persist) { repository ->
            repository.copy(files = repository.files.map { if (it.path == path) block(it) else it })
        }

    private fun record(id: String, text: String) = change(id) {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
        it.copy(history = (listOf("$time · $text") + it.history).take(100))
    }

    /** Analiza la dirección y guarda la lista de archivos. Repetir la misma dirección la actualiza. */
    suspend fun analyze(address: String, token: String, allowHttp: Boolean): String = withContext(Dispatchers.IO) {
        val old = store.all().firstOrNull { it.url == address.trim() }
        val secret = token.trim().ifEmpty { old?.let(::tokenOf).orEmpty() }
        val found = analyzer.analyze(address, secret, allowHttp)
        val previous = old ?: store.all().firstOrNull { it.url == found.url }
        val id = previous?.id ?: UUID.randomUUID().toString()
        val known = previous?.files?.associateBy { it.path }.orEmpty()
        val files = found.files.map { file ->
            val before = known[file.path]
            val unchanged = before != null && before.url == file.url && before.gitSha == file.gitSha
            if (unchanged && file.status != FileStatus.EXCLUDED) before!! else file
        }
        store.save(
            found.copy(
                id = id,
                secret = if (secret.isEmpty()) "" else SecretBox.seal(secret),
                addedAt = previous?.addedAt ?: System.currentTimeMillis(),
                history = previous?.history.orEmpty(),
                files = files,
            ),
        )
        record(id, "Analizado: ${files.size} archivos")
        id
    }

    /** Pone en la cola los archivos indicados (o todos los disponibles). Los excluidos nunca entran. */
    fun download(id: String, paths: List<String>? = null) {
        val wanted = paths?.toHashSet()
        change(id) { repository ->
            repository.copy(
                files = repository.files.map {
                    val selected = wanted == null || it.path in wanted
                    if (selected && (it.status == FileStatus.AVAILABLE || it.status == FileStatus.FAILED)) {
                        it.copy(status = FileStatus.QUEUED, error = null)
                    } else {
                        it
                    }
                },
            )
        }
        FileWorker.start(appContext)
    }

    fun retryFailed(id: String) {
        val failed = store.get(id)?.files?.filter { it.status == FileStatus.FAILED }?.map { it.path } ?: return
        download(id, failed)
    }

    /** Detiene la cola de este repositorio; lo bajado a medias se continúa después. */
    fun cancel(id: String) {
        change(id) { repository ->
            repository.copy(
                files = repository.files.map {
                    if (it.status == FileStatus.QUEUED || it.status == FileStatus.DOWNLOADING) {
                        it.copy(status = FileStatus.AVAILABLE)
                    } else {
                        it
                    }
                },
            )
        }
        record(id, "Descarga cancelada")
    }

    fun delete(id: String) {
        store.delete(id)
        changed()
    }

    suspend fun extract(id: String, path: String): ExtractResult = withContext(Dispatchers.IO) {
        val archive = SafePath.inside(store.files(id), path) ?: throw UnsafeArchive("Ruta no permitida")
        val target = SafePath.inside(store.extracted(id), path) ?: throw UnsafeArchive("Ruta no permitida")
        if (store.extracted(id).walk().sumOf { if (it.isFile) it.length() else 0 } > MAX_TOTAL) {
            throw UnsafeArchive("Se alcanzó el límite de almacenamiento")
        }
        val room = (appContext.filesDir.usableSpace - FileDownloader.SPARE).coerceIn(0, 2L * 1024 * 1024 * 1024)
        val result = Zip.extract(archive, target, maxBytes = room)
        record(id, "Extraído $path: ${result.files} archivos")
        result
    }

    // ---- cola ----

    internal fun interrupted() {
        store.all().forEach { repository ->
            if (repository.files.any { it.status == FileStatus.DOWNLOADING }) {
                change(repository.id) { current ->
                    current.copy(files = current.files.map {
                        if (it.status == FileStatus.DOWNLOADING) it.copy(status = FileStatus.QUEUED) else it
                    })
                }
            }
        }
    }

    internal fun pending(): List<Pending> = store.all().flatMap { repository ->
        repository.files.filter { it.status == FileStatus.QUEUED }.map { Pending(repository.id, it.path) }
    }

    private fun current(item: Pending): RemoteFile? = store.get(item.repositoryId)?.files?.firstOrNull { it.path == item.path }

    private fun tokenOf(repository: FileRepository): String =
        if (repository.secret.isEmpty()) "" else SecretBox.open(repository.secret) ?: throw SourceException(Problem.SECRET_MISSING)

    /** Un error queda en su archivo; los demás siguen. */
    internal suspend fun run(item: Pending) = withContext(Dispatchers.IO) {
        val repository = store.get(item.repositoryId) ?: return@withContext
        val file = current(item)?.takeIf { it.status == FileStatus.QUEUED } ?: return@withContext
        changeFile(repository.id, file.path) { it.copy(status = FileStatus.DOWNLOADING) }
        val context = currentCoroutineContext()
        try {
            val used = File(appContext.filesDir, "file-repositories").walk().sumOf { if (it.isFile) it.length() else 0 }
            if (used + maxOf(file.size, 0) > MAX_TOTAL) throw SourceException(Problem.TOO_LARGE)
            var shown = 0L
            val done = downloader.download(repository, file, store.files(repository.id), tokenOf(repository)) { bytes, validator ->
                val now = System.nanoTime() / 1_000_000
                if (shown == 0L || now - shown >= 500) {
                    shown = now
                    // El validador se guarda en disco una vez; el avance solo se muestra.
                    changeFile(repository.id, file.path, persist = current(item)?.validator != validator) {
                        if (it.status == FileStatus.DOWNLOADING) it.copy(bytes = bytes, validator = validator) else it
                    }
                }
                context.isActive && current(item)?.status == FileStatus.DOWNLOADING
            }
            context.ensureActive()
            if (done != null && current(item) != null) {
                changeFile(repository.id, file.path) { done }
                record(repository.id, "Descargado ${file.path}" + if (done.verified) " (hash comprobado)" else "")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = when {
                e is HashMismatch -> HASH
                e is SourceException -> e.problem.name
                else -> Problem.SERVER_ERROR.name
            }
            changeFile(repository.id, file.path) { it.copy(status = FileStatus.FAILED, error = reason) }
            record(repository.id, "Falló ${file.path}: $reason")
        }
    }

    // ---- exportar ----

    /** Copia lo descargado y lo extraído a la carpeta elegida. Devuelve cuántos archivos copió. */
    suspend fun export(id: String, tree: Uri): Int = withContext(Dispatchers.IO) {
        val repository = store.get(id) ?: return@withContext 0
        val resolver = appContext.contentResolver
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        fun create(parent: Uri, mime: String, name: String): Uri =
            DocumentsContract.createDocument(resolver, parent, mime, name) ?: error("No se pudo crear $name")
        var count = 0
        fun copy(source: File, parent: Uri) {
            if (source.isDirectory) {
                val folder = create(parent, DocumentsContract.Document.MIME_TYPE_DIR, source.name)
                source.listFiles().orEmpty().forEach { copy(it, folder) }
            } else if (!source.name.endsWith(".part")) {
                val target = create(parent, "application/octet-stream", source.name)
                resolver.openOutputStream(target, "wt")!!.use { out -> source.inputStream().use { it.copyTo(out) } }
                count++
            }
        }
        // Siempre una carpeta nueva: no se pisa nada de lo que ya hay.
        val folder = create(root, DocumentsContract.Document.MIME_TYPE_DIR, "SONORA ${safeName(repository.name)}")
        store.files(id).listFiles().orEmpty().forEach { copy(it, folder) }
        val extracted = store.extracted(id)
        if (extracted.isDirectory) copy(extracted, folder)
        record(id, "Exportados $count archivos")
        count
    }

    companion object {
        const val HASH = "HASH"
        private const val MAX_TOTAL = 5L * 1024 * 1024 * 1024

        @Volatile
        private var instance: FileRepositories? = null

        fun get(context: Context): FileRepositories = instance ?: synchronized(this) {
            instance ?: FileRepositories(context).also { instance = it }
        }
    }
}
