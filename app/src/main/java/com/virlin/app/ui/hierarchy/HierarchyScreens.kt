package com.virlin.app.ui.hierarchy
import com.virlin.app.domain.model.ExternalTiming
import com.virlin.app.domain.model.TaskExecution
import com.virlin.app.domain.model.TaskHierarchy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.virlin.app.domain.model.EffectiveExecutionMode
import com.virlin.app.domain.model.ExecutionModeResolver
import com.virlin.app.domain.model.ExecutionPreference
import com.virlin.app.domain.model.ExecutionTiming
import com.virlin.app.domain.model.executionStream
import com.virlin.app.domain.model.FocusInvestment
import com.virlin.app.domain.model.FocusSession
import com.virlin.app.domain.model.Task
import com.virlin.app.domain.model.WorkStream
import com.virlin.app.domain.model.WorkStreamState
import com.virlin.app.domain.progress.ProgressCalculator
import com.virlin.app.domain.progress.ProjectTaskUnits
import com.virlin.app.mock.MockData
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.virlin.app.domain.model.CaptureStatus
import com.virlin.app.domain.model.CaptureType
import com.virlin.app.domain.model.ProgressResult
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.fillMaxSize
import com.virlin.app.domain.activity.ActivityEntryKind
import com.virlin.app.domain.activity.NoteBlockShape
import com.virlin.app.domain.activity.ProjectActivityEntry
import com.virlin.app.domain.activity.NoteBlockText
import kotlinx.coroutines.launch
import com.virlin.app.domain.model.AttachmentKind
import com.virlin.app.domain.model.Project
import com.virlin.app.ui.theme.VirlinColors
import java.time.Instant

const val ProjectDetailRoute = "project_detail/{id}"
const val WorkStreamDetailRoute = "workstream_detail/{id}?path={path}"
/** Project-scoped list of the very work items the project's progress is counted from. */
const val ProjectTaskIndexRoute = "project_task_index/{id}"
const val TaskDetailRoute = "task_detail/{id}"
const val StandaloneTasksRoute = "standalone_tasks/{id}?path={path}&controls={controls}"
fun standaloneTasksAt(projectId: String, path: List<String>, controls: Boolean = false) =
    "standalone_tasks/$projectId?path=" + path.joinToString(",") + if (controls) "&controls=true" else ""
fun projectDetail(id: String) = "project_detail/$id"
fun workStreamDetail(id: String) = "workstream_detail/$id"

/**
 * Opens a WorkStream already drilled down to [path] — the ancestor task ids from the stream
 * root to the task to show, by id. Navigation never resolves a task by title or by position.
 */
fun workStreamDetailAt(id: String, path: List<String>) =
    if (path.isEmpty()) workStreamDetail(id)
    else "workstream_detail/$id?path=" + path.joinToString(",")

const val StreamProjectBadgeTag = "stream_project_badge"

/** Back to [projectId]'s overview: reuses that page if it is already behind us, else opens it. */
internal fun NavController.openProjectOverview(projectId: String) {
    val behind = runCatching { getBackStackEntry(ProjectDetailRoute) }.getOrNull()
    if (behind?.arguments?.getString("id") == projectId && popBackStack(ProjectDetailRoute, inclusive = false)) return
    navigate(projectDetail(projectId)) { launchSingleTop = true }
}

fun projectTaskIndex(id: String) = "project_task_index/$id"
fun taskDetail(id: String) = "task_detail/$id"

internal fun taskHierarchyDestination(
    taskId: String?,
    tasks: List<Task>,
    streams: List<WorkStream>
): String? {
    val task = tasks.firstOrNull { it.id == taskId } ?: return null
    val byId = tasks.associateBy { it.id }
    val reversedLineage = mutableListOf<Task>()
    var cursor: Task? = task
    val visited = mutableSetOf<String>()
    while (cursor != null && visited.add(cursor.id)) {
        reversedLineage += cursor
        cursor = cursor.parentTaskId?.let(byId::get)
    }
    val lineage = reversedLineage.asReversed()
    val workStreamId = reversedLineage.firstNotNullOfOrNull { it.workStreamId }
    val projectId = reversedLineage.firstNotNullOfOrNull { it.projectId }
        ?: workStreamId?.let { id -> streams.firstOrNull { it.id == id }?.projectId }
    return when {
        workStreamId != null -> workStreamDetailAt(workStreamId, lineage.map { it.id })
        projectId != null -> standaloneTasksAt(projectId, lineage.map { it.id })
        else -> null
    }
}

/**
 * Stable compatibility entry point for opening a task. The route name is retained so existing
 * callers, notifications and restored back stacks remain valid, but it no longer owns a second
 * task UI. WorkStream tasks open at their exact level in the green hierarchy; standalone tasks
 * open in their project's green task index.
 */
