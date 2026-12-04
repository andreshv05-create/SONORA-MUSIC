package app.sonora.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.scanner.ScanState

@Composable
fun HomeScreen(state: LibraryUiState, scan: ScanState, onAddFolder: () -> Unit, onAlbum: (String) -> Unit) {
    val recent = remember(state.index) { state.index.albums.sortedByDescending { it.addedAt }.take(12) }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xl),
    ) {
        val side = Modifier.padding(horizontal = SonoraSpacing.lg)
        ScreenTitle(stringResource(R.string.nav_home), side)
        Column(side) { ScanStatus(scan) }
        when {
            state.loading -> Unit
            state.folders.isEmpty() -> Column(side) {
                MessageCard(stringResource(R.string.empty_home), stringResource(R.string.add_folder), onAddFolder)
            }
            recent.isEmpty() -> if (!scan.running) {
                Column(side) { MessageCard(stringResource(R.string.no_audio_found)) }
            }
            else -> {
                Text(
                    stringResource(R.string.library_summary, state.index.songs.size, state.index.albums.size),
                    color = SonoraColors.TextSecondary,
                    modifier = side,
                )
                Text(stringResource(R.string.recently_added), style = MaterialTheme.typography.headlineSmall, modifier = side)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = SonoraSpacing.lg),
                    horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.lg),
                ) {
                    items(recent, key = { it.id }) { album ->
                        AlbumCard(album, { onAlbum(album.id) }, Modifier.width(156.dp))
                    }
                }
            }
        }
    }
}
