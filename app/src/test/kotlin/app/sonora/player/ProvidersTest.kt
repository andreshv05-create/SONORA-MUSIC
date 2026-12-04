package app.sonora.player

import app.sonora.repository.api.ProviderRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class ProvidersTest {
    @Test
    fun appIncludesThreeRepositoryTypesInDetectionOrder() {
        assertEquals(listOf("jellyfin", "subsonic", "jsonfeed"), ProviderRegistry.installed().factories.map { it.type })
    }
}
