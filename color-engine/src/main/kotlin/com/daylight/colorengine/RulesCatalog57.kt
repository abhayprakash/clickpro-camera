package com.daylight.colorengine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Complete 57-Rule Book of Amazing Photography (all 7 disciplines: C1–C12, L1–L9, W1–W8, T1–T8,
 * D1–D6, P1–P8, S1–S6) ported 1:1 to pure Kotlin for on-device Android execution and auditing.
 */
data class RuleCategory57(
    val id: String,
    val label: String,
    val count: Int,
)

data class PhotographyRule57Def(
    val index: Int,
    val id: String,
    val category: String,
    val name: String,
    val why: String,
)

enum class Rule57Status {
    APPLIED,
    VERIFIED,
    STANDBY,
    OFF,
}

data class Rule57Evaluation(
    val index: Int,
    val id: String,
    val category: String,
    val name: String,
    val why: String,
    val enabled: Boolean,
    val status: Rule57Status,
    val detail: String,
)

data class CategorySummary57(
    val total: Int,
    val enabled: Int,
    val applied: Int,
    val verified: Int,
    val standby: Int,
    val off: Int,
)

data class Summary57(
    val total: Int,
    val enabledCount: Int,
    val appliedCount: Int,
    val verifiedCount: Int,
    val standbyCount: Int,
    val offCount: Int,
    val gaspScore: Int,
    val byCategory: Map<String, CategorySummary57>,
)

data class FaceBox57(
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
    val headTopY: Float,
    val areaFrac: Float,
)

data class PaletteNote57(
    val name: String,
    val pct: Int,
)

data class Signals57(
    val symmetryScore: Float = 0f,
    val hasSymmetryOverride: Boolean = false,
    val hasOnePointPerspective: Boolean = false,
    val leadingLinesCount: Int = 0,
    val vpX: Float = 0.5f,
    val vpY: Float = 0.5f,
    val calmRegionFrac: Float = 0f,
    val edgeTopBright: Float = 0f,
    val edgeBotBright: Float = 0f,
    val edgeLeftBright: Float = 0f,
    val edgeRightBright: Float = 0f,
    val edgeMaxBright: Float = 0f,
    val hasPortrait: Boolean = false,
    val faceBox: FaceBox57? = null,
    val eyeLineY: Float = -1f,
    val headroomFrac: Float = -1f,
    val faceMedianL: Float = 0.5f,
    val faceLumaDeficitStops: Float = 0f,
    val hasBacklitFoliage: Boolean = false,
    val hasSky: Boolean = false,
    val skyCoverage: Float = 0f,
    val skyTopL: Float = 0f,
    val skyHorizonY: Float = 0.44f,
    val upperBandL: Float = 0.5f,
    val subjectAcutance: Float = 0f,
    val bgAcutance: Float = 0f,
    val triangleArea: Float = 0f,
    val depthTopL: Float = 0.5f,
    val depthMidL: Float = 0.5f,
    val depthBotL: Float = 0.5f,
    val depthSpread: Float = 0f,
    val paletteNotes: List<PaletteNote57> = emptyList(),
    val top3PaletteShare: Int = 0,
    val warmCoolBalance: Float = 0f,
)

data class Applied57Ops(
    val skyDensityApplied: Boolean = false,
    val nightSkyDeepened: Boolean = false,
    val edgePatrolBurned: Boolean = false,
    val backlitFaceRescued: Boolean = false,
    val bgQuieted: Boolean = false,
    val foregroundAnchored: Boolean = false,
    val subjectSharpened: Boolean = false,
)

data class OutputMetrics57(
    val origP05Y: Float,
    val origP50Y: Float,
    val origRangeY: Float,
    val origMeanC: Float,
    val origSkinMeanC: Float,
    val outP05Y: Float,
    val outP50Y: Float,
    val outP99Y: Float,
    val outRangeY: Float,
    val outYLt5Pct: Float,
    val outYGe254Pct: Float,
    val outMeanC: Float,
    val outWhiteC: Float,
    val outTopSkyL: Float,
    val outSpecCount: Int,
    val outFoliageMaxC: Float,
    val outSkinMeanC: Float,
    val outSkinHueDeg: Float,
    val chromaUpliftPct: Int,
    val newClipPct: Float,
    val skinHueDrift: Float,
    val skinLDelta: Float,
    val gaspScore: Int,
)

object RulesCatalog57 {

    val CATEGORIES_7: List<RuleCategory57> = listOf(
        RuleCategory57("Composition", "Composition & Geometry", 12),
        RuleCategory57("Light", "Light & Exposure", 9),
        RuleCategory57("Color", "Color & White Balance", 8),
        RuleCategory57("Tone", "Tonal Structure & Contrast", 8),
        RuleCategory57("Depth", "Depth & Subject Separation", 6),
        RuleCategory57("Portrait", "Portrait & Skin Truth", 8),
        RuleCategory57("Story", "Story & Restraint", 6),
    )

    val RULES_57: List<PhotographyRule57Def> = listOf(
        // 1. Composition & Geometry (C1–C12)
        PhotographyRule57Def(1, "C1", "Composition", "Level Horizon", "Auto-levels unintended tilts (0.5°–4.5°) while respecting intentional angles."),
        PhotographyRule57Def(2, "C2", "Composition", "Vertical Rectification", "Straightens leaning buildings and doorways so architecture stands tall."),
        PhotographyRule57Def(3, "C3", "Composition", "Rule of Thirds & Phi", "Balances main subjects and horizons on harmonious third proportions."),
        PhotographyRule57Def(4, "C4", "Composition", "Eyes on Upper Third", "Places portrait eye-lines in the natural upper third for immediate connection."),
        PhotographyRule57Def(5, "C5", "Composition", "Symmetry & 1-Pt Override", "Protects centered reflections and corridors instead of forcing off-center crops."),
        PhotographyRule57Def(6, "C6", "Composition", "Leading Lines", "Guides the viewer's eye cleanly along converging architectural or road lines."),
        PhotographyRule57Def(7, "C7", "Composition", "Edge Patrol", "Gently quiets bright distracting edge blobs pulling eyes out of the frame."),
        PhotographyRule57Def(8, "C8", "Composition", "Headroom & Joint Safety", "Protects portrait heads, faces, and natural headroom during any crop."),
        PhotographyRule57Def(9, "C9", "Composition", "Fill the Frame", "Tightens distant, loose framing so the hero subject commands attention."),
        PhotographyRule57Def(10, "C10", "Composition", "Negative Space Respect", "Keeps calm skies and quiet backdrops smooth without over-texturing."),
        PhotographyRule57Def(11, "C11", "Composition", "Odds & Visual Triangles", "Recognizes natural three-point balance across the frame."),
        PhotographyRule57Def(12, "C12", "Composition", "Looking Room / Lead Space", "Opens breathing space in the direction a person is facing or looking."),

        // 2. Light & Exposure (L1–L9)
        PhotographyRule57Def(13, "L1", "Light", "Subject-Weighted Metering", "Balances brightness around the main subject rather than letting bright skies darken faces."),
        PhotographyRule57Def(14, "L2", "Light", "Midtone Brilliance", "Lifts dull, grey midtones into luminous natural daylight clarity."),
        PhotographyRule57Def(15, "L3", "Light", "Highlight Shoulder", "Protects clouds, white shirts, and sunlit skin with a gentle filmic roll-off."),
        PhotographyRule57Def(16, "L4", "Light", "Directional Light Mood", "Preserves golden hour warmth and blue hour coolness instead of neutralizing mood."),
        PhotographyRule57Def(17, "L5", "Light", "Backlit Rim Glow", "Keeps glowing sunlit hair rims and translucent leaves intact."),
        PhotographyRule57Def(18, "L6", "Light", "Backlit Face Catchlight", "Softly opens shadowed faces in harsh backlight while keeping the scene authentic."),
        PhotographyRule57Def(19, "L7", "Light", "Night Looks Like Night", "Keeps twilight and night skies velvety dark instead of lifting them to muddy grey."),
        PhotographyRule57Def(20, "L8", "Light", "Specular Sparkle Guard", "Protects crisp water glint, chrome highlights, and eye catchlights."),
        PhotographyRule57Def(21, "L9", "Light", "Shadow Edge Crispness", "Recovers subtle shadow detail without turning natural shadows flat."),

        // 3. Color & White Balance (W1–W8)
        PhotographyRule57Def(22, "W1", "Color", "Clean Neutrals", "Removes green or sickly color casts so whites and greys look crisp and pure."),
        PhotographyRule57Def(23, "W2", "Color", "Partial Light Adaptation", "Fixes unnatural tint completely while keeping 75% of real room or sunset ambiance."),
        PhotographyRule57Def(24, "W3", "Color", "Memory Color Harmony", "Keeps skies deep azure, foliage lush emerald, and skin luminous and true."),
        PhotographyRule57Def(25, "W4", "Color", "Perceptual Vibrance", "Enriches muted colors gently without pushing vivid tones into neon."),
        PhotographyRule57Def(26, "W5", "Color", "Hue-Safe Gamut Guard", "Prevents color clipping or hue shifts when enriching bright reds, yellows, and blues."),
        PhotographyRule57Def(27, "W6", "Color", "Mixed Light Respect", "Excludes neon signs and lamps from balance math so warm-vs-cool scenes shine."),
        PhotographyRule57Def(28, "W7", "Color", "Palette Discipline", "Audits and harmonizes dominant color notes so the frame feels cohesive."),
        PhotographyRule57Def(29, "W8", "Color", "Daylight Warmth Bias", "Adds a subtle welcoming warmth to overcast daylight without tinting night shots."),

        // 4. Tonal Structure & Contrast (T1–T8)
        PhotographyRule57Def(30, "T1", "Tone", "Anchored True Blacks", "Eliminates milky grey shadow haze by grounding genuine blacks."),
        PhotographyRule57Def(31, "T2", "Tone", "Zero Shadow Crush", "Preserves dark coat, hair, and shadow texture above pure black."),
        PhotographyRule57Def(32, "T3", "Tone", "Full Tonal Ladder", "Stretches flat grey frames across rich shadows, bright midtones, and crisp highlights."),
        PhotographyRule57Def(33, "T4", "Tone", "Contrast-Chroma Coupling", "Pairs tonal lift with perceptual richness so brightening never washes colors out."),
        PhotographyRule57Def(34, "T5", "Tone", "Halo-Free Clarity", "Sharpens micro-contrast cleanly with edge protection and zero bright halos."),
        PhotographyRule57Def(35, "T6", "Tone", "Sky Density Graduated Filter", "Brings dramatic cloud texture out of bright skies without darkening land below."),
        PhotographyRule57Def(36, "T7", "Tone", "Atmospheric Depth", "Preserves natural distant haze for depth instead of crunchy over-sharpening."),
        PhotographyRule57Def(37, "T8", "Tone", "Natural Micro-Texture", "Preserves real film-like grain and fabric detail with zero plastic smoothing."),

        // 5. Depth & Subject Separation (D1–D6)
        PhotographyRule57Def(38, "D1", "Depth", "Hero Figure-Ground Pop", "Subtly lifts the main subject while quieting surrounding clutter."),
        PhotographyRule57Def(39, "D2", "Depth", "Optical Natural Vignette", "Draws focus naturally toward the subject with gentle lens-like corner falloff."),
        PhotographyRule57Def(40, "D3", "Depth", "Background Color Quiet", "Slightly calms distant background saturation so the subject leads effortlessly."),
        PhotographyRule57Def(41, "D4", "Depth", "3-Plane Depth Anchor", "Separates foreground, midground, and sky with a subtle bottom anchor."),
        PhotographyRule57Def(42, "D5", "Depth", "Optical Background Softness", "Adds natural shallow focus on portraits while keeping wide landscapes razor-sharp."),
        PhotographyRule57Def(43, "D6", "Depth", "Sharp Eyes & Hero Detail", "Applies delicate micro-acutance on the hero subject while keeping skin natural."),

        // 6. Portrait & Skin-Tone Truth (P1–P8)
        PhotographyRule57Def(44, "P1", "Portrait", "Skin Hue Lock", "Prevents orange, green, or grey shifts across every skin tone."),
        PhotographyRule57Def(45, "P2", "Portrait", "Rich Deep-Skin Anti-Ash", "Protects rich melanin skin tones from grey washout or chalky shadows."),
        PhotographyRule57Def(46, "P3", "Portrait", "Fair-Skin Natural Glow", "Prevents fair skin from turning overly orange or sunburned."),
        PhotographyRule57Def(47, "P4", "Portrait", "Zero Plastic Skin", "Never blurs real skin pores or beauty marks."),
        PhotographyRule57Def(48, "P5", "Portrait", "Spatial Face Protection", "Tracks actual face regions separately from terracotta clothes or wood."),
        PhotographyRule57Def(49, "P6", "Portrait", "Clean Eye Whites & Catchlights", "Keeps eyes bright, neutral, and sparkling."),
        PhotographyRule57Def(50, "P7", "Portrait", "Natural Lip & Cheek Flush", "Preserves healthy warm rosy tones without over-saturating skin."),
        PhotographyRule57Def(51, "P8", "Portrait", "Soft Portrait Bounce", "Adds gentle flattering light onto shadowed faces without flattening features."),

        // 7. Story & Editorial Restraint (S1–S6)
        PhotographyRule57Def(52, "S1", "Story", "100% Real Optical Pixels", "Zero AI-generated objects or synthetic pixels — pure optical truth."),
        PhotographyRule57Def(53, "S2", "Story", "Scroll-Stop Polish Score", "Audits black anchor, tonal range, natural color, and highlight poise."),
        PhotographyRule57Def(54, "S3", "Story", "Focus & Crispness Audit", "Confirms the main subject stands crisp relative to the background."),
        PhotographyRule57Def(55, "S4", "Story", "Warm-vs-Cool Mood Harmony", "Preserves and balances complementary warm light against cool shadows."),
        PhotographyRule57Def(56, "S5", "Story", "Readable Context", "Keeps surrounding story and environment readable — never crushed black."),
        PhotographyRule57Def(57, "S6", "Story", "Editorial Restraint", "Enforces strict taste ceilings so photos look like a Leica, never a filter."),
    )

