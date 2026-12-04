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
