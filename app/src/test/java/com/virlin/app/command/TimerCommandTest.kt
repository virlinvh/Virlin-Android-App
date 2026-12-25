package com.virlin.app.command

import com.virlin.app.domain.FakeClock
import com.virlin.app.domain.SequentialIdProvider
import com.virlin.app.domain.action.DefaultVirlinActions
import com.virlin.app.domain.command.CommandEngine
import com.virlin.app.domain.command.CommandEngine.Outcome
import com.virlin.app.domain.command.CommandResult
import com.virlin.app.domain.command.TargetRef
import com.virlin.app.domain.command.VirlinCommand.Control
import com.virlin.app.domain.command.time.TemporalIntent
import com.virlin.app.domain.model.Project
import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.WorkStream
import com.virlin.app.domain.model.WorkStreamState
import com.virlin.app.domain.model.executionStream
import com.virlin.app.domain.repository.InMemoryWorkStreamRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Agent control phase 2: timer commands go through the resolver and executor to existing actions. */
class TimerCommandTest {
    private val start = Instant.parse("2026-12-25T04:00:00Z")
    private val zone = ZoneId.of("Asia/Kolkata")

    private fun stream(id: String, title: String = id, project: String? = null) =
        WorkStream(id, title, projectId = project, state = WorkStreamState.READY, createdAt = start, updatedAt = start)
    private fun task(id: String, title: String, ws: String = "s", parent: String? = null, order: Int = 0) =
        Task(id, title, workStreamId = ws, parentTaskId = parent, order = order, createdAt = start, updatedAt = start)

    private class Fixture(val repo: InMemoryWorkStreamRepository, val clock: FakeClock, zone: ZoneId) {
        val actions = DefaultVirlinActions(repo, clock, SequentialIdProvider())
        val engine = CommandEngine(actions, repo, clock, zone)
        fun at(seconds: Long) { clock.current = clock.current.plusSeconds(seconds) }
        suspend fun run(c: com.virlin.app.domain.command.VirlinCommand): CommandResult =
            when (val o = engine.submit(c)) {
                is Outcome.Done -> o.result
                else -> { fail("expected a result, got $o"); error("") }
            }
        suspend fun state(taskId: String) = repo.getTask(taskId)!!.executionStream().state
    }

    private fun taskFixture(vararg tasks: Task, streams: List<WorkStream> = listOf(stream("s", "Skills Lab"))) =
        Fixture(InMemoryWorkStreamRepository(streams, seedTasks = tasks.toList(), taskExecutionEnabled = true), FakeClock(start), zone)

    @Test fun startPauseResumeStopATaskTimer() = runTest {
        val f = taskFixture(task("t1", "Write intro"), task("t2", "Record audio", order = 1))
        assertTrue(f.run(Control.StartTimer(TargetRef.Named("Write intro"))) is CommandResult.Executed)
        assertEquals(WorkStreamState.FOCUS, f.state("t1"))
        assertNotNull(f.repo.allFocusSessions().singleOrNull { it.isOpen && it.taskId == "t1" })

        f.at(600)
        val paused = f.run(Control.PauseTimer)
        assertTrue(paused.toString(), paused is CommandResult.Executed)
        assertEquals("pause keeps the Focus", WorkStreamState.FOCUS, f.state("t1"))
        assertTrue(f.repo.allFocusSessions().none { it.isOpen })
        assertTrue("a second pause is refused", f.run(Control.PauseTimer) is CommandResult.Rejected)

        f.at(300)
        assertTrue(f.run(Control.ResumeTimer) is CommandResult.Executed)
        assertEquals(1, f.repo.allFocusSessions().count { it.isOpen })
        assertTrue("resuming a running timer is refused", f.run(Control.ResumeTimer) is CommandResult.Rejected)

        f.at(60)
        assertTrue(f.run(Control.StopTimer()) is CommandResult.Executed)
        assertEquals(WorkStreamState.READY, f.state("t1"))
        assertTrue(f.repo.allFocusSessions().none { it.isOpen })
        assertEquals(Outcome.Rejected::class, f.engine.submit(Control.StopTimer())::class)
    }

    @Test fun startingAnotherTimerSetsTheFirstAside() = runTest {
        val f = taskFixture(task("t1", "Write intro"), task("t2", "Record audio", order = 1))
        f.run(Control.StartTimer(TargetRef.Named("t1")))
        val r = f.run(Control.StartTimer(TargetRef.Named("Record audio")))
        assertTrue(r.toString(), r is CommandResult.Executed)
        assertEquals(WorkStreamState.FOCUS, f.state("t2"))
        assertEquals("a displaced task keeps its time and waits paused", WorkStreamState.PAUSED, f.state("t1"))
        assertEquals("single Focus", 1, f.repo.allFocusSessions().count { it.isOpen })
    }

