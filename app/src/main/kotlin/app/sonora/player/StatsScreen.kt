package app.sonora.player

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.sonora.core.database.TrackEntity
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing

@Composable
fun StatsScreen(state: LibraryUiState, onBack: () -> Unit, onPlay: (List<TrackEntity>, Int) -> Unit) {
    val songs = remember(state) {
        state.plays.entries.sortedByDescending { it.value }.mapNotNull { state.track(it.key) }
    }
    val artists = remember(state) {
        songs.filter { it.artist != null }.groupBy { it.artist!! }
            .map { (artist, list) -> artist to list.sumOf { state.plays[it.id] ?: 0 } }
            .sortedByDescending { it.second }.take(10)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(SonoraSpacing.lg)) {
        item {
            TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
            ScreenTitle(stringResource(R.string.stats))
            Text(
                stringResource(R.string.stats_total, songs.sumOf { state.plays[it.id] ?: 0 }),
                color = SonoraColors.TextSecondary,
            )
        }
        if (songs.isEmpty()) return@LazyColumn
        item { Text(stringResource(R.string.top_songs), style = MaterialTheme.typography.titleMedium) }
        val top = songs.take(20)
        itemsIndexed(top, key = { _, track -> track.id }) { position, track ->
            TrackRow(
                track,
                showArt = true,
                onClick = { onPlay(top, position) },
                detail = stringResource(R.string.play_count, state.plays[track.id] ?: 0),
            )
        }
        item { Text(stringResource(R.string.top_artists), style = MaterialTheme.typography.titleMedium) }
        items(artists) { (artist, count) ->
            Text("$artist · " + stringResource(R.string.play_count, count))
        }
    }
}
