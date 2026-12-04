package app.sonora.media.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.sonora.core.database.TrackEntity
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Puente entre la interfaz y [PlaybackService]. Usar solo desde el hilo principal. */
class PlayerConnection(context: Context) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(PlayerState())
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val pending = mutableListOf<(MediaController) -> Unit>()

    val state: StateFlow<PlayerState> = mutableState.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            publish(player, events.contains(Player.EVENT_TIMELINE_CHANGED))
        }

        override fun onPlayerError(error: PlaybackException) {
            mutableState.update { it.copy(error = PlaybackProblem.CANNOT_PLAY) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)) {
                mutableState.update { it.copy(error = PlaybackProblem.UNSUPPORTED_FORMAT) }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mutableState.update { it.copy(error = null) }
        }
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val building = MediaController.Builder(appContext, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) = release()
            })
            .buildAsync()
        future = building
        building.addListener(
            {
                if (future !== building) return@addListener
                val connected = runCatching { building.get() }.getOrNull()
                if (connected == null) {
                    release()
                    mutableState.update { it.copy(error = PlaybackProblem.CANNOT_PLAY) }
                } else {
                    controller = connected
                    connected.addListener(listener)
                    publish(connected, true)
                    pending.forEach { it(connected) }
                    pending.clear()
                }
            },
            { handler.post(it) },
        )
    }

    fun release() {
        controller?.removeListener(listener)
        controller = null
        future?.let(MediaController::releaseFuture)
        future = null
        pending.clear()
        mutableState.value = PlayerState()
    }

    private fun withController(action: (MediaController) -> Unit) {
        val ready = controller
        if (ready != null) {
            action(ready)
        } else {
            connect()
            pending += action
        }
    }

    fun play(tracks: List<TrackEntity>, startIndex: Int, shuffle: Boolean = false) = withController { player ->
        if (tracks.isEmpty()) return@withController
        mutableState.update { it.copy(error = null) }
        player.shuffleModeEnabled = shuffle
        val start = if (shuffle) tracks.indices.random() else startIndex.coerceIn(tracks.indices)
        player.setMediaItems(tracks.map(::mediaItem), start, 0L)
        player.prepare()
        player.play()
    }

    fun togglePlay() = withController { player ->
        val stopped = player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED
        if (player.playWhenReady && !stopped) {
            player.pause()
        } else {
            // Al reintentar se borra el aviso anterior.
            mutableState.update { it.copy(error = null) }
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
            player.play()
        }
    }

    fun next() = withController {
        it.seekToNextMediaItem()
        it.prepare()
    }

    fun previous() = withController {
        it.seekToPrevious()
        it.prepare()
    }

    fun seekTo(positionMs: Long) = withController { it.seekTo(positionMs) }

    fun skipTo(index: Int) = withController {
        if (index in 0 until it.mediaItemCount) {
            it.seekToDefaultPosition(index)
            it.prepare()
            it.play()
        }
    }

    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun cycleRepeat() = withController {
        it.repeatMode = when (mutableState.value.repeat.next()) {
            Repeat.OFF -> Player.REPEAT_MODE_OFF
            Repeat.ALL -> Player.REPEAT_MODE_ALL
            Repeat.ONE -> Player.REPEAT_MODE_ONE
        }
    }

    fun positionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    private fun publish(player: Player, rebuildQueue: Boolean) {
        mutableState.update { old ->
            val queue = if (rebuildQueue) {
                (0 until player.mediaItemCount).map { queueItem(player.getMediaItemAt(it)) }
            } else {
                old.queue
            }
            old.copy(
                queue = queue,
                index = player.currentMediaItemIndex,
                isPlaying = player.playWhenReady &&
                    player.playbackState != Player.STATE_IDLE &&
                    player.playbackState != Player.STATE_ENDED,
                durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
                shuffle = player.shuffleModeEnabled,
                repeat = when (player.repeatMode) {
                    Player.REPEAT_MODE_ALL -> Repeat.ALL
                    Player.REPEAT_MODE_ONE -> Repeat.ONE
                    else -> Repeat.OFF
                },
            )
        }
    }

    private fun mediaItem(track: TrackEntity): MediaItem = MediaItem.Builder()
        .setMediaId(track.id)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(track.uri)).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album)
                .setArtworkUri(track.artPath?.let { Uri.fromFile(File(it)) })
                .build(),
        )
        .build()

    private fun queueItem(item: MediaItem) = QueueItem(
        id = item.mediaId,
        title = item.mediaMetadata.title?.toString().orEmpty(),
        artist = item.mediaMetadata.artist?.toString(),
        artPath = item.mediaMetadata.artworkUri?.path,
    )
}
