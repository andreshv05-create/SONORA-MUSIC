package app.sonora.media.scanner

import app.sonora.core.database.TrackEntity
import kotlin.math.abs

/**
 * Posibles duplicados: mismo artista, álbum, título, disco y pista, y duración a menos de 2 s.
 * Nunca solo por el título, y nunca se borra nada.
 */
fun possibleDuplicates(songs: List<TrackEntity>): List<TrackEntity> = songs
    .filter { !it.artist.isNullOrBlank() && !it.album.isNullOrBlank() && it.durationMs != null }
    .groupBy {
        listOf(
            LibraryIndex.normalize(it.artist.orEmpty()),
            LibraryIndex.normalize(it.album.orEmpty()),
            LibraryIndex.normalize(it.title),
            (it.discNumber ?: 1).toString(),
            it.trackNumber?.toString().orEmpty(),
        )
    }
    .values
    .flatMap { group ->
        group.filter { track ->
            group.any { it.id != track.id && abs(it.durationMs!! - track.durationMs!!) <= 2_000 }
        }
    }

/** Una canción y cuántas copias equivalentes quedaron ocultas detrás de ella. */
data class Merged(val track: TrackEntity, val alternatives: Int)

/**
 * Agrupa copias de la misma canción (criterio de [possibleDuplicates]) y muestra la de menor [rank].
 * No borra nada. Conserva el orden de entrada.
 */
fun mergeCopies(songs: List<TrackEntity>, rank: (TrackEntity) -> Int): List<Merged> {
    val groups = HashMap<String, Merged>()
    val duplicated = possibleDuplicates(songs).groupBy {
        listOf(it.artist, it.album, it.title).joinToString("|") { text -> LibraryIndex.normalize(text.orEmpty()) } +
            "|" + (it.discNumber ?: 1) + "|" + it.trackNumber
    }
    val hidden = HashSet<String>()
    for (group in duplicated.values) {
        // Duraciones separadas por más de 2 s son versiones distintas.
        val clusters = mutableListOf<MutableList<TrackEntity>>()
        for (track in group.sortedBy { it.durationMs }) {
            val last = clusters.lastOrNull()
            if (last != null && track.durationMs!! - last.first().durationMs!! <= 2_000) last += track
            else clusters += mutableListOf(track)
        }
        for (cluster in clusters) {
            val best = cluster.minBy(rank)
            groups[best.id] = Merged(best, cluster.size - 1)
            cluster.filter { it.id != best.id }.forEach { hidden += it.id }
        }
    }
    return songs.filter { it.id !in hidden }.map { groups[it.id] ?: Merged(it, 0) }
}
