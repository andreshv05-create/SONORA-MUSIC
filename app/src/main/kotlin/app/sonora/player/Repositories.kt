package app.sonora.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sonora.core.database.RepositoryEntity
import app.sonora.core.database.folderOf
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.repository.api.Analysis
import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.ConfigImport
import app.sonora.repository.api.Invite
import app.sonora.repository.api.Problem
import app.sonora.repository.api.Rejection
import app.sonora.repository.api.SourceException
import app.sonora.repository.manager.RepositoryForm
import app.sonora.repository.manager.RepositoryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RepositoryStatus(@StringRes val label: Int) {
    CONNECTED(R.string.status_connected),
    SYNCING(R.string.syncing),
    DISABLED(R.string.status_disabled),
    PENDING(R.string.status_pending),
    ERROR(R.string.status_error),
}

/** "Conectado" significa que la última comprobación o sincronización salió bien. */
fun statusOf(repository: RepositoryEntity, syncing: Boolean): RepositoryStatus = when {
    !repository.enabled -> RepositoryStatus.DISABLED
    syncing -> RepositoryStatus.SYNCING
    repository.lastError != null -> RepositoryStatus.ERROR
    repository.lastSyncAt == null -> RepositoryStatus.PENDING
    else -> RepositoryStatus.CONNECTED
}

@Composable
fun problemMessage(problem: Problem): String = stringResource(
    when (problem) {
        Problem.BAD_ADDRESS -> R.string.error_bad_address
        Problem.HTTP_NOT_ALLOWED -> R.string.error_http
        Problem.BLOCKED_ADDRESS -> R.string.error_blocked
        Problem.UNREACHABLE -> R.string.error_unreachable
        Problem.CERTIFICATE -> R.string.error_certificate
        Problem.REDIRECT -> R.string.error_redirect
        Problem.NOT_RECOGNIZED -> R.string.error_not_recognized
        Problem.WRONG_CREDENTIALS -> R.string.error_credentials
        Problem.AUTH_NOT_SUPPORTED -> R.string.error_auth_type
        Problem.FORBIDDEN -> R.string.error_forbidden
        Problem.TOO_LARGE -> R.string.error_too_large
        Problem.SERVER_ERROR -> R.string.error_server
        Problem.SECRET_MISSING -> R.string.error_secret
    },
)

@StringRes
private fun capabilityLabel(capability: Capability): Int = when (capability) {
    Capability.CATALOG -> R.string.cap_catalog
    Capability.SEARCH -> R.string.cap_search
    Capability.ARTWORK -> R.string.cap_artwork
    Capability.QUALITY -> R.string.cap_quality
    Capability.STREAM -> R.string.cap_stream
    Capability.DOWNLOAD -> R.string.cap_download
    Capability.CHANGES -> R.string.cap_changes
    Capability.INDEX -> R.string.cap_index
}

@Composable
private fun capabilityList(capabilities: Collection<Capability>): String {
    val names = capabilities.sorted().map { stringResource(capabilityLabel(it)) }
    return names.joinToString(", ")
}

private fun capabilitiesOf(repository: RepositoryEntity): List<Capability> =
    repository.capabilities.split(',').mapNotNull { name -> Capability.entries.firstOrNull { it.name == name } }

@DrawableRes
private fun iconOf(type: String): Int = when (type) {
    "jellyfin" -> R.drawable.ic_library
    "subsonic", "manifest", "" -> R.drawable.ic_repositories
    else -> R.drawable.ic_note
}

@Composable
private fun Pill(text: String, good: Boolean) {
    val color = if (good) SonoraColors.Success else SonoraColors.TextSecondary
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f))
            .padding(horizontal = SonoraSpacing.md, vertical = SonoraSpacing.xs),
    )
}

@Composable
private fun IconTile(imagePath: String?, @DrawableRes icon: Int) {
    if (imagePath != null) {
        Artwork(imagePath, Modifier.size(48.dp), targetPx = 140)
    } else {
        Box(
            Modifier.size(48.dp).clip(MaterialTheme.shapes.medium).background(SonoraColors.SurfaceHigh),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(icon), contentDescription = null) }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(color = SonoraColors.Surface, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(SonoraSpacing.lg), verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
            content()
        }
    }
}

