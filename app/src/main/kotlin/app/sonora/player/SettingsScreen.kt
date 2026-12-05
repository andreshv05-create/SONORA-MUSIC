package app.sonora.player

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
) {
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
        Text("SONORA by Andrés Haro", color = SonoraColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}
