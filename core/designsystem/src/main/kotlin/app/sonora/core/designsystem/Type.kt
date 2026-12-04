package app.sonora.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun style(size: Int, line: Int, weight: FontWeight) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

internal val SonoraTypography = Typography(
    displaySmall = style(32, 40, FontWeight.Bold),
    headlineSmall = style(24, 32, FontWeight.Bold),
    titleMedium = style(18, 24, FontWeight.SemiBold),
    bodyLarge = style(16, 24, FontWeight.Normal),
    bodyMedium = style(14, 20, FontWeight.Normal),
    labelMedium = style(12, 16, FontWeight.Medium),
)