@Composable
fun RepositoriesScreen(
    state: LibraryUiState,
    manager: RepositoryManager,
    syncing: Set<Long>,
    onEdit: (Long) -> Unit,
    onDownloads: () -> Unit,
    onSelect: (Long) -> Unit,
    onFiles: () -> Unit,
) {
    var deleting by remember { mutableStateOf<RepositoryEntity?>(null) }
    var details by remember { mutableStateOf<RepositoryEntity?>(null) }
    var imported by remember { mutableStateOf<Int?>(null) }
    var importProblem by remember { mutableStateOf<Problem?>(null) }
    var exported by remember { mutableStateOf<Boolean?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                imported = null
                importProblem = null
                try {
                    imported = manager.import(readLimited(context, uri))
                } catch (e: SourceException) {
                    importProblem = e.problem
                } catch (e: Exception) {
                    importProblem = Problem.NOT_RECOGNIZED
                }
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            scope.launch {
                exported = try {
                    val text = manager.export()
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
                    }
                    true
                } catch (e: Exception) {
                    false
                }
            }
        }
    }
    val active = state.servers.count { statusOf(it, it.id in syncing) == RepositoryStatus.CONNECTED }
    val songCounts = remember(state.index) { state.index.songs.groupingBy { it.folderUri }.eachCount() }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScreenTitle(stringResource(R.string.external_repositories), Modifier.weight(1f))
                Pill(stringResource(R.string.active_count, active), active > 0)
            }
        }
        item {
            Card {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
                ) {
                    IconTile(null, R.drawable.ic_antenna)
                    Text(
                        stringResource(R.string.my_sources),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (active > 0) Pill(stringResource(R.string.status_connected), true)
                }
                Text(stringResource(R.string.my_sources_text), color = SonoraColors.TextSecondary)
            }
        }
        item {
            OutlinedButton(onClick = onDownloads, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.downloads_button, state.downloaded.size, state.downloading.size))
            }
        }
        item {
            OutlinedButton(onClick = onFiles, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.file_repositories))
            }
        }
        items(state.servers, key = { it.id }) { repository ->
            RepositoryCard(
                repository,
                statusOf(repository, repository.id in syncing),
                songCounts[folderOf(repository.id)] ?: 0,
                onToggle = { manager.setEnabled(repository.id, it) },
                onSync = { manager.sync(repository.id) },
                onEdit = { onEdit(repository.id) },
                onDetails = { details = repository },
                onShare = { share(context, repository) },
                onDelete = { deleting = repository },
                onDownload = { onSelect(repository.id) }
                    .takeIf { capabilitiesOf(repository).contains(Capability.DOWNLOAD) },
            )
        }
        item {
            Button(onClick = { onEdit(0) }, modifier = Modifier.fillMaxWidth()) {
                Text("+ " + stringResource(R.string.add_repository))
            }
            TextButton(
                onClick = { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.import_file)) }
            if (state.servers.isNotEmpty()) {
                TextButton(
                    onClick = { exporter.launch("sonora-repositorios.json") },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.export_file)) }
                exported?.let { Text(stringResource(if (it) R.string.export_done else R.string.export_failed)) }
            }
            imported?.let { Text(stringResource(R.string.imported_count, it)) }
            importProblem?.let { Text(problemMessage(it), color = SonoraColors.Error) }
            Text(stringResource(R.string.repositories_note), color = SonoraColors.TextSecondary)
        }
    }
    deleting?.let { repository ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(repository.name) },
            text = { Text(stringResource(R.string.delete_repository_note)) },
            confirmButton = {
                TextButton(onClick = {
                    manager.delete(repository.id)
                    deleting = null
                }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    details?.let { repository ->
        val type = manager.registry.factory(repository.type)?.label ?: repository.type
        val lines = listOfNotNull(
            stringResource(R.string.info_type, type),
            repository.version?.let { stringResource(R.string.info_version, it) },
            repository.owner.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.info_owner, it) },
            repository.description.takeIf { it.isNotEmpty() },
            stringResource(R.string.info_capabilities, capabilityList(capabilitiesOf(repository))),
        )
        AlertDialog(
            onDismissRequest = { details = null },
            title = { Text(repository.name) },
            text = { Text(lines.joinToString("\n"), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { details = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}

private suspend fun readLimited(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    context.contentResolver.openInputStream(uri)!!.use { input ->
        val buffer = ByteArray(ConfigImport.MAX_BYTES + 1)
        var size = 0
        while (size < buffer.size) {
            val read = input.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        if (size > ConfigImport.MAX_BYTES) throw SourceException(Problem.TOO_LARGE)
        String(buffer, 0, size, Charsets.UTF_8)
    }
}

@Composable
private fun RepositoryCard(
    repository: RepositoryEntity,
    status: RepositoryStatus,
    songs: Int,
    onToggle: (Boolean) -> Unit,
    onSync: () -> Unit,
    onEdit: () -> Unit,
    onDetails: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onDownload: (() -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    Card {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
        ) {
            IconTile(repository.imagePath, iconOf(repository.type))
            Column(Modifier.weight(1f)) {
                Text(repository.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    repository.url,
                    style = MaterialTheme.typography.bodyMedium,
                    color = SonoraColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.options))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    @Composable
                    fun item(label: Int, enabled: Boolean = true, action: () -> Unit) {
                        DropdownMenuItem(
                            text = { Text(stringResource(label)) },
                            enabled = enabled,
                            onClick = {
                                menu = false
                                action()
                            },
                        )
                    }
                    item(R.string.sync, repository.enabled && status != RepositoryStatus.SYNCING, onSync)
                    onDownload?.let { item(R.string.download_songs, action = it) }
                    item(R.string.edit, action = onEdit)
                    item(R.string.information, action = onDetails)
                    item(R.string.share_invite, action = onShare)
                    item(R.string.remove, action = onDelete)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xs)) {
                Pill(stringResource(status.label), status == RepositoryStatus.CONNECTED)
                val synced = repository.lastSyncAt?.let {
                    stringResource(R.string.last_sync, DateUtils.getRelativeTimeSpanString(it).toString())
                }
                Text(
                    listOfNotNull(
                        if (repository.type == "index") {
                            stringResource(R.string.index_label)
                        } else {
                            stringResource(R.string.song_count, songs)
                        },
                        synced,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SonoraColors.TextSecondary,
                )
            }
            Switch(checked = repository.enabled, onCheckedChange = onToggle)
        }
        val problem = repository.lastError?.let { name -> Problem.entries.firstOrNull { it.name == name } }
        if (status == RepositoryStatus.ERROR && problem != null) {
            Text(problemMessage(problem), color = SonoraColors.Error)
        }
    }
}

private fun share(context: Context, repository: RepositoryEntity) {
    val link = Invite(repository.url, repository.name, repository.owner, repository.type).toLink()
    val text = context.getString(R.string.invite_text) + "\n" + link
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}

@StringRes
private fun rejectionMessage(reason: Rejection): Int = when (reason) {
    Rejection.PROBLEM, Rejection.UNKNOWN_FORMAT -> R.string.rejected_unknown_format
    Rejection.WEB_PAGE -> R.string.rejected_web_page
    Rejection.EXTENSIONS -> R.string.rejected_extensions
    Rejection.UNKNOWN_JSON -> R.string.rejected_unknown_json
    Rejection.BINARY_FILE -> R.string.rejected_binary
    Rejection.HLS_STREAM -> R.string.rejected_hls
    Rejection.NO_AUDIO -> R.string.rejected_no_audio
    Rejection.AUDIO_UNAVAILABLE -> R.string.rejected_audio_unavailable
    Rejection.COMMERCIAL_SERVICE -> R.string.rejected_commercial
}

/** La contraseña vive solo en memoria mientras se edita; no se guarda en el estado de la actividad. */
@Composable
fun RepositoryFormScreen(initial: RepositoryForm, manager: RepositoryManager, onClose: () -> Unit) {
    var form by remember(initial) { mutableStateOf(initial) }
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Analysis?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var accountAsked by remember { mutableStateOf(initial.auth != AuthMethod.NONE) }
    val scope = rememberCoroutineScope()
    // Cualquier cambio invalida la vista previa.
    fun update(next: RepositoryForm) {
        form = next
        result = null
    }
    fun analyze() {
        working = true
        result = null
        val analyzed = form
        scope.launch {
            val found = manager.analyze(analyzed)
            working = false
            // Si el formulario cambió mientras tanto, el resultado ya no corresponde.
            if (form != analyzed) return@launch
            result = found
            if (found is Analysis.NeedsAuth) {
                accountAsked = true
                if (form.auth !in found.methods) {
                    form = form.copy(auth = found.methods.first())
                }
            }
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
    ) {
        TextButton(onClick = onClose) { Text(stringResource(R.string.back)) }
        ScreenTitle(stringResource(if (form.id == 0L) R.string.new_repository else R.string.edit))
        Field(R.string.repository_url, form.url, KeyboardType.Uri) { text ->
            val invite = Invite.parse(text)
            update(
                if (invite == null) {
                    form.copy(url = text)
                } else {
                    form.copy(url = invite.url, name = invite.name, owner = invite.owner, type = invite.type)
                },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.allow_http), Modifier.weight(1f))
            Switch(checked = form.allowHttp, onCheckedChange = { update(form.copy(allowHttp = it)) })
        }
        if (form.allowHttp) Text(stringResource(R.string.http_warning), color = SonoraColors.Error)
        if (accountAsked) {
            Text(stringResource(R.string.auth_method), color = SonoraColors.TextSecondary)
            Choices(
                listOf(
                    AuthMethod.PASSWORD to stringResource(R.string.auth_password),
                    AuthMethod.API_KEY to stringResource(R.string.auth_key),
                    AuthMethod.NONE to stringResource(R.string.auth_none),
                ),
                form.auth,
            ) { update(form.copy(auth = it)) }
            if (form.auth == AuthMethod.PASSWORD) {
                Field(R.string.username, form.username) { update(form.copy(username = it)) }
            }
            if (form.auth != AuthMethod.NONE) {
                Field(
                    if (form.auth == AuthMethod.PASSWORD) R.string.password else R.string.auth_key,
                    form.secret,
                    KeyboardType.Password,
                    PasswordVisualTransformation(),
                ) { update(form.copy(secret = it)) }
                if (form.id != 0L) Text(stringResource(R.string.keep_secret), color = SonoraColors.TextSecondary)
            }
        } else {
            TextButton(onClick = {
                accountAsked = true
                update(form.copy(auth = AuthMethod.PASSWORD))
            }) { Text(stringResource(R.string.has_account)) }
        }
        TextButton(onClick = { advanced = !advanced }) { Text(stringResource(R.string.advanced_options)) }
        if (advanced) {
            Text(stringResource(R.string.source_type), color = SonoraColors.TextSecondary)
            Choices(
                listOf("" to stringResource(R.string.automatic)) +
                    manager.registry.factories.map { it.type to it.label },
                form.type,
            ) { update(form.copy(type = it)) }
            Field(R.string.repository_name, form.name) { form = form.copy(name = it) }
            Field(R.string.repository_description, form.description) { form = form.copy(description = it) }
            Field(R.string.repository_owner, form.owner) { form = form.copy(owner = it) }
            Field(R.string.repository_image, form.imageUrl, KeyboardType.Uri) { form = form.copy(imageUrl = it) }
            Text(stringResource(R.string.priority), color = SonoraColors.TextSecondary)
            Choices(
                listOf(
                    1 to stringResource(R.string.priority_high),
                    5 to stringResource(R.string.priority_normal),
                    9 to stringResource(R.string.priority_low),
                ),
                form.priority,
            ) { form = form.copy(priority = it) }
        }
        Button(
            onClick = { analyze() },
            enabled = !working && form.url.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.analyze)) }
        if (working) Text(stringResource(R.string.working), color = SonoraColors.TextSecondary)
        when (val outcome = result) {
            null -> Unit
            is Analysis.Found -> Preview(outcome, enabled = !working) {
                working = true
                scope.launch {
                    val duplicate = manager.add(form, outcome)
                    working = false
                    if (duplicate == null) onClose() else result = duplicate
                }
            }
            is Analysis.Index -> {
                Text(stringResource(R.string.index_found, outcome.entries.size))
                outcome.entries.take(10).forEach { Text("• ${it.name}", color = SonoraColors.TextSecondary) }
                Button(
                    onClick = {
                        working = true
                        scope.launch {
                            val duplicate = manager.addIndex(form, outcome)
                            working = false
                            if (duplicate == null) onClose() else result = duplicate
                        }
                    },
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.add_all, outcome.entries.size)) }
            }
            is Analysis.NeedsAuth -> Text(
                stringResource(if (outcome.wrong) R.string.error_credentials else R.string.needs_account),
                color = SonoraColors.Error,
            )
            is Analysis.Moved -> {
                Text(stringResource(R.string.moved, outcome.url))
                OutlinedButton(
                    onClick = { update(form.copy(url = outcome.url)) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.use_that_address)) }
            }
            is Analysis.Duplicate -> Text(stringResource(R.string.duplicate, outcome.name), color = SonoraColors.Error)
            is Analysis.Rejected -> {
                val problem = outcome.problem?.let { problemMessage(it) }
                val message = if (outcome.reason == Rejection.PROBLEM && problem != null) {
                    problem
                } else {
                    listOfNotNull(stringResource(rejectionMessage(outcome.reason)), problem).joinToString("\n")
                }
                Text(message, color = SonoraColors.Error)
            }
        }
        TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
    }
}

