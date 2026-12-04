package app.sonora.repository.jsoncatalog

import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.HttpResponse
import app.sonora.repository.api.SourceConfig
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonFeedSourceTest {
    private val feed = """{"version":"https://jsonfeed.org/version/1.1","title":"Libre","items":[
      {"id":"1","title":"Con permiso","attachments":[{"url":"a.flac","mime_type":"audio/flac","duration_in_seconds":3}],
       "_sonora":{"artist":"Ana","license":"CC BY 4.0","download":true}},
      {"id":"2","title":"Sin licencia","attachments":[{"url":"b.mp3","mime_type":"audio/mpeg"}],"_sonora":{"download":true}},
      {"id":"3","title":"Red interna","attachments":[{"url":"https://router.test/c.mp3","mime_type":"audio/mpeg"}]},
      {"id":"4","title":"Solo texto","content_text":"sin audio"}]}"""

    private val source = JsonFeedSource(
        SourceConfig("https://libre.test/feed.json"),
        HttpClient { HttpResponse(200, emptyMap(), feed.byteInputStream()) },
    ) { listOf(InetAddress.getByName(if (it == "router.test") "192.168.0.1" else "93.184.216.34")) }

    @Test
    fun keepsOnlySafeAudioAndRequiresLicenseToDownload() {
        val tracks = source.catalog().tracks
        assertEquals(listOf("1", "2"), tracks.map { it.id })
        assertEquals("https://libre.test/a.flac", tracks[0].locator)
        assertEquals("flac", tracks[0].quality.format)
        assertTrue(tracks[0].downloadable)
        assertEquals(false, tracks[1].downloadable)
        assertEquals("Libre", source.connect().name)
    }
}
