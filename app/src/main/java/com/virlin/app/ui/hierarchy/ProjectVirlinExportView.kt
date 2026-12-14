package com.virlin.app.ui.hierarchy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.TextSnippet
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virlin.app.data.project.VirlinLibraryFolder
import com.virlin.app.data.project.VirlinProjectFile
import com.virlin.app.data.project.VirlinSavedCopy
import com.virlin.app.data.project.VirlinTiming
import com.virlin.app.ui.theme.VirlinColors
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val ExportBorder = Color(0xFFDDE6E1)
private val ExportHairline = Color(0xFFEDF1EF)

internal enum class VirlinExportPhase {
    Idle, Preparing, AwaitingLocation, Writing, Success,
}

/** What the file will hold, counted from the live project before anything is written. */
internal data class VirlinExportPreview(
    val streams: Int, val tasks: Int, val steps: Int, val notes: Int, val pageBlocks: Int,
    val captures: Int, val flashcards: Int, val mapPreviews: Int,
    val mediaFiles: Int, val mediaBytes: Long, val missing: Int,
)

private fun plural(count: Int, noun: String) = "$count $noun${if (count == 1) "" else "s"}"

@Composable
internal fun ProjectVirlinExportView(
    preview: VirlinExportPreview?,
    timing: VirlinTiming,
    onTiming: (VirlinTiming) -> Unit,
    enabled: Boolean,
    phase: VirlinExportPhase,
    statusText: String?,
    library: VirlinLibraryFolder?,
    saved: VirlinSavedCopy?,
    justSaved: Boolean,
    onChooseLibrary: () -> Unit,
    onChangeLibrary: () -> Unit,
    onUpdateSaved: () -> Unit,
    onSaveAs: () -> Unit,
    accent: Color,
) {
    val context = LocalContext.current
    fun size(bytes: Long) = android.text.format.Formatter.formatFileSize(context, bytes)
    val text = VirlinColors.TextPrimary
    val muted = VirlinColors.TextSecondary
    val working = phase != VirlinExportPhase.Idle && phase != VirlinExportPhase.Success
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(20.dp))
                .border(1.dp, ExportBorder, RoundedCornerShape(20.dp)).padding(18.dp).testTag("virlin_export_card")
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).background(accent.copy(alpha = .12f), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Inventory2, null, tint = accent, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Virlin project package", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = text)
                    Text("Compressed .${VirlinProjectFile.EXTENSION} · opens only in Virlin", fontSize = 12.5.sp, color = muted)
                }
                Text(".${VirlinProjectFile.EXTENSION}", Modifier.background(accent.copy(alpha = .10f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp), color = accent, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
            Spacer(Modifier.padding(top = 10.dp))
            Text("A single compressed package with this project's work, notes, Pages, mind map, timing and every media file. " +
                "Import it later in Virlin to continue — keep time as recorded, or start time from zero.",
                fontSize = 13.sp, color = muted, lineHeight = 18.sp)
        }

        LibraryLocationCard(library, enabled && !working, onChooseLibrary, onChangeLibrary, accent, text, muted)
        SavedLocationCard(saved, justSaved, accent, text, muted)

        Text("WHAT GOES IN", Modifier.padding(start = 4.dp, top = 4.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = muted)
        Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).border(1.dp, ExportBorder, RoundedCornerShape(16.dp))) {
            val rows = listOf(
                Triple(Icons.Outlined.AccountTree, "Workstreams, tasks & checklists",
                    preview?.let { "${plural(it.streams, "workstream")} · ${plural(it.tasks, "task")} · ${plural(it.steps, "step")}" }),
                Triple(Icons.Outlined.TextSnippet, "Notes, Pages & captures",
                    preview?.let { "${plural(it.notes, "note")} · ${plural(it.pageBlocks, "Page block")} · ${plural(it.captures, "capture")}" }),
                Triple(Icons.Outlined.Hub, "Mind map", preview?.let { "Layout, colours and ${plural(it.mapPreviews, "node preview")}" }),
                Triple(Icons.Outlined.Style, "Flashcards", preview?.let { "${plural(it.flashcards, "card")} with their review progress" }),
                Triple(Icons.Outlined.PhotoLibrary, "Media, byte for byte",
                    preview?.let { "${plural(it.mediaFiles, "original file")} · ${size(it.mediaBytes)}" }),
                Triple(Icons.Outlined.History, "History & settings",
                    if (timing == VirlinTiming.KEEP) "Activity, focus sessions, time spent and project settings"
                    else "Activity and project settings · time spent starts at zero"),
            )
            rows.forEachIndexed { index, (icon, label, detail) ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 62.dp), color = ExportHairline)
                ExportRow(icon, label, detail ?: "Counting…", accent, text, muted)
            }
        }
        if ((preview?.missing ?: 0) > 0) Text(
            "${plural(preview!!.missing, "file")} this project points to ${if (preview.missing == 1) "is" else "are"} already missing on this device. " +
                "Everything else is exported, and the file lists what was missing.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("virlin_export_missing"))

        Text("TIME SPENT", Modifier.padding(start = 4.dp, top = 4.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = muted)
        TimingOption(VirlinTiming.KEEP, timing, "Keep time exactly",
            "Focus invested, external run time and running clocks stay as they are.", accent, enabled && !working, onTiming)
        TimingOption(VirlinTiming.RESET, timing, "Start time from zero",
            "Work, notes and history stay. Only the time spent is cleared in the file — this project is not changed.", accent, enabled && !working, onTiming)

        ExportStatusBanner(phase, statusText, accent)

        if (saved != null) {
            Button(
                onClick = onUpdateSaved,
                enabled = enabled && !working,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("export_virlin_update"),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = readableOn(accent)),
            ) {
                Icon(Icons.Outlined.SaveAlt, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                Text("Update saved copy", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onSaveAs,
                enabled = enabled && !working,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("export_virlin"),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("Save as… choose a new location", fontWeight = FontWeight.SemiBold)
            }
        } else {
            Button(
                onClick = onSaveAs,
                enabled = enabled && !working,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("export_virlin"),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = readableOn(accent)),
            ) {
                Icon(Icons.Outlined.SaveAlt, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                Text(
                    if (library != null) "Save .${VirlinProjectFile.EXTENSION} package…"
                    else "Choose location & save .${VirlinProjectFile.EXTENSION}",
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text("Android’s file picker shows the exact folder. Virlin remembers that place for this project. " +
            "Nothing in this live project changes. The package may contain private information; keep it somewhere you trust.",
            fontSize = 12.5.sp, color = muted, lineHeight = 17.sp)
    }
}

@Composable
private fun LibraryLocationCard(
    library: VirlinLibraryFolder?,
    enabled: Boolean,
    onChoose: () -> Unit,
    onChange: () -> Unit,
    accent: Color,
    text: Color,
    muted: Color,
) {
    Column(
        Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp))
            .border(1.dp, ExportBorder, RoundedCornerShape(16.dp)).padding(14.dp)
            .testTag("virlin_library_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).background(accent.copy(alpha = .10f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.FolderOpen, null, tint = accent, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Virlin library folder", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = text)
                Text(
                    library?.label ?: "Not chosen yet — pick a folder once; exports can land there by default.",
                    fontSize = 12.sp, color = muted, lineHeight = 16.sp,
                )
            }
        }
        if (library == null) {
            OutlinedButton(onClick = onChoose, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("virlin_choose_library")) {
                Text("Choose library folder")
            }
        } else {
            TextButton(onClick = onChange, enabled = enabled, modifier = Modifier.testTag("virlin_change_library")) {
                Text("Change folder", color = accent)
            }
        }
    }
}

