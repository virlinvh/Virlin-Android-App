package com.virlin.app.domain

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.virlin.app.data.project.VirlinLibraryStore
import com.virlin.app.data.project.VirlinTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VirlinLibraryStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun remembersAndClearsPerProjectSavedCopy() {
        val uri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3AVirlin%2FDemo.virlin")
        VirlinLibraryStore.rememberSaved(
            context = context,
            projectId = "p1",
            uri = uri,
            sha256 = "abc",
            timing = VirlinTiming.KEEP,
            displayName = "Demo.virlin",
            locationLabel = "Virlin / Demo.virlin",
            savedAt = Instant.ofEpochMilli(1_700_000_000_000L),
        )
        val saved = requireNotNull(VirlinLibraryStore.lastSaved(context, "p1"))
        assertEquals("Demo.virlin", saved.displayName)
        assertEquals("Virlin / Demo.virlin", saved.locationLabel)
        assertEquals("abc", saved.sha256)
        assertEquals(VirlinTiming.KEEP, saved.timing)
        VirlinLibraryStore.clearSaved(context, "p1")
        assertNull(VirlinLibraryStore.lastSaved(context, "p1"))
    }

    @Test fun fileNameHelperStaysVirlinPackage() {
        assertTrue(com.virlin.app.data.project.VirlinProjectFile.fileName("Alpha").endsWith(".virlin"))
    }
}
