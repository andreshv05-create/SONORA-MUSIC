package app.sonora.core.database

import android.content.Context
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex

/** Serializa los cambios grandes de la biblioteca (escaneo y sincronización). */
val libraryMutex = Mutex()

/** Carátulas y logotipos, nombrados por su contenido. */
class ArtCache(context: Context) {
    private val directory = File(context.filesDir, "art")

    fun save(bytes: ByteArray): String? = runCatching {
        directory.mkdirs()
        val name = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
        val target = File(directory, name)
        if (!target.exists() || target.length() != bytes.size.toLong()) target.writeBytes(bytes)
        target.absolutePath
    }.getOrNull()

    /** Llamar con [libraryMutex] tomado. */
    suspend fun clean(dao: LibraryDao) {
        val used = HashSet<String>()
        dao.tracks().mapNotNullTo(used) { it.artPath }
        dao.repositories().mapNotNullTo(used) { it.imagePath }
        directory.listFiles()?.filter { it.absolutePath !in used }?.forEach { it.delete() }
    }
}
