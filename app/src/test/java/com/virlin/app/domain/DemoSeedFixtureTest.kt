package com.virlin.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DemoSeedFixtureTest {
    @Test fun debugFixtureContainsOnlyVirlinDevelopment() {
        val fixture = DemoSeed.build(Instant.parse("2026-01-01T00:00:00Z"))
        assertEquals(listOf(DemoSeed.DEV_PROJECT_ID), fixture.projects.map { it.id })
        assertEquals(DemoSeed.DEV_PROJECT_TITLE, fixture.projects.single().title)
        assertTrue(fixture.streams.isNotEmpty())
        assertTrue(fixture.streams.all { it.projectId == DemoSeed.DEV_PROJECT_ID })
        assertTrue(fixture.streams.none { it.id == "s1" || it.id == "s8" })
        assertEquals("t_nl", fixture.streams.first { it.id == "s4" }.activeTaskId)
    }
}
