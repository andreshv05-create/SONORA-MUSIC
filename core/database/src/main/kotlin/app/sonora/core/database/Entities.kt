package app.sonora.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Carpeta elegida por el usuario con permiso persistente. */
@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey val treeUri: String,
    val name: String,
    val lastScanAt: Long?,
)

/** [id] identifica el archivo físico, aunque dos carpetas elegidas se solapen. */
@Entity(tableName = "tracks", indices = [Index("folderUri")])
data class TrackEntity(
    @PrimaryKey val id: String,
    val uri: String,
    val folderUri: String,
    val directoryId: String,
    val fileName: String,
    val title: String,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val year: Int?,
    val durationMs: Long?,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val addedAt: Long,
    val artPath: String?,
    val genre: String? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
)

@Entity(tableName = "favorites")
data class FavoriteEntity(@PrimaryKey val trackId: String, val addedAt: Long)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val playedAt: Long,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

@Entity(tableName = "playlist_entries")
data class PlaylistEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val trackId: String,
    val position: Int,
)

/** Fuente remota. [secret] se guarda cifrado; nunca en claro. */
@Entity(tableName = "repositories")
data class RepositoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String,
    val owner: String,
    val url: String,
    val username: String,
    val authType: String,
    val secret: String,
    val allowHttp: Boolean,
    val enabled: Boolean,
    val lastSyncAt: Long?,
    val lastError: String?,
)
