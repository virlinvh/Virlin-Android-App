package com.virlin.app.ui.notes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Which end of the note the jump control should reach. */
enum class NoteScrollJump {
    None,
    ToTop,
    ToBottom,
}

/**
 * Counts consecutive *fast* scroll flings in the same direction. Normal reading scrolls never
 * arm the jump control — only two quick flicks within [windowMs] do.
 *
 * [distancePx] is positive when the list moves downward (index/offset increase).
 */
internal class FastScrollJumpDetector(
    private val minSpeedPxPerMs: Float = 1.15f,
    private val minDistancePx: Float = 96f,
    private val windowMs: Long = 1_250L,
    private val neededFlicks: Int = 2,
) {
    private data class Flick(val downward: Boolean, val atMs: Long)

    private val recent = ArrayDeque<Flick>()

    fun reset() {
        recent.clear()
    }

    fun onFlingEnded(distancePx: Float, durationMs: Long, nowMs: Long): NoteScrollJump {
        if (durationMs <= 0L) {
            recent.clear()
            return NoteScrollJump.None
        }
        val speed = abs(distancePx) / durationMs.toFloat()
        if (speed < minSpeedPxPerMs || abs(distancePx) < minDistancePx) {
            recent.clear()
            return NoteScrollJump.None
        }
        val downward = distancePx > 0f
        while (recent.isNotEmpty() &&
            (nowMs - recent.first().atMs > windowMs || recent.first().downward != downward)
        ) {
            recent.removeFirst()
        }
        recent.addLast(Flick(downward, nowMs))
        if (recent.size < neededFlicks) return NoteScrollJump.None
        recent.clear()
        return if (downward) NoteScrollJump.ToBottom else NoteScrollJump.ToTop
    }
}

/**
 * ChatGPT-style white circular jump affordance over the notes list. Hidden during ordinary
 * reading; appears only after two fast flings the same way. Sits bottom-center so it does not
 * cover the green add control at bottom-right.
 */
@Composable
internal fun NoteFastScrollJumpOverlay(
    scroll: LazyListState,
    modifier: Modifier = Modifier,
) {
    val detector = remember { FastScrollJumpDetector() }
    var jump by remember { mutableStateOf(NoteScrollJump.None) }
    val scope = rememberCoroutineScope()
    val jumpState = rememberUpdatedState(jump)

    LaunchedEffect(scroll) {
        var tracking = false
        var startIndex = 0
        var startOffset = 0
        var startMs = 0L
        snapshotFlow {
            Triple(
                scroll.isScrollInProgress,
                scroll.firstVisibleItemIndex,
                scroll.firstVisibleItemScrollOffset,
            )
        }.distinctUntilChanged().collect { (moving, index, offset) ->
            val now = android.os.SystemClock.uptimeMillis()
            if (moving && !tracking) {
                tracking = true
                startIndex = index
                startOffset = offset
                startMs = now
            } else if (!moving && tracking) {
                tracking = false
                val sizes = scroll.layoutInfo.visibleItemsInfo.map { it.size }
                val avgH = if (sizes.isEmpty()) 120f else sizes.average().toFloat().coerceAtLeast(48f)
                val distance = (index - startIndex) * avgH + (offset - startOffset)
                val duration = (now - startMs).coerceAtLeast(1L)
                val armed = detector.onFlingEnded(distance, duration, now)
                if (armed == NoteScrollJump.None) {
                    // A slow read scroll dismisses a leftover jump chip.
                    if (abs(distance) > 24f && jumpState.value != NoteScrollJump.None) {
                        jump = NoteScrollJump.None
                    }
                    return@collect
                }
                val usable = when (armed) {
                    NoteScrollJump.ToBottom -> scroll.canScrollForward
                    NoteScrollJump.ToTop -> scroll.canScrollBackward
                    NoteScrollJump.None -> false
                }
                jump = if (usable) armed else NoteScrollJump.None
            }
        }
    }

    LaunchedEffect(jump) {
        if (jump == NoteScrollJump.None) return@LaunchedEffect
        delay(2_800)
        jump = NoteScrollJump.None
    }

    // Hide once the destination is reached (e.g. user flings there themselves).
    LaunchedEffect(scroll, jump) {
        if (jump == NoteScrollJump.None) return@LaunchedEffect
        snapshotFlow {
            when (jumpState.value) {
                NoteScrollJump.ToBottom -> !scroll.canScrollForward
                NoteScrollJump.ToTop -> !scroll.canScrollBackward
                NoteScrollJump.None -> true
            }
        }.collect { atEnd -> if (atEnd) jump = NoteScrollJump.None }
    }

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = jump != NoteScrollJump.None,
            enter = fadeIn() + scaleIn(initialScale = 0.86f),
            exit = fadeOut() + scaleOut(targetScale = 0.86f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // Clears the green add control (bottom-end) and the note footer fade.
                .padding(bottom = 92.dp),
        ) {
            val toBottom = jump == NoteScrollJump.ToBottom
            Surface(
                shape = CircleShape,
                color = Color.White,
                shadowElevation = 5.dp,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .size(44.dp)
                    .testTag(if (toBottom) "notes_jump_bottom" else "notes_jump_top")
                    .semantics {
                        contentDescription = if (toBottom) "Jump to bottom of note" else "Jump to top of note"
                    },
            ) {
                IconButton(
                    onClick = {
                        val target = jump
                        jump = NoteScrollJump.None
                        detector.reset()
                        scope.launch {
                            when (target) {
                                NoteScrollJump.ToTop -> scroll.animateScrollToItem(0)
                                NoteScrollJump.ToBottom -> {
                                    val last = scroll.layoutInfo.totalItemsCount - 1
                                    if (last >= 0) scroll.animateScrollToItem(last)
                                }
                                NoteScrollJump.None -> Unit
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Icon(
                        imageVector = if (toBottom) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                        contentDescription = null,
                        tint = Color(0xFF1A1A1A),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}
