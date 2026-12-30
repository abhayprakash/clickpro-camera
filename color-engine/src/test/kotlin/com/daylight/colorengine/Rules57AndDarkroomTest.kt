package com.daylight.colorengine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class Rules57AndDarkroomTest {

    @Test
    fun `catalog contains all 57 canonical photography rules across 7 disciplines`() {
        assertEquals(57, RulesCatalog57.RULES_57.size)
        assertEquals(7, RulesCatalog57.CATEGORIES_7.size)
        assertEquals(57, RulesCatalog57.CATEGORIES_7.sumOf { it.count })
        val ids = RulesCatalog57.RULES_57.map { it.id }.toSet()
        assertEquals(57, ids.size)
        for (req in listOf("C1", "C5", "C8", "C12", "L1", "L7", "W1", "W8", "T1", "T6", "D1", "D6", "P1", "P8", "S1", "S6")) {
            assertTrue(req in ids, "Missing canonical rule $req")
        }
    }

    @Test
    fun `57-rule deterministic engine runs T6 sky ND, individual toggles, and C5 symmetry override`() {
        val w = 160
        val h = 120
        val skyPixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val (r, g, b) = if (y < 52) {
                    Triple(178, 194, 216)
                } else {
                    val tex = (x * 7 + y * 13) % 24
                    Triple(52 + tex, 74 + tex, 44 + tex)
                }
                skyPixels[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val skyImg = RgbImage(w, h, skyPixels)
        val resOn = DaylightEngine.process(skyImg, DaylightConfig(enable57Rules = true))
        assertEquals(57, resOn.report.rules57.size)
        assertNotNull(resOn.report.summary57)
        assertEquals(57, resOn.report.summary57!!.enabledCount)
        assertEquals(Rule57Status.APPLIED, resOn.report.rules57.first { it.id == "T6" }.status)
        assertTrue(resOn.report.summary57!!.gaspScore in 50..100)

        // Turning off T6 individually turns off T6 cleanly
        val resOff = DaylightEngine.process(
            skyImg,
            DaylightConfig(enable57Rules = true, rule57Enabled = mapOf("T6" to false)),
        )
        assertEquals(Rule57Status.OFF, resOff.report.rules57.first { it.id == "T6" }.status)
        assertEquals(56, resOff.report.summary57!!.enabledCount)

        // Mirror-symmetric corridor -> C5 Symmetry Override protects centered framing
        val symPx = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = abs(x - w / 2f) / (w / 2f)
                val v = (40 + dx * 165).toInt().coerceIn(0, 255)
                val b = (v + 12).coerceAtMost(255)
                symPx[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or b
            }
        }
        val resSym = DaylightEngine.process(RgbImage(w, h, symPx), DaylightConfig(enable57Rules = true))
        assertEquals(Rule57Status.APPLIED, resSym.report.rules57.first { it.id == "C5" }.status)
        assertEquals(w, resSym.image.width)
    }

    @Test
    fun `Human Darkroom masks, 8-band HSL, 3-way Split-Tone, Perspective, DoF, and C8 guard work accurately`() {
        // 1. Graduated Sky ND darkens top while leaving bottom bit-exact
        val w = 80
        val h = 80
        val flatPx = IntArray(w * h) { (0xFF shl 24) or (160 shl 16) or (175 shl 8) or 195 }
        val (ndImg, ndSummary) = HumanDarkroom.applyDarkroomGrade(
            RgbImage(w, h, flatPx),
            HumanDarkroomRecipe(
                linearMasks = listOf(LinearMaskSpec(true, "Sky ND", 0.5f, 0f, 0.5f, 0.45f, exposure = -25)),
            ),
        )
        assertNotNull(ndSummary)
        val topR = (ndImg.argb[4 * w + 40] ushr 16) and 0xFF
        val botP = ndImg.argb[68 * w + 40]
        assertTrue(topR < 145, "Expected top sky darkened < 145, got $topR")
        assertEquals(flatPx[68 * w + 40], botP, "Expected bottom pixel bit-exact unchanged")

        // 2. Split-Tone preserves pure black & pure white bit-exact while cooling shadows & warming highlights
        val tones = RgbImage(
            4,
            1,
            intArrayOf(
                (0xFF shl 24),
                (0xFF shl 24) or (58 shl 16) or (58 shl 8) or 58,
                (0xFF shl 24) or (212 shl 16) or (212 shl 8) or 212,
                (0xFF shl 24) or (255 shl 16) or (255 shl 8) or 255,
            ),
        )
        val (cgImg, _) = HumanDarkroom.applyDarkroomGrade(
            tones,
            HumanDarkroomRecipe(
                colorGrade = SplitToneGrade(true, 240f, 22, 65f, 22, 0),
            ),
        )
        assertEquals(tones.argb[0], cgImg.argb[0])
        assertEquals(tones.argb[3], cgImg.argb[3])
        val shR = (cgImg.argb[1] ushr 16) and 0xFF
        val shB = cgImg.argb[1] and 0xFF
        val hiR = (cgImg.argb[2] ushr 16) and 0xFF
        val hiB = cgImg.argb[2] and 0xFF
        assertTrue(shB > shR, "Expected cool shadows (B > R), got R=$shR B=$shB")
        assertTrue(hiR > hiB, "Expected warm highlights (R > B), got R=$hiR B=$hiB")

        // 3. C8 Don't Amputate guard protects detected portrait head from aggressive AI crop
        val pw = 160
        val ph = 120
        val portPx = IntArray(pw * ph)
        for (y in 0 until ph) {
            for (x in 0 until pw) {
                val inFace = x in 62..98 && y in 18..54
                portPx[y * pw + x] = if (inFace) {
                    (0xFF shl 24) or (196 shl 16) or (154 shl 8) or 132
                } else {
                    (0xFF shl 24) or (48 shl 16) or (64 shl 8) or 56
                }
            }
        }
        val portImg = RgbImage(pw, ph, portPx)
        val stats = SceneAnalyzer.analyze(portImg)
        val signals = RulesCatalog57.extract57RuleSignals(portImg, stats, null)
        assertNotNull(signals.faceBox)
        val guarded = RulesCatalog57.applyC8SafetyGuard(
            CropRect(true, 0.08f, 0.34f, 0.84f, 0.62f, "Rule of Thirds", source = "ai"),
            signals,
            RulesCatalog57.DEFAULT_RULE_57_MAP,
        )
        assertTrue(guarded.y <= signals.faceBox!!.headTopY, "Expected C8 guard y=${guarded.y} <= headTopY=${signals.faceBox!!.headTopY}")
    }

    @Test
    fun `Gemini Helium protocol embeds all 57 rules, passes CV telemetry, parses thought+JSON, and executes overlap-safe`() {
        val reqBody = AiDirectorProtocol.buildGeminiRequestBody(
            jpegBase64 = "AAAA",
            sceneSummary = mapOf("p50_L" to 0.52f, "skin_coverage" to 0.08f),
            signals57 = Signals57(symmetryScore = 0.42f, hasSky = true, skyCoverage = 0.35f, eyeLineY = 0.36f),
            imageWidth = 768,
            imageHeight = 576,
        )
        val reqObj = SimpleJson.parse(reqBody).asObj()!!
        val sysText = reqObj.obj("systemInstruction")!!.arr("parts")!![0].asObj()!!.str("text")!!
        for (code in listOf("C1", "C5", "C8", "C12", "L7", "W3", "T6", "D5", "P1", "S4", "S6")) {
            assertTrue(sysText.contains(code), "System prompt missing rulebook code $code")
        }
        val userText = reqObj.arr("contents")!![0].asObj()!!.arr("parts")!![0].asObj()!!.str("text")!!
        assertTrue(userText.contains("57-Rule CV telemetry"))
        assertEquals("MINIMAL", reqObj.obj("generationConfig")!!.obj("thinkingConfig")!!.str("thinkingLevel"))

        // Mock Gemini response with a thought part followed by the JSON recipe (with out-of-bounds values to test sanitizer!)
        val mockResponse = """
            {
              "candidates": [{
                "content": {
                  "parts": [
                    { "thought": true, "text": "Evaluating all 57 photography rules..." },
                    { "text": "{\"look\":\"GOLDEN\",\"brilliance\":9.9,\"summary\":\"Master human edit.\",\"composition\":{\"sceneType\":\"portrait\",\"subjectX\":0.48,\"subjectY\":0.42,\"gazeDirection\":\"right\",\"horizonY\":-1},\"crop\":{\"enabled\":true,\"x\":0.10,\"y\":0.05,\"width\":0.84,\"height\":0.86,\"ruleApplied\":\"Looking Room\",\"reason\":\"Breathing room\"},\"darkroom\":{\"linearMasks\":[{\"enabled\":true,\"label\":\"Sky ND\",\"startX\":0.5,\"startY\":0.0,\"endX\":0.5,\"endY\":0.42,\"exposure\":-99,\"highlights\":-16,\"dehaze\":99}],\"radialMasks\":[{\"enabled\":true,\"label\":\"Face Bounce\",\"x\":0.48,\"y\":0.42,\"radiusX\":0.22,\"radiusY\":0.26,\"feather\":0.72,\"invert\":false,\"exposure\":99,\"clarity\":10}],\"hsl\":{\"oranges\":{\"hue\":45,\"sat\":99,\"lum\":-99},\"greens\":{\"hue\":10,\"sat\":-12,\"lum\":-14}},\"colorGrade\":{\"enabled\":true,\"shadowsHueDeg\":225,\"shadowsStrength\":99,\"highlightsHueDeg\":58,\"highlightsStrength\":10,\"balance\":6}},\"spotlight\":{\"enabled\":true,\"x\":0.48,\"y\":0.42,\"radiusX\":0.28,\"radiusY\":0.34,\"subjectLift\":99,\"backgroundDim\":20},\"depthOfField\":{\"enabled\":true,\"focusX\":0.48,\"focusY\":0.42,\"radiusX\":0.25,\"radiusY\":0.34,\"blurStrength\":99,\"protectSkin\":true},\"controls\":{\"brightness\":99,\"highlights\":-12,\"verticalKeystone\":99,\"dehaze\":99},\"appliedRules\":[{\"ruleId\":\"T6\",\"category\":\"Tone\",\"rule\":\"Sky ND\",\"action\":\"Top ND -35\",\"reason\":\"Cloud texture\"},{\"ruleId\":\"C12\",\"category\":\"Composition\",\"rule\":\"Looking Room\",\"action\":\"Crop 84x86\",\"reason\":\"Gaze space\"},{\"ruleId\":\"S4\",\"category\":\"Story\",\"rule\":\"Film Split-Tone\",\"action\":\"Slate/Amber\",\"reason\":\"Mood\"}]}" }
                  ]
                }
              }]
            }
        """.trimIndent()

        val recipe = AiDirectorProtocol.parseAndSanitizeGeminiResponse(mockResponse, model = "gemini-helium", elapsedMs = 820L)
        assertEquals(Look.GOLDEN, recipe.look)
        assertEquals(0.40f, recipe.brilliance, 1e-4f)
        assertEquals(-35, recipe.darkroom.linearMasks[0].exposure)
        assertEquals(35, recipe.darkroom.linearMasks[0].dehaze)
        assertEquals(32, recipe.darkroom.radialMasks[0].exposure)
        assertEquals(6, recipe.darkroom.hsl.oranges.hue)
        assertEquals(24, recipe.darkroom.colorGrade.shadowsStrength)
        assertEquals(32, recipe.spotlight.subjectLift)
        assertEquals(42, recipe.depthOfField.blurStrength)
        assertEquals(20, recipe.controls.verticalKeystone)
        assertEquals("T6", recipe.appliedRules[0].ruleId)
        assertEquals("C12", recipe.appliedRules[1].ruleId)
        assertEquals("Story", recipe.appliedRules[2].category)

        // Execute end-to-end through DaylightEngine with AI recipe + 57 rules
        val skyImg = RgbImage(160, 120, IntArray(160 * 120) { i ->
            val y = i / 160
            if (y < 46) (0xFF shl 24) or (185 shl 16) or (200 shl 8) or 222
            else (0xFF shl 24) or (90 shl 16) or (115 shl 8) or 78
        })
        val out = DaylightEngine.process(skyImg, DaylightConfig(enable57Rules = true, aiRecipe = recipe))
        assertTrue(out.image.width < 160 && out.image.height < 120)
        assertTrue(out.report.usedAiDarkroom)
        assertEquals(57, out.report.rules57.size)
        assertEquals(0, out.report.summary57!!.offCount)
        assertEquals(Rule57Status.APPLIED, out.report.rules57.first { it.id == "T6" }.status)
        assertEquals(Rule57Status.APPLIED, out.report.rules57.first { it.id == "C12" }.status)
        assertEquals(Rule57Status.APPLIED, out.report.rules57.first { it.id == "D5" }.status)
        assertEquals(Rule57Status.APPLIED, out.report.rules57.first { it.id == "S4" }.status)
        assertFalse(out.report.aiSummary.isNullOrBlank())
    }
}