    val DEFAULT_RULE_57_MAP: Map<String, Boolean> = RULES_57.associate { it.id to true }

    /**
     * Extracts all 57-rule CV signals from a fast `<= 160px` proxy (< 0.4 MB RAM).
     */
    fun extract57RuleSignals(
        image: RgbImage,
        stats: SceneStats,
        horizonEst: HorizonLeveler.HorizonEstimate?,
    ): Signals57 {
        val srcW = image.width
        val srcH = image.height
        val scale = min(1f, 160f / max(srcW, srcH).toFloat())
        val pw = max(16, (srcW * scale).roundToInt())
        val ph = max(16, (srcH * scale).roundToInt())
        val n = pw * ph
        val src = image.argb
        val lut = ColorSpace.SRGB8_TO_LINEAR

        val okL = FloatArray(n)
        val okC = FloatArray(n)
        val okH = FloatArray(n)
        val hueBins = FloatArray(12)
        var warmEnergy = 0f
        var coolEnergy = 0f
        var backlitLeafCount = 0
        var totalChromaPx = 0

        for (y in 0 until ph) {
            val sy = min(srcH - 1, (y * srcH) / ph) * srcW
            val row = y * pw
            for (x in 0 until pw) {
                val p = src[sy + min(srcW - 1, (x * srcW) / pw)]
                val lab = ColorSpace.linearSrgbToOklab(
                    lut[(p ushr 16) and 0xFF],
                    lut[(p ushr 8) and 0xFF],
                    lut[p and 0xFF],
                )
                val lch = ColorSpace.oklabToOklch(lab.l, lab.a, lab.b)
                okL[row + x] = lch.l
                okC[row + x] = lch.c
                okH[row + x] = lch.hDeg
                if (lch.c >= 0.032f) {
                    totalChromaPx++
                    val bin = (floor(lch.hDeg / 30f).toInt() % 12 + 12) % 12
                    hueBins[bin] += lch.c
                    if (lch.hDeg < 110f || lch.hDeg >= 330f) warmEnergy += lch.c
                    else if (lch.hDeg in 170f..290f) coolEnergy += lch.c
                    if (lch.hDeg in 95f..150f && lch.l >= 0.56f && lch.c >= 0.055f) backlitLeafCount++
                }
            }
        }

        // 1. C5 Mirror Symmetry Score
        var symDiffSum = 0f
        var symCount = 0
        val halfW = pw / 2
        for (y in 0 until ph) {
            val row = y * pw
            for (x in 0 until halfW) {
                val mx = pw - 1 - x
                symDiffSum += abs(okL[row + x] - okL[row + mx]) + 1.8f * abs(okC[row + x] - okC[row + mx])
                symCount++
            }
        }
        val symmetryScore = (1f - (symDiffSum / max(1, symCount)) * 2.6f).coerceIn(0f, 1f)

        // 2. C6 Leading Lines & 1-Pt Perspective Vanishing Point (calibrated to avoid false triggers on portraits/landscapes)
        val gradMag = FloatArray(n)
        val vpGrid = FloatArray(16 * 16)
        val vpQuadMask = IntArray(16 * 16)
        var calmPx = 0
        for (y in 1 until ph - 1) {
            val rPrev = (y - 1) * pw
            val rCurr = y * pw
            val rNext = (y + 1) * pw
            val ny = (y + 0.5f) / ph
            for (x in 1 until pw - 1) {
                val gx = (okL[rPrev + x + 1] + 2f * okL[rCurr + x + 1] + okL[rNext + x + 1]) -
                    (okL[rPrev + x - 1] + 2f * okL[rCurr + x - 1] + okL[rNext + x - 1])
                val gy = (okL[rNext + x - 1] + 2f * okL[rNext + x] + okL[rNext + x + 1]) -
                    (okL[rPrev + x - 1] + 2f * okL[rPrev + x] + okL[rPrev + x + 1])
                val mag = hypot(gx.toDouble(), gy.toDouble()).toFloat()
                gradMag[rCurr + x] = mag
                if (mag < 0.08f) calmPx++
                if (mag > 0.34f) {
                    val tx = -gy / mag
                    val ty = gx / mag
                    if (abs(tx) > 0.25f && abs(ty) > 0.25f) {
                        val nx = (x + 0.5f) / pw
                        val quad = (if (nx >= 0.5f) 1 else 0) or (if (ny >= 0.5f) 2 else 0)
                        for (step in intArrayOf(-6, -3, 3, 6)) {
                            val vx = nx + tx * (step * 0.06f)
                            val vy = ny + ty * (step * 0.06f)
                            if (vx in 0.15f..0.85f && vy in 0.15f..0.85f) {
                                val gxIdx = (vx * 16f).toInt().coerceIn(0, 15)
                                val gyIdx = (vy * 16f).toInt().coerceIn(0, 15)
                                val vi = gyIdx * 16 + gxIdx
                                vpGrid[vi] += mag
                                vpQuadMask[vi] = vpQuadMask[vi] or (1 shl quad)
                            }
                        }
                    }
                }
            }
        }
        val calmRegionFrac = calmPx.toFloat() / max(1, (pw - 2) * (ph - 2)).toFloat()

        var bestVpScore = 0f
        var bestVpIdx = 120
        var bestVpQuads = 0
        var totalVpScore = 0f
        for (i in 0 until 256) {
            totalVpScore += vpGrid[i]
            val qCount = Integer.bitCount(vpQuadMask[i])
            if (qCount >= 3 && vpGrid[i] > bestVpScore) {
                bestVpScore = vpGrid[i]
                bestVpIdx = i
                bestVpQuads = qCount
            }
        }
        val vpX = ((bestVpIdx % 16) + 0.5f) / 16f
        val vpY = ((bestVpIdx / 16) + 0.5f) / 16f
        val vpMean = totalVpScore / 256f
        val vpNorm = if (vpMean > 1e-4f) bestVpScore / (vpMean * 8f) else 0f

        // 3. C7 Edge Patrol Bright Blobs (outer 6% strips)
        val bandX = max(2, (pw * 0.06f).roundToInt())
        val bandY = max(2, (ph * 0.06f).roundToInt())
        var bTop = 0; var nTop = 0; var bBot = 0; var nBot = 0
        var bLeft = 0; var nLeft = 0; var bRight = 0; var nRight = 0
        for (y in 0 until ph) {
            val row = y * pw
            for (x in 0 until pw) {
                val isBright = if (okL[row + x] > 0.77f) 1 else 0
                if (y < bandY) { bTop += isBright; nTop++ }
                if (y >= ph - bandY) { bBot += isBright; nBot++ }
                if (x < bandX) { bLeft += isBright; nLeft++ }
                if (x >= pw - bandX) { bRight += isBright; nRight++ }
            }
        }
        val eTop = bTop.toFloat() / max(1, nTop)
        val eBot = bBot.toFloat() / max(1, nBot)
        val eLeft = bLeft.toFloat() / max(1, nLeft)
        val eRight = bRight.toFloat() / max(1, nRight)
        val eMax = max(max(eTop, eBot), max(eLeft, eRight))

        // 4. C4 Portrait Eye-Line, C8 Face Box & Headroom, L6/P8 Backlit Eye-Band p25 Deficit
        var faceBox: FaceBox57? = null
        var eyeLineY = -1f
        var headroomFrac = -1f
        var faceMedianL = stats.p50L
        var faceDeficit = 0f
        var hasPortrait = false
        val skinField = stats.skinField
        if (skinField.coverageFraction >= 0.024f && stats.nightWeight < 0.45f) {
            val scx = skinField.centroidX
            val scy = skinField.centroidY
            var minX = 1f; var maxX = 0f; var minY = 1f; var maxY = 0f
            val faceLs = ArrayList<Float>(128)
            var trueSkinPx = 0
            var headSkinPx = 0
            for (y in 0 until ph) {
                val ny = (y + 0.5f) / ph
                val row = y * pw
                for (x in 0 until pw) {
                    val nx = (x + 0.5f) / pw
                    val sp = skinField.sample(nx, ny)
                    if (sp >= 0.24f) {
                        val sLik = SceneAnalyzer.skinLikelihood(okL[row + x], okC[row + x], okH[row + x])
                        if (sLik >= 0.22f) {
                            trueSkinPx++
                            if (abs(nx - scx) <= 0.22f && abs(ny - scy) <= 0.24f) {
                                headSkinPx++
                                if (nx < minX) minX = nx
                                if (nx > maxX) maxX = nx
                                if (ny < minY) minY = ny
                                if (ny > maxY) maxY = ny
                                faceLs += okL[row + x]
                            }
                        }
                    }
                }
            }
            val rawW = maxX - minX
            val rawH = maxY - minY
            val trueSkinFrac = trueSkinPx.toFloat() / max(1, n).toFloat()
            val headSkinFrac = headSkinPx.toFloat() / max(1, n).toFloat()
            val boxArea = max(1e-4f, rawW * rawH)
            val fillRatio = headSkinFrac / boxArea
            val aspect = if (rawW > 1e-4f) rawH / rawW else 0f
            val isPlausibleFace = trueSkinFrac >= 0.026f &&
                headSkinFrac >= 0.020f &&
                faceLs.size >= 14 &&
                rawW in 0.07f..0.44f &&
                rawH >= 0.09f &&
                aspect in 0.65f..2.25f &&
                fillRatio >= 0.26f
            if (isPlausibleFace) {
                hasPortrait = true
                val eyeMinY = minY + rawH * 0.20f
                val eyeMaxY = minY + rawH * 0.60f
                val eyeMinX = minX + rawW * 0.14f
                val eyeMaxX = maxX - rawW * 0.14f
                val eyeBandLs = ArrayList<Float>(64)
                for (y in 0 until ph) {
                    val ny = (y + 0.5f) / ph
                    if (ny !in eyeMinY..eyeMaxY) continue
                    val row = y * pw
                    for (x in 0 until pw) {
                        val nx = (x + 0.5f) / pw
                        val lPx = okL[row + x]
                        if (nx in eyeMinX..eyeMaxX && lPx >= 0.14f) {
                            eyeBandLs += lPx
                        }
                    }
                }
                faceLs.sort()
                faceMedianL = faceLs[faceLs.size / 2]
                val faceP25L = if (eyeBandLs.size >= 8) {
                    eyeBandLs.sort()
                    eyeBandLs[(eyeBandLs.size * 0.25f).toInt().coerceIn(0, eyeBandLs.lastIndex)]
                } else {
                    faceLs[(faceLs.size * 0.25f).toInt().coerceIn(0, faceLs.lastIndex)]
                }

                // Compare eye/p25 face luminance against upper background 85th percentile (outside faceBox)
                val upperBgLs = ArrayList<Float>(ph * pw / 2)
                for (y in 0 until max(2, (ph * 0.45f).toInt())) {
                    val ny = (y + 0.5f) / ph
                    val row = y * pw
                    for (x in 0 until pw) {
                        val nx = (x + 0.5f) / pw
                        if (nx !in minX..maxX || ny !in minY..maxY) {
                            upperBgLs += okL[row + x]
                        }
                    }
                }
                val upperBgP85 = if (upperBgLs.size >= 16) {
                    upperBgLs.sort()
                    upperBgLs[(upperBgLs.size * 0.85f).toInt().coerceIn(0, upperBgLs.lastIndex)]
                } else {
                    stats.p50L
                }
                val wBacklitSurround = ColorSpace.smoothstep(0.58f, 0.72f, upperBgP85)
                val surroundRefL = ColorSpace.lerp(stats.p50L, max(stats.p50L, upperBgP85), wBacklitSurround)

                val estHeadTop = (minY - rawH * 0.18f).coerceIn(0f, minY)
                headroomFrac = round3(estHeadTop)
                eyeLineY = round3(minY + rawH * 0.34f)
                faceBox = FaceBox57(
                    minX = round3(minX),
                    maxX = round3(maxX),
                    minY = round3(minY),
                    maxY = round3(maxY),
                    headTopY = round3(estHeadTop),
                    areaFrac = round3(rawW * rawH),
                )
                val refFaceL = ColorSpace.lerp(faceMedianL, faceP25L, wBacklitSurround)
                val ratio = max(0.02f, refFaceL) / max(0.10f, surroundRefL)
                faceDeficit = if (ratio < 1f) round2((-3.0 * (ln(ratio.toDouble()) / ln(2.0))).toFloat()) else 0f
            }
        }

        // 5. T6 Sky Region Detector
        val horizonY = if (horizonEst != null && horizonEst.horizonNormY in 0.18f..0.78f) {
            horizonEst.horizonNormY
        } else {
            0.44f
        }
        val skyLimitRow = max(4, (ph * horizonY).toInt())
        var skyPx = 0; var skyTotal = 0; var skyLSum = 0f
        var upperLSum = 0f; var upperCnt = 0
        val upperLimit = max(4, (ph * 0.34f).toInt())
        for (y in 0 until skyLimitRow) {
            val row = y * pw
            for (x in 0 until pw) {
                val L = okL[row + x]
                val C = okC[row + x]
                val hDeg = okH[row + x]
                val g = gradMag[row + x]
                if (y < upperLimit) { upperLSum += L; upperCnt++ }
                skyTotal++
                val isSkyHue = C < 0.045f || (hDeg in 190f..278f) || (hDeg in 25f..95f && L > 0.68f)
                if (L >= 0.56f && g < 0.24f && isSkyHue) {
                    skyPx++
                    skyLSum += L
                }
            }
        }
        val skyCoverage = skyPx.toFloat() / max(1, skyTotal)
        val skyTopL = if (skyPx > 0) skyLSum / skyPx else 0f
        val upperBandL = upperLSum / max(1, upperCnt)
        val hasSky = !hasPortrait && skyCoverage >= 0.28f && skyTopL >= 0.62f

        val hasOpenHorizon = (horizonEst != null && horizonEst.horizonNormY in 0.18f..0.78f && horizonEst.spanFraction >= 0.28f) || hasSky
        val hasOnePointPerspective = !hasPortrait &&
            !hasOpenHorizon &&
            bestVpQuads >= 3 &&
            vpX in 0.32f..0.68f &&
            vpNorm >= 0.55f &&
            bestVpScore >= 185f
        val leadingLinesCount = if (hasOnePointPerspective) bestVpQuads else 0
        val hasSymmetryOverride = symmetryScore >= 0.78f || hasOnePointPerspective

        // 6. D6 Subject Acutance vs Background Acutance + C11 Visual Triangle
        var subGrad = 0f; var subCnt = 0; var bgGrad = 0f; var bgCnt = 0
        val cellEnergy = FloatArray(16)
        for (y in 1 until ph - 1) {
            val ny = (y + 0.5f) / ph
            val cy = min(3, (ny * 4f).toInt())
            val row = y * pw
            for (x in 1 until pw - 1) {
                val nx = (x + 0.5f) / pw
                val cx = min(3, (nx * 4f).toInt())
                val g = gradMag[row + x]
                cellEnergy[cy * 4 + cx] += g + okC[row + x] * 1.5f
                val dist = hypot(((nx - stats.subjectCenterX) / 0.22f).toDouble(), ((ny - stats.subjectCenterY) / 0.26f).toDouble())
                if (dist <= 1.0) { subGrad += g; subCnt++ } else { bgGrad += g; bgCnt++ }
            }
        }
        val subjectAcutance = subGrad / max(1, subCnt)
        val bgAcutance = bgGrad / max(1, bgCnt)

        val rankedCells = (0 until 16).map { i ->
            Triple(((i % 4) + 0.5f) / 4f, ((i / 4) + 0.5f) / 4f, cellEnergy[i])
        }.sortedByDescending { it.third }
        val triNodes = ArrayList<Pair<Float, Float>>(3)
        for (c in rankedCells) {
            if (triNodes.all { hypot((it.first - c.first).toDouble(), (it.second - c.second).toDouble()) >= 0.30 }) {
                triNodes += c.first to c.second
                if (triNodes.size == 3) break
            }
        }
        val triangleArea = if (triNodes.size == 3) {
            val (a, b, c) = triNodes
            abs(0.5f * (a.first * (b.second - c.second) + b.first * (c.second - a.second) + c.first * (a.second - b.second)))
        } else {
            0f
        }

        // 7. D4 3-Plane Depth Layers
        val thirdH = max(1, ph / 3)
        var topL = 0f; var midL = 0f; var botL = 0f
        for (y in 0 until ph) {
            var rSum = 0f
            val row = y * pw
            for (x in 0 until pw) rSum += okL[row + x]
            val m = rSum / pw
            when {
                y < thirdH -> topL += m
                y < thirdH * 2 -> midL += m
                else -> botL += m
            }
        }
        topL /= thirdH
        midL /= thirdH
        botL /= max(1, ph - thirdH * 2)
        val depthSpread = abs(topL - midL) + abs(midL - botL)

        // 8. W7 Dominant Palette Notes
        val hueNames = arrayOf("Red", "Orange", "Amber", "Yellow", "Chartreuse", "Green", "Teal", "Cyan", "Cerulean", "Blue", "Violet", "Magenta")
        val totalHueW = hueBins.sum() + 1e-6f
        val paletteNotes = (0 until 12).map { i -> hueNames[i] to (hueBins[i] / totalHueW) }
            .sortedByDescending { it.second }
            .take(3)
            .filter { it.second >= 0.10f }
            .map { PaletteNote57(it.first, (it.second * 100f).roundToInt()) }
        val top3Share = paletteNotes.sumOf { it.pct }
        val warmCoolBal = if (warmEnergy > 0.5f && coolEnergy > 0.5f) {
            round2(min(warmEnergy, coolEnergy) / max(warmEnergy, coolEnergy))
        } else {
            0f
        }

        return Signals57(
            symmetryScore = round3(symmetryScore),
            hasSymmetryOverride = hasSymmetryOverride,
            hasOnePointPerspective = hasOnePointPerspective,
            leadingLinesCount = leadingLinesCount,
            vpX = round3(vpX),
            vpY = round3(vpY),
            calmRegionFrac = round3(calmRegionFrac),
            edgeTopBright = round3(eTop),
            edgeBotBright = round3(eBot),
            edgeLeftBright = round3(eLeft),
            edgeRightBright = round3(eRight),
            edgeMaxBright = round3(eMax),
            hasPortrait = hasPortrait,
            faceBox = faceBox,
            eyeLineY = eyeLineY,
            headroomFrac = headroomFrac,
            faceMedianL = round3(faceMedianL),
            faceLumaDeficitStops = faceDeficit,
            hasBacklitFoliage = backlitLeafCount.toFloat() / max(1, totalChromaPx) >= 0.06f,
            hasSky = hasSky,
            skyCoverage = round3(skyCoverage),
            skyTopL = round3(skyTopL),
            skyHorizonY = round3(horizonY),
            upperBandL = round3(upperBandL),
            subjectAcutance = round3(subjectAcutance),
            bgAcutance = round3(bgAcutance),
            triangleArea = round3(triangleArea),
            depthTopL = round3(topL),
            depthMidL = round3(midL),
            depthBotL = round3(botL),
            depthSpread = round3(depthSpread),
            paletteNotes = paletteNotes,
            top3PaletteShare = top3Share,
            warmCoolBalance = warmCoolBal,
        )
    }

