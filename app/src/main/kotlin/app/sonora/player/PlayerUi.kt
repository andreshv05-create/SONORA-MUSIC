package app.sonora.player

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.sonora.core.designsystem.SonoraAppearance
import app.sonora.core.designsystem.SonoraColors
import app.sonora.media.scanner.LyricLine
import app.sonora.media.scanner.Lrc
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.playback.PlaybackProblem
import app.sonora.media.playback.PlayerConnection
import app.sonora.media.playback.PlayerState
import app.sonora.media.playback.Repeat
import kotlinx.coroutines.delay

@Composable
private fun rememberPosition(player: PlayerConnection, state: PlayerState): State<Long> =
    produceState(player.positionMs(), state.current?.id) {
        while (true) {
            value = player.positionMs()
            delay(500)
        }
    }

@Composable
private fun ControlButton(
    @DrawableRes icon: Int,
    @StringRes description: Int,
    onClick: () -> Unit,
    active: Boolean = true,
    size: Dp = 28.dp,
) {
    IconButton(onClick = onClick) {
        Icon(
            painterResource(icon),
            contentDescription = stringResource(description),
            tint = if (active) SonoraColors.TextPrimary else SonoraColors.TextDisabled,
            modifier = Modifier.size(size),
        )
    }
}

@Composable
fun problemText(problem: PlaybackProblem): String = stringResource(
    when (problem) {
        PlaybackProblem.UNSUPPORTED_FORMAT -> R.string.unsupported_format
        PlaybackProblem.CANNOT_PLAY -> R.string.cannot_play
    },
)

@Composable
fun MiniPlayer(player: PlayerConnection, state: PlayerState, onOpen: () -> Unit) {
    val item = state.current ?: return
    val position by rememberPosition(player, state)
    Surface(
        color = SonoraColors.SurfaceHigh,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SonoraSpacing.sm),
    ) {
        Column(Modifier.clickable(onClick = onOpen)) {
            Row(
                Modifier.padding(SonoraSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
            ) {
                Artwork(item.artPath, Modifier.size(48.dp), targetPx = 140)
                Column(Modifier.weight(1f)) {
                    Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        state.error?.let { problemText(it) } ?: item.artist ?: stringResource(R.string.unknown_artist),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.error != null) SonoraColors.Error else SonoraColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ControlButton(
                    if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                    if (state.isPlaying) R.string.pause else R.string.play,
                    player::togglePlay,
                )
                ControlButton(R.drawable.ic_next, R.string.next, player::next)
            }
            LinearProgressIndicator(
                progress = { if (state.durationMs > 0) position.toFloat() / state.durationMs else 0f },
                modifier = Modifier.fillMaxWidth().padding(horizontal = SonoraSpacing.lg),
            )
        }
    }
}

