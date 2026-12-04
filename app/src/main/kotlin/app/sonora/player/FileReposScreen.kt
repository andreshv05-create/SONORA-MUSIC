package app.sonora.player

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import app.sonora.repository.files.FileDownloader
import app.sonora.repository.files.FileRepositories
import app.sonora.repository.files.FileRepository
import app.sonora.repository.files.FileStatus
import app.sonora.repository.files.RemoteFile
import app.sonora.repository.files.UnsafeArchive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Repositorios de archivos: analizar una dirección y descargar su contenido. No instala ni ejecuta nada. */
@Composable
fun FileReposScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { FileRepositories.get(context) }
    val repositories by manager.repositories.collectAsStateWithLifecycle()
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = repositories.firstOrNull { it.id == openId }
    if (open != null) {
        androidx.activity.compose.BackHandler { openId = null }
        RepositoryDetail(open, manager) { openId = null }
    } else {
        RepositoryList(repositories, manager, onBack) { openId = it }
    }
}

@Composable
private fun RepositoryList(
    repositories: List<FileRepository>,
    manager: FileRepositories,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    // El token vive solo en memoria mientras se escribe.
    var token by remember { mutableStateOf("") }
    var allowHttp by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    val scope = rememberCoroutineScope()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
                ScreenTitle(stringResource(R.string.file_repositories))
                Text(stringResource(R.string.file_repositories_note), color = SonoraColors.TextSecondary)
                OutlinedTextField(
                    url, { url = it },
                    label = { Text(stringResource(R.string.file_url)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    token, { token = it },
                    label = { Text(stringResource(R.string.file_token)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.file_allow_http), Modifier.weight(1f))
                    Switch(allowHttp, { allowHttp = it })
                }
                Button(
                    enabled = url.isNotBlank() && !busy,
                    onClick = {
                        busy = true
                        problem = null
                        scope.launch {
                            try {
                                val id = manager.analyze(url, token, allowHttp)
                                url = ""
                                token = ""
                                onOpen(id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: SourceException) {
                                problem = e.problem
                            } catch (e: Exception) {
                                problem = Problem.SERVER_ERROR
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(stringResource(if (busy) R.string.file_analyzing else R.string.file_analyze)) }
                problem?.let { Text(problemMessage(it), color = SonoraColors.Error) }
            }
        }
        items(repositories, key = { it.id }) { repository ->
            Panel(Modifier.clickable { onOpen(repository.id) }) {
                Text(repository.name, style = MaterialTheme.typography.titleMedium)
                Muted(counts(repository))
            }
        }
    }
}

@Composable
private fun RepositoryDetail(repository: FileRepository, manager: FileRepositories, onBack: () -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val exportedText = stringResource(R.string.file_exported)
    val extractedText = stringResource(R.string.file_extracted)
    val exportFailed = stringResource(R.string.export_failed)
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            scope.launch {
                message = try {
                    exportedText.format(manager.export(repository.id, uri))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    exportFailed
                }
            }
        }
    }
    val files = repository.files
    val available = files.count { it.status == FileStatus.AVAILABLE }
    val failed = files.count { it.status == FileStatus.FAILED }
    val queued = files.count { it.status == FileStatus.QUEUED || it.status == FileStatus.DOWNLOADING }
    val done = files.count { it.status == FileStatus.DONE }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xs)) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
                ScreenTitle(repository.name)
                if (repository.description.isNotEmpty()) Muted(repository.description)
                Muted(listOf(repository.author, repository.version).filter { it.isNotEmpty() }.joinToString(" · "))
                Muted(repository.url)
                Text(counts(repository))
                repository.notes.forEach { Text(it, color = SonoraColors.Error) }
                if (queued > 0) {
                    LinearProgressIndicator(
                        progress = { done.toFloat() / (done + queued + failed) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
                    if (available > 0) {
                        Button(onClick = { manager.download(repository.id) }) {
                            Text(stringResource(R.string.file_download_all, available))
                        }
                    }
                    if (failed > 0) {
                        OutlinedButton(onClick = { manager.retryFailed(repository.id) }) {
                            Text(stringResource(R.string.retry_failed))
                        }
                    }
                    if (queued > 0) {
                        OutlinedButton(onClick = { manager.cancel(repository.id) }) {
                            Text(stringResource(R.string.cancel_all))
                        }
                    }
                    if (done > 0) {
                        OutlinedButton(onClick = { folder.launch(null) }) { Text(stringResource(R.string.file_export)) }
                    }
                }
                FlowRow {
                    TextButton(onClick = { showHistory = !showHistory }) { Text(stringResource(R.string.file_history)) }
                    TextButton(onClick = {
                        manager.delete(repository.id)
                        onBack()
                    }) { Text(stringResource(R.string.file_delete)) }
                }
                if (showHistory) repository.history.take(30).forEach { Muted(it) }
                message?.let { Text(it) }
            }
        }
        items(files, key = { it.path }) { file ->
            FileRow(
                file,
                onDownload = { manager.download(repository.id, listOf(file.path)) },
                onExtract = {
                    scope.launch {
                        message = try {
                            val result = manager.extract(repository.id, file.path)
                            extractedText.format(result.files, result.excluded)
                        } catch (e: UnsafeArchive) {
                            e.message
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            exportFailed
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun FileRow(file: RemoteFile, onDownload: () -> Unit, onExtract: () -> Unit) {
    Panel {
        Text(file.path)
        val status = stringResource(
            when (file.status) {
                FileStatus.AVAILABLE -> R.string.file_available
                FileStatus.QUEUED -> R.string.state_queued
                FileStatus.DOWNLOADING -> R.string.state_running
                FileStatus.DONE -> R.string.state_completed
                FileStatus.FAILED -> R.string.state_failed
                FileStatus.EXCLUDED -> R.string.file_excluded
            },
        )
        val size = file.size.takeIf { it >= 0 }?.let(::formatBytes)
        val progress = if (file.status == FileStatus.DOWNLOADING && file.bytes > 0) formatBytes(file.bytes) else null
        Muted(listOfNotNull(status, progress, size).joinToString(" · "))
        if (file.verified) Muted(stringResource(R.string.file_verified))
        if (FileDownloader.hasCode(file.path)) Muted(stringResource(R.string.file_has_code))
        file.error?.let { name ->
            val problem = Problem.entries.firstOrNull { it.name == name }
            Text(
                if (problem != null) problemMessage(problem) else stringResource(R.string.file_bad_hash),
                color = SonoraColors.Error,
            )
        }
        if (file.status == FileStatus.AVAILABLE || file.status == FileStatus.FAILED) {
            TextButton(onClick = onDownload) {
                Text(stringResource(if (file.status == FileStatus.FAILED) R.string.retry else R.string.download))
            }
        }
        if (file.status == FileStatus.DONE && file.path.endsWith(".zip", ignoreCase = true)) {
            TextButton(onClick = onExtract) { Text(stringResource(R.string.file_extract)) }
        }
    }
}

@Composable
private fun counts(repository: FileRepository): String = stringResource(
    R.string.file_counts,
    repository.files.size,
    repository.files.count { it.status == FileStatus.DONE },
    repository.files.count { it.status == FileStatus.EXCLUDED },
)

@Composable
private fun Muted(text: String) {
    if (text.isNotEmpty()) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = SonoraColors.TextSecondary)
    }
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(color = SonoraColors.Surface, shape = MaterialTheme.shapes.large, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(SonoraSpacing.lg), verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xs)) {
            content()
        }
    }
}
