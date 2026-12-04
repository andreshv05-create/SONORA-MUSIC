package app.sonora.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val SonoraColorScheme = darkColorScheme(
    primary = SonoraColors.Accent,
    onPrimary = SonoraColors.OnAccent,
    secondary = SonoraColors.Accent,
    onSecondary = SonoraColors.OnAccent,
    background = SonoraColors.Background,
    onBackground = SonoraColors.TextPrimary,
    surface = SonoraColors.Background,
    onSurface = SonoraColors.TextPrimary,
    surfaceVariant = SonoraColors.SurfaceHigh,
    onSurfaceVariant = SonoraColors.TextSecondary,
    surfaceContainer = SonoraColors.Surface,
    surfaceContainerHigh = SonoraColors.SurfaceHigh,
    outline = SonoraColors.Outline,
    outlineVariant = SonoraColors.Outline,
    error = SonoraColors.Error,
)

/** SONORA solo tiene tema oscuro; no usa color dinámico. */
@Composable
fun SonoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SonoraColorScheme,
        typography = SonoraTypography,
        shapes = SonoraShapes,
        content = content,
    )
}
