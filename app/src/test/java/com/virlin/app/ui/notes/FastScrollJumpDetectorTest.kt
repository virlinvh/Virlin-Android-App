package com.virlin.app.ui.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class FastScrollJumpDetectorTest {
    private val detector = FastScrollJumpDetector(
        minSpeedPxPerMs = 1.0f,
        minDistancePx = 50f,
        windowMs = 1_000L,
        neededFlicks = 2,
    )

    @Test fun slowReadingScrollNeverArmsJump() {
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(40f, 80L, 100L))
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(200f, 400L, 200L))
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(200f, 400L, 300L))
    }

    @Test fun twoFastDownFlicksArmJumpToBottom() {
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(300f, 120L, 100L))
        assertEquals(NoteScrollJump.ToBottom, detector.onFlingEnded(280f, 100L, 400L))
    }

    @Test fun twoFastUpFlicksArmJumpToTop() {
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(-260f, 100L, 100L))
        assertEquals(NoteScrollJump.ToTop, detector.onFlingEnded(-300f, 110L, 350L))
    }

    @Test fun oppositeDirectionResetsTheStreak() {
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(300f, 100L, 100L))
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(-300f, 100L, 200L))
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(300f, 100L, 300L))
        assertEquals(NoteScrollJump.ToBottom, detector.onFlingEnded(300f, 100L, 400L))
    }

    @Test fun staleFlickOutsideWindowDoesNotCount() {
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(300f, 100L, 100L))
        assertEquals(NoteScrollJump.None, detector.onFlingEnded(300f, 100L, 2_000L))
        assertEquals(NoteScrollJump.ToBottom, detector.onFlingEnded(300f, 100L, 2_200L))
    }
}
