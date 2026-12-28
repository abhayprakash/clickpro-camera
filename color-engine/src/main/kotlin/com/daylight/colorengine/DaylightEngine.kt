package com.daylight.colorengine

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure-JVM linear-light OKLab/OKLCh computational photography engine for Daylight.
 * Zero `android.*` dependencies so identical production code executes on Android devices
 * and in headless JVM verification & benchmark harnesses.
 */
object DaylightEngine {

    /**
     * Processes an 8-bit `0xAARRGGBB` sRGB image through the Daylight linear-light OKLab pipeline.
     * Never mutates [image]'s input pixel array; returns a fresh [RgbImage].
     */
    fun process(
        image: RgbImage,
        config: DaylightConfig = DaylightConfig(),
    ): DaylightResult {
        return DaylightPipeline.execute(image, config, inPlace = false)
    }

    /**
     * Memory-optimized variant of [process] for mobile camera capture pipelines where the caller
     * no longer needs the input [RgbImage] buffer. Reuses `image.argb` in place (~50 MB saved on 12 MP).
     */
    fun processInPlace(
        image: RgbImage,
        config: DaylightConfig = DaylightConfig(),
    ): DaylightResult {
        return DaylightPipeline.execute(image, config, inPlace = true)
    }

    /**
     * Processes [image] with [config] and applies user [delta] adjustments (relative to Daylight's
     * auto output) in linear-light OKLab/OKLCh. When `delta == GooglePhotosControls.ZERO`, returns
     * the exact bit-for-bit same output as [process].
     */
    fun processWithAdjustments(
        image: RgbImage,
        config: DaylightConfig = DaylightConfig(),
        delta: GooglePhotosControls = GooglePhotosControls.ZERO,
    ): DaylightResult {
        val base = DaylightPipeline.execute(image, config, inPlace = false)
        val clamped = delta.clamped()
        if (clamped.isZero()) return base
        val adjustedImg = GooglePhotosAdjuster.applyDelta(base.image, clamped, inPlace = true)
        val mergedHorizon = base.report.horizonAngleDeg + clamped.straightenDeg
        return base.copy(
            image = adjustedImg,
            report = base.report.copy(horizonAngleDeg = mergedHorizon),
        )
    }

    /**
     * Memory-optimized variant of [processWithAdjustments] reusing `image.argb` in place.
     */
    fun processWithAdjustmentsInPlace(
        image: RgbImage,
        config: DaylightConfig = DaylightConfig(),
        delta: GooglePhotosControls = GooglePhotosControls.ZERO,
    ): DaylightResult {
        val base = DaylightPipeline.execute(image, config, inPlace = true)
        val clamped = delta.clamped()
        if (clamped.isZero()) return base
        val adjustedImg = GooglePhotosAdjuster.applyDelta(base.image, clamped, inPlace = true)
        val mergedHorizon = base.report.horizonAngleDeg + clamped.straightenDeg
        return base.copy(
            image = adjustedImg,
            report = base.report.copy(horizonAngleDeg = mergedHorizon),
        )
    }

    /**
     * Fast direct delta refinement on an already-processed image (e.g., <= 1080px Review preview),
     * running in < 90 ms for smooth 60fps-feel slider interaction without re-analyzing the scene.
     */
    fun applyControlDelta(
        processedImage: RgbImage,
        delta: GooglePhotosControls,
        inPlace: Boolean = false,
    ): RgbImage = GooglePhotosAdjuster.applyDelta(processedImage, delta, inPlace = inPlace)

