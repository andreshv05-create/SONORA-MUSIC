package app.sonora.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {
    @Query("SELECT * FROM folders ORDER BY name")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders")
    suspend fun folders(): List<FolderEntity>

    @Upsert
    suspend fun upsertFolder(folder: FolderEntity)

    @Query("DELETE FROM folders WHERE treeUri = :treeUri")
    suspend fun deleteFolder(treeUri: String)

    @Query("SELECT * FROM tracks")
    fun observeTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks")
    suspend fun tracks(): List<TrackEntity>

    @Upsert
    suspend fun upsertTracks(tracks: List<TrackEntity>)

    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun deleteTracks(ids: List<String>)

    @Query("DELETE FROM tracks WHERE folderUri = :folderUri")
    suspend fun deleteTracksOfFolder(folderUri: String)

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun tracksById(ids: List<String>): List<TrackEntity>

    @Query("SELECT trackId FROM favorites ORDER BY addedAt DESC")
    fun observeFavorites(): Flow<List<String>>

    @Upsert
    suspend fun addFavorite(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE trackId = :trackId")
    suspend fun removeFavorite(trackId: String)

    @Insert
    suspend fun addHistory(entry: HistoryEntity)

    @Query("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY playedAt DESC LIMIT 200)")
    suspend fun trimHistory()

    @Query("SELECT trackId FROM history ORDER BY playedAt DESC")
    fun observeHistory(): Flow<List<String>>

    @Query("SELECT * FROM playlists ORDER BY name")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_entries ORDER BY position")
    fun observePlaylistEntries(): Flow<List<PlaylistEntryEntity>>

    @Insert
    suspend fun createPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun clearPlaylist(playlistId: Long)

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun lastPosition(playlistId: Long): Int

    @Insert
    suspend fun addEntry(entry: PlaylistEntryEntity)

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeFromPlaylist(playlistId: Long, trackId: String)

    @Query("SELECT * FROM repositories ORDER BY name")
    fun observeRepositories(): Flow<List<RepositoryEntity>>

    @Query("SELECT * FROM repositories WHERE id = :id")
    suspend fun repository(id: Long): RepositoryEntity?

    /** Para el hilo de carga del reproductor. */
    @Query("SELECT * FROM repositories WHERE id = :id")
    fun repositoryBlocking(id: Long): RepositoryEntity?

    @Upsert
    suspend fun upsertRepository(repository: RepositoryEntity): Long

    @Query("DELETE FROM repositories WHERE id = :id")
    suspend fun deleteRepository(id: Long)

    @Query("SELECT * FROM repositories")
    suspend fun repositories(): List<RepositoryEntity>

    @Query("SELECT * FROM tracks WHERE folderUri = :folderUri")
    suspend fun tracksOfFolder(folderUri: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun trackBlocking(id: String): TrackEntity?

    @Query("SELECT * FROM downloads")
    fun observeDownloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads")
    suspend fun downloads(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE trackId = :trackId")
    fun downloadBlocking(trackId: String): DownloadEntity?

    @Upsert
    suspend fun upsertDownload(download: DownloadEntity)

    @Query("DELETE FROM downloads WHERE trackId = :trackId")
    suspend fun deleteDownload(trackId: String)
}
