package com.virlin.app.domain.model

object ExecutionEligibility {
    fun isLeaf(id: String, tasks: List<Task>): Boolean {
        val task = tasks.firstOrNull { it.id == id }
        return if (task != null) tasks.none { it.parentTaskId == id }
        else tasks.none { it.workStreamId == id }
    }

    /** O(n) leaf test using precomputed parent / stream-child sets. */
    fun isLeaf(id: String, taskById: Map<String, Task>, parentIds: Set<String>, streamsWithTasks: Set<String>): Boolean =
        if (id in taskById) id !in parentIds else id !in streamsWithTasks
}
