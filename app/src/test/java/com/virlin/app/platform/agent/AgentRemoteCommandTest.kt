package com.virlin.app.platform.agent

import com.virlin.app.domain.FakeClock
import com.virlin.app.domain.command.Clarification
import com.virlin.app.domain.command.CommandEngine
import com.virlin.app.domain.command.CommandPreview
import com.virlin.app.domain.command.CommandResult
import com.virlin.app.domain.command.EntityKind
import com.virlin.app.domain.command.TargetRef
import com.virlin.app.domain.command.VirlinCommand
import com.virlin.app.domain.command.time.TemporalIntent
import com.virlin.app.domain.command.time.TimeExpressionParser
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgentRemoteCommandTest {
    private val now = Instant.parse("2026-12-25T04:00:00Z") // 9:30 AM IST
    private val time = TimeExpressionParser(FakeClock(now), ZoneId.of("Asia/Kolkata"))

    private fun ok(kind: String, args: JSONObject = JSONObject()): VirlinCommand {
        val d = AgentRemoteCommand.decode(kind, args, time)
        assertTrue(d.toString(), d is AgentRemoteCommand.Decoded.Ok)
        return (d as AgentRemoteCommand.Decoded.Ok).command
    }

    @Test fun decodesEveryTimerKind() {
        assertEquals(VirlinCommand.Control.StartTimer(TargetRef.Named("Write intro")), ok("start_timer", JSONObject().put("target", " Write intro ")))
        assertEquals(VirlinCommand.Control.StartTimer(TargetRef.Entity(EntityKind.TASK, "abc")), ok("start_timer", JSONObject().put("target", "task:abc")))
        assertEquals(VirlinCommand.Control.PauseTimer, ok("pause_timer"))
        assertEquals(VirlinCommand.Control.ResumeTimer, ok("resume_timer"))
        assertEquals(VirlinCommand.Control.StopTimer(null), ok("stop_timer"))
        assertEquals(VirlinCommand.Control.StopTimer(TemporalIntent.Relative(Duration.ofMinutes(20))), ok("stop_timer", JSONObject().put("back", "in 20 minutes")))
        val until = ok("stop_timer", JSONObject().put("back", "until 3 PM")) as VirlinCommand.Control.StopTimer
        assertEquals(Instant.parse("2026-12-25T09:30:00Z"), (until.returnAt as TemporalIntent.Absolute).at)
        assertEquals(VirlinCommand.Control.PauseAllTimers(null), ok("pause_all_timers"))
        assertEquals(VirlinCommand.Control.ResumeAllTimers(TargetRef.Named("Psychology")), ok("resume_all_timers", JSONObject().put("project", "Psychology")))
    }

    @Test fun refusesUnknownKindsAndMissingTargets() {
        val unknown = AgentRemoteCommand.decode("delete_everything", JSONObject(), time)
        assertTrue(unknown is AgentRemoteCommand.Decoded.Answer && unknown.status == "rejected")
        val missing = AgentRemoteCommand.decode("start_timer", JSONObject().put("target", 42), time)
        assertTrue(missing is AgentRemoteCommand.Decoded.Answer && missing.status == "rejected")
    }

    @Test fun anUnclearReturnTimeComesBackAsChoices() {
        val d = AgentRemoteCommand.decode("stop_timer", JSONObject().put("back", "tomorrow"), time)
        assertTrue(d.toString(), d is AgentRemoteCommand.Decoded.Answer && d.status == "needs_choice")
        val r = (d as AgentRemoteCommand.Decoded.Answer).result
        assertEquals("back", r.getString("choice_field"))
        assertTrue(r.getJSONArray("choices").length() >= 2)
        assertTrue(r.getJSONArray("choices").getJSONObject(0).getString("value").startsWith("tomorrow"))
    }

    @Test fun mapsOutcomesToRowStatus() {
        assertEquals("done", AgentRemoteCommand.reply(CommandEngine.Outcome.Done(CommandResult.Executed("Paused", CommandPreview("x")))).status)
        assertEquals("rejected", AgentRemoteCommand.reply(CommandEngine.Outcome.Done(CommandResult.Rejected("No"))).status)
        assertEquals("failed", AgentRemoteCommand.reply(CommandEngine.Outcome.Done(CommandResult.Failed("Oops"))).status)
        assertEquals("rejected", AgentRemoteCommand.reply(CommandEngine.Outcome.Rejected("Nothing in Focus")).status)
        val choice = AgentRemoteCommand.reply(CommandEngine.Outcome.Clarify(Clarification("Which task?", Clarification.Kind.AMBIGUOUS_TARGET,
            listOf(Clarification.Candidate("task:a", "Write intro", "Skills Lab", "Task")), refill = { VirlinCommand.Control.PauseTimer })))
        assertEquals("needs_choice", choice.status)
        assertEquals("task:a", choice.result.getJSONArray("choices").getJSONObject(0).getString("value"))
        val notFound = AgentRemoteCommand.reply(CommandEngine.Outcome.Clarify(Clarification("No task called \"x\".", Clarification.Kind.TARGET_NOT_FOUND, emptyList())))
        assertEquals("rejected", notFound.status)
    }
}