    /**
     * Lightweight real-time viewfinder frame analysis (~160px proxy) returning GPU shader uniforms
     * (`ShaderUniforms`) plus live saliency `(subjectX, subjectY, subjectConfidence)` and
     * whisper-quiet coaching flags (`isLowLight`, `edgeClutterScore`, `estimatedHorizonDeg`).
     */
    fun analyzePreviewFrame(
        proxyImage: RgbImage,
        config: DaylightConfig = DaylightConfig(),
    ): PreviewAnalysis {
        val lookParams = LookParams.forLook(config.look)
        val stats = SceneAnalyzer.analyze(proxyImage)
        val wb = AtmosphericWhiteBalance.computeGains(stats, lookParams)
        val toneParams = ToneCurve.computeParams(
            stats = stats,
            lookParams = lookParams,
            userBrilliance = config.brilliance,
        )
        val vigStrength = SubjectSeparation.vignetteStrengthForConfidence(stats.subjectConfidence)
        val uniforms = buildUniforms(
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            stats = stats,
            vigStrength = vigStrength,
            clarityActive = true,
            skinActive = true,
        )
        val horizonEst = if (config.autoLevelHorizon) {
            HorizonLeveler.detectHorizon(proxyImage, maxProxyDim = 240)
        } else {
            HorizonLeveler.HorizonEstimate(0f, 0f, 0f, 0f, shouldAutoLevel = false)
        }
        return PreviewAnalysis(
            uniforms = uniforms,
            subjectX = stats.subjectCenterX,
            subjectY = stats.subjectCenterY,
            subjectConfidence = stats.subjectConfidence,
            isLowLight = stats.nightWeight >= 0.40f || stats.p50L < 0.44f,
            edgeClutterScore = stats.edgeClutterScore,
            estimatedHorizonDeg = horizonEst.detectedAngleDeg,
            meanLuma = stats.p50L,
            skinField = stats.skinField.toByteArray(),
            skinFieldWidth = stats.skinField.gridW,
            skinFieldHeight = stats.skinField.gridH,
            gazeBiasX = stats.gazeBiasX,
        )
    }

    internal fun buildUniforms(
        wb: WbGains,
        toneParams: ToneCurveParams,
        lookParams: LookParams,
        stats: SceneStats,
        vigStrength: Float,
        clarityActive: Boolean,
        skinActive: Boolean,
    ): ShaderUniforms = ShaderUniforms(
        wbGainR = wb.r,
        wbGainG = wb.g,
        wbGainB = wb.b,
        p1 = toneParams.p1,
        y1 = toneParams.y1,
        knee = toneParams.knee,
        midLift = toneParams.midLift,
        hiBoost = toneParams.hiBoost,
        pivot = toneParams.pivot,
        contrastLo = toneParams.contrastLo,
        contrastHi = toneParams.contrastHi,
        clarityStrength = if (clarityActive) lookParams.clarityStrength else 0f,
        vibranceStrength = lookParams.vibranceStrength,
        warmHighlight = lookParams.highlightWarmth,
        nightWeight = stats.nightWeight,
        subjectCenterX = stats.subjectCenterX,
        subjectCenterY = stats.subjectCenterY,
        vignetteStrength = vigStrength,
        chromaCap = lookParams.chromaCap,
        skinProtectionStrength = if (skinActive) 1f else 0f,
        toneK1 = toneParams.k1,
        toneK2 = toneParams.k2,
        toneK3 = toneParams.k3,
        toneK4 = toneParams.k4,
        toneY0 = toneParams.splY0,
        toneY1 = toneParams.splY1,
        toneY2 = toneParams.splY2,
        toneY3 = toneParams.splY3,
        toneY4 = toneParams.splY4,
        toneS0 = toneParams.splS0,
        toneS1 = toneParams.splS1,
        toneS2 = toneParams.splS2,
        toneS3 = toneParams.splS3,
        toneS4 = toneParams.splS4,
        toneS5 = toneParams.splS5,
        userBrilliance = toneParams.userBrilliance,
    )
}

internal object DaylightPipeline {

    // Complete 8-stage low-memory streaming pipeline (~7 bytes/px peak in place vs ~51 bytes/px previously):
    // M3 (Atmospheric WB) + M2 (Slope-Bounded Black Anchor) + M1 (True-Bright Color) +
    // M5 (Streaming Halo-Free Bilateral Clarity) + M7 (Optical Subject Separation) +
    // M4 (Edge-Aware Skin Protection) + M6 (Gradient-Voted Hough Micro-Horizon Auto-Level).
    private val skinStage: SkinProtectionStage = SkinProtection
    private val clarityStage: LocalClarityStage = LocalClarity
    private val separationStage: SubjectSeparationStage = SubjectSeparation
    private val horizonStage: HorizonLevelStage = HorizonLeveler