@Composable
fun PlayerScreen(
    player: PlayerConnection,
    state: PlayerState,
    format: String?,
    isFavorite: Boolean,
    onFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    download: DownloadControl?,
    license: String?,
    lyrics: suspend (String) -> List<LyricLine>,
    onClose: () -> Unit,
) {
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    val item = state.current
    Column(Modifier.fillMaxSize().padding(horizontal = SonoraSpacing.xl)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ControlButton(R.drawable.ic_back, R.string.back, onClose)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    showLyrics = !showLyrics
                    showQueue = false
                }) {
                    Text(
                        stringResource(R.string.lyrics),
                        color = if (showLyrics) SonoraColors.TextPrimary else SonoraColors.TextSecondary,
                    )
                }
                ControlButton(
                    R.drawable.ic_queue,
                    R.string.queue,
                    {
                        showQueue = !showQueue
                        showLyrics = false
                    },
                    active = showQueue,
                )
            }
        }
        if (item == null) {
            MessageCard(stringResource(R.string.nothing_playing))
            return@Column
        }
        if (showQueue) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = SonoraSpacing.sm)) {
                itemsIndexed(state.queue) { index, queued ->
                    Column(
                        Modifier.fillMaxWidth().clickable { player.skipTo(index) }.padding(vertical = SonoraSpacing.md),
                    ) {
                        Text(
                            queued.title,
                            fontWeight = if (index == state.index) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            queued.artist ?: stringResource(R.string.unknown_artist),
                            style = MaterialTheme.typography.bodyMedium,
                            color = SonoraColors.TextSecondary,
                        )
                    }
                }
            }
        } else if (showLyrics) {
            LyricsView(player, state, lyrics, Modifier.weight(1f))
        } else {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Artwork(
                    item.artPath,
                    Modifier.weight(1f, fill = false).aspectRatio(1f).align(Alignment.CenterHorizontally)
                        .then(if (SonoraAppearance.roundArtwork) Modifier.clip(CircleShape) else Modifier),
                    targetPx = 900,
                )
            }
        }
        Text(item.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(item.artist ?: stringResource(R.string.unknown_artist), color = SonoraColors.TextSecondary)
        format?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = SonoraColors.TextSecondary) }
        license?.let {
            Text(
                stringResource(R.string.license, it),
                style = MaterialTheme.typography.labelMedium,
                color = SonoraColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        state.error?.let { Text(problemText(it), color = SonoraColors.Error) }
        download?.let {
            if (it.failed) Text(stringResource(R.string.download_failed), color = SonoraColors.Error)
            TextButton(onClick = it.onClick) { Text(stringResource(it.label)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
            TextButton(onClick = onFavorite) {
                Text(stringResource(if (isFavorite) R.string.remove_favorite else R.string.add_favorite))
            }
            TextButton(onClick = onAddToPlaylist) { Text(stringResource(R.string.add_to_playlist)) }
        }
        SeekBar(player, state)
        Row(
            Modifier.fillMaxWidth().padding(bottom = SonoraSpacing.xl),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ControlButton(R.drawable.ic_shuffle, R.string.shuffle, player::toggleShuffle, active = state.shuffle)
            ControlButton(R.drawable.ic_previous, R.string.previous, player::previous, size = 36.dp)
            IconButton(
                onClick = player::togglePlay,
                modifier = Modifier.size(72.dp).clip(CircleShape).background(SonoraColors.Accent),
            ) {
                Icon(
                    painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = stringResource(if (state.isPlaying) R.string.pause else R.string.play),
                    tint = SonoraColors.OnAccent,
                    modifier = Modifier.size(36.dp),
                )
            }
            ControlButton(R.drawable.ic_next, R.string.next, player::next, size = 36.dp)
            ControlButton(
                if (state.repeat == Repeat.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                when (state.repeat) {
                    Repeat.OFF -> R.string.repeat_off
                    Repeat.ALL -> R.string.repeat_all
                    Repeat.ONE -> R.string.repeat_one
                },
                player::cycleRepeat,
                active = state.repeat != Repeat.OFF,
            )
        }
    }
}

@Composable
private fun LyricsView(
    player: PlayerConnection,
    state: PlayerState,
    load: suspend (String) -> List<LyricLine>,
    modifier: Modifier,
) {
    val id = state.current?.id ?: return
    // Null mientras se busca el archivo.
    val lines by produceState<List<LyricLine>?>(null, id) {
        value = null
        value = load(id)
    }
    val position by rememberPosition(player, state)
    val list = rememberLazyListState()
    val found = lines ?: return Column(modifier) {}
    val active = Lrc.activeLine(found, position)
    LaunchedEffect(id, active) {
        if (active >= 0) list.animateScrollToItem((active - 2).coerceAtLeast(0))
    }
    if (found.isEmpty()) {
        Column(modifier, verticalArrangement = Arrangement.Center) {
            Text(stringResource(R.string.no_lyrics), color = SonoraColors.TextSecondary)
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = SonoraSpacing.lg)) {
        itemsIndexed(found) { index, line ->
            Text(
                line.text.ifEmpty { "♪" },
                style = MaterialTheme.typography.titleMedium,
                color = if (index == active || line.timeMs == null) SonoraColors.TextPrimary else SonoraColors.TextDisabled,
                modifier = Modifier.fillMaxWidth()
                    .clickable(enabled = line.timeMs != null) { line.timeMs?.let(player::seekTo) }
                    .padding(vertical = SonoraSpacing.sm),
            )
        }
    }
}

@Composable
private fun SeekBar(player: PlayerConnection, state: PlayerState) {
    val position by rememberPosition(player, state)
    var dragging by remember(state.current?.id) { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.coerceAtLeast(1L).toFloat()
    val shown = dragging ?: position.toFloat().coerceIn(0f, duration)
    Slider(
        value = shown,
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            dragging?.let { player.seekTo(it.toLong()) }
            dragging = null
        },
        valueRange = 0f..duration,
        enabled = state.durationMs > 0,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatDuration(shown.toLong()), style = MaterialTheme.typography.labelMedium, color = SonoraColors.TextSecondary)
        Text(formatDuration(state.durationMs), style = MaterialTheme.typography.labelMedium, color = SonoraColors.TextSecondary)
    }
}
