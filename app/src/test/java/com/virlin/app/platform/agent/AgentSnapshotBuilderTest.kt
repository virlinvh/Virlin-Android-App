package com.virlin.app.platform.agent

import com.virlin.app.domain.model.CaptureItem
import com.virlin.app.domain.model.CaptureType
import com.virlin.app.domain.model.FocusSession
import com.virlin.app.domain.model.Project
import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.TaskStatus
import com.virlin.app.domain.model.WorkStream
import com.virlin.app.domain.model.WorkStreamState
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgentSnapshotBuilderTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = Instant.parse("2026-12-22T09:30:00Z") // 3:00 PM IST
    private val t0 = now.minus(Duration.ofDays(3))

    private fun project(id: String, title: String) = Project(id = id, title = title, createdAt = t0, updatedAt = t0)
    private fun stream(id: String, title: String, projectId: String?, state: WorkStreamState, activeTaskId: String? = null) =
        WorkStream(id = id, title = title, projectId = projectId, state = state, activeTaskId = activeTaskId,
            nextHumanAction = "Next for $title", createdAt = t0, updatedAt = t0)
    private fun task(id: String, title: String, ws: String, projectId: String) =
        Task(id = id, title = title, projectId = projectId, workStreamId = ws, status = TaskStatus.TODO, createdAt = t0, updatedAt = t0)

    private fun build(hidden: Set<String> = emptySet(), sessions: List<FocusSession> = emptyList()): JSONObject {
        val projects = listOf(project("p1", "Skills Lab"), project("p2", "Private stuff"))
        val streams = listOf(
            stream("w1", "SA-015 QA", "p1", WorkStreamState.FOCUS, activeTaskId = "t1"),
            stream("w2", "Deploy check", "p1", WorkStreamState.PROCESSING),
            stream("w3", "Secret plan", "p2", WorkStreamState.READY),
            stream("w4", "Old work", "p1", WorkStreamState.DONE),
        )
        val tasks = listOf(task("t1", "Run import", "w1", "p1"), task("t2", "Hidden task", "w3", "p2"))
        val captures = listOf(
            CaptureItem(id = "c1", type = CaptureType.NOTE, content = "Call the HR team\nabout the drive", createdAt = t0, updatedAt = t0),
            CaptureItem(id = "c2", type = CaptureType.LINK, content = "", sourceUrl = "https://private.example/token=abc", createdAt = t0, updatedAt = t0),
            CaptureItem(id = "c3", type = CaptureType.NOTE, content = "hidden", projectId = "p2", createdAt = t0, updatedAt = t0),
        )
        return AgentSnapshotBuilder.build(AgentSnapshotBuilder.Input(
            projects, streams, tasks, captures, sessions, taskExecutionEnabled = false,
            hiddenProjectIds = hidden, now = now, zone = zone, deviceModel = "Pixel 8", appVersion = "test",
        ))
    }

    @Test fun focusPeriodIsSentAsTimestampsNotCounters() {
        val rootStart = now.minus(Duration.ofMinutes(50))
        val sessions = listOf(
            // Earlier, closed period yesterday (IST): 60 min.
            FocusSession("old", "w1", null, Instant.parse("2026-12-21T04:30:00Z"), Instant.parse("2026-12-21T05:30:00Z"), "t1"),
            // Current period: a closed 20-min piece, then an open piece that started 10 min ago.
            FocusSession("cur", "w1", null, rootStart, rootStart.plus(Duration.ofMinutes(20)), "t1"),
            FocusSession(FocusSession.continuationId("cur", "cur2"), "w1", null, now.minus(Duration.ofMinutes(10)), null, "t1"),
        )
        val s = build(sessions = sessions)
        val focus = s.getJSONObject("focus")
        assertEquals("w1", focus.getString("itemId"))
        assertEquals("t1", focus.getString("taskId"))
        assertEquals("Run import", focus.getString("taskTitle"))
        assertEquals(20 * 60L, focus.getLong("periodClosedSeconds"))
        assertEquals(now.minus(Duration.ofMinutes(10)).toString(), focus.getString("openPieceStartedAt"))

        val totals = s.getJSONArray("focusTotals").getJSONObject(0)
        assertEquals(80 * 60L, totals.getLong("closedSeconds")) // open piece is not counted here
        val days = totals.getJSONObject("days")
        assertEquals(60 * 60L, days.getLong("2026-12-21"))
        assertEquals(20 * 60L, days.getLong("2026-12-22"))
    }

    @Test fun pausedFocusHasNoOpenPiece() {
        val start = now.minus(Duration.ofMinutes(30))
        val s = build(sessions = listOf(FocusSession("p", "w1", null, start, start.plus(Duration.ofMinutes(12)), "t1")))
        val focus = s.getJSONObject("focus")
        assertEquals(12 * 60L, focus.getLong("periodClosedSeconds"))
        assertFalse(focus.has("openPieceStartedAt"))
    }

    @Test fun hiddenProjectsNeverLeaveThePhone() {
        val s = build(hidden = setOf("p2"), sessions = listOf(
            FocusSession("h", "w3", null, now.minus(Duration.ofHours(2)), now.minus(Duration.ofHours(1)), null)))
        val text = s.toString()
        assertFalse(text.contains("Private stuff"))
        assertFalse(text.contains("Secret plan"))
        assertFalse(text.contains("Hidden task"))
        assertFalse(text.contains("\"c3\""))
        assertFalse(text.contains("\"w3\""))
        assertEquals(1, s.getInt("hiddenProjectCount"))
        assertEquals(1, s.getJSONArray("projects").length())
    }

    @Test fun inboxKeepsTitlesOnlyAndNeverLinkAddresses() {
        val s = build()
        val text = s.toString()
        assertFalse(text.contains("private.example"))
        assertFalse(text.contains("about the drive"))
        val inbox = s.getJSONArray("inbox")
        val titles = (0 until inbox.length()).map { inbox.getJSONObject(it).getString("title") }.toSet()
        assertTrue("Call the HR team" in titles)
        assertTrue("Link" in titles)
    }

    @Test fun finishedStreamsStayOutOfTheAttentionQueues() {
        val s = build()
        val attention = s.getJSONArray("attention")
        val ids = (0 until attention.length()).map { attention.getJSONObject(it).getString("id") }
        assertFalse("w4" in ids)
        assertTrue("w2" in ids)
        assertEquals("HUMAN", attention.getJSONObject(0).getString("mode"))
    }

    @Test fun splitByDayCutsAtLocalMidnight() {
        val parts = mutableMapOf<String, Long>()
        // 23:30 IST to 00:45 IST next day.
        AgentSnapshotBuilder.splitByDay(Instant.parse("2026-12-21T18:00:00Z"), Instant.parse("2026-12-21T19:15:00Z"), zone) { d, s ->
            parts[d.toString()] = s
        }
        assertEquals(mapOf("2026-12-21" to 1800L, "2026-12-22" to 2700L), parts)
    }
}
