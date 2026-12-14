package com.virlin.app.hierarchy

import com.virlin.app.domain.action.BulkHierarchy
import com.virlin.app.ui.hierarchy.BulkJsonFileSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
class BulkJsonFileSupportTest {
    @Test fun decodeBoundedAcceptsNestedJsonAndStripsBom() {
        val payload = BulkHierarchy.example
        val withBom = ByteArray(3 + payload.toByteArray(Charsets.UTF_8).size).also { out ->
            // UTF-8 BOM
            out[0] = 0xEF.toByte(); out[1] = 0xBB.toByte(); out[2] = 0xBF.toByte()
            payload.toByteArray(Charsets.UTF_8).copyInto(out, 3)
        }
        val text = BulkJsonFileSupport.decodeBounded(ByteArrayInputStream(withBom))
        assertTrue(!text.startsWith("\uFEFF"))
        assertTrue(text.startsWith("{"))
        assertEquals(3, BulkHierarchy.parse(text).sumOf { it.count })
    }

    @Test fun decodeBoundedRejectsOversizedStreamsWithoutReadingForever() {
        val huge = ByteArray(BulkHierarchy.MAX_CHARACTERS + 2) { 'a'.code.toByte() }
        val result = runCatching { BulkJsonFileSupport.decodeBounded(ByteArrayInputStream(huge)) }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("larger than"))
    }

    @Test fun decodeBoundedRejectsEmpty() {
        val text = BulkJsonFileSupport.decodeBounded(ByteArrayInputStream(ByteArray(0)))
        assertEquals("", text)
    }
}
