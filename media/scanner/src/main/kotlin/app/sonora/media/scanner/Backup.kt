package app.sonora.media.scanner

import app.sonora.core.database.TrackEntity
import org.json.JSONArray
import org.json.JSONObject

/** Datos para reconocer una canción aunque cambie de carpeta o de teléfono. */
data class SongRef(val id: String, val fileName: String, val title: String, val artist: String?, val size: Long)

data class BackupData(val favorites: List<SongRef>, val playlists: List<Pair<String, List<SongRef>>>)

/** Resultado de restaurar: canciones reconocidas y las que no están en la biblioteca. */
data class Restored(val found: Int, val missing: Int)

object Backup {
    private const val VERSION = 1

    fun ref(track: TrackEntity) = SongRef(track.id, track.fileName, track.title, track.artist, track.sizeBytes)

    fun encode(data: BackupData): String {
        fun songs(list: List<SongRef>) = JSONArray().also { array ->
            list.forEach {
                array.put(
                    JSONObject().put("id", it.id).put("file", it.fileName).put("title", it.title)
                        .put("artist", it.artist ?: JSONObject.NULL).put("size", it.size),
                )
            }
        }
        val playlists = JSONArray()
        data.playlists.forEach { (name, list) -> playlists.put(JSONObject().put("name", name).put("songs", songs(list))) }
        return JSONObject().put("sonora_backup", VERSION)
            .put("favorites", songs(data.favorites)).put("playlists", playlists).toString(2)
    }

    /** Lanza excepción si no es un respaldo de SONORA. */
    fun decode(text: String): BackupData {
        val root = JSONObject(text)
        require(root.optInt("sonora_backup") == VERSION)
        fun songs(array: JSONArray) = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            SongRef(
                item.getString("id"), item.getString("file"), item.getString("title"),
                if (item.isNull("artist")) null else item.getString("artist"), item.getLong("size"),
            )
        }
        val playlists = root.getJSONArray("playlists")
        return BackupData(
            songs(root.getJSONArray("favorites")),
            (0 until playlists.length()).map {
                val list = playlists.getJSONObject(it)
                list.getString("name") to songs(list.getJSONArray("songs"))
            },
        )
    }

    /** Primero el mismo archivo; después mismo nombre y tamaño; por último título y artista. */
    fun matcher(library: List<TrackEntity>): (SongRef) -> String? {
        val ids = library.mapTo(HashSet()) { it.id }
        val files = library.associate { (it.fileName to it.sizeBytes) to it.id }
        val tags = library.filter { it.artist != null }.associate { (it.title to it.artist) to it.id }
        return { song ->
            song.id.takeIf { it in ids } ?: files[song.fileName to song.size] ?: tags[song.title to song.artist]
        }
    }
}
