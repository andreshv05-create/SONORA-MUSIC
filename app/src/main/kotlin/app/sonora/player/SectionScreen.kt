package app.sonora.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.sonora.core.designsystem.SonoraColors
import app.sonora.core.designsystem.SonoraSpacing

/** Pantalla de sección en estado vacío. El contenido real llega en la Fase 2. */
@Composable
fun SectionScreen(destination: Destination) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(SonoraSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(SonoraSpacing.xl),
    ) {
        Text(
            text = stringResource(destination.title),
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.semantics { heading() },
        )
        Surface(
            color = SonoraColors.SurfaceHigh,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(destination.emptyMessage),
                style = MaterialTheme.typography.bodyLarge,
                color = SonoraColors.TextSecondary,
                modifier = Modifier.padding(SonoraSpacing.xl),
            )
        }
    }
}