@Composable
fun TaskHierarchyRedirectScreen(
    taskId: String?,
    navController: NavController,
    vm: HierarchyViewModel = viewModel()
) {
    val snapshot by vm.snapshot.collectAsState()
    val task = snapshot.tasks.firstOrNull { it.id == taskId }
    val destination = remember(taskId, snapshot.tasks, snapshot.streams) {
        taskHierarchyDestination(taskId, snapshot.tasks, snapshot.streams)
    }
    LaunchedEffect(destination) {
        destination?.let { route ->
            navController.navigate(route) {
                popUpTo(TaskDetailRoute) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
    if (task == null) Missing("Task")
    else if (destination == null) Missing("Task location")
    else Box(Modifier.fillMaxSize().background(Color.White))
}

const val ProjectDetailTag = "project_detail"
const val ProjectDetailIconTag = "project_detail_icon"
const val WorkStreamDetailTag = "workstream_detail"
const val StartNextTag = "start_next_task"

private val Hairline = VirlinColors.TextPrimary.copy(alpha = 0.08f)

// =====================================================================================
// PROJECT DETAIL
// =====================================================================================

@Composable
fun ProjectDetailScreen(projectId: String?, navController: NavController, vm: HierarchyViewModel = viewModel(), settingsPage: Boolean = false,
    openKnowledge: Boolean = false, knowledgeScope: String? = null, pageTitle: String? = null) {
    val s by vm.snapshot.collectAsState()
    val captures by vm.captures.collectAsState()
    val project = s.projects.firstOrNull { it.id == projectId }
    if (project == null) { Missing("Project"); return }

    val streams = s.streams.filter { it.projectId == project.id }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
    val timerBusy by vm.timerControlBusy.collectAsState()
    val timerMessages by vm.timerControlMessage.collectAsState()
    val projectStreamIds = streams.map { it.id }.toSet()
    val projectTimersRunning = streams.any { !it.state.isTerminal && (it.state == WorkStreamState.FOCUS || it.processingStartedAt != null) } ||
        s.tasks.any { task -> !task.status.isTerminal &&
            (if (task.workStreamId != null) task.workStreamId in projectStreamIds else task.projectId == project.id) &&
            (task.execution?.state == WorkStreamState.FOCUS || task.execution?.processingStartedAt != null) }
    // Every task counted ONCE: a workstream's own tasks plus this project's standalone tasks.
    // Checklists and documents are not tasks and are not counted.
    val standalone = s.tasks.filter { it.projectId == project.id && it.workStreamId == null }
    val knowledge = captures.filter { it.projectId == project.id && it.status != CaptureStatus.ARCHIVED }

    var adding by remember { mutableStateOf(false) }
    var addingStream by remember { mutableStateOf(false) }
    var editingIcon by remember { mutableStateOf(false) }
    var settingsOpen by rememberSaveable(project.id) { mutableStateOf(settingsPage) }
    var confirmDelete by remember(project.id) { mutableStateOf(false) }
    var deletingBranch by remember(project.id) { mutableStateOf<DeletionTarget?>(null) }
    var deletingProject by remember(project.id) { mutableStateOf(false) }
    var deleteError by remember(project.id) { mutableStateOf<String?>(null) }
    var controlStreamId by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var taskMenu by remember { mutableStateOf<String?>(null) }
    var confirmStandaloneClose by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    if (adding || addingStream || editingIcon || settingsOpen || confirmDelete ||
        deletingBranch != null || deletingProject || controlStreamId != null ||
        taskMenu != null || confirmStandaloneClose != null) HideProjectOrb()
    val context = androidx.compose.ui.platform.LocalContext.current
    val projectTasksForProgress = remember(s.tasks, streams, project.id) {
        val streamIds = streams.map { it.id }.toHashSet()
        s.tasks.filter { task ->
            task.workStreamId in streamIds || (task.workStreamId == null && task.projectId == project.id)
        }
    }
    val sessionKey = remember(streams, projectTasksForProgress) {
        streams.map { it.id to it.updatedAt } + projectTasksForProgress.map { it.id to it.updatedAt }
    }
    var focusSessions by remember { mutableStateOf<List<FocusSession>>(emptyList()) }
    LaunchedEffect(sessionKey) { focusSessions = vm.allFocusSessions() }
    val liveInProject = remember(projectTasksForProgress, streams) {
        projectTasksForProgress.any {
            it.execution?.state == WorkStreamState.FOCUS || it.execution?.processingStartedAt != null
        } || streams.any {
            it.state == WorkStreamState.FOCUS || it.processingStartedAt != null ||
                it.state == WorkStreamState.PROCESSING || it.state == WorkStreamState.SNOOZED
        }
    }
    val timingNow = rememberTimingNow(liveInProject)

    if (editingIcon && !settingsOpen) {
        com.virlin.app.ui.components.ProjectIconEditorSheet(
            project = project,
            onSelectBuiltIn = { vm.selectBuiltInIcon(context, project.id, it) },
            onCustomImported = { vm.setCustomIcon(project.id, it) },
            onRemoveCustom = { vm.removeCustomIcon(context, project.id) },
            onUseAuto = { vm.useAutoIcon(context, project.id) },
            onDismiss = { editingIcon = false }
        )
    }

    val progressByTask = remember(projectTasksForProgress) { ProgressCalculator.forTasks(projectTasksForProgress) }
    val tasksByStream = remember(projectTasksForProgress) { projectTasksForProgress.groupBy { it.workStreamId } }
    val childCounts = remember(projectTasksForProgress) {
        projectTasksForProgress.groupingBy { it.parentTaskId }.eachCount()
    }
    val activityByTask = remember(projectTasksForProgress) { activityStates(projectTasksForProgress) }

    // Structural project chrome — no 1 Hz dependency so overview scroll stays smooth.
    val structuralUi = remember(
        project, streams, projectTasksForProgress, s.projects, knowledge,
        progressByTask, tasksByStream, childCounts, activityByTask
    ) {
        val byId = projectTasksForProgress.associateBy { it.id }
        ProjectPageUi(
            id = project.id,
            title = project.title,
            description = project.description.orEmpty(),
            timersRunning = false,
            timerControlBusy = false,
            timerControlMessage = null,
            searchItems = ProjectSearch.index(project.id, streams, projectTasksForProgress),
            searchTasks = standaloneRows(project, projectTasksForProgress, emptyList(), java.time.Instant.EPOCH) +
                streams.flatMap { stream ->
                val mine = tasksByStream[stream.id].orEmpty()
                mine.map { task ->
                    val children = childCounts[task.id] ?: 0
                    StreamTaskUi(task.id, task.parentTaskId, task.title, task.order,
                        completed = task.status.isCompleted, terminal = task.status.isTerminal,
                        isCurrent = stream.activeTaskId == task.id,
                        execution = task.executionPreference.asStreamMode(),
                        effectiveExecution = ExecutionModeResolver.resolveTask(task, byId, stream, project.defaultExecutionMode).asStreamMode(),
                        inheritedFrom = executionSource(task, byId, stream, project),
                        childCount = children,
                        progressPercent = if (children > 0) (progressByTask[task.id] as? ProgressResult.Structured)?.let { percentOf(it) } else null,
                        activityState = activityByTask[task.id] ?: WorkstreamState.READY)
                }
            },
            icon = { com.virlin.app.ui.components.ProjectIcon(project = project, size = 44.dp, decorative = true) },
            onEditIcon = { editingIcon = true },
            workstreams = streams.map { ws ->
                val mine = tasksByStream[ws.id].orEmpty()
                val progress = ProgressCalculator.ofWorkStream(mine, ws.id)
                val structured = progress as? ProgressResult.Structured
                WorkstreamUi(
                    id = ws.id,
                    title = ws.title,
                    completedTasks = structured?.completedLeaves ?: 0,
                    totalTasks = structured?.totalLeaves ?: 0,
                    kind = if (ExecutionModeResolver.resolveWorkStream(ws, s.projects) == EffectiveExecutionMode.EXTERNAL)
                        WorkstreamKind.ASSISTANT else WorkstreamKind.GENERAL,
                    state = activityState(mine).takeIf { it != WorkstreamState.READY } ?: when (ws.state) {
                        WorkStreamState.FOCUS -> WorkstreamState.HUMAN_FOCUS
                        WorkStreamState.PROCESSING -> WorkstreamState.EXTERNAL_RUNNING
                        WorkStreamState.CHECK -> WorkstreamState.NEEDS_ATTENTION
                        WorkStreamState.READY -> WorkstreamState.READY
                        WorkStreamState.SNOOZED -> WorkstreamState.WAITING
                        WorkStreamState.BLOCKED -> WorkstreamState.BLOCKED
                        WorkStreamState.PAUSED -> WorkstreamState.PAUSED
                        WorkStreamState.DONE -> WorkstreamState.COMPLETE
                    },
                    stateLabel = activitySummary(mine).orEmpty(),
                    activeRunCount = mine.count { !it.status.isTerminal &&
                        (it.execution?.state == WorkStreamState.FOCUS || it.execution?.processingStartedAt != null) },
                    humanRunCount = mine.count { !it.status.isTerminal && it.execution?.state == WorkStreamState.FOCUS },
                    externalRunCount = mine.count { !it.status.isTerminal && it.execution?.processingStartedAt != null },
                    unstructured = structured == null
                )
            },
            standaloneTasks = standaloneRows(project, projectTasksForProgress, emptyList(), java.time.Instant.EPOCH)
                .filter { it.parentId == null && (!it.terminal || it.completed) }.sortedWith(compareBy({ it.order }, { it.id }))
                .map { row ->
                    val progress = progressByTask[row.id] as? ProgressResult.Structured
                    ProjectTaskUi(row.id, row.title, row.completed, row,
                        leafCount = progress?.total?.toInt() ?: 1,
                        completedLeafCount = progress?.completed?.toInt() ?: if (row.completed) 1 else 0)
                },
            documents = knowledge.map { capture ->
                ProjectDocumentUi(
                    id = capture.id,
                    title = capture.title?.takeIf { it.isNotBlank() } ?: capture.content.lineSequence().first().take(80),
                    subtitle = capture.type.name.lowercase().replaceFirstChar { it.uppercase() }
                )
            },
            executionDefaultLabel = if (project.defaultExecutionMode == EffectiveExecutionMode.EXTERNAL) "External" else "Human",
            externalSeconds = 0L,
            focusSeconds = 0L
        )
    }
    val ui = remember(
        structuralUi, focusSessions, timingNow, projectTimersRunning, timerBusy, timerMessages,
        streams, projectTasksForProgress, tasksByStream, liveInProject
    ) {
        if (!liveInProject) structuralUi.copy(
            timersRunning = projectTimersRunning,
            timerControlBusy = project.id in timerBusy,
            timerControlMessage = timerMessages[project.id],
        ) else {
            val streamsById = streams.associateBy { it.id }
            val workstreams = structuralUi.workstreams.map { row ->
                val domain = streamsById[row.id] ?: return@map row
                val mine = tasksByStream[row.id].orEmpty()
                val timing = ExecutionTiming.workStream(domain, projectTasksForProgress, focusSessions, timingNow)
                row.copy(
                    stateLabel = listOfNotNull(
                        activitySummary(mine) ?: timing.summary,
                        ExternalTiming.workStream(domain, projectTasksForProgress, timingNow).takeIf { it > 0 }
                            ?.let { "${ExecutionTiming.formatClock(it)} external" }
                    ).joinToString(" · ")
                )
            }
            structuralUi.copy(
                timersRunning = projectTimersRunning,
                timerControlBusy = project.id in timerBusy,
                timerControlMessage = timerMessages[project.id],
                workstreams = workstreams,
                externalSeconds = ExternalTiming.project(project.id, streams, projectTasksForProgress, timingNow),
                focusSeconds = ExecutionTiming.projectFocusSeconds(project.id, streams, focusSessions, timingNow)
            )
        }
    }

    val reorderScope = rememberCoroutineScope()
    val actions = ProjectPageActions(
        onBack = { navController.popBackStack() },
        // No project-scoped search exists yet; this opens the existing Streams search.
        onSearch = { navController.navigate(com.virlin.app.ui.navigation.RootDestination.STREAMS.route) },
        onToggleTimers = { vm.toggleProjectTimers(project.id) },
        onProgress = { navController.navigate(projectTaskIndex(project.id)) },
        onOpenWorkstream = { navController.navigate(workStreamDetail(it)) },
        onAddWorkstream = { addingStream = true },
        onOpenMap = { navController.navigate(com.virlin.app.ui.map.projectMap(project.id)) },
        onOpenTask = { navController.navigate(taskDetail(it)) },
        onToggleTask = { id ->
            if (TaskHierarchy.descendants(s.tasks, id).any { !it.status.isTerminal }) {
                confirmStandaloneClose = id to true
            } else vm.completeTask(id)
        },
        onTaskMenu = { navController.navigate(standaloneTasksAt(project.id,
            TaskHierarchy.ancestry(s.tasks, it).orEmpty().reversed().map { task -> task.id }, controls = true)) },
        onAddTask = { adding = true },
        onOpenDocument = { id ->
            knowledge.firstOrNull { it.id == id }?.let { capture ->
                navController.navigate(
                    when (capture.type) {
                        CaptureType.PROMPT -> "prompt_editor/$id"
                        CaptureType.LINK -> "link_editor/$id"
                        CaptureType.FILE -> "file_viewer/$id"
                        CaptureType.VOICE -> "voice_editor/$id"
                        else -> com.virlin.app.ui.notes.captureNotesRoute(id)
                    }
                )
            }
        },
        onAddDocument = {
            navController.navigate(com.virlin.app.ui.notes.notesForProject(project.id, "${project.title} Notes"))
        },
        onProjectSettings = { navController.navigate("project_settings/${android.net.Uri.encode(project.id)}") },
        onEditProject = { editingIcon = true },
        onManageWorkstreams = { addingStream = true },
        onWorkstreamControls = { vm.workstreamIntents.clearFeedback(); controlStreamId = it },
        onReorderWorkstream = { source, before -> reorderScope.launch {
            val api = com.virlin.app.domain.VirlinGraph.actions
            val result = api.placeBranch(project.id, com.virlin.app.domain.structure.Placement(
                source, project.id, before, expectedRevision = api.hierarchyRevision(project.id)))
            if (result !is com.virlin.app.domain.action.ActionResult.Success) android.widget.Toast.makeText(context,
                "Could not reorder workstreams. Please try again.", android.widget.Toast.LENGTH_SHORT).show()
        } }
    )

    // Only THIS project's tasks: a list built from every task in the app would show, and offer
    // to re-file, another project's work.
    val projectTasks = remember(s.tasks, streams, project.id) {
        s.tasks.filter { task ->
            (task.workStreamId?.let { id -> streams.any { it.id == id } }
                    ?: (task.projectId == project.id))
        }
    }
    Box(Modifier.fillMaxSize()) {
    if (!settingsOpen) ProjectExperienceHost(project.id, streams, projectTasks, ui, actions, vm, navController,
        controlsOpen = controlStreamId != null, openKnowledge = openKnowledge,
        knowledgeScope = knowledgeScope, pageTitle = pageTitle)
    if (adding) {
        val palette = rememberProjectPalette(project.id)
        CompositionLocalProvider(LocalProjectPalette provides palette) {
            AddTaskSheet(project.title, StreamExecutionMode.INHERIT,
                standaloneRows(project, s.tasks, focusSessions, timingNow).filter { it.parentId == null },
                onDismiss = { adding = false }, heading = "Add task",
                bulkDestination = com.virlin.app.domain.action.CreateTask("", projectId = project.id), bulkProjectId = project.id,
                onSave = { title, afterId, execution ->
                    vm.addProjectTask(project.id, null, title, afterId, execution.asPreference()); adding = false
                })
        }
    }
    }
    val controlChooser by vm.workstreamIntents.chooser.collectAsState()
    val controlFeedback by vm.workstreamIntents.feedback.collectAsState()
    val projectSwitch by vm.pendingSwitch.collectAsState()
    controlStreamId?.let { id ->
        val current = streams.firstOrNull { it.id == id }
        if (current != null) {
            WorkstreamControlsDialog(current, project.defaultExecutionMode,
                ui.workstreams.first { it.id == id }.stateLabel,
                executionAllowed = com.virlin.app.domain.model.ExecutionEligibility.isLeaf(id, s.tasks),
                onDismiss = { controlStreamId = null; vm.workstreamIntents.dismissChooser(); vm.cancelSwitch(); vm.workstreamIntents.clearFeedback() },
                onMode = { mode -> vm.setWorkStreamExecutionPreference(id, mode) },
                onFocus = { vm.focusWorkItem(id) },
                currentExecution = ExecutionModeResolver.resolveCurrent(current, s.projects, s.tasks),
                pendingSwitch = projectSwitch,
                onConfirmSwitch = vm::confirmSwitch,
                onCancelSwitch = vm::cancelSwitch,
                intents = vm.workstreamIntents, onRename = { vm.renameWorkstream(id, it) },
                onDelete = { controlStreamId = null; deletingBranch = DeletionTarget(id, current.title, "workstream") },
                aggregateState = activityState(s.tasks.filter { it.workStreamId == id }),
                childActivities = s.tasks.filter { it.workStreamId == id && it.execution != null && !it.status.isTerminal && com.virlin.app.domain.model.ExecutionEligibility.isLeaf(it.id, s.tasks) }
                    .map { it.id to "${it.title} · ${it.execution!!.state.name.lowercase()}" },
                onOpenActivity = { task -> controlStreamId = null; navController.navigate(workStreamDetailAt(id,
                    com.virlin.app.domain.model.TaskHierarchy.ancestry(s.tasks, task).orEmpty().reversed().map { it.id })) })
        }
    }

    if (addingStream) BulkCreationDialog("New workstream in ${project.title}", "Workstream name", project.id, onDismiss = { addingStream = false }, onSingle = { vm.addWorkStream(project.id, it) })
    taskMenu?.let { id ->
        val task = standalone.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { taskMenu = null },
            title = { Text(task?.title ?: "Task") },
            text = { Column {
                Text("Open it, cancel it, or permanently delete it. Completion is the round control on the row.")
                if (task != null) TextButton(onClick = { taskMenu = null; deletingBranch = DeletionTarget(id, task.title, "task") }) { Text("Delete task", color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
            } },
            confirmButton = {
                TextButton(onClick = { taskMenu = null; navController.navigate(taskDetail(id)) }) { Text("OPEN") }
            },
            dismissButton = {
                TextButton(onClick = {
                    taskMenu = null
                    if (TaskHierarchy.descendants(s.tasks, id).any { !it.status.isTerminal }) {
                        confirmStandaloneClose = id to false
                    } else vm.cancelTask(id)
                }) { Text("CANCEL TASK") }
            }
        )
    }
    confirmStandaloneClose?.let { (id, complete) ->
        val count = TaskHierarchy.descendants(s.tasks, id).count { !it.status.isTerminal }
        AlertDialog(
            onDismissRequest = { confirmStandaloneClose = null },
            title = { Text(if (complete) "Complete this task?" else "Cancel this task?") },
            text = { Text("This also closes $count remaining descendants and stops their timers. Recorded time is preserved. Other tasks stay unchanged.") },
            confirmButton = { TextButton(onClick = {
                confirmStandaloneClose = null
                if (complete) vm.completeTask(id) else vm.cancelTask(id)
            }) { Text(if (complete) "COMPLETE" else "CANCEL TASK") } },
            dismissButton = { TextButton(onClick = { confirmStandaloneClose = null }) { Text("KEEP TASK") } }
        )
    }
    if (settingsOpen) {
        val settingsTasks = s.tasks.filter { task ->
            task.projectId == project.id || task.workStreamId?.let { id -> streams.any { it.id == id } } == true
        }
        ProjectSettingsDialog(
            project = project,
            projectTasks = settingsTasks,
            onDismiss = { if (settingsPage) navController.popBackStack() else settingsOpen = false },
            onRename = { vm.renameProject(project.id, it) },
            onEditIcon = { editingIcon = true },
            onExecutionDefault = { vm.setProjectExecutionDefault(project.id, it) },
            onRestoreTask = vm::restoreTask,
            onCompleteProject = { settingsOpen = false; vm.completeProject(project.id); navController.popBackStack() },
            onDeleteProject = { settingsOpen = false; confirmDelete = true; deleteError = null },
            iconEditor = { close ->
                ProjectIconSettingsEditor(project,
                    onSelectBuiltIn = { vm.selectBuiltInIcon(context, project.id, it) },
                    onCustomImported = { vm.setCustomIcon(project.id, it) },
                    onUseAuto = { vm.useAutoIcon(context, project.id) },
                    onClose = close)
            },
        )
    }
    deletingBranch?.let { target -> HierarchyDeletionHost(target, { deletingBranch = null }, { deletingBranch = null }) }
    if (confirmDelete) {
        DeleteProjectDialog(project, deletingProject, deleteError,
            onDismiss = { if (!deletingProject) confirmDelete = false }, onDelete = {
                deletingProject = true
                com.virlin.app.domain.VirlinGraph.deleteProject(project.id) { result ->
                    deletingProject = false
                    if (result is com.virlin.app.domain.action.ActionResult.Success) {
                        confirmDelete = false
                        navController.navigate("streams") { popUpTo("streams") { inclusive = true }; launchSingleTop = true }
                    } else if (com.virlin.app.domain.VirlinGraph.repository.projects.value.none { it.id == project.id }) {
                        android.widget.Toast.makeText(context, "Project removed. Remaining cleanup is queued for retry.", android.widget.Toast.LENGTH_LONG).show()
                        navController.navigate("streams") { popUpTo("streams") { inclusive = true }; launchSingleTop = true }
                    } else deleteError = (result as? com.virlin.app.domain.action.ActionResult.Failure)?.cause?.message ?: "Deletion failed. Nothing was deleted."
                }
            })
    }
}

@Composable
private fun StreamSummaryRow(sum: HierarchyViewModel.StreamSummary, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .background(Color.White, RoundedCornerShape(14.dp)).border(1.dp, Hairline, RoundedCornerShape(14.dp))
            .testTag("stream_row_${sum.stream.id}")
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "${sum.stream.title}, ${sum.progress.text}" }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sum.stream.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = VirlinColors.TextPrimary, modifier = Modifier.weight(1f))
            Text(sum.progress.text, fontSize = 13.sp, fontWeight = FontWeight.Black,
                color = if (sum.progress.fraction == null) VirlinColors.TextTertiary else VirlinColors.TextPrimary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sum.stream.state.label(), fontSize = 11.sp, color = VirlinColors.TextTertiary)
            sum.currentTask?.let { Text("   ●  ${it.title}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = VirlinColors.TextSecondary) }
        }
    }
}

// =====================================================================================
// WORKSTREAM DETAIL — the core Pass 2 screen
// =====================================================================================

@Composable
fun WorkStreamDetailScreen(
    streamId: String?,
    navController: NavController,
    initialPath: List<String> = emptyList(),
    vm: HierarchyViewModel = viewModel(),
    standaloneProjectId: String? = null,
    openTaskControls: Boolean = false,
) {
    val s by vm.snapshot.collectAsState()
    val standaloneProject = s.projects.firstOrNull { it.id == standaloneProjectId }
    val stream = if (standaloneProject != null) standaloneDisplayContext(standaloneProject)
        else s.streams.firstOrNull { it.id == streamId }
    if (stream == null) { Missing("WorkStream"); return }
    val project = stream.projectId?.let { id -> s.projects.firstOrNull { it.id == id } }
    val standalone = standaloneProject != null
    val scopedTasks = s.tasks.filter { if (standalone) it.projectId == project?.id && it.workStreamId == null else it.workStreamId == stream.id }
    val message by vm.knowledgeMessage.collectAsState()
    val pendingSwitch by vm.pendingSwitch.collectAsState()
    var delegatingTaskId by rememberSaveable(stream.id) { mutableStateOf<String?>(null) }
    var controlsTaskId by rememberSaveable(stream.id) { mutableStateOf(if (openTaskControls) initialPath.lastOrNull() else null) }
    var streamControlsOpen by rememberSaveable(stream.id) { mutableStateOf(false) }
    var deletingBranch by remember(stream.id) { mutableStateOf<DeletionTarget?>(null) }
    if (controlsTaskId != null || streamControlsOpen || deletingBranch != null || delegatingTaskId != null) HideProjectOrb()
    val mine = scopedTasks
    val sessionKey = remember(mine, stream.id, stream.updatedAt) {
        listOf(stream.id to stream.updatedAt) + mine.map { it.id to it.updatedAt }
    }
    var focusSessions by remember { mutableStateOf<List<FocusSession>>(emptyList()) }
    LaunchedEffect(sessionKey) { focusSessions = vm.allFocusSessions() }
    val liveHere = remember(mine, stream) {
        mine.any { it.execution?.state == WorkStreamState.FOCUS || it.execution?.processingStartedAt != null } ||
            stream.state == WorkStreamState.FOCUS || stream.processingStartedAt != null ||
            stream.state == WorkStreamState.PROCESSING || stream.state == WorkStreamState.SNOOZED
    }
    val timingNow = rememberTimingNow(liveHere)
    LaunchedEffect(message) {
        if (message != null) { kotlinx.coroutines.delay(3_500); vm.clearKnowledgeMessage() }
    }

    val tasksById = remember(mine) { mine.associateBy { it.id } }
    val projectDefault = ExecutionModeResolver.projectDefault(project)
    val progressByTask = remember(mine) {
        ProgressCalculator.forTasks(if (standalone) mine.map { it.copy(workStreamId = stream.id) } else mine)
    }
    val childCounts = remember(mine) { mine.groupingBy { it.parentTaskId }.eachCount() }
    val activityByTask = remember(mine) { activityStates(mine) }
    val structuralTasks = remember(mine, stream, project, projectDefault, progressByTask, childCounts, activityByTask, tasksById, standaloneProject) {
        if (standaloneProject != null) standaloneRows(standaloneProject, mine, emptyList(), java.time.Instant.EPOCH)
        else mine.map { task ->
            val children = childCounts[task.id] ?: 0
            StreamTaskUi(
                id = task.id,
                parentId = task.parentTaskId,
                title = task.title,
                order = task.order,
                completed = task.status.isCompleted,
                terminal = task.status.isTerminal,
                isCurrent = stream.activeTaskId == task.id,
                execution = task.executionPreference.asStreamMode(),
                effectiveExecution = ExecutionModeResolver
                    .resolveTask(task, tasksById, stream, projectDefault).asStreamMode(),
                inheritedFrom = executionSource(task, tasksById, stream, project),
                childCount = children,
                progressPercent = if (children == 0) null
                else (progressByTask[task.id] as? ProgressResult.Structured)?.let { percentOf(it) },
                activityState = activityByTask[task.id] ?: WorkstreamState.READY
            )
        }
    }
    val streamPercent = remember(progressByTask, mine, stream.id, standalone) {
        (ProgressCalculator.ofWorkStream(
            if (standalone) mine.map { it.copy(workStreamId = stream.id) } else mine, stream.id
        ) as? ProgressResult.Structured)?.let { percentOf(it) }
    }
    val ui = remember(structuralTasks, stream, project, focusSessions, timingNow, streamPercent, projectDefault, standalone, liveHere, mine) {
        val timing = if (standaloneProject != null) standaloneTiming(standaloneProject, mine, focusSessions, timingNow)
            else ExecutionTiming.workStream(stream, mine, focusSessions, timingNow)
        val externalTotals = if (liveHere) ExternalTiming.inclusive(mine, timingNow) else emptyMap()
        val streamExternal = if (!liveHere) null
        else if (standalone) mine.sumOf { ExternalTiming.seconds(it.execution, timingNow) }
            .takeIf { it > 0 || mine.any { ExternalTiming.hasTime(it.execution) } }
        else ExternalTiming.workStream(stream, mine, timingNow)
            .takeIf { it > 0 || ExternalTiming.hasTime(TaskExecution.of(stream)) || mine.any { ExternalTiming.hasTime(it.execution) } }
        StreamTasksUi(
            projectId = stream.projectId,
            streamId = stream.id,
            streamName = stream.title,
            elapsedSeconds = timing.totalFocusSeconds,
            sectionFocusSeconds = timing.inclusiveTaskFocusSeconds,
            externalSeconds = streamExternal,
            sectionExternalSeconds = externalTotals.filter { (id, seconds) -> seconds > 0 || ExternalTiming.hasTime(tasksById[id]?.execution) },
            externalTaskId = stream.activeTaskId,
            projectName = project?.title ?: "No project",
            streamPercent = streamPercent,
            streamExecution = stream.executionPreference.asStreamMode(),
            streamEffectiveExecution =
                ExecutionModeResolver.resolveWorkStream(stream, projectDefault).asStreamMode(),
            currentTaskId = stream.activeTaskId,
            visualState = when (stream.state) {
                WorkStreamState.FOCUS -> WorkstreamState.HUMAN_FOCUS
                WorkStreamState.PROCESSING -> WorkstreamState.EXTERNAL_RUNNING
                WorkStreamState.CHECK -> WorkstreamState.NEEDS_ATTENTION
                WorkStreamState.READY -> WorkstreamState.READY
                WorkStreamState.SNOOZED -> WorkstreamState.WAITING
                WorkStreamState.BLOCKED -> WorkstreamState.BLOCKED
                WorkStreamState.PAUSED -> WorkstreamState.PAUSED
                WorkStreamState.DONE -> WorkstreamState.COMPLETE
            },
            tasks = structuralTasks.map { row ->
                row.copy(
                    focusedLabel = timing.inclusiveTaskFocusSeconds[row.id]
                        ?.takeIf { it > 0L }?.let(FocusInvestment::formatCompact),
                    externalLabel = externalTotals[row.id]?.takeIf { it > 0 || ExternalTiming.hasTime(tasksById[row.id]?.execution) }
                        ?.let(ExecutionTiming::formatClock),
                )
            },
            stateSummary = timing.summary,
            standalone = standalone,
            totalFocusedLabel = timing.totalFocusSeconds.takeIf { it > 0L }
                ?.let(FocusInvestment::formatCompact)
        )
    }
    Column(Modifier.fillMaxSize().testTag(WorkStreamDetailTag)) {
        message?.let { text ->
            Box(Modifier.fillMaxWidth().background(VirlinColors.Background)) {
                Text(text, Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    fontSize = 13.sp, color = VirlinColors.TextSecondary)
            }
        }
        val owningProject = standaloneProject ?: project
        VirlinStreamTasks(
            ui = ui,
            initialPath = initialPath,
            modifier = Modifier.weight(1f),
            projectBadge = owningProject?.let { p -> {
                Box(Modifier.size(48.dp).clip(CircleShape)
                    .clickable(onClickLabel = "Open project overview") { navController.openProjectOverview(p.id) }
                    .semantics(mergeDescendants = true) { contentDescription = "${p.title} project overview" }
                    .testTag(StreamProjectBadgeTag), contentAlignment = Alignment.Center) {
                    com.virlin.app.ui.components.ProjectIcon(p, size = 32.dp, decorative = true)
                }
            } },
            actions = object : StreamTaskActions {
                override fun back() { navController.popBackStack() }
                override fun add(parentId: String?, title: String, afterId: String?, execution: StreamExecutionMode) {
                    if (standaloneProject != null) vm.addProjectTask(standaloneProject.id, parentId, title, afterId, execution.asPreference())
                    else vm.addStreamTask(stream.id, parentId, title, afterId, execution.asPreference())
                }
                override fun addWithResult(parentId: String?, title: String, afterId: String?, execution: StreamExecutionMode, onResult: (String?) -> Unit) {
                    if (standaloneProject != null) vm.addProjectTask(standaloneProject.id, parentId, title, afterId, execution.asPreference(), onResult)
                    else vm.addStreamTask(stream.id, parentId, title, afterId, execution.asPreference(), onResult)
                }
                override fun rename(taskId: String, title: String) = vm.renameTask(taskId, title)
                override fun toggleComplete(taskId: String) {
                    if (com.virlin.app.domain.model.TaskHierarchy.descendants(s.tasks, taskId).any { !it.status.isTerminal }) controlsTaskId = taskId
                    else vm.completeTask(taskId)
                }
                override fun setCurrent(taskId: String) { if (!standalone) vm.setActiveTask(stream.id, taskId) else controlsTaskId = taskId }
                override fun setExecution(taskId: String, mode: StreamExecutionMode) {
                    if (mode == StreamExecutionMode.INHERIT) vm.resetTaskExecutionPreference(taskId)
                    else vm.setTaskExecutionPreference(taskId, mode.asPreference())
                }
                override fun setStreamExecution(mode: StreamExecutionMode) {
                    if (standaloneProject != null) {
                        if (mode != StreamExecutionMode.INHERIT) vm.setProjectExecutionDefault(standaloneProject.id,
                            if (mode == StreamExecutionMode.EXTERNAL) EffectiveExecutionMode.EXTERNAL else EffectiveExecutionMode.HUMAN)
                        return
                    }
                    if (mode == StreamExecutionMode.INHERIT) vm.resetWorkStreamExecutionPreference(stream.id)
                    else vm.setWorkStreamExecutionPreference(stream.id, mode.asPreference())
                }
                override fun move(taskIds: List<String>, destinationParentId: String?, afterId: String?) {
                    if (standaloneProject != null) vm.moveStandaloneTasks(standaloneProject.id, taskIds, destinationParentId, afterId)
                    else vm.moveTasks(taskIds, destinationParentId, afterId, stream.id)
                }
                override fun duplicate(taskId: String) = vm.duplicateTask(taskId)
                override fun delete(taskIds: List<String>) = taskIds.forEach { vm.cancelTask(it) }
                override fun focus(taskId: String) { vm.focusWorkItem(taskId) }
                override fun workControls(taskId: String) { vm.workstreamIntents.clearFeedback(); controlsTaskId = taskId }
                override fun streamWorkControls() { if (standalone) navController.popBackStack() else { vm.workstreamIntents.clearFeedback(); streamControlsOpen = true } }
                override fun delegate(taskId: String) { if (!standalone) delegatingTaskId = taskId else controlsTaskId = taskId }
                override fun openStreamWorkItem(streamId: String) { navController.popBackStack() }
            }
        )
    }
    if (streamControlsOpen && !standalone) {
        WorkstreamControlsDialog(stream, projectDefault ?: EffectiveExecutionMode.HUMAN, activitySummary(s.tasks.filter { it.workStreamId == stream.id }) ?: ui.stateSummary,
            executionAllowed = com.virlin.app.domain.model.ExecutionEligibility.isLeaf(stream.id, s.tasks),
            onDismiss = { streamControlsOpen = false; vm.workstreamIntents.dismissChooser(); vm.cancelSwitch() },
            onMode = { vm.setWorkStreamExecutionPreference(stream.id, it) },
            onFocus = { vm.focusWorkItem(stream.id) },
            currentExecution = ExecutionModeResolver.resolveCurrent(stream, s.projects, s.tasks),
            pendingSwitch = pendingSwitch, onConfirmSwitch = vm::confirmSwitch, onCancelSwitch = vm::cancelSwitch,
            intents = vm.workstreamIntents, onRename = { vm.renameWorkstream(stream.id, it) },
            onDelete = { streamControlsOpen = false; deletingBranch = DeletionTarget(stream.id, stream.title, "workstream") },
            aggregateState = activityState(s.tasks.filter { it.workStreamId == stream.id }),
            childActivities = s.tasks.filter { it.workStreamId == stream.id && it.execution != null && !it.status.isTerminal && com.virlin.app.domain.model.ExecutionEligibility.isLeaf(it.id, s.tasks) }
                .map { it.id to "${it.title} · ${it.execution!!.state.name.lowercase()}" },
            onOpenActivity = { streamControlsOpen = false; controlsTaskId = it })
    }
    controlsTaskId?.let { id ->
        val task = s.tasks.firstOrNull { it.id == id }
        if (task != null) {
            val active = task.execution != null
            val preview = task.executionStream()
            val ancestry = com.virlin.app.domain.model.TaskHierarchy.ancestry(s.tasks, id).orEmpty().reversed().map { it.title }
            WorkstreamControlsDialog(preview, projectDefault ?: EffectiveExecutionMode.HUMAN,
                listOfNotNull(project?.title, stream.title.takeUnless { standalone }).plus(ancestry).joinToString(" › ") +
                    if (active) "\n${ExecutionTiming.workStream(preview, s.tasks, focusSessions.filter { it.taskId == id }.map { it.copy(workStreamId = id) }, timingNow).summary}" else "\nReady",
                executionAllowed = com.virlin.app.domain.model.ExecutionEligibility.isLeaf(id, s.tasks),
                onDismiss = { controlsTaskId = null; vm.workstreamIntents.dismissChooser(); vm.cancelSwitch() },
                onMode = { vm.setTaskExecutionPreference(id, it) }, onFocus = { vm.focusWorkItem(id) },
                currentExecution = ExecutionModeResolver.resolveTask(task, tasksById, stream.takeUnless { standalone }, projectDefault),
                pendingSwitch = pendingSwitch, onConfirmSwitch = vm::confirmSwitch, onCancelSwitch = vm::cancelSwitch,
                intents = vm.workstreamIntents, taskId = id, allowSharedActivityActions = active,
                onCompleteTask = { vm.completeTask(id) },
                descendantCount = com.virlin.app.domain.model.TaskHierarchy.descendants(s.tasks, id).count { !it.status.isTerminal },
                externalStartConflict = null,
                onOpenConflictingWork = { vm.workstreamIntents.clearFeedback(); vm.workstreamIntents.dismissChooser(); controlsTaskId = stream.activeTaskId },
                onRename = { vm.renameTask(id, it) },
                onAddSubtask = {
                    if (standaloneProject != null) vm.addProjectTask(standaloneProject.id, id, it,
                        scopedTasks.filter { child -> child.parentTaskId == id }.maxByOrNull { child -> child.order }?.id, ExecutionPreference.INHERIT)
                    else vm.addStreamTask(stream.id, id, it, null, ExecutionPreference.INHERIT)
                },
                onDuplicate = { vm.duplicateTask(id) }, onCancelTask = { vm.cancelTask(id) },
                onDelete = { controlsTaskId = null; deletingBranch = DeletionTarget(id, task.title, "task") },
                aggregateState = activityState(taskScope(scopedTasks, id)),
                responsibilitySource = executionSource(task, tasksById, stream, project),
                childActivities = taskScope(scopedTasks, id).filter {
                    it.id != id && it.execution != null && !it.status.isTerminal && com.virlin.app.domain.model.ExecutionEligibility.isLeaf(it.id, s.tasks)
                }.map { it.id to "${it.title} · ${it.execution!!.state.name.lowercase()}" },
                onOpenActivity = { controlsTaskId = it },
                moveDestinations = listOf(null to if (standalone) "Project root" else "Stream root") + scopedTasks.filter { candidate ->
                    !candidate.status.isTerminal &&
                        com.virlin.app.domain.model.TaskHierarchy.ancestry(s.tasks, candidate.id).orEmpty().none { it.id == id }
                }.map { it.id to it.title },
                onMove = {
                    if (standaloneProject != null) vm.moveStandaloneTasks(standaloneProject.id, listOf(id), it, null)
                    else vm.moveTasks(listOf(id), it, null, stream.id)
                })
        }
    }
    deletingBranch?.let { target ->
        HierarchyDeletionHost(target, { deletingBranch = null }, {
            deletingBranch = null
            if (target.kind == "workstream") {
                if (!navController.popBackStack()) navController.navigate(project?.id?.let { projectDetail(it) } ?: "streams") { launchSingleTop = true }
            }
        })
    }
    pendingSwitch?.takeIf { controlsTaskId == null && !streamControlsOpen }?.let { pending ->
        SwitchFocusDialog(
            currentTitle = pending.currentTitle,
            nextTitle = pending.nextTitle,
            onCancel = vm::cancelSwitch,
            onConfirm = vm::confirmSwitch
        )
    }
    delegatingTaskId?.let { taskId ->
        val task = s.tasks.firstOrNull { it.id == taskId }
        if (task == null || task.status.isTerminal) {
            LaunchedEffect(taskId) { delegatingTaskId = null }
        } else {
            DelegateDialog(task.title, onDismiss = { delegatingTaskId = null }) { actor, instruction, minutes, stages ->
                vm.delegate(stream.id, task.id, actor, instruction, minutes, stages)
                delegatingTaskId = null
            }
        }
    }
}

private fun percentOf(p: ProgressResult.Structured): Int =
    if (p.total == 0L) 0 else Math.round((p.completed * 100f) / p.total)

/** The app's preference vocabulary, in the screen's terms. */
private fun ExecutionPreference.asStreamMode(): StreamExecutionMode = when (this) {
    ExecutionPreference.HUMAN -> StreamExecutionMode.HUMAN
    ExecutionPreference.EXTERNAL -> StreamExecutionMode.EXTERNAL
    else -> StreamExecutionMode.INHERIT
}

private fun EffectiveExecutionMode.asStreamMode(): StreamExecutionMode = when (this) {
    EffectiveExecutionMode.EXTERNAL -> StreamExecutionMode.EXTERNAL
    else -> StreamExecutionMode.HUMAN
}

private fun StreamExecutionMode.asPreference(): ExecutionPreference = when (this) {
    StreamExecutionMode.HUMAN -> ExecutionPreference.HUMAN
    StreamExecutionMode.EXTERNAL -> ExecutionPreference.EXTERNAL
    StreamExecutionMode.INHERIT -> ExecutionPreference.INHERIT
}

/**
 * Which ancestor the effective mode actually came from. The resolver decides the value; this
 * walks the same chain only to name its source, so the sheet can say where it came from.
 */
private fun executionSource(
    task: Task,
    tasksById: Map<String, Task>,
    stream: WorkStream,
    project: Project?
): String? {
    if (task.executionPreference != ExecutionPreference.INHERIT) return null
    var cursor = task.parentTaskId?.let { tasksById[it] }
    val seen = HashSet<String>()
    while (cursor != null && seen.add(cursor.id)) {
        if (cursor.executionPreference != ExecutionPreference.INHERIT) return cursor.title
        cursor = cursor.parentTaskId?.let { tasksById[it] }
    }
    if (stream.executionPreference != ExecutionPreference.INHERIT) return stream.title
    return project?.title
}


@Composable
private fun ExecutionChoiceRow(
    selectedKey: String,
    options: List<Triple<String, String, () -> Unit>>
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (label, key, onClick) ->
            val selected = selectedKey == key
            Text(
                label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) Color.White else VirlinColors.TextSecondary,
                modifier = Modifier
                    .background(if (selected) VirlinColors.TextPrimary else Color.White, RoundedCornerShape(50))
                    .border(1.dp, Hairline, RoundedCornerShape(50))
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("execution_choice_${key.lowercase()}")
            )
        }
    }
}

