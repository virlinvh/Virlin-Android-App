package com.virlin.app.domain

import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.TaskStatus
import com.virlin.app.domain.model.WorkStream
import java.time.Duration
import java.time.Instant

/**
 * Deterministic demo hierarchy under Virlin Development only (stream "s4" · project p1).
 * Other demo trees (Psychology, etc.) were retired so a first install stays lean.
 */
object DemoHierarchySeed {

    fun tasks(streams: List<WorkStream>, now: Instant): List<Task> {
        val out = ArrayList<Task>()
        fun t(id: String, title: String, ws: String?, project: String?, parent: String?, status: TaskStatus, order: Int, est: Long? = null) {
            out += Task(id, title, projectId = project, workStreamId = ws, parentTaskId = parent, status = status, order = order,
                estimatedEffort = est?.let(Duration::ofMinutes), createdAt = now, updatedAt = now,
                completedAt = if (status == TaskStatus.DONE) now else null)
        }
        val agent = streams.firstOrNull { it.id == "s4" }
        if (agent != null) {
            val ws = agent.id; val pr = agent.projectId
            t("t_control", "Control Mode", ws, pr, null, TaskStatus.DONE, 0)
            t("t_create", "Create Mode", ws, pr, null, TaskStatus.TODO, 1)
            t("t_task", "Task Creation", ws, pr, "t_create", TaskStatus.DONE, 0, 10)
            t("t_wsc", "WorkStream Creation", ws, pr, "t_create", TaskStatus.DONE, 1, 10)
            t("t_rem", "Reminder Creation", ws, pr, "t_create", TaskStatus.TODO, 2)
            t("t_presets", "Presets", ws, pr, "t_rem", TaskStatus.DONE, 0, 5)
            t("t_custom", "Custom Time", ws, pr, "t_rem", TaskStatus.DONE, 1, 20)
            t("t_nl", "Natural Language", ws, pr, "t_rem", TaskStatus.IN_PROGRESS, 2, 45)
            t("t_capture", "Capture Mode", ws, pr, null, TaskStatus.TODO, 2)
            t("t_prompt", "Prompt", ws, pr, "t_capture", TaskStatus.DONE, 0)
            t("t_voice", "Voice", ws, pr, "t_capture", TaskStatus.TODO, 1)
            t("t_file", "File", ws, pr, "t_capture", TaskStatus.TODO, 2)
            t("t_image", "Image", ws, pr, "t_capture", TaskStatus.TODO, 3)
            t("t_pixel", "Pixel 8 Validation", ws, pr, null, TaskStatus.TODO, 3)
            if (pr != null) {
                t("t_apk", "Send APK to tester", null, pr, null, TaskStatus.DONE, 0)
                t("t_notes", "Prepare release notes", null, pr, null, TaskStatus.TODO, 1)
            }
        }
        return out
    }

    /** No projectless demo streams — first install shows only Virlin Development. */
    val projectless = emptySet<String>()

    /** Active tasks for the remaining demo stream. */
    val activeTasks = mapOf("s4" to "t_nl")
}
