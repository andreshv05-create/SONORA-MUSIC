package app.sonora.player

import app.sonora.media.playback.PlayerState
import app.sonora.media.playback.QueueItem
import app.sonora.media.playback.Repeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerLogicTest {
    @Test
    fun repeatCyclesThroughAllModes() {
        assertEquals(Repeat.ALL, Repeat.OFF.next())
        assertEquals(Repeat.ONE, Repeat.ALL.next())
        assertEquals(Repeat.OFF, Repeat.ONE.next())
    }

    @Test
    fun currentItemFollowsIndex() {
        assertNull(PlayerState().current)
        val queue = listOf(QueueItem("a", "A", null, null), QueueItem("b", "B", null, null))
        assertEquals("b", PlayerState(queue = queue, index = 1).current?.id)
    }

    @Test
    fun durationsAreReadable() {
        assertEquals("0:05", formatDuration(5_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
    }
}
