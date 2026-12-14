package com.virlin.app.ui.hierarchy

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virlin.app.data.project.*
import com.virlin.app.domain.VirlinGraph
import com.virlin.app.domain.model.Project
import com.virlin.app.domain.project.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

private enum class StorageSection { MENU, USAGE, EXPORT, DUPLICATE }

/** Keep one in-flight operation alive through configuration changes; never replay a copy. */
internal class ProjectStorageOperations : ViewModel() {
    val busy = mutableStateOf(false)
    val message = mutableStateOf<String?>(null)
    val breakdown = mutableStateOf<ProjectStorageBreakdown?>(null)
    val exportPreview = mutableStateOf<VirlinExportPreview?>(null)
    val exportPhase = mutableStateOf(VirlinExportPhase.Idle)
    val exportStatus = mutableStateOf<String?>(null)
    val justSaved = mutableStateOf(false)
    val library = mutableStateOf<VirlinLibraryFolder?>(null)
    val savedCopy = mutableStateOf<VirlinSavedCopy?>(null)
}

@Composable
internal fun ProjectStorageSettings(project: Project, repository: com.virlin.app.domain.repository.WorkStreamRepository = VirlinGraph.repository) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val operations: ProjectStorageOperations = viewModel(key = "project-storage-${project.id}")
    val scope = operations.viewModelScope
    val tools = remember(context, repository) { ProjectStorageTools(context.applicationContext, repository) }
    var section by rememberSaveable(project.id) { mutableStateOf(StorageSection.MENU) }
    var busy by operations.busy
    var message by operations.message
    var breakdown by operations.breakdown
    var name by rememberSaveable(project.id) { mutableStateOf((project.title.take(53) + " (copy)").take(60)) }
    var mode by rememberSaveable(project.id) { mutableStateOf(ProjectCopyMode.STRUCTURE) }
    var pendingPath by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var pendingSha by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var pendingDone by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var pendingTiming by rememberSaveable(project.id) { mutableStateOf(VirlinTiming.KEEP.name) }
    var timing by rememberSaveable(project.id) { mutableStateOf(VirlinTiming.KEEP) }
    var exportPreview by operations.exportPreview
    var exportPhase by operations.exportPhase
    var exportStatus by operations.exportStatus
    var justSaved by operations.justSaved
    var library by operations.library
    var savedCopy by operations.savedCopy
    val accent = LocalProjectPalette.current?.let { Color(it.secondary) } ?: Color(0xFF087848)
    fun open(value: StorageSection) { section = value; message = null }
    fun refreshLibraryState() {
        library = VirlinLibraryStore.library(appContext)
        savedCopy = VirlinLibraryStore.lastSaved(appContext, project.id)
    }
    LaunchedEffect(project.id) { refreshLibraryState() }
    if (section != StorageSection.MENU) BackHandler {
        if (!busy && exportPhase != VirlinExportPhase.Preparing && exportPhase != VirlinExportPhase.Writing) open(StorageSection.MENU)
    }

    suspend fun finishWrite(uri: Uri, file: File, sha: String, done: String, grantFlags: Int): String {
        exportPhase = VirlinExportPhase.Writing
        exportStatus = "Writing and verifying at the chosen location…"
        val matches = withContext(Dispatchers.IO) {
            val output = requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Cannot write to this location." }
            output.use { out -> file.inputStream().use { it.copyTo(out) } }
            runCatching { context.contentResolver.openInputStream(uri)?.use(VirlinProjectFile::sha256) }.getOrNull()
                ?.let { it == sha }
        }
        val fileName = VirlinLibraryStore.displayName(appContext, uri) ?: VirlinProjectFile.fileName(project.title)
        val label = VirlinLibraryStore.locationLabelFor(appContext, uri, fileName)
        val mode = runCatching { VirlinTiming.valueOf(pendingTiming) }.getOrDefault(timing)
        if (matches != false) {
            VirlinLibraryStore.rememberSaved(
                context = appContext,
                projectId = project.id,
                uri = uri,
                sha256 = sha,
                timing = mode,
                displayName = fileName,
                locationLabel = label,
                grantFlags = grantFlags,
            )
            refreshLibraryState()
            justSaved = true
            exportPhase = VirlinExportPhase.Success
            exportStatus = "Saved at $label"
            scope.launch {
                delay(2200)
                justSaved = false
                if (exportPhase == VirlinExportPhase.Success) {
                    exportPhase = VirlinExportPhase.Idle
                    exportStatus = null
                }
            }
        } else {
            exportPhase = VirlinExportPhase.Idle
            exportStatus = null
        }
        return when (matches) {
            true -> "Saved and verified at $label. $done"
            null -> "Saved at $label. This location could not be read back for a second check. $done"
            false -> "The saved copy does not match the export. Please export again to another location."
        }
    }

    fun clearPending() {
        pendingPath?.let { File(it).delete() }
        pendingPath = null; pendingSha = null; pendingDone = null
    }

    val saveDocument = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = pendingPath?.let(::File)
        val uri = result.data?.data.takeIf { result.resultCode == android.app.Activity.RESULT_OK }
        val sha = pendingSha
        val done = pendingDone.orEmpty()
        val flags = result.data?.flags ?: 0
        if (file != null && sha != null) scope.launch {
            busy = true
            try {
                if (uri != null) {
                    message = finishWrite(uri, file, sha, done, flags)
                } else {
                    exportPhase = VirlinExportPhase.Idle
                    exportStatus = null
                    message = "Export cancelled. Nothing was saved."
                }
            } catch (error: Exception) {
                exportPhase = VirlinExportPhase.Idle
                exportStatus = null
                message = "Could not finish export. A partial file may remain at the chosen location. Please try again."
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { file.delete() }
                pendingPath = null; pendingSha = null; pendingDone = null
                busy = false
            }
        } else {
            clearPending()
            exportPhase = VirlinExportPhase.Idle
            exportStatus = null
            busy = false
        }
    }

    val pickLibrary = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) {
            message = "Library folder not changed."
            return@rememberLauncherForActivityResult
        }
        try {
            VirlinLibraryStore.setLibrary(appContext, uri)
            refreshLibraryState()
            message = "Virlin library set to ${library?.label ?: "chosen folder"}."
        } catch (error: Exception) {
            message = error.message ?: "Could not use that folder."
        }
    }

    suspend fun prepareExport(): VirlinExport {
        exportPhase = VirlinExportPhase.Preparing
        exportStatus = "Preparing the Virlin package (data + media)…"
        message = null
        justSaved = false
        val export = withContext(Dispatchers.IO) { tools.exportVirlin(repository.projectSnapshot(project.id), timing) }
        val summary = export.summary
        pendingPath = export.file.path
        pendingSha = export.sha256
        pendingTiming = timing.name
        pendingDone = "${summary.mediaFiles} original file${if (summary.mediaFiles == 1) "" else "s"} " +
            "(${android.text.format.Formatter.formatFileSize(context, summary.mediaBytes)}) and all project data" +
            (if (summary.timing == VirlinTiming.RESET) ", time spent reset" else ", time kept") + ". " +
            (if (summary.missing.isNotEmpty()) "${summary.missing.size} already-missing file${if (summary.missing.size == 1) " is" else "s are"} listed in it. " else "") +
            "This project is unchanged."
        return export
    }

    fun launchSaveAs() {
        scope.launch {
            busy = true
            try {
                prepareExport()
                exportPhase = VirlinExportPhase.AwaitingLocation
                exportStatus = "System saver opening — pick the exact folder and file name…"
                val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    type = VirlinProjectFile.SAVE_MIME_TYPE
                    putExtra(android.content.Intent.EXTRA_TITLE, VirlinProjectFile.fileName(project.title))
                    addFlags(android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    library?.treeUri?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
                }
                saveDocument.launch(intent)
            } catch (error: Exception) {
                clearPending()
                exportPhase = VirlinExportPhase.Idle
                exportStatus = null
                message = error.message ?: "Could not prepare the export. Nothing was saved."
            } finally {
                // Picker is open; keep phase AwaitingLocation until the result returns.
                busy = false
            }
        }
    }

    fun launchUpdateSaved() {
        val existing = savedCopy
        if (existing == null || !VirlinLibraryStore.canUpdate(appContext, existing)) {
            if (existing != null) message = "The previous location is no longer writable. Choose a new place to save."
            launchSaveAs()
            return
        }
        scope.launch {
            busy = true
            try {
                val export = prepareExport()
                exportPhase = VirlinExportPhase.Writing
                exportStatus = "Updating ${existing.locationLabel}…"
                message = finishWrite(existing.uri, export.file, export.sha256, pendingDone.orEmpty(), 0)
            } catch (error: Exception) {
                exportPhase = VirlinExportPhase.Idle
                exportStatus = null
                message = error.message ?: "Could not update the saved copy. Original file unchanged if write failed."
            } finally {
                clearPending()
                busy = false
            }
        }
    }

    // Live: re-measured on any project change, on return to the screen, and every few seconds
    // while it is open (files such as note pictures change without a repository event).
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var resumes by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                resumes++
                refreshLibraryState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val changes by remember(repository) {
        kotlinx.coroutines.flow.combine(listOf<kotlinx.coroutines.flow.Flow<Any>>(repository.projects, repository.streams,
            repository.tasks, repository.captures, repository.taskPageBlocks, repository.taskSteps,
            repository.tags, repository.tagLinks)) { it.toList() }
    }.collectAsState(initial = null)
    LaunchedEffect(section, project.id, changes, resumes) {
        if (section != StorageSection.EXPORT) return@LaunchedEffect
        try {
            exportPreview = withContext(Dispatchers.IO) {
                val s = repository.projectSnapshot(project.id)
                val b = tools.breakdown(s)
                VirlinExportPreview(s.streams.size, s.tasks.size, s.steps.size, s.richNotes.size + s.notes.size,
                    s.pageBlocks.size, s.captures.size, b.row(ProjectStorageKeys.FLASHCARDS).items, s.previews.size,
                    b.files, b.media, b.missing)
            }
        } catch (error: kotlinx.coroutines.CancellationException) { throw error }
        catch (_: Exception) { }
    }
    LaunchedEffect(section, project.id, changes, resumes) {
        if (section != StorageSection.USAGE) return@LaunchedEffect
        while (true) {
            try { breakdown = withContext(Dispatchers.IO) { tools.breakdown(repository.projectSnapshot(project.id)) } }
            catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Exception) { if (breakdown == null) message = error.message ?: "Could not read storage usage." }
            kotlinx.coroutines.delay(4_000)
        }
    }
    Column(Modifier.fillMaxSize().imePadding().testTag("project_storage_settings")) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (section != StorageSection.MENU) Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { open(StorageSection.MENU) },
                    enabled = !busy && exportPhase != VirlinExportPhase.Preparing && exportPhase != VirlinExportPhase.Writing,
                ) { Text("Back", color = accent) }
                Text(when (section) { StorageSection.USAGE -> "File and media storage"; StorageSection.EXPORT -> "Export project";
                    StorageSection.DUPLICATE -> "Duplicate project"; else -> "" }, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            when (section) {
                StorageSection.MENU -> {
                    StorageOption("File and media storage", "Exact space this project uses, split by kind", !busy) { open(StorageSection.USAGE) }
                    StorageOption(
                        "Export project",
                        if (savedCopy != null) "Package already at ${savedCopy!!.locationLabel}"
                        else "One .${VirlinProjectFile.EXTENSION} package with everything, media included",
                        !busy,
                    ) { open(StorageSection.EXPORT) }
                    StorageOption(
                        "Virlin library folder",
                        library?.label ?: "Choose where portable project packages are kept",
                        !busy,
                    ) { pickLibrary.launch(library?.treeUri) }
                    StorageOption("Duplicate project", "Structure or full content · fresh activity", !busy) { open(StorageSection.DUPLICATE) }
                }
                StorageSection.USAGE -> {
                    val value = breakdown
                    if (value != null) ProjectStorageUsageView(value, accent)
                    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = accent); Text("Measuring…", color = accent)
                    }
                }
                StorageSection.EXPORT -> {
                    ProjectVirlinExportView(
                        preview = exportPreview,
                        timing = timing,
                        onTiming = { timing = it },
                        enabled = !busy && pendingPath == null,
                        phase = exportPhase,
                        statusText = exportStatus,
                        library = library,
                        saved = savedCopy,
                        justSaved = justSaved,
                        onChooseLibrary = { pickLibrary.launch(null) },
                        onChangeLibrary = { pickLibrary.launch(library?.treeUri) },
                        onUpdateSaved = { launchUpdateSaved() },
                        onSaveAs = { launchSaveAs() },
                        accent = accent,
                    )
                }
                StorageSection.DUPLICATE -> {
                    OutlinedTextField(name, { name = it.take(60) }, enabled = !busy, label = { Text("New project name") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("duplicate_project_name"))
                    ProjectCopyMode.entries.forEach { option ->
                        Row(Modifier.fillMaxWidth().background(if (mode == option) accent.copy(alpha = .08f) else Color.White, RoundedCornerShape(16.dp))
                            .clickable(enabled = !busy) { mode = option }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(mode == option, onClick = { mode = option }, enabled = !busy)
                            Column(Modifier.weight(1f)) {
                                Text(if (option == ProjectCopyMode.STRUCTURE) "Structure only" else "Full content", fontWeight = FontWeight.Bold)
                                Text(if (option == ProjectCopyMode.STRUCTURE) "Project, workstreams and task hierarchy" else "Also copy knowledge, notes, checklists, tags, Page content and managed media", fontSize = 12.sp)
                            }
                        }
                    }
                    Text("Both copies preserve execution preferences, ordering and project identity. All work starts fresh: no completion, running timers, history, due dates or reminders. The original stays unchanged; copied media belongs to the new project.", fontSize = 13.sp, color = Color(0xFF526171))
                }
            }
            if (busy && section != StorageSection.EXPORT) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = accent); Text("Working…", color = accent)
            }
            message?.let { Text(it, Modifier.testTag("project_storage_message"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }
        if (section == StorageSection.DUPLICATE) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { open(StorageSection.MENU) }, enabled = !busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
                Button(onClick = {
                    scope.launch {
                        busy = true; message = null
                        try {
                            // Finish independently of navigation; metadata commits atomically.
                            val created = withContext(NonCancellable + Dispatchers.IO) {
                                tools.duplicate(repository.projectSnapshot(project.id), name, mode)
                            }
                            message = "Created ${created.title}. Find it in Projects."; section = StorageSection.MENU
                        } catch (error: Exception) { message = error.message ?: "Could not copy project. Original unchanged." }
                        finally { busy = false }
                    }
                }, enabled = !busy && name.isNotBlank(), modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("confirm_duplicate_project"),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = readableOn(accent))) { Text("Create copy") }
            }
        }
    }
}

@Composable
private fun StorageOption(title: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp))
        .border(1.dp, Color(0xFFDDE6E1), RoundedCornerShape(16.dp)).clickable(enabled = enabled, onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(description, fontSize = 12.sp, color = Color(0xFF526171))
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = Color(0xFF526171))
    }
}
