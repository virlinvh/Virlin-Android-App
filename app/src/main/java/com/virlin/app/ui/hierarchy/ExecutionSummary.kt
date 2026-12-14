package com.virlin.app.ui.hierarchy

import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.WorkStreamState

internal fun activityState(tasks: Collection<Task>): WorkstreamState {
    val activities = tasks.filterNot { it.status.isTerminal }.mapNotNull { it.execution }
    val running = activities.count { it.state == WorkStreamState.FOCUS || it.processingStartedAt != null }
    return when {
        running >= 2 -> WorkstreamState.MULTI_RUN
        activities.any { it.state == WorkStreamState.FOCUS } -> WorkstreamState.HUMAN_FOCUS
        activities.any { it.processingStartedAt != null } -> WorkstreamState.EXTERNAL_RUNNING
        activities.any { it.state == WorkStreamState.CHECK } -> WorkstreamState.NEEDS_ATTENTION
        activities.any { it.state == WorkStreamState.SNOOZED } -> WorkstreamState.WAITING
        activities.any { it.state == WorkStreamState.PAUSED } -> WorkstreamState.PAUSED
        activities.any { it.state == WorkStreamState.BLOCKED } -> WorkstreamState.BLOCKED
        else -> WorkstreamState.READY
    }
}

internal fun activitySummary(tasks: Collection<Task>): String? {
    val records = tasks.filterNot { it.status.isTerminal }.mapNotNull { it.execution }
    return if (records.isEmpty()) null else buildList {
        records.count { it.state == WorkStreamState.FOCUS }.takeIf { it > 0 }?.let { add("$it focusing") }
        records.count { it.processingStartedAt != null }.takeIf { it > 0 }?.let { add("$it external") }
        records.count { it.state == WorkStreamState.CHECK }.takeIf { it > 0 }?.let { add("$it need attention") }
        records.count { it.state == WorkStreamState.SNOOZED }.takeIf { it > 0 }?.let { add("$it waiting") }
        records.count { it.state == WorkStreamState.PAUSED }.takeIf { it > 0 }?.let { add("$it paused") }
    }.joinToString(" · ").takeIf { it.isNotBlank() }
}

internal fun taskScope(tasks: Collection<Task>, root: String): List<Task> {
    return listOfNotNull(tasks.firstOrNull { it.id == root }) +
        com.virlin.app.domain.model.TaskHierarchy.descendants(tasks, root)
}

/**
 * One O(n) pass: each task's activity over its subtree. Per-row [taskScope] walks were O(n²)
 * and froze project / workstream scrolling after large imports.
 */
internal fun activityStates(tasks: Collection<Task>): Map<String, WorkstreamState> {
    if (tasks.isEmpty()) return emptyMap()
    data class Acc(
        var focus: Int = 0,
        var external: Int = 0,
        var check: Int = 0,
        var snoozed: Int = 0,
        var paused: Int = 0,
        var blocked: Int = 0,
        var running: Int = 0,
    ) {
        fun addSelf(task: Task) {
            if (task.status.isTerminal) return
            val e = task.execution ?: return
            when {
                e.state == WorkStreamState.FOCUS -> { focus++; running++ }
                e.processingStartedAt != null -> { external++; running++ }
                e.state == WorkStreamState.CHECK -> check++
                e.state == WorkStreamState.SNOOZED -> snoozed++
                e.state == WorkStreamState.PAUSED -> paused++
                e.state == WorkStreamState.BLOCKED -> blocked++
            }
        }
        fun plus(other: Acc) {
            focus += other.focus; external += other.external; check += other.check
            snoozed += other.snoozed; paused += other.paused; blocked += other.blocked
            running += other.running
        }
        fun state(): WorkstreamState = when {
            running >= 2 -> WorkstreamState.MULTI_RUN
            focus > 0 -> WorkstreamState.HUMAN_FOCUS
            external > 0 -> WorkstreamState.EXTERNAL_RUNNING
            check > 0 -> WorkstreamState.NEEDS_ATTENTION
            snoozed > 0 -> WorkstreamState.WAITING
            paused > 0 -> WorkstreamState.PAUSED
            blocked > 0 -> WorkstreamState.BLOCKED
            else -> WorkstreamState.READY
        }
    }
    val byId = tasks.associateBy { it.id }
    val children = tasks.groupBy { it.parentTaskId }
    val remaining = tasks.associate { it.id to children[it.id].orEmpty().size }.toMutableMap()
    val sums = HashMap<String, Acc>(tasks.size)
    val result = HashMap<String, WorkstreamState>(tasks.size)
    val ready = ArrayDeque<Task>()
    tasks.filter { remaining[it.id] == 0 }.forEach { ready.addLast(it) }
    while (ready.isNotEmpty()) {
        val task = ready.removeFirst()
        val acc = sums.getOrPut(task.id) { Acc().also { it.addSelf(task) } }
        result[task.id] = acc.state()
        val parentId = task.parentTaskId ?: continue
        if (parentId !in byId) continue
        val parentAcc = sums.getOrPut(parentId) { Acc().also { it.addSelf(byId.getValue(parentId)) } }
        parentAcc.plus(acc)
        val left = remaining.getValue(parentId) - 1
        remaining[parentId] = left
        if (left == 0) ready.addLast(byId.getValue(parentId))
    }
    tasks.forEach { result.putIfAbsent(it.id, activityState(listOf(it))) }
    return result
}