    fun execute(image: RgbImage, config: DaylightConfig, inPlace: Boolean = false): DaylightResult {
        val lookParams = LookParams.forLook(config.look)

        // Stage 0: Lightweight linear-light scene analysis (160px proxy + 48x48 portrait coherence field)
        val stats = SceneAnalyzer.analyze(image)

        // Detect horizon on clean input luma BEFORE any in-place pixel mutation (384px proxy = ~1 MB)
        var detectedHorizonDeg = 0f
        var shouldAutoLevelHorizon = false
        if (config.autoLevelHorizon && horizonStage.isEnabled && horizonStage === HorizonLeveler) {
            val est = HorizonLeveler.detectHorizon(image)
            detectedHorizonDeg = est.detectedAngleDeg
            shouldAutoLevelHorizon = est.shouldAutoLevel
        }

        // Stage 1 (M3): Atmospheric Partial Chromatic Adaptation (White Balance)
        val wb = AtmosphericWhiteBalance.computeGains(stats, lookParams)

        // Stage 3 params (M2 + M1-L): Slope-bounded C1 spline shadow anchor + midtone brilliance + highlight shoulder
        val toneParams = ToneCurve.computeParams(
            stats = stats,
            lookParams = lookParams,
            userBrilliance = config.brilliance,
        )

        val vigStrength = if (separationStage.isEnabled) {
            SubjectSeparation.vignetteStrengthForConfidence(stats.subjectConfidence)
        } else {
            0f
        }

        val width = image.width
        val height = image.height
        val n = width * height
        val srcArgb = image.argb
        val lut = ColorSpace.SRGB8_TO_LINEAR

        val wbR = wb.r
        val wbG = wb.g
        val wbB = wb.b

        val useClarity = clarityStage.isEnabled && lookParams.clarityStrength > 1e-4f && width >= 4 && height >= 4
        val dstArgb = if (inPlace) srcArgb else IntArray(n)

        var protectedSkinPixels = 0

        // Scope temporary clarity buffers tightly so GC can reclaim them before optional horizon rotation!
        run {
            val clarityCtx: LocalClarity.StreamingClarityContext? = if (useClarity) {
                // Pass 1 (only when clarity enabled): populate compact 16-bit OKLab L (2 bytes/px)
                val lBase16 = ShortArray(n)
                for (i in 0 until n) {
                    val p = srcArgb[i]
                    val rLin = lut[(p ushr 16) and 0xFF] * wbR
                    val gLin = lut[(p ushr 8) and 0xFF] * wbG
                    val bLin = lut[p and 0xFF] * wbB
                    lBase16[i] = LocalClarity.encodeL16(ColorSpace.linearSrgbToOklabL(rLin, gLin, bLin))
                }
                LocalClarity.prepareStreaming(width, height, lBase16)
            } else {
                null
            }

            // Pass 2: Streaming row-by-row ToneCurve -> Clarity -> M7 Vignette -> M1-C/M4 Skin -> 6-step GamutMap
            val invW = 1f / width
            val invH = 1f / height
            val clarityStrength = lookParams.clarityStrength
            val vigEnabled = separationStage.isEnabled && vigStrength > 0f
            val skinField = stats.skinField
            val nightWeight = stats.nightWeight
            val subCx = stats.subjectCenterX
            val subCy = stats.subjectCenterY

            var idx = 0
            for (y in 0 until height) {
                clarityCtx?.prepareRow(y)
                val normY = (y + 0.5f) * invH
                for (x in 0 until width) {
                    val normX = (x + 0.5f) * invW
                    val p = srcArgb[idx]
                    val alpha = p and -0x1000000

                    val rLin = lut[(p ushr 16) and 0xFF] * wbR
                    val gLin = lut[(p ushr 8) and 0xFF] * wbG
                    val bLin = lut[p and 0xFF] * wbB

                    val lab = ColorSpace.linearSrgbToOklab(rLin, gLin, bLin)
                    val lIn = lab.l
                    val aIn = lab.a
                    val bIn = lab.b
                    val lTm = ToneCurve.evaluate(lIn, toneParams)

                    val spW = skinField.sample(normX, normY)
                    val approxSkin = if (spW > 0.08f) {
                        val c = sqrt(aIn * aIn + bIn * bIn)
                        val lch = ColorSpace.oklabToOklch(lIn, aIn, bIn)
                        minOf(spW, SceneAnalyzer.skinLikelihood(lIn, c, lch.hDeg))
                    } else {
                        0f
                    }

                    var lMapped = if (clarityCtx != null) {
                        clarityCtx.clarifyPixel(x, y, lIn, lTm, approxSkin, clarityStrength)
                    } else {
                        lTm
                    }

                    val wVig = if (vigEnabled) {
                        val v = separationStage.vignetteWeight(normX, normY, subCx, subCy)
                        lMapped = (lMapped * (1f - vigStrength * v)).coerceIn(0.014f, 0.994f)
                        v
                    } else {
                        0f
                    }

                    val colorOut = PerceptualColor.apply(
                        lIn = lIn,
                        aIn = aIn,
                        bIn = bIn,
                        lMapped = lMapped,
                        lookParams = lookParams,
                        nightWeight = nightWeight,
                        spatialSkinWeight = spW,
                        vignetteWeight = wVig,
                        vignetteStrength = vigStrength,
                        skinStage = skinStage,
                    )
                    if (colorOut.skinWeight >= 0.28f && spW >= 0.20f) {
                        protectedSkinPixels++
                    }

                    val rgbOut = GamutMap.gamutMapOklabToLinearSrgb(colorOut.l, colorOut.a, colorOut.b, steps = 6)
                    val r8 = ColorSpace.linearToSrgb8(rgbOut.r)
                    val g8 = ColorSpace.linearToSrgb8(rgbOut.g)
                    val b8 = ColorSpace.linearToSrgb8(rgbOut.b)

                    dstArgb[idx] = alpha or (r8 shl 16) or (g8 shl 8) or b8
                    idx++
                }
            }
        }

        var outImage = RgbImage(width, height, dstArgb)

        // Stage 8 (M6): Rotate & inscribed-crop AFTER temporary clarity arrays are out of scope
        var appliedHorizonDeg = 0f
        if (config.autoLevelHorizon && horizonStage.isEnabled) {
            if (horizonStage === HorizonLeveler) {
                if (shouldAutoLevelHorizon) {
                    outImage = HorizonLeveler.rotateAndInscribedCrop(outImage, detectedHorizonDeg)
                    appliedHorizonDeg = -detectedHorizonDeg
                }
            } else {
                val hRes = horizonStage.autoLevel(outImage)
                outImage = hRes.image
                detectedHorizonDeg = hRes.detectedAngleDeg
                appliedHorizonDeg = hRes.appliedAngleDeg
            }
        }

        val skinCoverage = protectedSkinPixels.toFloat() / n.toFloat()

        val uniforms = DaylightEngine.buildUniforms(
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            stats = stats,
            vigStrength = vigStrength,
            clarityActive = clarityStage.isEnabled,
            skinActive = skinStage.isEnabled,
        )

        val rules = buildAppliedRules(
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            skinCoverage = skinCoverage,
            clarityActive = clarityStage.isEnabled && lookParams.clarityStrength > 0.01f,
            subjectConfidence = if (separationStage.isEnabled) stats.subjectConfidence else 0f,
            appliedHorizonDeg = appliedHorizonDeg,
        )

        val sceneSummary = linkedMapOf(
            "p1_L" to stats.p1L,
            "p50_L" to stats.p50L,
            "p95_L" to stats.p95L,
            "p99_L" to stats.p99L,
            "mean_C" to stats.meanC,
            "night_weight" to stats.nightWeight,
            "cct_kelvin" to stats.cctKelvin,
            "duv" to stats.duv,
            "skin_coverage" to skinCoverage,
            "subject_confidence" to stats.subjectConfidence,
            "detected_horizon_deg" to detectedHorizonDeg,
            "applied_horizon_deg" to appliedHorizonDeg,
        )

        val autoControls = GooglePhotosAdjuster.computeAutoControls(
            stats = stats,
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            vigStrength = vigStrength,
            clarityActive = clarityStage.isEnabled && lookParams.clarityStrength > 0.01f,
            skinCoverage = skinCoverage,
            appliedHorizonDeg = appliedHorizonDeg,
        )

        return DaylightResult(
            image = outImage,
            report = RuleReport(
                rules = rules,
                horizonAngleDeg = if (abs(appliedHorizonDeg) >= 0.5f) detectedHorizonDeg else 0f,
                sceneSummary = sceneSummary,
            ),
            uniforms = uniforms,
            autoControls = autoControls,
        )
    }