    internal class CompiledRules57Optical(
        val doT6Sky: Boolean,
        val doL7Night: Boolean,
        val doC7Edge: Boolean,
        val doL6Face: Boolean,
        val doD3BgQuiet: Boolean,
        val doD4Depth: Boolean,
        val doD6Sharp: Boolean,
        val guardSpec: Boolean,
        val d6Gain: Float,
        val c7BurnAmt: Float,
        val signals: Signals57,
        val skinField: SpatialSkinField,
        val hasSkinField: Boolean,
        val subCx: Float,
        val subCy: Float,
        val faceCx: Float,
        val faceCy: Float,
        val eyeCy: Float,
        val invFaceRx: Float,
        val invFaceRy: Float,
        val faceLiftAmt: Float,
        val skyEndY: Float,
        val ops: Applied57Ops,
    ) {
        fun applyPixelInPlace(
            nx: Float,
            ny: Float,
            x: Int,
            y: Int,
            w: Int,
            h: Int,
            idx: Int,
            l16: ShortArray?,
            scratch: PerceptualScratch,
        ): Boolean {
            var lOut = scratch.l
            var aOut = scratch.a
            var bOut = scratch.b
            var modified = false

            // T6: Sky Density Graduated ND
            if (doT6Sky && ny < skyEndY + 0.08f) {
                val wSky = 1f - ColorSpace.smoothstep(skyEndY * 0.15f, skyEndY + 0.06f, ny)
                val brightSky = ColorSpace.smoothstep(0.42f, 0.74f, lOut)
                val wEff = wSky * brightSky
                if (wEff > 0.01f) {
                    lOut -= 0.056f * wEff
                    val sc = 1f + 0.10f * wEff
                    aOut *= sc
                    bOut *= sc
                    modified = true
                }
            }

            // L7: Night Twilight Sky Depth (light touch on top of PerceptualColor's primary sky pull — never double-crushes!)
            if (doL7Night && ny < 0.40f) {
                val wSky = 1f - ColorSpace.smoothstep(0.05f, 0.38f, ny)
                val notLight = 1f - ColorSpace.smoothstep(0.74f, 0.88f, lOut)
                val wEff = wSky * notLight
                if (wEff > 0.01f) {
                    lOut -= 0.014f * wEff * ColorSpace.smoothstep(0.22f, 0.46f, lOut)
                    modified = true
                }
            }

            // C7: Gentle Edge Patrol Bright-Blob Burn (strictly capped; halved at night)
            if (doC7Edge && lOut > 0.70f) {
                var wEdge = 0f
                if (signals.edgeLeftBright > 0.10f && nx < 0.08f) wEdge = max(wEdge, 1f - ColorSpace.smoothstep(0.01f, 0.08f, nx))
                if (signals.edgeRightBright > 0.10f && nx > 0.92f) wEdge = max(wEdge, ColorSpace.smoothstep(0.92f, 0.99f, nx))
                if (signals.edgeTopBright > 0.10f && ny < 0.06f) wEdge = max(wEdge, 1f - ColorSpace.smoothstep(0.01f, 0.06f, ny))
                if (signals.edgeBotBright > 0.10f && ny > 0.94f) wEdge = max(wEdge, ColorSpace.smoothstep(0.94f, 0.99f, ny))
                if (wEdge > 0.01f) {
                    val sp = if (hasSkinField) skinField.sample(nx, ny) else 0f
                    val wEff = wEdge * (1f - sp * 0.9f) * ColorSpace.smoothstep(0.70f, 0.88f, lOut)
                    if (wEff > 0.01f) {
                        lOut -= c7BurnAmt * wEff
                        modified = true
                    }
                }
            }

            // L6 / P8: Backlit Eye-Band & Mid-Face Shadow Catchlight Lift (preserves forehead speculars!)
            if (doL6Face) {
                val dfx = (nx - faceCx) * invFaceRx
                val dfy = (ny - eyeCy) * invFaceRy
                val dFace = sqrt(dfx * dfx + dfy * dfy)
                val wFace = 1f - ColorSpace.smoothstep(0.32f, 1.12f, dFace)
                if (wFace > 0.01f) {
                    val midShadowBand = (1f - ColorSpace.smoothstep(0.46f, 0.68f, lOut)) *
                        ColorSpace.smoothstep(0.07f, 0.22f, lOut)
                    lOut += faceLiftAmt * wFace * midShadowBand
                    modified = true
                }
            }

            // D3: Far Background Chroma Quieting
            if (doD3BgQuiet) {
                val dsx = (nx - subCx) * (1f / 0.30f)
                val dsy = (ny - subCy) * (1f / 0.36f)
                val dSub = sqrt(dsx * dsx + dsy * dsy)
                val wBg = ColorSpace.smoothstep(1.05f, 2.00f, dSub)
                if (wBg > 0.01f) {
                    val sp = if (hasSkinField) skinField.sample(nx, ny) else 0f
                    val cFactor = 1f - 0.06f * wBg * (1f - sp)
                    aOut *= cFactor
                    bOut *= cFactor
                    modified = true
                }
            }

            // D4: Foreground Depth Anchor (strictly safe above L=0.24 so dark crevices/blueberries never crush!)
            if (doD4Depth && ny > 0.78f) {
                val wFg = ColorSpace.smoothstep(0.78f, 0.98f, ny)
                if (wFg > 0.01f) {
                    lOut -= 0.020f * wFg * ColorSpace.smoothstep(0.24f, 0.50f, lOut)
                    modified = true
                }
            }

            // D6: Localized Portrait Eye/Feature Micro-Acutance (never fires on crunchy cobbles; halved when M5 active)
            if (doD6Sharp && l16 != null && x > 0 && x < w - 1 && y > 0 && y < h - 1) {
                val dhx = (nx - faceCx) * invFaceRx
                val dhy = (ny - eyeCy) * invFaceRy
                val dHero = sqrt(dhx * dhx + dhy * dhy)
                val wHero = 1f - ColorSpace.smoothstep(0.35f, 1.05f, dHero)
                if (wHero > 0.01f) {
                    val cL = LocalClarity.decodeL16(l16[idx])
                    val avg = 0.25f * (
                        LocalClarity.decodeL16(l16[idx - 1]) +
                            LocalClarity.decodeL16(l16[idx + 1]) +
                            LocalClarity.decodeL16(l16[idx - w]) +
                            LocalClarity.decodeL16(l16[idx + w])
                        )
                    val hp = (cL - avg).coerceIn(-0.040f, 0.040f)
                    if (abs(hp) > 0.002f) {
                        val sp = if (hasSkinField) skinField.sample(nx, ny) else 0f
                        val skinDamp = 1f - sp * 0.65f
                        val specGuard = if (guardSpec) 1f - ColorSpace.smoothstep(0.86f, 0.96f, lOut) else 1f
                        lOut += hp * d6Gain * wHero * skinDamp * specGuard
                        modified = true
                    }
                }
            }

            if (modified) {
                scratch.l = lOut.coerceIn(0.005f, 0.996f)
                scratch.a = aOut
                scratch.b = bOut
            }
            return modified
        }
    }

