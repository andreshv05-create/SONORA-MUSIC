package app.sonora.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import app.sonora.core.database.TrackEntity
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.scanner.Playlist
import app.sonora.media.scanner.possibleDuplicates

const val FAVORITES_KEY = "favorites"
const val HISTORY_KEY = "history"
const val DUPLICATES_KEY = "duplicates"

@Composable
fun ListsTab(state: LibraryUiState, onOpen: (String) -> Unit, onCreate: (String) -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm),
    ) {
        ListRow(stringResource(R.string.favorites), state.tracks(state.favorites).size) { onOpen(FAVORITES_KEY) }
        ListRow(stringResource(R.string.recently_played), state.tracks(state.history).size) { onOpen(HISTORY_KEY) }
        val duplicates = remember(state.index) { possibleDuplicates(state.index.songs).size }
        if (duplicates > 0) ListRow(stringResource(R.string.possible_duplicates), duplicates) { onOpen(DUPLICATES_KEY) }
        state.playlists.forEach { list ->
            ListRow(list.name, state.tracks(list.trackIds).size) { onOpen(list.id.toString()) }
        }
        Button(onClick = { creating = true }) { Text(stringResource(R.string.new_playlist)) }
    }
    if (creating) NameDialog(onDismiss = { creating = false }) {
        onCreate(it)
        creating = false
    }
}

@Composable
private fun ListRow(name: String, count: Int, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = SonoraSpacing.md)) {
        Text(name)
        Text(stringResource(R.string.song_count, count), color = SonoraColors.TextSecondary)
    }
}

@Composable
fun NameDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_playlist)) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun AddToPlaylistDialog(
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    onPick: (Long) -> Unit,
    onCreate: (String) -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    if (creating) {
        NameDialog(onDismiss, onCreate)
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_to_playlist)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                playlists.forEach { list ->
                    Text(list.name, Modifier.fillMaxWidth().clickable { onPick(list.id) }.padding(vertical = SonoraSpacing.md))
                }
            }
        },
        confirmButton = { TextButton(onClick = { creating = true }) { Text(stringResource(R.string.new_playlist)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Favoritos, historial o una lista propia. [onRemove] y [onDelete] son nulos cuando no aplican. */
@Composable
fun TrackListScreen(
    title: String,
    tracks: List<TrackEntity>,
    onBack: () -> Unit,
    onPlay: (List<TrackEntity>, Int) -> Unit,
    onRemove: ((String) -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    downloadable: Int = 0,
    onDownload: () -> Unit = {},
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(SonoraSpacing.lg)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
                ScreenTitle(title)
                Row(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md)) {
                    if (tracks.isNotEmpty()) Button(onClick = { onPlay(tracks, 0) }) { Text(stringResource(R.string.play)) }
                    if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete_playlist)) }
                }
                if (downloadable > 0) {
                    Button(onClick = onDownload) { Text(stringResource(R.string.download_all, downloadable)) }
                }
            }
        }
        itemsIndexed(tracks, key = { _, track -> track.id }) { position, track ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                TrackRow(track, showArt = true, onClick = { onPlay(tracks, position) }, modifier = Modifier.weight(1f))
                if (onRemove != null) TextButton(onClick = { onRemove(track.id) }) { Text(stringResource(R.string.remove)) }
            }
        }
    }
}
