package com.virlin.app.notes

import android.net.Uri
import com.virlin.app.ui.notes.NoteClipboardImagePasteHost
import com.virlin.app.ui.notes.spannableForNoteText
import com.virlin.app.domain.notedoc.NoteDocMark
import com.virlin.app.domain.notedoc.NoteDocRun
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NoteClipboardImagePasteTest {

    @Test
    fun mimeTypes_advertiseCommonImageFamiliesAndSvg() {
        val types = NoteClipboardImagePasteHost.MIME_TYPES.toList()
        assertTrue(types.contains("image/*"))
        assertTrue(types.any { it == "image/png" })
        assertTrue(types.any { it == "image/jpeg" })
        assertTrue(types.any { it == "image/svg+xml" })
    }

    @Test
    fun isImageUri_acceptsContentScheme() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(NoteClipboardImagePasteHost.isImageUri(context, Uri.parse("content://media/images/1")))
        assertFalse(NoteClipboardImagePasteHost.isImageUri(context, Uri.parse("https://example.com/a.png")))
        assertFalse(NoteClipboardImagePasteHost.isImageUri(context, Uri.parse("mailto:a@b.c")))
    }

    @Test
    fun spannableForNoteText_appliesBoldRun() {
        val runs = listOf(NoteDocRun(0, 4, setOf(NoteDocMark.BOLD)))
        val span = spannableForNoteText("bold plain", runs, Color.Green)
        assertEquals("bold plain", span.toString())
        assertTrue(span.getSpans(0, 4, Any::class.java).isNotEmpty())
    }

    @Test
    fun spannableForNoteText_blockBold_marksWholeHeading() {
        val span = spannableForNoteText(
            "Proposed implementation plan",
            runs = emptyList(),
            accent = Color.Green,
            blockBold = true,
        )
        val styles = span.getSpans(0, span.length, android.text.style.StyleSpan::class.java)
        assertTrue(styles.isNotEmpty())
        assertTrue(styles.any { it.style == android.graphics.Typeface.BOLD })
    }
}