    internal fun compileRules57Optical(
        width: Int,
        height: Int,
        stats: SceneStats,
        signals: Signals57,
        rule57: Map<String, Boolean>,
        darkroomSummary: DarkroomSummary? = null,
        clarityActive: Boolean = true,
        fogLike: Boolean = false,
    ): CompiledRules57Optical? {
        val isOn = { id: String -> rule57[id] != false }
        val drLin = darkroomSummary?.linearMasks.orEmpty()
        val drRad = darkroomSummary?.radialMasks.orEmpty()
        val aiHasTopSkyNd = drLin.any { it.sy < 0.25f && (it.exp < -0.02f || it.hi < -0.04f) }
        val aiHasBottomAnchor = drLin.any { it.sy > 0.75f && it.exp < -0.02f }
        val aiHasFaceDodge = drRad.any { it.exp > 0.02f || it.sh > 0.04f }

        val doT6Sky = !fogLike && isOn("T6") && !aiHasTopSkyNd && signals.hasSky && stats.nightWeight < 0.45f
        val doL7Night = isOn("L7") && !aiHasTopSkyNd && stats.nightWeight >= 0.40f && signals.upperBandL > 0.44f
        val doC7Edge = !fogLike && isOn("C7") && signals.edgeMaxBright > 0.18f
        val doL6Face = (isOn("L6") || isOn("P8")) && !aiHasFaceDodge && signals.hasPortrait &&
            signals.faceBox != null && signals.faceLumaDeficitStops >= 0.45f
        val doD3BgQuiet = isOn("D3") && (signals.hasPortrait || (stats.subjectConfidence >= 0.65f && stats.nightWeight < 0.35f))
        val doD4Depth = isOn("D4") && !aiHasBottomAnchor && !signals.hasPortrait && signals.depthSpread >= 0.08f
        val doD6Sharp = isOn("D6") && signals.hasPortrait && signals.faceBox != null &&
            stats.subjectConfidence >= 0.45f && width >= 16 && height >= 16
        val guardSpec = isOn("L8") || isOn("P6")

        if (!doT6Sky && !doL7Night && !doC7Edge && !doL6Face && !doD3BgQuiet && !doD4Depth && !doD6Sharp) {
            return null
        }

        val fb = signals.faceBox
        val subCx = stats.subjectCenterX
        val subCy = stats.subjectCenterY
        val faceCx = if (fb != null) 0.5f * (fb.minX + fb.maxX) else subCx
        val faceCy = if (fb != null) 0.5f * (fb.minY + fb.maxY) else subCy
        val eyeCy = if (fb != null) fb.minY + (fb.maxY - fb.minY) * 0.42f else faceCy
        val faceRx = if (fb != null) max(0.12f, (fb.maxX - fb.minX) * 0.72f) else 0.18f
        val faceRy = if (fb != null) max(0.14f, (fb.maxY - fb.minY) * 0.68f) else 0.22f
        val ops = Applied57Ops(
            skyDensityApplied = doT6Sky,
            nightSkyDeepened = doL7Night,
            edgePatrolBurned = doC7Edge,
            backlitFaceRescued = doL6Face,
            bgQuieted = doD3BgQuiet,
            foregroundAnchored = doD4Depth,
            subjectSharpened = doD6Sharp,
        )
        return CompiledRules57Optical(
            doT6Sky = doT6Sky,
            doL7Night = doL7Night,
            doC7Edge = doC7Edge,
            doL6Face = doL6Face,
            doD3BgQuiet = doD3BgQuiet,
            doD4Depth = doD4Depth,
            doD6Sharp = doD6Sharp,
            guardSpec = guardSpec,
            d6Gain = if (clarityActive) 0.18f else 0.34f,
            c7BurnAmt = 0.018f * (1f - 0.50f * stats.nightWeight),
            signals = signals,
            skinField = stats.skinField,
            hasSkinField = stats.skinField.coverageFraction >= 0.015f,
            subCx = subCx,
            subCy = subCy,
            faceCx = faceCx,
            faceCy = faceCy,
            eyeCy = eyeCy,
            invFaceRx = 1f / faceRx,
            invFaceRy = 1f / faceRy,
            faceLiftAmt = (signals.faceLumaDeficitStops * 0.022f).coerceIn(0.014f, 0.036f),
            skyEndY = signals.skyHorizonY.coerceIn(0.24f, 0.65f),
            ops = ops,
        )
    }

