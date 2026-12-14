package com.virlin.app.ui.hierarchy

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virlin.app.domain.action.BulkHierarchy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads a bulk-import JSON (or plain outline) from SAF. Enforces [BulkHierarchy.MAX_CHARACTERS]
 * so file import bypasses clipboard limits without unbounded memory use.
 */
object BulkJsonFileSupport {
    data class Loaded(val text: String, val displayName: String)

    fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        val name = cursor.getString(index)?.trim().orEmpty()
                        if (name.isNotEmpty()) return name
                    }
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "import.json"
    }

    fun read(context: Context, uri: Uri): Loaded {
        val name = displayName(context, uri)
        val text = context.contentResolver.openInputStream(uri)?.use { stream ->
            decodeBounded(stream)
        } ?: error("This file could not be opened.")
        require(text.isNotEmpty()) { "This file is empty." }
        return Loaded(text, name)
    }

    /** Testable decode path: caps at [BulkHierarchy.MAX_CHARACTERS] without slurping huge streams. */
    internal fun decodeBounded(stream: java.io.InputStream, limit: Int = BulkHierarchy.MAX_CHARACTERS): String {
        val limited = stream.readUpTo(limit + 1)
        require(limited.size <= limit) {
            "This file is larger than $limit characters. Split it at a phase boundary."
        }
        return limited.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
    }

    /** Bounded read: stops after [limit] bytes without buffering the rest of a huge stream. */
    private fun java.io.InputStream.readUpTo(limit: Int): ByteArray {
        val buffer = ByteArray(minOf(8_192, limit.coerceAtLeast(1)))
        val out = java.io.ByteArrayOutputStream(minOf(limit.coerceAtLeast(0), 64_000))
        var remaining = limit
        while (remaining > 0) {
            val n = read(buffer, 0, minOf(buffer.size, remaining))
            if (n <= 0) break
            out.write(buffer, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }
}

/**
 * Accent-aligned “Choose JSON file” control shared by workstream and task/subtask bulk import.
 */
@Composable
internal fun BulkJsonFileChooser(
    accent: Color,
    wash: Color,
    ink: Color,
    muted: Color,
    enabled: Boolean,
    loadedName: String?,
    onLoaded: (BulkJsonFileSupport.Loaded) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            reading = true
            try {
                val loaded = withContext(Dispatchers.IO) { BulkJsonFileSupport.read(context, uri) }
                onLoaded(loaded)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message?.takeIf { it.isNotBlank() } ?: "This file could not be read.")
            } finally {
                reading = false
            }
        }
    }
    val canTap = enabled && !reading
    Surface(
        onClick = {
            if (canTap) picker.launch(arrayOf("application/json", "text/plain", "text/*", "*/*"))
        },
        enabled = canTap,
        shape = RoundedCornerShape(14.dp),
        color = wash,
        border = BorderStroke(1.dp, accent.copy(alpha = .35f)),
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("bulk_json_file_choose"),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.UploadFile, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        reading -> "Reading file…"
                        loadedName != null -> "Replace JSON file"
                        else -> "Choose JSON file"
                    },
                    fontSize = 14.sp,
                    color = ink,
                )
                Text(
                    when {
                        reading -> "Checking size and encoding"
                        loadedName != null -> loadedName
                        else -> "Bypasses clipboard limits · same nested format"
                    },
                    fontSize = 12.sp,
                    color = muted,
                )
            }
        }
    }
}
