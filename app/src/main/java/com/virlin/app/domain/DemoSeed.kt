package com.virlin.app.domain

import androidx.room.withTransaction
import com.virlin.app.data.db.VirlinDatabase
import com.virlin.app.data.db.MetaEntity
import com.virlin.app.data.db.VirlinMappers.toEntity
import com.virlin.app.domain.model.Project
import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.WorkStream
import com.virlin.app.domain.repository.WorkStreamRepository
import com.virlin.app.mock.DomainDisplayBridge
import com.virlin.app.mock.MockData
import java.time.Instant

/**
 * Demo fixtures for DEBUG builds only. Applied once when the database is empty.
 *
 * Current fixture: **Virlin Development** (`p1`) alone — deletable like any user project.
 * Retired demo projects (Psychology, MBA, App Fix, IFET, Windows New Project, Prompt Engineering)
 * are never written on a fresh install; [pruneRetiredDemoProjects] removes them from older
 * debug databases that still carry the previous seed.
 */
object DemoSeed {
    const val MARKER_KEY = "demo_seed"
    /** One-time cleanup of retired demo projects on existing DEBUG installs. */
    const val TRIM_MARKER_KEY = "demo_fixtures_virlin_only_v1"

    /** Kept for feature work; never protected from [com.virlin.app.domain.action.VirlinActions.deleteProject]. */
    const val DEV_PROJECT_ID = "p1"
    const val DEV_PROJECT_TITLE = "Virlin Development"

    private val RETIRED_PROJECT_IDS = setOf("p2", "p3", "p4", "p5")
    private val RETIRED_PROJECT_TITLES = setOf(
        "Psychology",
        "MBA Project",
        "App Fix",
        "IFET Skills Lab",
        "Windows New Project",
        "Prompt Engineering",
    )

    class Fixture(val projects: List<Project>, val streams: List<WorkStream>, val tasks: List<Task>)

    fun build(now: Instant): Fixture {
        val streams = DomainDisplayBridge.seedFromDisplay(MockData.streams.value, now)
            .map { ws -> DemoHierarchySeed.activeTasks[ws.id]?.let { ws.copy(activeTaskId = it) } ?: ws }
            .map { ws -> if (ws.id in DemoHierarchySeed.projectless) ws.copy(projectId = null) else ws }
        val projects = MockData.projects.map { Project(id = it.id, title = it.name, createdAt = now, updatedAt = now) }
        return Fixture(projects, streams, DemoHierarchySeed.tasks(streams, now))
    }

    /** @return true if the seed was written in this call. */
    suspend fun applyIfEmpty(db: VirlinDatabase, now: Instant): Boolean {
        if (db.meta().get(MARKER_KEY) != null || db.workStreams().count() > 0) return false
        val f = build(now)
        db.withTransaction {
            f.projects.forEach { db.projects().upsert(it.toEntity()) }
            f.streams.forEach { db.workStreams().upsert(it.toEntity()) }
            f.tasks.forEach { task -> db.tasks().upsert(task.copy(execution = com.virlin.app.domain.model.TaskExecution()).toEntity()) }
            db.meta().put(MetaEntity(MARKER_KEY, now.toString()))
            db.meta().put(MetaEntity(TRIM_MARKER_KEY, now.toString()))
        }
        return true
    }

    /**
     * DEBUG installs that already ran the old multi-project seed: delete retired demo projects
     * (and only those). Leaves Virlin Development and any real user projects untouched.
     */
    suspend fun pruneRetiredDemoProjects(db: VirlinDatabase, repository: WorkStreamRepository): Int {
        if (db.meta().get(TRIM_MARKER_KEY) != null) return 0
        val victims = repository.projects.value.filter { project ->
            project.id != DEV_PROJECT_ID &&
                (project.id in RETIRED_PROJECT_IDS || project.title in RETIRED_PROJECT_TITLES)
        }
        var removed = 0
        for (project in victims) {
            runCatching {
                repository.transaction { deleteProjectTree(project.id) }
                removed++
            }
        }
        db.meta().put(MetaEntity(TRIM_MARKER_KEY, Instant.now().toString()))
        return removed
    }
}
