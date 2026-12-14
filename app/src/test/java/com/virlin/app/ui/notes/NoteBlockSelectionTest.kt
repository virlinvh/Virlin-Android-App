package com.virlin.app.ui.notes

import com.virlin.app.domain.notedoc.NoteDocBlock
import com.virlin.app.domain.notedoc.NoteDocBlockType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteBlockSelectionTest {
    private val blocks = listOf(
        NoteDocBlock("t", NoteDocBlockType.TOGGLE, "Folded", isCollapsed = true),
        NoteDocBlock("c1", NoteDocBlockType.PARAGRAPH, "inside", indent = 1),
        NoteDocBlock("c2", NoteDocBlockType.VIDEO, indent = 1),
        NoteDocBlock("p", NoteDocBlockType.PARAGRAPH, "after"),
        NoteDocBlock("a", NoteDocBlockType.AUDIO),
    )
    private val shown = blocks.filter { it.id in setOf("t", "p", "a") }

    @Test fun aFoldedBlockIsSelectedWithWhatItHides() {
        val shownIds = shown.map { it.id }.toSet()
        assertEquals(listOf("t", "c1", "c2"), blockWithFolded(blocks, shownIds, "t"))
        assertEquals(listOf("p"), blockWithFolded(blocks, shownIds, "p"))
    }

    @Test fun aRangeRunsEitherWayAndIncludesFoldedBlocks() {
        assertEquals(setOf("t", "c1", "c2", "p"), blockRange(blocks, shown, "p", "t"))
        assertEquals(setOf("p", "a"), blockRange(blocks, shown, "p", "a"))
    }

    @Test fun onlyNeighbouringBlocksFormAToggleRange() {
        assertEquals(0..3, contiguousBlockRange(blocks, setOf("t", "c1", "c2", "p")))
        assertNull(contiguousBlockRange(blocks, setOf("t", "a")))
        assertNull(contiguousBlockRange(blocks, emptySet()))
    }

    @Test fun firstTapAddsOnlyThatBlock() {
        assertEquals(setOf("t", "c1", "c2"),
            toggleOrRangeSelect(blocks, shown, emptySet(), null, "t"))
        assertEquals(setOf("p"),
            toggleOrRangeSelect(blocks, shown, emptySet(), null, "p"))
    }

    @Test fun secondTapFillsInclusiveRangeFromAnchor() {
        // Select "Learner attempts…" then "plugin configuration…" → everything between.
        assertEquals(setOf("t", "c1", "c2", "p", "a"),
            toggleOrRangeSelect(blocks, shown, setOf("t", "c1", "c2"), "t", "a"))
        assertEquals(setOf("t", "c1", "c2", "p", "a"),
            toggleOrRangeSelect(blocks, shown, setOf("a"), "a", "t"))
    }

    @Test fun tappingSelectedBlockDeselectsWithoutRangeFill() {
        assertEquals(setOf("p"),
            toggleOrRangeSelect(blocks, shown, setOf("t", "c1", "c2", "p"), "t", "t"))
        assertEquals(emptySet<String>(),
            toggleOrRangeSelect(blocks, shown, setOf("p"), "p", "p"))
    }

    @Test fun staleAnchorFallsBackToSingleAdd() {
        // Anchor was deselected earlier — do not invent a range from a dead endpoint.
        assertEquals(setOf("a"),
            toggleOrRangeSelect(blocks, shown, emptySet(), "t", "a"))
        assertEquals(setOf("p", "a"),
            toggleOrRangeSelect(blocks, shown, setOf("p"), "t", "a"))
    }
}
