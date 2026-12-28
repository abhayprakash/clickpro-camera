package com.daylight.colorengine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Coarse `48x48` spatial portrait face/skin coherence field.
 * Isolates bounded human faces/skin from terracotta jackets, concrete pavement,
 * and full-bleed architectural walls or tabletop surfaces.
 */
class SpatialSkinField(
    val gridW: Int,
    val gridH: Int,
    private val weights: FloatArray,
    val coverageFraction: Float,
    val centroidX: Float = 0.5f,
    val centroidY: Float = 0.42f,
) {
    fun sample(normX: Float, normY: Float): Float {
        if (coverageFraction <= 1e-4f) return 0f
        val fx = (normX.coerceIn(0f, 1f) * gridW - 0.5f).coerceIn(0f, (gridW - 1).toFloat())
        val fy = (normY.coerceIn(0f, 1f) * gridH - 0.5f).coerceIn(0f, (gridH - 1).toFloat())
        val x0 = fx.toInt().coerceIn(0, gridW - 1)
        val y0 = fy.toInt().coerceIn(0, gridH - 1)
        val x1 = min(gridW - 1, x0 + 1)
        val y1 = min(gridH - 1, y0 + 1)
        val wx = fx - x0
        val wy = fy - y0
        val r0 = y0 * gridW
        val r1 = y1 * gridW
        val v0 = weights[r0 + x0] * (1f - wx) + weights[r0 + x1] * wx
        val v1 = weights[r1 + x0] * (1f - wx) + weights[r1 + x1] * wx
        return (v0 * (1f - wy) + v1 * wy).coerceIn(0f, 1f)
    }

    /** Encodes `[0f, 1f]` grid row-major into unsigned `[0..255]` bytes for `GL_R8` `uSkinFieldTex`. */
    fun toByteArray(): ByteArray = ByteArray(weights.size) { i ->
        (weights[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
    }

    companion object {
        val EMPTY = SpatialSkinField(1, 1, floatArrayOf(0f), 0f)
    }
}

/**
 * Scene statistics computed on a lightweight (`<= 160 px`) linear-light proxy (`COLOR_PHYSICS_SPEC.md` §3.1).
 */
data class SceneStats(
    val p1L: Float,
    val p5L: Float,
    val p25L: Float,
    val p50L: Float,
    val p95L: Float,
    val p99L: Float,
    val meanC: Float,
    val darkFraction: Float,
    val nightWeight: Float,
    val neutralMeanR: Float,
    val neutralMeanG: Float,
    val neutralMeanB: Float,
    val cctKelvin: Float,
    val duv: Float,
    val subjectCenterX: Float,
    val subjectCenterY: Float,
    val subjectConfidence: Float,
    val brightNeutralMeanR: Float = neutralMeanR,
    val brightNeutralMeanG: Float = neutralMeanG,
    val brightNeutralMeanB: Float = neutralMeanB,
    val brightNeutralMeanB_Lab: Float = 0f,
    val brightNeutralWeight: Float = 0.1f,
    val skinField: SpatialSkinField = SpatialSkinField.EMPTY,
    val edgeClutterScore: Float = 0f,
    val gazeBiasX: Float = 0f,
)

/**
 * Stage 0 lightweight linear-light scene analyzer (`COLOR_PHYSICS_SPEC.md` §3.1).
 */
object SceneAnalyzer {

    fun analyze(image: RgbImage, maxProxyDim: Int = 160): SceneStats {
        val srcW = image.width
        val srcH = image.height
        val maxDim = max(srcW, srcH)
        val scale = if (maxDim > maxProxyDim) maxProxyDim.toFloat() / maxDim.toFloat() else 1f
        val pw = max(1, (srcW * scale).roundToInt())
        val ph = max(1, (srcH * scale).roundToInt())
        val n = pw * ph

        val lValues = FloatArray(n)
        val proxyL = FloatArray(n)
        val proxyC = FloatArray(n)
        val proxyH = FloatArray(n)

        var sumC = 0.0
        var darkCount = 0

        var sumNeutralW = 0.0
        var sumNeutralR = 0.0
        var sumNeutralG = 0.0
        var sumNeutralB = 0.0

        var sumBrightW = 0.0
        var sumBrightR = 0.0
        var sumBrightG = 0.0
        var sumBrightB = 0.0
        var sumBrightLabB = 0.0

        var sumAllR = 0.0
        var sumAllG = 0.0
        var sumAllB = 0.0

        var sumSubjW = 0.0
        var sumSubjX = 0.0
        var sumSubjY = 0.0

        val lut = ColorSpace.SRGB8_TO_LINEAR
        val argb = image.argb

        // Use nearest-strided sampling so proxy p1_L matches full-resolution shadow floor within <= 0.002!
        var idx = 0
        for (py in 0 until ph) {
            val sy = if (ph == srcH) py else ((py + 0.5f) * srcH / ph).toInt().coerceIn(0, srcH - 1)
            val row = sy * srcW
            val ny = (py + 0.5f) / ph

            for (px in 0 until pw) {
                val sx = if (pw == srcW) px else ((px + 0.5f) * srcW / pw).toInt().coerceIn(0, srcW - 1)
                val nx = (px + 0.5f) / pw

                val p = argb[row + sx]
                val rLin = lut[(p ushr 16) and 0xFF]
                val gLin = lut[(p ushr 8) and 0xFF]
                val bLin = lut[p and 0xFF]

                sumAllR += rLin
                sumAllG += gLin
                sumAllB += bLin

                val lab = ColorSpace.linearSrgbToOklab(rLin, gLin, bLin)
                val l = lab.l
                val c = sqrt(lab.a * lab.a + lab.b * lab.b)
                val lch = ColorSpace.oklabToOklch(l, lab.a, lab.b)

                lValues[idx] = l
                proxyL[idx] = l
                proxyC[idx] = c
                proxyH[idx] = lch.hDeg
                idx++

                sumC += c
                if (l < 0.30f) darkCount++

                if (l > 0.15f && l < 0.92f) {
                    val cn = c / 0.045f
                    val wn = exp(-(cn * cn))
                    sumNeutralW += wn
                    sumNeutralR += wn * rLin
                    sumNeutralG += wn * gLin
                    sumNeutralB += wn * bLin
                }

                if (l in 0.55f..0.95f && c < 0.040f) {
                    val cb = c / 0.024f
                    val wb = exp(-(cb * cb)) * ColorSpace.smoothstep(0.55f, 0.70f, l)
                    sumBrightW += wb
                    sumBrightR += wb * rLin
                    sumBrightG += wb * gLin
                    sumBrightB += wb * bLin
                    sumBrightLabB += wb * lab.b
                }

                // General central-contrast + warmth saliency (augmented below by face skin centroid when detected)
                val skinW = skinLikelihood(l, c, lch.hDeg)
                val dx = nx - 0.5f
                val dy = ny - 0.46f
                val centerPrior = exp(-((dx * dx + dy * dy) / 0.20f))
                val salW = (0.65f * skinW + 0.35f * (c.coerceAtMost(0.14f) / 0.14f)) * centerPrior
                if (salW > 0.06f) {
                    sumSubjW += salW
                    sumSubjX += salW * nx
                    sumSubjY += salW * ny
                }
            }
        }

        // Edge-clutter score for live composition guidance ("Clean frame"): high border gradient energy vs center
        var borderEnergy = 0.0
        var borderCount = 0
        var centerEnergy = 0.0
        var centerCount = 0
        if (pw >= 8 && ph >= 8) {
            val bxLo = (pw * 0.10f).toInt()
            val bxHi = (pw * 0.90f).toInt()
            val byLo = (ph * 0.10f).toInt()
            val byHi = (ph * 0.90f).toInt()
            for (y in 1 until (ph - 1)) {
                val r = y * pw
                val isBorderY = y < byLo || y >= byHi
                for (x in 1 until (pw - 1)) {
                    val gx = abs(proxyL[r + x + 1] - proxyL[r + x - 1])
                    val gy = abs(proxyL[r + pw + x] - proxyL[r - pw + x])
                    val grad = gx + gy
                    val isBorder = isBorderY || x < bxLo || x >= bxHi
                    if (isBorder) {
                        borderEnergy += grad
                        borderCount++
                    } else {
                        centerEnergy += grad
                        centerCount++
                    }
                }
            }
        }
        val avgBorder = if (borderCount > 0) (borderEnergy / borderCount).toFloat() else 0f
        val avgCenter = if (centerCount > 0) (centerEnergy / centerCount).toFloat() else 0.05f
        val clutterRatio = avgBorder / max(0.025f, avgCenter)
        val edgeClutterScore = (
            ColorSpace.smoothstep(0.040f, 0.14f, avgBorder) *
                ColorSpace.smoothstep(0.90f, 1.55f, clutterRatio)
            ).coerceIn(0f, 1f)

        lValues.sort()
        val p1 = percentileSorted(lValues, 0.01f)
        val p5 = percentileSorted(lValues, 0.05f)
        val p25 = percentileSorted(lValues, 0.25f)
        val p50 = percentileSorted(lValues, 0.50f)
        val p95 = percentileSorted(lValues, 0.95f)
        val p99 = percentileSorted(lValues, 0.99f)
        val meanC = (sumC / n).toFloat()
        val darkFraction = darkCount.toFloat() / n.toFloat()

        val nightWeight = ColorSpace.smoothstep(0.49f, 0.43f, p50) *
            ColorSpace.smoothstep(0.25f, 0.18f, p1) *
            ColorSpace.smoothstep(0.08f, 0.16f, darkFraction)

        val (barR, barG, barB) = if (sumNeutralW >= 0.04 * n) {
            Triple(
                (sumNeutralR / sumNeutralW).toFloat(),
                (sumNeutralG / sumNeutralW).toFloat(),
                (sumNeutralB / sumNeutralW).toFloat(),
            )
        } else {
            Triple(
                (sumAllR / n).toFloat(),
                (sumAllG / n).toFloat(),
                (sumAllB / n).toFloat(),
            )
        }

        val brightWeightNorm = (sumBrightW / n).toFloat().coerceIn(0f, 1f)
        val (brightR, brightG, brightB) = if (sumBrightW >= 0.005 * n) {
            Triple(
                (sumBrightR / sumBrightW).toFloat(),
                (sumBrightG / sumBrightW).toFloat(),
                (sumBrightB / sumBrightW).toFloat(),
            )
        } else {
            Triple(barR, barG, barB)
        }
        val brightLabB = if (sumBrightW >= 0.005 * n) (sumBrightLabB / sumBrightW).toFloat() else 0f

        val illum = ColorSpace.estimateIlluminantCctDuv(barR, barG, barB)

        val skinField = buildSpatialSkinField(pw, ph, proxyL, proxyC, proxyH)

        // Prioritize detected compact portrait/face centroid for M7 Subject Separation so faces NEVER darken!
        val genericConf = (sumSubjW / (0.11 * n)).toFloat().coerceIn(0f, 1f)
        val genericX = if (sumSubjW > 1e-3) (sumSubjX / sumSubjW).toFloat().coerceIn(0.18f, 0.82f) else 0.5f
        val genericY = if (sumSubjW > 1e-3) (sumSubjY / sumSubjW).toFloat().coerceIn(0.18f, 0.82f) else 0.46f

        val hasFaceCluster = skinField.coverageFraction >= 0.025f
        val subjConf = if (hasFaceCluster) {
            max(genericConf, ColorSpace.smoothstep(0.02f, 0.08f, skinField.coverageFraction) * 0.92f)
        } else {
            genericConf
        }
        val subjX = if (hasFaceCluster) skinField.centroidX else genericX
        val subjY = if (hasFaceCluster) skinField.centroidY else genericY

        val gazeBiasX = if (hasFaceCluster && subjConf >= 0.30f) {
            estimateGazeBiasX(pw, ph, proxyL, proxyC, proxyH, skinField)
        } else {
            0f
        }

        return SceneStats(
            p1L = p1,
            p5L = p5,
            p25L = p25,
            p50L = p50,
            p95L = p95,
            p99L = p99,
            meanC = meanC,
            darkFraction = darkFraction,
            nightWeight = nightWeight,
            neutralMeanR = barR,
            neutralMeanG = barG,
            neutralMeanB = barB,
            brightNeutralMeanR = brightR,
            brightNeutralMeanG = brightG,
            brightNeutralMeanB = brightB,
            brightNeutralMeanB_Lab = brightLabB,
            brightNeutralWeight = brightWeightNorm,
            cctKelvin = illum.cctKelvin,
            duv = illum.duv,
            subjectCenterX = subjX,
            subjectCenterY = subjY,
            subjectConfidence = subjConf,
            skinField = skinField,
            edgeClutterScore = edgeClutterScore,
            gazeBiasX = gazeBiasX,
        )
    }

    /**
     * Deterministic, < 0.3 ms Looking Room gaze-direction estimator (`gazeBiasX in [-1f, +1f]`).
     * Negative = facing/looking LEFT; positive = facing/looking RIGHT; `0f` = front-facing or non-portrait.
     */
    internal fun estimateGazeBiasX(
        pw: Int,
        ph: Int,
        proxyL: FloatArray,
        proxyC: FloatArray,
        proxyH: FloatArray,
        skinField: SpatialSkinField,
    ): Float {
        val totalPx = pw * ph
        if (pw < 12 || ph < 12 || skinField.coverageFraction < 0.030f) return 0f

        var minSx = 1f
        var maxSx = 0f
        var minSy = 1f
        var maxSy = 0f
        var sumW = 0.0
        var sumX = 0.0
        var sumY = 0.0
        var trueSkinPx = 0

        for (py in 0 until ph) {
            val ny = (py + 0.5f) / ph
            val row = py * pw
            for (px in 0 until pw) {
                val nx = (px + 0.5f) / pw
                val idx = row + px
                val w = skinField.sample(nx, ny)
                if (w >= 0.28f) {
                    val sLik = skinLikelihood(proxyL[idx], proxyC[idx], proxyH[idx])
                    if (sLik >= 0.22f) {
                        trueSkinPx++
                        if (nx < minSx) minSx = nx
                        if (nx > maxSx) maxSx = nx
                        if (ny < minSy) minSy = ny
                        if (ny > maxSy) maxSy = ny
                        val wt = w * sLik
                        sumW += wt
                        sumX += wt * nx
                        sumY += wt * ny
                    }
                }
            }
        }
        if (trueSkinPx.toFloat() / totalPx < 0.030f || sumW < 6.0 || maxSx <= minSx) return 0f

        val cx = (sumX / sumW).toFloat()
        val rawFw = maxSx - minSx
        val rawFh = maxSy - minSy
        if (rawFw !in 0.07f..0.48f || rawFh < 0.09f) return 0f
        val aspect = rawFh / rawFw
        if (aspect !in 0.65f..2.20f) return 0f
        val fw = rawFw.coerceAtLeast(0.08f)
        val fh = rawFh.coerceAtLeast(0.10f)

        // 1. Hair / back-of-head mass asymmetry immediately flanking left vs right side of face box
        val bandY0 = (minSy - 0.06f * fh).coerceIn(0f, 1f)
        val bandY1 = (minSy + 0.72f * fh).coerceIn(bandY0 + 0.04f, 1f)
        val leftX0 = (minSx - 0.55f * fw).coerceIn(0f, 1f)
        val leftX1 = (minSx + 0.08f * fw).coerceIn(leftX0 + 0.02f, 1f)
        val rightX0 = (maxSx - 0.08f * fw).coerceIn(0f, 1f)
        val rightX1 = (maxSx + 0.55f * fw).coerceIn(rightX0 + 0.02f, 1f)

        var leftHair = 0f
        var leftTotal = 0
        var rightHair = 0f
        var rightTotal = 0

        // 2. Horizontal facial feature edge energy (nose/eye/mouth detail side vs smooth cheek/ear side)
        val featY0 = (minSy + 0.18f * fh).coerceIn(0f, 1f)
        val featY1 = (minSy + 0.80f * fh).coerceIn(featY0 + 0.04f, 1f)
        var leftEdge = 0.0
        var rightEdge = 0.0

        for (py in 1 until (ph - 1)) {
            val ny = (py + 0.5f) / ph
            if (ny < bandY0 || ny > max(bandY1, featY1)) continue
            val row = py * pw
            for (px in 1 until (pw - 1)) {
                val nx = (px + 0.5f) / pw
                val idx = row + px
                val sw = skinField.sample(nx, ny)
                val l = proxyL[idx]
                val c = proxyC[idx]

                if (ny in bandY0..bandY1) {
                    val isHair = if (sw < 0.22f && l < 0.38f && c < 0.048f) 1f else 0f
                    if (nx in leftX0..leftX1) {
                        leftHair += isHair
                        leftTotal++
                    } else if (nx in rightX0..rightX1) {
                        rightHair += isHair
                        rightTotal++
                    }
                }

                if (ny in featY0..featY1 && sw >= 0.22f) {
                    val gx = abs(proxyL[idx + 1] - proxyL[idx - 1])
                    val gy = abs(proxyL[idx + pw] - proxyL[idx - pw])
                    val grad = (gx + gy).toDouble()
                    if (nx < cx - 0.04f * fw) {
                        leftEdge += grad
                    } else if (nx > cx + 0.04f * fw) {
                        rightEdge += grad
                    }
                }
            }
        }

        val leftHairFrac = if (leftTotal > 0) leftHair / leftTotal else 0f
        val rightHairFrac = if (rightTotal > 0) rightHair / rightTotal else 0f
        // Positive hairAsym = hair/back-of-head on LEFT -> subject looking RIGHT
        val hairAsym = (leftHairFrac - rightHairFrac).coerceIn(-1f, 1f)

        val totalEdge = leftEdge + rightEdge
        // Positive edgeAsym = eyes/nose/lips profile features concentrated on RIGHT -> subject looking RIGHT
        val edgeAsym = if (totalEdge > 0.2) ((rightEdge - leftEdge) / totalEdge).toFloat().coerceIn(-1f, 1f) else 0f

        val skinSkew = ((cx - 0.5f * (minSx + maxSx)) / fw).coerceIn(-1f, 1f)

        val rawBias = 0.72f * hairAsym + 0.58f * edgeAsym + 0.40f * skinSkew
        val absBias = abs(rawBias)
        if (absBias <= 0.18f) return 0f
        val mag = ColorSpace.smoothstep(0.18f, 0.55f, absBias)
        return (if (rawBias > 0f) mag else -mag).coerceIn(-1f, 1f)
    }

    /**
     * Continuous Fitzpatrick I–VI skin likelihood weight in `[0, 1]` (`COLOR_PHYSICS_SPEC.md` §3.6A).
     */
    fun skinLikelihood(l: Float, c: Float, hDeg: Float): Float {
        val wH = 1f - ColorSpace.smoothstep(10f, 18f, ColorSpace.angleDiffDeg(hDeg, 39f))
        if (wH <= 0f) return 0f
        val wC = ColorSpace.smoothstep(0.017f, 0.032f, c) * (1f - ColorSpace.smoothstep(0.056f, 0.072f, c))
        val wL = ColorSpace.smoothstep(0.24f, 0.34f, l) * (1f - ColorSpace.smoothstep(0.78f, 0.88f, l))
        return wH * wC * wL
    }

    /**
     * Builds a tight `48x48` spatial portrait face coherence field:
     * 1. Seeds strict human skin chromaticity (`h ~ 39° ± 16°`, `C in [0.018, 0.064]`) so high-chroma
     *    terracotta jackets (`C >= 0.067, h <= 28°`) and yellow wood (`h >= 55°`) stay excluded.
     * 2. Rejects connected components touching outer borders (walls/sky/bottom-edge jackets/tables)
     *    or spanning `> 44%` of frame width.
     * 3. Uses short cheek-to-forehead propagation + 1-pass `[1, 2, 1]/4` smoothing (zero 45px pavement halo!).
     */
    private fun buildSpatialSkinField(
        pw: Int,
        ph: Int,
        proxyL: FloatArray,
        proxyC: FloatArray,
        proxyH: FloatArray,
    ): SpatialSkinField {
        val gw = min(48, pw)
        val gh = min(48, ph)
        if (gw < 4 || gh < 4) {
            var sum = 0f
            for (i in proxyL.indices) {
                sum += skinLikelihood(proxyL[i], proxyC[i], proxyH[i])
            }
            val avg = (sum / max(1, proxyL.size)).coerceIn(0f, 1f)
            return SpatialSkinField(1, 1, floatArrayOf(avg), avg)
        }

        val grid = FloatArray(gw * gh)
        val cellMeanC = FloatArray(gw * gh)
        val cellForeheadEligible = FloatArray(gw * gh)
        for (gy in 0 until gh) {
            val y0 = (gy * ph) / gh
            val y1 = max(y0 + 1, ((gy + 1) * ph) / gh).coerceAtMost(ph)
            for (gx in 0 until gw) {
                val x0 = (gx * pw) / gw
                val x1 = max(x0 + 1, ((gx + 1) * pw) / gw).coerceAtMost(pw)
                var sum = 0f
                var sumC = 0f
                var sumFh = 0f
                var cnt = 0
                for (y in y0 until y1) {
                    val row = y * pw
                    for (x in x0 until x1) {
                        val l = proxyL[row + x]
                        val c = proxyC[row + x]
                        val h = proxyH[row + x]
                        // Tight human skin seed (excludes terracotta jacket C>=0.065, h<=29° and wood h>=55°)
                        val wH = 1f - ColorSpace.smoothstep(9f, 16f, ColorSpace.angleDiffDeg(h, 39f))
                        val wC = ColorSpace.smoothstep(0.020f, 0.032f, c) * (1f - ColorSpace.smoothstep(0.052f, 0.068f, c))
                        val wL = ColorSpace.smoothstep(0.26f, 0.36f, l) * (1f - ColorSpace.smoothstep(0.76f, 0.86f, l))
                        sum += wH * wC * wL
                        sumC += c
                        // Backlit forehead cells are bright (L in 0.42..0.94) and NOT green foliage or deep sky blue
                        val notFoliage = ColorSpace.smoothstep(28f, 45f, ColorSpace.angleDiffDeg(h, 128f))
                        val notDeepSkyBlue = if (c > 0.032f && ColorSpace.angleDiffDeg(h, 238f) < 35f) 0f else 1f
                        val isFh = ColorSpace.smoothstep(0.42f, 0.54f, l) *
                            (1f - ColorSpace.smoothstep(0.88f, 0.95f, l)) *
                            notFoliage * notDeepSkyBlue
                        sumFh += isFh
                        cnt++
                    }
                }
                val gIdx = gy * gw + gx
                grid[gIdx] = sum / max(1, cnt)
                cellMeanC[gIdx] = sumC / max(1, cnt)
                cellForeheadEligible[gIdx] = (sumFh / max(1, cnt)).coerceIn(0f, 1f)
            }
        }

        val visited = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        val filtered = grid.copyOf()

        for (start in grid.indices) {
            if (visited[start] || grid[start] < 0.24f) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true

            var leftEdgeHits = 0
            var rightEdgeHits = 0
            var topEdgeHits = 0
            var bottomEdgeHits = 0
            var minCx = gw
            var maxCx = -1
            var sumCy = 0
            var sumCompC = 0f

            while (head < tail) {
                val curr = queue[head++]
                val cx = curr % gw
                val cy = curr / gw
                if (cx == 0) leftEdgeHits++
                if (cx == gw - 1) rightEdgeHits++
                if (cy == 0) topEdgeHits++
                if (cy == gh - 1) bottomEdgeHits++
                if (cx < minCx) minCx = cx
                if (cx > maxCx) maxCx = cx
                sumCy += cy
                sumCompC += cellMeanC[curr]

                for (dy in -1..1) {
                    val ny = cy + dy
                    if (ny !in 0 until gh) continue
                    for (dx in -1..1) {
                        val nx = cx + dx
                        if (nx !in 0 until gw) continue
                        val ni = ny * gw + nx
                        if (!visited[ni] && grid[ni] >= 0.24f) {
                            visited[ni] = true
                            queue[tail++] = ni
                        }
                    }
                }
            }

            val compSpanW = (maxCx - minCx + 1).toFloat() / gw.toFloat()
            val compMeanY = sumCy.toFloat() / max(1, tail) / gh.toFloat()
            val compMeanC = sumCompC / max(1, tail)

            val isVerticalWall = leftEdgeHits >= 3 || rightEdgeHits >= 3
            val isTopSpanBackground = topEdgeHits >= 3
            val isBottomGarmentOrTable = bottomEdgeHits >= 2 || (compMeanY > 0.66f && compSpanW > 0.28f)
            val isWideOrTooSaturated = compSpanW > 0.44f || compMeanC > 0.058f || tail < 5
            if (isVerticalWall || isTopSpanBackground || isBottomGarmentOrTable || isWideOrTooSaturated) {
                for (k in 0 until tail) {
                    filtered[queue[k]] = 0f
                }
            }
        }

        // Propagate upward strictly into forehead-eligible cells above cheeks (never into dark hair or green foliage!)
        val dilated = FloatArray(gw * gh)
        val maxLookDown = max(2, gh / 4)
        for (y in 0 until gh) {
            for (x in 0 until gw) {
                val cellIdx = y * gw + x
                var best = filtered[cellIdx]
                val fhGate = cellForeheadEligible[cellIdx]
                if (fhGate > 0.05f) {
                    for (dy in 1..maxLookDown) {
                        val sy = y + dy
                        if (sy >= gh) break
                        val decay = 1f - (dy.toFloat() / (maxLookDown + 2f)) * 0.14f
                        best = max(best, filtered[sy * gw + x] * decay * fhGate)
                    }
                }
                dilated[cellIdx] = best
            }
        }

        // Single gentle 3-tap separable [1, 2, 1]/4 smoothing (keeps boundaries crisp near hairline/concrete!)
        val tmp = FloatArray(gw * gh)
        val curr = FloatArray(gw * gh)
        for (y in 0 until gh) {
            val r = y * gw
            for (x in 0 until gw) {
                val xm1 = max(0, x - 1)
                val xp1 = min(gw - 1, x + 1)
                tmp[r + x] = 0.25f * (dilated[r + xm1] + 2f * dilated[r + x] + dilated[r + xp1])
            }
        }
        for (y in 0 until gh) {
            val ym1 = max(0, y - 1) * gw
            val y0 = y * gw
            val yp1 = min(gh - 1, y + 1) * gw
            for (x in 0 until gw) {
                curr[y0 + x] = 0.25f * (tmp[ym1 + x] + 2f * tmp[y0 + x] + tmp[yp1 + x])
            }
        }

        var activeCells = 0
        var sumW = 0f
        var sumWX = 0f
        var sumWY = 0f
        for (y in 0 until gh) {
            val ny = (y + 0.5f) / gh
            for (x in 0 until gw) {
                val v = curr[y * gw + x]
                if (v >= 0.22f) {
                    activeCells++
                    val nx = (x + 0.5f) / gw
                    sumW += v
                    sumWX += v * nx
                    sumWY += v * ny
                }
            }
        }
        val coverage = activeCells.toFloat() / (gw * gh).toFloat()
        val cx = if (sumW > 1e-4f) (sumWX / sumW).coerceIn(0.20f, 0.80f) else 0.5f
        val cy = if (sumW > 1e-4f) (sumWY / sumW).coerceIn(0.20f, 0.72f) else 0.42f
        return SpatialSkinField(gw, gh, curr, coverage, cx, cy)
    }

    internal fun percentileSorted(sorted: FloatArray, q: Float): Float {
        if (sorted.isEmpty()) return 0f
        if (sorted.size == 1) return sorted[0]
        val pos = (q.coerceIn(0f, 1f) * (sorted.size - 1))
        val i0 = pos.toInt().coerceIn(0, sorted.size - 1)
        val i1 = min(sorted.size - 1, i0 + 1)
        val frac = pos - i0
        return sorted[i0] * (1f - frac) + sorted[i1] * frac
    }
}
