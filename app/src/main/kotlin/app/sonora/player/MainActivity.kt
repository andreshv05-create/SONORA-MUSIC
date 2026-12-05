package app.sonora.player

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.sonora.core.designsystem.SonoraTheme
import app.sonora.core.designsystem.SonoraAppearance
import app.sonora.repository.api.Invite

class MainActivity : ComponentActivity() {
    private var invite by mutableStateOf<Invite?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        invite = intent.dataString?.let(Invite::parse)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) invite = intent.dataString?.let(Invite::parse)
        SonoraAppearance.load(this)
        setContent {
            SonoraTheme {
                SonoraApp(invite = invite, onInviteUsed = { invite = null })
            }
        }
    }
}
