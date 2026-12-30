package com.daylight.colorengine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Processing engine mode toggled directly in ClickPro on Android:
 * - [RULES_57]: 100% offline deterministic execution of all 57 photography rules across 7 disciplines.
 * - [AI_DARKROOM]: Gemini Helium evaluates all 57 photography rules + CV telemetry and directs
 *   non-generative Human Darkroom masks, 8-band HSL, film split-tone, framing & perspective.
 */
enum class ProcessingMode(val label: String) {
    RULES_57("57 Rules"),
    AI_DARKROOM("AI"),
}

data class CropRect(
    val enabled: Boolean = false,
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 1f,
    val height: Float = 1f,
    val ruleApplied: String = "",
    val reason: String = "",
    val source: String = "auto",
)

data class SpotlightSpec(
    val enabled: Boolean = false,
    val x: Float = 0.5f,
    val y: Float = 0.45f,
    val radiusX: Float = 0.28f,
    val radiusY: Float = 0.34f,
    val subjectLift: Int = 0,
    val backgroundDim: Int = 0,
    val reason: String = "",
)

data class DepthOfFieldSpec(
    val enabled: Boolean = false,
    val focusX: Float = 0.5f,
    val focusY: Float = 0.45f,
    val radiusX: Float = 0.25f,
    val radiusY: Float = 0.34f,
    val blurStrength: Int = 0,
    val protectSkin: Boolean = true,
    val reason: String = "",
)

data class LinearMaskSpec(
    val enabled: Boolean = true,
    val label: String = "Graduated ND",
    val startX: Float = 0.5f,
    val startY: Float = 0f,
    val endX: Float = 0.5f,
    val endY: Float = 0.45f,
    val exposure: Int = 0,
    val contrast: Int = 0,
    val highlights: Int = 0,
    val shadows: Int = 0,
    val warmth: Int = 0,
    val saturation: Int = 0,
    val dehaze: Int = 0,
)

data class RadialMaskSpec(
    val enabled: Boolean = true,
    val label: String = "Local Brush",
    val x: Float = 0.5f,
    val y: Float = 0.45f,
    val radiusX: Float = 0.24f,
    val radiusY: Float = 0.28f,
    val feather: Float = 0.70f,
    val invert: Boolean = false,
    val exposure: Int = 0,
    val shadows: Int = 0,
    val highlights: Int = 0,
    val warmth: Int = 0,
    val saturation: Int = 0,
    val clarity: Int = 0,
)

data class HslBandAdjustment(
    val hue: Int = 0,
    val sat: Int = 0,
    val lum: Int = 0,
)

data class Hsl8Bands(
    val reds: HslBandAdjustment = HslBandAdjustment(),
    val oranges: HslBandAdjustment = HslBandAdjustment(),
    val yellows: HslBandAdjustment = HslBandAdjustment(),
    val greens: HslBandAdjustment = HslBandAdjustment(),
    val cyans: HslBandAdjustment = HslBandAdjustment(),
    val blues: HslBandAdjustment = HslBandAdjustment(),
    val purples: HslBandAdjustment = HslBandAdjustment(),
    val magentas: HslBandAdjustment = HslBandAdjustment(),
) {
    fun hasAnyChange(): Boolean = listOf(reds, oranges, yellows, greens, cyans, blues, purples, magentas)
        .any { abs(it.hue) >= 1 || abs(it.sat) >= 1 || abs(it.lum) >= 1 }
}

data class SplitToneGrade(
    val enabled: Boolean = false,
    val shadowsHueDeg: Float = 225f,
    val shadowsStrength: Int = 0,
    val highlightsHueDeg: Float = 55f,
    val highlightsStrength: Int = 0,
    val balance: Int = 0,
)

data class HumanDarkroomRecipe(
    val linearMasks: List<LinearMaskSpec> = emptyList(),
    val radialMasks: List<RadialMaskSpec> = emptyList(),
    val hsl: Hsl8Bands = Hsl8Bands(),
    val colorGrade: SplitToneGrade = SplitToneGrade(),
    val strength: Float = 1f,
)

data class CompiledLinearMaskSummary(
    val label: String,
    val sy: Float,
    val exp: Float,
    val hi: Float,
)

data class CompiledRadialMaskSummary(
    val label: String,
    val exp: Float,
    val sh: Float,
)

data class DarkroomSummary(
    val linearCount: Int = 0,
    val radialCount: Int = 0,
    val linearMasks: List<CompiledLinearMaskSummary> = emptyList(),
    val radialMasks: List<CompiledRadialMaskSummary> = emptyList(),
    val hslBands: List<String> = emptyList(),
    val colorGrade: SplitToneGrade? = null,
)

data class AiCompositionMeta(
    val sceneType: String = "general",
    val subjectX: Float = 0.5f,
    val subjectY: Float = 0.45f,
    val gazeDirection: String = "none",
    val horizonY: Float = -1f,
)

data class AiAppliedRule(
    val ruleId: String = "",
    val category: String = "Color",
    val rule: String = "",
    val action: String = "",
    val reason: String = "",
)

data class AiPhotoRecipe(
    val look: Look = Look.TRUE_BRIGHT,
    val brilliance: Float = 0f,
    val summary: String = "",
    val composition: AiCompositionMeta = AiCompositionMeta(),
    val crop: CropRect = CropRect(),
    val darkroom: HumanDarkroomRecipe = HumanDarkroomRecipe(),
    val spotlight: SpotlightSpec = SpotlightSpec(),
    val depthOfField: DepthOfFieldSpec = DepthOfFieldSpec(),
    val controls: GooglePhotosControls = GooglePhotosControls.ZERO,
    val appliedRules: List<AiAppliedRule> = emptyList(),
    val model: String = "gemini-helium",
    val elapsedMs: Long = 0L,
    val isPreviewFallback: Boolean = false,
)

