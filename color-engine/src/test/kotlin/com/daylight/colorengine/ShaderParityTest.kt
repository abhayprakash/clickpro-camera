package com.daylight.colorengine

import com.daylight.colorengine.benchmark.ShaderParityEvaluator
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * Automated GLSL == Kotlin parity proof across ALL 6 benchmark photos × ALL 3 Looks (`18` pairs).
 * Verifies live GPU viewfinder output (`DaylightShaderSpec` + `PreviewAnalysis` `uSkinFieldTex`)
 * matches full-resolution CPU capture (`DaylightEngine.process(..., autoLevelHorizon=false)`) within:
 * - `mean ΔE00 <= 1.0`
 * - `p99 ΔE00 <= 2.5`
 * - `mean ΔE_OK <= 0.006`
 */
class ShaderParityTest {

    @Test
    fun `glsl live viewfinder shader matches kotlin engine within CIEDE2000 and OKLab parity gates across all 6 photos and 3 looks`() {
        val dir = locateTestPhotosDir()
        val files = dir.listFiles { f ->
            f.isFile && (f.name.endsWith(".jpg", ignoreCase = true) || f.name.endsWith(".jpeg", ignoreCase = true))
        }?.sortedBy { it.name } ?: emptyList()
        assertTrue(files.size == 6, "Expected 6 benchmark photos, found ${files.size}")

        val pairs = ShaderParityEvaluator.evaluateAll(files)
        for (p in pairs) {
            assertTrue(
                p.meanDeltaE00 <= 1.0,
                "${p.photo} [${p.look}]: mean ΔE00=${p.meanDeltaE00} exceeded 1.0 gate",
            )
            assertTrue(
                p.p99DeltaE00 <= 2.5,
                "${p.photo} [${p.look}]: p99 ΔE00=${p.p99DeltaE00} exceeded 2.5 gate",
            )
            assertTrue(
                p.meanDeltaEOk <= 0.006,
                "${p.photo} [${p.look}]: mean ΔE_OK=${p.meanDeltaEOk} exceeded 0.006 gate",
            )
        }
    }

    private fun locateTestPhotosDir(): File {
        val candidates = listOf(
            File("../test-photos"),
            File("test-photos"),
            File("/home/antigravity/android-camera-app/test-photos"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate test-photos directory")
    }
}
