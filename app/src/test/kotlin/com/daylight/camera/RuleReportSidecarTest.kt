package com.daylight.camera

import com.daylight.camera.capture.RuleReportSidecar
import com.daylight.colorengine.AppliedRule
import com.daylight.colorengine.RuleReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RuleReportSidecarTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `round trip preserves all applied human rules horizon angle and scene summary`() {
        val originalsDir = tempFolder.newFolder("originals")
        val reportFile = RuleReportSidecar.reportFileFor(originalsDir, "DAYLIGHT_20261227_100000_000.jpg")
        val expected = RuleReport(
            rules = listOf(
                AppliedRule(id = "M1", label = "True color", strength = 0.85f),
                AppliedRule(id = "M2", label = "Deep blacks", strength = 0.72f),
                AppliedRule(id = "M3", label = "Natural light", strength = 0.64f),
                AppliedRule(id = "M4", label = "Skin protected", strength = 0.91f),
                AppliedRule(id = "M5", label = "Crisp detail", strength = 0.48f),
                AppliedRule(id = "M6", label = "Horizon leveled", strength = 1.0f),
            ),
            horizonAngleDeg = -3.75f,
            sceneSummary = mapOf(
                "p1_L" to 0.0625f,
                "p50_L" to 0.5842f,
                "night_weight" to 0.0f,
            ),
        )

        RuleReportSidecar.write(reportFile, expected)
        val restored = RuleReportSidecar.read(reportFile)

        assertNotNull(restored)
        assertEquals(expected.rules.size, restored!!.rules.size)
        expected.rules.forEachIndexed { i, rule ->
            assertEquals(rule.id, restored.rules[i].id)
            assertEquals(rule.label, restored.rules[i].label)
            assertEquals(rule.strength, restored.rules[i].strength, 1e-3f)
        }
        assertEquals(expected.horizonAngleDeg, restored.horizonAngleDeg, 1e-3f)
        assertEquals(0.0625f, restored.sceneSummary["p1_L"] ?: -1f, 1e-4f)
        assertEquals(0.5842f, restored.sceneSummary["p50_L"] ?: -1f, 1e-4f)
    }

    @Test
    fun `missing file returns null safely and empty rule list round trips cleanly`() {
        val dir = tempFolder.newFolder("empty")
        assertNull(RuleReportSidecar.read(File(dir, "does_not_exist.report.json")))

        val emptyReportFile = RuleReportSidecar.reportFileFor(dir, "EMPTY.jpg")
        RuleReportSidecar.write(emptyReportFile, RuleReport(rules = emptyList()))
        val restored = RuleReportSidecar.read(emptyReportFile)
        assertNotNull(restored)
        assertTrue(restored!!.rules.isEmpty())
        assertEquals(0f, restored.horizonAngleDeg, 1e-5f)
    }

    @Test
    fun `pruneSidecars removes oldest originals together with matching report json files`() {
        val dir = tempFolder.newFolder("prune")
        val now = System.currentTimeMillis()
        for (i in 1..5) {
            val name = "DAYLIGHT_00$i.jpg"
            val img = File(dir, name).apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val rep = RuleReportSidecar.reportFileFor(dir, name)
            RuleReportSidecar.write(
                rep,
                RuleReport(rules = listOf(AppliedRule("M1", "True color", 0.5f))),
            )
            val stamp = now + i * 1000L
            img.setLastModified(stamp)
            rep.setLastModified(stamp)
        }

        RuleReportSidecar.pruneSidecars(dir, maxOriginals = 3)

        // Oldest 2 (001, 002) and their .report.json must be pruned; newest 3 (003, 004, 005) kept.
        assertFalse(File(dir, "DAYLIGHT_001.jpg").exists())
        assertFalse(RuleReportSidecar.reportFileFor(dir, "DAYLIGHT_001.jpg").exists())
        assertFalse(File(dir, "DAYLIGHT_002.jpg").exists())
        assertFalse(RuleReportSidecar.reportFileFor(dir, "DAYLIGHT_002.jpg").exists())

        for (i in 3..5) {
            val name = "DAYLIGHT_00$i.jpg"
            assertTrue(File(dir, name).exists())
            assertTrue(RuleReportSidecar.reportFileFor(dir, name).exists())
        }
    }
}