data class KeystoneEstimate(
    val verticalKeystone: Int = 0,
    val leftSlope: Float = 0f,
    val rightSlope: Float = 0f,
    val confidence: Float = 0f,
)

/**
 * Non-generative Human Darkroom & 5-pillar optical processor ported 1:1 from ClickPro Studio
 * with Android mobile low-memory guarantees (in-place `IntArray` passes & compact downscaled proxies).
 */
object HumanDarkroom {

    private data class HslBandDef(
        val key: String,
        val centerDeg: Float,
        val halfWidth: Float,
        val maxHue: Int,
        val maxSat: Int,
        val maxLum: Int,
        val skinProtect: Boolean,
    )

    private val HSL_BANDS = listOf(
        HslBandDef("reds", 28f, 22f, 12, 22, 18, false),
        HslBandDef("oranges", 54f, 22f, 6, 16, 22, true),
        HslBandDef("yellows", 96f, 26f, 16, 26, 20, false),
        HslBandDef("greens", 140f, 30f, 20, 32, 24, false),
        HslBandDef("cyans", 195f, 28f, 16, 26, 22, false),
        HslBandDef("blues", 252f, 34f, 16, 28, 28, false),
        HslBandDef("purples", 302f, 28f, 14, 24, 22, false),
        HslBandDef("magentas", 346f, 26f, 14, 24, 20, false),
    )

    /**
     * Lossless pixel-exact crop from normalized rect `[0..1]` with `>= 50%` over-crop safety clamp.
     */
    fun cropRgbImage(image: RgbImage, rect: CropRect): Pair<RgbImage, CropRect> {
        if (!rect.enabled) {
            return image to CropRect(enabled = false)
        }
        val srcW = image.width
        val srcH = image.height
        val nw = rect.width.coerceIn(0.50f, 1f)
        val nh = rect.height.coerceIn(0.50f, 1f)
        val nx = rect.x.coerceIn(0f, 1f - nw)
        val ny = rect.y.coerceIn(0f, 1f - nh)

        val x0 = (nx * srcW).roundToInt().coerceIn(0, max(0, srcW - 2))
        val y0 = (ny * srcH).roundToInt().coerceIn(0, max(0, srcH - 2))
        val cw = (nw * srcW).roundToInt().coerceIn(2, srcW - x0)
        val ch = (nh * srcH).roundToInt().coerceIn(2, srcH - y0)

        if (x0 == 0 && y0 == 0 && cw == srcW && ch == srcH) {
            return image to CropRect(enabled = false)
        }

        val src = image.argb
        val dst = IntArray(cw * ch)
        for (y in 0 until ch) {
            System.arraycopy(src, (y0 + y) * srcW + x0, dst, y * cw, cw)
        }
        val applied = rect.copy(
            enabled = true,
            x = round3(x0.toFloat() / srcW),
            y = round3(y0.toFloat() / srcH),
            width = round3(cw.toFloat() / srcW),
            height = round3(ch.toFloat() / srcH),
        )
        return RgbImage(cw, ch, dst) to applied
    }

    /**
     * Architectural vertical keystone detector (`C2` / `M9`) using Sobel edge orientation on `<= 240px` proxy.
     */
    fun detectVerticalKeystone(image: RgbImage, maxProxyDim: Int = 240): KeystoneEstimate {
        val srcW = image.width
        val srcH = image.height
        if (srcW < 32 || srcH < 32) return KeystoneEstimate()

        val scale = min(1f, maxProxyDim.toFloat() / max(srcW, srcH).toFloat())
        val pw = max(24, (srcW * scale).roundToInt())
        val ph = max(24, (srcH * scale).roundToInt())
        val luma = FloatArray(pw * ph)
        val src = image.argb

        for (y in 0 until ph) {
            val sy = min(srcH - 1, (y * srcH) / ph) * srcW
            val row = y * pw
            for (x in 0 until pw) {
                val p = src[sy + min(srcW - 1, (x * srcW) / pw)]
                luma[row + x] = 0.2126f * ((p ushr 16) and 0xFF) +
                    0.7152f * ((p ushr 8) and 0xFF) +
                    0.0722f * (p and 0xFF)
            }
        }

        val leftSlopes = FloatArray(256)
        var leftCount = 0
        val rightSlopes = FloatArray(256)
        var rightCount = 0
        val leftMax = (pw * 0.44f).toInt()
        val rightMin = (pw * 0.56f).toInt()
        val yStart = (ph * 0.12f).toInt()
        val yEnd = (ph * 0.88f).toInt()

        var sumLeftW = 0f
        var sumLeftS = 0f
        var sumRightW = 0f
        var sumRightS = 0f

        for (y in max(2, yStart) until min(ph - 2, yEnd)) {
            val rPrev = (y - 1) * pw
            val rCurr = y * pw
            val rNext = (y + 1) * pw
            for (x in 2 until pw - 2) {
                if (x >= leftMax && x <= rightMin) continue
                val gx = (luma[rPrev + x + 1] + 2f * luma[rCurr + x + 1] + luma[rNext + x + 1]) -
                    (luma[rPrev + x - 1] + 2f * luma[rCurr + x - 1] + luma[rNext + x - 1])
                val gy = (luma[rNext + x - 1] + 2f * luma[rNext + x] + luma[rNext + x + 1]) -
                    (luma[rPrev + x - 1] + 2f * luma[rPrev + x] + luma[rPrev + x + 1])

                val agx = abs(gx)
                if (agx < 55f) continue
                if (agx < 2.4f * abs(gy)) continue

                // Tangent dx/dy = -gy / gx (converging upward: left edge leans right => dx/dy < 0; right leans left => dx/dy > 0)
                val slope = (-gy / gx).coerceIn(-0.42f, 0.42f)
                val w = (agx / 255f).coerceIn(0.2f, 3f)
                if (x < leftMax) {
                    sumLeftW += w
                    sumLeftS += w * slope
                    if (leftCount < leftSlopes.size) leftSlopes[leftCount++] = slope
                } else {
                    sumRightW += w
                    sumRightS += w * slope
                    if (rightCount < rightSlopes.size) rightSlopes[rightCount++] = slope
                }
            }
        }

        if (sumLeftW < 18f || sumRightW < 18f) return KeystoneEstimate()
        val leftS = sumLeftS / sumLeftW
        val rightS = sumRightS / sumRightW
        val convergence = rightS - leftS

        // Require genuinely opposite inward or outward lean (not uniform tilt)
        if (leftS * rightS >= 0f || abs(convergence) < 0.045f) {
            return KeystoneEstimate(0, round3(leftS), round3(rightS), 0f)
        }
        val ks = (convergence * 75f).roundToInt().coerceIn(-8, 8)
        if (abs(ks) < 2) return KeystoneEstimate(0, round3(leftS), round3(rightS), 0f)
        val conf = (min(sumLeftW, sumRightW) / 60f).coerceIn(0f, 1f)
        return KeystoneEstimate(ks, round3(leftS), round3(rightS), round3(conf))
    }

