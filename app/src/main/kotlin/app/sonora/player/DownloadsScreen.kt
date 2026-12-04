package app.sonora.player

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.FlowRow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sonora.core.database.DownloadEntity
import app.sonora.core.database.DownloadTaskEntity
import app.sonora.core.database.TrackEntity
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.repository.api.Problem
import app.sonora.repository.manager.ExportResult
import app.sonora.repository.manager.RepositoryManager
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Administrador de descargas: cola, completadas, límite simultáneo y respaldo. */
@Composable
fun DownloadsScreen(state: LibraryUiState, manager: RepositoryManager, onBack: () -> Unit) {
    val queue by manager.queue.collectAsStateWithLifecycle(emptyList())
    val downloads by manager.downloads.collectAsStateWithLifecycle(emptyList())
    var limit by remember { mutableIntStateOf(manager.downloadLimit) }
    var exporting by remember { mutableStateOf(false) }
    var exported by remember { mutableStateOf<ExportResult?>(null) }
    var exportFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            exporting = true
            exported = null
            exportFailed = false
            scope.launch {
                try {
                    exported = manager.exportDownloads(uri)
                } catch (e: Exception) {
                    exportFailed = true
                } finally {
                    exporting = false
                }
            }
        }
    }
    val active = queue.filter { it.status == RepositoryManager.QUEUED || it.status == RepositoryManager.RUNNING }
    val paused = queue.filter { it.status == RepositoryManager.PAUSED }
    val failed = queue.filter { it.status == RepositoryManager.FAILED }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
                ScreenTitle(stringResource(R.string.downloads_title))
                Text(stringResource(R.string.simultaneous), color = SonoraColors.TextSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                    (1..RepositoryManager.MAX_LIMIT).forEach { option ->
                        FilterChip(
                            selected = limit == option,
                            onClick = {
                                limit = option
                                manager.downloadLimit = option
                            },
                            label = { Text(option.toString()) },
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                    if (active.isNotEmpty()) {
                        OutlinedButton(onClick = { manager.pauseDownloads(active.map { it.trackId }) }) {
                            Text(stringResource(R.string.pause_all))
                        }
                    }
                    if (paused.isNotEmpty()) {
                        OutlinedButton(onClick = { manager.resumeDownloads(paused.map { it.trackId }) }) {
                            Text(stringResource(R.string.resume_all))
                        }
                    }
                    if (failed.isNotEmpty()) {
                        OutlinedButton(onClick = { manager.resumeDownloads(failed.map { it.trackId }) }) {
                            Text(stringResource(R.string.retry_failed))
                        }
                    }
                    if (queue.isNotEmpty()) {
                        TextButton(onClick = { manager.cancelDownloads(queue.map { it.trackId }) }) {
                            Text(stringResource(R.string.cancel_all))
                        }
                    }
                }
                NotificationButton()
            }
        }
        if (queue.isEmpty() && downloads.isEmpty()) {
            item { Text(stringResource(R.string.no_downloads), color = SonoraColors.TextSecondary) }
        }
        items(queue, key = { "queue-" + it.trackId }) { task ->
            QueueItem(task, state.track(task.trackId), state, manager)
        }
        if (downloads.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                    Text(
                        stringResource(R.string.completed_count, downloads.size),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(stringResource(R.string.storage_note), color = SonoraColors.TextSecondary)
                    Button(onClick = { folder.launch(null) }, enabled = !exporting) {
                        Text(stringResource(if (exporting) R.string.exporting else R.string.export_downloads))
                    }
                    exported?.let { Text(stringResource(R.string.export_result, it.copied, it.skipped, it.failed)) }
                    if (exportFailed) Text(stringResource(R.string.export_failed), color = SonoraColors.Error)
                }
            }
        }
        items(downloads.sortedByDescending { it.downloadedAt }, key = { "done-" + it.trackId }) { download ->
            CompletedItem(download, state.track(download.trackId), state) { manager.removeDownload(download.trackId) }
        }
    }
}

@Composable
private fun DownloadCard(content: @Composable () -> Unit) {
    Surface(color = SonoraColors.Surface, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(SonoraSpacing.lg), verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xs)) {
            content()
        }
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = SonoraColors.TextSecondary)
}

