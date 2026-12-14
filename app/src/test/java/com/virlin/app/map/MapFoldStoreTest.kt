package com.virlin.app.map

import androidx.test.core.app.ApplicationProvider
import com.virlin.app.ui.map.MapFoldStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MapFoldStoreTest {
    private lateinit var context: android.content.Context

    @Before fun clearFoldFile() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "map_folds.json").delete()
        File(context.filesDir, "map_folds.json.bak").delete()
    }

    @Test fun collapsedBranchesSurviveReload() = runBlocking {
        val first = MapFoldStore(context)
        first.replace("skills-lab", setOf("phase-01", "phase-02", "task-a"))
        assertEquals(setOf("phase-01", "phase-02", "task-a"), first.snapshot("skills-lab"))

        val reopened = MapFoldStore(context)
        assertEquals(setOf("phase-01", "phase-02", "task-a"), reopened.snapshot("skills-lab"))

        reopened.replace("skills-lab", emptySet())
        assertTrue(reopened.snapshot("skills-lab").isEmpty())
    }

    @Test fun removingOwnersDropsOnlyThoseFoldIds() = runBlocking {
        val store = MapFoldStore(context)
        store.replace("p1", setOf("keep", "gone", "also-gone"))
        store.removeOwners(setOf("gone", "also-gone"))
        assertEquals(setOf("keep"), store.snapshot("p1"))
    }

    @Test fun removingProjectClearsItsFoldMemory() = runBlocking {
        val store = MapFoldStore(context)
        store.replace("gone-project", setOf("a", "b"))
        store.replace("kept-project", setOf("c"))
        store.remove("gone-project")
        assertTrue(store.snapshot("gone-project").isEmpty())
        assertEquals(setOf("c"), store.snapshot("kept-project"))
    }
}
