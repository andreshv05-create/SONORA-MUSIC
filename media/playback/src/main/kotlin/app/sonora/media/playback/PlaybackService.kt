package app.sonora.media.playback

import android.app.PendingIntent
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.audiofx.Equalizer
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Único dueño del reproductor: sigue sonando aunque la interfaz no esté visible. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var memory: SessionMemory? = null
    private var equalizer: Equalizer? = null
    private var equalizerSettings: EqualizerSettings? = null

    /** Se guarda en un campo: SharedPreferences solo conserva referencias débiles. */
    private val equalizerChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        equalizer?.let { effect -> equalizerSettings?.applyTo(effect) }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    DataSource.Factory { RepositoryDataSource(this) },
                ).setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(RETRIES)),
            )
            .build()
        val sessionId = getSystemService(AudioManager::class.java).generateAudioSessionId()
        player.audioSessionId = sessionId
        val settings = EqualizerSettings(this).also { equalizerSettings = it }
        equalizer = runCatching { Equalizer(0, sessionId) }.getOrNull()?.also(settings::applyTo)
        settings.preferences.registerOnSharedPreferenceChangeListener(equalizerChanged)
        val builder = MediaSession.Builder(this, player).setCallback(ResolveUris)
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            builder.setSessionActivity(PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE))
        }
        session = builder.build()
        memory = SessionMemory(this, player, scope).also { it.start() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        memory?.savePosition()
        scope.cancel()
        equalizerSettings?.preferences?.unregisterOnSharedPreferenceChangeListener(equalizerChanged)
        equalizer?.release()
        equalizer = null
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private companion object {
        const val RETRIES = 6
    }

    /** La dirección del archivo viaja en requestMetadata y se repone aquí. */
    private object ResolveUris : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() }.toMutableList(),
        )
    }
}