@Composable
private fun BackRow(navController: NavController) {
    Text("‹ Back", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = VirlinColors.TextSecondary,
        modifier = Modifier.clickable(role = Role.Button) { navController.popBackStack() }.semantics { contentDescription = "Back" }.padding(vertical = 8.dp))
}

@Composable
private fun Missing(what: String) {
    Box(Modifier.fillMaxSize().background(VirlinColors.Background), Alignment.Center) { Text("$what not found", color = VirlinColors.TextTertiary) }
}

fun WorkStreamState.label() = when (this) {
    WorkStreamState.FOCUS -> "Focus"; WorkStreamState.PROCESSING -> "Processing"; WorkStreamState.CHECK -> "Check due"
    WorkStreamState.READY -> "Ready"; WorkStreamState.SNOOZED -> "Snoozed"; WorkStreamState.BLOCKED -> "Blocked"
    WorkStreamState.PAUSED -> "Paused"; WorkStreamState.DONE -> "Done"
}

/** One display clock per screen. It derives labels from timestamps and never writes state. */
@Composable
private fun rememberTimingNow(live: Boolean): Instant {
    var now by remember { mutableStateOf(com.virlin.app.domain.VirlinGraph.clock.now()) }
    LaunchedEffect(live) {
        now = com.virlin.app.domain.VirlinGraph.clock.now()
        while (live) {
            kotlinx.coroutines.delay(1_000L)
            now = com.virlin.app.domain.VirlinGraph.clock.now()
        }
    }
    return now
}