@Composable
private fun SavedLocationCard(
    saved: VirlinSavedCopy?,
    justSaved: Boolean,
    accent: Color,
    text: Color,
    muted: Color,
) {
    AnimatedVisibility(
        visible = saved != null,
        enter = fadeIn(tween(220)) + expandVertically(tween(260, easing = FastOutSlowInEasing)),
        exit = fadeOut() + shrinkVertically(),
    ) {
        val copy = saved ?: return@AnimatedVisibility
        val pulse = rememberInfiniteTransition(label = "savedPulse")
        val liveGlow by pulse.animateFloat(
            0.08f, 0.18f,
            infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "glow",
        )
        val fillAlpha = if (justSaved) liveGlow else 0.06f
        val pop by animateFloatAsState(
            if (justSaved) 1.04f else 1f,
            tween(280, easing = FastOutSlowInEasing),
            label = "pop",
        )
        val whenSaved = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
            .withZone(ZoneId.systemDefault())
            .format(copy.savedAt)
        Column(
            Modifier.fillMaxWidth().scale(pop)
                .background(accent.copy(alpha = fillAlpha), RoundedCornerShape(16.dp))
                .border(1.5.dp, accent.copy(alpha = if (justSaved) 0.55f else 0.28f), RoundedCornerShape(16.dp))
                .padding(14.dp).testTag("virlin_saved_location"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.CheckCircle, null, tint = accent,
                    modifier = Modifier.size(22.dp).graphicsLayer {
                        if (justSaved) {
                            scaleX = pop; scaleY = pop
                        }
                    },
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (justSaved) "Saved here" else "Already saved",
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, color = accent,
                )
            }
            Text(copy.locationLabel, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = text,
                modifier = Modifier.testTag("virlin_saved_path"))
            Text("${copy.displayName} · $whenSaved · ${if (copy.timing == VirlinTiming.KEEP) "time kept" else "time from zero"}",
                fontSize = 12.sp, color = muted)
        }
    }
}

