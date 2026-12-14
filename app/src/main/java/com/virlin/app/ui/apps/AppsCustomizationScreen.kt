package com.virlin.app.ui.apps

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.toArgb
import com.virlin.app.ui.theme.LocalNowAccent
import com.virlin.app.ui.theme.NowAccentPalette
import com.virlin.app.ui.theme.NowAccentStore
import com.virlin.app.ui.theme.formatAccentHex
import com.virlin.app.ui.theme.parseAccentHex
import com.virlin.app.ui.theme.readableOnAccent
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

const val AppsCustomizationRoute = "apps_customization"
const val AppsCustomizationScreenTag = "apps_customization_screen"
const val AppsCustomizationHexFieldTag = "apps_customization_hex"
const val AppsCustomizationSaveTag = "apps_customization_save"
const val AppsCustomizationResetTag = "apps_customization_reset"
const val AppsCustomizationPreviewTag = "apps_customization_preview"

private val Cream = Color(0xFFF9F8F5)
private val Ink = Color(0xFF192019)
private val Muted = Color(0xFF565D59)

@Composable
fun AppsCustomizationScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val live = LocalNowAccent.current
    var draft by remember(live.seedArgb) { mutableStateOf(live.seed) }
    var hex by remember(draft) { mutableStateOf(formatAccentHex(draft)) }
    var hexError by remember { mutableStateOf<String?>(null) }
    val preview = remember(draft) { NowAccentPalette.fromSeed(draft) }

    Column(modifier.fillMaxSize().testTag(AppsCustomizationScreenTag).background(Cream)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 18.dp, top = 20.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("apps_customization_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Ink)
            }
            Text("Customization", color = Ink, fontWeight = FontWeight.Bold, fontSize = 28.sp)
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Pick one colour. Virlin builds five soft shades for the Now header, Focus card, and the selected dock tab. Needs You and below stay unchanged.",
                color = Muted, fontSize = 14.sp, lineHeight = 20.sp,
            )
            Text("Primary colour", fontWeight = FontWeight.SemiBold, color = Ink, fontSize = 16.sp)
            AccentColorWheel(seed = draft, onColor = {
                draft = it
                hex = formatAccentHex(it)
                hexError = null
            })
            OutlinedTextField(
                value = hex,
                onValueChange = {
                    hex = it
                    hexError = null
                },
                label = { Text("Hex · #RRGGBB") },
                singleLine = true,
                isError = hexError != null,
                supportingText = hexError?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth().testTag(AppsCustomizationHexFieldTag),
            )
            TextButton(
                onClick = {
                    val parsed = parseAccentHex(hex)
                    if (parsed == null) hexError = "Enter a valid 6-digit hex colour."
                    else {
                        draft = parsed
                        hex = formatAccentHex(parsed)
                        hexError = null
                    }
                },
                enabled = parseAccentHex(hex) != null,
            ) { Text("Use hex colour") }

            Text("Derived shades", fontWeight = FontWeight.SemiBold, color = Ink, fontSize = 16.sp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .testTag(AppsCustomizationPreviewTag)
                    .semantics { contentDescription = "Five derived accent shades" }
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, Color(0xFFE2E8E5), RoundedCornerShape(14.dp)),
            ) {
                preview.shades.forEach { shade ->
                    Box(Modifier.weight(1f).height(44.dp).background(shade))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                preview.shades.forEachIndexed { i, shade ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .background(shade, CircleShape)
                                .border(1.dp, Color(0xFFCDD6D0), CircleShape)
                                .clickable {
                                    draft = shade
                                    hex = formatAccentHex(shade)
                                    hexError = null
                                },
                        )
                        Text(if (i == 4) "Deep" else if (i == 0) "Soft" else "", fontSize = 10.sp, color = Muted)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    NowAccentStore.clear(context)
                    draft = NowAccentPalette.Default.seed
                    hex = formatAccentHex(draft)
                    hexError = null
                },
                modifier = Modifier.weight(1f).height(48.dp).testTag(AppsCustomizationResetTag),
            ) { Text("Reset") }
            Button(
                onClick = {
                    NowAccentStore.writeColor(context, draft)
                    onBack()
                },
                modifier = Modifier.weight(1f).height(48.dp).testTag(AppsCustomizationSaveTag),
                colors = ButtonDefaults.buttonColors(
                    containerColor = preview.deepest,
                    contentColor = readableOnAccent(preview.deepest),
                ),
            ) { Text("Save") }
        }
    }
}

@Composable
private fun AccentColorWheel(seed: Color, onColor: (Color) -> Unit) {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(seed.toArgb(), hsv)
    var brightness by remember(seed) { mutableFloatStateOf(hsv[2].coerceIn(0.1f, 1f)) }
    var selectedHue by remember(seed) { mutableFloatStateOf(hsv[0]) }
    var selectedSaturation by remember(seed) { mutableFloatStateOf(hsv[1]) }
    fun pick(position: androidx.compose.ui.geometry.Offset, size: androidx.compose.ui.unit.IntSize) {
        val x = position.x - size.width / 2f
        val y = position.y - size.height / 2f
        val hue = ((atan2(y, x) * 180f / PI.toFloat()) + 360f) % 360f
        val saturation = (sqrt(x * x + y * y) / (size.width / 2f)).coerceIn(0f, 1f)
        selectedHue = hue
        selectedSaturation = saturation
        onColor(Color.hsv(hue, saturation, brightness))
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier
                .widthIn(max = 220.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .testTag("apps_customization_wheel")
                .pointerInput(brightness) { detectTapGestures { pick(it, size) } }
                .pointerInput(brightness) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        pick(change.position, size)
                    }
                },
        ) {
            drawCircle(Brush.sweepGradient((0..12).map { Color.hsv((it * 30f) % 360f, 1f, brightness) }))
            drawCircle(Brush.radialGradient(listOf(Color.hsv(0f, 0f, brightness), Color.Transparent)))
            val radians = selectedHue * PI.toFloat() / 180f
            val marker = center + androidx.compose.ui.geometry.Offset(
                cos(radians), sin(radians),
            ) * (size.width / 2f * selectedSaturation)
            drawCircle(Color.Black, 8.dp.toPx(), marker, style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, 8.dp.toPx(), marker, style = Stroke(1.5.dp.toPx()))
        }
        Text("Brightness", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        Slider(
            value = brightness,
            onValueChange = {
                brightness = it
                onColor(Color.hsv(selectedHue, selectedSaturation, it))
            },
            valueRange = 0.1f..1f,
            modifier = Modifier.testTag("apps_customization_brightness"),
        )
    }
}