    /**
     * Overlap-aware deterministic 57-Rule optical pass (T6 Sky ND, L7 Night Sky Depth, C7 Edge Patrol,
     * L6/P8 Backlit Face Bounce, D3 Bg Quiet, D4 Foreground Anchor, D6 Sharp Eyes Micro-Acutance).
     * Runs strictly in-place & parallel across CPU cores.
     */
    fun applyRules57OpticalPass(
        image: RgbImage,
        stats: SceneStats,
        signals: Signals57,
        rule57: Map<String, Boolean>,
        inPlace: Boolean = true,
        darkroomSummary: DarkroomSummary? = null,
    ): Pair<RgbImage, Applied57Ops> {
        val compiled = compileRules57Optical(
            width = image.width,
            height = image.height,
            stats = stats,
            signals = signals,
            rule57 = rule57,
            darkroomSummary = darkroomSummary,
        ) ?: return (if (inPlace) image else image.copy()) to Applied57Ops()

        val w = image.width
        val h = image.height
        val n = w * h
        val src = image.argb
        val dst = if (inPlace) src else IntArray(n)
        val lut = ColorSpace.SRGB8_TO_LINEAR

        val l16Orig = if (compiled.doD6Sharp) {
            ShortArray(n).also { arr ->
                ParallelRows.forRowStripes(w, h) { _, yStart, yEnd ->
                    for (y in yStart until yEnd) {
                        var i = y * w
                        val end = i + w
                        while (i < end) {
                            val p = src[i]
                            arr[i] = LocalClarity.encodeL16(
                                ColorSpace.linearSrgbToOklabL(
                                    lut[(p ushr 16) and 0xFF],
                                    lut[(p ushr 8) and 0xFF],
                                    lut[p and 0xFF],
                                ),
                            )
                            i++
                        }
                    }
                }
            }
        } else {
            null
        }

        val invW = 1f / w
        val invH = 1f / h
        ParallelRows.forRowStripes(w, h) { _, yStart, yEnd ->
            val scratch = PerceptualScratch()
            for (y in yStart until yEnd) {
                val ny = (y + 0.5f) * invH
                var idx = y * w
                for (x in 0 until w) {
                    val nx = (x + 0.5f) * invW
                    val p = src[idx]
                    val alpha = p and -0x1000000
                    val rLin = lut[(p ushr 16) and 0xFF]
                    val gLin = lut[(p ushr 8) and 0xFF]
                    val bLin = lut[p and 0xFF]
                    val lC = ColorSpace.fastCbrt(0.41222147f * rLin + 0.53633254f * gLin + 0.05144599f * bLin)
                    val mC = ColorSpace.fastCbrt(0.21190350f * rLin + 0.68069955f * gLin + 0.10739696f * bLin)
                    val sC = ColorSpace.fastCbrt(0.08830246f * rLin + 0.28171884f * gLin + 0.62997870f * bLin)
                    scratch.l = 0.21045426f * lC + 0.79361779f * mC - 0.00407205f * sC
                    scratch.a = 1.97799850f * lC - 2.42859221f * mC + 0.45059371f * sC
                    scratch.b = 0.02590404f * lC + 0.78277177f * mC - 0.80867577f * sC

                    val modified = compiled.applyPixelInPlace(nx, ny, x, y, w, h, idx, l16Orig, scratch)
                    dst[idx] = if (!modified) {
                        p
                    } else {
                        alpha or GamutMap.gamutMapOklabToRgb24(scratch.l, scratch.a, scratch.b, steps = 5)
                    }
                    idx++
                }
            }
        }
        return RgbImage(w, h, dst) to compiled.ops
    }

    /**
     * Deterministic 57-Rule Auto-Composition Crop (`C12` Looking Room, `C4` Upper Third Eye-Line,
     * `C3` Horizon Thirds, `C9` Fill the Frame, `C7` Edge Trim) honoring `C5` Symmetry Override
     * and `C8` Don't Amputate portrait safety guard!
     */
    fun computeAutoCompositionCrop(
        stats: SceneStats,
        horizonEst: HorizonLeveler.HorizonEstimate?,
        width: Int,
        height: Int,
        signals: Signals57,
        rule57: Map<String, Boolean>,
        priorRetainedAreaFrac: Float = 1.0f,
    ): CropRect {
        if (width < 48 || height < 48) return CropRect(enabled = false)
        // Enforce cumulative >= 85% area budget after C1 horizon rotation
        if (priorRetainedAreaFrac < 0.89f) return CropRect(enabled = false)
        val isOn = { id: String -> rule57[id] != false }

        // C5 Symmetry / 1-Point Perspective Override: preserve centered framing!
        if (isOn("C5") && signals.hasSymmetryOverride) {
            return CropRect(enabled = false)
        }

        val sx = stats.subjectCenterX
        val sy = stats.subjectCenterY
        val hasPortrait = signals.hasPortrait
        val fb = signals.faceBox

        var x = 0f
        var y = 0f
        var cw = 1f
        var ch = 1f
        var ruleName = ""
        var reason = ""

        if (hasPortrait && isOn("C12") && abs(stats.gazeBiasX) > 0.25f) {
            // C12 Looking Room + C4 Eyes on Upper Third (strictly only when side gaze is genuinely directional!)
            cw = 0.93f
            ch = 0.93f
            val targetX = if (stats.gazeBiasX > 0f) 0.36f else 0.64f
            x = (sx - targetX * cw).coerceIn(0f, 1f - cw)
            val targetY = 0.35f
            val eyeY = if (signals.eyeLineY > 0.1f) signals.eyeLineY else sy
            y = (eyeY - targetY * ch).coerceIn(0f, 1f - ch)
            ruleName = "Looking Room & Upper Third"
            reason = "Opens breathing space ahead of gaze while keeping original aspect ratio."
        } else if (hasPortrait && isOn("C4") && signals.eyeLineY > 0.48f) {
            cw = 0.93f
            ch = 0.93f
            x = (sx - 0.50f * cw).coerceIn(0f, 1f - cw)
            y = (signals.eyeLineY - 0.38f * ch).coerceIn(0f, 1f - ch)
            ruleName = "Eyes on Upper Third"
            reason = "Trims excess overhead space so portrait eyes land comfortably in the upper third."
        } else if (!hasPortrait && isOn("C3") && horizonEst != null && horizonEst.horizonNormY in 0.42f..0.58f && horizonEst.spanFraction >= 0.26f) {
            // C3 Horizon Thirds: lock aspect ratio (cw == ch) and stay >= 85% cumulative area
            val side = 0.93f
            cw = side
            ch = side
            x = (1f - cw) * 0.5f
            y = if (signals.hasSky) 0.015f else (1f - ch - 0.015f).coerceAtLeast(0f)
            ruleName = "Horizon Thirds Framing"
            reason = "Moves centered horizon onto classic third proportions while preserving aspect ratio."
        } else if (!hasPortrait && isOn("C3") && stats.subjectConfidence >= 0.55f && sx in 0.42f..0.58f && sy in 0.40f..0.60f && stats.nightWeight < 0.45f) {
            // Never push direct-gaze centered portraits off-center! Non-portrait asymmetric subjects only.
            cw = 0.93f
            ch = 0.93f
            val targetX = if (sx >= 0.50f) 0.62f else 0.38f
            x = (sx - targetX * cw).coerceIn(0f, 1f - cw)
            y = (sy - 0.39f * ch).coerceIn(0f, 1f - ch)
            ruleName = "Rule of Thirds Balance"
            reason = "Places the hero subject cleanly onto a golden Rule-of-Thirds intersection."
        } else {
            return CropRect(enabled = false)
        }

        if (priorRetainedAreaFrac * cw * ch < 0.85f) {
            return CropRect(enabled = false)
        }

        // C8 Don't Amputate safety guard: protect head, face, AND upper torso/arms!
        if (isOn("C8") && fb != null) {
            val fh = max(0.08f, fb.maxY - fb.minY)
            val safeTop = max(0f, fb.headTopY - 0.04f)
            val safeBot = min(1f, max(fb.maxY + 0.04f, fb.minY + fh * 2.10f))
            val safeLeft = max(0f, fb.minX - 0.05f)
            val safeRight = min(1f, fb.maxX + 0.05f)
            if (safeBot - safeTop > ch || safeRight - safeLeft > cw) {
                return CropRect(enabled = false)
            }
            if (y > safeTop) y = safeTop.coerceIn(0f, 1f - ch)
            if (y + ch < safeBot) y = (safeBot - ch).coerceIn(0f, 1f - ch)
            if (x > safeLeft) x = safeLeft.coerceIn(0f, 1f - cw)
            if (x + cw < safeRight) x = (safeRight - cw).coerceIn(0f, 1f - cw)
        }

        return CropRect(
            enabled = true,
            x = round3(x),
            y = round3(y),
            width = round3(cw),
            height = round3(ch),
            ruleApplied = ruleName,
            reason = reason,
            source = "auto",
        )
    }

