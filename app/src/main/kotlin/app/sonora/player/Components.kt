package app.sonora.player

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sonora.core.database.TrackEntity
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.scanner.Album
import app.sonora.media.scanner.AudioFiles
import app.sonora.media.scanner.LibraryIndex
import app.sonora.media.scanner.ScanState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val artCache = object : LruCache<String, ImageBitmap>(24 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024
}

private fun decodeArt(path: String, target: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= target) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

@Composable
fun Artwork(path: String?, modifier: Modifier = Modifier, targetPx: Int = 400) {
    val key = "$path@$targetPx"
    val image by produceState(initialValue = path?.let { artCache.get(key) }, key) {
        value = path?.let { file ->
            artCache.get(key) ?: withContext(Dispatchers.IO) { decodeArt(file, targetPx) }
                ?.also { artCache.put(key, it) }
        }
    }
    Box(
        modifier = modifier.clip(MaterialTheme.shapes.medium).background(SonoraColors.SurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        } else {
            Icon(painterResource(R.drawable.ic_library), contentDescription = null, tint = SonoraColors.TextDisabled)
        }
    }
}

@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.displaySmall, modifier = modifier.semantics { heading() })
}

@Composable
fun albumTitle(album: Album): String = album.title ?: stringResource(R.string.unknown_album)

@Composable
fun artistName(name: String?): String = when (name) {
    null -> stringResource(R.string.unknown_artist)
    LibraryIndex.VARIOUS -> stringResource(R.string.various_artists)
    else -> name
}

@Composable
fun AlbumCard(album: Album, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xs),
    ) {
        Artwork(album.artPath, Modifier.fillMaxWidth().aspectRatio(1f))
        Text(albumTitle(album), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            artistName(album.artist),
            style = MaterialTheme.typography.bodyMedium,
            color = SonoraColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun TrackRow(
    track: TrackEntity,
    showArt: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    status: String? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = SonoraSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showArt) {
            Artwork(track.artPath, Modifier.size(52.dp), targetPx = 140)
        } else {
            Text(
                text = track.trackNumber?.toString() ?: "·",
                color = SonoraColors.TextSecondary,
                modifier = Modifier.padding(horizontal = SonoraSpacing.sm),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = listOfNotNull(track.artist, AudioFiles.extension(track.fileName).uppercase(), detail).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = SonoraColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            status?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = SonoraColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        track.durationMs?.let {
            Text(formatDuration(it), style = MaterialTheme.typography.bodyMedium, color = SonoraColors.TextSecondary)
        }
    }
}

fun formatDuration(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$rest" else "$minutes:$rest"
}

@Composable
fun MessageCard(message: String, actionLabel: String? = null, onAction: () -> Unit = {}) {
    Surface(color = SonoraColors.SurfaceHigh, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(SonoraSpacing.xl), verticalArrangement = Arrangement.spacedBy(SonoraSpacing.lg)) {
            Text(message, color = SonoraColors.TextSecondary)
            if (actionLabel != null) Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
fun ScanStatus(state: ScanState) {
    Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
        if (state.running) {
            Text(stringResource(R.string.scanning, state.processed, state.total), color = SonoraColors.TextSecondary)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (state.failedFolders.isNotEmpty()) {
            Text(
                stringResource(R.string.scan_failed, state.failedFolders.joinToString()),
                color = SonoraColors.Error,
            )
        }
        if (state.unreadableFiles > 0) {
            Text(stringResource(R.string.scan_unreadable, state.unreadableFiles), color = SonoraColors.TextSecondary)
        }
    }
}
