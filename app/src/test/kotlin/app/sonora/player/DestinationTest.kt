package app.sonora.player

import org.junit.Assert.assertEquals
import org.junit.Test

class DestinationTest {
    @Test
    fun bottomBarHasFourSectionsInOrder() {
        assertEquals(
            listOf("home", "library", "search", "settings"),
            Destination.entries.map { it.route },
        )
    }
}
