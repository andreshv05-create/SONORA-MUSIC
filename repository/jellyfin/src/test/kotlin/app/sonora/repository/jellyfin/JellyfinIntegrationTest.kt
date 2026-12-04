package app.sonora.repository.jellyfin

import app.sonora.repository.api.AuthMethod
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

/** Contra un servidor Jellyfin real (ver tools/jellyfin_setup.py). */
class JellyfinIntegrationTest {
    private val server = System.getenv("SONORA_TEST_JELLYFIN")
    private val password = System.getenv("SONORA_TEST_PASSWORD").orEmpty()
    private val music = System.getenv("SONORA_TEST_MUSIC").orEmpty()
    private val provider = JellyfinProvider()

    @Before
    fun requiresServer() = assumeTrue(server != null)

    private fun source(secret: String = password) = provider.create(
        SourceConfig(server!!, "admin", secret, AuthMethod.PASSWORD, allowHttp = true),
        HttpClient(),
    ) as JellyfinSource

    private fun songs(): List<RemoteTrack> {
        repeat(60) {
            val found = source().catalog().tracks
            if (found.size == 3 && found.all { it.quality.sampleRate != null }) return found
            Thread.sleep(2_000)
        }
        return source().catalog().tracks
    }

    private fun bytes(url: String, headers: Map<String, String>, range: String? = null): Pair<Int, ByteArray> {
        val connection = URL(url).openConnection() as HttpURLConnection
        headers.forEach(connection::setRequestProperty)
        if (range != null) connection.setRequestProperty("Range", range)
        return connection.responseCode to connection.inputStream.readBytes()
    }

    @Test
    fun detectsAndAuthenticates() {
        assertTrue(provider.detect(provider.normalize(server!!, true), HttpClient()))
        println("jellyfin server=${source().connect()}")
        val problem = try {
            source("incorrecta").connect()
            null
        } catch (e: SourceException) {
            e.problem
        }
        assertEquals(Problem.WRONG_CREDENTIALS, problem)
    }

    @Test
    fun catalogSearchAndOriginalFiles() {
        val source = source()
        val songs = songs()
        assertEquals(listOf("flac", "mp3", "opus"), songs.map { it.quality.format }.sorted())
        println("jellyfin quality=${songs.map { it.quality }} capabilities=${source.capabilities()}")
        assertTrue(source.search("Tono flac").any { it.title == "Tono flac" })
        for (song in songs) {
            val original = File(music, "tono." + song.quality.format).readBytes()
            val stream = source.stream(TrackRef(song.id))
            assertArrayEquals(original, bytes(stream.url, stream.headers).second)
            val partial = bytes(stream.url, stream.headers, "bytes=100-199")
            assertEquals(206, partial.first)
            assertArrayEquals(original.copyOfRange(100, 200), partial.second)
            val download = source.download(TrackRef(song.id))
            assertArrayEquals(original, bytes(download.url, download.headers).second)
        }
        songs.firstNotNullOfOrNull { it.artworkRef }?.let { assertTrue(source.artwork(it).isNotEmpty()) }
    }
}