    @Test fun aWorkStreamStartsOnItsNextOpenTask() = runTest {
        val f = taskFixture(task("t1", "Write intro"), task("t2", "Record audio", order = 1))
        assertTrue(f.run(Control.StartTimer(TargetRef.Named("Skills Lab"))) is CommandResult.Executed)
        assertEquals(WorkStreamState.FOCUS, f.state("t1"))
    }

    @Test fun aTaskWithSubtasksAsksWhichSubtask() = runTest {
        val f = taskFixture(task("p", "Episode"), task("c1", "Script", parent = "p"), task("c2", "Edit", parent = "p", order = 1))
        val o = f.engine.submit(Control.StartTimer(TargetRef.Named("Episode")))
        assertTrue(o.toString(), o is Outcome.Clarify)
        val clarification = (o as Outcome.Clarify).clarification
        assertEquals(listOf("Script", "Edit"), clarification.candidates.map { it.title })
        val chosen = f.engine.choose(clarification, clarification.candidates[1].value)
        assertTrue(chosen.toString(), chosen is Outcome.Done && chosen.result is CommandResult.Executed)
        assertEquals(WorkStreamState.FOCUS, f.state("c2"))
    }

    @Test fun externalWorkHasNoFocusTimer() = runTest {
        val f = taskFixture(task("t1", "Render video").copy(executionPreference = com.virlin.app.domain.model.ExecutionPreference.EXTERNAL))
        val r = f.run(Control.StartTimer(TargetRef.Named("Render video")))
        assertTrue(r.toString(), r is CommandResult.Rejected && r.reason.contains("external"))
        assertNull(f.repo.allFocusSessions().firstOrNull())
    }

    @Test fun anAmbiguousNameAsks() = runTest {
        val f = taskFixture(task("t1", "Write intro"), task("t2", "Write outro", order = 1))
        assertTrue(f.engine.submit(Control.StartTimer(TargetRef.Named("Write"))) is Outcome.Clarify)
        assertNull(f.repo.allFocusSessions().firstOrNull())
    }

    @Test fun pauseAllAndResumeAll() = runTest {
        val f = taskFixture(task("t1", "Write intro"))
        f.run(Control.StartTimer(TargetRef.Named("Write intro")))
        f.at(120)
        val paused = f.run(Control.PauseAllTimers())
        assertTrue(paused.toString(), paused is CommandResult.Executed && paused.summary.startsWith("Paused 1 timer"))
        assertEquals(WorkStreamState.PAUSED, f.state("t1"))
        val again = f.run(Control.PauseAllTimers())
        assertTrue(again is CommandResult.Executed && again.summary == "No timers were running")
        f.at(60)
        val resumed = f.run(Control.ResumeAllTimers())
        assertTrue(resumed.toString(), resumed is CommandResult.Executed && resumed.summary.startsWith("Resumed 1 timer"))
        assertEquals(WorkStreamState.FOCUS, f.state("t1"))
    }

    @Test fun legacyStreamsStopWithAReturnTime() = runTest {
        val project = Project("p", "Psychology", createdAt = start, updatedAt = start)
        val f = Fixture(InMemoryWorkStreamRepository(listOf(stream("a", "Reels", "p"), stream("b", "Admin")), seedProjects = listOf(project)), FakeClock(start), zone)
        assertTrue(f.run(Control.StartTimer(TargetRef.Named("Reels"))) is CommandResult.Executed)
        assertEquals(WorkStreamState.FOCUS, f.repo.getStream("a")!!.state)
        val unrelated = f.run(Control.PauseAllTimers(TargetRef.Named("Psychology")))
        assertTrue(unrelated.toString(), unrelated is CommandResult.Executed && unrelated.summary.startsWith("Paused 1 timer"))
        f.run(Control.ResumeAllTimers(TargetRef.Named("Psychology")))
        assertEquals(WorkStreamState.FOCUS, f.repo.getStream("a")!!.state)
        val stopped = f.run(Control.StopTimer(TemporalIntent.Relative(Duration.ofMinutes(20))))
        assertTrue(stopped.toString(), stopped is CommandResult.Executed)
        val a = f.repo.getStream("a")!!
        assertEquals(WorkStreamState.SNOOZED, a.state)
        assertEquals(start.plus(Duration.ofMinutes(20)), a.snoozedUntil)
    }

    @Test fun aProjectIsNotATimerTarget() = runTest {
        val project = Project("p", "Psychology", createdAt = start, updatedAt = start)
        val f = Fixture(InMemoryWorkStreamRepository(listOf(stream("a", "Reels", "p")), seedProjects = listOf(project)), FakeClock(start), zone)
        val o = f.engine.submit(Control.StartTimer(TargetRef.Named("Psychology")))
        assertTrue(o.toString(), o is Outcome.Clarify || o is Outcome.Rejected)
        assertEquals(WorkStreamState.READY, f.repo.getStream("a")!!.state)
    }
}
