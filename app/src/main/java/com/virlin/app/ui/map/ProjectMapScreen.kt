package com.virlin.app.ui.map

import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PictureAsPdf
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import com.virlin.app.domain.action.ActionResult
import com.virlin.app.domain.action.DomainError
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.virlin.app.domain.VirlinGraph
import com.virlin.app.ui.hierarchy.taskDetail
import com.virlin.app.ui.hierarchy.workStreamDetail
import com.virlin.app.ui.hierarchy.ProjectPalette

/** Map chrome follows the project; node/connector colors remain in MapAppearance. */
internal fun projectMapChromeColors(base: ColorScheme, palette: ProjectPalette?): ColorScheme {
    val accent = palette?.let { Color(it.main) } ?: base.primary
    return base.copy(
        primary = accent,
        onPrimary = com.virlin.app.ui.hierarchy.readableOn(accent),
        secondary = palette?.let { Color(it.secondary) } ?: base.secondary,
        surface = Color.White,
        surfaceContainerLow = Color.White,
        surfaceContainer = Color.White,
        surfaceContainerHigh = Color.White,
        onSurface = palette?.let { Color(it.text) } ?: base.onSurface,
        onSurfaceVariant = palette?.let { Color(it.muted) } ?: base.onSurfaceVariant,
    )
}

const val ProjectMapRoute = "project_map/{id}"
fun projectMap(id: String) = "project_map/$id"

/**
 * The full-screen map for one project.
 *
 * It is a PROJECTION: every node is read live from the repository, so a task edited elsewhere
 * shows here without any sync step, and nothing on this screen writes to a project, workstream
 * or task. Only the appearance is persisted, separately and per project.
 *
 * The project Overview stays underneath in the back stack, and a node opens the destination it
 * already had — a workstream opens WorkStream detail, a task opens Task detail.
 */
@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun ProjectMapScreen(projectId: String?, navController: NavController,
    onFocusModeChange: (Boolean) -> Unit = {}) {
    val palette = com.virlin.app.ui.hierarchy.rememberProjectPalette(projectId)
    val chromeColors = projectMapChromeColors(MaterialTheme.colorScheme, palette)
    androidx.compose.runtime.CompositionLocalProvider(
        com.virlin.app.ui.hierarchy.LocalProjectPalette provides palette,
    ) {
        MaterialTheme(colorScheme = chromeColors) {
            ProjectMapContent(projectId, navController, onFocusModeChange)
        }
    }
}