private fun stateSurface(s: WorkStreamState): Color = when (s) {
    WorkStreamState.FOCUS -> VirlinColors.FocusSurface; WorkStreamState.PROCESSING -> VirlinColors.ProcessingSurface
    WorkStreamState.CHECK -> VirlinColors.NeedsYouDue; WorkStreamState.READY -> VirlinColors.ReadySurface
    WorkStreamState.BLOCKED -> VirlinColors.NeedsYouOverdue; else -> Color.White
}


/**
 * The project's Activity record, mapped to the timeline's UI model. The entries come from the
 * domain projection over the WorkStreams' append-only history; nothing is copied here.
 */
fun activityRecords(entries: List<ProjectActivityEntry>): List<ActivityRecord> =
    entries.map { entry ->
            ActivityRecord(
                id = entry.id,
                projectId = entry.projectId,
                occurredAtMillis = entry.occurredAt.toEpochMilli(),
                kind = when (entry.kind) {
                    ActivityEntryKind.PROMPT -> ActivityKind.PROMPT
                    ActivityEntryKind.NOTE -> ActivityKind.NOTE
                    ActivityEntryKind.LINK -> ActivityKind.LINK
                    ActivityEntryKind.IMAGE -> ActivityKind.IMAGE
                    ActivityEntryKind.AUDIO -> ActivityKind.AUDIO
                    ActivityEntryKind.FILE -> ActivityKind.FILE
                    ActivityEntryKind.TASK -> ActivityKind.TASK
                    ActivityEntryKind.CHECKLIST -> ActivityKind.CHECKLIST
                    ActivityEntryKind.EVENT -> ActivityKind.EVENT
                },
                title = entry.title,
                description = entry.description,
                workstreamId = entry.workStreamId,
                workstreamName = entry.workStreamName,
                taskId = entry.taskId,
                taskName = entry.taskName,
                content = entry.content,
                knowledgeId = entry.captureId,
                assetId = entry.captureId,
                captureId = entry.captureId,
                fileName = entry.fileName,
                audioDurationSeconds = entry.audioDurationMillis?.let { (it / 1000).toInt() },
                completedSteps = entry.completedSteps,
                totalSteps = entry.totalSteps,
                oldStatus = entry.fromStatus,
                newStatus = entry.toStatus,
                sourceLabel = entry.sourceLabel,
                mediaPath = entry.mediaPath,
                hasSnapshot = entry.hasSnapshot
            )
    }

