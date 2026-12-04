package app.sonora.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.sonora.core.database.TrackEntity
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing

/** Elegir varias canciones (o todas) para descargarlas juntas. */
@Composable
fun SelectScreen(
    title: String,
    tracks: List<TrackEntity>,
    onBack: () -> Unit,
    onDownload: (List<String>) -> Unit,
) {
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    val selected = tracks.map { it.id }.filter { it in chosen }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(SonoraSpacing.lg)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
                ScreenTitle(title)
                if (tracks.isEmpty()) {
                    Text(stringResource(R.string.nothing_to_download), color = SonoraColors.TextSecondary)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md)) {
                        TextButton(onClick = { chosen = tracks.mapTo(HashSet()) { it.id } }) {
                            Text(stringResource(R.string.select_all))
                        }
                        Button(onClick = { onDownload(selected) }, enabled = selected.isNotEmpty()) {
                            Text(stringResource(R.string.download_selected, selected.size))
                        }
                    }
                }
            }
        }
        items(tracks, key = { it.id }) { track ->
            val toggle = { chosen = if (track.id in chosen) chosen - track.id else chosen + track.id }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = track.id in chosen, onCheckedChange = { toggle() })
                TrackRow(track, showArt = true, onClick = toggle, modifier = Modifier.weight(1f), status = technicalInfo(track))
            }
        }
    }
}