private val USER_FUNCTIONS = setOf(Capability.SEARCH, Capability.ARTWORK, Capability.STREAM, Capability.DOWNLOAD)

@Composable
private fun Preview(found: Analysis.Found, enabled: Boolean, onAdd: () -> Unit) {
    Card {
        Text(found.info.name ?: found.url, style = MaterialTheme.typography.titleMedium)
        found.info.description?.let { Text(it, color = SonoraColors.TextSecondary, maxLines = 3) }
        Text(stringResource(R.string.info_type, found.factory.label))
        found.info.version?.let { Text(stringResource(R.string.info_version, it)) }
        Text(stringResource(R.string.info_capabilities, capabilityList(found.capabilities)))
        if (Capability.STREAM !in found.capabilities) Text(stringResource(R.string.metadata_only))
        val missing = USER_FUNCTIONS - found.capabilities
        if (missing.isNotEmpty()) {
            Text(stringResource(R.string.info_missing, capabilityList(missing)), color = SonoraColors.TextSecondary)
        }
        if (found.factory.isGuess) Text(stringResource(R.string.guessed_source), color = SonoraColors.TextSecondary)
        Text(
            stringResource(if (found.complete) R.string.song_count else R.string.song_count_more, found.tracks.size),
        )
        found.tracks.take(5).forEach { track ->
            val quality = listOfNotNull(
                track.quality.format.uppercase().ifEmpty { null },
                track.quality.sampleRate?.let { "$it Hz" },
                track.quality.bitDepth?.let { "$it bit" },
                track.quality.bitrateKbps?.let { "$it kbps" },
            ).joinToString(" · ")
            Text(
                listOfNotNull(track.title, track.artist).joinToString(" — ") + "\n" + quality,
                style = MaterialTheme.typography.bodyMedium,
                color = SonoraColors.TextSecondary,
            )
        }
    }
    Button(onClick = onAdd, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.add_repository))
    }
}

@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm),
    ) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) }, shape = CircleShape)
        }
    }
}

@Composable
private fun Field(
    label: Int,
    value: String,
    keyboard: KeyboardType = KeyboardType.Text,
    transformation: VisualTransformation = VisualTransformation.None,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        visualTransformation = transformation,
        modifier = Modifier.fillMaxWidth(),
    )
}

fun formFor(repository: RepositoryEntity?): RepositoryForm = if (repository == null) {
    RepositoryForm()
} else {
    RepositoryForm(
        id = repository.id,
        type = repository.type,
        name = repository.name,
        owner = repository.owner,
        description = repository.description,
        url = repository.url,
        username = repository.username,
        auth = AuthMethod.valueOf(repository.authType),
        allowHttp = repository.allowHttp,
        priority = repository.priority,
    )
}
