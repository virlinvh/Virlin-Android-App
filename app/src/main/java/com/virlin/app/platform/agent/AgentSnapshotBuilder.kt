package com.virlin.app.platform.agent

import com.virlin.app.domain.model.CaptureItem
import com.virlin.app.domain.model.CaptureStatus
import com.virlin.app.domain.model.ExecutionModeResolver
import com.virlin.app.domain.model.FocusSession
import com.virlin.app.domain.model.Project
import com.virlin.app.domain.model.ProgressResult
import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.WorkStream
import com.virlin.app.domain.model.WorkStreamState
import com.virlin.app.domain.model.effectiveAttentionState
import com.virlin.app.domain.model.executionItems
import com.virlin.app.domain.progress.ProgressCalculator
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds the read-only summary (snapshot schema 1) the phone uploads for assistants.
 *
 * Read-only projection of domain state: titles, states and timestamps. It never includes note
 * text, file contents or anything from a project the user hid from assistants. Elapsed time is
 * sent as start timestamps plus closed totals, never as a ticking counter, so the server can
 * compute live values. The contract is mirrored by `supabase/functions/mcp/render.ts`.
 */
object AgentSnapshotBuilder {
    const val SCHEMA = 1
    private const val DAYS_KEPT = 35L
    private const val TEXT_LIMIT = 280
    private const val TITLE_LIMIT = 200
    /** Upload cap; larger workspaces drop finished tasks first, then open ones. */
    const val MAX_TASKS = 4000

    data class Input(
        val projects: List<Project>,
        val streams: List<WorkStream>,
        val tasks: List<Task>,
        val captures: List<CaptureItem>,
        val sessions: List<FocusSession>,
        val taskExecutionEnabled: Boolean,
        val hiddenProjectIds: Set<String>,
        val now: Instant,
        val zone: ZoneId,
        val deviceModel: String,
        val appVersion: String,
        /** Phase 2: Virlin is on screen, so a Focus with no running session was paused on purpose. */
        val appOnScreen: Boolean = false,
    )

