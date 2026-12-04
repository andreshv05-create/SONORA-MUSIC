package app.sonora.media.scanner

import app.sonora.core.database.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryIndexTest {
    private fun track(
        id: String,
        title: String = id,
        artist: String? = "Artista",
        albumArtist: String? = null,
        album: String? = "Álbum",
        number: Int? = null,
        disc: Int? = null,
        directory: String = "d1",
    ) = TrackEntity(
        id, "content://$id", "folder", directory, "$id.flac", title, artist, albumArtist, album,
        number, disc, null, 1000L, 1L, 1L, 1L, null,
    )

    @Test
    fun compilationInOneFolderStaysTogether() {
        val index = LibraryIndex.from(listOf(track("a", artist = "Uno"), track("b", artist = "Dos")))
        assertEquals(1, index.albums.size)
        assertEquals(LibraryIndex.VARIOUS, index.albums.single().artist)
    }

    @Test
    fun sameAlbumTitleInDifferentFoldersIsSplit() {
        val index = LibraryIndex.from(listOf(track("a", directory = "d1"), track("b", directory = "d2")))
        assertEquals(2, index.albums.size)
        assertEquals(1, index.artists.size)
    }

    @Test
    fun albumArtistJoinsDiscFoldersAndSortsByDiscAndNumber() {
        val index = LibraryIndex.from(
            listOf(
                track("c", albumArtist = "X", disc = 2, number = 1, directory = "cd2"),
                track("b", albumArtist = "X", disc = 1, number = 2, directory = "cd1"),
                track("a", albumArtist = "X", disc = 1, number = 10, directory = "cd1"),
            ),
        )
        assertEquals(listOf("b", "a", "c"), index.albums.single().tracks.map { it.id })
    }

    @Test
    fun searchIgnoresAccentsAndCase() {
        val index = LibraryIndex.from(listOf(track("a", title = "Canción Última", artist = "José")))
        assertEquals(1, index.search("ULTIMA jose").songs.size)
        assertTrue(index.search("otra").songs.isEmpty())
        assertTrue(index.search("  ").songs.isEmpty())
    }

    @Test
    fun fileRules() {
        assertTrue(AudioFiles.isAudio("01 Tema.FLAC"))
        assertTrue(!AudioFiles.isAudio("._01.flac") && !AudioFiles.isAudio("nota.txt"))
        assertTrue(AudioFiles.isCover("Folder.jpg"))
        assertEquals(3, AudioFiles.parseNumber("3/12"))
        assertEquals(null, AudioFiles.parseNumber("0"))
    }
}
