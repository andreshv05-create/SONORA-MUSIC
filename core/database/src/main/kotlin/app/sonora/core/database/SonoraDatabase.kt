package app.sonora.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Al cambiar las entidades: subir la versión y añadir una migración.
@Database(
    entities = [
        FolderEntity::class, TrackEntity::class, FavoriteEntity::class, HistoryEntity::class,
        PlaylistEntity::class, PlaylistEntryEntity::class, RepositoryEntity::class,
        DownloadEntity::class, DownloadTaskEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class SonoraDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao

    companion object {
        @Volatile
        private var instance: SonoraDatabase? = null

        /** Una sola instancia para la interfaz y el servicio de reproducción. */
        fun get(context: Context): SonoraDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, SonoraDatabase::class.java, "sonora.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
                .also { instance = it }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `download_queue` (`trackId` TEXT NOT NULL, `status` TEXT NOT NULL, `bytes` INTEGER NOT NULL, `total` INTEGER NOT NULL, `speed` INTEGER NOT NULL, `error` TEXT, `attempts` INTEGER NOT NULL, `validator` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`trackId`))",
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE repositories ADD COLUMN originalUrl TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE repositories ADD COLUMN identifier TEXT NOT NULL DEFAULT ''",
                    "UPDATE repositories SET originalUrl = url, identifier = url",
                ).forEach(db::execSQL)
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE tracks ADD COLUMN locator TEXT",
                    "ALTER TABLE tracks ADD COLUMN bitrate INTEGER",
                    "ALTER TABLE tracks ADD COLUMN downloadable INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tracks ADD COLUMN license TEXT",
                    "ALTER TABLE repositories ADD COLUMN type TEXT NOT NULL DEFAULT 'subsonic'",
                    "ALTER TABLE repositories ADD COLUMN priority INTEGER NOT NULL DEFAULT 5",
                    "ALTER TABLE repositories ADD COLUMN imagePath TEXT",
                    "ALTER TABLE repositories ADD COLUMN capabilities TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE repositories ADD COLUMN revision TEXT",
                    "ALTER TABLE repositories ADD COLUMN version TEXT",
                    "CREATE TABLE IF NOT EXISTS `downloads` (`trackId` TEXT NOT NULL, `path` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `downloadedAt` INTEGER NOT NULL, PRIMARY KEY(`trackId`))",
                    // Fuerza una sincronización completa para llenar las columnas nuevas.
                    "UPDATE repositories SET lastSyncAt = NULL",
                ).forEach(db::execSQL)
            }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE tracks ADD COLUMN genre TEXT",
                    "ALTER TABLE tracks ADD COLUMN sampleRate INTEGER",
                    "ALTER TABLE tracks ADD COLUMN bitDepth INTEGER",
                    // Obliga a releer etiquetas para llenar las columnas nuevas.
                    "UPDATE tracks SET modifiedAt = -1",
                    "CREATE TABLE IF NOT EXISTS `favorites` (`trackId` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`trackId`))",
                    "CREATE TABLE IF NOT EXISTS `history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trackId` TEXT NOT NULL, `playedAt` INTEGER NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS `playlist_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, `trackId` TEXT NOT NULL, `position` INTEGER NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS `repositories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `owner` TEXT NOT NULL, `url` TEXT NOT NULL, `username` TEXT NOT NULL, `authType` TEXT NOT NULL, `secret` TEXT NOT NULL, `allowHttp` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `lastSyncAt` INTEGER, `lastError` TEXT)",
                ).forEach(db::execSQL)
            }
        }
    }
}
