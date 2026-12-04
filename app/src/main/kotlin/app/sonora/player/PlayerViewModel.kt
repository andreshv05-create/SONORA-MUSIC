package app.sonora.player

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import app.sonora.media.playback.PlayerConnection

class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    val player = PlayerConnection(application).apply { connect() }

    override fun onCleared() = player.release()
}