    /**
     * Builds the plain-English `AppliedRule` list strictly adhering to `STEVE_JOBS_MANIFESTO.md`
     * and `PRODUCT_SPEC.md` §2.1 (zero technical jargon; reports only rules that genuinely fired).
     */
    private fun buildAppliedRules(
        wb: WbGains,
        toneParams: ToneCurveParams,
        lookParams: LookParams,
        skinCoverage: Float,
        clarityActive: Boolean,
        subjectConfidence: Float,
        appliedHorizonDeg: Float,
    ): List<AppliedRule> {
        val list = ArrayList<AppliedRule>(7)

        // M1: Anti-Grey True-Bright Color -> "True color"
        val trueColorStrength = (
            0.55f * (lookParams.vibranceStrength / 0.65f) +
                0.45f * (abs(toneParams.midLift) / 0.08f).coerceAtMost(1f)
            ).coerceIn(0.20f, 1.0f)
        list += AppliedRule(
            id = "M1",
            label = "True color",
            strength = round3(trueColorStrength),
        )

        // M2: Anchored Blacks -> "Deep blacks"
        if (toneParams.blackAnchorStrength >= 0.05f) {
            list += AppliedRule(
                id = "M2",
                label = "Deep blacks",
                strength = round3(toneParams.blackAnchorStrength),
            )
        }

        // M3: Atmospheric White Balance -> "Natural light"
        if (wb.firingStrength >= 0.04f) {
            list += AppliedRule(
                id = "M3",
                label = "Natural light",
                strength = round3(wb.firingStrength),
            )
        }

        // M4: Skin-Tone Protection -> "Skin protected"
        if (skinCoverage >= 0.015f) {
            val skinStrength = (skinCoverage / 0.12f).coerceIn(0.25f, 1.0f)
            list += AppliedRule(
                id = "M4",
                label = "Skin protected",
                strength = round3(skinStrength),
            )
        }

        // M5: Halo-Free Clarity -> "Crisp detail"
        if (clarityActive) {
            val clarityStrength = (lookParams.clarityStrength / 0.40f).coerceIn(0.20f, 1.0f)
            list += AppliedRule(
                id = "M5",
                label = "Crisp detail",
                strength = round3(clarityStrength),
            )
        }

        // M7: Optical Subject Separation -> "Subject lifted"
        if (subjectConfidence >= 0.45f) {
            list += AppliedRule(
                id = "M7",
                label = "Subject lifted",
                strength = round3(subjectConfidence.coerceIn(0.30f, 1.0f)),
            )
        }

        // M6: Micro-Horizon Auto-Level -> "Horizon leveled"
        if (abs(appliedHorizonDeg) >= 0.5f) {
            list += AppliedRule(
                id = "M6",
                label = "Horizon leveled",
                strength = round3((abs(appliedHorizonDeg) / 4.5f).coerceIn(0.15f, 1.0f)),
            )
        }

        return list
    }

    private fun round3(v: Float): Float = kotlin.math.round(v * 1000f) / 1000f
}
