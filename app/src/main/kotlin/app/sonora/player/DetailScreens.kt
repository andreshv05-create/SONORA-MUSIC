package app.sonora.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.scanner.Album
import app.sonora.media.scanner.Artist

@Composable
private fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
    }
}

@Composable
fun AlbumScreen(
    album: Album,
    onBack: () -> Unit,
    downloadable: Int,
    onDownload: () -> Unit,
    onPlay: (Int, Boolean) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(SonoraSpacing.lg)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                BackButton(onBack)
                Artwork(album.artPath, Modifier.fillMaxWidth().aspectRatio(1f), targetPx = 900)
                Text(albumTitle(album), style = MaterialTheme.typography.headlineSmall)
                Text(
                    listOfNotNull(
                        artistName(album.artist),
                        album.year?.toString(),
                        formatDuration(album.tracks.sumOf { it.durationMs ?: 0L }),
                    ).joinToString(" · "),
                    color = SonoraColors.TextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md)) {
                    Button(onClick = { onPlay(0, false) }) { Text(stringResource(R.string.play)) }
                    OutlinedButton(onClick = { onPlay(0, true) }) { Text(stringResource(R.string.shuffle)) }
                }
                if (downloadable > 0) {
                    OutlinedButton(onClick = onDownload) { Text(stringResource(R.string.download_album, downloadable)) }
                }
            }
        }
        itemsIndexed(album.tracks, key = { _, track -> track.id }) { position, track ->
            TrackRow(track, showArt = false, onClick = { onPlay(position, false) })
        }
    }
}

@Composable
fun ArtistScreen(artist: Artist, onBack: () -> Unit, onAlbum: (String) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(SonoraSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xl),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                BackButton(onBack)
                ScreenTitle(artistName(artist.name))
            }
        }
        items(artist.albums, key = { it.id }) { AlbumCard(it, { onAlbum(it.id) }) }
    }
}
