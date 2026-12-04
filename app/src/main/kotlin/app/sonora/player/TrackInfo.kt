package app.sonora.player

import app.sonora.core.database.TrackEntity
import app.sonora.media.scanner.AudioFiles
import app.sonora.media.scanner.LibraryIndex
import java.util.Locale

/** Solo muestra datos que realmente se leyeron del archivo o entregó el servidor. */
fun technicalInfo(track: TrackEntity): String = listOfNotNull(
    AudioFiles.extension(track.fileName).uppercase().ifEmpty { null },
    track.sampleRate?.let { rate ->
        if (rate % 1000 == 0) "${rate / 1000} kHz" else String.format(Locale.ROOT, "%.1f kHz", rate / 1000.0)
    },
    track.bitDepth?.takeIf { it > 0 }?.let { "$it bit" },
    track.bitrate?.takeIf { it > 0 }?.let { "$it kbps" },
    track.sizeBytes.takeIf { it > 0 }?.let { String.format(Locale.ROOT, "%.1f MB", it / 1_000_000.0) },
).joinToString(" · ")

/** [source] es el `folderUri` de un servidor, o [LOCAL] para el teléfono. */
data class SongFilter(val format: String? = null, val genre: String? = null, val source: String? = null) {
    fun apply(songs: List<TrackEntity>): List<TrackEntity> = songs.filter {
        (format == null || AudioFiles.extension(it.fileName) == format) && (genre == null || it.genre == genre) &&
            (source == null || sourceOf(it) == source)
    }
}

const val LOCAL = "local"

fun sourceOf(track: TrackEntity): String = if (track.folderUri.startsWith("repo:")) track.folderUri else LOCAL

enum class SongSort { RELEVANCE, TITLE, ARTIST, ALBUM, YEAR, RECENT }

fun sortSongs(songs: List<TrackEntity>, sort: SongSort): List<TrackEntity> {
    fun key(text: String?) = LibraryIndex.normalize(text.orEmpty())
    return when (sort) {
        SongSort.RELEVANCE -> songs
        SongSort.TITLE -> songs.sortedBy { key(it.title) }
        SongSort.ARTIST -> songs.sortedBy { key(it.artist) }
        SongSort.ALBUM -> songs.sortedWith(compareBy({ key(it.album) }, { it.discNumber }, { it.trackNumber }))
        SongSort.YEAR -> songs.sortedByDescending { it.year ?: 0 }
        SongSort.RECENT -> songs.sortedByDescending { it.addedAt }
    }
}
