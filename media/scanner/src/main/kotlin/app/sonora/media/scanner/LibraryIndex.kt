package app.sonora.media.scanner

import app.sonora.core.database.TrackEntity
import java.security.MessageDigest
import java.text.Normalizer

data class Album(
    val id: String,
    val title: String?,
    val artist: String?,
    val year: Int?,
    val artPath: String?,
    val addedAt: Long,
    val tracks: List<TrackEntity>,
)

data class Artist(val name: String?, val albums: List<Album>)

/** Vista de la biblioteca derivada de las pistas guardadas. */
data class LibraryIndex(
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val songs: List<TrackEntity> = emptyList(),
) {
    fun search(query: String): LibraryIndex {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return LibraryIndex()
        fun matches(vararg fields: String?): Boolean {
            val text = normalize(fields.filterNotNull().joinToString(" "))
            return words.all { it in text }
        }
        return LibraryIndex(
            albums = albums.filter { matches(it.title, it.artist) },
            artists = artists.filter { matches(it.name) },
            songs = songs.filter { matches(it.title, it.artist, it.album, it.genre) },
        )
    }

    companion object {
        fun from(tracks: List<TrackEntity>): LibraryIndex {
            val albums = tracks.groupBy(::albumKey).map { (key, group) ->
                val sorted = group.sortedWith(
                    compareBy<TrackEntity> { it.discNumber ?: 1 }
                        .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                        .thenBy { it.fileName.lowercase() },
                )
                val artistNames = sorted.mapNotNull { it.albumArtist ?: it.artist }.distinct()
                Album(
                    id = sha1(key.toByteArray()),
                    title = sorted.first().album,
                    artist = artistNames.singleOrNull() ?: artistNames.firstOrNull()?.let { VARIOUS },
                    year = sorted.firstNotNullOfOrNull { it.year },
                    artPath = sorted.firstNotNullOfOrNull { it.artPath },
                    addedAt = sorted.maxOf { it.addedAt },
                    tracks = sorted,
                )
            }.sortedBy { normalize(it.title.orEmpty()) }

            val artists = albums.groupBy { it.artist?.let(::normalize) }
                .map { (_, group) -> Artist(group.first().artist, group) }
                .sortedBy { normalize(it.name.orEmpty()) }

            return LibraryIndex(albums, artists, tracks.sortedBy { normalize(it.title) })
        }

        /** Marcador para álbumes con varios intérpretes y sin artista de álbum. */
        const val VARIOUS = "\u0000various"

        // Sin artista de álbum se agrupa por carpeta para no partir recopilaciones.
        private fun albumKey(track: TrackEntity): String {
            val owner = track.albumArtist?.let { "artist:" + normalize(it) } ?: "dir:" + track.directoryId
            // Nunca se mezclan álbumes de fuentes remotas distintas.
            val source = if (track.folderUri.startsWith("repo:")) track.folderUri else ""
            return source + "|" + normalize(track.album.orEmpty()) + "|" + owner
        }

        private val marks = Regex("\\p{Mn}+")

        fun normalize(text: String): String =
            marks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase().trim()

        fun sha1(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