@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
private fun ProjectMapContent(projectId: String?, navController: NavController,
    onFocusModeChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val repository = VirlinGraph.repository
    val projects by repository.projects.collectAsState()
    val streams by repository.streams.collectAsState()
    val tasks by repository.tasks.collectAsState()
    val project = projects.firstOrNull { it.id == projectId }
    val store = remember { MapAppearanceStore.get(context) }
    val saved by store.all.collectAsState()
    var preview by remember { mutableStateOf<VirlinMapSnapshot?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var creatingUnder by remember { mutableStateOf<Pair<MapTopic, Boolean>?>(null) }
    var choosingProjectBranch by remember { mutableStateOf<MapTopic?>(null) }
    var choosingContentOwner by remember { mutableStateOf<MapTopic?>(null) }
    var containerContentTask by remember { mutableStateOf<MapTopic?>(null) }

    if (project == null) {
        Box(Modifier.fillMaxSize()) { Text("This project is no longer available") }
        return
    }

    // Narrow to this project before building topics so unrelated Room emits stay cheap.
    val projectStreams = remember(project.id, streams) { streams.filter { it.projectId == project.id } }
    val projectTasks = remember(project.id, projectStreams, tasks) {
        val streamIds = projectStreams.mapTo(HashSet()) { it.id }
        tasks.filter { task -> task.workStreamId?.let { it in streamIds } ?: (task.projectId == project.id) }
    }
    val topics = remember(project, projectStreams, projectTasks) {
        projectMapTopics(project, projectStreams, projectTasks)
    }
    val appearance = saved[project.id] ?: MapAppearance()
    var latestHistoryAppearance by remember(project.id) { mutableStateOf<MapAppearance?>(null) }
    var showHidden by androidx.compose.runtime.saveable.rememberSaveable(project.id) {
        mutableStateOf(false)
    }
    androidx.compose.runtime.LaunchedEffect(appearance, latestHistoryAppearance) {
        if (latestHistoryAppearance == appearance) latestHistoryAppearance = null
    }

    fun exportDocument(uri: Uri?, label: String, write: (java.io.OutputStream) -> Unit) {
        if (uri == null) return
        scope.launch {
            try {
                kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use(write)
                        ?: error("The file could not be opened for writing")
                }
                Toast.makeText(context, "Exported $label", Toast.LENGTH_SHORT).show()
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (e: Exception) { problem = e.message ?: "The export failed" }
        }
    }

    val exportXmind = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { XmindWriter.write(topics, it) }
                ?: error("The file could not be opened for writing")
        }.onSuccess {
            Toast.makeText(context, "Exported .xmind", Toast.LENGTH_SHORT).show()
        }.onFailure { problem = it.message ?: "The export failed" }
    }

    val exportVirlin = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val bytes = encodeVirlinMap(
                VirlinMapSnapshot(project.id, project.title, topics, appearance)
            )
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: error("The file could not be opened for writing")
        }.onSuccess {
            Toast.makeText(context, "Exported VMap", Toast.LENGTH_SHORT).show()
        }.onFailure { problem = it.message ?: "The export failed" }
    }

    val exportPdf = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? -> exportDocument(uri, "PDF") { MapExportWriter.writePdf(topics, appearance, it) } }

    val exportPng = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri: Uri? -> exportDocument(uri, "PNG") { MapExportWriter.writePng(topics, appearance, it) } }

    val exportMarkdown = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri: Uri? -> exportDocument(uri, "Markdown") { MapExportWriter.writeMarkdown(topics, it) } }

    val exportJson = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? -> exportDocument(uri, "JSON") {
        MapExportWriter.writeJson(VirlinMapSnapshot(project.id, project.title, topics, appearance), it)
    } }

    val openVirlin = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                preview = kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use {
                        com.virlin.app.domain.attachment.readBoundedImport(it)
                    } ?: error("The file could not be read")
                    decodeVirlinMap(bytes)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (e: Exception) { problem = e.message ?: "That file could not be read as a VMap" }
        }
    }

    // ---- Edit structure -------------------------------------------------------------------
    // Every button below ends in VirlinActions.placeBranch; nothing here writes a parent id.
    var structureMode by remember { mutableStateOf(false) }
    var resizeNodeId by remember { mutableStateOf<String?>(null) }
    var structureTransitioning by remember { mutableStateOf(true) }
    var mapDisposed by remember { mutableStateOf(false) }
    // The transition must finish even if navigation removes the composition mid-transaction.
    val timerScope = remember(project.id) { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    // The pause marker is persisted with each timer. If the process died while Organize was
    // open, reopening this map restores that project's still-eligible timers.
    androidx.compose.runtime.LaunchedEffect(project.id) {
        try {
            when (VirlinGraph.actions.resumeTimersForOrganize(project.id)) {
                is ActionResult.Rejected -> problem =
                    "Some Organize-paused timers could not resume while another task is focused."
                is ActionResult.Failure -> problem = "Could not restore Organize-paused timers."
                else -> Unit
            }
        } finally {
            structureTransitioning = false
        }
    }
    // A map can leave composition via back, bottom navigation, or a node link. Never strand
    // project timers in the temporary Organize pause when that happens.
    androidx.compose.runtime.DisposableEffect(project.id) {
        onDispose {
            mapDisposed = true
            if (structureMode && !structureTransitioning) timerScope.launch {
                VirlinGraph.actions.resumeTimersForOrganize(project.id)
            }
        }
    }
    var selectedNode by remember { mutableStateOf<MapTopic?>(null) }
    var colorPickerNodeId by remember(project.id) { mutableStateOf<String?>(null) }
    val editHistory = remember(project.id) { MapEditHistories.of(project.id) }
    var historyRevision by remember(project.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    var historyBusy by remember(project.id) { mutableStateOf(false) }
    fun historyChanged() { historyRevision++ }

    // --- Mind-map node previews. Entirely separate from the lower action bar's Add.
    val previewHost = com.virlin.app.ui.map.preview.rememberMapPreviewHostState()
    val previewContext = androidx.compose.ui.platform.LocalContext.current
    var replacingImage by remember { mutableStateOf(false) }
    var clipboard by remember { mutableStateOf<MapTopic?>(null) }
    var intent by remember { mutableStateOf<StructureIntent?>(null) }
    var refused by remember { mutableStateOf<String?>(null) }
    var lastCommit by remember {
        mutableStateOf<com.virlin.app.domain.structure.PlacementCommit?>(null)
    }
    val snackbar = remember { SnackbarHostState() }
    val previewPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            previewHost.addImage(previewContext, uri, replacingImage) { message ->
                scope.launch { snackbar.showSnackbar(message) }
            }
        }
        replacingImage = false
    }
    var renaming by remember { mutableStateOf<MapTopic?>(null) }
    var duplicating by remember { mutableStateOf<MapTopic?>(null) }
    var deletingNode by remember { mutableStateOf<MapTopic?>(null) }
    var deletingProjectBusy by remember { mutableStateOf(false) }
    var deletionError by remember { mutableStateOf<String?>(null) }
    var previewNameSaving by remember { mutableStateOf(false) }
    // Messages that are not about a placement keep their own copy; reusing the placement
    // dialog's title hid the real reason an edit was refused.
    var notice by remember { mutableStateOf<Pair<String, String>?>(null) }
    /** The task a new child is being added under, while its title is being typed. */
    var addingChildTo by remember { mutableStateOf<MapTopic?>(null) }
    /** A choice made in the Add palette, waiting for its confirmation dialog. */
    var addChoice by remember { mutableStateOf<Pair<MapTopic, MapAddKind>?>(null) }

    val nodes = remember(streams, tasks, project) {
        com.virlin.app.domain.structure.HierarchyRules.nodesOf(project.id, streams, tasks)
    }
    val titles = remember(topics) { topics.associate { it.id to it.title } }
    fun branchSize(id: String): Int {
        val children = nodes.groupBy { it.parentId }
        var total = 0
        val stack = ArrayDeque<String>()
        stack.addLast(id)
        val seen = HashSet<String>()
        while (stack.isNotEmpty()) {
            val next = stack.removeLast()
            if (!seen.add(next)) continue
            total++
            children[next].orEmpty().forEach { stack.addLast(it.id) }
        }
        return total
    }

    /**
     * Would the command accept this drop? Asked with the SAME validator the transaction uses,
     * against the same node projection, so a target is highlighted only if it is really legal.
     * The authoritative check still happens inside the transaction at commit time.
     */
    fun canDrop(sourceId: String, targetId: String): Boolean {
        val request = com.virlin.app.domain.structure.Placement(
            sourceId = sourceId, targetParentId = targetId,
            operation = com.virlin.app.domain.structure.PlacementOperation.MOVE,
            expectedRevision = 0L
        )
        val check = com.virlin.app.domain.structure.HierarchyRules.validate(nodes, request, 0L)
        return check is com.virlin.app.domain.structure.PlacementCheck.Allowed
    }

    /**
     * May the branch be inserted NEXT TO this node? That is a question about the node's PARENT
     * accepting the branch, plus the node not being part of the branch itself - dropping beside
     * one of your own descendants is the same impossibility as dropping inside it.
     */
    fun canInsertBeside(sourceId: String, siblingId: String): Boolean {
        val sibling = nodes.firstOrNull { it.id == siblingId } ?: return false
        val parentId = sibling.parentId ?: return false
        if (siblingId == sourceId) return false
        return canDrop(sourceId, parentId) || parentId == nodes.firstOrNull { it.id == sourceId }?.parentId
    }

    /** The validator's own sentence for a refused drop. */
    fun refusalFor(sourceId: String, targetId: String): String {
        val request = com.virlin.app.domain.structure.Placement(
            sourceId = sourceId, targetParentId = targetId,
            operation = com.virlin.app.domain.structure.PlacementOperation.MOVE,
            expectedRevision = 0L
        )
        val check = com.virlin.app.domain.structure.HierarchyRules.validate(nodes, request, 0L)
        return (check as? com.virlin.app.domain.structure.PlacementCheck.Rejected)?.reason
            ?: "That branch cannot go there."
    }

    /**
     * Turns a screen slot into a stable sibling anchor.
     *
     * The planner counted positions among the boxes it could see; the command needs the id of
     * the sibling to land in front of, taken from the CANONICAL order. Going through the id
     * rather than the number means the placement still means the same thing if the hierarchy
     * moved under us - the revision check then refuses it rather than silently using a slot
     * that now points somewhere else.
     */
    fun anchorFor(sourceId: String, plan: MapDropPlan): String? {
        if (plan.kind == MapDropKind.INTO) return null
        val index = plan.insertionIndex ?: return null
        val parentId = plan.destinationParentId ?: return null
        val siblings = nodes
            .filter { it.parentId == parentId && it.id != sourceId }
            .sortedWith(compareBy({ it.order }, { it.id }))
        // Past the end means "append", which the command expresses as a null anchor.
        return siblings.getOrNull(index)?.id
    }

    suspend fun apply(
        sourceId: String,
        target: MapDestination,
        operation: com.virlin.app.domain.structure.PlacementOperation,
        insertBeforeId: String? = null,
        /**
         * What the drop said it would do, in the SAME words the lifted preview used. Without it
         * a precise insertion reported itself as "Moved into <parent>", which names a different
         * relationship from the "Before <sibling>" the user was reading when they let go.
         */
        placedDescription: String? = null,
    ) {
        val actions = VirlinGraph.actions
        val request = com.virlin.app.domain.structure.Placement(
            sourceId = sourceId,
            targetParentId = target.node.id,
            insertBeforeId = insertBeforeId,
            operation = operation,
            // Read afresh at the moment of committing: a stale value is refused by design.
            expectedRevision = actions.hierarchyRevision(project.id),
        )
        when (val result = actions.placeBranch(project.id, request)) {
            is ActionResult.Success -> {
                // The selection STAYS: the map keeps its own handle on this node, so clearing
                // only the host's copy left a handle floating with an empty action bar. Keeping
                // it also lets several moves chain on the same branch.
                val commit = result.value
                lastCommit = commit
                if (operation == com.virlin.app.domain.structure.PlacementOperation.MOVE) {
                    editHistory.record(MapEdit.Move(request, commit))
                    historyChanged()
                } else {
                    // A copy creates a new hierarchy with new ids; do not replay stale moves.
                    editHistory.dropMoves()
                    historyChanged()
                }
                // A queued snackbar would keep offering Undo for an EARLIER move while a later
                // one has already committed, so the visible one always belongs to the newest.
                snackbar.currentSnackbarData?.dismiss()
                val verb = if (operation == com.virlin.app.domain.structure.PlacementOperation.MOVE)
                    "Moved" else "Copied"
                snackbar.showSnackbar(
                    message = placedDescription?.let { "$verb $it" } ?: "$verb into ${target.title}",
                    withDismissAction = true,
                )
            }
            // A refusal wrote nothing, so any success message still on screen belongs to an
            // EARLIER placement. Left standing beside the refusal dialog it reads as though the
            // refused drop had succeeded, which is the opposite of what happened.
            is ActionResult.Rejected -> {
                snackbar.currentSnackbarData?.dismiss()
                val reason = (result.reason as? DomainError.PlacementRejected)?.reason
                // Dropping a branch back where it already sits is a harmless miss, not a broken
                // rule. Answering it with "That move is not allowed" makes an ordinary slip look
                // like a failure, so it gets a quiet line instead of a dialog.
                if (reason == com.virlin.app.domain.structure.HierarchyRules.ALREADY_IN_PLACE) {
                    snackbar.showSnackbar("Already in this position", withDismissAction = true)
                } else {
                    refused = reason ?: "That placement was refused."
                }
            }
            else -> {
                snackbar.currentSnackbarData?.dismiss()
                refused = "That placement could not be completed."
            }
        }
    }

    /** The canonical title paths: the same calls the project, workstream and task screens make. */
    suspend fun renameNode(kind: MapKind, id: String, title: String): ActionResult<*> {
        val actions = VirlinGraph.actions
        val name = com.virlin.app.domain.action.Field.Set(title)
        return when (kind) {
            MapKind.PROJECT -> actions.updateProject(id, com.virlin.app.domain.action.ProjectUpdate(title = name))
            MapKind.WORKSTREAM -> actions.updateContext(id, com.virlin.app.domain.action.ContextUpdate(title = name))
            MapKind.TASK -> actions.updateTask(id, com.virlin.app.domain.action.TaskUpdate(title = name))
        }
    }

    suspend fun travelHistory(undo: Boolean) {
        if (historyBusy) return
        val edit = if (undo) editHistory.undoCandidate() else editHistory.redoCandidate()
        if (edit == null) return
        historyBusy = true
        // A step that can no longer be replayed is dropped with its reason, so it cannot block
        // every earlier step behind it.
        fun drop(reason: String) {
            editHistory.discard(edit)
            historyChanged()
            notice = (if (undo) "Can't undo" else "Can't redo") to reason
        }
        var done = false
        try {
            when (edit) {
                is MapEdit.Appearance -> {
                    val current = latestHistoryAppearance ?: appearance
                    val restored = if (undo) current.applyStep(edit.after, edit.before)
                        else current.applyStep(edit.before, edit.after)
                    if (restored != current) {
                        latestHistoryAppearance = restored
                        store.save(project.id, restored)
                    }
                    if (undo) editHistory.confirmUndo(edit) else editHistory.confirmRedo(edit)
                    historyChanged()
                    done = true
                }
                is MapEdit.Move -> {
                    val request = if (undo) {
                        com.virlin.app.domain.structure.inverseOf(edit.commit, project.id,
                            VirlinGraph.actions.hierarchyRevision(project.id))
                    } else edit.forward.copy(expectedRevision =
                        VirlinGraph.actions.hierarchyRevision(project.id))
                    if (request == null) {
                        drop("This move can no longer be reversed.")
                    } else when (val result = VirlinGraph.actions.placeBranch(project.id, request)) {
                        is ActionResult.Success -> {
                            if (undo) editHistory.confirmUndo(edit)
                            else editHistory.confirmRedo(edit.copy(commit = result.value))
                            historyChanged()
                            done = true
                        }
                        is ActionResult.Rejected -> drop(
                            (result.reason as? DomainError.PlacementRejected)?.reason
                                ?: "The hierarchy changed; this edit could not be restored.")
                        else -> drop("This edit could not be restored.")
                    }
                }
                is MapEdit.Rename -> {
                    val expected = if (undo) edit.after else edit.before
                    val now = topics.firstOrNull { it.id == edit.id }?.title
                    if (now == null) drop("That box no longer exists, so its name cannot be restored.")
                    else if (now != expected) drop("That name was changed since, so it was left as \"$now\".")
                    else when (val result = renameNode(edit.kind, edit.id, if (undo) edit.before else edit.after)) {
                        is ActionResult.Success -> {
                            if (undo) editHistory.confirmUndo(edit) else editHistory.confirmRedo(edit)
                            historyChanged()
                            done = true
                        }
                        else -> drop(editRefusal(result))
                    }
                }
            }
        } finally { historyBusy = false }
        if (done) {
            snackbar.currentSnackbarData?.dismiss()
            scope.launch {
                snackbar.showSnackbar((if (undo) "Undone: " else "Redone: ") + edit.describe(),
                    withDismissAction = true)
            }
        }
    }

    /**
     * THE route a node opens by. Both the map's own `onNodeOpen` and the bar's Open action call
     * this, so there is a single implementation of "what opening this node means".
     */
    fun openTopic(topic: MapTopic) {
        when (topic.kind) {
            // The project's own node is where we already are.
            MapKind.PROJECT -> navController.navigate(com.virlin.app.ui.hierarchy.projectDetail(topic.id))
            MapKind.WORKSTREAM -> navController.navigate(workStreamDetail(topic.id))
            MapKind.TASK -> navController.navigate(taskDetail(topic.id))
        }
    }

    fun saveMapAppearance(changed: MapAppearance) {
        val before = latestHistoryAppearance ?: appearance
        if (changed == before) return
        editHistory.record(MapEdit.Appearance(before, changed))
        historyChanged()
        latestHistoryAppearance = changed
        store.save(project.id, changed)
    }

    val exportOptions = remember(project.title) {
        val name = project.title.fileSafe()
        listOf(
            MapExportOption("map_export_xmind", "XMind", Icons.Default.AccountTree) {
                exportXmind.launch("$name.xmind") },
            MapExportOption("map_export_virlin", "VMap", Icons.Default.Layers) {
                exportVirlin.launch("$name.vmap") },
            MapExportOption("map_export_pdf", "PDF", Icons.Default.PictureAsPdf) {
                exportPdf.launch("$name.pdf") },
            MapExportOption("map_export_png", "PNG image", Icons.Default.Image) {
                exportPng.launch("$name.png") },
            MapExportOption("map_export_md", "Markdown", Icons.Default.Description) {
                exportMarkdown.launch("$name.md") },
            MapExportOption("map_export_json", "JSON", Icons.Default.Code) {
                exportJson.launch("$name.json") },
        )
    }

    VirlinProjectMindMap(
        projectTitle = project.title,
        topics = topics,
        appearance = latestHistoryAppearance ?: appearance,
        showHidden = showHidden,
        onAppearanceChange = ::saveMapAppearance,
        onNodeOpen = ::openTopic,
        onBack = { navController.popBackStack() },
        onFocusModeChange = onFocusModeChange,
        onExportXmind = { exportXmind.launch("${project.title.fileSafe()}.xmind") },
        onExportVirlin = { exportVirlin.launch("${project.title.fileSafe()}.vmap") },
        onExportPdf = { exportPdf.launch("${project.title.fileSafe()}.pdf") },
        onExportPng = { exportPng.launch("${project.title.fileSafe()}.png") },
        onExportMarkdown = { exportMarkdown.launch("${project.title.fileSafe()}.md") },
        onExportJson = { exportJson.launch("${project.title.fileSafe()}.json") },
        onOpenVirlinMap = { openVirlin.launch(arrayOf("*/*")) },
        structureMode = structureMode,
        resizeModeId = resizeNodeId,
        onToggleStructureMode = {
            if (!structureTransitioning) {
                structureTransitioning = true
                timerScope.launch {
                    val result = if (structureMode)
                        VirlinGraph.actions.resumeTimersForOrganize(project.id)
                    else VirlinGraph.actions.pauseTimersForOrganize(project.id)
                    when (result) {
                        is ActionResult.Success -> {
                            if (mapDisposed) {
                                if (!structureMode) VirlinGraph.actions.resumeTimersForOrganize(project.id)
                            } else {
                                structureMode = !structureMode
                                if (!structureMode) { clipboard = null; resizeNodeId = null }
                            }
                        }
                        is ActionResult.Failure -> problem = result.cause.message
                            ?: "Could not change Organize mode. Timers were left unchanged."
                        is ActionResult.Rejected -> problem =
                            "Another task is focused. Pause it before leaving Organize mode so this project's timers can resume."
                        else -> problem = "Could not change Organize mode. Timers were left unchanged."
                    }
                    structureTransitioning = false
                }
            }
        },
        // One selection id: the map renders the host's value and reports every change here.
        selectedId = selectedNode?.id,
        onStructureSelect = {
            selectedNode = it
            if (resizeNodeId != it?.id) resizeNodeId = null
            // A resting node shows its title only, so deselecting collapses any open preview.
            previewHost.onSelectionChanged(it?.id)
        },
        previewOwners = previewHost.owners(),
        expandedPreviewId = previewHost.expandedId,
        expandedPreviewHeight = previewHost.expandedExtraHeight(),
        onTogglePreview = { previewHost.toggleExpanded(it.id) },
        onEditPreview = { previewHost.startEditing(it.id) },
        expandedPreviewContent = { rect ->
            val id = previewHost.expandedId
            val preview = id?.let { previewHost.previews[it] }
            val topic = id?.let { owner -> topics.firstOrNull { it.id == owner } }
            if (preview != null && topic != null) {
                com.virlin.app.ui.map.preview.ExpandedNodeCard(
                    rect = rect,
                    title = topic.title,
                    preview = preview,
                    density = androidx.compose.ui.platform.LocalDensity.current,
                    onCollapse = { previewHost.toggleExpanded(topic.id) },
                    onEdit = { previewHost.startEditing(topic.id) },
                )
            }
        },
        isValidTarget = ::canDrop,
        canInsertBeside = ::canInsertBeside,
        branchSizeOf = ::branchSize,
        onBranchDrop = { sourceId, plan ->
            // The drop runs the SAME command the destination sheet runs; the UI writes nothing.
            // INTO lands inside the node; BEFORE/AFTER lands inside that node's PARENT, at a
            // position named by a sibling id rather than by a screen coordinate.
            val parentId = plan.destinationParentId ?: plan.targetId
            val node = nodes.firstOrNull { it.id == parentId }
            if (node != null) {
                val destination = destinationsFor(nodes, titles, sourceId, project.title)
                    .firstOrNull { it.node.id == parentId }
                    ?: MapDestination(
                        node = node,
                        title = titles[parentId] ?: project.title,
                        breadcrumb = ""
                    )
                val anchor = anchorFor(sourceId, plan)
                // The same sentence the preview showed while the finger was down.
                val described = when (plan.kind) {
                    MapDropKind.INTO -> "into ${titles[plan.targetId] ?: project.title}"
                    MapDropKind.BEFORE -> "before ${titles[plan.targetId] ?: project.title}"
                    MapDropKind.AFTER -> "after ${titles[plan.targetId] ?: project.title}"
                }
                scope.launch {
                    apply(
                        sourceId, destination,
                        com.virlin.app.domain.structure.PlacementOperation.MOVE,
                        insertBeforeId = anchor,
                        placedDescription = described,
                    )
                }
            }
        },
        onOpenTaskPage = { topic ->
            if (topic.kind == MapKind.TASK) navController.navigate(com.virlin.app.ui.page.taskPage(topic.id))
            else navController.navigate("map_container_page/${Uri.encode(project.id)}/${if (topic.kind == MapKind.PROJECT) "project" else Uri.encode(topic.id)}")
        },
        onOpenFlashcards = { topic ->
            navController.navigate(com.virlin.app.ui.notes.flashcardsRoute(
                when (topic.kind) {
                    MapKind.PROJECT -> "project"
                    MapKind.WORKSTREAM -> "workstream"
                    MapKind.TASK -> "task"
                }, topic.id))
        },
        onAddContainer = { topic ->
            if (topic.kind == MapKind.PROJECT) choosingProjectBranch = topic
            else if (topic.kind == MapKind.WORKSTREAM) creatingUnder = topic to false
        },
        onAddChildTask = { addingChildTo = it },
        // Add: the palette itself writes nothing. Each choice lands here and runs exactly one
        // real flow, after its own confirmation step.
        onAddChoice = { topic, kind -> addChoice = topic to kind },
        onInvalidDrop = { sourceId, targetId ->
            scope.launch { snackbar.currentSnackbarData?.dismiss() }
            refused = refusalFor(sourceId, targetId)
        },
        structureBar = {
            MapStructureBar(
                selected = selectedNode,
                affectedCount = selectedNode?.let { branchSize(it.id) } ?: 0,
                clipboard = clipboard,
                organizing = structureMode,
                exportOptions = exportOptions,
                // The floating toolbar owns Open Task, while Organize keeps Move.
                taskToolbarPresent = selectedNode?.kind == MapKind.TASK,
                onOpen = { selectedNode?.let(::openTopic) },
                onEdit = {
                    val topic = selectedNode
                    when (topic?.kind) {
                        // A task's title is edited here through the canonical updateTask; every
                        // other field lives on its own screen, which Open reaches.
                        MapKind.TASK -> renaming = topic
                        MapKind.PROJECT -> renaming = topic
                        // There is no workstream rename in VirlinActions, so editing one means
                        // its own screen rather than a map-only title.
                        MapKind.WORKSTREAM -> navController.navigate(workStreamDetail(topic.id))
                        null -> Unit
                    }
                },
                onAddBranch = {
                    val topic = selectedNode?.let { selected -> topics.firstOrNull { it.id == selected.id } }
                    when (topic?.kind) {
                        MapKind.PROJECT -> choosingProjectBranch = topic
                        MapKind.WORKSTREAM -> creatingUnder = topic to false
                        MapKind.TASK -> addingChildTo = topic
                        null -> problem = "This branch is no longer available."
                    }
                },
                onMove = { intent = StructureIntent.MOVE },
                onCopy = { clipboard = selectedNode; selectedNode = null },
                onDuplicate = { selectedNode?.takeIf { it.kind == MapKind.TASK }?.let { duplicating = it } },
                onPaste = {
                    val source = clipboard
                    val into = selectedNode
                    if (source != null && into != null) {
                        val destination = destinationsFor(nodes, titles, source.id, project.title)
                            .firstOrNull { it.node.id == into.id }
                        if (destination == null) {
                            refused = "A copy cannot go there."
                        } else scope.launch {
                            apply(source.id, destination,
                                com.virlin.app.domain.structure.PlacementOperation.COPY)
                            clipboard = null
                        }
                    }
                },
                resizing = resizeNodeId == selectedNode?.id,
                onToggleResize = {
                    resizeNodeId = selectedNode?.id?.takeUnless { it == resizeNodeId }
                },
                onDelete = {
                    deletingNode = selectedNode
                    deletionError = null
                },
                canUndo = historyRevision >= 0 && editHistory.canUndo && !historyBusy,
                canRedo = historyRevision >= 0 && editHistory.canRedo && !historyBusy,
                onUndo = { scope.launch { travelHistory(true) } },
                onRedo = { scope.launch { travelHistory(false) } },
                colorPickerOpen = colorPickerNodeId == selectedNode?.id,
                selectedBoxColor = selectedNode?.id?.let {
                    (latestHistoryAppearance ?: appearance).nodeColors[it]
                },
                onToggleColorPicker = {
                    val id = selectedNode?.id
                    colorPickerNodeId = id?.takeUnless { it == colorPickerNodeId }
                },
                onChooseBoxColor = { color ->
                    selectedNode?.id?.let { id ->
                        saveMapAppearance(toggleBoxColor(latestHistoryAppearance ?: appearance,
                            id, color))
                    }
                },
                onClearBoxColor = {
                    selectedNode?.id?.let { id ->
                        saveMapAppearance(clearBoxColor(latestHistoryAppearance ?: appearance, id))
                    }
                },
                onSetBoxColor = { color ->
                    selectedNode?.id?.let { id ->
                        saveMapAppearance(setBoxColor(latestHistoryAppearance ?: appearance, id, color))
                    }
                },
                selectedBoxHidden = selectedNode?.id in (latestHistoryAppearance ?: appearance).hiddenNodeIds,
                hasHiddenBoxes = (latestHistoryAppearance ?: appearance).hiddenNodeIds.isNotEmpty(),
                showHidden = showHidden,
                onToggleHideBox = {
                    selectedNode?.takeIf { it.kind != MapKind.PROJECT }?.let { topic ->
                        val currentAppearance = latestHistoryAppearance ?: appearance
                        val hidden = currentAppearance.hiddenNodeIds
                        val next = if (topic.id in hidden) hidden - topic.id else hidden + topic.id
                        saveMapAppearance(currentAppearance.copy(hiddenNodeIds = next))
                        if (topic.id in next && !showHidden) selectedNode = null
                    }
                },
                onToggleShowHidden = { showHidden = !showHidden },
                onClear = { selectedNode = null; clipboard = null; resizeNodeId = null },
            )
        },
    )

    previewHost.editing?.let { ownerId ->
        val draft = previewHost.draft
        val topic = topics.firstOrNull { it.id == ownerId }
        if (draft != null && topic != null) {
            com.virlin.app.ui.map.preview.MapNodePreviewPopup(
                nodeTitle = topic.title,
                draft = draft,
                savingName = previewNameSaving,
                nameLabel = if (topic.kind == MapKind.PROJECT) "Project name" else "Task name",
                onDraftChange = { previewHost.draft = it },
                onPickImage = { replacingImage = false; previewPicker.launch(arrayOf("image/*")) },
                onReplaceImage = { replacingImage = true; previewPicker.launch(arrayOf("image/*")) },
                onRequestClear = { previewHost.confirmingClear = true },
                onCancel = { previewHost.cancelEditing(previewContext) },
                onSave = { editedName ->
                    if (!previewNameSaving) {
                        previewNameSaving = true
                        scope.launch {
                        if (editedName != topic.title) {
                            val result = renameNode(topic.kind, topic.id, editedName)
                            if (result !is ActionResult.Success) {
                                previewNameSaving = false
                                snackbar.showSnackbar(editRefusal(result))
                                return@launch
                            }
                            editHistory.record(MapEdit.Rename(topic.kind, topic.id, topic.title, editedName))
                            historyChanged()
                        }
                        previewHost.save(previewContext) { error ->
                            previewNameSaving = false
                            if (error != null) scope.launch { snackbar.showSnackbar(error) }
                        }
                        }
                    }
                },
                imageLoader = { image, modifier ->
                    com.virlin.app.ui.map.preview.MapPreviewImageView(image, modifier)
                },
            )
        }
        if (previewHost.confirmingClear) {
            com.virlin.app.ui.map.preview.ClearPreviewDialog(
                onConfirm = {
                    previewHost.draft = previewHost.draft?.cleared()
                    previewHost.confirmingClear = false
                },
                onDismiss = { previewHost.confirmingClear = false },
            )
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(snackbar, Modifier.padding(bottom = 96.dp))
    }

    intent?.let { pending ->
        val source = selectedNode
        if (source == null) { intent = null; return@let }
        val available = destinationsFor(nodes, titles, source.id, project.title)
        val choose: (MapDestination) -> Unit = { destination ->
            intent = null
            scope.launch {
                apply(source.id, destination,
                    if (pending == StructureIntent.MOVE)
                        com.virlin.app.domain.structure.PlacementOperation.MOVE
                    else com.virlin.app.domain.structure.PlacementOperation.COPY)
            }
        }
        if (pending == StructureIntent.MOVE) {
            MapMoveDestinationSheet(source, branchSize(source.id), project.title,
                nodes, titles, available, onDismiss = { intent = null }, onChoose = choose)
        } else {
            MapDestinationSheet(pending, source, branchSize(source.id), available,
                onDismiss = { intent = null }, onChoose = choose)
        }
    }

    renaming?.let { topic ->
        MapRenameDialog(
            current = topic.title,
            label = if (topic.kind == MapKind.PROJECT) "Project name" else "Task name",
            onDismiss = { renaming = null },
            onSave = { title ->
                renaming = null
                scope.launch {
                    // Workstreams are renamed on their own screen; this dialog edits tasks and the project.
                    val kind = if (topic.kind == MapKind.PROJECT) MapKind.PROJECT else MapKind.TASK
                    val result = renameNode(kind, topic.id, title)
                    if (result is ActionResult.Success) {
                        if (title != topic.title) {
                            editHistory.record(MapEdit.Rename(kind, topic.id, topic.title, title))
                            historyChanged()
                        }
                        selectedNode = null
                    }
                    else notice = "Can't rename this" to editRefusal(result)
                }
            }
        )
    }

    refused?.let { reason ->
        PlacementRefusedDialog(reason) { refused = null }
    }

    choosingProjectBranch?.let { owner ->
        AlertDialog(
            onDismissRequest = { choosingProjectBranch = null },
            title = { Text("Add a branch to ${owner.title}") },
            text = {
                androidx.compose.foundation.layout.Column {
                    TextButton(onClick = {
                        choosingProjectBranch = null
                        creatingUnder = owner to true
                    }) { Text("Workstream") }
                    TextButton(onClick = {
                        choosingProjectBranch = null
                        creatingUnder = owner to false
                    }) { Text("Task") }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingProjectBranch = null }) { Text("Cancel") }
            },
        )
    }

    creatingUnder?.let { (owner, workstream) ->
        if (workstream) com.virlin.app.ui.hierarchy.BulkCreationDialog(
            "New workstream in ${owner.title}", "Workstream name", project.id,
            onDismiss = { creatingUnder = null }, onSingle = { name ->
                creatingUnder = null
                scope.launch {
                    val result = VirlinGraph.actions.createWorkStream(com.virlin.app.domain.action.CreateWorkStream(name, project.id))
                    if (result !is ActionResult.Success) problem = editRefusal(result)
                }
            }) else
        com.virlin.app.ui.hierarchy.BulkCreationDialog(
            title = owner.title, placeholder = "Task name", projectId = project.id,
            taskDestination = com.virlin.app.domain.action.CreateTask("",
                projectId = project.id.takeIf { owner.kind == MapKind.PROJECT },
                workStreamId = owner.id.takeIf { owner.kind == MapKind.WORKSTREAM }),
            onDismiss = { creatingUnder = null },
            onSingle = { name ->
                creatingUnder = null
                scope.launch {
                    val result = if (workstream) {
                        VirlinGraph.actions.createWorkStream(com.virlin.app.domain.action.CreateWorkStream(
                            title = name, projectId = project.id))
                    } else {
                        VirlinGraph.actions.createTask(com.virlin.app.domain.action.CreateTask(
                            title = name,
                            projectId = if (owner.kind == MapKind.PROJECT) project.id else null,
                            workStreamId = owner.id.takeIf { owner.kind == MapKind.WORKSTREAM }))
                    }
                    if (result !is ActionResult.Success) problem = editRefusal(result)
                }
            },
        )
    }

    choosingContentOwner?.let { owner ->
        val eligible = topics.filter { topic ->
            topic.kind == MapKind.TASK && (owner.kind == MapKind.PROJECT ||
                tasks.firstOrNull { it.id == topic.id }?.workStreamId == owner.id)
        }
        AlertDialog(
            onDismissRequest = { choosingContentOwner = null },
            title = { Text("Choose a task in ${owner.title}") },
            text = {
                androidx.compose.foundation.layout.Column(Modifier
                    .then(Modifier.heightIn(max = 360.dp))
                    .verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    if (eligible.isEmpty()) Text("Create a task here first. Content is saved against a task.")
                    eligible.forEach { task ->
                        TextButton(onClick = {
                            choosingContentOwner = null; containerContentTask = task
                        }) { Text(task.title) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingContentOwner = null }) { Text("Cancel") } },
        )
    }

    containerContentTask?.let { task ->
        com.virlin.app.ui.components.SafeDialog(onDismissRequest = { containerContentTask = null }) {
            MapAddPalette(task.title, dialogMode = true, onDismiss = { containerContentTask = null }, onChoose = { kind ->
                containerContentTask = null
                // Re-resolve before routing: deleted owners must never become orphan documents.
                val live = topics.firstOrNull { it.id == task.id && it.kind == MapKind.TASK }
                if (live != null) addChoice = live to kind else problem = "This task is no longer available."
            })
        }
    }

    addChoice?.let { (topic, kind) ->
        if (topic.kind != MapKind.TASK) {
            addChoice = null
            val live = topics.firstOrNull { it.id == topic.id && it.kind == topic.kind }
            if (live == null) problem = "This branch is no longer available."
            else if (topic.kind == MapKind.PROJECT) {
                val route = if (kind == MapAddKind.AUDIO)
                    "voice_editor/new/project/${Uri.encode(project.id)}"
                else com.virlin.app.ui.hierarchy.projectKnowledgeEditorRoute(kind, project.id)
                navController.navigate(route)
            } else {
                val route = runCatching { com.virlin.app.ui.hierarchy.workstreamKnowledgeEditorRoute(kind, topic.id) }.getOrNull()
                if (route == null) problem = "That option is not available for a workstream."
                else navController.navigate(route)
            }
            return@let
        }
        when (kind) {
            // A To-do opens the task's own step list as a page; it never creates a task.
            MapAddKind.TODO -> {
                addChoice = null
                scope.launch { com.virlin.app.domain.action.TaskPageActions(VirlinGraph.repository, VirlinGraph.clock, VirlinGraph.ids).ensure(topic.id, com.virlin.app.domain.model.TaskPageTypeKeys.TODO, topic.id) }
                navController.navigate(com.virlin.app.ui.todo.taskTodo(topic.id))
            }
            // The third palette option is the task-attached Prompt workspace.
            MapAddKind.TASK -> {
                addChoice = null
                navController.navigate(com.virlin.app.ui.prompt.promptEditorForTask(topic.id))
            }
            // Link stays a full-page Capture workspace. It is attached only to the project;
            // nothing is rendered into or connected to this map canvas.
            MapAddKind.LINK -> {
                addChoice = null
                navController.navigate(com.virlin.app.ui.link.linkEditorForTask(topic.id))
            }
            // A Note opens the full-page Notes workspace. Its document is self-contained: the
            // task id only namespaces the key and titles the header, and no map node is created.
            // Every Add → Note starts a new note on this task; earlier ones stay on its Page.
            MapAddKind.NOTE -> {
                addChoice = null
                scope.launch {
                    val note = runCatching {
                        com.virlin.app.domain.action.TaskPageActions(VirlinGraph.repository, VirlinGraph.clock, VirlinGraph.ids).newNote(topic.id)
                    }.getOrNull()
                    if (note == null) problem = "This task is no longer available."
                    else navController.navigate(com.virlin.app.ui.notes.notesRoute(note.ownerKey, note.title))
                }
            }
            // Audio v1 = a recorded voice note owned by this task. It reuses the existing Capture
            // Voice workspace unchanged; only the task context is new. No map node is created.
            MapAddKind.AUDIO -> {
                addChoice = null
                navController.navigate(com.virlin.app.ui.voice.voiceEditorForTask(topic.id))
            }
            MapAddKind.PDF -> {
                addChoice = null
                navController.navigate(com.virlin.app.ui.pdf.pdfWorkspaceForTask(topic.id))
            }
            // Attachment is the task's universal file space. Each imported file becomes its own
            // CaptureItem(FILE) + AttachmentDocument, so no new container entity is introduced.
            MapAddKind.ATTACHMENT -> {
                addChoice = null
                navController.navigate(com.virlin.app.ui.attachment.attachmentWorkspaceForTask(topic.id))
            }
            MapAddKind.IMAGE -> {
                addChoice = null
                navController.navigate(com.virlin.app.ui.image.imageWorkspaceForTask(topic.id))
            }
            // The palette does not let the remaining kinds be chosen; belt-and-braces case.
            else -> {
                addChoice = null
                notice = kind.label + " is not available yet" to
                    "This build has nowhere to store a " + kind.label.lowercase() +
                    " against a task, so nothing was created."
            }
        }
    }

    addingChildTo?.let { parent ->
        com.virlin.app.ui.hierarchy.BulkCreationDialog(
            title = parent.title, placeholder = "Subtask name", projectId = project.id,
            taskDestination = com.virlin.app.domain.action.CreateTask("", parentTaskId = parent.id),
            onDismiss = { addingChildTo = null },
            onSingle = { title ->
                addingChildTo = null
                scope.launch {
                    // addSubtask is THE canonical child creation: it inherits the parent's
                    // project and workstream and appends to the sibling group by the domain's
                    // own rules, so the map never writes an ownership field itself.
                    val parentWasPaused = tasks.firstOrNull { it.id == parent.id }?.execution?.state ==
                        com.virlin.app.domain.model.WorkStreamState.PAUSED
                    when (val result = VirlinGraph.actions.addSubtask(parent.id, title)) {
                        is ActionResult.Success -> {
                            // Stay on the parent so several children can be added in a row.
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(
                                "Added \"" + title + "\" under " + parent.title +
                                    if (parentWasPaused) ". Its paused timer ended; recorded time is kept." else "",
                                withDismissAction = true,
                            )
                        }
                        else -> notice = "Can't add a subtask" to editRefusal(result)
                    }
                }
            }
        )
    }

    duplicating?.let { topic ->
        MapConfirmDialog(
            title = "Duplicate task branch?",
            message = "A copy of this task and its subtasks will be placed beside the original.",
            confirm = "Duplicate",
            onDismiss = { duplicating = null },
            onConfirm = {
                duplicating = null
                scope.launch {
                    when (val result = VirlinGraph.actions.duplicateTask(topic.id)) {
                        is ActionResult.Success -> {
                            editHistory.dropMoves()
                            historyChanged()
                            selectedNode = null
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar("Duplicated " + topic.title, withDismissAction = true)
                        }
                        else -> notice = "Can't duplicate this branch" to editRefusal(result)
                    }
                }
            },
        )
    }

    deletingNode?.let { topic ->
        if (topic.kind == MapKind.PROJECT) {
            com.virlin.app.ui.hierarchy.DeleteProjectDialog(project, deletingProjectBusy,
                deletionError, onDismiss = { if (!deletingProjectBusy) deletingNode = null },
                onDelete = {
                    if (!deletingProjectBusy) {
                        deletingProjectBusy = true
                        VirlinGraph.deleteProject(project.id) { result ->
                            deletingProjectBusy = false
                            if (result is ActionResult.Success ||
                                repository.projects.value.none { it.id == project.id }) {
                                editHistory.clear()
                                MapEditHistories.forget(project.id)
                                historyChanged()
                                if (result !is ActionResult.Success) Toast.makeText(context,
                                    "Project removed. Remaining cleanup is queued for retry.",
                                    Toast.LENGTH_LONG).show()
                                deletingNode = null
                                selectedNode = null
                                resizeNodeId = null
                                clipboard = null
                                navController.navigate("streams") {
                                    popUpTo("streams") { inclusive = true }
                                    launchSingleTop = true
                                }
                            } else deletionError = editRefusal(result)
                        }
                    }
                })
        } else {
            com.virlin.app.ui.hierarchy.HierarchyDeletionHost(
                com.virlin.app.ui.hierarchy.DeletionTarget(topic.id, topic.title,
                    if (topic.kind == MapKind.WORKSTREAM) "workstream" else "task"),
                onDismiss = { deletingNode = null },
                onRemoved = {
                    editHistory.dropMoves()
                    historyChanged()
                    deletingNode = null
                    selectedNode = null
                    resizeNodeId = null
                    clipboard = null
                })
        }
    }

    notice?.let { (title, message) ->
        MapNoticeDialog(title, message) { notice = null }
    }

    preview?.let { snapshot ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(snapshot.projectTitle) },
            text = {
                Text(
                    "This snapshot has ${snapshot.topics.size} nodes and uses the " +
                        "${snapshot.appearance.layout.label} layout. It is a file, not live work — " +
                        "Virlin will not change any project, workstream or task from it."
                )
            },
            confirmButton = { TextButton(onClick = { preview = null }) { Text("Close") } }
        )
    }

    problem?.let { message ->
        AlertDialog(
            onDismissRequest = { problem = null },
            title = { Text("That did not work") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { problem = null }) { Text("Close") } }
        )
    }
}

private fun String.fileSafe() = filter { it.isLetterOrDigit() || it == ' ' || it == '-' }
    .trim().ifBlank { "Virlin project" }


/** The domain's reason an edit was refused, in the user's language. */
private fun editRefusal(result: ActionResult<*>): String = when (
    (result as? ActionResult.Rejected)?.reason
) {
    // The app's own rule: a finished task is closed, and closing is one-way here.
    DomainError.TaskAlreadyClosed ->
        "This task is already complete, and a completed task cannot be renamed."
    DomainError.EmptyTitle -> "A name cannot be empty."
    DomainError.ProjectAlreadyDone -> "This project is closed, so it cannot be renamed."
    else -> "That name could not be saved."
}
