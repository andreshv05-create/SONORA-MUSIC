package app.sonora.repository.files

import java.io.File
import org.json.JSONObject

/**
 * Un directorio por repositorio: `estado.json` (lista, progreso e historial) y `archivos/`.
 * Aislados entre sí: borrar o dañar uno no toca los demás.
 */
class FileStore(private val base: File) {
    private val cache = LinkedHashMap<String, FileRepository>()

    init {
        base.mkdirs()
        base.listFiles().orEmpty().forEach { directory ->
            val state = File(directory, STATE)
            if (state.isFile) {
                runCatching { FileRepository.fromJson(JSONObject(state.readText())) }.getOrNull()
                    ?.let { cache[it.id] = it }
            }
        }
    }

    @Synchronized
    fun all(): List<FileRepository> = cache.values.sortedBy { it.addedAt }

    @Synchronized
    fun get(id: String): FileRepository? = cache[id]

    fun files(id: String): File = File(File(base, id), "archivos")

    fun extracted(id: String): File = File(File(base, id), "extraidos")

    /** Escribe primero aparte para no dejar el estado a medias. */
    @Synchronized
    fun save(repository: FileRepository, persist: Boolean = true) {
        cache[repository.id] = repository
        if (!persist) return
        val directory = File(base, repository.id).apply { mkdirs() }
        val temporary = File(directory, "$STATE.tmp")
        temporary.writeText(repository.toJson().toString())
        temporary.renameTo(File(directory, STATE))
    }

    /** Null si el repositorio ya no existe. */
    @Synchronized
    fun update(id: String, persist: Boolean = true, change: (FileRepository) -> FileRepository): FileRepository? {
        val current = cache[id] ?: return null
        return change(current).also { save(it, persist) }
    }

    @Synchronized
    fun delete(id: String) {
        cache.remove(id)
        File(base, id).deleteRecursively()
    }

    private companion object {
        const val STATE = "estado.json"
    }
}
