package app.sonora.core.designsystem

import androidx.compose.ui.graphics.Color

/** Tokens de color de 02_UI_DESIGN_SYSTEM.md. */
object SonoraColors {
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF0B0B0B)
    val SurfaceHigh = Color(0xFF161616)
    val Outline = Color(0xFF262626)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFA3A3A3)
    val TextDisabled = Color(0xFF666666)
    val Accent: Color get() = SonoraAppearance.accent.color
    val OnAccent = Color(0xFF000000)
    val Error = Color(0xFFFF6B6B)
    val Success = Color(0xFF4ADE80)
}
