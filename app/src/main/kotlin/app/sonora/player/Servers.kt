package app.sonora.player

import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import app.sonora.core.database.RepositoryEntity
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.scanner.RepositoryForm
import app.sonora.media.scanner.RepositoryManager
import app.sonora.media.scanner.folderOf
import app.sonora.provider.subsonic.AuthType
import app.sonora.provider.subsonic.Invite
import app.sonora.provider.subsonic.Problem
import kotlinx.coroutines.launch

@Composable
fun problemMessage(problem: Problem): String = stringResource(
    when (problem) {
        Problem.BAD_ADDRESS -> R.string.error_bad_address
        Problem.HTTP_NOT_ALLOWED -> R.string.error_http
        Problem.UNREACHABLE -> R.string.error_unreachable
        Problem.CERTIFICATE -> R.string.error_certificate
        Problem.REDIRECT -> R.string.error_redirect
        Problem.NOT_SUBSONIC -> R.string.error_not_subsonic
        Problem.WRONG_CREDENTIALS -> R.string.error_credentials
        Problem.AUTH_NOT_SUPPORTED -> R.string.error_auth_type
        Problem.FORBIDDEN -> R.string.error_forbidden
        Problem.SERVER_ERROR -> R.string.error_server
        Problem.SECRET_MISSING -> R.string.error_secret
    },
)

@Composable
fun ServersSection(
    state: LibraryUiState,
    manager: RepositoryManager,
    syncing: Set<Long>,
    onEdit: (Long) -> Unit,
) {
    var deleting by remember { mutableStateOf<RepositoryEntity?>(null) }
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
        Text(stringResource(R.string.servers), style = MaterialTheme.typography.titleMedium)
        state.servers.forEach { server ->
            Column(Modifier.fillMaxWidth().padding(vertical = SonoraSpacing.sm)) {
                Text(server.name)
                if (server.owner.isNotEmpty()) Text(server.owner, color = SonoraColors.TextSecondary)
                if (server.description.isNotEmpty()) Text(server.description, color = SonoraColors.TextSecondary)
                val songs = state.index.songs.filter { it.folderUri == folderOf(server.id) }
                Text(
                    stringResource(
                        R.string.server_counts,
                        songs.size,
                        songs.mapNotNull { it.artist }.distinct().size,
                        songs.mapNotNull { it.album }.distinct().size,
                    ),
                    color = SonoraColors.TextSecondary,
                )
                val error = server.lastError?.let { name -> Problem.entries.firstOrNull { it.name == name } }
                when {
                    server.id in syncing -> Text(stringResource(R.string.syncing))
                    !server.enabled -> Text(stringResource(R.string.server_disabled), color = SonoraColors.TextSecondary)
                    error != null -> Text(problemMessage(error), color = SonoraColors.Error)
                    else -> server.lastSyncAt?.let {
                        Text(
                            stringResource(R.string.last_sync, DateUtils.getRelativeTimeSpanString(it).toString()),
                            color = SonoraColors.TextSecondary,
                        )
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { manager.sync(server.id) }, enabled = server.enabled && server.id !in syncing) {
                        Text(stringResource(R.string.sync))
                    }
                    TextButton(onClick = { onEdit(server.id) }) { Text(stringResource(R.string.edit)) }
                    TextButton(onClick = { manager.setEnabled(server.id, !server.enabled) }) {
                        Text(stringResource(if (server.enabled) R.string.disconnect else R.string.reconnect))
                    }
                    TextButton(onClick = { share(context, server) }) { Text(stringResource(R.string.share_invite)) }
                    TextButton(onClick = { deleting = server }) { Text(stringResource(R.string.remove)) }
                }
            }
        }
        Button(onClick = { onEdit(0) }) { Text(stringResource(R.string.add_server)) }
        Text(stringResource(R.string.servers_note), color = SonoraColors.TextSecondary)
    }
    deleting?.let { server ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(server.name) },
            text = { Text(stringResource(R.string.delete_server_note)) },
            confirmButton = {
                TextButton(onClick = {
                    manager.delete(server.id)
                    deleting = null
                }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun share(context: Context, server: RepositoryEntity) {
    val text = context.getString(R.string.invite_text) + "\n" + Invite(server.url, server.name, server.owner).toLink()
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}

/** La contraseña vive solo en memoria mientras se edita; no se guarda en el estado de la actividad. */
@Composable
fun ServerFormScreen(initial: RepositoryForm, manager: RepositoryManager, onClose: () -> Unit) {
    var form by remember(initial) { mutableStateOf(initial) }
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Problem?>(null) }
    var tested by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun update(next: RepositoryForm) {
        form = next
        tested = false
        result = null
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.md),
    ) {
        TextButton(onClick = onClose) { Text(stringResource(R.string.back)) }
        ScreenTitle(stringResource(if (form.id == 0L) R.string.add_server else R.string.edit))
        Text(stringResource(R.string.server_types), color = SonoraColors.TextSecondary)
        Field(R.string.server_url, form.url, KeyboardType.Uri) { text ->
            val invite = Invite.parse(text)
            update(
                if (invite == null) form.copy(url = text)
                else form.copy(url = invite.url, name = invite.name, owner = invite.owner),
            )
        }
        Field(R.string.server_name, form.name) { update(form.copy(name = it)) }
        Field(R.string.server_owner, form.owner) { update(form.copy(owner = it)) }
        Field(R.string.server_description, form.description) { update(form.copy(description = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.sm)) {
            AuthType.entries.forEach { type ->
                FilterChip(
                    selected = form.authType == type,
                    onClick = { update(form.copy(authType = type)) },
                    label = {
                        Text(stringResource(if (type == AuthType.PASSWORD) R.string.auth_password else R.string.auth_key))
                    },
                    shape = CircleShape,
                )
            }
        }
        if (form.authType == AuthType.PASSWORD) {
            Field(R.string.username, form.username) { update(form.copy(username = it)) }
        }
        Field(
            if (form.authType == AuthType.PASSWORD) R.string.password else R.string.auth_key,
            form.secret,
            KeyboardType.Password,
            PasswordVisualTransformation(),
        ) { update(form.copy(secret = it)) }
        if (form.id != 0L) Text(stringResource(R.string.keep_secret), color = SonoraColors.TextSecondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.allow_http), Modifier.weight(1f))
            Switch(checked = form.allowHttp, onCheckedChange = { update(form.copy(allowHttp = it)) })
        }
        if (form.allowHttp) Text(stringResource(R.string.http_warning), color = SonoraColors.Error)
        result?.let { Text(problemMessage(it), color = SonoraColors.Error) }
        if (tested && result == null) Text(stringResource(R.string.connection_ok))
        OutlinedButton(
            onClick = {
                working = true
                scope.launch {
                    result = manager.test(form)
                    tested = true
                    working = false
                }
            },
            enabled = !working && form.url.isNotBlank(),
        ) { Text(stringResource(R.string.test_connection)) }
        Button(
            onClick = {
                working = true
                scope.launch {
                    result = manager.save(form)
                    working = false
                    if (result == null) onClose()
                }
            },
            enabled = !working && form.url.isNotBlank(),
        ) { Text(stringResource(R.string.save)) }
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

fun formFor(server: RepositoryEntity?): RepositoryForm = if (server == null) {
    RepositoryForm()
} else {
    RepositoryForm(
        id = server.id,
        name = server.name,
        owner = server.owner,
        description = server.description,
        url = server.url,
        username = server.username,
        authType = AuthType.valueOf(server.authType),
        allowHttp = server.allowHttp,
    )
}