@Composable
private fun ExportStatusBanner(phase: VirlinExportPhase, statusText: String?, accent: Color) {
    val visible = phase != VirlinExportPhase.Idle || !statusText.isNullOrBlank()
    AnimatedVisibility(visible = visible, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Row(
            Modifier.fillMaxWidth().background(accent.copy(alpha = .08f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp).testTag("virlin_export_status"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (phase == VirlinExportPhase.Preparing || phase == VirlinExportPhase.Writing || phase == VirlinExportPhase.AwaitingLocation) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = accent)
            } else if (phase == VirlinExportPhase.Success) {
                Icon(Icons.Outlined.CheckCircle, null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Text(
                statusText ?: when (phase) {
                    VirlinExportPhase.Preparing -> "Preparing the Virlin package…"
                    VirlinExportPhase.AwaitingLocation -> "Pick the exact folder and file name in the system saver…"
                    VirlinExportPhase.Writing -> "Writing and verifying the saved copy…"
                    VirlinExportPhase.Success -> "Saved and verified."
                    VirlinExportPhase.Idle -> ""
                },
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = accent,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ExportRow(icon: ImageVector, label: String, detail: String, accent: Color, text: Color, muted: Color) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp).semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(accent.copy(alpha = .10f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = text)
            Text(detail, fontSize = 11.5.sp, color = muted)
        }
    }
}

@Composable
private fun TimingOption(value: VirlinTiming, selected: VirlinTiming, title: String, description: String,
                         accent: Color, enabled: Boolean, onTiming: (VirlinTiming) -> Unit) {
    val on = value == selected
    Row(
        Modifier.fillMaxWidth().background(if (on) accent.copy(alpha = .06f) else Color.White, RoundedCornerShape(16.dp))
            .border(if (on) 1.5.dp else 1.dp, if (on) accent else ExportBorder, RoundedCornerShape(16.dp))
            .selectable(on, enabled = enabled, role = Role.RadioButton) { onTiming(value) }
            .padding(horizontal = 8.dp, vertical = 10.dp).testTag("virlin_timing_${value.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(on, onClick = null, enabled = enabled, colors = RadioButtonDefaults.colors(selectedColor = accent))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f).padding(end = 6.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = VirlinColors.TextPrimary)
            Text(description, fontSize = 12.sp, color = VirlinColors.TextSecondary, lineHeight = 16.sp)
        }
    }
}
