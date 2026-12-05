package app.sonora.media.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LyricsBackupTest {
    @Test
    fun timedLyricsAreSortedAndHonourOffset() {
        val lines = Lrc.parse("\uFEFF[ar:Alguien]\r\n[offset:500]\r\n[00:10.50]dos\r\n[00:01.00][01:00]coro\r\n")
        assertEquals(listOf(500L, 10_000L, 59_500L), lines.map { it.timeMs })
        assertEquals(listOf("coro", "dos", "coro"), lines.map { it.text })
        assertEquals(-1, Lrc.activeLine(lines, 0))
        assertEquals(1, Lrc.activeLine(lines, 20_000))
    }

    @Test
    fun plainLyricsKeepTheirText() {
        val lines = Lrc.parse("[ti:Canción]\nuna\n\ndos")
        assertEquals(listOf("una", "dos"), lines.map { it.text })
        assertNull(lines.first().timeMs)
        assertEquals(-1, Lrc.activeLine(lines, 5_000))
    }

    @Test
    fun backupSurvivesARoundTrip() {
        val song = SongRef("a/1", "uno.flac", "Uno", null, 10)
        val data = BackupData(listOf(song), listOf("Mía" to listOf(song.copy(artist = "Ana"))))
        assertEquals(data, Backup.decode(Backup.encode(data)))
        assertThrows(Exception::class.java) { Backup.decode("""{"otra":1}""") }
    }
}