    /**
     * Non-generative perspective / keystone rectification (`C2` / `M9`) with automatic inscribed crop (zero black wedges).
     */
    fun applyPerspective(
        image: RgbImage,
        verticalKeystone: Int,
        horizontalKeystone: Int,
    ): RgbImage {
        val vk = verticalKeystone.coerceIn(-25, 25)
        val hk = horizontalKeystone.coerceIn(-25, 25)
        if (vk == 0 && hk == 0) return image

        val w = image.width
        val h = image.height
        val kv = (vk / 100f) * 0.56f
        val kh = (hk / 100f) * 0.56f

        val topHalfW = 1f - max(0f, kv) * 0.5f
        val botHalfW = 1f - max(0f, -kv) * 0.5f
        val safeScaleX = min(topHalfW, botHalfW).coerceIn(0.68f, 1f)

        val leftHalfH = 1f - max(0f, kh) * 0.5f
        val rightHalfH = 1f - max(0f, -kh) * 0.5f
        val safeScaleY = min(leftHalfH, rightHalfH).coerceIn(0.68f, 1f)
        val safeScale = min(safeScaleX, safeScaleY)

        val src = image.argb
        val dst = IntArray(w * h)
        val cx = (w - 1) * 0.5f
        val cy = (h - 1) * 0.5f
        val invCx = 1f / max(1f, cx)
        val invCy = 1f / max(1f, cy)

        ParallelRows.forRowStripes(w, h) { _, yStart, yEnd ->
            for (y in yStart until yEnd) {
                val yn = ((y - cy) * invCy) * safeScale
                val scaleXAtY = (1f + kv * yn * 0.5f).coerceIn(0.60f, 1.45f)
                var idx = y * w
                for (x in 0 until w) {
                    val xn = ((x - cx) * invCx) * safeScale
                    val scaleYAtX = (1f + kh * xn * 0.5f).coerceIn(0.60f, 1.45f)

                    val sx = (cx + xn * scaleXAtY * cx).coerceIn(0f, (w - 1).toFloat())
                    val sy = (cy + yn * scaleYAtX * cy).coerceIn(0f, (h - 1).toFloat())

                    dst[idx++] = sampleBilinearArgb(src, w, h, sx, sy)
                }
            }
        }
        return RgbImage(w, h, dst)
    }

    internal class CompiledSpotlight(
        val cx: Float,
        val cy: Float,
        val invRx: Float,
        val invRy: Float,
        val liftDelta: Float,
        val dimFactor: Float,
        val liftChroma: Float,
        val dimChroma: Float,
    ) {
        fun applyInPlace(nx: Float, ny: Float, scratch: PerceptualScratch): Boolean {
            val dx = (nx - cx) * invRx
            val dy = (ny - cy) * invRy
            val d = sqrt(dx * dx + dy * dy)
            val wIn = 1f - ColorSpace.smoothstep(0.35f, 1.15f, d)
            val wOut = ColorSpace.smoothstep(0.85f, 2.05f, d)
            if (wIn <= 1e-4f && wOut <= 1e-4f) return false
            var lOut = scratch.l
            if (liftDelta > 0f && wIn > 0f) {
                val midProtect = (1f - ColorSpace.smoothstep(0.76f, 0.96f, lOut)) *
                    ColorSpace.smoothstep(0.04f, 0.18f, lOut)
                lOut += liftDelta * wIn * midProtect
            }
            if (dimFactor > 0f && wOut > 0f) {
                lOut *= (1f - dimFactor * wOut)
            }
            scratch.l = lOut.coerceIn(0.008f, 0.996f)
            val cScale = (1f + liftChroma * wIn - dimChroma * wOut).coerceIn(0.88f, 1.08f)
            scratch.a *= cScale
            scratch.b *= cScale
            return true
        }
    }

    internal fun compileSpotlight(spec: SpotlightSpec?): CompiledSpotlight? {
        if (spec == null || !spec.enabled) return null
        val lift = spec.subjectLift.coerceIn(0, 40)
        val dim = spec.backgroundDim.coerceIn(0, 45)
        if (lift < 2 && dim < 2) return null
        return CompiledSpotlight(
            cx = spec.x.coerceIn(0.08f, 0.92f),
            cy = spec.y.coerceIn(0.08f, 0.92f),
            invRx = 1f / spec.radiusX.coerceIn(0.14f, 0.65f),
            invRy = 1f / spec.radiusY.coerceIn(0.14f, 0.65f),
            liftDelta = (lift / 100f) * 0.14f,
            dimFactor = (dim / 100f) * 0.30f,
            liftChroma = 0.05f * (lift / 40f),
            dimChroma = 0.08f * (dim / 45f),
        )
    }