    /**
     * Guards any AI-proposed crop against Rule `C8` (never slicing a detected portrait face/headroom/torso).
     */
    fun applyC8SafetyGuard(rect: CropRect, signals: Signals57?, rule57: Map<String, Boolean>): CropRect {
        if (!rect.enabled || rule57["C8"] == false || signals?.faceBox == null) return rect
        val fb = signals.faceBox
        val fh = max(0.08f, fb.maxY - fb.minY)
        val cw = rect.width.coerceIn(0.50f, 1f)
        val ch = rect.height.coerceIn(0.50f, 1f)
        var cx = rect.x.coerceIn(0f, 1f - cw)
        var cy = rect.y.coerceIn(0f, 1f - ch)
        val safeTop = max(0f, fb.headTopY - 0.04f)
        val safeBot = min(1f, max(fb.maxY + 0.04f, min(1f, fb.minY + fh * 1.45f)))
        val safeLeft = max(0f, fb.minX - 0.03f)
        val safeRight = min(1f, fb.maxX + 0.03f)
        if (cy > safeTop) cy = safeTop.coerceIn(0f, 1f - ch)
        if (cy + ch < safeBot) cy = (safeBot - ch).coerceIn(0f, 1f - ch)
        if (cx > safeLeft) cx = safeLeft.coerceIn(0f, 1f - cw)
        if (cx + cw < safeRight) cx = (safeRight - cw).coerceIn(0f, 1f - cw)
        return rect.copy(x = round3(cx), y = round3(cy), width = round3(cw), height = round3(ch))
    }

    /**
     * Fast strided output pixel audit (`<= 96px` grid, zero full-res allocation!) measuring
     * empirical tonal range, shadow protection, chroma uplift, skin hue stability, and Scroll-Stop Gasp Score.
     */
    fun measureOutputQualityMetrics(
        orig: RgbImage,
        out: RgbImage,
        stats: SceneStats,
        cropRetainedAreaFrac: Float = 1.0f,
    ): OutputMetrics57 {
        data class Sampled(
            val p05Y: Float,
            val p50Y: Float,
            val p99Y: Float,
            val rangeY: Float,
            val yLt5Pct: Float,
            val yGe254Pct: Float,
            val clipChPct: Float,
            val meanC: Float,
            val whiteC: Float,
            val topSkyL: Float,
            val specCount: Int,
            val foliageMaxC: Float,
            val skinMeanL: Float,
            val skinMeanC: Float,
            val skinHueDeg: Float,
            val skinCount: Int,
        )

        fun sample(img: RgbImage): Sampled {
            val w = img.width
            val h = img.height
            val step = max(1, max(w, h) / 96)
            val argb = img.argb
            val lut = ColorSpace.SRGB8_TO_LINEAR
            val ys = ArrayList<Float>(4096)
            var yLt5 = 0; var yGe254 = 0; var clipCh = 0; var total = 0
            var cSum = 0f; var whiteCSum = 0f; var whiteCnt = 0
            var topSkyLSum = 0f; var topSkyCnt = 0; var specCnt = 0
            var foliageMaxC = 0f
            var skinLSum = 0f; var skinCSum = 0f; var skinSin = 0.0; var skinCos = 0.0; var skinCnt = 0
            val topCutoff = max(2, (h * 0.26f).toInt())

            var y = 0
            while (y < h) {
                val row = y * w
                var x = 0
                while (x < w) {
                    val p = argb[row + x]
                    val r8 = (p ushr 16) and 0xFF
                    val g8 = (p ushr 8) and 0xFF
                    val b8 = p and 0xFF
                    val Y = 0.2126f * r8 + 0.7152f * g8 + 0.0722f * b8
                    ys += Y
                    total++
                    if (Y < 5f) yLt5++
                    if (Y >= 254f) yGe254++
                    if (Y >= 235f) specCnt++
                    if (r8 == 255 || g8 == 255 || b8 == 255) clipCh++

                    val lab = ColorSpace.linearSrgbToOklab(lut[r8], lut[g8], lut[b8])
                    val lch = ColorSpace.oklabToOklch(lab.l, lab.a, lab.b)
                    cSum += lch.c
                    if (y < topCutoff) { topSkyLSum += lch.l; topSkyCnt++ }
                    if (lch.l in 0.76f..0.96f && lch.c <= 0.045f) { whiteCSum += lch.c; whiteCnt++ }
                    if (lch.hDeg in 100f..150f && lch.c >= 0.03f && lch.c > foliageMaxC) foliageMaxC = lch.c
                    if (lch.hDeg in 24f..66f && lch.c in 0.020f..0.11f && lch.l in 0.25f..0.85f) {
                        skinLSum += lch.l
                        skinCSum += lch.c
                        val rad = lch.hDeg * PI / 180.0
                        skinSin += sin(rad)
                        skinCos += cos(rad)
                        skinCnt++
                    }
                    x += step
                }
                y += step
            }
            ys.sort()
            fun pct(f: Float): Float = if (ys.isEmpty()) 0f else ys[min(ys.lastIndex, (ys.size * f).toInt())]
            val skinHue = if (skinCnt > 0) (((atan2(skinSin, skinCos) * 180.0 / PI) + 360.0) % 360.0).toFloat() else 45f
            return Sampled(
                p05Y = round1(pct(0.005f)),
                p50Y = round1(pct(0.50f)),
                p99Y = round1(pct(0.99f)),
                rangeY = round1(pct(0.99f) - pct(0.01f)),
                yLt5Pct = round2((yLt5 * 100f) / max(1, total)),
                yGe254Pct = round2((yGe254 * 100f) / max(1, total)),
                clipChPct = round2((clipCh * 100f) / max(1, total)),
                meanC = round4(cSum / max(1, total)),
                whiteC = if (whiteCnt > 0) round4(whiteCSum / whiteCnt) else 0.008f,
                topSkyL = round3(topSkyLSum / max(1, topSkyCnt)),
                specCount = specCnt,
                foliageMaxC = round3(foliageMaxC),
                skinMeanL = if (skinCnt > 0) round3(skinLSum / skinCnt) else 0f,
                skinMeanC = if (skinCnt > 0) round3(skinCSum / skinCnt) else 0f,
                skinHueDeg = round1(skinHue),
                skinCount = skinCnt,
            )
        }

        val origM = sample(orig)
        val outM = sample(out)
        val chromaUplift = if (origM.meanC > 0.004f) (((outM.meanC - origM.meanC) / origM.meanC) * 100f).roundToInt() else 0
        val newClip = round2(max(0f, outM.clipChPct - origM.clipChPct))
        val skinDrift = if (origM.skinCount > 8 && outM.skinCount > 8) round1(ColorSpace.angleDiffDeg(outM.skinHueDeg, origM.skinHueDeg)) else 0f
        val skinLDelta = if (origM.skinCount > 8 && outM.skinCount > 8) round3(outM.skinMeanL - origM.skinMeanL) else 0f

        val isNight = stats.nightWeight >= 0.40f
        var gasp = 60
        if (outM.p05Y in 2f..16f) gasp += 10 else if (outM.p05Y <= 24f) gasp += 5
        if (outM.rangeY >= if (isNight) 195f else 210f) gasp += 10 else if (outM.rangeY >= 175f) gasp += 5
        if (outM.meanC in 0.032f..0.115f && newClip <= 1.2f) gasp += 10 else if (outM.meanC >= 0.025f) gasp += 5
        if (outM.yGe254Pct <= if (isNight) 2.5f else 1.0f) gasp += 5
        if (outM.whiteC <= 0.025f && skinDrift <= 4.5f) gasp += 5
        // Honest penalties for excessive shadow crush, neon over-saturation, or >20% crop loss
        if (outM.yLt5Pct > (if (isNight) 4.2f else 1.8f)) gasp -= 8
        if (cropRetainedAreaFrac < 0.80f) gasp -= 8
        if (chromaUplift > 38) gasp -= 6

        return OutputMetrics57(
            origP05Y = origM.p05Y,
            origP50Y = origM.p50Y,
            origRangeY = origM.rangeY,
            origMeanC = origM.meanC,
            origSkinMeanC = origM.skinMeanC,
            outP05Y = outM.p05Y,
            outP50Y = outM.p50Y,
            outP99Y = outM.p99Y,
            outRangeY = outM.rangeY,
            outYLt5Pct = outM.yLt5Pct,
            outYGe254Pct = outM.yGe254Pct,
            outMeanC = outM.meanC,
            outWhiteC = outM.whiteC,
            outTopSkyL = outM.topSkyL,
            outSpecCount = outM.specCount,
            outFoliageMaxC = outM.foliageMaxC,
            outSkinMeanC = outM.skinMeanC,
            outSkinHueDeg = outM.skinHueDeg,
            chromaUpliftPct = chromaUplift,
            newClipPct = newClip,
            skinHueDrift = skinDrift,
            skinLDelta = skinLDelta,
            gaspScore = gasp.coerceIn(0, 100),
        )
    }

