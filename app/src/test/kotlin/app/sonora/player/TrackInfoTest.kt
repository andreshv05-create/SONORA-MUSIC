package app.sonora.player

import app.sonora.core.database.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackInfoTest {
    private val flac = TrackEntity(
        "a", "content://a", "f", "d", "a.flac", "A", null, null, null, null, null, null,
        null, 31_200_000, 1, 1, null, genre = "Rock", sampleRate = 44100, bitDepth = 16,
    )
    private val mp3 = flac.copy(id = "b", fileName = "b.mp3", genre = "Pop", sampleRate = null, bitDepth = null, sizeBytes = 0)

    @Test
    fun unknownDataIsOmitted() {
        assertEquals("FLAC · 44.1 kHz · 16 bit · 31.2 MB", technicalInfo(flac))
        assertEquals("MP3", technicalInfo(mp3))
    }

    @Test
    fun sortsByTitleAndYear() {
        val a = flac.copy(title = "Árbol", year = 1990)
        val b = mp3.copy(title = "Zeta", year = 2020)
        assertEquals(listOf(a, b), sortSongs(listOf(b, a), SongSort.TITLE))
        assertEquals(listOf(b, a), sortSongs(listOf(a, b), SongSort.YEAR))
    }

    @Test
    fun filtersCombine() {
        val songs = listOf(flac, mp3)
        assertEquals(songs, SongFilter().apply(songs))
        assertEquals(listOf(mp3), SongFilter(format = "mp3").apply(songs))
        assertEquals(emptyList<TrackEntity>(), SongFilter("mp3", "Rock").apply(songs))
    }
}
