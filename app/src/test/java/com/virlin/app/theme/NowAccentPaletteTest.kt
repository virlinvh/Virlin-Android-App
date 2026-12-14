package com.virlin.app.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.virlin.app.ui.theme.NowAccentPalette
import com.virlin.app.ui.theme.accentChannelDistance
import com.virlin.app.ui.theme.accentContrastRatio
import com.virlin.app.ui.theme.formatAccentHex
import com.virlin.app.ui.theme.parseAccentHex
import com.virlin.app.ui.theme.readableOnAccent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowAccentPaletteTest {

    @Test
    fun softPinkDelightSeedYieldsFiveStopsNearPublishedRamp() {
        val published = listOf(
            Color(0xFFFFE5EC),
            Color(0xFFFFC2D1),
            Color(0xFFFFB3C6),
            Color(0xFFFF8FAB),
            Color(0xFFFB6F92),
        )
        val ramp = NowAccentPalette.fromSeed(Color(0xFFFB6F92))
        assertEquals(5, ramp.shades.size)
        assertEquals(0xFFFB6F92.toInt(), ramp.seedArgb)
        published.forEachIndexed { i, expected ->
            assertTrue(
                "shade[$i] too far from Soft Pink Delight (dist=${accentChannelDistance(ramp.shades[i], expected)})",
                accentChannelDistance(ramp.shades[i], expected) <= 40f,
            )
        }
        for (i in 0 until 4) {
            assertTrue(ramp.shades[i].luminance() >= ramp.shades[i + 1].luminance() - 0.02f)
        }
    }

    @Test
    fun hexRoundTripAndRejectsHostileInput() {
        val color = Color(0xFFFB6F92)
        val hex = formatAccentHex(color)
        assertEquals("#FB6F92", hex)
        assertEquals(color.toArgb() and 0xFFFFFF, parseAccentHex(hex)!!.toArgb() and 0xFFFFFF)
        assertEquals(color.toArgb() and 0xFFFFFF, parseAccentHex("fb6f92")!!.toArgb() and 0xFFFFFF)
        assertEquals(color.toArgb() and 0xFFFFFF, parseAccentHex(" #FB6F92 ")!!.toArgb() and 0xFFFFFF)

        assertNull(parseAccentHex(null))
        assertNull(parseAccentHex(""))
        assertNull(parseAccentHex("#RGB"))
        assertNull(parseAccentHex("#GGGGGG"))
        assertNull(parseAccentHex("#FB6F92FF"))
        assertNull(parseAccentHex("javascript:alert(1)"))
        assertNull(parseAccentHex("../etc"))
    }

    @Test
    fun invalidHexDoesNotCrashAndDefaultHasFiveStops() {
        assertNull(parseAccentHex("#notahex"))
        assertNotNull(NowAccentPalette.Default)
        assertEquals(5, NowAccentPalette.Default.shades.size)
    }

    @Test
    fun onAccentStaysReadableAgainstDeepestStop() {
        val samples = listOf(
            Color(0xFFFB6F92),
            Color(0xFF2563EB),
            Color(0xFF059669),
            Color(0xFFEAB308),
            Color(0xFF111111),
        )
        samples.forEach { seed ->
            val palette = NowAccentPalette.fromSeed(seed)
            assertTrue(
                "contrast too low for seed ${formatAccentHex(seed)}",
                accentContrastRatio(palette.onAccent, palette.deepest) >= 3f,
            )
            assertEquals(readableOnAccent(palette.deepest), palette.onAccent)
        }
    }

    @Test
    fun paleYellowIsLightCategoryWithInkReadableOnWhite() {
        val pale = Color(0xFFF6E7A0)
        assertTrue(NowAccentPalette.isLightSeed(pale))
        val palette = NowAccentPalette.fromSeed(pale)
        assertTrue(palette.isLight)
        assertTrue(
            "ink must read on white (got ${accentContrastRatio(palette.ink, Color.White)})",
            accentContrastRatio(palette.ink, Color.White) >= 4.5f,
        )
        assertTrue(palette.lightest.luminance() >= palette.deepest.luminance())
        assertTrue(palette.cardElevation.value > 7f)
        assertTrue(palette.shadowSpot.alpha > 0.1f)
    }

    @Test
    fun softPinkDelightIsNotRemappedAsLightSeed() {
        val seed = Color(0xFFFB6F92)
        assertTrue(!NowAccentPalette.isLightSeed(seed))
        assertTrue(!NowAccentPalette.fromSeed(seed).isLight)
    }

    @Test
    fun goldSeedDeepensInkForPageChrome() {
        val gold = Color(0xFFEAB308)
        val palette = NowAccentPalette.fromSeed(gold)
        assertTrue(palette.isLight)
        assertTrue(accentContrastRatio(palette.ink, Color.White) >= 4.5f)
        assertTrue(accentContrastRatio(palette.strong, Color.White) >= 3f)
    }
}