/** Captures open in the editor/viewer that already exists for their type. */
internal fun captureRoute(captureId: String, vm: HierarchyViewModel): String {
    val capture = vm.captures.value.firstOrNull { it.id == captureId }
    return when (capture?.type) {
        CaptureType.NOTE -> if (vm.knowledge.value.firstOrNull { it.capture.id == captureId }?.richNote == null && vm.knowledge.value.firstOrNull { it.capture.id == captureId }?.note?.blocks
                ?.let { it.isNotEmpty() && it.all { block -> block.type == com.virlin.app.domain.model.NoteBlockType.CHECKBOX } } == true)
            "knowledge_todo/$captureId" else com.virlin.app.ui.notes.captureNotesRoute(captureId)
        CaptureType.PROMPT -> "prompt_editor/$captureId"
        CaptureType.LINK -> "link_editor/$captureId"
        CaptureType.FILE -> when (vm.knowledge.value.firstOrNull { it.capture.id == captureId }?.attachment?.kind) {
            com.virlin.app.domain.model.AttachmentKind.IMAGE -> com.virlin.app.ui.image.imageWorkspaceForCapture(captureId)
            com.virlin.app.domain.model.AttachmentKind.PDF -> com.virlin.app.ui.pdf.pdfWorkspaceForCapture(captureId)
            else -> "file_viewer/$captureId"
        }
        CaptureType.VOICE -> "voice_editor/$captureId"
        else -> com.virlin.app.ui.notes.captureNotesRoute(captureId)
    }
}


