package app.sonora.player

import app.sonora.core.database.RepositoryEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class RepositoryStatusTest {
    private val repository = RepositoryEntity(1, "a", "", "", "https://a.test", "", "NONE", "", false, true, 10, null)

    @Test
    fun connectedOnlyAfterASuccessfulSync() {
        assertEquals(RepositoryStatus.CONNECTED, statusOf(repository, false))
        assertEquals(RepositoryStatus.PENDING, statusOf(repository.copy(lastSyncAt = null), false))
        assertEquals(RepositoryStatus.ERROR, statusOf(repository.copy(lastError = "UNREACHABLE"), false))
        assertEquals(RepositoryStatus.SYNCING, statusOf(repository, true))
        assertEquals(RepositoryStatus.DISABLED, statusOf(repository.copy(enabled = false), true))
    }
}
