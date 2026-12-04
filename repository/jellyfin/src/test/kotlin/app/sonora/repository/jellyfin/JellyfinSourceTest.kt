package app.sonora.repository.jellyfin

import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.HttpResponse
import app.sonora.repository.api.SourceConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Respuestas con la forma de la API, sin servidor. El servidor real se prueba en [JellyfinIntegrationTest]. */
class JellyfinSourceTest {
    private val http = HttpClient { request ->
        val body = when {
            request.url.endsWith("/Users/AuthenticateByName") ->
                """{"AccessToken":"t1","User":{"Id":"u1","Policy":{"EnableContentDownloading":false}}}"""
            request.url.contains("/Items?") ->
                """{"TotalRecordCount":1,"Items":[{"Id":"a","Name":"Uno","Artists":["Ana"],"RunTimeTicks":50000000,
                   "MediaSources":[{"Container":"flac","Size":10,"Bitrate":800000,
                   "MediaStreams":[{"Type":"Audio","SampleRate":44100,"BitDepth":16}]}]}]}"""
            else -> "{}"
        }
        HttpResponse(200, emptyMap(), body.byteInputStream())
    }

    @Test
    fun mapsMetadataAndRespectsDownloadPolicy() {
        val source = JellyfinSource(SourceConfig("https://j.test", "ana", "x", AuthMethod.PASSWORD), http)
        val page = source.catalog()
        val track = page.tracks.single()
        assertEquals(null, page.next)
        assertEquals(5_000L, track.durationMs)
        assertEquals("flac", track.quality.format)
        assertEquals(800, track.quality.bitrateKbps)
        assertFalse(track.downloadable)
        assertFalse(Capability.DOWNLOAD in source.capabilities())
    }
}