@Composable
private fun QueueItem(task: DownloadTaskEntity, track: TrackEntity?, state: LibraryUiState, manager: RepositoryManager) {
    val ids = listOf(task.trackId)
    DownloadCard {
        Text(track?.title ?: task.trackId)
        track?.let { state.sourceName(it) }?.let { Detail(it) }
        val status = stringResource(
            when (task.status) {
                RepositoryManager.RUNNING -> R.string.state_running
                RepositoryManager.PAUSED -> R.string.state_paused
                RepositoryManager.FAILED -> R.string.state_failed
                else -> R.string.state_queued
            },
        )
        val size = task.total.takeIf { it > 0 } ?: track?.sizeBytes?.takeIf { it > 0 }
        Detail(
            listOfNotNull(
                status,
                if (task.bytes > 0) formatBytes(task.bytes) + (size?.let { " / " + formatBytes(it) } ?: "") else size?.let(::formatBytes),
                if (task.status == RepositoryManager.RUNNING && task.speed > 0) formatBytes(task.speed) + "/s" else null,
                if (task.status == RepositoryManager.RUNNING) {
                    secondsLeft(task.bytes, task.total, task.speed)?.let {
                        stringResource(R.string.time_left, formatDuration(it * 1000))
                    }
                } else {
                    null
                },
            ).joinToString(" · "),
        )
        if (task.total > 0) {
            LinearProgressIndicator(
                progress = { (task.bytes.toFloat() / task.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (task.status == RepositoryManager.RUNNING) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (task.status == RepositoryManager.FAILED) {
            Problem.entries.firstOrNull { it.name == task.error }?.let {
                Text(problemMessage(it), color = SonoraColors.Error)
            }
        }
        FlowRow {
            when (task.status) {
                RepositoryManager.PAUSED -> TextButton(onClick = { manager.resumeDownloads(ids) }) {
                    Text(stringResource(R.string.resume))
                }
                RepositoryManager.FAILED -> TextButton(onClick = { manager.resumeDownloads(ids) }) {
                    Text(stringResource(R.string.retry))
                }
                else -> TextButton(onClick = { manager.pauseDownloads(ids) }) { Text(stringResource(R.string.pause)) }
            }
            TextButton(onClick = { manager.cancelDownloads(ids) }) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun CompletedItem(download: DownloadEntity, track: TrackEntity?, state: LibraryUiState, onDelete: () -> Unit) {
    val details by produceState<String?>(null, download.path) {
        value = withContext(Dispatchers.IO) { audioDetails(File(download.path), track?.durationMs) }
    }
    DownloadCard {
        Text(track?.title ?: download.trackId)
        track?.let { state.sourceName(it) }?.let { Detail(it) }
        Detail(stringResource(R.string.state_completed) + " · " + formatBytes(download.sizeBytes))
        details?.let { Detail(it) }
        Detail(download.path)
        TextButton(onClick = onDelete) { Text(stringResource(R.string.remove_download)) }
    }
}

/** Datos leídos del propio archivo. Lo que Android no informa no se muestra. */
private fun audioDetails(file: File, durationMs: Long?): String? = runCatching {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
            .first { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        fun number(key: String) = if (format.containsKey(key)) format.getInteger(key) else null
        val reported = number(MediaFormat.KEY_BIT_RATE)?.takeIf { it > 0 }?.let { "${it / 1000} kbps" }
        val average = durationMs?.takeIf { it > 0 }?.let { "≈ ${file.length() * 8 / it} kbps" }
        listOfNotNull(
            file.extension.uppercase(),
            // Para FLAC y WAV Android informa el audio ya decodificado ("raw"), que no es el códec del archivo.
            format.getString(MediaFormat.KEY_MIME)?.removePrefix("audio/")?.takeIf { it != "raw" },
            number(MediaFormat.KEY_SAMPLE_RATE)?.let { String.format(Locale.ROOT, "%.1f kHz", it / 1000.0) },
            number(MediaFormat.KEY_CHANNEL_COUNT)?.let { "$it ch" },
            reported ?: average,
        ).joinToString(" · ")
    } finally {
        extractor.release()
    }
}.getOrNull()

/** Desde Android 13 el aviso de progreso necesita permiso; sin él las descargas siguen igual. */
@Composable
private fun NotificationButton() {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    if (!granted) {
        TextButton(onClick = { request.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
            Text(stringResource(R.string.show_progress_notification))
        }
    }
}
