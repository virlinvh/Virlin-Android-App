package com.virlin.app.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

/**
 * One user-chosen seed → five monochromatic stops (light → deep) for the upper Now chrome
 * and the dock selection bubble. Needs You / Working / Ready stay on their own tokens.
 *
 * Light seeds (high relative luminance / weak contrast on white) are remapped so mid→deepest
 * darken toward an ink tone that stays readable. Dark/mid seeds keep the familiar white-wash ramp.
 */
data class NowAccentPalette(
    val seedArgb: Int,
    val shades: List<Color>,
    val onAccent: Color,
    val isLight: Boolean,
) {
    init { require(shades.size == 5) { "NowAccentPalette needs exactly 5 shades" } }

    val lightest: Color get() = shades[0]
    val light: Color get() = shades[1]
    val mid: Color get() = shades[2]
    val strong: Color get() = shades[3]
    val deepest: Color get() = shades[4]
    val seed: Color get() = Color(seedArgb)

    /** Primary text/icons on pale Now surfaces (cards, dock idle, summary). */
    val ink: Color get() = deepest

    /** Secondary labels — still contrast-safe on white. */
    val mutedInk: Color get() = if (isLight) strong.copy(alpha = 0.88f) else strong.copy(alpha = 0.78f)

    /** Card / pill outline that separates a pale wash from the page. */
    val hairline: Color get() =
        if (isLight) deepest.copy(alpha = 0.28f) else mid

    /** Authentic elevation for pale themes; restrained tinted elevation for dark seeds. */
    val cardElevation: Dp get() = if (isLight) 14.dp else 7.dp
    val softElevation: Dp get() = if (isLight) 8.dp else 4.dp
    val shadowAmbient: Color get() =
        if (isLight) Color.Black.copy(alpha = 0.16f) else strong.copy(alpha = 0.45f)
    val shadowSpot: Color get() =
        if (isLight) Color.Black.copy(alpha = 0.22f) else strong.copy(alpha = 0.55f)

    companion object {
        /** Soft Pink Delight deep stop — familiar with the coral dock bubble. */
        val DefaultSeedArgb: Int = 0xFFFB6F92.toInt()

        val Default: NowAccentPalette = fromSeed(Color(DefaultSeedArgb))

        /**
         * Pastels / creams / light yellows / gold sit above ~0.45 relative luminance and wash out
         * when used as ink. Mid seeds (Soft Pink Delight ≈ 0.34) stay on the white-wash ramp.
         * (WCAG's 0.179 threshold is only for choosing black vs white *text on* a colour.)
         */
        fun isLightSeed(seed: Color): Boolean = seed.luminance() > 0.45f

        /**
         * Dark/mid seed: blend toward white (Soft Pink Delight path).
         * Light seed: keep a pale wash for surfaces, deepen mid→deepest for ink/chrome.
         */
        fun fromSeed(seed: Color): NowAccentPalette {
            val lightSeed = isLightSeed(seed)
            val shades = if (!lightSeed) {
                val amounts = floatArrayOf(0.82f, 0.62f, 0.48f, 0.22f, 0f)
                amounts.map { t -> if (t <= 0f) seed else lerp(seed, Color.White, t) }
            } else {
                val ink = deepenForInk(seed)
                listOf(
                    lerp(seed, Color.White, 0.62f),
                    lerp(seed, Color.White, 0.28f),
                    lerp(seed, ink, 0.42f),
                    lerp(seed, ink, 0.72f),
                    ink,
                )
            }
            return NowAccentPalette(
                seedArgb = seed.toArgb(),
                shades = shades,
                onAccent = readableOnAccent(shades[4]),
                isLight = lightSeed,
            )
        }

        /** Darken toward black (hue preserved via lerp) until AA-ish contrast on white. */
        internal fun deepenForInk(seed: Color, minContrast: Float = 4.5f): Color {
            // Coarse steps keep directory/card recomposition cheap vs a fine loop every frame.
            var t = 0.28f
            var color = lerp(seed, Color.Black, t)
            while (accentContrastRatio(color, Color.White) < minContrast && t < 0.92f) {
                t += 0.08f
                color = lerp(seed, Color.Black, t)
            }
            if (accentContrastRatio(color, Color.White) < minContrast) {
                color = lerp(seed, Color.Black, 0.92f)
            }
            return color
        }
    }
}

val LocalNowAccent = staticCompositionLocalOf { NowAccentPalette.Default }

fun readableOnAccent(color: Color): Color =
    if (color.luminance() > 0.179f) Color(0xFF21082F) else Color.White

/** Accepts `#RRGGBB` / `RRGGBB` (optional leading `#`). Rejects alpha, short, or hostile input. */
fun parseAccentHex(raw: String?): Color? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.length > 7) return null
    val hex = trimmed.removePrefix("#")
    if (hex.length != 6) return null
    if (!hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
    val value = hex.toLongOrNull(16) ?: return null
    return Color((0xFF000000L or value).toInt())
}

fun formatAccentHex(color: Color): String =
    "#%06X".format(color.toArgb() and 0xFFFFFF)

/**
 * SharedPreferences preference (not Room). Survives process death; never touches VirlinActions.
 */
object NowAccentStore {
    private const val PREFS = "now_accent"
    private const val KEY_PRIMARY_HEX = "primary_hex"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun readHex(context: Context): String? =
        prefs(context).getString(KEY_PRIMARY_HEX, null)

    /** Returns false when [hex] is invalid; previous value is left untouched. */
    fun writeHex(context: Context, hex: String): Boolean {
        val color = parseAccentHex(hex) ?: return false
        prefs(context).edit().putString(KEY_PRIMARY_HEX, formatAccentHex(color)).apply()
        return true
    }

    fun writeColor(context: Context, color: Color) {
        prefs(context).edit().putString(KEY_PRIMARY_HEX, formatAccentHex(color)).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_PRIMARY_HEX).apply()
    }

    fun palette(context: Context): NowAccentPalette {
        val parsed = parseAccentHex(readHex(context)) ?: return NowAccentPalette.Default
        return NowAccentPalette.fromSeed(parsed)
    }
}

@Composable
fun rememberNowAccentPalette(): NowAccentPalette {
    val context = LocalContext.current
    val prefs = remember { NowAccentStore.prefs(context) }
    var raw by remember { mutableStateOf(prefs.getString("primary_hex", null)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { store, key ->
            if (key == "primary_hex") raw = store.getString(key, null)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return remember(raw) {
        parseAccentHex(raw)?.let { NowAccentPalette.fromSeed(it) } ?: NowAccentPalette.Default
    }
}

/** Channel distance used by unit tests (0–255 scale). */
fun accentChannelDistance(a: Color, b: Color): Float {
    fun ch(c: Color) = floatArrayOf(c.red * 255f, c.green * 255f, c.blue * 255f)
    val x = ch(a); val y = ch(b)
    return max(max(kotlin.math.abs(x[0] - y[0]), kotlin.math.abs(x[1] - y[1])), kotlin.math.abs(x[2] - y[2]))
}

fun accentContrastRatio(a: Color, b: Color): Float {
    val l1 = a.luminance(); val l2 = b.luminance()
    return (max(l1, l2) + 0.05f) / (min(l1, l2) + 0.05f)
}
