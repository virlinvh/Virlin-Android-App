package com.virlin.app.domain.model

import java.time.Instant

/** Independent activity of one exact task. Preference/inheritance is intentionally separate. */
data class TaskExecution(
    val state: WorkStreamState = WorkStreamState.READY,
    val processingStartedAt: Instant? = null,
    val externalTrackedSeconds: Long = 0,
    val externalTrackingPaused: Boolean = false,
    val checkAt: Instant? = null,
    val snoozeReason: SnoozeReason? = null,
    val blockerReason: String? = null,
    val currentCycleId: String? = null,
    val cycleCount: Int = 0,
    val actorId: String? = null,
    val tool: String? = null,
    val instruction: String? = null,
    /** Explicit Needs You position for this exact task; null means unranked. */
    val attentionRank: Int? = null,
) {
    companion object {
        fun of(stream: WorkStream) = TaskExecution(stream.state, stream.processingStartedAt,
            stream.externalTrackedSeconds, stream.externalTrackingPaused, stream.checkAt,
            stream.snoozeReason, stream.blockerReason, stream.currentCycleId, stream.cycleCount,
            stream.externalActorId, stream.tool, stream.waitingFor, stream.attentionRank)
    }
}

/** Read/action adapter only; never inserted into the workstreams table. Identity is the task id. */
fun Task.executionStream(): WorkStream {
    val activity = execution ?: TaskExecution(if (status.isTerminal) WorkStreamState.DONE else WorkStreamState.READY)
    return WorkStream(id, title, projectId = projectId, executionPreference = executionPreference,
        state = activity.state, activeTaskId = id, createdAt = createdAt, updatedAt = updatedAt,
        processingStartedAt = activity.processingStartedAt, externalTrackedSeconds = activity.externalTrackedSeconds,
        externalTrackingPaused = activity.externalTrackingPaused, checkAt = activity.checkAt,
        attentionRank = activity.attentionRank,
        snoozedUntil = activity.checkAt.takeIf { activity.state == WorkStreamState.SNOOZED },
        snoozeReason = activity.snoozeReason, blockerReason = activity.blockerReason,
        currentCycleId = activity.currentCycleId, cycleCount = activity.cycleCount,
        externalActorId = activity.actorId, tool = activity.tool, waitingFor = activity.instruction)
}

/**
 * Live queues contain exact task executions plus explicit task-less compatibility activity.
 * Indexed O(n) — nested scans were O(n²) and froze Now/Projects after large bulk imports.
 */
fun executionItems(streams: List<WorkStream>, tasks: List<Task>): List<WorkStream> {
    val parentIds = HashSet<String>(tasks.size)
    val streamsWithTasks = HashSet<String>()
    val streamsWithExecuted = HashSet<String>()
    val streamsWithActiveExecuted = HashSet<String>()
    val streamTitle = HashMap<String, String>(streams.size)
    for (stream in streams) streamTitle[stream.id] = stream.title
    for (task in tasks) {
        task.parentTaskId?.let(parentIds::add)
        val ws = task.workStreamId ?: continue
        streamsWithTasks += ws
        if (task.execution != null) {
            streamsWithExecuted += ws
            if (!task.status.isTerminal) streamsWithActiveExecuted += ws
        }
    }
    val keptStreams = streams.filter { stream ->
        val isLeaf = stream.id !in streamsWithTasks
        val noExecutedChild = stream.id !in streamsWithExecuted
        (isLeaf || noExecutedChild) &&
            (stream.state != WorkStreamState.READY || stream.id !in streamsWithActiveExecuted)
    }
    val taskItems = ArrayList<WorkStream>(tasks.size)
    for (task in tasks) {
        if (task.execution == null || task.id in parentIds) continue
        taskItems += task.executionStream().copy(
            title = task.workStreamId?.let { streamTitle[it] } ?: task.title
        )
    }
    return keptStreams + taskItems
}
