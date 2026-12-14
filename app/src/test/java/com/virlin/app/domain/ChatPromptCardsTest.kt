package com.virlin.app.domain

import com.virlin.app.domain.notedoc.NoteDocBlockType
import com.virlin.app.domain.notedoc.NotePasteParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPromptCardsTest {
    private val body1 = "I am testing a rich-text editor that supports formatted text."
    private val body2 = "Generate one short example for each programming language below."
    private val body3 = "Preserve indentation, spacing, symbols and formatting. Do not execute the code."

    @Test fun chatGptPromptCardBecomesOnePromptBlockWithTitle() {
        val pasted = NotePasteParser.parse(
            "## 1. Main testing prompt\n\nCOPY THIS INTO YOUR APPLICATION\n\n" +
                "$body1\n\n$body2\n\n$body3\n\nCopy prompt\n\n" +
                "## 2. Programming language test blocks\n\n```python\nprint('hi')\n```")
        assertEquals(listOf(NoteDocBlockType.HEADING_2, NoteDocBlockType.PROMPT,
            NoteDocBlockType.HEADING_2, NoteDocBlockType.CODE), pasted.map { it.type })
        val prompt = pasted[1]
        assertEquals("COPY THIS INTO YOUR APPLICATION", prompt.promptTitle)
        assertEquals("$body1\n\n$body2\n\n$body3", prompt.text)
        assertFalse(pasted.any { it.text.trim().equals("Copy prompt", ignoreCase = true) })
        assertEquals("print('hi')", pasted[3].text)
    }

    @Test fun htmlPromptCardWithButtonIsRecognised() {
        val html = "<h2>1. Main testing prompt</h2><div><div>Copy this into your application</div>" +
            "<p>$body1</p><p>$body2</p><p>$body3</p><button>Copy prompt</button></div>" +
            "<h2>2. Programming language test blocks</h2>"
        val plain = "1. Main testing prompt\n\nCopy this into your application\n\n" +
            "$body1\n\n$body2\n\n$body3\n\nCopy prompt\n\n2. Programming language test blocks"
        val pasted = NotePasteParser.parse(plain, html)
        val prompt = pasted.single { it.type == NoteDocBlockType.PROMPT }
        assertEquals("Copy this into your application", prompt.promptTitle)
        assertTrue(prompt.text.startsWith(body1))
        assertTrue(prompt.text.endsWith(body3))
        assertFalse(pasted.any { it.text.trim().equals("Copy prompt", ignoreCase = true) })
        assertTrue(pasted.last().text.contains("Programming language test blocks"))
    }

    @Test fun promptWithoutHeaderAndWithListKeepsAllText() {
        val pasted = NotePasteParser.parse(
            "## Prompt\n\nWrite a summary of the report.\n\n- keep it short\n- use plain words\n\nCopy prompt")
        val prompt = pasted.single { it.type == NoteDocBlockType.PROMPT }
        assertNull(prompt.promptTitle)
        assertEquals("Write a summary of the report.\n\n- keep it short\n- use plain words", prompt.text)
        assertEquals(NoteDocBlockType.HEADING_2, pasted.first().type)
    }

    @Test fun introSentenceBeforeHeaderStaysOutsideThePrompt() {
        val pasted = NotePasteParser.parse(
            "Here is the prompt you can use:\n\nMain prompt\n\n$body1\n\nCopy prompt")
        assertEquals(listOf(NoteDocBlockType.PARAGRAPH, NoteDocBlockType.PROMPT), pasted.map { it.type })
        assertEquals("Here is the prompt you can use:", pasted[0].text)
        assertEquals("Main prompt", pasted[1].promptTitle)
        assertEquals(body1, pasted[1].text)
    }

    @Test fun codeAndEquationsAboveTheMarkerAreNeverAbsorbed() {
        val pasted = NotePasteParser.parse(
            "```kotlin\nval answer = 42\n```\n\n$$\nx^2 + y^2 = z^2\n$$\n\n$body1\n\nCopy prompt")
        assertEquals(listOf(NoteDocBlockType.CODE, NoteDocBlockType.CODE, NoteDocBlockType.PROMPT),
            pasted.map { it.type })
        assertEquals("val answer = 42", pasted[0].text)
        assertTrue(pasted[1].text.contains("x^2 + y^2"))
        assertEquals(body1, pasted[2].text)
    }

    @Test fun svgDrawingBetweenBodyAndMarker_stillBecomesPrompt() {
        // Illustration paste inserts SVG as a CODE drawing; that must not hide the prompt card.
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40 40"><circle cx="20" cy="20" r="8"/></svg>"""
        val html = "<h2>1. Main testing prompt</h2><div>COPY THIS INTO YOUR APPLICATION</div>" +
            "<p>$body1</p><p>$body2</p>$svg<button>Copy prompt</button>" +
            "<h2>2. Next</h2><pre><code class='language-python'>print(1)</code></pre>"
        val plain = "1. Main testing prompt\n\nCOPY THIS INTO YOUR APPLICATION\n\n" +
            "$body1\n\n$body2\n\nCopy prompt\n\n2. Next\n\n```python\nprint(1)\n```"
        val pasted = NotePasteParser.parse(plain, html)
        assertTrue(pasted.any { it.type == NoteDocBlockType.PROMPT })
        val prompt = pasted.single { it.type == NoteDocBlockType.PROMPT }
        assertEquals("COPY THIS INTO YOUR APPLICATION", prompt.promptTitle)
        assertTrue(prompt.text.contains(body1))
        assertTrue(prompt.text.contains(body2))
        assertFalse(prompt.text.contains("<svg", ignoreCase = true))
        assertTrue(pasted.any { it.type == NoteDocBlockType.CODE && it.text.contains("<svg", ignoreCase = true) })
        assertTrue(pasted.any { it.type == NoteDocBlockType.CODE && it.text.contains("print(1)") })
    }

    @Test fun singleLineCodeSnippetsInsideCard_stillBecomePrompt() {
        // ChatGPT Writing cards often embed a git hash / filename as one-line <pre><code>.
        // Those must not stop walk-back the way real multi-line fences do.
        val plain = """
## 6. Give Cursor this focused follow-up prompt

There is no need to repeat Task 04.03 or conduct another general audit.

Writing

Complete the outstanding migration verification requirement for Task 04.03 before proceeding to Task 04.04.

Starting checkpoint:

```
5987b758b3aedf0c42958686530f8afc81fe21cd
```

Task 04.03 introduced:

```
20261208130000_p04_03_academic_allocation.sql
```

Copy prompt

The repository now contains 36 migrations.
""".trimIndent()
        val pasted = NotePasteParser.parse(plain)
        assertEquals(listOf(NoteDocBlockType.HEADING_2, NoteDocBlockType.PARAGRAPH,
            NoteDocBlockType.PROMPT, NoteDocBlockType.PARAGRAPH), pasted.map { it.type })
        assertEquals("There is no need to repeat Task 04.03 or conduct another general audit.",
            pasted[1].text)
        val prompt = pasted[2]
        assertEquals("Writing", prompt.promptTitle)
        assertTrue(prompt.text.contains("Complete the outstanding migration"))
        assertTrue(prompt.text.contains("5987b758b3aedf0c42958686530f8afc81fe21cd"))
        assertTrue(prompt.text.contains("20261208130000_p04_03_academic_allocation.sql"))
        assertEquals("The repository now contains 36 migrations.", pasted[3].text)
        assertFalse(pasted.any { it.text.trim().equals("Copy prompt", ignoreCase = true) })
    }

    @Test fun writingCardWithCopyShareHeader_bodyBelowBecomesPrompt() {
        val html = """
<h2>6. Give Cursor this focused follow-up prompt</h2>
<p>There is no need to repeat Task 04.03 or conduct another general audit.</p>
<div>
  <div>Writing</div>
  <button aria-label="Copy"></button>
  <button aria-label="Share"></button>
  <p>Complete the outstanding migration verification requirement for Task 04.03 before proceeding to Task 04.04.</p>
  <p>Starting checkpoint:</p>
  <pre><code>5987b758b3aedf0c42958686530f8afc81fe21cd</code></pre>
  <p>Task 04.03 introduced:</p>
  <pre><code>20261208130000_p04_03_academic_allocation.sql</code></pre>
</div>
<p>The repository now contains 36 migrations.</p>
""".trimIndent()
        val plain = "6. Give Cursor this focused follow-up prompt\n\nThere is no need to repeat.\n\nWriting\nCopy\nShare\nComplete the outstanding migration.\n\nStarting checkpoint:\n\n5987b758\n\nCopy prompt"
        val pasted = NotePasteParser.parse(plain, html)
        val prompt = pasted.single { it.type == NoteDocBlockType.PROMPT }
        assertEquals("Writing", prompt.promptTitle)
        assertTrue(prompt.text.contains("Complete the outstanding migration"))
        assertTrue(prompt.text.contains("5987b758b3aedf0c42958686530f8afc81fe21cd"))
        assertTrue(prompt.text.contains("20261208130000_p04_03_academic_allocation.sql"))
        assertTrue(pasted.any { it.text.contains("There is no need to repeat") })
        assertTrue(pasted.any { it.text.contains("The repository now contains 36 migrations") })
        assertFalse(pasted.any { it.text.trim().equals("Copy", ignoreCase = true) })
        assertFalse(pasted.any { it.text.trim().equals("Share", ignoreCase = true) })
    }

    @Test fun bareCopyWithoutCardChromeIsNotAPrompt() {
        val pasted = NotePasteParser.parse(
            "How to move files.\n\nCopy\n\nThen paste them elsewhere.")
        assertFalse(pasted.any { it.type == NoteDocBlockType.PROMPT })
        assertTrue(pasted.any { it.text.trim().equals("Copy", ignoreCase = true) })
    }

    @Test fun promptHeadingWithEmbeddedSnippets_recoversCardWithoutCopyChrome() {
        // Android chat copies often drop Writing / Copy / Share chrome entirely.
        val plain = """
## 6. Give Cursor this focused follow-up prompt

There is no need to repeat Task 04.03 or conduct another general audit.

Complete the outstanding migration verification requirement for Task 04.03 before proceeding to Task 04.04.

Starting checkpoint:

```
5987b758b3aedf0c42958686530f8afc81fe21cd
```

Task 04.03 introduced:

```
20261208130000_p04_03_academic_allocation.sql
```

The repository now contains 36 migrations.
""".trimIndent()
        val pasted = NotePasteParser.parse(plain)
        assertTrue(pasted.any { it.type == NoteDocBlockType.PROMPT })
        val prompt = pasted.single { it.type == NoteDocBlockType.PROMPT }
        assertTrue(prompt.text.contains("Complete the outstanding migration"))
        assertTrue(prompt.text.contains("5987b758b3aedf0c42958686530f8afc81fe21cd"))
        assertTrue(prompt.text.contains("20261208130000_p04_03_academic_allocation.sql"))
        assertFalse(prompt.text.contains("There is no need to repeat"))
        assertFalse(prompt.text.contains("The repository now contains"))
        assertTrue(pasted.any { it.text.contains("There is no need to repeat") })
        assertTrue(pasted.any { it.text.contains("The repository now contains") })
    }

    @Test fun chromeLessWritingCardWithTaskTitle_becomesPrompt() {
        // Exact shape from ChatGPT Writing card paste when Copy/Share/Writing chrome is dropped.
        val plain = """
## 4. Give Cursor this focused completion prompt

There is no need to repeat Task 04.04 or conduct another extensive audit. Only close these two specific gaps.

TASK 04.04 — TARGETED COMPLETION VERIFICATION

Task 04.04 has been implemented, and its reported provisioning, dual Supabase infrastructure, migration reconstruction, upgrade verification, regression and CI results are accepted as existing evidence.

However, two mandatory acceptance gaps remain open before Task 04.04 can be closed.
""".trimIndent()
        val pasted = NotePasteParser.parse(plain)
        assertEquals(listOf(NoteDocBlockType.HEADING_2, NoteDocBlockType.PARAGRAPH,
            NoteDocBlockType.PROMPT), pasted.map { it.type })
        assertTrue(pasted[1].text.contains("There is no need to repeat Task 04.04"))
        val prompt = pasted[2]
        assertEquals("TASK 04.04 — TARGETED COMPLETION VERIFICATION", prompt.promptTitle)
        assertTrue(prompt.text.contains("Task 04.04 has been implemented"))
        assertTrue(prompt.text.contains("two mandatory acceptance gaps"))
        assertFalse(prompt.text.contains("There is no need to repeat"))
    }

    @Test fun ordinaryPromptWordHeadingWithoutCardTitleStaysPlain() {
        // Must not invent PROMPT cards from a generic "prompts" heading (GitHub: no label → unchanged).
        val pasted = NotePasteParser.parse(
            "## Notes about prompts\n\nShort label\n\nAnother paragraph about using prompts carefully.")
        assertFalse(pasted.any { it.type == NoteDocBlockType.PROMPT })
    }

    @Test fun markerWithNothingToWrapStaysAsWritten() {
        val pasted = NotePasteParser.parse("## Heading\n\nCopy prompt")
        assertEquals(listOf(NoteDocBlockType.HEADING_2, NoteDocBlockType.PARAGRAPH), pasted.map { it.type })
        assertEquals("Copy prompt", pasted[1].text)
    }

    @Test fun pastesWithoutTheMarkerAreUnchanged() {
        val source = "# Title\n\nA **bold** sentence.\n\nShort label\n\nAnother paragraph.\n\n" +
            "```prompt\nExisting fenced prompt\n```\n\n$$\nE = mc^2\n$$"
        val pasted = NotePasteParser.parse(source)
        assertEquals(listOf(NoteDocBlockType.HEADING_1, NoteDocBlockType.PARAGRAPH,
            NoteDocBlockType.PARAGRAPH, NoteDocBlockType.PARAGRAPH, NoteDocBlockType.PROMPT,
            NoteDocBlockType.CODE), pasted.map { it.type })
        assertEquals("Existing fenced prompt", pasted[4].text)
        assertEquals("Short label", pasted[2].text)
    }
}
