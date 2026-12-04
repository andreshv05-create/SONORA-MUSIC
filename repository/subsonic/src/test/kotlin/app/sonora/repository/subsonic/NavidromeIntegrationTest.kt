package app.sonora.repository.subsonic

import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.Problem
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.TrackRef
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Contra un servidor Navidrome real (ver .github/workflows/android.yml). */
class NavidromeIntegrationTest {
    private val server = System.getenv("SONORA_TEST_NAVIDROME")
    private val password = System.getenv("SONORA_TEST_PASSWORD").orEmpty()
    private val music = System.getenv("SONORA_TEST_MUSIC").orEmpty()
    private val provider = SubsonicProvider()

    @Before
    fun requiresServer() = assumeTrue(server != null)

    private fun source(secret: String = password) = provider.create(
        SourceConfig(server!!, "admin", secret, AuthMethod.PASSWORD, allowHttp = true),
        HttpClient(),
    ) as SubsonicSource

    private fun songs(): List<RemoteTrack> {
        repeat(60) {
            val found = runCatching { source().catalog().tracks }.getOrDefault(emptyList())
            if (found.size == 3) return found
            Thread.sleep(2_000)
        }
        return source().catalog().tracks
    }

    @Test
    fun detectsAndAuthenticates() {
        songs()
        assertTrue(provider.detect(provider.normalize(server!!, true), HttpClient()))
        println("subsonic server=${source().connect().version}")
        val problem = try {
            source("incorrecta").connect()
            null
        } catch (e: SourceException) {
            e.problem
        }
        assertEquals(Problem.WRONG_CREDENTIALS, problem)
    }

    @Test
    fun catalogSearchQualityAndChanges() {
        val songs = songs()
        assertEquals(listOf("flac", "mp3", "opus"), songs.map { it.quality.format }.sorted())
        val flac = songs.first { it.quality.format == "flac" }
        assertEquals("Tono flac", flac.title)
        assertEquals("Prueba", flac.artist)
        println("subsonic quality=${flac.quality}")
        assertEquals(songs.map { it.id }.toSet(), source().byAlbum().map { it.id }.toSet())
        assertEquals(listOf("Tono flac"), source().search("Tono flac").map { it.title }.filter { it == "Tono flac" })
        println("subsonic capabilities=${source().capabilities()} revision=${source().revision()}")
    }

    @Test
    fun streamsDownloadsAndSupportsRange() {
        val source = source()
        assertTrue(Capability.DOWNLOAD in source.capabilities())
        for (song in songs()) {
            val original = File(music, "tono." + song.quality.format).readBytes()
            assertArrayEquals(original, URL(source.stream(TrackRef(song.id)).url).readBytes())
            assertArrayEquals(original, URL(source.download(TrackRef(song.id)).url).readBytes())
            val connection = URL(source.stream(TrackRef(song.id)).url).openConnection() as HttpURLConnection
            connection.setRequestProperty("Range", "bytes=100-199")
            assertEquals(206, connection.responseCode)
            assertArrayEquals(original.copyOfRange(100, 200), connection.inputStream.readBytes())
        }
        assertTrue(source.artwork(songs().firstNotNullOf { it.artworkRef }).isNotEmpty())
    }
}
