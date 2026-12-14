package com.virlin.app.ui.hierarchy

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.virlin.app.domain.VirlinGraph
import com.virlin.app.domain.action.*
import com.virlin.app.ui.theme.LocalNowAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** V1: project directory -> projects; selected project -> workstreams. */
@Composable
internal fun BulkCreationDialog(title: String, placeholder: String, projectId: String?,
    onDismiss: () -> Unit, onSingle: (String) -> Unit,
    taskDestination: CreateTask? = null, startBulk: Boolean = false, embedded: Boolean = false,
    onBusyChanged: (Boolean) -> Unit = {}) {
    HideProjectOrb()
    var bulk by rememberSaveable { mutableStateOf(startBulk) }
    // Never rememberSaveable large JSON — SavedState / TextField of 100k+ chars freezes the UI.
    var sourceText by remember { mutableStateOf("") }
    var pasteDraft by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var loadedFileName by rememberSaveable { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<List<String>?>(null) }
    var help by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var parsing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val storedPalette = rememberProjectPalette(projectId)
    val palette = if (embedded) LocalProjectPalette.current ?: storedPalette else storedPalette
    val itemType = if (taskDestination != null) {
        if (taskDestination.parentTaskId != null) "subtasks" else "tasks"
    } else if (projectId == null) "projects" else "workstreams"
    // Projects: the second mode imports a .virlin project file instead of bulk names.
    val projectImport = projectId == null && taskDestination == null && !embedded
    // Nested version-2 trees: one paste can create workstreams → tasks → subtasks (and deeper).
    val formatExample = BulkHierarchy.example
    val aiPrompt = remember(itemType) { BulkHierarchy.prompt(itemType) }
    val largeSource = sourceText.length > BulkHierarchy.PASTE_EDITOR_SOFT_LIMIT
    fun clearBulkSource() {
        sourceText = ""; pasteDraft = ""; loadedFileName = null; preview = null
    }
    fun runPreview(raw: String) {
        if (raw.isBlank() || parsing || busy) return
        scope.launch {
            parsing = true; error = null; onBusyChanged(true)
            val result = withContext(Dispatchers.Default) {
                runCatching { BulkHierarchy.previewLines(raw, itemType) }
            }
            result.onSuccess { preview = it; sourceText = raw }
                .onFailure { error = it.message ?: "Invalid JSON."; preview = null }
            parsing = false; onBusyChanged(false)
        }
    }
    // Top-level Add Project only: app theme accent. Inside a project, keep that project's palette.
    val theme = LocalNowAccent.current
    val accent = if (projectId == null) theme.ink
        else palette?.let { it.chrome() } ?: Color(0xFF8B671C)
    val wash = if (projectId == null) theme.lightest
        else palette?.let {
            if (it.isLight) Color(it.tertiary) else lerp(Color.White, Color(it.main), .14f)
        } ?: Color(0xFFFAEDCD)
    // Use the configured main color for filled actions, with contrast-safe text.
    // Secondary ink and a main-color wash keep the smaller controls readable.
    val actionColor = when {
        projectId == null -> theme.deepest
        palette != null -> palette.chrome()
        else -> accent
    }
    val actionInk = if (projectId == null) theme.onAccent else readableOn(actionColor)
    val ink = palette?.let { Color(it.text) } ?: Color(0xFF263247)
    val muted = palette?.let { Color(it.muted) } ?: Color(0xFF647089)
    val line = Color(0xFFE0E4EB)
    val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent,
        unfocusedBorderColor = if (embedded) Color.Transparent else line, focusedTextColor = ink, unfocusedTextColor = ink,
        cursorColor = accent, focusedContainerColor = if (embedded) Color(0xFFF3F4F5) else Color.White,
        unfocusedContainerColor = if (embedded) Color(0xFFF3F4F5) else Color.White)
    val dialogScheme = remember(accent, wash) { lightColorScheme(primary = accent,
        surface = Color.White, onSurface = ink, onSurfaceVariant = muted,
        primaryContainer = wash, onPrimary = readableOn(accent)) }
    val content: @Composable () -> Unit = {
            Surface(modifier = if (embedded) Modifier else Modifier.fillMaxWidth().heightIn(max = 560.dp)
                .testTag("bulk_creation_dialog"),
                shape = RoundedCornerShape(24.dp), color = Color.White) {
                Column(if (embedded) Modifier else Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!embedded) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = wash, shape = RoundedCornerShape(50)) {
                            Icon(Icons.Outlined.Add, null, tint = accent, modifier = Modifier.padding(8.dp).size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (projectImport && bulk) "Import project" else "Add ${if (bulk) itemType else itemType.removeSuffix("s")}",
                                fontSize = 15.sp, fontWeight = FontWeight.Normal, color = ink)
                            Text(if (taskDestination != null) "In $title" else if (projectId == null) "In Projects" else "In ${title.substringAfter(" in ", title)}",
                                fontSize = 12.sp, color = muted)
                        }
                        IconButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) {
                            Icon(Icons.Outlined.Close, "Close creation popup", tint = muted, modifier = Modifier.size(20.dp))
                        }
                    }
                    Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFFF5F6F9), border = BorderStroke(1.dp, line)) {
                        Row(Modifier.fillMaxWidth().padding(2.dp)) {
                            (if (projectImport) listOf(false to "New", true to "Import") else listOf(false to "Single", true to "Bulk")).forEach { (mode, label) ->
                                Surface(onClick = {
                                    if (!busy && !parsing) {
                                        bulk = mode; preview = null; error = null
                                        if (!mode) clearBulkSource()
                                    }
                                },
                                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp),
                                    color = if (bulk == mode) wash else Color.Transparent) {
                                    Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                                        Text(label, fontSize = 13.sp, color = if (bulk == mode) accent else muted)
                                    }
                                }
                            }
                        }
                    }
                    }
                    if (projectImport && bulk) ProjectVirlinImportPane(accent, wash, ink, muted, line, actionColor, actionInk,
                        fieldColors, busy, onBusyChanged = { busy = it; onBusyChanged(it) }, onDismiss = onDismiss)
                    else {
                    // The form alone scrolls; actions stay attached to the card above the IME.
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .testTag("bulk_creation_form"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!bulk) {
                        Text(placeholder, fontSize = 12.sp, color = muted)
                        OutlinedTextField(name, { name = it }, placeholder = { Text("Enter a name", fontSize = 14.sp) },
                            singleLine = true, shape = RoundedCornerShape(12.dp), colors = fieldColors,
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp), modifier = Modifier.fillMaxWidth())
                    }
                    else if (preview == null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Import hierarchy", Modifier.weight(1f), fontSize = 12.sp, color = muted)
                            IconButton(onClick = { help = true }, enabled = !busy && !parsing,
                                modifier = Modifier.semantics { contentDescription = "Import format and AI prompt" }) {
                                Icon(Icons.Outlined.Info, null, tint = muted, modifier = Modifier.size(20.dp))
                            }
                        }
                        BulkJsonFileChooser(
                            accent = accent, wash = wash, ink = ink, muted = muted,
                            enabled = !busy && !parsing, loadedName = loadedFileName,
                            onLoaded = { loaded ->
                                loadedFileName = loaded.displayName
                                pasteDraft = ""
                                runPreview(loaded.text)
                            },
                            onError = { error = it; preview = null },
                        )
                        Text("or paste a smaller JSON snippet", fontSize = 12.sp, color = muted)
                        if (largeSource && loadedFileName != null) {
                            Text(
                                "Large file kept in memory for import (${sourceText.length} chars). Paste editor stays clear so the UI stays smooth.",
                                fontSize = 12.sp, color = muted,
                            )
                        }
                        OutlinedTextField(
                            pasteDraft,
                            {
                                pasteDraft = it
                                sourceText = it
                                loadedFileName = null
                                error = null
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).testTag("bulk_json_paste"),
                            placeholder = { Text(formatExample, fontSize = 12.sp, color = muted) },
                            shape = RoundedCornerShape(12.dp), colors = fieldColors,
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                            minLines = 4, enabled = !busy && !parsing,
                        )
                        Text("Up to ${BulkHierarchy.MAX_ITEMS} items · prefer Choose JSON file for large trees.", fontSize = 12.sp, color = muted)
                        if (parsing) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), color = accent, strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Building preview…", fontSize = 12.sp, color = muted)
                            }
                        }
                    } else {
                        // Capture this composition's list; never nest LazyColumn inside the form's verticalScroll.
                        val previewItems = preview.orEmpty()
                        Text("Preview", fontSize = 15.sp, color = ink)
                        Text(
                            buildString {
                                append("${previewItems.size} new items · hierarchy shown below")
                                loadedFileName?.let { append(" · from $it") }
                            },
                            fontSize = 12.sp, color = muted,
                        )
                        Surface(shape = RoundedCornerShape(12.dp), color = Color.White, border = BorderStroke(1.dp, line)) {
                            Column(
                                Modifier.fillMaxWidth().heightIn(max = 240.dp)
                                    .verticalScroll(rememberScrollState())
                                    .testTag("bulk_preview_list"),
                            ) {
                                previewItems.forEachIndexed { index, item ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("${index + 1}.", fontSize = 12.sp, color = muted)
                                        Spacer(Modifier.width(10.dp))
                                        Text(item, Modifier.weight(1f), fontSize = 14.sp, color = ink)
                                    }
                                }
                            }
                        }
                        Text(if (taskDestination != null) "Appends at end · Execution: ${taskDestination.executionPreference.name.lowercase()}\nExisting items stay unchanged."
                            else "Creates new items only. Existing items stay unchanged.", fontSize = 12.sp, color = muted)
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                    HorizontalDivider(color = line)
                    Row(Modifier.fillMaxWidth().testTag("bulk_creation_actions"),
                        horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = !busy && !parsing, onClick = {
                            if (preview != null) preview = null else onDismiss()
                        }) { Text(if (preview != null) "Edit input" else "Cancel") }
                        Button(shape = if (embedded) RoundedCornerShape(50) else RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = actionColor, contentColor = actionInk),
                            enabled = !busy && !parsing && (if (bulk) sourceText.isNotBlank() || pasteDraft.isNotBlank() else name.isNotBlank()),
                            onClick = {
                            if (!bulk) { onSingle(name.trim()); onDismiss() }
                            else if (preview == null) {
                                val raw = sourceText.ifBlank { pasteDraft }
                                runPreview(raw)
                            } else scope.launch {
                                busy = true; onBusyChanged(true); error = null
                                val payload = sourceText
                                val result = withContext(Dispatchers.IO) {
                                    if (taskDestination != null) VirlinGraph.actions.bulkCreateTasks(payload, taskDestination)
                                    else VirlinGraph.actions.bulkCreateNames(payload, projectId)
                                }
                                when (result) {
                                    is ActionResult.Success -> onDismiss()
                                    is ActionResult.Failure -> error = result.cause.message ?: "Import failed. Nothing was added."
                                    else -> error = "Import was refused. Nothing was added."
                                }
                                busy = false; onBusyChanged(false)
                            }
                        }) {
                            Text(
                                when {
                                    busy -> "Adding…"
                                    parsing -> "Previewing…"
                                    !bulk -> "Create"
                                    preview == null -> "Preview"
                                    else -> "Add ${preview!!.size} items"
                                }
                            )
                        }
                    }
                    }
                }
            }
    }
    MaterialTheme(colorScheme = dialogScheme) {
        if (embedded) content() else com.virlin.app.ui.components.SafeDialog(
            onDismissRequest = { if (!busy) onDismiss() }, scrollContent = false) { content() }
        if (help) com.virlin.app.ui.components.SafeDialog(onDismissRequest = { help = false }) {
            Surface(shape = RoundedCornerShape(24.dp), color = Color.White) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Import format", Modifier.weight(1f), fontSize = 15.sp, color = ink)
                        IconButton(onClick = { help = false }) { Icon(Icons.Outlined.Close, "Close format help", tint = muted) }
                    }
                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Ask your AI tool to convert your information using this format, then Choose JSON file or paste. File import avoids clipboard character limits.", fontSize = 13.sp, color = muted)
                        Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFFF5F6F9), border = BorderStroke(1.dp, line)) {
                            Text(formatExample, Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = ink)
                        }
                        Text("AI instructions", fontSize = 13.sp, color = ink)
                        Text(aiPrompt, fontSize = 12.sp, lineHeight = 18.sp, color = muted)
                    }
                    HorizontalDivider(color = line)
                    Button(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = actionColor, contentColor = actionInk), onClick = {
                clipboard.setText(AnnotatedString(aiPrompt))
                help = false
                    }) { Text("Copy AI prompt") }
                }
            }
        }
    }
}
