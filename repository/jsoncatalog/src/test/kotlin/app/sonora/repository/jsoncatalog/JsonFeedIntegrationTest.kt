package app.sonora.repository.jsoncatalog

import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.TrackRef
import java.io.File
import java.net.URL
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Contra un catálogo servido por HTTP de verdad (tools/make_feed.py). */
class JsonFeedIntegrationTest {
    @Test
    fun readsPlaysAndDownloads() {
        val address = System.getenv("SONORA_TEST_FEED")
        assumeTrue(address != null)
        val music = System.getenv("SONORA_TEST_MUSIC").orEmpty()
        val provider = JsonFeedProvider()
        assertTrue(provider.detect(provider.normalize(address!!, true), HttpClient()))
        val source = provider.create(SourceConfig(address, allowHttp = true), HttpClient()) as JsonFeedSource
        val tracks = source.catalog().tracks
        assertEquals(3, tracks.size)
        assertTrue(source.artwork(tracks.firstNotNullOf { it.artworkRef }).isNotEmpty())
        for (track in tracks) {
            val request = source.download(TrackRef(track.id, track.locator))
            assertArrayEquals(File(music, "tono." + track.quality.format).readBytes(), URL(request.url).readBytes())
        }
    }
}
