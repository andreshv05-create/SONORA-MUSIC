package app.sonora.core.designsystem

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Colores de acento. Todos admiten texto negro encima. */
enum class SonoraAccent(val color: Color) {
    WHITE(Color(0xFFFFFFFF)),
    CYAN(Color(0xFF22D3EE)),
    GOLD(Color(0xFFFFC857)),
    GREEN(Color(0xFF4ADE80)),
    VIOLET(Color(0xFFB9A4FF)),
    ROSE(Color(0xFFFF8FB1)),
}

/** Preferencias visuales; al cambiarlas la interfaz se redibuja sola. */
object SonoraAppearance {
    var accent by mutableStateOf(SonoraAccent.WHITE)
        private set

    /** Carátula del reproductor en círculo. */
    var roundArtwork by mutableStateOf(false)
        private set

    private fun preferences(context: Context) = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    fun load(context: Context) {
        val saved = preferences(context)
        accent = SonoraAccent.entries.firstOrNull { it.name == saved.getString("accent", null) } ?: SonoraAccent.WHITE
        roundArtwork = saved.getBoolean("round_artwork", false)
    }

    fun setAccent(context: Context, value: SonoraAccent) {
        accent = value
        preferences(context).edit().putString("accent", value.name).apply()
    }

    fun setRoundArtwork(context: Context, value: Boolean) {
        roundArtwork = value
        preferences(context).edit().putBoolean("round_artwork", value).apply()
    }
}
