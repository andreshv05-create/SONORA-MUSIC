package app.sonora.media.playback

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.audiofx.Equalizer

/** Bandas que ofrece este teléfono. Los niveles van en milibelios. */
data class EqualizerInfo(val frequenciesHz: List<Int>, val minLevel: Int, val maxLevel: Int)

/** Ajustes guardados. El servicio de reproducción los aplica al cambiar. */
class EqualizerSettings(context: Context) {
    private val appContext = context.applicationContext
    internal val preferences: SharedPreferences = appContext.getSharedPreferences("equalizer", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = preferences.getBoolean("enabled", false)
        set(value) = preferences.edit().putBoolean("enabled", value).apply()

    var levels: List<Int>
        get() = preferences.getString("levels", "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }
        set(value) = preferences.edit().putString("levels", value.joinToString(",")).apply()

    /** Null si el teléfono no permite usar el ecualizador del sistema. */
    fun info(): EqualizerInfo? = runCatching {
        val audio = appContext.getSystemService(AudioManager::class.java)
        val probe = Equalizer(0, audio.generateAudioSessionId())
        try {
            val range = probe.bandLevelRange
            EqualizerInfo(
                (0 until probe.numberOfBands).map { probe.getCenterFreq(it.toShort()) / 1000 },
                range[0].toInt(),
                range[1].toInt(),
            )
        } finally {
            probe.release()
        }
    }.getOrNull()

    internal fun applyTo(effect: Equalizer) {
        runCatching {
            val saved = levels
            val range = effect.bandLevelRange
            for (band in 0 until effect.numberOfBands) {
                val level = (saved.getOrNull(band) ?: 0).coerceIn(range[0].toInt(), range[1].toInt())
                effect.setBandLevel(band.toShort(), level.toShort())
            }
            effect.enabled = enabled
        }
    }
}
