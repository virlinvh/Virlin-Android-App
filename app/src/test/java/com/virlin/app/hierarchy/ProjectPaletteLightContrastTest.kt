package com.virlin.app.hierarchy

import androidx.compose.ui.graphics.Color
import com.virlin.app.ui.hierarchy.ProjectPalette
import com.virlin.app.ui.hierarchy.readablePalette
import com.virlin.app.ui.theme.accentContrastRatio
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectPaletteLightContrastTest {

    @Test
    fun goldAndSandPresetsDeepenChromeForWhiteSurfaces() {
        listOf(Color(0xFFEAB308), Color(0xFFC2A878)).forEach { seed ->
            val palette = ProjectPalette.from(seed)
            assertTrue("expected light seed $seed", palette.isLight)
            assertTrue(
                "chrome too weak for $seed",
                accentContrastRatio(palette.chrome(), Color.White) >= 4.5f,
            )
            assertTrue(readablePalette(palette))
        }
    }

    @Test
    fun forestPresetStaysOnLegacyBlend() {
        val palette = ProjectPalette.from(Color(0xFF166534))
        assertTrue(!palette.isLight)
        assertTrue(readablePalette(palette))
    }
}
