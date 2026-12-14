package com.virlin.app.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.virlin.app.domain.notedoc.NoteDocBlock
import com.virlin.app.domain.notedoc.NoteIllustrationPaste

/**
 * Collapsed ChatGPT-style illustration citation: thumbnail + equation + expand.
 * Uses existing IMAGE + math CODE blocks — no new document schema.
 */
@Composable
internal fun NoteCitationCard(
    image: NoteDocBlock,
    equation: NoteDocBlock,
    modifier: Modifier = Modifier,
    onSelectImage: (() -> Unit)? = null,
) {
    var expanded by remember(image.id, equation.id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White)
            .border(1.dp, NotesBorder.copy(alpha = .55f), shape)
            .clickable(enabled = onSelectImage != null, role = Role.Button,
                onClickLabel = "Select illustration") { onSelectImage?.invoke() }
            .padding(10.dp)
            .semantics {
                contentDescription = "Illustration citation"
                role = Role.Button
            }
            .testTag("notes_citation_card"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .width(72.dp)
                .heightIn(min = 56.dp, max = 72.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(NotesWash.copy(alpha = .55f)),
            contentAlignment = Alignment.Center,
        ) {
            NoteImageBlock(image.imagePath, Modifier.fillMaxWidth().padding(2.dp))
        }
        Box(Modifier.weight(1f)) {
            NoteEquationView(equation.text, Modifier.fillMaxWidth())
        }
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(NotesWash)
                .clickable(role = Role.Button, onClickLabel = "Expand illustration") {
                    expanded = true
                }
                .semantics { contentDescription = "Expand illustration" }
                .testTag("notes_citation_expand"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.OpenInFull, contentDescription = null,
                tint = NotesAccent, modifier = Modifier.size(16.dp))
        }
    }
    if (expanded) {
        Dialog(
            onDismissRequest = { expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White)
                    .border(1.dp, NotesBorder.copy(alpha = .4f), RoundedCornerShape(18.dp))
                    .padding(16.dp)
                    .testTag("notes_citation_expanded"),
            ) {
                Text("Illustration", color = NotesMuted, fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp))
                NoteImageBlock(image.imagePath, Modifier.fillMaxWidth())
                NoteEquationView(equation.text, Modifier.fillMaxWidth().padding(top = 12.dp))
                Text(
                    "Close",
                    color = NotesAccent,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = 12.dp)
                        .clickable(role = Role.Button) { expanded = false }
                        .testTag("notes_citation_close"),
                )
            }
        }
    }
}

/** SVG drawing citation: rendered drawing + optional expand of the source. */
@Composable
internal fun NoteSvgCitationCard(
    block: NoteDocBlock,
    modifier: Modifier = Modifier,
) {
    if (!NoteIllustrationPaste.isSvgDrawing(block)) return
    var showSource by remember(block.id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White)
            .border(1.dp, NotesBorder.copy(alpha = .55f), shape)
            .padding(12.dp)
            .testTag("notes_svg_citation"),
    ) {
        Text("Illustration", color = NotesMuted, fontSize = 11.sp,
            modifier = Modifier.padding(bottom = 6.dp))
        NoteSvgView(block.text, Modifier.fillMaxWidth())
        Text(
            if (showSource) "Hide SVG source" else "Show SVG source",
            color = NotesAccent,
            fontSize = 12.sp,
            modifier = Modifier
                .padding(top = 8.dp)
                .clickable { showSource = !showSource }
                .testTag("notes_svg_source_toggle"),
        )
        if (showSource) {
            Text(block.text, color = NotesInk.copy(alpha = .7f), fontSize = 11.sp,
                modifier = Modifier.padding(top = 6.dp))
        }
    }
}
