package app.sonora.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

// Al cambiar las entidades: subir la versión y añadir una migración.
@Database(entities = [FolderEntity::class, TrackEntity::class], version = 1, exportSchema = false)
abstract class SonoraDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao

    companion object {
        fun create(context: Context): SonoraDatabase =
            Room.databaseBuilder(context, SonoraDatabase::class.java, "sonora.db").build()
    }
}