    /**
     * Subject-anchored optical Dodge & Burn spotlight (`D1` / `M7`), parallel & in-place on `argb`.
     */
    fun applySubjectSpotlight(
        image: RgbImage,
        spec: SpotlightSpec,
        inPlace: Boolean = false,
    ): RgbImage {
        val compiled = compileSpotlight(spec)
            ?: return if (inPlace) image else image.copy()
        val w = image.width
        val h = image.height
        val src = image.argb
        val dst = if (inPlace) src else IntArray(src.size)
        val lut = ColorSpace.SRGB8_TO_LINEAR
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
                    val dx = (nx - compiled.cx) * compiled.invRx
                    val dy = (ny - compiled.cy) * compiled.invRy
                    val d = sqrt(dx * dx + dy * dy)
                    val wIn = 1f - ColorSpace.smoothstep(0.35f, 1.15f, d)
                    val wOut = ColorSpace.smoothstep(0.85f, 2.05f, d)
                    if (wIn <= 1e-4f && wOut <= 1e-4f) {
                        dst[idx] = p
                        idx++
                        continue
                    }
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
                    compiled.applyInPlace(nx, ny, scratch)
                    dst[idx] = alpha or GamutMap.gamutMapOklabToRgb24(scratch.l, scratch.a, scratch.b, steps = 5)
                    idx++
                }
            }
        }
        return RgbImage(w, h, dst)
    }

    /**
     * Ultra-low-memory skin-protected optical shallow Depth-of-Field (`D5` / `M10`), parallelized across CPU cores.
     */
    fun applyDepthOfField(
        image: RgbImage,
        spec: DepthOfFieldSpec,
        skinField: SpatialSkinField? = null,
        inPlace: Boolean = false,
    ): RgbImage {
        val strength = spec.blurStrength.coerceIn(0, 60)
        if (!spec.enabled || strength < 2 || image.width < 16 || image.height < 16) {
            return if (inPlace) image else image.copy()
        }
        val w = image.width
        val h = image.height
        val src = image.argb
        val dst = if (inPlace) src else src.copyOf()

        // Downscaled optical bokeh plane (max 480px -> < 920 KB total!)
        val maxDim = max(w, h)
        val scale = min(1f, 480f / maxDim.toFloat())
        val bw = max(16, (w * scale).roundToInt())
        val bh = max(16, (h * scale).roundToInt())
        val bn = bw * bh
        val bR = FloatArray(bn)
        val bG = FloatArray(bn)
        val bB = FloatArray(bn)

        val lut = ColorSpace.SRGB8_TO_LINEAR
        for (y in 0 until bh) {
            val sy = min(h - 1, (y * h) / bh) * w
            val row = y * bw
            for (x in 0 until bw) {
                val p = src[sy + min(w - 1, (x * w) / bw)]
                bR[row + x] = lut[(p ushr 16) and 0xFF]
                bG[row + x] = lut[(p ushr 8) and 0xFF]
                bB[row + x] = lut[p and 0xFF]
            }
        }

        val radius = max(1, ((strength / 60f) * max(bw, bh) * 0.022f).roundToInt()).coerceIn(1, 14)
        val tmpR = FloatArray(bn)
        val tmpG = FloatArray(bn)
        val tmpB = FloatArray(bn)
        repeat(3) {
            boxBlurH(bR, bG, bB, tmpR, tmpG, tmpB, bw, bh, radius)
            boxBlurV(tmpR, tmpG, tmpB, bR, bG, bB, bw, bh, radius)
        }

        val fx = spec.focusX.coerceIn(0.08f, 0.92f)
        val fy = spec.focusY.coerceIn(0.08f, 0.92f)
        val invRx = 1f / spec.radiusX.coerceIn(0.12f, 0.60f)
        val invRy = 1f / spec.radiusY.coerceIn(0.12f, 0.65f)
        val maxBlend = (strength / 60f).coerceIn(0.08f, 0.92f)
        val protectSkin = spec.protectSkin && skinField != null && skinField.coverageFraction >= 0.015f

        val invW = 1f / w
        val invH = 1f / h
        ParallelRows.forRowStripes(w, h) { _, yStart, yEnd ->
            for (y in yStart until yEnd) {
                val normY = (y + 0.5f) * invH
                val dy = (normY - fy) * invRy
                val dy2 = dy * dy
                val byF = (normY * bh - 0.5f).coerceIn(0f, (bh - 1).toFloat())
                val by0 = floor(byF).toInt().coerceIn(0, bh - 1)
                val by1 = min(bh - 1, by0 + 1)
                val wy = byF - by0
                val r0 = by0 * bw
                val r1 = by1 * bw

                var idx = y * w
                for (x in 0 until w) {
                    val normX = (x + 0.5f) * invW
                    val dx = (normX - fx) * invRx
                    val dist = sqrt(dx * dx + dy2)
                    var wBlur = ColorSpace.smoothstep(0.85f, 1.85f, dist) * maxBlend
                    if (wBlur <= 0.005f) {
                        idx++
                        continue
                    }
                    if (protectSkin) {
                        val sp = skinField!!.sample(normX, normY)
                        if (sp > 0.08f) {
                            wBlur *= (1f - sp * 0.95f).coerceAtLeast(0f)
                        }
                    }
                    if (wBlur <= 0.005f) {
                        idx++
                        continue
                    }

                    val bxF = (normX * bw - 0.5f).coerceIn(0f, (bw - 1).toFloat())
                    val bx0 = floor(bxF).toInt().coerceIn(0, bw - 1)
                    val bx1 = min(bw - 1, bx0 + 1)
                    val wx = bxF - bx0
                    val i00 = r0 + bx0
                    val i10 = r0 + bx1
                    val i01 = r1 + bx0
                    val i11 = r1 + bx1
                    val w00 = (1f - wx) * (1f - wy)
                    val w10 = wx * (1f - wy)
                    val w01 = (1f - wx) * wy
                    val w11 = wx * wy

                    val blurR = bR[i00] * w00 + bR[i10] * w10 + bR[i01] * w01 + bR[i11] * w11
                    val blurG = bG[i00] * w00 + bG[i10] * w10 + bG[i01] * w01 + bG[i11] * w11
                    val blurB = bB[i00] * w00 + bB[i10] * w10 + bB[i01] * w01 + bB[i11] * w11

                    val p = dst[idx]
                    val alpha = p and -0x1000000
                    val sr = lut[(p ushr 16) and 0xFF]
                    val sg = lut[(p ushr 8) and 0xFF]
                    val sb = lut[p and 0xFF]
                    val keep = 1f - wBlur
                    val nr = ColorSpace.linearToSrgb8(sr * keep + blurR * wBlur)
                    val ng = ColorSpace.linearToSrgb8(sg * keep + blurG * wBlur)
                    val nb = ColorSpace.linearToSrgb8(sb * keep + blurB * wBlur)
                    dst[idx] = alpha or (nr shl 16) or (ng shl 8) or nb
                    idx++
                }
            }
        }
        return RgbImage(w, h, dst)
    }

    internal class LinCompiled(
        val label: String,
        val sx: Float,
        val sy: Float,
        val vx: Float,
        val vy: Float,
        val invLen2: Float,
        val exp: Float,
        val con: Float,
        val hi: Float,
        val sh: Float,
        val warm: Float,
        val sat: Float,
        val dh: Float,
    )

    internal class RadCompiled(
        val label: String,
        val cx: Float,
        val cy: Float,
        val invRx: Float,
        val invRy: Float,
        val edge0: Float,
        val edge1: Float,
        val invert: Boolean,
        val exp: Float,
        val sh: Float,
        val hi: Float,
        val warm: Float,
        val sat: Float,
        val clar: Float,
    )

    internal class HslCompiled(
        val key: String,
        val centerDeg: Float,
        val halfWidth: Float,
        val skinProtect: Boolean,
        val hueDeg: Float,
        val sat: Float,
        val lum: Float,
    )

    internal class CompiledDarkroom(
        val linList: Array<LinCompiled>,
        val radList: Array<RadCompiled>,
        val activeHsl: Array<HslCompiled>,
        val needLocalClarity: Boolean,
        val hasCg: Boolean,
        val cgShA: Float,
        val cgShB: Float,
        val cgHiA: Float,
        val cgHiB: Float,
        val cgPivot: Float,
        val summary: DarkroomSummary,
    ) {
        fun applyPixelInPlace(
            nx: Float,
            ny: Float,
            x: Int,
            y: Int,
            w: Int,
            h: Int,
            origL: Float,
            l16: ShortArray?,
            clarityCursor: LocalClarity.StripeClarityCursor?,
            skinField: SpatialSkinField?,
            hasSkinField: Boolean,
            scratch: PerceptualScratch,
        ): Boolean {
            var lOut = scratch.l
            var aOut = scratch.a
            var bOut = scratch.b
            var changed = false

            // 1. Graduated Linear ND / Atmosphere Masks
            var i = 0
            while (i < linList.size) {
                val m = linList[i]
                val t = ((nx - m.sx) * m.vx + (ny - m.sy) * m.vy) * m.invLen2
                val wm = 1f - ColorSpace.smoothstep(0f, 1f, t)
                if (wm > 0.002f) {
                    changed = true
                    if (abs(m.exp) > 1e-4f) {
                        val safe = if (m.exp > 0f) {
                            (1f - ColorSpace.smoothstep(0.76f, 0.96f, lOut)) * ColorSpace.smoothstep(0.02f, 0.14f, lOut)
                        } else {
                            ColorSpace.smoothstep(0.06f, 0.28f, lOut)
                        }
                        lOut += m.exp * 0.42f * wm * safe
                    }
                    if (abs(m.hi) > 1e-4f) {
                        lOut += m.hi * 0.30f * wm * ColorSpace.smoothstep(0.55f, 0.92f, lOut)
                    }
                    if (abs(m.sh) > 1e-4f) {
                        lOut += m.sh * 0.30f * wm * (1f - ColorSpace.smoothstep(0.14f, 0.52f, lOut))
                    }
                    if (abs(m.con) > 1e-4f) {
                        lOut = 0.5f + (lOut - 0.5f) * (1f + m.con * 0.65f * wm)
                    }
                    if (abs(m.dh) > 1e-4f) {
                        val floorPull = (1f - ColorSpace.smoothstep(0.10f, 0.72f, lOut)) * ColorSpace.smoothstep(0.04f, 0.18f, lOut)
                        lOut -= m.dh * 0.24f * wm * floorPull
                        val sc = 1f + m.dh * 0.26f * wm
                        aOut *= sc
                        bOut *= sc
                    }
                    if (abs(m.warm) > 1e-4f) {
                        val wMid = ColorSpace.smoothstep(0.08f, 0.26f, lOut) * (1f - ColorSpace.smoothstep(0.86f, 0.99f, lOut))
                        aOut += m.warm * 0.024f * wm * wMid
                        bOut += m.warm * 0.056f * wm * wMid
                    }
                    if (abs(m.sat) > 1e-4f) {
                        val sc = (1f + m.sat * 0.75f * wm).coerceAtLeast(0.15f)
                        aOut *= sc
                        bOut *= sc
                    }
                }
                i++
            }

            // 2. Radial Dodge / Burn / Local Clarity Brushes
            i = 0
            while (i < radList.size) {
                val m = radList[i]
                val dx = (nx - m.cx) * m.invRx
                val dy = (ny - m.cy) * m.invRy
                val dist = sqrt(dx * dx + dy * dy)
                val wmRaw = 1f - ColorSpace.smoothstep(m.edge0, m.edge1, dist)
                val wm = if (m.invert) 1f - wmRaw else wmRaw
                if (wm > 0.002f) {
                    changed = true
                    if (abs(m.exp) > 1e-4f) {
                        val safe = if (m.exp > 0f) {
                            (1f - ColorSpace.smoothstep(0.75f, 0.96f, lOut)) * ColorSpace.smoothstep(0.02f, 0.14f, lOut)
                        } else {
                            ColorSpace.smoothstep(0.06f, 0.26f, lOut)
                        }
                        lOut += m.exp * 0.38f * wm * safe
                    }
                    if (abs(m.sh) > 1e-4f) {
                        lOut += m.sh * 0.28f * wm * (1f - ColorSpace.smoothstep(0.14f, 0.52f, lOut))
                    }
                    if (abs(m.hi) > 1e-4f) {
                        lOut += m.hi * 0.28f * wm * ColorSpace.smoothstep(0.56f, 0.92f, lOut)
                    }
                    if (abs(m.warm) > 1e-4f) {
                        val wMid = ColorSpace.smoothstep(0.08f, 0.26f, lOut) * (1f - ColorSpace.smoothstep(0.86f, 0.99f, lOut))
                        aOut += m.warm * 0.022f * wm * wMid
                        bOut += m.warm * 0.052f * wm * wMid
                    }
                    if (abs(m.sat) > 1e-4f) {
                        val sc = (1f + m.sat * 0.72f * wm).coerceAtLeast(0.15f)
                        aOut *= sc
                        bOut *= sc
                    }
                    if (abs(m.clar) >= 0.015f) {
                        val sp = if (hasSkinField && skinField != null) skinField.sample(nx, ny) else 0f
                        if (clarityCursor != null) {
                            lOut = clarityCursor.clarifyPixel(x, y, origL, lOut, sp * 0.8f, m.clar * wm * 0.95f)
                        } else if (l16 != null && x in 1 until (w - 1) && y in 1 until (h - 1)) {
                            val row = y * w
                            val cL = LocalClarity.decodeL16(l16[row + x])
                            val avg = 0.25f * (
                                LocalClarity.decodeL16(l16[row + x - 1]) +
                                    LocalClarity.decodeL16(l16[row + x + 1]) +
                                    LocalClarity.decodeL16(l16[(y - 1) * w + x]) +
                                    LocalClarity.decodeL16(l16[(y + 1) * w + x])
                                )
                            val hp = (cL - avg).coerceIn(-0.06f, 0.06f)
                            lOut += hp * m.clar * wm * (1f - sp * 0.65f) * 0.85f
                        }
                    }
                }
                i++
            }

            lOut = lOut.coerceIn(0.005f, 0.996f)

            // 3. 8-Channel Skin-Safe OKLCh HSL Color Sculptor
            if (activeHsl.isNotEmpty()) {
                val c = sqrt(aOut * aOut + bOut * bOut)
                if (c > 0.010f) {
                    val hDeg = ColorSpace.fastAtan2Deg(bOut, aOut)
                    val chromaGate = ColorSpace.smoothstep(0.010f, 0.032f, c)
                    val sp = if (hasSkinField && skinField != null) skinField.sample(nx, ny) else 0f
                    var hueDelta = 0f
                    var satDelta = 0f
                    var lumDelta = 0f
                    var k = 0
                    while (k < activeHsl.size) {
                        val b = activeHsl[k]
                        val diff = ColorSpace.angleDiffDeg(hDeg, b.centerDeg)
                        if (diff < b.halfWidth * 1.45f) {
                            val wb = (1f - ColorSpace.smoothstep(b.halfWidth * 0.35f, b.halfWidth * 1.45f, diff)) * chromaGate
                            if (b.skinProtect && sp > 0.15f) {
                                hueDelta += b.hueDeg * wb * (1f - sp * 0.75f)
                                satDelta += b.sat * wb * (1f - sp * 0.55f)
                                lumDelta += b.lum * wb * (1f - sp * 0.30f)
                            } else {
                                hueDelta += b.hueDeg * wb
                                satDelta += b.sat * wb
                                lumDelta += b.lum * wb
                            }
                        }
                        k++
                    }
                    if (abs(hueDelta) > 0.05f || abs(satDelta) > 0.002f || abs(lumDelta) > 0.002f) {
                        changed = true
                        val newC = c * (1f + satDelta * 0.85f).coerceIn(0.15f, 1.48f)
                        if (abs(hueDelta) <= 0.05f) {
                            val ratio = newC / c
                            aOut *= ratio
                            bOut *= ratio
                        } else {
                            val newH = (hDeg + hueDelta) * (PI / 180.0)
                            aOut = (newC * cos(newH)).toFloat()
                            bOut = (newC * sin(newH)).toFloat()
                        }
                        lOut = (lOut + lumDelta * 0.24f * ColorSpace.smoothstep(0.10f, 0.30f, lOut) * (1f - ColorSpace.smoothstep(0.84f, 0.98f, lOut)))
                            .coerceIn(0.005f, 0.996f)
                    }
                }
            }

            // 4. 3-Way OKLab Split-Tone Film Grade (pure black & pure white preserved bit-exact!)
            if (hasCg && lOut > 0.025f && lOut < 0.975f) {
                val wSh = ColorSpace.smoothstep(0.025f, 0.15f, lOut) * (1f - ColorSpace.smoothstep(cgPivot - 0.12f, cgPivot + 0.18f, lOut))
                val wHi = ColorSpace.smoothstep(cgPivot - 0.10f, cgPivot + 0.20f, lOut) * (1f - ColorSpace.smoothstep(0.86f, 0.975f, lOut))
                if (wSh > 0.002f || wHi > 0.002f) {
                    changed = true
                    aOut += cgShA * wSh + cgHiA * wHi
                    bOut += cgShB * wSh + cgHiB * wHi
                }
            }

            scratch.l = lOut
            scratch.a = aOut
            scratch.b = bOut
            return changed
        }
    }

    internal fun compileDarkroom(darkroom: HumanDarkroomRecipe): CompiledDarkroom? {
        val strength = darkroom.strength.coerceIn(0f, 1f)
        if (strength < 0.01f) return null

        val linList = ArrayList<LinCompiled>(2)
        for (m in darkroom.linearMasks.take(2)) {
            if (!m.enabled) continue
            val sx = m.startX.coerceIn(0f, 1f)
            val sy = m.startY.coerceIn(0f, 1f)
            val ex = m.endX.coerceIn(0f, 1f)
            val ey = m.endY.coerceIn(0f, 1f)
            val vx = ex - sx
            val vy = ey - sy
            val len2 = vx * vx + vy * vy
            if (len2 < 0.002f) continue
            val exp = (m.exposure.coerceIn(-35, 35) / 100f) * strength
            val con = (m.contrast.coerceIn(-25, 25) / 100f) * strength
            val hi = (m.highlights.coerceIn(-35, 25) / 100f) * strength
            val sh = (m.shadows.coerceIn(-25, 30) / 100f) * strength
            val warm = (m.warmth.coerceIn(-25, 25) / 100f) * strength
            val sat = (m.saturation.coerceIn(-30, 25) / 100f) * strength
            val dh = (m.dehaze.coerceIn(-15, 35) / 100f) * strength
            if (abs(exp) + abs(con) + abs(hi) + abs(sh) + abs(warm) + abs(sat) + abs(dh) < 0.008f) continue
            linList += LinCompiled(m.label, sx, sy, vx, vy, 1f / len2, exp, con, hi, sh, warm, sat, dh)
        }

        val radList = ArrayList<RadCompiled>(3)
        var needLocalClarity = false
        for (m in darkroom.radialMasks.take(3)) {
            if (!m.enabled) continue
            val cx = m.x.coerceIn(0.02f, 0.98f)
            val cy = m.y.coerceIn(0.02f, 0.98f)
            val rx = m.radiusX.coerceIn(0.08f, 0.75f)
            val ry = m.radiusY.coerceIn(0.08f, 0.75f)
            val feather = m.feather.coerceIn(0.25f, 1f)
            val exp = (m.exposure.coerceIn(-32, 32) / 100f) * strength
            val sh = (m.shadows.coerceIn(-20, 30) / 100f) * strength
            val hi = (m.highlights.coerceIn(-25, 20) / 100f) * strength
            val warm = (m.warmth.coerceIn(-22, 25) / 100f) * strength
            val sat = (m.saturation.coerceIn(-30, 24) / 100f) * strength
            val clar = (m.clarity.coerceIn(-15, 28) / 100f) * strength
            if (abs(exp) + abs(sh) + abs(hi) + abs(warm) + abs(sat) + abs(clar) < 0.008f) continue
            if (abs(clar) >= 0.015f) needLocalClarity = true
            radList += RadCompiled(
                label = m.label,
                cx = cx,
                cy = cy,
                invRx = 1f / rx,
                invRy = 1f / ry,
                edge0 = max(0.05f, 1f - feather * 0.75f),
                edge1 = 1f + feather * 0.75f,
                invert = m.invert,
                exp = exp,
                sh = sh,
                hi = hi,
                warm = warm,
                sat = sat,
                clar = clar,
            )
        }

        val bandPairs = listOf(
            HSL_BANDS[0] to darkroom.hsl.reds,
            HSL_BANDS[1] to darkroom.hsl.oranges,
            HSL_BANDS[2] to darkroom.hsl.yellows,
            HSL_BANDS[3] to darkroom.hsl.greens,
            HSL_BANDS[4] to darkroom.hsl.cyans,
            HSL_BANDS[5] to darkroom.hsl.blues,
            HSL_BANDS[6] to darkroom.hsl.purples,
            HSL_BANDS[7] to darkroom.hsl.magentas,
        )
        val activeHsl = ArrayList<HslCompiled>(8)
        for ((def, adj) in bandPairs) {
            val hue = adj.hue.coerceIn(-def.maxHue, def.maxHue) * strength
            val sat = (adj.sat.coerceIn(-def.maxSat, def.maxSat) / 100f) * strength
            val lum = (adj.lum.coerceIn(-def.maxLum, def.maxLum) / 100f) * strength
            if (abs(hue) < 0.25f && abs(sat) < 0.01f && abs(lum) < 0.01f) continue
            activeHsl += HslCompiled(def.key, def.centerDeg, def.halfWidth, def.skinProtect, hue, sat, lum)
        }

        val cgIn = darkroom.colorGrade
        val cgShStr = (cgIn.shadowsStrength.coerceIn(0, 24) / 100f) * strength
        val cgHiStr = (cgIn.highlightsStrength.coerceIn(0, 24) / 100f) * strength
        val hasCg = cgIn.enabled && (cgShStr >= 0.01f || cgHiStr >= 0.01f)
        val cgShRad = (cgIn.shadowsHueDeg * PI / 180.0)
        val cgHiRad = (cgIn.highlightsHueDeg * PI / 180.0)
        val cgShA = (cos(cgShRad) * cgShStr * 0.082).toFloat()
        val cgShB = (sin(cgShRad) * cgShStr * 0.082).toFloat()
        val cgHiA = (cos(cgHiRad) * cgHiStr * 0.072).toFloat()
        val cgHiB = (sin(cgHiRad) * cgHiStr * 0.072).toFloat()
        val cgPivot = (0.48f - (cgIn.balance.coerceIn(-50, 50) / 100f) * 0.20f).coerceIn(0.32f, 0.64f)

        if (linList.isEmpty() && radList.isEmpty() && activeHsl.isEmpty() && !hasCg) {
            return null
        }

        val summary = DarkroomSummary(
            linearCount = linList.size,
            radialCount = radList.size,
            linearMasks = linList.map { CompiledLinearMaskSummary(it.label, it.sy, it.exp, it.hi) },
            radialMasks = radList.map { CompiledRadialMaskSummary(it.label, it.exp, it.sh) },
            hslBands = activeHsl.map { it.key },
            colorGrade = if (hasCg) cgIn else null,
        )
        return CompiledDarkroom(
            linList = linList.toTypedArray(),
            radList = radList.toTypedArray(),
            activeHsl = activeHsl.toTypedArray(),
            needLocalClarity = needLocalClarity,
            hasCg = hasCg,
            cgShA = cgShA,
            cgShB = cgShB,
            cgHiA = cgHiA,
            cgHiB = cgHiB,
            cgPivot = cgPivot,
            summary = summary,
        )
    }

    /**
     * Human Darkroom Local Masks (Graduated ND + Radial Dodge/Burn Brushes), 8-Channel Skin-Safe HSL,
     * and 3-Way OKLab Split-Tone Film Grade — 100% non-generative, parallel & in-place on `argb`.
     */
    fun applyDarkroomGrade(
        image: RgbImage,
        darkroom: HumanDarkroomRecipe,
        skinField: SpatialSkinField? = null,
        inPlace: Boolean = false,
    ): Pair<RgbImage, DarkroomSummary?> {
        val compiled = compileDarkroom(darkroom)
            ?: return (if (inPlace) image else image.copy()) to null

        val w = image.width
        val h = image.height
        val n = w * h
        val src = image.argb
        val dst = if (inPlace) src else IntArray(n)
        val lut = ColorSpace.SRGB8_TO_LINEAR
        val hasSkinField = skinField != null && skinField.coverageFraction >= 0.012f

        val l16 = if (compiled.needLocalClarity && w >= 4 && h >= 4) {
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
                    val origL = 0.21045426f * lC + 0.79361779f * mC - 0.00407205f * sC
                    scratch.l = origL
                    scratch.a = 1.97799850f * lC - 2.42859221f * mC + 0.45059371f * sC
                    scratch.b = 0.02590404f * lC + 0.78277177f * mC - 0.80867577f * sC

                    val changed = compiled.applyPixelInPlace(
                        nx = nx,
                        ny = ny,
                        x = x,
                        y = y,
                        w = w,
                        h = h,
                        origL = origL,
                        l16 = l16,
                        clarityCursor = null,
                        skinField = skinField,
                        hasSkinField = hasSkinField,
                        scratch = scratch,
                    )
                    dst[idx] = if (!changed) {
                        p
                    } else {
                        alpha or GamutMap.gamutMapOklabToRgb24(scratch.l, scratch.a, scratch.b, steps = 5)
                    }
                    idx++
                }
            }
        }

        return RgbImage(w, h, dst) to compiled.summary
    }

    private fun sampleBilinearArgb(src: IntArray, w: Int, h: Int, fx: Float, fy: Float): Int {
        val x0 = floor(fx).toInt().coerceIn(0, w - 1)
        val y0 = floor(fy).toInt().coerceIn(0, h - 1)
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val wx = fx - x0
        val wy = fy - y0
        val w00 = (1f - wx) * (1f - wy)
        val w10 = wx * (1f - wy)
        val w01 = (1f - wx) * wy
        val w11 = wx * wy

        val p00 = src[y0 * w + x0]
        val p10 = src[y0 * w + x1]
        val p01 = src[y1 * w + x0]
        val p11 = src[y1 * w + x1]

        val r = (((p00 ushr 16) and 0xFF) * w00 + ((p10 ushr 16) and 0xFF) * w10 + ((p01 ushr 16) and 0xFF) * w01 + ((p11 ushr 16) and 0xFF) * w11 + 0.5f).toInt().coerceIn(0, 255)
        val g = (((p00 ushr 8) and 0xFF) * w00 + ((p10 ushr 8) and 0xFF) * w10 + ((p01 ushr 8) and 0xFF) * w01 + ((p11 ushr 8) and 0xFF) * w11 + 0.5f).toInt().coerceIn(0, 255)
        val b = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 + (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11 + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun boxBlurH(
        sr: FloatArray, sg: FloatArray, sb: FloatArray,
        dr: FloatArray, dg: FloatArray, db: FloatArray,
        w: Int, h: Int, r: Int,
    ) {
        val inv = 1f / (2 * r + 1)
        for (y in 0 until h) {
            val row = y * w
            var accR = sr[row] * (r + 1)
            var accG = sg[row] * (r + 1)
            var accB = sb[row] * (r + 1)
            for (k in 1..r) {
                val ix = min(w - 1, k)
                accR += sr[row + ix]
                accG += sg[row + ix]
                accB += sb[row + ix]
            }
            for (x in 0 until w) {
                dr[row + x] = accR * inv
                dg[row + x] = accG * inv
                db[row + x] = accB * inv
                val rem = max(0, x - r)
                val add = min(w - 1, x + r + 1)
                accR += sr[row + add] - sr[row + rem]
                accG += sg[row + add] - sg[row + rem]
                accB += sb[row + add] - sb[row + rem]
            }
        }
    }

    private fun boxBlurV(
        sr: FloatArray, sg: FloatArray, sb: FloatArray,
        dr: FloatArray, dg: FloatArray, db: FloatArray,
        w: Int, h: Int, r: Int,
    ) {
        val inv = 1f / (2 * r + 1)
        for (x in 0 until w) {
            var accR = sr[x] * (r + 1)
            var accG = sg[x] * (r + 1)
            var accB = sb[x] * (r + 1)
            for (k in 1..r) {
                val iy = min(h - 1, k) * w + x
                accR += sr[iy]
                accG += sg[iy]
                accB += sb[iy]
            }
            for (y in 0 until h) {
                val idx = y * w + x
                dr[idx] = accR * inv
                dg[idx] = accG * inv
                db[idx] = accB * inv
                val rem = max(0, y - r) * w + x
                val add = min(h - 1, y + r + 1) * w + x
                accR += sr[add] - sr[rem]
                accG += sg[add] - sg[rem]
                accB += sb[add] - sb[rem]
            }
        }
    }

    private fun round3(v: Float): Float = round(v * 1000f) / 1000f
}
