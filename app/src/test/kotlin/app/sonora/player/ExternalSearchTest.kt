package app.sonora.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalSearchTest {
    @Test
    fun queryIsTrimmedAndEncoded() {
        assertEquals(
            "https://open.spotify.com/search/AC%2FDC%20%26%20m%C3%A1s%3F",
            ExternalSearch.SPOTIFY.url("  AC/DC & más? "),
        )
    }

    @Test
    fun everyServiceUsesHttps() {
        assertTrue(ExternalSearch.entries.all { it.url("a").startsWith("https://") })
    }
}