/** Captures and their documents, mapped to the library's UI model, scoped to one project. */
fun knowledgeItems(
    projectId: String,
    entries: List<HierarchyViewModel.KnowledgeEntry>,
    streams: List<WorkStream>,
    tasks: List<Task>,
    links: List<com.virlin.app.domain.model.TagLink> = emptyList()
): List<KnowledgeItem> =
    entries.map { entry ->
            val capture = entry.capture
            val stream = streams.firstOrNull { it.id == capture.workStreamId }
            val task = tasks.firstOrNull { it.id == capture.taskId }
            val clip = entry.voice?.sortedClips()?.firstOrNull()
            // The same renderer Activity and Copy use, so a checklist excerpt shows its state
            // and a prompt excerpt keeps its steps instead of collapsing into bare lines.
            val blocks = entry.prompt?.blocks ?: entry.note?.blocks ?: emptyList()
            val checklist = NoteBlockShape.checklistProgress(blocks)
            val steps = if (checklist == null) NoteBlockShape.stepProgress(blocks) else null
            val body = entry.prompt?.blocks?.let { NoteBlockText.render(it) }
                ?: entry.note?.blocks?.let { NoteBlockText.render(it) }
                ?: capture.content
            KnowledgeItem(
                id = capture.id,
                projectId = projectId,
                // Classified from the blocks that were actually saved, so a note of checkboxes
                // is a checklist and a note of ordered items is a set of steps — one capture,
                // named for what it holds, never a second copy of it.
                type = when {
                    capture.type == CaptureType.VOICE || entry.attachment?.kind == AttachmentKind.AUDIO -> KnowledgeType.AUDIO
                    entry.attachment?.kind == AttachmentKind.IMAGE -> KnowledgeType.IMAGE
                    entry.attachment != null -> KnowledgeType.DOCUMENT
                    // A prompt is a prompt even when its body happens to be numbered; block
                    // shape classifies NOTES, which is where Virlin keeps steps and checklists.
                    capture.type == CaptureType.PROMPT -> KnowledgeType.PROMPT
                    checklist != null -> KnowledgeType.CHECKLIST
                    steps != null -> KnowledgeType.STEPS
                    else -> KnowledgeType.DOCUMENT
                },
                title = capture.title?.takeIf { it.isNotBlank() }
                    ?: entry.attachment?.displayName
                    ?: capture.sourceUrl
                    ?: body.lineSequence().firstOrNull { it.isNotBlank() }?.take(60)
                    ?: capture.type.name.lowercase().replaceFirstChar { it.uppercase() },
                snippet = capture.sourceUrl ?: body.take(240),
                assetId = capture.id,
                workstreamId = stream?.id,
                workstreamName = stream?.title,
                taskId = task?.id,
                taskName = task?.title,
                updatedAtMillis = capture.updatedAt.toEpochMilli(),
                sizeBytes = entry.attachment?.sizeBytes ?: clip?.sizeBytes,
                durationSeconds = clip?.let { (it.durationMs / 1000).toInt() },
                fileName = entry.attachment?.displayName ?: clip?.displayName,
                mediaPath = entry.attachment?.relativePath ?: clip?.relativePath,
                downloadable = entry.attachment != null || clip != null,
                kindLabel = when {
                    entry.attachment?.kind == AttachmentKind.PDF -> "PDF"
                    entry.attachment?.kind == AttachmentKind.IMAGE -> "Image"
                    entry.attachment?.kind == AttachmentKind.AUDIO || capture.type == CaptureType.VOICE -> "Audio"
                    entry.attachment != null -> "Attachment"
                    capture.type == CaptureType.LINK -> "Link"
                    capture.type == CaptureType.PROMPT -> "Prompt"
                    checklist != null -> "To-do"
                    steps != null -> "Steps"
                    else -> "Note"
                },
                completedCount = (checklist ?: steps)?.completed,
                totalCount = (checklist ?: steps)?.total,
                tagIds = links.filter {
                    it.targetType == com.virlin.app.domain.model.TagTargetType.CAPTURE &&
                        it.targetId == capture.id
                }.map { it.tagId }.toSet()
            )
    }

