package com.virlin.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Compact white card; inset / leaf / sparkles follow the Now accent ramp. */
@Composable
fun VirlinProgressBar(timeSaved: String, tasksAdvanced: String, projectsMoved: String, timeFocused: String,
    modifier: Modifier = Modifier, animateSparkles: Boolean = true, savedUnit: String = "saved", timeExternal: String = "—") {
    val shape = RoundedCornerShape(24.dp)
    val accent = com.virlin.app.ui.theme.LocalNowAccent.current
    BoxWithConstraints(modifier.fillMaxWidth()
        .shadow(if (accent.isLight) 12.dp else 9.dp, shape, ambientColor = accent.shadowAmbient, spotColor = accent.shadowSpot)
        .background(Brush.horizontalGradient(listOf(Color.White, accent.lightest)), shape)
        .border(1.dp, if (accent.isLight) accent.hairline else Color.White, shape)) {
        val narrow = maxWidth < 340.dp
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
            BoxWithConstraints(Modifier.weight(.33f).heightIn(min = if (narrow) 52.dp else 56.dp)
                .shadow(if (accent.isLight) 6.dp else 2.dp, RoundedCornerShape(18.dp),
                    ambientColor = accent.shadowAmbient, spotColor = accent.shadowSpot)
                .background(Brush.linearGradient(listOf(accent.lightest, accent.light, accent.mid)), RoundedCornerShape(18.dp))
                .border(1.dp, Color.White.copy(alpha = .6f), RoundedCornerShape(18.dp))
                .padding(horizontal = 6.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                // Shrinks long totals (e.g. "14h 05m") to fit the tile instead of truncating them.
                val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                val fitSp = (maxWidth.value / (timeSaved.length.coerceAtLeast(1) * .62f * fontScale)).coerceIn(10f, if (narrow) 24f else 28f)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(timeSaved, fontFamily = NowApprovedFont, fontWeight = FontWeight.Black,
                        fontSize = fitSp.sp, lineHeight = (fitSp * 1.15f).sp,
                        color = NowApprovedInk, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    Text(savedUnit, Modifier.padding(start = if (narrow) 3.dp else 8.dp), fontFamily = NowApprovedFont,
                        fontSize = if (narrow) 11.sp else 13.sp, fontWeight = FontWeight.SemiBold,
                        color = accent.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Canvas(Modifier.align(Alignment.BottomStart).size(if (narrow) 10.dp else 13.dp)) {
                    val ink = accent.ink
                    drawLine(ink, Offset(size.width*.45f, size.height), Offset(size.width*.45f, size.height*.38f), 1.2.dp.toPx(), StrokeCap.Round)
                    val leaf = Path().apply {
                        moveTo(size.width*.45f, size.height*.6f)
                        cubicTo(-size.width*.1f, size.height*.7f, 0f, 0f, size.width*.45f, size.height*.6f)
                        cubicTo(size.width*.9f, size.height*.7f, size.width*1.1f, -size.height*.2f, size.width*.45f, size.height*.6f)
                    }
                    drawPath(leaf, ink)
                }
            }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(1.dp).height(38.dp).background(accent.light))
            Column(Modifier.weight(.58f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SummaryTimeRow(Icons.Outlined.Schedule, "Focus", timeFocused, narrow, accent.ink)
                SummaryTimeRow(Icons.Outlined.Layers, "External", timeExternal, narrow, accent.ink)
            }
            Canvas(Modifier.weight(.1f).height(34.dp)) {
                val gold = Brush.linearGradient(listOf(accent.light, accent.mid))
                val coral = Brush.linearGradient(listOf(accent.mid, accent.deepest))
                sparkleStar(Offset(size.width*.48f, size.height*.58f), 10.dp.toPx(), gold)
                sparkleStar(Offset(size.width*.86f, size.height*.18f), 4.dp.toPx(), coral)
                sparkleStar(Offset(size.width*.16f, size.height*.2f), 2.5.dp.toPx(), gold)
            }
        }
    }
}

@Composable
private fun SummaryTimeRow(icon: ImageVector, label: String, value: String, narrow: Boolean, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(if (narrow) 14.dp else 17.dp))
        Spacer(Modifier.width(if (narrow) 5.dp else 7.dp))
        Text(label, Modifier.widthIn(min = if (narrow) 46.dp else 64.dp).padding(end = 4.dp), fontFamily = NowApprovedFont,
            fontSize = if (narrow) 11.sp else 14.sp, color = tint, maxLines = 1, softWrap = false)
        Text(value, Modifier.weight(1f, fill = false), fontFamily = NowApprovedFont, fontWeight = FontWeight.ExtraBold,
            fontSize = if (narrow) 12.sp else 16.sp, color = NowApprovedInk, maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}
