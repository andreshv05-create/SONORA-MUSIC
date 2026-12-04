package app.sonora.media.scanner

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import app.sonora.core.database.TrackEntity
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** Archivo de audio encontrado en una carpeta, antes de leer sus etiquetas. */
internal data class FoundFile(
    val id: String,
    val uri: Uri,
    val directoryId: String,
    val name: String,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val folderCover: Uri?,
)

/** Recorre una carpeta del Storage Access Framework y lee metadatos. */
internal class FolderScanner(private val context: Context) {
    private val artDirectory = File(context.filesDir, "art")

    private data class Child(val documentId: String, val name: String, val mime: String, val size: Long, val modified: Long)

    /** Lanza excepción si alguna carpeta no se puede leer: así nunca se borra música por un fallo. */
    suspend fun listAudio(treeUri: Uri): List<FoundFile> {
        val found = mutableListOf<FoundFile>()
        val pending = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(treeUri)))
        val visited = mutableSetOf<String>()
        while (pending.isNotEmpty()) {
            coroutineContext.ensureActive()
            val directoryId = pending.removeFirst()
            if (!visited.add(directoryId)) continue
            val children = children(treeUri, directoryId)
            val cover = children.firstOrNull { AudioFiles.isCover(it.name) }
                ?.let { DocumentsContract.buildDocumentUriUsingTree(treeUri, it.documentId) }
            for (child in children) {
                when {
                    child.mime == Document.MIME_TYPE_DIR -> {
                        if (!child.name.startsWith(".")) pending.add(child.documentId)
                    }
                    AudioFiles.isAudio(child.name) -> found += FoundFile(
                        id = "${treeUri.authority}/${child.documentId}",
                        uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId),
                        directoryId = "${treeUri.authority}/$directoryId",
                        name = child.name,
                        sizeBytes = child.size,
                        modifiedAt = child.modified,
                        folderCover = cover,
                    )
                }
            }
        }
        return found
    }

    private fun children(treeUri: Uri, directoryId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, directoryId)
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
        )
        val cursor = checkNotNull(context.contentResolver.query(uri, columns, null, null, null)) {
            "Carpeta no disponible"
        }
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    add(Child(it.getString(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getLong(3), it.getLong(4)))
                }
            }
        }
    }

    /** Si las etiquetas no se pueden leer, la pista se guarda con el nombre del archivo. */
    fun read(file: FoundFile, folderUri: String, addedAt: Long): Pair<TrackEntity, Boolean> {
        val retriever = MediaMetadataRetriever()
        var readable = true
        val tags = mutableMapOf<Int, String>()
        var picture: ByteArray? = null
        try {
            retriever.setDataSource(context, file.uri)
            for (key in KEYS) {
                if (key == BITS_KEY && Build.VERSION.SDK_INT < 31) continue
                retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { tags[key] = it }
            }
            picture = retriever.embeddedPicture
        } catch (e: RuntimeException) {
            readable = false
        } finally {
            runCatching { retriever.release() }
        }
        val art = picture?.let(::saveArt) ?: file.folderCover?.let { cover ->
            runCatching {
                context.contentResolver.openInputStream(cover)?.use { it.readBytes() }
            }.getOrNull()?.let(::saveArt)
        }
        val track = TrackEntity(
            id = file.id,
            uri = file.uri.toString(),
            folderUri = folderUri,
            directoryId = file.directoryId,
            fileName = file.name,
            title = tags[MediaMetadataRetriever.METADATA_KEY_TITLE] ?: AudioFiles.titleFromFileName(file.name),
            artist = tags[MediaMetadataRetriever.METADATA_KEY_ARTIST],
            albumArtist = tags[MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST],
            album = tags[MediaMetadataRetriever.METADATA_KEY_ALBUM],
            trackNumber = AudioFiles.parseNumber(tags[MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER]),
            discNumber = AudioFiles.parseNumber(tags[MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER]),
            year = AudioFiles.parseNumber(tags[MediaMetadataRetriever.METADATA_KEY_YEAR]),
            durationMs = tags[MediaMetadataRetriever.METADATA_KEY_DURATION]?.toLongOrNull(),
            sizeBytes = file.sizeBytes,
            modifiedAt = file.modifiedAt,
            addedAt = addedAt,
            artPath = art,
            genre = tags[MediaMetadataRetriever.METADATA_KEY_GENRE],
            sampleRate = sampleRate(file.uri),
            bitDepth = if (Build.VERSION.SDK_INT >= 31) {
                tags[MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE]?.toIntOrNull()
            } else {
                null
            },
        )
        return track to readable
    }

    private fun sampleRate(uri: Uri): Int? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount).firstNotNullOfOrNull { index ->
                val format = extractor.getTrackFormat(index)
                if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else null
            }
        } catch (e: Exception) {
            null
        } finally {
            extractor.release()
        }
    }

    internal fun saveArt(bytes: ByteArray): String? = runCatching {
        artDirectory.mkdirs()
        val target = File(artDirectory, LibraryIndex.sha1(bytes))
        if (!target.exists() || target.length() != bytes.size.toLong()) target.writeBytes(bytes)
        target.absolutePath
    }.getOrNull()

    fun deleteUnusedArt(used: Set<String>) {
        artDirectory.listFiles()?.filter { it.absolutePath !in used }?.forEach { it.delete() }
    }

    private companion object {
        val KEYS = intArrayOf(
            MediaMetadataRetriever.METADATA_KEY_TITLE,
            MediaMetadataRetriever.METADATA_KEY_ARTIST,
            MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST,
            MediaMetadataRetriever.METADATA_KEY_ALBUM,
            MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER,
            MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER,
            MediaMetadataRetriever.METADATA_KEY_YEAR,
            MediaMetadataRetriever.METADATA_KEY_DURATION,
            MediaMetadataRetriever.METADATA_KEY_GENRE,
            MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE,
        )
        val BITS_KEY = MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE
    }
}
