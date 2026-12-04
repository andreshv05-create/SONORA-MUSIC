package app.sonora.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import app.sonora.core.database.TrackEntity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.AssistChip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.scanner.Artist

@Composable
fun SearchScreen(
    state: LibraryUiState,
    onAlbum: (String) -> Unit,
    onArtist: (Artist) -> Unit,
    onPlay: (List<TrackEntity>, Int) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query, state.index) { state.index.search(query) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(SonoraSpacing.lg), verticalArrangement = Arrangement.spacedBy(SonoraSpacing.md)) {
            ScreenTitle(stringResource(R.string.nav_search))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            )
            if (query.isNotBlank()) ExternalSearchRow(query)
            if (query.isNotBlank() && results.songs.isEmpty() && results.albums.isEmpty() && results.artists.isEmpty()) {
                Text(stringResource(R.string.no_results), color = SonoraColors.TextSecondary)
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = SonoraSpacing.lg)) {
            if (results.artists.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.tab_artists)) }
                items(results.artists, key = { "artist-" + it.albums.first().id }) { ArtistRow(it) { onArtist(it) } }
            }
            if (results.albums.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.tab_albums)) }
                items(results.albums, key = { "album-" + it.id }) { album ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onAlbum(album.id) }.padding(vertical = SonoraSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(album.artPath, Modifier.size(52.dp), targetPx = 140)
                        Column {
                            Text(albumTitle(album))
                            Text(artistName(album.artist), color = SonoraColors.TextSecondary)
                        }
                    }
                }
            }
            if (results.songs.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.tab_songs)) }
                itemsIndexed(results.songs, key = { _, track -> "song-" + track.id }) { position, track ->
                    TrackRow(track, showArt = true, onClick = { onPlay(results.songs, position) })
                }
            }
        }
    }
}

@Composable
private fun ExternalSearchRow(query: String) {
    val uriHandler = LocalUriHandler.current
    var failed by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xs)) {
        Text(stringResource(R.string.search_in_services), color = SonoraColors.TextSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
            items(ExternalSearch.entries.toList()) { service ->
                AssistChip(
                    onClick = { failed = runCatching { uriHandler.openUri(service.url(query)) }.isFailure },
                    label = { Text(service.label) },
                    shape = CircleShape,
                )
            }
        }
        if (failed) Text(stringResource(R.string.cannot_open), color = SonoraColors.Error)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = SonoraSpacing.md))
}
