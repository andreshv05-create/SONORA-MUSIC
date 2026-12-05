package app.sonora.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.playback.EqualizerSettings
import java.util.Locale

@Composable
fun EqualizerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { EqualizerSettings(context) }
    val info = remember { settings.info() }
    var enabled by remember { mutableStateOf(settings.enabled) }
    var levels by remember {
        mutableStateOf(List(info?.frequenciesHz?.size ?: 0) { settings.levels.getOrNull(it) ?: 0 })
    }
    fun update(values: List<Int>) {
        levels = values
        settings.levels = values
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm),
    ) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
        ScreenTitle(stringResource(R.string.equalizer))
        if (info == null) {
            Text(stringResource(R.string.equalizer_unavailable), color = SonoraColors.Error)
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.equalizer_enable), Modifier.weight(1f))
            Switch(enabled, {
                enabled = it
                settings.enabled = it
            })
        }
        info.frequenciesHz.forEachIndexed { band, hz ->
            val frequency = if (hz >= 1000) String.format(Locale.US, "%.1f kHz", hz / 1000f) else "$hz Hz"
            Text("$frequency · " + String.format(Locale.US, "%+.1f dB", levels[band] / 100f))
            Slider(
                value = levels[band].toFloat(),
                onValueChange = { value -> update(levels.toMutableList().also { it[band] = value.toInt() }) },
                valueRange = info.minLevel.toFloat()..info.maxLevel.toFloat(),
                enabled = enabled,
            )
        }
        OutlinedButton(onClick = { update(List(levels.size) { 0 }) }) { Text(stringResource(R.string.equalizer_reset)) }
    }
}