    fun build(input: Input): JSONObject {
        val hidden = input.hiddenProjectIds
        val tasksById = input.tasks.associateBy { it.id }
        val streamsById = input.streams.associateBy { it.id }
        val projectsById = input.projects.associateBy { it.id }

        fun taskProject(t: Task): String? = t.projectId ?: t.workStreamId?.let { streamsById[it]?.projectId }
        fun isHiddenProject(id: String?) = id != null && id in hidden
        /** Focus sessions are owned by a WorkStream id, or a standalone task's own id. */
        fun ownerProject(ownerId: String): String? =
            streamsById[ownerId]?.projectId ?: tasksById[ownerId]?.let(::taskProject)

        val visibleProjects = input.projects.filter { it.id !in hidden }
        val visibleStreams = input.streams.filter { !isHiddenProject(it.projectId) }
        val visibleTasks = input.tasks.filter { !isHiddenProject(taskProject(it)) }

        val out = JSONObject()
            .put("schema", SCHEMA)
            .put("generatedAt", input.now.toString())
            .put("timeZone", input.zone.id)
            .put("device", JSONObject().put("model", input.deviceModel).put("appVersion", input.appVersion))
            .put("hiddenProjectCount", input.projects.count { it.id in hidden })
            .put("appOnScreen", input.appOnScreen)

        // ---- attention queues (what Now shows)
        val items = if (input.taskExecutionEnabled) executionItems(input.streams, input.tasks) else input.streams
        val attention = JSONArray()
        var focusItem: WorkStream? = null
        var focusHidden = false
        for (item in items) {
            if (item.state == WorkStreamState.DONE) continue
            val task = tasksById[item.id]
            val workStreamId = if (task != null) task.workStreamId else item.id
            val projectId = item.projectId ?: task?.let(::taskProject)
            if (isHiddenProject(projectId)) {
                if (item.state == WorkStreamState.FOCUS) focusHidden = true
                continue
            }
            if (item.state == WorkStreamState.FOCUS && focusItem == null) focusItem = item
            val activeTask = task ?: item.activeTaskId?.let(tasksById::get)
            val mode = if (task != null) {
                ExecutionModeResolver.resolveTask(task, tasksById, task.workStreamId?.let(streamsById::get),
                    projectId?.let(projectsById::get)?.defaultExecutionMode)
            } else {
                ExecutionModeResolver.resolveWorkStream(item, projectId?.let(projectsById::get)?.defaultExecutionMode)
            }
            attention.put(JSONObject()
                .put("id", item.id)
                .put("kind", if (task != null) "task" else "workstream")
                .put("title", clip(item.title, TITLE_LIMIT))
                .putOpt("taskTitle", activeTask?.title?.let { clip(it, TITLE_LIMIT) })
                .putOpt("workStreamId", workStreamId)
                .putOpt("taskId", activeTask?.id)
                .putOpt("projectId", projectId)
                .put("state", item.state.name)
                .put("effectiveState", effectiveAttentionState(item, input.now).name)
                .put("mode", mode.name)
                .putOpt("tool", item.tool?.let { clip(it, 80) })
                .putOpt("checkAt", item.checkAt?.toString())
                .putOpt("snoozedUntil", item.snoozedUntil?.toString())
                .putOpt("snoozeReason", item.snoozeReason?.name)
                .putOpt("processingStartedAt", item.processingStartedAt?.toString())
                .put("externalTrackedSeconds", item.externalTrackedSeconds)
                .put("externalPaused", item.externalTrackingPaused)
                .putOpt("attentionRank", item.attentionRank)
                .putOpt("nextAction", item.nextHumanAction?.let { clip(it, TEXT_LIMIT) })
                .putOpt("waitingFor", item.waitingFor?.let { clip(it, TEXT_LIMIT) })
                .putOpt("blocker", item.blockerReason?.let { clip(it, TEXT_LIMIT) })
                .put("updatedAt", item.updatedAt.toString()))
        }
        out.put("attention", attention)
        if (focusHidden && focusItem == null) out.put("focusHidden", true)

        // ---- current focus period, from FocusSession timestamps
        out.put("focus", focusItem?.let { item ->
            val task = tasksById[item.id]
            val ownerId = if (task != null) task.workStreamId ?: task.id else item.id
            val sessions = input.sessions.filter { it.workStreamId == ownerId && (task == null || it.taskId == task.id) }
            val open = sessions.firstOrNull { it.isOpen }
            val anchor = open ?: sessions.maxByOrNull { it.startedAt }
            val root = anchor?.periodRootId
            val closed = if (root == null) 0L else sessions
                .filter { it.periodRootId == root && !it.isOpen }
                .sumOf { s -> s.endedAt?.let { safeSeconds(s.startedAt, it) } ?: 0L }
            val activeTask = task ?: item.activeTaskId?.let(tasksById::get)
            JSONObject()
                .put("itemId", item.id)
                .put("workStreamId", ownerId)
                .putOpt("taskId", activeTask?.id)
                .putOpt("projectId", item.projectId ?: task?.let(::taskProject))
                .put("title", clip(item.title, TITLE_LIMIT))
                .putOpt("taskTitle", activeTask?.title?.let { clip(it, TITLE_LIMIT) })
                .put("periodClosedSeconds", closed)
                .putOpt("openPieceStartedAt", open?.startedAt?.toString())
                .putOpt("nextAction", item.nextHumanAction?.let { clip(it, TEXT_LIMIT) })
        } ?: JSONObject.NULL)

        // ---- structure
        out.put("projects", JSONArray().apply {
            visibleProjects.forEach { p ->
                val progress = ProgressCalculator.ofProject(input.tasks, input.streams, p.id)
                put(JSONObject()
                    .put("id", p.id)
                    .put("title", clip(p.title, TITLE_LIMIT))
                    .put("status", p.status.name)
                    .put("progressPercent", if (progress is ProgressResult.Structured)
                        (progress.fraction * 100).roundToInt() else JSONObject.NULL))
            }
        })
        out.put("workstreams", JSONArray().apply {
            visibleStreams.forEach { w ->
                put(JSONObject()
                    .put("id", w.id)
                    .put("title", clip(w.title, TITLE_LIMIT))
                    .putOpt("projectId", w.projectId)
                    .put("state", w.state.name)
                    .put("mode", ExecutionModeResolver.resolveWorkStream(w,
                        w.projectId?.let(projectsById::get)?.defaultExecutionMode).name)
                    .putOpt("tool", w.tool?.let { clip(it, 80) })
                    .putOpt("activeTaskId", w.activeTaskId)
                    .putOpt("nextAction", w.nextHumanAction?.let { clip(it, TEXT_LIMIT) })
                    .putOpt("waitingFor", w.waitingFor?.let { clip(it, TEXT_LIMIT) })
                    .putOpt("blocker", w.blockerReason?.let { clip(it, TEXT_LIMIT) })
                    .putOpt("checkAt", w.checkAt?.toString())
                    .putOpt("snoozedUntil", w.snoozedUntil?.toString())
                    .putOpt("completedAt", w.completedAt?.toString()))
            }
        })
        val keptTasks = if (visibleTasks.size <= MAX_TASKS) visibleTasks else {
            out.put("truncated", true)
            visibleTasks.sortedBy { if (it.status.isTerminal) 1 else 0 }.take(MAX_TASKS)
        }
        out.put("tasks", JSONArray().apply {
            keptTasks.forEach { t ->
                put(JSONObject()
                    .put("id", t.id)
                    .put("title", clip(t.title, TITLE_LIMIT))
                    .putOpt("projectId", taskProject(t))
                    .putOpt("workStreamId", t.workStreamId)
                    .putOpt("parentTaskId", t.parentTaskId)
                    .put("status", t.status.name)
                    .put("order", t.order)
                    .putOpt("dueAt", t.dueAt?.toString())
                    .putOpt("estimateMinutes", t.estimatedEffort?.toMinutes()))
            }
        })

        // ---- focus totals per (owner, task), closed sessions only, split by local day
        val firstDay = input.now.atZone(input.zone).toLocalDate().minusDays(DAYS_KEPT - 1)
        val totals = LinkedHashMap<Pair<String, String?>, Pair<LongArray, MutableMap<LocalDate, Long>>>()
        for (s in input.sessions) {
            val end = s.endedAt ?: continue
            if (isHiddenProject(ownerProject(s.workStreamId))) continue
            val seconds = safeSeconds(s.startedAt, end)
            if (seconds <= 0) continue
            val bucket = totals.getOrPut(s.workStreamId to s.taskId) { LongArray(1) to HashMap() }
            bucket.first[0] += seconds
            splitByDay(s.startedAt, end, input.zone) { day, secs ->
                if (!day.isBefore(firstDay)) bucket.second.merge(day, secs, Long::plus)
            }
        }
        out.put("focusTotals", JSONArray().apply {
            totals.forEach { (key, value) ->
                val days = JSONObject()
                value.second.toSortedMap().forEach { (d, secs) -> days.put(d.toString(), secs) }
                put(JSONObject()
                    .put("workStreamId", key.first)
                    .putOpt("taskId", key.second)
                    .put("closedSeconds", value.first[0])
                    .put("days", days))
            }
        })

        // ---- Inbox: titles and types only
        out.put("inbox", JSONArray().apply {
            input.captures
                .filter { it.status == CaptureStatus.INBOX && !isHiddenProject(it.projectId) }
                .sortedByDescending { it.createdAt }
                .take(500)
                .forEach { c ->
                    put(JSONObject()
                        .put("id", c.id)
                        .put("type", c.type.name)
                        .put("title", captureTitle(c))
                        .put("createdAt", c.createdAt.toString()))
                }
        })
        return out
    }

