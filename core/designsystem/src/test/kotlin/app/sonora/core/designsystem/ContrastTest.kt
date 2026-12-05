package app.sonora.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    private fun ratio(a: Color, b: Color): Float {
        val high = maxOf(a.luminance(), b.luminance())
        val low = minOf(a.luminance(), b.luminance())
        return (high + 0.05f) / (low + 0.05f)
    }

    @Test
    fun textColorsMeetAA() {
        val backgrounds = listOf(SonoraColors.Background, SonoraColors.Surface, SonoraColors.SurfaceHigh)
        val texts = listOf(SonoraColors.TextPrimary, SonoraColors.TextSecondary, SonoraColors.Error)
        for (background in backgrounds) {
            for (text in texts) {
                assertTrue("$text sobre $background", ratio(text, background) >= 4.5f)
            }
        }
        for (accent in SonoraAccent.entries) {
            assertTrue("$accent", ratio(SonoraColors.OnAccent, accent.color) >= 4.5f)
            assertTrue("$accent", ratio(accent.color, SonoraColors.SurfaceHigh) >= 4.5f)
        }
    }
}
