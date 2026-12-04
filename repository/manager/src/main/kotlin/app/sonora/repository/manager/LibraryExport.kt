package app.sonora.repository.manager

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.sonora.core.database.LibraryDao
import app.sonora.core.database.TrackEntity
import app.sonora.repository.api.safeName
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

data class ExportResult(val copied: Int, val skipped: Int, val failed: Int)

private class Child(val uri: Uri, val size: Long)

/**
 * Respaldo en una carpeta del usuario: `SONORA/Artista/Álbum/canción.ext`, la carátula del álbum y
 * `sonora-biblioteca.json` con los metadatos. Copia los archivos tal cual y no incluye direcciones ni credenciales.
 */
internal class LibraryExport(private val context: Context, private val dao: LibraryDao) {
    private val resolver = context.contentResolver
    private val listings = HashMap<Uri, HashMap<String, Child>>()

    suspend fun export(tree: Uri): ExportResult {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val base = folder(root, "SONORA")
        val tracks = dao.tracks().associateBy { it.id }
        val favorites = dao.observeFavorites().first().toHashSet()
        val playlists = dao.observePlaylists().first()
        val entries = dao.observePlaylistEntries().first()
        val repositories = dao.repositories().associate { it.id to it.name }
        val paths = HashMap<String, String>()
        val used = HashSet<String>()
        val songs = JSONArray()
        var copied = 0
        var skipped = 0
        var failed = 0
        for (download in dao.downloads()) {
            val track = tracks[download.trackId]
            val source = File(download.path)
            if (track == null || !source.isFile) {
                failed++
                continue
            }
            try {
                val artist = safeName(track.albumArtist ?: track.artist ?: "Artista desconocido")
                val album = safeName(track.album ?: "Sin álbum")
                val directory = folder(folder(base, artist), album)
                val name = uniqueName(used, "$artist/$album", track, source.extension)
                if (write(directory, name, source.length()) { source.inputStream() }) copied++ else skipped++
                track.artPath?.let(::File)?.takeIf { it.isFile }?.let { cover ->
                    write(directory, "cover.${imageExtension(cover)}", cover.length()) { cover.inputStream() }
                }
                paths[track.id] = "$artist/$album/$name"
                songs.put(metadata(track, "$artist/$album/$name", track.id in favorites, repositories))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
            }
        }
        val lists = JSONArray()
        playlists.forEach { list ->
            val files = entries.filter { it.playlistId == list.id }.mapNotNull { paths[it.trackId] }
            if (files.isNotEmpty()) lists.put(JSONObject().put("name", list.name).put("files", JSONArray(files)))
        }
        val index = JSONObject().put("songs", songs).put("playlists", lists).toString(2).toByteArray()
        write(base, "sonora-biblioteca.json", -1) { index.inputStream() }
        return ExportResult(copied, skipped, failed)
    }

    private fun metadata(track: TrackEntity, file: String, favorite: Boolean, repositories: Map<Long, String>) =
        JSONObject()
            .put("file", file)
            .put("title", track.title)
            .putOpt("artist", track.artist)
            .putOpt("albumArtist", track.albumArtist)
            .putOpt("album", track.album)
            .putOpt("track", track.trackNumber)
            .putOpt("disc", track.discNumber)
            .putOpt("year", track.year)
            .putOpt("genre", track.genre)
            .putOpt("durationMs", track.durationMs)
            .putOpt("license", track.license)
            .putOpt("source", track.folderUri.removePrefix("repo:").toLongOrNull()?.let(repositories::get))
            .put("favorite", favorite)

    private fun uniqueName(used: MutableSet<String>, directory: String, track: TrackEntity, extension: String): String {
        val number = track.trackNumber?.let { "%02d ".format(it) }.orEmpty()
        val title = safeName(number + track.title)
        var name = "$title.$extension"
        var copy = 2
        while (!used.add("$directory/$name".lowercase())) name = "$title (${copy++}).$extension"
        return name
    }

    private fun children(parent: Uri): HashMap<String, Child> = listings.getOrPut(parent) {
        val found = HashMap<String, Child>()
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        resolver.query(query, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val uri = DocumentsContract.buildDocumentUriUsingTree(parent, cursor.getString(0))
                found[cursor.getString(1)] = Child(uri, cursor.getLong(2))
            }
        }
        found
    }

    private fun create(parent: Uri, mime: String, name: String): Uri =
        DocumentsContract.createDocument(resolver, parent, mime, name) ?: error("No se pudo crear $name")

    private fun folder(parent: Uri, name: String): Uri = children(parent)[name]?.uri
        ?: create(parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            .also { children(parent)[name] = Child(it, 0) }

    /** False si ya había un archivo con ese nombre y tamaño. Con [size] -1 siempre se reescribe. */
    private fun write(parent: Uri, name: String, size: Long, open: () -> java.io.InputStream): Boolean {
        val existing = children(parent)[name]
        if (existing != null && existing.size == size) return false
        // octet-stream: así el proveedor no cambia ni añade extensiones.
        val target = existing?.uri ?: create(parent, "application/octet-stream", name)
        val output = resolver.openOutputStream(target, "wt") ?: error("No se pudo escribir $name")
        output.use { out -> open().use { it.copyTo(out) } }
        children(parent)[name] = Child(target, size)
        return true
    }

    private fun imageExtension(file: File): String {
        val head = file.inputStream().use { input -> ByteArray(4).also { input.read(it) } }
        return when (head[0].toInt() and 0xff) {
            0x89 -> "png"
            0x47 -> "gif"
            0x52 -> "webp"
            else -> "jpg"
        }
    }
}
