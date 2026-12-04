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
)
