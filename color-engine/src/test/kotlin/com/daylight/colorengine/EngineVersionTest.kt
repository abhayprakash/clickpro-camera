package com.daylight.colorengine

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineVersionTest {

    @Test
    fun `engine version exposes semantic version metadata`() {
        assertEquals(0, EngineVersion.MAJOR)
        assertEquals(1, EngineVersion.MINOR)
        assertEquals(0, EngineVersion.PATCH)
        assertTrue(EngineVersion.NAME.startsWith("0.1.0"))
    }
}
