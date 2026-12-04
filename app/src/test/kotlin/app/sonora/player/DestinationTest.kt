package app.sonora.player

import org.junit.Assert.assertEquals
import org.junit.Test

class DestinationTest {
    @Test
    fun bottomBarHasFiveSectionsInOrder() {
        assertEquals(
            listOf("home", "library", "search", "repositories", "settings"),
            Destination.entries.map { it.route },
        )
    }
}
