package app.sonora.player

import app.sonora.repository.api.ProviderRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class ProvidersTest {
    @Test
    fun appIncludesEveryRepositoryTypeInDetectionOrder() {
        assertEquals(listOf("index", "manifest", "jsonfeed", "xspf", "rss", "m3u", "atom", "autojson", "web", "jellyfin", "subsonic"), ProviderRegistry.installed().factories.map { it.type })
    }
}
