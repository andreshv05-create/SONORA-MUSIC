package app.sonora.media.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Player
import app.sonora.core.database.HistoryEntity
import app.sonora.core.database.SonoraDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Guarda la cola y la posición, y anota el historial. Todo en el hilo principal salvo la base de datos. */
internal class SessionMemory(
    context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
) : Player.Listener {
    private val preferences = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
    private val dao = SonoraDatabase.get(context).libraryDao()
    private var lastRecorded: String? = null

    fun start() {
        player.addListener(this)
        scope.launch {
            restore()
            while (isActive) {
                delay(10_000)
                if (player.isPlaying) savePosition()
            }
        }
    }

    private suspend fun restore() {
        val ids = preferences.getString(QUEUE, null)?.split('\n')?.filter { it.isNotEmpty() } ?: return
        val tracks = withContext(Dispatchers.IO) {
            ids.distinct().chunked(500).flatMap { dao.tracksById(it) }.associateBy { it.id }
        }
        // Si el usuario ya puso otra cosa, no se pisa.
        if (player.mediaItemCount > 0) return
        val savedId = ids.getOrNull(preferences.getInt(INDEX, 0))
        val items = ids.mapNotNull { tracks[it] }.map { track ->
            val item = track.toMediaItem()
            item.buildUpon().setUri(item.requestMetadata.mediaUri).build()
        }
        if (items.isEmpty()) return
        val index = items.indexOfFirst { it.mediaId == savedId }
        val position = if (index >= 0) preferences.getLong(POSITION, 0L) else 0L
        player.shuffleModeEnabled = preferences.getBoolean(SHUFFLE, false)
        player.repeatMode = preferences.getInt(REPEAT, Player.REPEAT_MODE_OFF)
        player.setMediaItems(items, index.coerceAtLeast(0), position)
        player.prepare()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_TIMELINE_CHANGED)) saveQueue()
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY,
            )
        ) {
            savePosition()
        }
        val id = player.currentMediaItem?.mediaId
        if (player.isPlaying && id != null && id != lastRecorded) {
            lastRecorded = id
            scope.launch(Dispatchers.IO) {
                dao.addHistory(HistoryEntity(trackId = id, playedAt = System.currentTimeMillis()))
                dao.trimHistory()
            }
        }
    }

    private fun saveQueue() {
        if (player.mediaItemCount == 0) return
        val ids = (0 until player.mediaItemCount).joinToString("\n") { player.getMediaItemAt(it).mediaId }
        preferences.edit().putString(QUEUE, ids).apply()
    }

    fun savePosition() {
        if (player.mediaItemCount == 0) return
        preferences.edit()
            .putInt(INDEX, player.currentMediaItemIndex)
            .putLong(POSITION, player.currentPosition.takeIf { it != C.TIME_UNSET } ?: 0L)
            .putBoolean(SHUFFLE, player.shuffleModeEnabled)
            .putInt(REPEAT, player.repeatMode)
            .apply()
    }

    private companion object {
        const val QUEUE = "queue"
        const val INDEX = "index"
        const val POSITION = "position"
        const val SHUFFLE = "shuffle"
        const val REPEAT = "repeat"
    }
}
