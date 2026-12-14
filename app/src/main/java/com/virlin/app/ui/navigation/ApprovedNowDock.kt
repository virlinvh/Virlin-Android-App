package com.virlin.app.ui.navigation

import android.animation.ValueAnimator
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import com.virlin.app.ui.screens.NowApprovedFont
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Emphasized decelerate: moves immediately, settles softly — feels faster than FastOutSlowIn. */
private val GlideEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val GlideMillis = 165

/** One shared dock navigates to the existing pages; it never owns destination content. */
@Composable
@Suppress("UNUSED_PARAMETER") // count kept so callers stay stable; Apps no longer shows a badge.
internal fun ApprovedNowDock(route: String, count: Int, onNavigate: (String) -> Unit, modifier: Modifier = Modifier) {
    fun indexOf(r: String?) = RootDestination.entries.indexOfFirst { it.route == r }.coerceAtLeast(0)
    val reduced = !ValueAnimator.areAnimatorsEnabled()
    val position = remember { Animatable(indexOf(route).toFloat()) }
    val stretch = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // Optimistic selection + bubble start on the tap. Do NOT wait for NavController/route —
    // heavy destination composition used to stall the bubble until the page finished building.
    var pending by remember { mutableStateOf<String?>(null) }
    var travel by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    suspend fun glideTo(target: Int) {
        if (reduced) {
            position.snapTo(target.toFloat())
            stretch.snapTo(0f)
            return
        }
        try {
            if (abs(position.value - target.toFloat()) < 0.001f) return
            coroutineScope {
                launch {
                    stretch.animateTo(1f, tween(GlideMillis / 2, easing = FastOutLinearInEasing))
                    stretch.animateTo(0f, tween(GlideMillis / 2, easing = LinearOutSlowInEasing))
                }
                position.animateTo(target.toFloat(), tween(GlideMillis, easing = GlideEasing))
            }
            position.snapTo(target.toFloat())
        } finally {
            // Cancelled mid-flight used to leave the bubble squashed — that reads as a glitch.
            stretch.snapTo(0f)
        }
    }
    // External route changes (back / deep link) move the bubble. When this tap's pending route
    // lands, only clear pending — never restart the in-flight glide (that hitch felt like lag).
    LaunchedEffect(route) {
        if (pending == route) {
            pending = null
            return@LaunchedEffect
        }
        travel?.cancel()
        pending = null
        travel = scope.launch { glideTo(indexOf(route)) }
    }
    val onTap: (String) -> Unit = { target ->
        if (target != (pending ?: route)) {
            pending = target
            travel?.cancel()
            travel = scope.launch { glideTo(indexOf(target)) }
        }
        // Navigate in the same tap. The bubble is already optimistic via [pending]; root-tab
        // NavHost uses no cross-fade so destination work cannot retime the glide.
        onNavigate(target)
    }
    val shownRoute = pending ?: route
    Box(modifier.fillMaxWidth().testTag(BottomNavTag).drawWithCache {
        val w = size.width; val h = size.height
        val rose = Brush.radialGradient(listOf(Color(0xFFFF9DB4), Color(0x99FFC3CE), Color.Transparent), Offset(0f,h), w*.7f)
        val green = Brush.radialGradient(listOf(Color(0xFFAFF0D7), Color(0x70CBF7E5), Color.Transparent), Offset(w*.5f,h), w*.6f)
        val violet = Brush.radialGradient(listOf(Color(0xFFBC94EC), Color(0x80DEC9F8), Color.Transparent), Offset(w,h), w*.65f)
        val feather = Brush.verticalGradient(listOf(Color.White, Color.White.copy(alpha = .2f), Color.Transparent), endY = h*.9f)
        // The page above dissolves into the dock instead of meeting a hard white edge. Drawn
        // over the content's last few dp (the bar sits above the content); it never takes touches.
        val fade = 28.dp.toPx()
        val fadeIn = Brush.verticalGradient(0f to Color.White.copy(alpha = 0f), .4f to Color.White.copy(alpha = .3f),
            .75f to Color.White.copy(alpha = .78f), 1f to Color.White, startY = -fade, endY = 0f)
        onDrawBehind {
            drawRect(fadeIn, topLeft = Offset(0f, -fade), size = Size(w, fade))
            drawRect(Color.White); drawRect(green); drawRect(rose); drawRect(violet); drawRect(feather)
        }
    }.windowInsetsPadding(NavigationBarDefaults.windowInsets).padding(horizontal = 12.dp, vertical = 6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(82.dp)) {
            val slot = maxWidth / 4
            val density = LocalDensity.current
            Canvas(Modifier.matchParentSize()) {
                val w = size.width; val h = size.height
                fun x(v: Float) = w*v/400f
                fun y(v: Float) = h*v/90f
                val p = Path().apply {
                    moveTo(x(3f),y(42f))
                    cubicTo(x(6f),y(17f),x(22f),y(4f),x(47f),y(4f))
                    cubicTo(x(72f),y(3f),x(82f),y(16f),x(111f),y(14f))
                    cubicTo(x(138f),y(12f),x(151f),y(4f),x(175f),y(11f))
                    cubicTo(x(204f),y(20f),x(225f),y(16f),x(248f),y(11f))
                    cubicTo(x(272f),y(5f),x(288f),y(17f),x(312f),y(13f))
                    cubicTo(x(338f),y(10f),x(356f),y(4f),x(372f),y(12f))
                    cubicTo(x(392f),y(21f),x(399f),y(40f),x(395f),y(55f))
                    cubicTo(x(393f),y(75f),x(375f),y(84f),x(355f),y(84f))
                    cubicTo(x(328f),y(86f),x(307f),y(77f),x(282f),y(80f))
                    cubicTo(x(254f),y(84f),x(240f),y(88f),x(217f),y(82f))
                    cubicTo(x(193f),y(74f),x(177f),y(75f),x(152f),y(81f))
                    cubicTo(x(126f),y(88f),x(110f),y(85f),x(89f),y(80f))
                    cubicTo(x(68f),y(74f),x(52f),y(86f),x(32f),y(81f))
                    cubicTo(x(12f),y(77f),x(-1f),y(62f),x(3f),y(42f)); close()
                }
                drawPath(p, Brush.verticalGradient(listOf(Color(0xFFFCF8FF), Color(0xFFF4EAFA), Color(0xFFE8DCF2))))
                clipRect(bottom = h*.5f) { drawPath(p, Color.White, style = Stroke(1.dp.toPx())) }
            }
            val blob = remember { GenericShape { s, _ ->
                moveTo(s.width*.06f,s.height*.49f)
                cubicTo(s.width*.1f,-s.height*.04f,s.width*.58f,-s.height*.07f,s.width*.9f,s.height*.35f)
                cubicTo(s.width*1.18f,s.height*.82f,s.width*.75f,s.height*1.06f,s.width*.32f,s.height*.95f)
                cubicTo(s.width*.08f,s.height*.9f,-s.width*.03f,s.height*.72f,s.width*.06f,s.height*.49f); close()
            } }
            val accent = com.virlin.app.ui.theme.LocalNowAccent.current
            // Idle chrome uses ink tones so pale themes stay readable on the white dock.
            val idleIcon = accent.ink
            val idleLabel = accent.ink
            // Read Animatable values only in layout/draw lambdas — never as composed state —
            // so the bubble can glide without recomposing every tab every frame.
            Box(Modifier.offset {
                    IntOffset(with(density) { (slot * (position.value + .08f)).toPx() }.roundToInt(), 1)
                }
                .width(slot*.84f).height(68.dp).graphicsLayer {
                    scaleX = 1f + .13f*stretch.value; scaleY = 1f - .12f*stretch.value
                    shape = blob
                    shadowElevation = (if (accent.isLight) 10.dp else 4.dp).toPx()
                    ambientShadowColor = accent.shadowAmbient
                    spotShadowColor = accent.shadowSpot
                }.background(Brush.linearGradient(listOf(accent.mid, accent.strong, accent.deepest)), blob))
            val base = when {
                slot >= 92.dp -> 14f
                slot >= 80.dp -> 12.5f
                else -> 11.5f
            }
            // "Momentum" (the longest label) must stay whole at large font scales.
            val labelSize = minOf(base, slot.value * .9f / (8 * .62f) / density.fontScale).sp
            // The bubble narrows toward its foot where the label sits; a label wider than that
            // band (Momentum) condenses and lifts a little as the bubble arrives. Others stay put.
            val measurer = rememberTextMeasurer()
            val bubbleBandPx = with(density) { (slot * .84f * .72f).toPx() }
            val liftPx = with(density) { 2.5.dp.toPx() }
            Row(Modifier.matchParentSize(), verticalAlignment = Alignment.CenterVertically) {
                RootDestination.entries.forEachIndexed { slotIndex, destination ->
                    val active = shownRoute == destination.route
                    // How much of the bubble sits under this tab; read only while drawing, so the
                    // white/theme hand-over follows the bubble without recomposing per frame.
                    val onBubble = { (1f - abs(position.value - slotIndex) * 1.4f).coerceIn(0f, 1f) }
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val pressScale by animateFloatAsState(if (pressed && !reduced) .94f else 1f,
                        tween(if (pressed) 70 else 140, easing = FastOutSlowInEasing), label = "dockPress")
                    // No ripple: the travelling bubble and this press scale are the only feedback.
                    Column(Modifier.weight(1f).fillMaxHeight().testTag(bottomNavItemTag(destination))
                        .semantics { contentDescription = destination.label }
                        .selectable(active, interactionSource = interaction, indication = null, role = Role.Tab,
                            onClick = { onTap(destination.route) })
                        .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                        .padding(top = 10.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box {
                            Box(Modifier.graphicsLayer { alpha = 1f - onBubble() }) {
                                DockIcon(destination, active = false, tint = idleIcon)
                            }
                            Box(Modifier.graphicsLayer { alpha = onBubble() }) {
                                DockIcon(destination, active = true, tint = Color.White)
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        val fit = remember(destination.label, labelSize, bubbleBandPx, measurer) {
                            val wide = measurer.measure(destination.label, TextStyle(fontFamily = NowApprovedFont,
                                fontSize = labelSize, fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false).size.width
                            if (wide > 0) minOf(1f, bubbleBandPx / wide) else 1f
                        }
                        Box(Modifier.graphicsLayer {
                            if (fit < 1f) {
                                val b = onBubble()
                                scaleX = 1f - (1f - fit) * b
                                scaleY = 1f - (1f - fit) * .45f * b
                                translationY = -liftPx * b
                            }
                        }, contentAlignment = Alignment.Center) {
                            Text(destination.label, Modifier.graphicsLayer { alpha = 1f - onBubble() }, color = idleLabel,
                                fontFamily = NowApprovedFont, fontSize = labelSize, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            Text(destination.label, Modifier.clearAndSetSemantics {}.graphicsLayer { alpha = onBubble() }, color = Color.White,
                                fontFamily = NowApprovedFont, fontSize = labelSize, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Now / Projects use vector icons. Momentum is rising saved progress (bars + peak).
 * Apps is a plain grid — no badge. [tint] is the app theme idle shade, or white on the bubble.
 */
@Composable
private fun DockIcon(destination: RootDestination, active: Boolean, tint: Color) {
    when (destination) {
        RootDestination.PULSE -> Canvas(Modifier.size(26.dp)) {
            val w = size.width
            val paint = SolidColor(tint)
            val barW = w * .17f
            val gap = w * .09f
            val base = w * .9f
            val heights = floatArrayOf(.36f, .56f, .78f)
            var x = w * .14f
            heights.forEach { h ->
                val top = base - w * h
                drawRoundRect(paint, Offset(x, top), Size(barW, base - top), CornerRadius(barW * .45f))
                x += barW + gap
            }
            // Peak spark — gains kept / motivating upward finish.
            val peak = Offset(w * .82f, w * .16f)
            drawCircle(paint, w * .1f, peak)
            drawLine(paint, Offset(peak.x, peak.y - w * .14f), Offset(peak.x, peak.y + w * .02f),
                w * .07f, StrokeCap.Round)
            drawLine(paint, Offset(peak.x - w * .08f, peak.y - w * .05f),
                Offset(peak.x, peak.y - w * .14f), w * .07f, StrokeCap.Round)
            drawLine(paint, Offset(peak.x + w * .08f, peak.y - w * .05f),
                Offset(peak.x, peak.y - w * .14f), w * .07f, StrokeCap.Round)
        }
        RootDestination.INBOX -> Canvas(Modifier.size(25.dp)) {
            val cell = size.width * .27f
            val gap = (size.width - cell * 3) / 2
            val fill = SolidColor(tint)
            for (r in 0 until 3) for (c in 0 until 3) drawRoundRect(fill,
                Offset(c * (cell + gap), r * (cell + gap)), Size(cell, cell), CornerRadius(cell * .3f))
        }
        else -> Icon(if (active) destination.selectedIcon else destination.icon, null, tint = tint,
            modifier = Modifier.size(if (destination == RootDestination.STREAMS) 23.dp else 26.dp))
    }
}