    /** A title, or the first line of a note/prompt clipped short. Links never expose the address. */
    internal fun captureTitle(c: CaptureItem): String {
        c.title?.trim()?.takeIf { it.isNotEmpty() }?.let { return clip(it, 120) }
        if (c.type == com.virlin.app.domain.model.CaptureType.LINK) return "Link"
        val first = c.content.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        return first?.let { clip(it, 80) } ?: c.type.name.lowercase().replaceFirstChar { it.uppercase() }
    }

    internal fun clip(text: String, limit: Int): String {
        val t = text.trim()
        return if (t.length <= limit) t else t.take(limit - 1).trimEnd() + "…"
    }

    private fun safeSeconds(start: Instant, end: Instant): Long =
        Duration.between(start, end).seconds.coerceAtLeast(0L)

    /** Calls [sink] once per local calendar day the interval touches, with that day's seconds. */
    internal fun splitByDay(start: Instant, end: Instant, zone: ZoneId, sink: (LocalDate, Long) -> Unit) {
        if (!end.isAfter(start)) return
        var cursor = start
        var day = start.atZone(zone).toLocalDate()
        var guard = 0
        while (cursor.isBefore(end) && guard++ < 400) {
            val nextMidnight = day.plusDays(1).atStartOfDay(zone).toInstant()
            val pieceEnd = if (nextMidnight.isBefore(end)) nextMidnight else end
            val secs = Duration.between(cursor, pieceEnd).seconds
            if (secs > 0) sink(day, secs)
            cursor = pieceEnd
            day = day.plusDays(1)
        }
    }
}
