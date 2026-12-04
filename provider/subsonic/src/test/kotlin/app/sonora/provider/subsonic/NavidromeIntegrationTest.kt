package app.sonora.provider.subsonic

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Se ejecuta contra un servidor Navidrome real (ver .github/workflows/android.yml). */
class NavidromeIntegrationTest {
    private val server = System.getenv("SONORA_TEST_SERVER")
    private val password = System.getenv("SONORA_TEST_PASSWORD").orEmpty()
    private val music = System.getenv("SONORA_TEST_MUSIC").orEmpty()

    @Before
    fun requiresServer() = assumeTrue(server != null)

    private fun client(secret: String = password) =
        SubsonicClient(server!!, "admin", secret, AuthType.PASSWORD, allowHttp = true)

    /** Espera a que termine el primer escaneo del servidor. */
    private fun songs(): List<RemoteSong> {
        repeat(60) {
            val found = runCatching { client().songs() }.getOrDefault(emptyList())
            if (found.size == 3) return found
            Thread.sleep(2_000)
        }
        return client().songs()
    }

    @Test
    fun authenticationWorksAndRejectsWrongPassword() {
        songs()
        client().ping()
        val problem = try {
            client("incorrecta").ping()
            null
        } catch (e: SubsonicException) {
            e.problem
        }
        assertEquals(Problem.WRONG_CREDENTIALS, problem)
    }

    @Test
    fun listsMetadataByBothMethods() {
        val songs = songs()
        assertEquals(listOf("flac", "mp3", "opus"), songs.map { it.suffix }.sorted())
        val flac = songs.first { it.suffix == "flac" }
        assertEquals("Tono flac", flac.title)
        assertEquals("Prueba", flac.artist)
        assertEquals("Formatos", flac.album)
        println("Navidrome samplingRate=${flac.sampleRate} bitDepth=${flac.bitDepth}")
        assertEquals(songs.map { it.id }.toSet(), client().songsByAlbum().map { it.id }.toSet())
    }

    @Test
    fun streamsTheOriginalFileAndSupportsRange() {
        for (song in songs()) {
            val original = File(music, "tono." + song.suffix).readBytes()
            val received = URL(client().streamUrl(song.id)).readBytes()
            assertArrayEquals(song.suffix, original, received)
            val connection = URL(client().streamUrl(song.id)).openConnection() as HttpURLConnection
            connection.setRequestProperty("Range", "bytes=100-199")
            assertEquals(206, connection.responseCode)
            assertArrayEquals(original.copyOfRange(100, 200), connection.inputStream.readBytes())
        }
    }

    @Test
    fun downloadsCoverArt() {
        val cover = songs().firstNotNullOf { it.coverArt }
        assertTrue(client().coverArt(cover).isNotEmpty())
    }
}
