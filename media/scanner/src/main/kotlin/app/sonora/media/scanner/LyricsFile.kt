package app.sonora.media.scanner

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import app.sonora.core.database.TrackEntity
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

private const val MAX_LYRICS = 512 * 1024

/** Busca «misma canción.lrc» en la carpeta del archivo. Solo música de este teléfono. */
internal fun readLyrics(context: Context, track: TrackEntity): String? = runCatching {
    if (track.locator != null) return null
    val tree = Uri.parse(track.folderUri)
    val directory = track.directoryId.substringAfter('/')
    val wanted = track.fileName.substringBeforeLast('.') + ".lrc"
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory)
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
    val found = context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
        var id: String? = null
        while (id == null && cursor.moveToNext()) {
            if (cursor.getString(1).equals(wanted, ignoreCase = true)) id = cursor.getString(0)
        }
        id
    } ?: return null
    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, found)
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(MAX_LYRICS)
        var size = 0
        while (size < buffer.size) {
            val read = input.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        buffer.copyOf(size)
    } ?: return null
    try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        String(bytes, Charsets.ISO_8859_1)
    }
}.getOrNull()
