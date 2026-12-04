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
import androidx.compose.material3.TextButton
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
import app.sonora.media.scanner.AudioFiles
import app.sonora.media.scanner.LibraryIndex
import app.sonora.media.scanner.mergeCopies
import app.sonora.core.database.folderOf
import androidx.compose.material3.FilterChip

@Composable
fun SearchScreen(
    state: LibraryUiState,
    onAlbum: (String) -> Unit,
    onArtist: (Artist) -> Unit,
    onPlay: (List<TrackEntity>, Int) -> Unit,
    onList: (Long) -> Unit,
    onDownload: (List<String>) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var format by rememberSaveable { mutableStateOf<String?>(null) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(SongSort.RELEVANCE) }
    val results = remember(query, state.index) { state.index.search(query) }
    val playlists = remember(query, state.playlists) {
        val text = LibraryIndex.normalize(query)
        if (text.isEmpty()) emptyList() else state.playlists.filter { text in LibraryIndex.normalize(it.name) }
    }
    // Copias de una misma canción: primero la descargada, luego la del teléfono y después por prioridad.
    val rank = { track: TrackEntity ->
        if (track.id in state.downloaded) -1 else state.repositoryOf(track)?.priority ?: 0
    }
    val songs = remember(results, format, genre, source, sort, state.servers, state.downloaded) {
        val filtered = SongFilter(format, genre, source).apply(results.songs)
        sortSongs(mergeCopies(filtered, rank).map { it.track }, sort)
    }
    val copies = remember(results, format, genre, source, state.servers, state.downloaded) {
        mergeCopies(SongFilter(format, genre, source).apply(results.songs), rank)
            .associate { it.track.id to it.alternatives }
    }
    val local = stringResource(R.string.this_phone)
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
            if (query.isNotBlank() && results.songs.isEmpty() && results.albums.isEmpty() && results.artists.isEmpty() &&
                playlists.isEmpty()
            ) {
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
            if (playlists.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.tab_lists)) }
                items(playlists, key = { "list-" + it.id }) { playlist ->
                    Text(
                        playlist.name,
                        Modifier.fillMaxWidth().clickable { onList(playlist.id) }.padding(vertical = SonoraSpacing.md),
                    )
                }
            }
            if (results.songs.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.tab_songs)) }
                item {
                    Column {
                        FilterRow(results.songs.map(::sourceOf), source, { key ->
                            if (key == LOCAL) local else state.servers.firstOrNull { folderOf(it.id) == key }?.name ?: key
                        }) { source = it }
                        FilterRow(results.songs.map { AudioFiles.extension(it.fileName) }, format, { it.uppercase() }) { format = it }
                        FilterRow(results.songs.mapNotNull { it.genre }, genre, { it }) { genre = it }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                            items(SongSort.entries.toList()) { option ->
                                FilterChip(
                                    selected = sort == option,
                                    onClick = { sort = option },
                                    label = { Text(stringResource(sortLabel(option))) },
                                    shape = CircleShape,
                                )
                            }
                        }
                    }
                }
                val pending = pendingDownloads(state, songs)
                if (query.isNotBlank() && pending.size > 1) {
                    item {
                        TextButton(onClick = { onDownload(pending) }) {
                            Text(stringResource(R.string.download_all, pending.size))
                        }
                    }
                }
                itemsIndexed(songs, key = { _, track -> "song-" + track.id }) { position, track ->
                    val extra = copies[track.id] ?: 0
                    val detail = listOfNotNull(
                        state.sourceName(track),
                        if (extra > 0) stringResource(R.string.more_sources, extra) else null,
                    ).joinToString(" · ").ifEmpty { null }
                    val available = stringResource(
                        when {
                            track.id in state.downloaded -> R.string.available_downloaded
                            state.repositoryOf(track) == null -> R.string.available_local
                            state.repositoryOf(track)?.lastError != null -> R.string.available_offline
                            state.canDownload(track) -> R.string.available_download
                            else -> R.string.available_stream
                        },
                    )
                    TrackRow(
                        track,
                        showArt = true,
                        onClick = { onPlay(songs, position) },
                        detail = detail,
                        status = technicalInfo(track) + " · " + available,
                    )
                }
            }
        }
    }
}

private fun sortLabel(sort: SongSort): Int = when (sort) {
    SongSort.RELEVANCE -> R.string.sort_relevance
    SongSort.TITLE -> R.string.sort_title
    SongSort.ARTIST -> R.string.sort_artist
    SongSort.ALBUM -> R.string.sort_album
    SongSort.YEAR -> R.string.sort_year
    SongSort.RECENT -> R.string.sort_recent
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
