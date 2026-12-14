package com.virlin.app.domain

import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.TaskExecution
import com.virlin.app.domain.model.TaskStatus
import com.virlin.app.domain.model.WorkStream
import com.virlin.app.domain.model.WorkStreamState
import com.virlin.app.domain.model.executionItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Guards the O(n) rewrite — nested scans used to freeze Now after bulk JSON import. */
class ExecutionItemsScaleTest {
    @Test
    fun largeLeafImport_staysLinearAndKeepsReadyLeaves() {
        val now = Instant.parse("2026-10-05T12:00:00Z")
        val stream = WorkStream("ws", "Bulk", state = WorkStreamState.READY, createdAt = now, updatedAt = now)
        val tasks = (1..5_000).map { i ->
            Task(
                id = "t$i",
                title = "Leaf $i",
                workStreamId = "ws",
                status = TaskStatus.TODO,
                execution = TaskExecution(state = WorkStreamState.READY),
                createdAt = now,
                updatedAt = now,
            )
        }
        val started = System.nanoTime()
        val items = executionItems(listOf(stream), tasks)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(5_000, items.size)
        assertTrue("executionItems took ${elapsedMs}ms for 5k leaves", elapsedMs < 750)
    }
}
