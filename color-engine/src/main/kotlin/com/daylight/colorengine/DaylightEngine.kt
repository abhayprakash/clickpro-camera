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

    /**
     * Fast pre-AI scene telemetry extraction (`<= 160px` CV proxy + keystone + horizon) so Gemini
     * Helium receives full 57-rule measurements alongside the compact JPEG.
     */
    fun analyzeForAi57(proxyImage: RgbImage): SceneTelemetry57 {
        val stats = SceneAnalyzer.analyze(proxyImage)
        val horizonEst = HorizonLeveler.detectHorizon(proxyImage, maxProxyDim = 240)
        val keystone = HumanDarkroom.detectVerticalKeystone(proxyImage, maxProxyDim = 240)
        val signals57 = RulesCatalog57.extract57RuleSignals(proxyImage, stats, horizonEst)
        val summary = linkedMapOf(
            "p1_L" to stats.p1L,
            "p50_L" to stats.p50L,
            "p95_L" to stats.p95L,
            "p99_L" to stats.p99L,
            "mean_C" to stats.meanC,
            "night_weight" to stats.nightWeight,
            "cct_kelvin" to stats.cctKelvin,
            "duv" to stats.duv,
            "skin_coverage" to stats.skinField.coverageFraction,
            "subject_confidence" to stats.subjectConfidence,
            "subject_x" to stats.subjectCenterX,
            "subject_y" to stats.subjectCenterY,
            "gaze_bias_x" to stats.gazeBiasX,
            "edge_clutter" to stats.edgeClutterScore,
            "detected_horizon_deg" to horizonEst.detectedAngleDeg,
            "horizon_y" to horizonEst.horizonNormY,
            "detected_keystone_v" to keystone.verticalKeystone.toFloat(),
        )
        return SceneTelemetry57(sceneSummary = summary, signals57 = signals57)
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

    private val skinStage: SkinProtectionStage = SkinProtection
    private val clarityStage: LocalClarityStage = LocalClarity
    private val separationStage: SubjectSeparationStage = SubjectSeparation
    private val horizonStage: HorizonLevelStage = HorizonLeveler

    fun execute(image: RgbImage, config: DaylightConfig, inPlace: Boolean = false): DaylightResult {
        val aiRecipe = config.aiRecipe
        val aiStrength = if (aiRecipe != null) config.aiStrength.coerceIn(0f, 1f) else 1f
        val enable57 = config.enable57Rules || aiRecipe != null
        val rule57 = config.rule57Enabled
        val isOn57 = { id: String -> !enable57 || rule57[id] != false }

        val effectiveLook = aiRecipe?.look ?: config.look
        val effectiveBrilliance = if (aiRecipe != null) aiRecipe.brilliance * aiStrength else config.brilliance
        val lookParams = LookParams.forLook(effectiveLook)

        // Stage 0: Lightweight linear-light scene analysis (160px proxy + 48x48 portrait coherence field)
        val stats = SceneAnalyzer.analyze(image)

        // Compact <= 160px snapshot of original pixels BEFORE in-place mutation for before/after 57-rule audit (~80 KB!)
        val origAuditProxy = if (enable57) downscaleProxy(image, 160) else null

        // Detect horizon & architectural vertical keystone BEFORE any in-place mutation
        var detectedHorizonDeg = 0f
        var shouldAutoLevelHorizon = false
        var horizonEst: HorizonLeveler.HorizonEstimate? = null
        val allowHorizon = config.autoLevelHorizon && isOn57("C1") && horizonStage.isEnabled && horizonStage === HorizonLeveler
        if (allowHorizon || enable57) {
            val est = HorizonLeveler.detectHorizon(image)
            horizonEst = est
            detectedHorizonDeg = est.detectedAngleDeg
            shouldAutoLevelHorizon = allowHorizon && est.shouldAutoLevel
        }

        val signals57 = if (enable57) RulesCatalog57.extract57RuleSignals(image, stats, horizonEst) else null
        val detectedKeystone = if (enable57 && isOn57("C2")) {
            HumanDarkroom.detectVerticalKeystone(image)
        } else {
            KeystoneEstimate()
        }

        // Stage 1 (M3): Atmospheric Partial Chromatic Adaptation (White Balance)
        val wbActive = isOn57("W1") || isOn57("W2")
        val wb = if (wbActive) {
            AtmosphericWhiteBalance.computeGains(stats, lookParams)
        } else {
            WbGains(1f, 1f, 1f, 1f, 1f, 0f)
        }

        // Stage 3 params (M2 + M1-L): Slope-bounded C1 spline shadow anchor + midtone brilliance + highlight shoulder
        val toneActive = isOn57("L2") || isOn57("T1") || isOn57("L3")
        val toneParams = ToneCurve.computeParams(
            stats = stats,
            lookParams = lookParams,
            userBrilliance = effectiveBrilliance,
        )

        val vigStrength = if (separationStage.isEnabled && isOn57("D2")) {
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

        val useClarity = clarityStage.isEnabled && isOn57("T5") && lookParams.clarityStrength > 1e-4f && width >= 4 && height >= 4
        val dstArgb = if (inPlace) srcArgb else IntArray(n)

        var protectedSkinPixels = 0

        // Scope temporary clarity buffers tightly so GC can reclaim them before geometry passes!
        run {
            val clarityCtx: LocalClarity.StreamingClarityContext? = if (useClarity) {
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
                    val lTm = if (toneActive) ToneCurve.evaluate(lIn, toneParams) else lIn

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
        val skinCoverage = protectedSkinPixels.toFloat() / n.toFloat()

        // --- Extended 57-Rule & Human Darkroom Stages (skipped completely when legacy default config!) ---
        var appliedSpotlight: SpotlightSpec? = null
        var appliedDarkroom: DarkroomSummary? = null
        var applied57Ops = Applied57Ops()
        var appliedDof: DepthOfFieldSpec? = null
        var appliedHorizonDeg = 0f
        var totalKeystoneV = 0
        var totalKeystoneH = 0
        var appliedCropMeta: CropRect? = null

        if (enable57) {
            // Stage 10: Subject Spotlight (AI or deterministic D1)
            if (aiRecipe != null && aiRecipe.spotlight.enabled && config.applyAiSpotlight && aiStrength >= 0.02f) {
                val sp = aiRecipe.spotlight.copy(
                    subjectLift = kotlin.math.round(aiRecipe.spotlight.subjectLift * aiStrength).toInt(),
                    backgroundDim = kotlin.math.round(aiRecipe.spotlight.backgroundDim * aiStrength).toInt(),
                )
                if (sp.subjectLift >= 2 || sp.backgroundDim >= 2) {
                    outImage = HumanDarkroom.applySubjectSpotlight(outImage, sp, inPlace = true)
                    appliedSpotlight = sp
                }
            } else if (aiRecipe == null && isOn57("D1") && stats.subjectConfidence >= 0.45f) {
                val sp = SpotlightSpec(
                    enabled = true,
                    x = stats.subjectCenterX,
                    y = stats.subjectCenterY,
                    radiusX = 0.28f,
                    radiusY = 0.35f,
                    subjectLift = kotlin.math.round(10f + stats.subjectConfidence * 8f).toInt(),
                    backgroundDim = kotlin.math.round(10f + stats.subjectConfidence * 10f).toInt(),
                )
                outImage = HumanDarkroom.applySubjectSpotlight(outImage, sp, inPlace = true)
                appliedSpotlight = sp
            }

            // Stage 10B: Human Darkroom Local Masks (Graduated ND + Radial Brushes), 8-Band HSL & Split-Tone
            if (aiRecipe != null && aiStrength >= 0.02f && (config.applyAiMasks || config.applyAiGrade)) {
                val drSpec = HumanDarkroomRecipe(
                    linearMasks = if (config.applyAiMasks) aiRecipe.darkroom.linearMasks else emptyList(),
                    radialMasks = if (config.applyAiMasks) aiRecipe.darkroom.radialMasks else emptyList(),
                    hsl = if (config.applyAiGrade) aiRecipe.darkroom.hsl else Hsl8Bands(),
                    colorGrade = if (config.applyAiGrade) aiRecipe.darkroom.colorGrade else SplitToneGrade(enabled = false),
                    strength = aiStrength,
                )
                val (drImg, drSummary) = HumanDarkroom.applyDarkroomGrade(outImage, drSpec, stats.skinField, inPlace = true)
                outImage = drImg
                appliedDarkroom = drSummary
            }

            // Stage 10C: Overlap-aware Deterministic 57-Rule Optical Pass (T6/L7/C7/L6/D3/D4/D6)
            if (signals57 != null) {
                val (optImg, ops) = RulesCatalog57.applyRules57OpticalPass(
                    image = outImage,
                    stats = stats,
                    signals = signals57,
                    rule57 = rule57,
                    inPlace = true,
                    darkroomSummary = appliedDarkroom,
                )
                outImage = optImg
                applied57Ops = ops
            }

            // Stage 11: Optical Shallow Depth of Field (AI or deterministic daylight portrait D5)
            val hasFaceCluster = stats.skinField.coverageFraction >= 0.025f
            if (aiRecipe != null && aiRecipe.depthOfField.enabled && config.applyAiDof && aiStrength >= 0.02f) {
                val blurAmt = kotlin.math.round(aiRecipe.depthOfField.blurStrength * aiStrength).toInt()
                if (blurAmt >= 2) {
                    val dofSpec = aiRecipe.depthOfField.copy(blurStrength = blurAmt)
                    outImage = HumanDarkroom.applyDepthOfField(outImage, dofSpec, stats.skinField, inPlace = true)
                    appliedDof = dofSpec
                }
            } else if (aiRecipe == null && isOn57("D5") && hasFaceCluster && stats.subjectConfidence >= 0.55f && stats.nightWeight < 0.45f) {
                val dofSpec = DepthOfFieldSpec(
                    enabled = true,
                    focusX = stats.subjectCenterX,
                    focusY = stats.subjectCenterY,
                    radiusX = 0.26f,
                    radiusY = 0.36f,
                    blurStrength = 22,
                    protectSkin = true,
                )
                outImage = HumanDarkroom.applyDepthOfField(outImage, dofSpec, stats.skinField, inPlace = true)
                appliedDof = dofSpec
            }
        }

        // Stage 8 (M6 / C1): Micro-Horizon Auto-Level
        if (config.autoLevelHorizon && isOn57("C1") && horizonStage.isEnabled) {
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

        // Stage 9 (C2) & AI Controls Delta
        val aiControlsScaled = if (aiRecipe != null && aiStrength >= 0.02f) {
            aiRecipe.controls.scaledForStrength(aiStrength, includePerspective = config.applyAiPerspective)
        } else {
            GooglePhotosControls.ZERO
        }

        if (enable57 && isOn57("C2") && detectedKeystone.verticalKeystone != 0 && aiControlsScaled.verticalKeystone == 0) {
            val allowAutoKeystone = aiRecipe == null || config.applyAiPerspective
            if (allowAutoKeystone) {
                outImage = HumanDarkroom.applyPerspective(outImage, detectedKeystone.verticalKeystone, 0)
                totalKeystoneV += detectedKeystone.verticalKeystone
            }
        }

        if (!aiControlsScaled.isZero()) {
            outImage = GooglePhotosAdjuster.applyDelta(outImage, aiControlsScaled, inPlace = true)
            totalKeystoneV += aiControlsScaled.verticalKeystone
            totalKeystoneH += aiControlsScaled.horizontalKeystone
            appliedHorizonDeg += aiControlsScaled.straightenDeg
        }

        // Stage 12 (C3/C4/C5/C8/C12): Non-Generative Framing Crop
        if (enable57) {
            if (aiRecipe != null && aiRecipe.crop.enabled && config.applyAiCrop) {
                val safeCrop = RulesCatalog57.applyC8SafetyGuard(aiRecipe.crop, signals57, rule57)
                val (croppedImg, appliedRect) = HumanDarkroom.cropRgbImage(outImage, safeCrop)
                if (appliedRect.enabled) {
                    outImage = croppedImg
                    appliedCropMeta = appliedRect
                }
            } else if (aiRecipe == null && signals57 != null) {
                val autoCrop = RulesCatalog57.computeAutoCompositionCrop(
                    stats = stats,
                    horizonEst = horizonEst,
                    width = outImage.width,
                    height = outImage.height,
                    signals = signals57,
                    rule57 = rule57,
                )
                if (autoCrop.enabled) {
                    val (croppedImg, appliedRect) = HumanDarkroom.cropRgbImage(outImage, autoCrop)
                    if (appliedRect.enabled) {
                        outImage = croppedImg
                        appliedCropMeta = appliedRect
                    }
                }
            }
        }

        val uniforms = DaylightEngine.buildUniforms(
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            stats = stats,
            vigStrength = vigStrength,
            clarityActive = clarityStage.isEnabled && isOn57("T5"),
            skinActive = skinStage.isEnabled,
        )

        val rules = buildAppliedRules(
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            skinCoverage = skinCoverage,
            clarityActive = useClarity,
            subjectConfidence = if (separationStage.isEnabled) stats.subjectConfidence else 0f,
            appliedHorizonDeg = appliedHorizonDeg,
            cropMeta = appliedCropMeta,
            totalKeystoneV = totalKeystoneV,
            appliedDarkroom = appliedDarkroom,
            applied57Ops = applied57Ops,
            appliedDof = appliedDof,
        )

        val activeAiAppliedRules = if (aiRecipe != null && aiStrength >= 0.02f) {
            aiRecipe.appliedRules.filter { r ->
                if (!config.applyAiCrop && r.ruleId in setOf("C3", "C4", "C9", "C12")) false else true
            }
        } else {
            emptyList()
        }

        val (rules57List, summary57) = if (enable57 && origAuditProxy != null && signals57 != null) {
            val metrics57 = RulesCatalog57.measureOutputQualityMetrics(origAuditProxy, outImage, stats)
            RulesCatalog57.evaluateAll57Rules(
                rule57 = rule57,
                stats = stats,
                signals = signals57,
                metrics = metrics57,
                appliedHorizonDeg = appliedHorizonDeg,
                detectedHorizonDeg = detectedHorizonDeg,
                totalKeystoneV = totalKeystoneV,
                totalKeystoneH = totalKeystoneH,
                cropMeta = appliedCropMeta,
                appliedSpotlight = appliedSpotlight,
                appliedDarkroom = appliedDarkroom,
                aiAppliedRules = activeAiAppliedRules,
                appliedDof = appliedDof,
                applied57Ops = applied57Ops,
                useClarity = useClarity,
                skinCoverage = skinCoverage,
            )
        } else {
            emptyList<Rule57Evaluation>() to null
        }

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
            clarityActive = useClarity,
            skinCoverage = skinCoverage,
            appliedHorizonDeg = appliedHorizonDeg,
        )

        return DaylightResult(
            image = outImage,
            report = RuleReport(
                rules = rules,
                horizonAngleDeg = if (abs(appliedHorizonDeg) >= 0.5f) detectedHorizonDeg else 0f,
                sceneSummary = sceneSummary,
                rules57 = rules57List,
                summary57 = summary57,
                aiSummary = aiRecipe?.summary,
                aiModel = aiRecipe?.model,
                aiAppliedRules = activeAiAppliedRules,
                usedAiDarkroom = aiRecipe != null,
            ),
            uniforms = uniforms,
            autoControls = autoControls,
        )
    }

    private fun downscaleProxy(image: RgbImage, maxDim: Int): RgbImage {
        val w = image.width
        val h = image.height
        val big = maxOf(w, h)
        if (big <= maxDim) return image.copy()
        val scale = maxDim.toFloat() / big.toFloat()
        val pw = maxOf(1, (w * scale).toInt())
        val ph = maxOf(1, (h * scale).toInt())
        val src = image.argb
        val dst = IntArray(pw * ph)
        for (y in 0 until ph) {
            val sy = minOf(h - 1, (y * h) / ph) * w
            val row = y * pw
            for (x in 0 until pw) {
                dst[row + x] = src[sy + minOf(w - 1, (x * w) / pw)]
            }
        }
        return RgbImage(pw, ph, dst)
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
        cropMeta: CropRect? = null,
        totalKeystoneV: Int = 0,
        appliedDarkroom: DarkroomSummary? = null,
        applied57Ops: Applied57Ops = Applied57Ops(),
        appliedDof: DepthOfFieldSpec? = null,
    ): List<AppliedRule> {
        val list = ArrayList<AppliedRule>(14)

        if (cropMeta != null && cropMeta.enabled) {
            list += AppliedRule(
                id = if (cropMeta.source == "ai") "AI" else "C3",
                label = cropMeta.ruleApplied.ifBlank { "Balanced framing" },
                strength = 0.85f,
            )
        }
        if (abs(totalKeystoneV) >= 2) {
            list += AppliedRule(id = "C2", label = "Verticals straightened", strength = (abs(totalKeystoneV) / 18f).coerceIn(0.3f, 1f))
        }
        if (appliedDarkroom != null && (appliedDarkroom.linearCount + appliedDarkroom.radialCount) > 0) {
            list += AppliedRule(id = "DK", label = "Local darkroom light", strength = 0.88f)
        }
        if (applied57Ops.skyDensityApplied) {
            list += AppliedRule(id = "T6", label = "Sky cloud depth", strength = 0.72f)
        }
        if (applied57Ops.nightSkyDeepened) {
            list += AppliedRule(id = "L7", label = "Deep night sky", strength = 0.76f)
        }
        if (applied57Ops.edgePatrolBurned) {
            list += AppliedRule(id = "C7", label = "Clean frame edges", strength = 0.58f)
        }
        if (appliedDof != null) {
            list += AppliedRule(id = "D5", label = "Soft background depth", strength = (appliedDof.blurStrength / 40f).coerceIn(0.3f, 1f))
        }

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
