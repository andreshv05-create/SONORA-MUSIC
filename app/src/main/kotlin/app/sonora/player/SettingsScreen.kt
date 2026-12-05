package app.sonora.player

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Switch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.sonora.core.designsystem.SonoraAccent
import app.sonora.core.designsystem.SonoraAppearance
import app.sonora.media.scanner.Restored
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing
import app.sonora.media.scanner.ScanState

@Composable
fun SettingsScreen(
    state: LibraryUiState,
    scan: ScanState,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRescan: () -> Unit,
    onEqualizer: () -> Unit,
    onStats: () -> Unit,
    onExport: suspend (Uri) -> Boolean,
    onImport: suspend (Uri) -> Restored?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val saved = stringResource(R.string.backup_saved)
    val failed = stringResource(R.string.backup_failed)
    val resources = context.resources
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch { message = if (onExport(uri)) saved else failed }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val result = onImport(uri)
                message = result?.let { resources.getString(R.string.backup_restored, it.found, it.missing) } ?: failed
            }
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.lg),
    ) {
        ScreenTitle(stringResource(R.string.nav_settings))
        Text(stringResource(R.string.music_folders), style = MaterialTheme.typography.titleMedium)
        if (state.folders.isEmpty()) Text(stringResource(R.string.no_folders), color = SonoraColors.TextSecondary)
        state.folders.forEach { folder ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(folder.name, Modifier.weight(1f))
                TextButton(onClick = { onRemoveFolder(folder.treeUri) }, enabled = !scan.running) {
                    Text(stringResource(R.string.remove))
                }
            }
        }
        Button(onClick = onAddFolder, enabled = !scan.running) { Text(stringResource(R.string.add_folder)) }
        if (state.folders.isNotEmpty()) {
            OutlinedButton(onClick = onRescan, enabled = !scan.running) { Text(stringResource(R.string.rescan)) }
        }
        ScanStatus(scan)
        Text(stringResource(R.string.remove_note), color = SonoraColors.TextSecondary)
        Text(stringResource(R.string.listening), style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = onEqualizer) { Text(stringResource(R.string.equalizer)) }
        OutlinedButton(onClick = onStats) { Text(stringResource(R.string.stats)) }
        Text(stringResource(R.string.appearance), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(SonoraSpacing.md)) {
            SonoraAccent.entries.forEach { accent ->
                val name = stringResource(accentName(accent))
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(accent.color)
                        .clickable { SonoraAppearance.setAccent(context, accent) }
                        .semantics { contentDescription = name },
                    contentAlignment = Alignment.Center,
                ) {
                    if (SonoraAppearance.accent == accent) Text("✓", color = SonoraColors.OnAccent)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.round_artwork), Modifier.weight(1f))
            Switch(SonoraAppearance.roundArtwork, { SonoraAppearance.setRoundArtwork(context, it) })
        }
        Text(stringResource(R.string.backup), style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { export.launch("sonora-respaldo.json") }) { Text(stringResource(R.string.backup_save)) }
        OutlinedButton(onClick = { import.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) {
            Text(stringResource(R.string.backup_restore))
        }
        message?.let { Text(it, color = SonoraColors.TextSecondary) }
        Text("SONORA by Andrés Haro", color = SonoraColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

private fun accentName(accent: SonoraAccent): Int = when (accent) {
    SonoraAccent.WHITE -> R.string.accent_white
    SonoraAccent.CYAN -> R.string.accent_cyan
    SonoraAccent.GOLD -> R.string.accent_gold
    SonoraAccent.GREEN -> R.string.accent_green
    SonoraAccent.VIOLET -> R.string.accent_violet
    SonoraAccent.ROSE -> R.string.accent_rose
}