/** Shares the stored file through the app's existing FileProvider. */
private fun shareKnowledgeFile(
    context: android.content.Context,
    item: KnowledgeItem,
    relativePath: String
) {
    val voice = com.virlin.app.data.voice.VoiceFileStore.resolve(context, relativePath)
    val file = if (voice.exists()) voice
    else com.virlin.app.data.attachment.AttachmentFileStore.resolve(context, relativePath)
    if (!file.exists()) return
    val uri = androidx.core.content.FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", file
    )
    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = if (voice.exists()) "audio/*" else "application/octet-stream"
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        putExtra(android.content.Intent.EXTRA_SUBJECT, item.fileName ?: item.title)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(android.content.Intent.createChooser(intent, "Share"))
}


/**
 * Feeds the one project screen. Overview, Knowledge and Activity are tabs of the SAME screen,
 * so their data is gathered here and every action points at the repository the rest of the app
 * already uses.
 */
@Composable
private fun ProjectExperienceHost(
    projectId: String,
    streams: List<WorkStream>,
    projectTasks: List<Task>,
    ui: ProjectPageUi,
    projectActions: ProjectPageActions,
    vm: HierarchyViewModel,
    navController: NavController,
    controlsOpen: Boolean = false,
    openKnowledge: Boolean = false,
    knowledgeScope: String? = null,
    pageTitle: String? = null,
) {
    val entries by vm.knowledge.collectAsState()
    val activity by vm.activity.collectAsState()
    val message by vm.knowledgeMessage.collectAsState()
    val allTags by vm.tags.collectAsState()
    val links by vm.tagLinks.collectAsState()
    val steps by vm.taskSteps.collectAsState()
    val tagSaved by vm.tagSaveSucceeded.collectAsState()
    // Only this project's vocabulary reaches this screen.
    val projectTags = remember(allTags, projectId) {
        allTags.filter { it.projectId == projectId }.map { KnowledgeTag(it.id, it.name) }
    }
    var editingTagsFor by remember { mutableStateOf<Pair<Set<String>, Set<String>>?>(null) }
    var managingTags by remember { mutableStateOf(false) }
    var addingKnowledge by remember(projectId) { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(projectId) { vm.openKnowledge(projectId); vm.openActivity(projectId) }
    LaunchedEffect(message) {
        if (message != null) { kotlinx.coroutines.delay(3_500); vm.clearKnowledgeMessage() }
    }

    val knowledgeItems = remember(entries, streams, projectTasks, links) {
        knowledgeItems(projectId, entries, streams, projectTasks, links)
    }
    val taskProjection = remember(projectTasks, streams, links, steps) {
        val streamsById = streams.associateBy { it.id }
        val stepsByTask = steps.groupBy { it.taskId }
        val tagIdsByTask = HashMap<String, MutableSet<String>>()
        for (link in links) {
            if (link.targetType != com.virlin.app.domain.model.TagTargetType.TASK) continue
            tagIdsByTask.getOrPut(link.targetId) { LinkedHashSet() }.add(link.tagId)
        }
        projectTasks.map { task ->
            val own = stepsByTask[task.id].orEmpty()
            KnowledgeProjectTask(
                id = task.id, projectId = projectId, title = task.title,
                parentId = task.parentTaskId,
                status = task.status.name.lowercase().replaceFirstChar { it.uppercase() }
                    .replace('_', ' '),
                updatedAtMillis = task.updatedAt.toEpochMilli(),
                workstreamId = task.workStreamId,
                workstreamName = task.workStreamId?.let { streamsById[it]?.title },
                tagIds = tagIdsByTask[task.id].orEmpty(),
                completedSteps = own.count { it.done },
                totalSteps = own.size
            )
        }
    }
    val records = remember(activity.entries) { activityRecords(activity.entries) }

    VirlinProjectExperience(
        controlsOpen = controlsOpen,
        openKnowledge = openKnowledge,
        knowledgeScope = knowledgeScope,
        pageTitle = pageTitle,
        data = ProjectExperienceData(
            project = ui,
            knowledge = knowledgeItems,
            tasks = taskProjection,
            tags = projectTags,
            activity = records,
            activityLoading = activity.loading,
            activityError = activity.error,
            activityHasMore = activity.hasMore,
            onLoadMoreActivity = { vm.loadMoreActivity() },
            message = message
        ),
        actions = ProjectExperienceActions(
            project = projectActions.copy(onAddDocument = { addingKnowledge = true }),
            knowledge = KnowledgeActions(
                onAdd = {
                    addingKnowledge = true
                },
                onOpen = { navController.navigate(captureRoute(it.id, vm)) },
                onMove = { id, workStreamId, taskId -> vm.moveCapture(id, projectId, workStreamId, taskId) },
                onMoveMany = { ids, workStreamId, taskId ->
                    vm.moveCaptures(ids, projectId, workStreamId, taskId)
                },
                onDuplicate = { vm.duplicateCapture(context, it) },
                onDownload = { id ->
                    val item = knowledgeItems.firstOrNull { it.id == id }
                    val path = item?.mediaPath
                    if (path != null) shareKnowledgeFile(context, item, path)
                },
                onDelete = { vm.archiveCapture(it) },
                onOpenTask = { navController.navigate(taskDetail(it)) },
                // New content captured already attached to that task.
                onAddToTask = { taskId ->
                    val title = taskProjection.firstOrNull { it.id == taskId }?.title ?: "Notes"
                    navController.navigate(com.virlin.app.ui.notes.notesForTask(taskId, title))
                },
                onPlaceTask = { taskId, workStreamId -> vm.placeTask(taskId, workStreamId) },
                onOrganizeMany = { knowledgeIds, taskIds, workStreamId ->
                    vm.organize(projectId, knowledgeIds, taskIds, workStreamId)
                },
                onEditTags = { knowledgeIds, taskIds -> editingTagsFor = knowledgeIds to taskIds },
                onManageTags = { managingTags = true },
                onConvertChecklistToTask = { captureId ->
                    val capture = vm.captures.value.firstOrNull { it.id == captureId }
                    vm.convertChecklistToTask(projectId, captureId, capture?.workStreamId)
                }
            ),
            activity = ActivityActions(
                onBack = { navController.popBackStack() },
                onOpenTask = { navController.navigate(taskDetail(it)) },
                onOpenKnowledge = { navController.navigate(captureRoute(it, vm)) },
                onOpenAsset = { navController.navigate(captureRoute(it, vm)) },
                onCopyPrompt = { text ->
                    scope.launch {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                    }
                }
            )
        ),
        projectIcon = { ui.icon?.invoke() }
    )

    if (addingKnowledge) ProjectKnowledgeAdd(projectId,
        streams.firstOrNull { it.id == knowledgeScope }?.title ?: ui.title,
        navController, workStreamId = streams.firstOrNull { it.id == knowledgeScope }?.id) {
        addingKnowledge = false
    }

    editingTagsFor?.let { (knowledgeIds, taskIds) ->
        // The tags already on every selected item; a mixed selection starts from what they share.
        val current = remember(knowledgeIds, taskIds, links) {
            val sets = knowledgeIds.map { id ->
                links.filter {
                    it.targetType == com.virlin.app.domain.model.TagTargetType.CAPTURE && it.targetId == id
                }.map { it.tagId }.toSet()
            } + taskIds.map { id ->
                links.filter {
                    it.targetType == com.virlin.app.domain.model.TagTargetType.TASK && it.targetId == id
                }.map { it.tagId }.toSet()
            }
            if (sets.isEmpty()) emptySet() else sets.reduce { a, b -> a intersect b }
        }
        val count = knowledgeIds.size + taskIds.size
        ProjectTagEditorSheet(
            title = if (count == 1) "1 item" else "$count items",
            tags = projectTags,
            initiallySelected = current,
            onDismiss = { editingTagsFor = null },
            onCreate = { vm.createTag(projectId, it) },
            onSave = { chosen -> vm.setTags(projectId, chosen, knowledgeIds, taskIds) }
        )
    }
    // The sheet closes only once the write has landed, so a failure keeps the selection.
    LaunchedEffect(tagSaved) {
        if (tagSaved) { editingTagsFor = null; vm.clearTagSaveFlag() }
    }
    if (managingTags) {
        ProjectManageTagsSheet(
            tags = projectTags,
            message = message,
            onDismiss = { managingTags = false },
            onCreate = { vm.createTag(projectId, it) },
            onRename = { id, name -> vm.renameTag(id, name) },
            onMerge = { from, into -> vm.mergeTags(from, into) },
            onDelete = { vm.deleteTag(it) }
        )
    }
}


/**
 * PROJECT TASK INDEX — the project's work items, listed from the same units its progress is
 * counted from, so the ratio at the top and the rows beneath it can never disagree.
 *
 * It is read-only navigation: a row opens that task at its real place in its WorkStream, where
 * the task's own actions already live.
 */
@Composable
fun ProjectTaskIndexScreen(
    projectId: String?,
    navController: NavController,
    vm: HierarchyViewModel = viewModel()
) {
    val s by vm.snapshot.collectAsState()
    val project = s.projects.firstOrNull { it.id == projectId }
    if (project == null) { Missing("Project"); return }

    val projectStreamsForTiming = s.streams.filter { it.projectId == project.id }
    val sessionKey = remember(projectStreamsForTiming, s.tasks) {
        projectStreamsForTiming.map { it.id to it.updatedAt } + s.tasks.map { it.id to it.updatedAt }
    }
    var focusSessions by remember { mutableStateOf<List<FocusSession>>(emptyList()) }
    LaunchedEffect(sessionKey) { focusSessions = vm.allFocusSessions() }
    val projectTasksScoped = remember(s.tasks, projectStreamsForTiming, project.id) {
        val streamIds = projectStreamsForTiming.mapTo(HashSet()) { it.id }
        s.tasks.filter { it.workStreamId in streamIds || (it.workStreamId == null && it.projectId == project.id) }
    }
    val timingNow = rememberTimingNow(
        projectTasksScoped.any { it.execution?.state == WorkStreamState.FOCUS || it.execution?.processingStartedAt != null } ||
            projectStreamsForTiming.any { it.state == WorkStreamState.FOCUS || it.processingStartedAt != null ||
                it.state == WorkStreamState.PROCESSING || it.state == WorkStreamState.SNOOZED }
    )

    val state = remember(projectTasksScoped, projectStreamsForTiming, project.id) {
        val units = ProjectTaskUnits.of(projectTasksScoped, projectStreamsForTiming, project.id)
        val projectStreams = projectStreamsForTiming
        val projectStreamIds = projectStreams.map { it.id }.toSet()
        val tasksByStream = projectTasksScoped.groupBy { it.workStreamId }
        val activeProjectTasks = projectTasksScoped.filter { it.workStreamId in projectStreamIds && !it.status.isTerminal }
        val activityByTask = activityStates(projectTasksScoped)
        val projectActivityStates = projectStreams.map { stream ->
            activityState(tasksByStream[stream.id].orEmpty()).takeIf { it != WorkstreamState.READY }
                ?: when (stream.state) {
                    WorkStreamState.FOCUS -> WorkstreamState.HUMAN_FOCUS
                    WorkStreamState.PROCESSING -> WorkstreamState.EXTERNAL_RUNNING
                    WorkStreamState.CHECK -> WorkstreamState.NEEDS_ATTENTION
                    WorkStreamState.SNOOZED -> WorkstreamState.WAITING
                    WorkStreamState.READY -> WorkstreamState.READY
                    WorkStreamState.PAUSED -> WorkstreamState.PAUSED
                    WorkStreamState.BLOCKED -> WorkstreamState.BLOCKED
                    WorkStreamState.DONE -> WorkstreamState.COMPLETE
                }
        }
        val byId = projectTasksScoped.associateBy { it.id }
        val currentIds = projectStreams.mapNotNull { it.activeTaskId }.toSet()
        ProjectTaskIndexState(
            projectId = project.id,
            projectTitle = project.title,
            completedCount = units.count { it.completed },
            totalCount = units.size,
            humanActiveCount = activeProjectTasks.count { it.execution?.state == WorkStreamState.FOCUS },
            externalActiveCount = activeProjectTasks.count { it.execution?.processingStartedAt != null },
            multiRunCount = projectActivityStates.count { it == WorkstreamState.MULTI_RUN },
            reviewCount = projectActivityStates.count { it == WorkstreamState.NEEDS_ATTENTION },
            tasks = units.mapIndexed { index, unit ->
                when (unit) {
                    is ProjectTaskUnits.Unit.EmptyWorkStream -> ProjectTaskIndexEntry(
                        taskId = "stream:" + unit.workStream.id,
                        projectId = project.id,
                        workstreamId = unit.workStream.id,
                        workstreamTitle = unit.workStream.title,
                        parentTaskId = null,
                        ancestorTaskIds = emptyList(),
                        ancestorTitles = emptyList(),
                        title = unit.workStream.title,
                        completed = unit.completed,
                        current = false,
                        order = index,
                        activityState = when (unit.workStream.state) {
                            WorkStreamState.FOCUS -> WorkstreamState.HUMAN_FOCUS
                            WorkStreamState.PROCESSING -> WorkstreamState.EXTERNAL_RUNNING
                            WorkStreamState.CHECK -> WorkstreamState.NEEDS_ATTENTION
                            WorkStreamState.SNOOZED -> WorkstreamState.WAITING
                            WorkStreamState.READY -> WorkstreamState.READY
                            WorkStreamState.PAUSED -> WorkstreamState.PAUSED
                            WorkStreamState.BLOCKED -> WorkstreamState.BLOCKED
                            WorkStreamState.DONE -> WorkstreamState.COMPLETE
                        },
                        isEmptyWorkStream = true
                    )
                    is ProjectTaskUnits.Unit.TaskUnit -> {
                        val ancestors = generateSequence(unit.task.parentTaskId) { byId[it]?.parentTaskId }
                            .mapNotNull { byId[it] }
                            .toList()
                            .reversed()
                        ProjectTaskIndexEntry(
                            taskId = unit.task.id,
                            projectId = project.id,
                            workstreamId = unit.workStream?.id,
                            workstreamTitle = unit.workStream?.title,
                            parentTaskId = unit.task.parentTaskId,
                            ancestorTaskIds = ancestors.map { it.id },
                            ancestorTitles = ancestors.map { it.title },
                            title = unit.task.title,
                            completed = unit.completed,
                            current = unit.task.id in currentIds,
                            order = index,
                            activityState = activityByTask[unit.task.id] ?: WorkstreamState.READY
                        )
                    }
                }
            }
        )
    }
    val timedState = remember(state, focusSessions, timingNow, projectStreamsForTiming, projectTasksScoped) {
        state.copy(
            externalSeconds = ExternalTiming.project(project.id, projectStreamsForTiming, projectTasksScoped, timingNow),
            focusSeconds = ExecutionTiming.projectFocusSeconds(project.id, projectStreamsForTiming, focusSessions, timingNow),
        )
    }

    val taskIndexPalette = rememberProjectPalette(state.projectId)
    CompositionLocalProvider(LocalProjectPalette provides taskIndexPalette) {
    VirlinProjectTaskIndex(
        state = timedState,
        // The app-wide bar is drawn by the host scaffold; a second one here would be a duplicate.
        footer = {},
        actions = object : ProjectTaskIndexActions {
            override fun backToProject(projectId: String) { navController.popBackStack() }
            override fun openTaskInHierarchy(
                projectId: String,
                workstreamId: String?,
                ancestorTaskIds: List<String>,
                taskId: String?
            ) {
                // A standalone task has no WorkStream page; its own detail route is its home.
                if (workstreamId == null) {
                    taskId?.let { navController.navigate(taskDetail(it)) }
                    return
                }
                navController.navigate(
                    workStreamDetailAt(workstreamId, ancestorTaskIds + listOfNotNull(taskId))
                )
            }
            override fun searchProjectTasks(projectId: String) {
                navController.navigate(com.virlin.app.ui.navigation.RootDestination.STREAMS.route)
            }
            override fun showOptions(projectId: String) { navController.popBackStack() }
            override fun retry(projectId: String) { /* observed state; nothing to re-fetch */ }
        }
    )
    }
}
