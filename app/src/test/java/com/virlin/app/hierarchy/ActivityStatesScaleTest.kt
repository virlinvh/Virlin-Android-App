package com.virlin.app.hierarchy

import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.TaskExecution
import com.virlin.app.domain.model.TaskStatus
import com.virlin.app.domain.model.WorkStreamState
import com.virlin.app.ui.hierarchy.WorkstreamState
import com.virlin.app.ui.hierarchy.activityState
import com.virlin.app.ui.hierarchy.activityStates
import com.virlin.app.ui.hierarchy.taskScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ActivityStatesScaleTest {
    @Test
    fun batchedActivityMatchesPerRowTaskScope() {
        val now = Instant.parse("2026-10-05T12:00:00Z")
        val tasks = listOf(
            Task("p", "Parent", createdAt = now, updatedAt = now),
            Task("a", "A", parentTaskId = "p",
                execution = TaskExecution(state = WorkStreamState.FOCUS), createdAt = now, updatedAt = now),
            Task("b", "B", parentTaskId = "p",
                execution = TaskExecution(state = WorkStreamState.PROCESSING, processingStartedAt = now),
                createdAt = now, updatedAt = now),
        )
        val batched = activityStates(tasks)
        tasks.forEach { task ->
            assertEquals(activityState(taskScope(tasks, task.id)), batched[task.id])
        }
        assertEquals(WorkstreamState.MULTI_RUN, batched["p"])
    }

    @Test
    fun largeTreeStaysLinear() {
        val now = Instant.parse("2026-10-05T12:00:00Z")
        val tasks = ArrayList<Task>(5_001)
        tasks += Task("root", "Root", createdAt = now, updatedAt = now)
        for (i in 1..5_000) {
            tasks += Task(
                "t$i", "Leaf $i", parentTaskId = "root", status = TaskStatus.TODO,
                execution = TaskExecution(state = WorkStreamState.READY),
                createdAt = now, updatedAt = now,
            )
        }
        val started = System.nanoTime()
        val map = activityStates(tasks)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals(5_001, map.size)
        assertTrue("activityStates took ${ms}ms", ms < 750)
    }
}
