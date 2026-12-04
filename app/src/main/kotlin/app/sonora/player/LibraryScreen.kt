package app.sonora.player

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyRow
import app.sonora.media.scanner.AudioFiles
import app.sonora.media.scanner.folderOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import app.sonora.core.database.TrackEntity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.scanner.Artist
import app.sonora.media.scanner.ScanState

private enum class Tab(@StringRes val label: Int) {
    ALBUMS(R.string.tab_albums), SONGS(R.string.tab_songs), ARTISTS(R.string.tab_artists), LISTS(R.string.tab_lists)
}

@Composable
fun LibraryScreen(state: LibraryUiState, scan: ScanState, onAlbum: (String) -> Unit, onArtist: (Artist) -> Unit, onPlay: (List<TrackEntity>, Int) -> Unit, onList: (String) -> Unit, onCreateList: (String) -> Unit) {
    var format by rememberSaveable { mutableStateOf<String?>(null) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(Tab.ALBUMS) }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(SonoraSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
        ) {
            ScreenTitle(stringResource(R.string.nav_library))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                Tab.entries.forEach {
                    FilterChip(
                        selected = tab == it,
                        onClick = { tab = it },
                        label = { Text(stringResource(it.label)) },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SonoraColors.Accent,
                            selectedLabelColor = SonoraColors.OnAccent,
                        ),
                    )
                }
            }
            ScanStatus(scan)
            if (!state.loading && state.index.songs.isEmpty() && !scan.running) {
                MessageCard(stringResource(R.string.empty_library))
            }
        }
        val padding = PaddingValues(horizontal = SonoraSpacing.lg, vertical = SonoraSpacing.sm)
        when (tab) {
            Tab.ALBUMS -> LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = padding,
                horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xl),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(state.index.albums, key = { it.id }) { AlbumCard(it, { onAlbum(it.id) }) }
            }
            Tab.SONGS -> {
                val shown = SongFilter(format, genre, source).apply(state.index.songs)
                val local = stringResource(R.string.this_phone)
                Column {
                    FilterRow(state.index.songs.map(::sourceOf), source, { key ->
                        if (key == LOCAL) local else state.servers.firstOrNull { folderOf(it.id) == key }?.name ?: key
                    }) { source = it }
                    FilterRow(state.index.songs.map { AudioFiles.extension(it.fileName) }, format, { it.uppercase() }) { format = it }
                    FilterRow(state.index.songs.mapNotNull { it.genre }, genre, { it }) { genre = it }
                    LazyColumn(contentPadding = padding, modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(shown, key = { _, track -> track.id }) { position, track ->
                            TrackRow(track, showArt = true, onClick = { onPlay(shown, position) })
                        }
                    }
                }
            }
            Tab.ARTISTS -> LazyColumn(contentPadding = padding, modifier = Modifier.fillMaxSize()) {
                items(state.index.artists, key = { it.albums.first().id }) { ArtistRow(it) { onArtist(it) } }
            }
            Tab.LISTS -> ListsTab(state, onList, onCreateList)
        }
    }
}

/** Solo aparece cuando hay al menos dos valores entre los que elegir. */
@Composable
private fun FilterRow(values: List<String>, selected: String?, label: (String) -> String, onSelect: (String?) -> Unit) {
    val options = values.filter { it.isNotBlank() }.distinct().sorted()
    if (options.size < 2 && selected == null) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = SonoraSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm),
    ) {
        items(options) { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(if (option == selected) null else option) },
                label = { Text(label(option)) },
                shape = CircleShape,
            )
        }
    }
}

@Composable
fun ArtistRow(artist: Artist, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = SonoraSpacing.md)) {
        Text(artistName(artist.name))
        Text(stringResource(R.string.album_count, artist.albums.size), color = SonoraColors.TextSecondary)
    }
}
