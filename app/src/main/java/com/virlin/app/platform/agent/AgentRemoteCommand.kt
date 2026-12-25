package com.virlin.app.platform.agent

import com.virlin.app.domain.command.Clarification
import com.virlin.app.domain.command.CommandEngine
import com.virlin.app.domain.command.CommandResult
import com.virlin.app.domain.command.EntityKind
import com.virlin.app.domain.command.TargetRef
import com.virlin.app.domain.command.VirlinCommand
import com.virlin.app.domain.command.time.TimeExpressionParser
import com.virlin.app.domain.command.time.TimeParse
import org.json.JSONArray
import org.json.JSONObject

/**
 * Agent control phase 2: the typed boundary between a command row an assistant left in Supabase
 * and Virlin's own [VirlinCommand] contract.
 *
 * Only the kinds in [KINDS] exist; anything else is refused before Virlin sees it. Arguments are
 * plain names, ids, chosen candidate values and time phrases. They become [VirlinCommand]s and
 * then go through the same resolver and executor as the in-app Agent, so every rule (single
 * Focus, valid transitions, past times refused) still applies. Nothing here touches Room.
 */
object AgentRemoteCommand {
    const val START_TIMER = "start_timer"
    const val PAUSE_TIMER = "pause_timer"
    const val RESUME_TIMER = "resume_timer"
    const val STOP_TIMER = "stop_timer"
    const val PAUSE_ALL_TIMERS = "pause_all_timers"
    const val RESUME_ALL_TIMERS = "resume_all_timers"
    val KINDS = setOf(START_TIMER, PAUSE_TIMER, RESUME_TIMER, STOP_TIMER, PAUSE_ALL_TIMERS, RESUME_ALL_TIMERS)

    private const val MAX_TEXT = 200
    private const val MAX_CHOICES = 12

    sealed interface Decoded {
        data class Ok(val command: VirlinCommand) : Decoded
        /** Refused before resolution: [status] is `rejected` or `needs_choice`, [result] is what the assistant reads. */
        data class Answer(val status: String, val result: JSONObject) : Decoded
    }

    /** What the phone writes back on the command row. */
    data class Reply(val status: String, val result: JSONObject)

    fun decode(kind: String, args: JSONObject, time: TimeExpressionParser): Decoded {
        if (kind !in KINDS) return Decoded.Answer(REJECTED, message("This version of Virlin does not know \"${kind.take(40)}\". Update the app on the phone."))
        return when (kind) {
            START_TIMER -> {
                val target = text(args, "target") ?: return Decoded.Answer(REJECTED, message("Say which task or WorkStream to start."))
                Decoded.Ok(VirlinCommand.Control.StartTimer(targetRef(target)))
            }
            PAUSE_TIMER -> Decoded.Ok(VirlinCommand.Control.PauseTimer)
            RESUME_TIMER -> Decoded.Ok(VirlinCommand.Control.ResumeTimer)
            STOP_TIMER -> {
                val back = text(args, "back") ?: return Decoded.Ok(VirlinCommand.Control.StopTimer(null))
                when (val parsed = time.parse(timePhrase(back))) {
                    is TimeParse.Resolved -> Decoded.Ok(VirlinCommand.Control.StopTimer(parsed.intent))
                    is TimeParse.Clarify -> Decoded.Answer(NEEDS_CHOICE, JSONObject()
                        .put("message", parsed.clarification.question)
                        .put("choices", JSONArray().apply {
                            parsed.clarification.suggestions.take(MAX_CHOICES).forEach { s ->
                                put(JSONObject().put("value", s.phrase).put("title", s.label))
                            }
                        })
                        .put("choice_field", "back"))
                    is TimeParse.Unsupported -> Decoded.Answer(REJECTED, message(parsed.reason))
                }
            }
            PAUSE_ALL_TIMERS -> Decoded.Ok(VirlinCommand.Control.PauseAllTimers(text(args, "project")?.let(::targetRef)))
            RESUME_ALL_TIMERS -> Decoded.Ok(VirlinCommand.Control.ResumeAllTimers(text(args, "project")?.let(::targetRef)))
            else -> Decoded.Answer(REJECTED, message("Unknown command."))
        }
    }

    /** Maps what Virlin did to the row's final status and the text the assistant shows. */
    fun reply(outcome: CommandEngine.Outcome): Reply = when (outcome) {
        is CommandEngine.Outcome.Done -> when (val r = outcome.result) {
            is CommandResult.Executed -> Reply(DONE, message(r.summary))
            is CommandResult.Rejected -> Reply(REJECTED, message(r.reason))
            is CommandResult.Failed -> Reply(FAILED, message(r.reason))
            is CommandResult.Answered -> Reply(DONE, message("Done"))
            is CommandResult.Navigate -> Reply(DONE, message(r.summary))
        }
        is CommandEngine.Outcome.Clarify -> clarification(outcome.clarification)
        // No timer command asks for confirmation; anything that does waits for a tap on the phone (phase 3).
        is CommandEngine.Outcome.Confirm -> Reply(REJECTED, message("${outcome.confirmation.question} This needs a tap on the phone, which assistants can't do yet."))
        is CommandEngine.Outcome.Rejected -> Reply(REJECTED, message(outcome.reason))
    }

    private fun clarification(c: Clarification): Reply {
        if (!c.canChoose) return Reply(REJECTED, message(c.question))
        val choices = JSONArray()
        c.candidates.take(MAX_CHOICES).forEach { cand ->
            choices.put(JSONObject().put("value", cand.value).put("title", cand.title)
                .apply { cand.subtitle?.let { put("subtitle", it) }; cand.kind?.let { put("kind", it) } })
        }
        return Reply(NEEDS_CHOICE, message(c.question).put("choices", choices).put("choice_field", "target")
            .apply { if (c.candidates.size > MAX_CHOICES) put("more_choices", c.candidates.size - MAX_CHOICES) })
    }

    /**
     * A chosen candidate comes back as `task:<id>` / `workstream:<id>` / `project:<id>`; anything
     * else is a name (or a plain id, which the resolver recognises).
     */
    internal fun targetRef(raw: String): TargetRef {
        val i = raw.indexOf(':')
        if (i > 0) {
            val kind = EntityKind.entries.firstOrNull { it.name.equals(raw.substring(0, i), ignoreCase = true) }
            val id = raw.substring(i + 1).trim()
            if (kind != null && id.isNotEmpty()) return TargetRef.Entity(kind, id)
        }
        return TargetRef.Named(raw)
    }

    /** "until 3 PM" / "back at 3 PM" read the same as "3 PM" for the time parser. */
    internal fun timePhrase(raw: String): String {
        var t = raw.trim()
        for (prefix in listOf("back ", "until ", "till ", "til ")) if (t.startsWith(prefix, ignoreCase = true)) t = t.substring(prefix.length).trim()
        return t
    }

    private fun text(args: JSONObject, key: String): String? =
        args.optString(key, "").trim().takeIf { it.isNotEmpty() && args.opt(key) is String }?.take(MAX_TEXT)

    private fun message(text: String) = JSONObject().put("message", text)

    const val DONE = "done"
    const val REJECTED = "rejected"
    const val FAILED = "failed"
    const val NEEDS_CHOICE = "needs_choice"
}
