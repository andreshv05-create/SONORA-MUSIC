package app.sonora.media.scanner

import app.sonora.core.database.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class DuplicatesTest {
    private fun track(id: String, artist: String?, duration: Long) = TrackEntity(
        id, id, "f", "d", "$id.flac", "Canción", artist, null, "Álbum", 1, null, null, duration, 1, 1, 1, null,
    )

    @Test
    fun requiresArtistAlbumAndCloseDuration() {
        val songs = listOf(track("a", "Ana", 100_000), track("b", "ana", 101_500), track("c", "Ana", 200_000), track("d", null, 100_000))
        assertEquals(listOf("a", "b"), possibleDuplicates(songs).map { it.id })
    }

    @Test
    fun mergeKeepsBestRankedCopy() {
        val songs = listOf(track("a", "Ana", 100_000), track("b", "ana", 101_500), track("c", "Ana", 200_000))
        val merged = mergeCopies(songs) { if (it.id == "b") 0 else 5 }
        assertEquals(listOf(Merged(songs[1], 1), Merged(songs[2], 0)), merged)
    }
}