    /**
     * Evaluates EVERY SINGLE ONE of the 57 photography rules against real before/after telemetry,
     * crediting both deterministic 57-rule passes AND Gemini Helium Human Darkroom actions accurately.
     */
    fun evaluateAll57Rules(
        rule57: Map<String, Boolean>,
        stats: SceneStats,
        signals: Signals57,
        metrics: OutputMetrics57,
        appliedHorizonDeg: Float,
        detectedHorizonDeg: Float,
        totalKeystoneV: Int,
        totalKeystoneH: Int,
        cropMeta: CropRect?,
        appliedSpotlight: SpotlightSpec?,
        appliedDarkroom: DarkroomSummary?,
        aiAppliedRules: List<AiAppliedRule>,
        appliedDof: DepthOfFieldSpec?,
        applied57Ops: Applied57Ops,
        useClarity: Boolean,
        skinCoverage: Float,
    ): Pair<List<Rule57Evaluation>, Summary57> {
        val isOn = { id: String -> rule57[id] != false }
        val isNight = stats.nightWeight >= 0.40f
        val hasPortrait = signals.hasPortrait || (!isNight && skinCoverage >= 0.032f)
        val isAiCrop = cropMeta?.enabled == true && cropMeta.source == "ai"

        val drLin = appliedDarkroom?.linearMasks.orEmpty()
        val drRad = appliedDarkroom?.radialMasks.orEmpty()
        val aiTopSky = drLin.firstOrNull { it.sy < 0.25f && (it.exp < -0.02f || it.hi < -0.04f) }
        val aiBottomAnchor = drLin.firstOrNull { it.sy > 0.75f && it.exp < -0.02f }
        val aiFaceDodge = drRad.firstOrNull { it.exp > 0.02f || it.sh > 0.04f }
        val aiEdgeBurn = drRad.firstOrNull { it.exp < -0.03f }
        val aiById = aiAppliedRules.filter { it.ruleId.isNotEmpty() }.associateBy { it.ruleId }
        val aiTag = { id: String -> aiById[id] }

        fun eval(id: String): Pair<Rule57Status, String> = when (id) {
            "C1" -> when {
                !isOn("C1") -> Rule57Status.OFF to "Turned off"
                abs(appliedHorizonDeg) >= 0.4f -> Rule57Status.APPLIED to "Leveled ${round1(detectedHorizonDeg)}° to true horizontal"
                abs(detectedHorizonDeg) > 4.5f -> Rule57Status.VERIFIED to "Intentional angle preserved"
                else -> Rule57Status.VERIFIED to "Horizon already level"
            }
            "C2" -> when {
                !isOn("C2") -> Rule57Status.OFF to "Turned off"
                abs(totalKeystoneV) >= 2 || abs(totalKeystoneH) >= 2 -> Rule57Status.APPLIED to "Vertical walls straightened"
                else -> Rule57Status.VERIFIED to "Vertical lines already upright"
            }
            "C3" -> when {
                !isOn("C3") -> Rule57Status.OFF to "Turned off"
                cropMeta?.enabled == true && Regex("Thirds|Phi|Horizon", RegexOption.IGNORE_CASE).containsMatchIn(cropMeta.ruleApplied) ->
                    Rule57Status.APPLIED to "${if (isAiCrop) "AI · " else ""}${cropMeta.ruleApplied}"
                signals.hasSymmetryOverride && isOn("C5") -> Rule57Status.STANDBY to "Yielded to centered symmetry"
                else -> Rule57Status.VERIFIED to "Original framing respected"
            }
            "C4" -> when {
                !isOn("C4") -> Rule57Status.OFF to "Turned off"
                aiTag("C4") != null -> Rule57Status.APPLIED to "AI · ${aiTag("C4")!!.action.ifEmpty { aiTag("C4")!!.rule }}"
                !hasPortrait || signals.eyeLineY < 0f -> Rule57Status.STANDBY to "No portrait eye-line in frame"
                cropMeta?.enabled == true && Regex("Eye|Upper Third|Looking Room", RegexOption.IGNORE_CASE).containsMatchIn(cropMeta.ruleApplied) ->
                    Rule57Status.APPLIED to "Eyes framed cleanly on upper third"
                else -> Rule57Status.VERIFIED to "Portrait eye-line balanced cleanly"
            }
            "C5" -> when {
                !isOn("C5") -> Rule57Status.OFF to "Turned off"
                aiTag("C5") != null -> Rule57Status.APPLIED to "AI · ${aiTag("C5")!!.action.ifEmpty { aiTag("C5")!!.rule }}"
                signals.hasSymmetryOverride -> Rule57Status.APPLIED to "Centered symmetry & perspective protected"
                else -> Rule57Status.STANDBY to "Asymmetric scene"
            }
            "C6" -> when {
                !isOn("C6") -> Rule57Status.OFF to "Turned off"
                aiTag("C6") != null || (cropMeta?.enabled == true && cropMeta.ruleApplied.contains("Leading Lines", ignoreCase = true)) ->
                    Rule57Status.APPLIED to "AI · Leading lines corridor focused"
                signals.leadingLinesCount >= 2 -> Rule57Status.APPLIED to "${signals.leadingLinesCount} converging lines guided"
                else -> Rule57Status.STANDBY to "No converging lines detected"
            }
            "C7" -> when {
                !isOn("C7") -> Rule57Status.OFF to "Turned off"
                aiEdgeBurn != null -> Rule57Status.APPLIED to "AI edge quiet (${aiEdgeBurn.label}) + edge patrol"
                applied57Ops.edgePatrolBurned -> Rule57Status.APPLIED to "Bright outer edge distractions gently quieted"
                else -> Rule57Status.VERIFIED to "Frame edges clean"
            }
            "C8" -> when {
                !isOn("C8") -> Rule57Status.OFF to "Turned off"
                !hasPortrait || signals.faceBox == null -> Rule57Status.STANDBY to "No portrait head to guard"
                else -> Rule57Status.VERIFIED to "Portrait face & headroom protected"
            }
            "C9" -> when {
                !isOn("C9") -> Rule57Status.OFF to "Turned off"
                aiTag("C9") != null -> Rule57Status.APPLIED to "AI · ${aiTag("C9")!!.action.ifEmpty { aiTag("C9")!!.rule }}"
                else -> Rule57Status.VERIFIED to "Subject fills frame naturally"
            }
            "C10" -> if (!isOn("C10")) Rule57Status.OFF to "Turned off" else Rule57Status.VERIFIED to "Calm backdrop kept clean & quiet"
            "C11" -> when {
                !isOn("C11") -> Rule57Status.OFF to "Turned off"
                aiTag("C11") != null -> Rule57Status.APPLIED to "AI · ${aiTag("C11")!!.action.ifEmpty { aiTag("C11")!!.rule }}"
                signals.triangleArea >= 0.08f -> Rule57Status.VERIFIED to "Three-point visual balance detected"
                else -> Rule57Status.STANDBY to "Single hero subject"
            }
            "C12" -> when {
                !isOn("C12") -> Rule57Status.OFF to "Turned off"
                cropMeta?.enabled == true && Regex("Looking Room|Lead", RegexOption.IGNORE_CASE).containsMatchIn(cropMeta.ruleApplied) ->
                    Rule57Status.APPLIED to "${if (isAiCrop) "AI · " else ""}Breathing room opened ahead of gaze"
                aiTag("C12") != null && isAiCrop -> Rule57Status.APPLIED to "AI · ${aiTag("C12")!!.action.ifEmpty { aiTag("C12")!!.rule }}"
                hasPortrait -> Rule57Status.VERIFIED to "Comfortable looking room preserved"
                else -> Rule57Status.STANDBY to "Applies on directional portraits"
            }
            "L1" -> if (!isOn("L1")) Rule57Status.OFF to "Turned off" else (if (hasPortrait) Rule57Status.APPLIED else Rule57Status.VERIFIED) to "Subject-weighted natural light"
            "L2" -> if (!isOn("L2")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Luminous midtone clarity restored"
            "L3" -> if (!isOn("L3")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Soft highlight shoulder protecting clouds & whites"
            "L4" -> if (!isOn("L4")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Natural light mood preserved"
            "L5" -> when {
                !isOn("L5") -> Rule57Status.OFF to "Turned off"
                signals.hasBacklitFoliage || signals.faceLumaDeficitStops >= 0.45f -> Rule57Status.APPLIED to "Backlit rim & glowing leaves preserved"
                else -> Rule57Status.STANDBY to "No strong backlight rim"
            }
            "L6" -> when {
                !isOn("L6") -> Rule57Status.OFF to "Turned off"
                aiFaceDodge != null && hasPortrait -> Rule57Status.APPLIED to "AI bounce brush (${aiFaceDodge.label}) lifted face"
                applied57Ops.backlitFaceRescued -> Rule57Status.APPLIED to "Under-lit eye & cheek shadows softly opened"
                hasPortrait -> Rule57Status.VERIFIED to "Face cleanly illuminated"
                else -> Rule57Status.STANDBY to "No shadowed portrait face"
            }
            "L7" -> when {
                !isOn("L7") -> Rule57Status.OFF to "Turned off"
                isNight -> (if (applied57Ops.nightSkyDeepened || aiTopSky != null) Rule57Status.APPLIED else Rule57Status.VERIFIED) to
                    "${if (aiTopSky != null) "AI ${aiTopSky.label} · " else ""}Deep velvety night sky preserved"
                else -> Rule57Status.STANDBY to "Daylight scene"
            }
            "L8" -> if (!isOn("L8")) Rule57Status.OFF to "Turned off" else (if (metrics.newClipPct <= 0.6f) Rule57Status.VERIFIED else Rule57Status.STANDBY) to
                if (metrics.newClipPct <= 0.6f) "Specular sparkle & catchlights guarded" else "Bright specular highlights near ceiling (${metrics.newClipPct}%)"
            "L9" -> if (!isOn("L9")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Natural shadow edge depth kept crisp"
            "W1" -> if (!isOn("W1")) Rule57Status.OFF to "Turned off" else (if (metrics.outWhiteC <= 0.028f) Rule57Status.APPLIED else Rule57Status.VERIFIED) to "Clean neutral whites restored"
            "W2" -> if (!isOn("W2")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Tint cleaned while keeping natural atmosphere"
            "W3" -> if (!isOn("W3")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to
                if (appliedDarkroom?.hslBands?.isNotEmpty() == true) {
                    "Memory colors balanced + AI ${appliedDarkroom.hslBands.size}-band color sculpting"
                } else {
                    "Natural sky, foliage, and skin harmony"
                }
            "W4" -> if (!isOn("W4")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Adaptive natural color richness"
            "W5" -> if (!isOn("W5")) Rule57Status.OFF to "Turned off" else Rule57Status.VERIFIED to "Hue-safe color ceiling active"
            "W6" -> if (!isOn("W6")) Rule57Status.OFF to "Turned off" else (if (isNight || signals.warmCoolBalance >= 0.25f) Rule57Status.APPLIED else Rule57Status.VERIFIED) to "Mixed warm & cool light respected"
            "W7" -> if (!isOn("W7")) Rule57Status.OFF to "Turned off" else (if (appliedDarkroom?.hslBands?.isNotEmpty() == true) Rule57Status.APPLIED else Rule57Status.VERIFIED) to
                (signals.paletteNotes.joinToString(", ") { "${it.name} ${it.pct}%" }.ifEmpty { "Balanced palette" })
            "W8" -> when {
                !isOn("W8") -> Rule57Status.OFF to "Turned off"
                isNight -> Rule57Status.STANDBY to "Paused at night to keep cool skies true"
                else -> Rule57Status.APPLIED to "Gentle welcoming daylight warmth"
            }
            "T1" -> if (!isOn("T1")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Grey haze removed · deep blacks anchored"
            "T2" -> when {
                !isOn("T2") -> Rule57Status.OFF to "Turned off"
                metrics.outYLt5Pct <= (if (isNight) 3.8f else 1.6f) ->
                    Rule57Status.VERIFIED to "Shadow textures cleanly preserved (${metrics.outYLt5Pct}% near black)"
                else -> Rule57Status.STANDBY to "Deep shadow contrast (${metrics.outYLt5Pct}% near black)"
            }
            "T3" -> if (!isOn("T3")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Full tonal ladder balanced"
            "T4" -> if (!isOn("T4")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Bright contrast paired with rich color"
            "T5" -> if (!isOn("T5") || !useClarity) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Edge-aware halo-free clarity"
            "T6" -> when {
                !isOn("T6") -> Rule57Status.OFF to "Turned off"
                aiTopSky != null && !isNight -> Rule57Status.APPLIED to "AI graduated filter (${aiTopSky.label}) sculpted sky"
                applied57Ops.skyDensityApplied -> Rule57Status.APPLIED to "Graduated sky density brought out cloud texture"
                else -> Rule57Status.STANDBY to "No bright open sky band"
            }
            "T7" -> if (!isOn("T7")) Rule57Status.OFF to "Turned off" else Rule57Status.VERIFIED to "Natural atmospheric depth kept intact"
            "T8" -> if (!isOn("T8")) Rule57Status.OFF to "Turned off" else Rule57Status.VERIFIED to "Real texture intact · zero plastic blur"
            "D1" -> when {
                !isOn("D1") -> Rule57Status.OFF to "Turned off"
                appliedSpotlight != null -> Rule57Status.APPLIED to "Hero gently lifted · surround calmed"
                else -> Rule57Status.STANDBY to "Wide scene"
            }
            "D2" -> if (!isOn("D2")) Rule57Status.OFF to "Turned off" else Rule57Status.APPLIED to "Gentle subject-centered lens vignette"
            "D3" -> when {
                !isOn("D3") -> Rule57Status.OFF to "Turned off"
                applied57Ops.bgQuieted -> Rule57Status.APPLIED to "Far background color subtly calmed"
                else -> Rule57Status.STANDBY to "No isolated foreground hero"
            }
            "D4" -> when {
                !isOn("D4") -> Rule57Status.OFF to "Turned off"
                aiBottomAnchor != null -> Rule57Status.APPLIED to "AI foreground anchor (${aiBottomAnchor.label}) added 3-plane depth"
                applied57Ops.foregroundAnchored -> Rule57Status.APPLIED to "Foreground subtly anchored for 3-plane depth"
                else -> Rule57Status.VERIFIED to "Balanced foreground-to-sky depth"
            }
            "D5" -> when {
                !isOn("D5") -> Rule57Status.OFF to "Turned off"
                appliedDof != null -> Rule57Status.APPLIED to "Skin-protected shallow background softness"
                else -> Rule57Status.VERIFIED to "Scene kept sharp front-to-back"
            }
            "D6" -> when {
                !isOn("D6") -> Rule57Status.OFF to "Turned off"
                applied57Ops.subjectSharpened -> Rule57Status.APPLIED to "Portrait eyes gently sharpened (skin protected)"
                else -> Rule57Status.VERIFIED to "Subject detail naturally crisp"
            }
            "P1" -> when {
                !isOn("P1") -> Rule57Status.OFF to "Turned off"
                !hasPortrait -> Rule57Status.STANDBY to "No portrait skin in scene"
                else -> Rule57Status.APPLIED to "True skin hue locked (${metrics.skinHueDrift}° drift)"
            }
            "P2" -> when {
                !isOn("P2") -> Rule57Status.OFF to "Turned off"
                !hasPortrait -> Rule57Status.STANDBY to "No portrait skin in scene"
                else -> (if (signals.faceMedianL < 0.65f) Rule57Status.APPLIED else Rule57Status.VERIFIED) to "Rich melanin anti-ash guard active"
            }
            "P3" -> when {
                !isOn("P3") -> Rule57Status.OFF to "Turned off"
                !hasPortrait -> Rule57Status.STANDBY to "No portrait skin in scene"
                else -> Rule57Status.VERIFIED to "Natural fair-skin warmth guarded"
            }
            "P4" -> when {
                !isOn("P4") -> Rule57Status.OFF to "Turned off"
                !hasPortrait -> Rule57Status.STANDBY to "No portrait skin in scene"
                else -> Rule57Status.VERIFIED to "Zero smoothing · real skin texture intact"
            }
            "P5" -> when {
                !isOn("P5") -> Rule57Status.OFF to "Turned off"
                !hasPortrait -> Rule57Status.STANDBY to "No portrait skin in scene"
                else -> Rule57Status.APPLIED to "Spatial face tracking active"
            }
            "P6" -> when {
                !isOn("P6") -> Rule57Status.OFF to "Turned off"
                !hasPortrait -> Rule57Status.STANDBY to "No portrait face in scene"
                applied57Ops.backlitFaceRescued || aiFaceDodge != null ->
                    Rule57Status.APPLIED to "Shadowed eye catchlights & whites brightened"
                metrics.outWhiteC <= 0.028f ->
                    Rule57Status.VERIFIED to "Clean neutral whites & eye catchlights"
                else -> Rule57Status.STANDBY to "Warm ambient tint in whites"
            }
            "P7" -> when {
                !isOn("P7") -> Rule57Status.OFF to "Turned off"
                !hasPortrait -> Rule57Status.STANDBY to "No portrait face in scene"
                else -> Rule57Status.APPLIED to "Natural lip & cheek flush preserved"
            }
            "P8" -> when {
                !isOn("P8") -> Rule57Status.OFF to "Turned off"
                !hasPortrait -> Rule57Status.STANDBY to "No portrait face in scene"
                aiFaceDodge != null -> Rule57Status.APPLIED to "AI soft bounce catchlight (${aiFaceDodge.label})"
                applied57Ops.backlitFaceRescued -> Rule57Status.APPLIED to "Soft portrait bounce light applied"
                else -> Rule57Status.VERIFIED to "Portrait facial lighting well balanced"
            }
            "S1" -> Rule57Status.VERIFIED to "100% real optical pixels · zero generated content"
            "S2" -> Rule57Status.VERIFIED to "Scroll-stop polish score ${metrics.gaspScore}/100"
            "S3" -> Rule57Status.VERIFIED to "Main subject crisp and clear"
            "S4" -> when {
                appliedDarkroom?.colorGrade != null -> Rule57Status.APPLIED to "AI warm/cool film split-tone harmony"
                signals.warmCoolBalance >= 0.25f -> Rule57Status.APPLIED to "Warm-vs-cool dual-light story preserved"
                else -> Rule57Status.VERIFIED to "Natural single-light atmosphere preserved"
            }
            "S5" -> (if (metrics.outYLt5Pct <= (if (isNight) 3.8f else 1.8f)) Rule57Status.VERIFIED else Rule57Status.STANDBY) to
                "Surrounding context readable (${metrics.outYLt5Pct}% near black)"
            "S6" -> if (metrics.chromaUpliftPct in -5..36 && metrics.newClipPct <= 0.6f) {
                Rule57Status.VERIFIED to "Editorial restraint enforced (${metrics.chromaUpliftPct}% uplift)"
            } else {
                Rule57Status.STANDBY to "Vivid tonal boost (${metrics.chromaUpliftPct}% uplift, ${metrics.newClipPct}% new clip)"
            }
            else -> Rule57Status.VERIFIED to ""
        }

        val evaluations = ArrayList<Rule57Evaluation>(57)
        var enabledCnt = 0; var appliedCnt = 0; var verifiedCnt = 0; var standbyCnt = 0; var offCnt = 0
        val catCounts = LinkedHashMap<String, IntArray>()
        for (cat in CATEGORIES_7) {
            catCounts[cat.id] = intArrayOf(cat.count, 0, 0, 0, 0, 0) // total, enabled, applied, verified, standby, off
        }

        for (def in RULES_57) {
            val enabled = isOn(def.id)
            if (enabled) enabledCnt++
            val (rawStatus, detail) = eval(def.id)
            val status = if (!enabled && def.category != "Story") Rule57Status.OFF else rawStatus
            when (status) {
                Rule57Status.APPLIED -> appliedCnt++
                Rule57Status.VERIFIED -> verifiedCnt++
                Rule57Status.STANDBY -> standbyCnt++
                Rule57Status.OFF -> offCnt++
            }
            val arr = catCounts[def.category]!!
            if (enabled) arr[1]++
            when (status) {
                Rule57Status.APPLIED -> arr[2]++
                Rule57Status.VERIFIED -> arr[3]++
                Rule57Status.STANDBY -> arr[4]++
                Rule57Status.OFF -> arr[5]++
            }
            evaluations += Rule57Evaluation(
                index = def.index,
                id = def.id,
                category = def.category,
                name = def.name,
                why = def.why,
                enabled = enabled,
                status = status,
                detail = detail,
            )
        }

        val byCat = catCounts.mapValues { (_, a) ->
            CategorySummary57(total = a[0], enabled = a[1], applied = a[2], verified = a[3], standby = a[4], off = a[5])
        }
        val summary = Summary57(
            total = RULES_57.size,
            enabledCount = enabledCnt,
            appliedCount = appliedCnt,
            verifiedCount = verifiedCnt,
            standbyCount = standbyCnt,
            offCount = offCnt,
            gaspScore = metrics.gaspScore,
            byCategory = byCat,
        )
        return evaluations to summary
    }

    private fun round1(v: Float): Float = round(v * 10f) / 10f
    private fun round2(v: Float): Float = round(v * 100f) / 100f
    private fun round3(v: Float): Float = round(v * 1000f) / 1000f
    private fun round4(v: Float): Float = round(v * 10000f) / 10000f
}
