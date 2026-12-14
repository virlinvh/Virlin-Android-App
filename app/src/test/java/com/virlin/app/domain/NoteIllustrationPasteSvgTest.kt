package com.virlin.app.domain

import com.virlin.app.domain.notedoc.NoteDocBlockType
import com.virlin.app.domain.notedoc.NoteIllustrationPaste
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteIllustrationPasteSvgTest {

    @Test
    fun codeDrawingFromMarkup_keepsDrawableSvgAsCodeBlock() {
        val markup = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 40">
              <circle cx="20" cy="20" r="8" fill="#888"/>
              <path d="M28 20 C 50 0, 70 40, 90 20" stroke="#2e7d32" fill="none"/>
              <text x="12" y="36">main</text>
            </svg>
        """.trimIndent()
        val block = NoteIllustrationPaste.codeDrawingFromMarkup(markup)
        assertNotNull(block)
        assertEquals(NoteDocBlockType.CODE, block!!.type)
        assertEquals(false, block.mathMode)
        assertTrue(block.text.contains("<svg", ignoreCase = true))
        assertTrue(NoteIllustrationPaste.isSvgDrawing(block))
    }

    @Test
    fun codeDrawingFromMarkup_rejectsEmptyOrShapelessSvg() {
        assertNull(NoteIllustrationPaste.codeDrawingFromMarkup(""))
        assertNull(NoteIllustrationPaste.codeDrawingFromMarkup("<svg></svg>"))
        assertNull(NoteIllustrationPaste.codeDrawingFromMarkup("<div>not a drawing</div>"))
    }

    @Test
    fun isSvgDrawing_falseForOrdinaryCode() {
        assertFalse(
            NoteIllustrationPaste.isSvgDrawing(
                com.virlin.app.domain.notedoc.NoteDocBlock(
                    id = "1",
                    type = NoteDocBlockType.CODE,
                    text = "fun main() {}",
                    mathMode = false,
                ),
            ),
        )
    }
}
