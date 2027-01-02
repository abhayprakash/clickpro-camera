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
        val vigStrength = SubjectSeparation.vignetteStrengthForScene(stats.subjectConfidence, stats.nightWeight)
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

    /**
     * Computes exact `DaylightShaderSpec.FRAGMENT_SHADER_2D` uniforms, `48×48` R8 skin field,
     * `RuleReport`, and `GooglePhotosControls` for offscreen GPU rendering of a full-resolution
     * True Color capture without running the CPU pixel loop.
     *
     * Returns `needsCpuFallback = true` whenever geometry/B&W/AI operations require the CPU path.
     */
    fun prepareTrueColorGpuPlan(
        image: RgbImage,
        config: DaylightConfig = DaylightConfig(),
    ): GpuTrueColorPlan = DaylightPipeline.prepareTrueColorGpuPlan(image, config)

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

/**
 * Precomputed shader plan for zero-CPU-pixel-loop 12.5 MP True Color rendering on the GPU
 * via `DaylightShaderSpec.VERTEX_SHADER` + `DaylightShaderSpec.FRAGMENT_SHADER_2D`.
 */
data class GpuTrueColorPlan(
    val needsCpuFallback: Boolean,
    val fallbackReason: String = "",
    val uniforms: ShaderUniforms? = null,
    val skinField: ByteArray? = null,
    val skinFieldWidth: Int = 0,
    val skinFieldHeight: Int = 0,
    val report: RuleReport? = null,
    val autoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
)

internal object DaylightPipeline {

    private val skinStage: SkinProtectionStage = SkinProtection
    private val clarityStage: LocalClarityStage = LocalClarity
    private val separationStage: SubjectSeparationStage = SubjectSeparation
    private val horizonStage: HorizonLevelStage = HorizonLeveler

    fun prepareTrueColorGpuPlan(image: RgbImage, config: DaylightConfig): GpuTrueColorPlan {
        if (config.aiRecipe != null) {
            return GpuTrueColorPlan(needsCpuFallback = true, fallbackReason = "ai_recipe")
        }
        val enable57 = config.enable57Rules
        val rule57 = config.rule57Enabled
        val isOn57 = { id: String -> !enable57 || rule57[id] != false }
        val lookParams = LookParams.forLook(config.look)

        val sharedProxy384 = downscaleProxyParallel(image, 384)
        val stats = SceneAnalyzer.analyze(sharedProxy384)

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
        if (shouldAutoLevelHorizon) {
            return GpuTrueColorPlan(needsCpuFallback = true, fallbackReason = "horizon_autolevel")
        }

        val signals57 = if (enable57) RulesCatalog57.extract57RuleSignals(sharedProxy384, stats, horizonEst) else null
        if (enable57 && isOn57("C2")) {
            val detectedKeystone = HumanDarkroom.detectVerticalKeystone(sharedProxy384)
            if (detectedKeystone.verticalKeystone != 0) {
                return GpuTrueColorPlan(needsCpuFallback = true, fallbackReason = "keystone_perspective")
            }
        }

        var suggestedCropMeta: CropRect? = null
        if (enable57 && signals57 != null) {
            val autoCrop = RulesCatalog57.computeAutoCompositionCrop(
                stats = stats,
                horizonEst = horizonEst,
                width = image.width,
                height = image.height,
                signals = signals57,
                rule57 = rule57,
                priorRetainedAreaFrac = 1f,
            )
            if (autoCrop.enabled) {
                if (config.applyAutoCompositionCrop) {
                    return GpuTrueColorPlan(needsCpuFallback = true, fallbackReason = "auto_crop")
                }
                suggestedCropMeta = autoCrop.copy(source = "suggested")
            }
        }

        if (detectMonochrome(image)) {
            return GpuTrueColorPlan(needsCpuFallback = true, fallbackReason = "monochrome")
        }

        val lumaSpan = stats.p99L - stats.p1L
        val isFogLike = stats.nightWeight < 0.35f && stats.p50L > 0.36f && lumaSpan < 0.44f && stats.meanC < 0.045f
        val wbActive = isOn57("W1") || isOn57("W2")
        val wb = if (wbActive) {
            AtmosphericWhiteBalance.computeGains(stats, lookParams)
        } else {
            WbGains(1f, 1f, 1f, 1f, 1f, 0f)
        }

        val toneParams = ToneCurve.computeParams(
            stats = stats,
            lookParams = lookParams,
            userBrilliance = config.brilliance,
            fogWeight = if (isFogLike) 1f else 0f,
        )
        val vigStrength = if (separationStage.isEnabled && isOn57("D2") && !isFogLike) {
            SubjectSeparation.vignetteStrengthForScene(stats.subjectConfidence, stats.nightWeight)
        } else {
            0f
        }
        val useClarity = clarityStage.isEnabled && isOn57("T5") && lookParams.clarityStrength > 1e-4f && image.width >= 4 && image.height >= 4
        val skinActive = skinStage.isEnabled

        val uniforms = DaylightEngine.buildUniforms(
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            stats = stats,
            vigStrength = vigStrength,
            clarityActive = useClarity,
            skinActive = skinActive,
        )

        val skinCoverage = stats.skinField.coverageFraction
        val hasRealPortrait = if (enable57) (signals57?.hasPortrait == true) else (skinCoverage >= 0.025f)
        val rules = buildAppliedRules(
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            skinCoverage = skinCoverage,
            clarityActive = useClarity,
            subjectConfidence = if (separationStage.isEnabled) stats.subjectConfidence else 0f,
            nightWeight = stats.nightWeight,
            enable57 = enable57,
            hasRealPortrait = hasRealPortrait,
            appliedHorizonDeg = 0f,
            cropMeta = null,
            totalKeystoneV = 0,
            appliedDarkroom = null,
            applied57Ops = Applied57Ops(),
            appliedDof = null,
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
            "applied_horizon_deg" to 0f,
        )

        val autoControls = GooglePhotosAdjuster.computeAutoControls(
            stats = stats,
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            vigStrength = vigStrength,
            clarityActive = useClarity,
            skinCoverage = skinCoverage,
            appliedHorizonDeg = 0f,
        )

        return GpuTrueColorPlan(
            needsCpuFallback = false,
            uniforms = uniforms,
            skinField = stats.skinField.toByteArray(),
            skinFieldWidth = stats.skinField.gridW,
            skinFieldHeight = stats.skinField.gridH,
            report = RuleReport(
                rules = rules,
                horizonAngleDeg = 0f,
                sceneSummary = sceneSummary,
                usedAiDarkroom = false,
                suggestedCrop = suggestedCropMeta,
            ),
            autoControls = autoControls,
        )
    }

    fun execute(image: RgbImage, config: DaylightConfig, inPlace: Boolean = false): DaylightResult {
        val aiRecipe = config.aiRecipe
        val aiStrength = if (aiRecipe != null) config.aiStrength.coerceIn(0f, 1f) else 1f
        val enable57 = config.enable57Rules || aiRecipe != null
        val rule57 = config.rule57Enabled
        val isOn57 = { id: String -> !enable57 || rule57[id] != false }

        val effectiveLook = aiRecipe?.look ?: config.look
        val effectiveBrilliance = if (aiRecipe != null) aiRecipe.brilliance * aiStrength else config.brilliance
        val lookParams = LookParams.forLook(effectiveLook)

        // Stage 0A: Build ONE shared parallel 384px proxy of the full uncropped frame for geometry detection
        // (Horizon, keystone, and composition crop need full-frame context before discarding borders.)
        val sharedProxy384 = downscaleProxyParallel(image, 384)
        val rawStats = SceneAnalyzer.analyze(sharedProxy384)
        val origAuditProxy = if (enable57) downscaleProxyParallel(sharedProxy384, 160) else null

        // Detect horizon & architectural vertical keystone BEFORE any mutation
        var detectedHorizonDeg = 0f
        var shouldAutoLevelHorizon = false
        var horizonEst: HorizonLeveler.HorizonEstimate? = null
        val allowHorizon = config.autoLevelHorizon && isOn57("C1") && horizonStage.isEnabled && horizonStage === HorizonLeveler
        if (allowHorizon || enable57) {
            // Keep full-res input so HorizonLeveler computes its exact area-averaged luma pyramid
            // (nearest-neighbor sharedProxy384 causes subpixel moire loss on tilted horizons).
            val est = HorizonLeveler.detectHorizon(image)
            horizonEst = est
            detectedHorizonDeg = est.detectedAngleDeg
            shouldAutoLevelHorizon = allowHorizon && est.shouldAutoLevel
        }

        val rawSignals57 = if (enable57) RulesCatalog57.extract57RuleSignals(sharedProxy384, rawStats, horizonEst) else null
        val detectedKeystone = if (enable57 && isOn57("C2")) {
            HumanDarkroom.detectVerticalKeystone(sharedProxy384)
        } else {
            KeystoneEstimate()
        }

        val aiControlsScaled = if (enable57 && aiRecipe != null && aiStrength >= 0.02f) {
            aiRecipe.controls.scaledForStrength(aiStrength, includePerspective = config.applyAiPerspective)
        } else {
            GooglePhotosControls.ZERO
        }

        // === STAGE 1: GEOMETRY FIRST (Level + Keystone + Crop BEFORE metering/color/vignette/sharpening) ===
        var workImage = image
        var appliedHorizonDeg = 0f
        var totalKeystoneV = 0
        var totalKeystoneH = 0
        var appliedCropMeta: CropRect? = null
        var suggestedCropMeta: CropRect? = null
        var didPreGeometry = false
        var didPreAiStraighten = false
        var didPreAiPerspective = false

        if (config.autoLevelHorizon && isOn57("C1") && horizonStage.isEnabled) {
            if (horizonStage === HorizonLeveler) {
                if (shouldAutoLevelHorizon) {
                    workImage = HorizonLeveler.rotateAndInscribedCrop(workImage, detectedHorizonDeg)
                    appliedHorizonDeg = -detectedHorizonDeg
                    didPreGeometry = true
                }
            } else {
                val hRes = horizonStage.autoLevel(workImage)
                workImage = hRes.image
                detectedHorizonDeg = hRes.detectedAngleDeg
                appliedHorizonDeg = hRes.appliedAngleDeg
                didPreGeometry = workImage !== image
            }
        }

        if (enable57 && isOn57("C2") && detectedKeystone.verticalKeystone != 0 && aiControlsScaled.verticalKeystone == 0) {
            val allowAutoKeystone = aiRecipe == null || config.applyAiPerspective
            if (allowAutoKeystone) {
                workImage = HumanDarkroom.applyPerspective(workImage, detectedKeystone.verticalKeystone, 0)
                totalKeystoneV += detectedKeystone.verticalKeystone
                didPreGeometry = true
            }
        }

        if (enable57 && aiRecipe != null && config.applyAiPerspective && aiStrength >= 0.02f) {
            if (aiControlsScaled.straightenDeg != 0f || aiControlsScaled.verticalKeystone != 0 || aiControlsScaled.horizontalKeystone != 0) {
                if (aiControlsScaled.straightenDeg != 0f) {
                    workImage = HorizonLeveler.rotateAndInscribedCrop(workImage, -aiControlsScaled.straightenDeg)
                    appliedHorizonDeg += aiControlsScaled.straightenDeg
                    didPreAiStraighten = true
                    didPreGeometry = true
                }
                if (aiControlsScaled.verticalKeystone != 0 || aiControlsScaled.horizontalKeystone != 0) {
                    workImage = HumanDarkroom.applyPerspective(workImage, aiControlsScaled.verticalKeystone, aiControlsScaled.horizontalKeystone)
                    totalKeystoneV += aiControlsScaled.verticalKeystone
                    totalKeystoneH += aiControlsScaled.horizontalKeystone
                    didPreAiPerspective = true
                    didPreGeometry = true
                }
            }
        }

        val retainedAfterGeo = (workImage.width.toFloat() * workImage.height.toFloat()) /
            maxOf(1f, image.width.toFloat() * image.height.toFloat())

        if (enable57) {
            if (aiRecipe != null && aiRecipe.crop.enabled && config.applyAiCrop) {
                val safeCrop = RulesCatalog57.applyC8SafetyGuard(aiRecipe.crop, rawSignals57, rule57)
                val (croppedImg, appliedRect) = HumanDarkroom.cropRgbImage(workImage, safeCrop)
                if (appliedRect.enabled) {
                    workImage = croppedImg
                    appliedCropMeta = appliedRect
                    didPreGeometry = true
                }
            } else if (aiRecipe == null && rawSignals57 != null) {
                val autoCrop = RulesCatalog57.computeAutoCompositionCrop(
                    stats = rawStats,
                    horizonEst = horizonEst,
                    width = workImage.width,
                    height = workImage.height,
                    signals = rawSignals57,
                    rule57 = rule57,
                    priorRetainedAreaFrac = retainedAfterGeo,
                )
                if (autoCrop.enabled) {
                    suggestedCropMeta = autoCrop.copy(source = "suggested")
                    if (config.applyAutoCompositionCrop) {
                        val (croppedImg, appliedRect) = HumanDarkroom.cropRgbImage(workImage, autoCrop)
                        if (appliedRect.enabled) {
                            workImage = croppedImg
                            appliedCropMeta = appliedRect
                            didPreGeometry = true
                        }
                    }
                }
            }
        }

        // === STAGE 2: POST-CROP ROI METERING ===
        // Re-meter strictly inside the leveled & cropped frame when a crop, AI geometry transform, or major trim
        // occurred, so discarded borders/lamps/black rotation corners NEVER bias WB, tone, fog, or vignette center.
        val shouldRemeterRoi = appliedCropMeta != null || didPreAiStraighten || didPreAiPerspective || retainedAfterGeo < 0.78f
        val roiProxy384 = if (shouldRemeterRoi) downscaleProxyParallel(workImage, 384) else sharedProxy384
        val stats = if (shouldRemeterRoi) SceneAnalyzer.analyze(roiProxy384) else rawStats
        val signals57 = if (enable57) {
            if (shouldRemeterRoi) RulesCatalog57.extract57RuleSignals(roiProxy384, stats, null) else rawSignals57
        } else {
            null
        }

        // Fast sampled true monochrome (B&W) check on retained ROI so B&W photos never pick up color casts
        val isMonochrome = detectMonochrome(workImage)
        val lumaSpan = stats.p99L - stats.p1L
        val isFogLike = !isMonochrome && stats.nightWeight < 0.35f && stats.p50L > 0.36f && lumaSpan < 0.44f && stats.meanC < 0.045f

        // Stage 3 (M3): Atmospheric Partial Chromatic Adaptation (White Balance)
        val wbActive = !isMonochrome && (isOn57("W1") || isOn57("W2"))
        val wb = if (wbActive) {
            AtmosphericWhiteBalance.computeGains(stats, lookParams)
        } else {
            WbGains(1f, 1f, 1f, 1f, 1f, 0f)
        }

        // Stage 4 params (M2 + M1-L): Slope-bounded C1 spline shadow anchor + midtone brilliance + highlight shoulder
        val toneActive = isOn57("L2") || isOn57("T1") || isOn57("L3")
        val toneParams = ToneCurve.computeParams(
            stats = stats,
            lookParams = lookParams,
            userBrilliance = effectiveBrilliance,
            fogWeight = if (isFogLike) 1f else 0f,
        )

        // Subject-separation vignette is now ALWAYS centered on the final cropped composition!
        val vigStrength = if (separationStage.isEnabled && isOn57("D2") && !isFogLike) {
            SubjectSeparation.vignetteStrengthForScene(stats.subjectConfidence, stats.nightWeight)
        } else {
            0f
        }

        val width = workImage.width
        val height = workImage.height
        val n = width * height
        val srcArgb = workImage.argb
        val lut = ColorSpace.SRGB8_TO_LINEAR

        val wbR = wb.r
        val wbG = wb.g
        val wbB = wb.b

        val aiPopFoldedIntoPass1 = aiControlsScaled.pop > 0 && clarityStage.isEnabled && isOn57("T5") && width >= 4 && height >= 4
        val effectiveClarityStrength = lookParams.clarityStrength +
            if (aiPopFoldedIntoPass1) (aiControlsScaled.pop / 100f) * 0.42f else 0f

        val useClarity = clarityStage.isEnabled && isOn57("T5") && effectiveClarityStrength > 1e-4f && width >= 4 && height >= 4
        val dstArgb = if (inPlace || workImage !== image) srcArgb else IntArray(n)

        var appliedSpotlight: SpotlightSpec? = null
        var compiledSpotlight: HumanDarkroom.CompiledSpotlight? = null
        var appliedDarkroom: DarkroomSummary? = null
        var compiledDarkroom: HumanDarkroom.CompiledDarkroom? = null
        var applied57Ops = Applied57Ops()
        var compiled57Optical: RulesCatalog57.CompiledRules57Optical? = null
        var appliedDof: DepthOfFieldSpec? = null

        if (enable57) {
            if (aiRecipe != null && aiRecipe.spotlight.enabled && config.applyAiSpotlight && aiStrength >= 0.02f) {
                val sp = aiRecipe.spotlight.copy(
                    subjectLift = kotlin.math.round(aiRecipe.spotlight.subjectLift * aiStrength).toInt(),
                    backgroundDim = kotlin.math.round(aiRecipe.spotlight.backgroundDim * aiStrength).toInt(),
                )
                val comp = HumanDarkroom.compileSpotlight(sp)
                if (comp != null) {
                    compiledSpotlight = comp
                    appliedSpotlight = sp
                }
            } else if (aiRecipe == null && isOn57("D1") && (signals57?.hasPortrait == true || (stats.subjectConfidence >= 0.68f && stats.nightWeight < 0.35f))) {
                // Only fire deterministic D1 spotlight on real portraits or clear daytime hero subjects (never dim night street walkers!)
                val sp = SpotlightSpec(
                    enabled = true,
                    x = stats.subjectCenterX,
                    y = stats.subjectCenterY,
                    radiusX = 0.28f,
                    radiusY = 0.35f,
                    subjectLift = kotlin.math.round(8f + stats.subjectConfidence * 6f).toInt(),
                    backgroundDim = kotlin.math.round(6f + stats.subjectConfidence * 4f).toInt(),
                )
                val comp = HumanDarkroom.compileSpotlight(sp)
                if (comp != null) {
                    compiledSpotlight = comp
                    appliedSpotlight = sp
                }
            }

            if (aiRecipe != null && aiStrength >= 0.02f && (config.applyAiMasks || config.applyAiGrade)) {
                val drSpec = HumanDarkroomRecipe(
                    linearMasks = if (config.applyAiMasks) aiRecipe.darkroom.linearMasks else emptyList(),
                    radialMasks = if (config.applyAiMasks) aiRecipe.darkroom.radialMasks else emptyList(),
                    hsl = if (config.applyAiGrade && !isMonochrome) aiRecipe.darkroom.hsl else Hsl8Bands(),
                    colorGrade = if (config.applyAiGrade && !isMonochrome) aiRecipe.darkroom.colorGrade else SplitToneGrade(enabled = false),
                    strength = aiStrength,
                )
                compiledDarkroom = HumanDarkroom.compileDarkroom(drSpec)
                appliedDarkroom = compiledDarkroom?.summary
            }

            if (signals57 != null) {
                compiled57Optical = RulesCatalog57.compileRules57Optical(
                    width = width,
                    height = height,
                    stats = stats,
                    signals = signals57,
                    rule57 = rule57,
                    darkroomSummary = appliedDarkroom,
                    clarityActive = useClarity,
                    fogLike = isFogLike,
                )
                if (compiled57Optical != null) {
                    applied57Ops = compiled57Optical.ops
                }
            }
        }

        val skinCounter = java.util.concurrent.atomic.AtomicInteger(0)

        run {
            val needLBase16 = useClarity ||
                (compiled57Optical?.doD6Sharp == true) ||
                (compiledDarkroom?.needLocalClarity == true)

            val lBase16: ShortArray? = if (needLBase16 && width >= 4 && height >= 4) {
                ShortArray(n).also { arr ->
                    ParallelRows.forRowStripes(width, height) { _, yStart, yEnd ->
                        for (y in yStart until yEnd) {
                            var i = y * width
                            val end = i + width
                            while (i < end) {
                                val p = srcArgb[i]
                                val rLin = lut[(p ushr 16) and 0xFF] * wbR
                                val gLin = lut[(p ushr 8) and 0xFF] * wbG
                                val bLin = lut[p and 0xFF] * wbB
                                arr[i] = LocalClarity.encodeL16(ColorSpace.linearSrgbToOklabL(rLin, gLin, bLin))
                                i++
                            }
                        }
                    }
                }
            } else {
                null
            }

            val clarityCtx: LocalClarity.StreamingClarityContext? = if (useClarity && lBase16 != null) {
                LocalClarity.prepareStreaming(width, height, lBase16)
            } else {
                null
            }

            val invW = 1f / width
            val invH = 1f / height
            val clarityStrength = effectiveClarityStrength
            val vigEnabled = separationStage.isEnabled && vigStrength > 0f
            val skinField = stats.skinField
            val hasSkinField = skinField.coverageFraction >= 0.012f
            val nightWeight = stats.nightWeight
            val subCx = stats.subjectCenterX
            val subCy = stats.subjectCenterY
            val spot = compiledSpotlight
            val darkroom = compiledDarkroom
            val opt57 = compiled57Optical

            ParallelRows.forRowStripes(width, height) { _, yStart, yEnd ->
                val cursor = clarityCtx?.newStripeCursor()
                val scratch = PerceptualScratch()
                var localSkinCount = 0

                for (y in yStart until yEnd) {
                    cursor?.prepareRow(y)
                    val normY = (y + 0.5f) * invH
                    var idx = y * width
                    for (x in 0 until width) {
                        val normX = (x + 0.5f) * invW
                        val p = srcArgb[idx]
                        val alpha = p and -0x1000000

                        val rLin = lut[(p ushr 16) and 0xFF] * wbR
                        val gLin = lut[(p ushr 8) and 0xFF] * wbG
                        val bLin = lut[p and 0xFF] * wbB

                        val lC = ColorSpace.fastCbrt(0.41222147f * rLin + 0.53633254f * gLin + 0.05144599f * bLin)
                        val mC = ColorSpace.fastCbrt(0.21190350f * rLin + 0.68069955f * gLin + 0.10739696f * bLin)
                        val sC = ColorSpace.fastCbrt(0.08830246f * rLin + 0.28171884f * gLin + 0.62997870f * bLin)
                        val lIn = 0.21045426f * lC + 0.79361779f * mC - 0.00407205f * sC
                        val aIn = 1.97799850f * lC - 2.42859221f * mC + 0.45059371f * sC
                        val bIn = 0.02590404f * lC + 0.78277177f * mC - 0.80867577f * sC

                        val lTm = if (toneActive) ToneCurve.evaluate(lIn, toneParams) else lIn

                        val spW = skinField.sample(normX, normY)
                        var preC = -1f
                        var preH = 0f
                        val approxSkin = if (spW > 0.08f) {
                            val c = sqrt(aIn * aIn + bIn * bIn)
                            val hDeg = if (c < 1e-7f) 0f else ColorSpace.fastAtan2Deg(bIn, aIn)
                            preC = c
                            preH = hDeg
                            minOf(spW, SceneAnalyzer.skinLikelihood(lIn, c, hDeg))
                        } else {
                            0f
                        }

                        var lMapped = if (cursor != null) {
                            cursor.clarifyPixel(x, y, lIn, lTm, approxSkin, clarityStrength)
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

                        PerceptualColor.applyInto(
                            out = scratch,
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
                            precomputedC = preC,
                            precomputedH = preH,
                        )
                        if (scratch.skinWeight >= 0.28f && spW >= 0.20f) {
                            localSkinCount++
                        }

                        spot?.applyInPlace(normX, normY, scratch)
                        darkroom?.applyPixelInPlace(
                            nx = normX,
                            ny = normY,
                            x = x,
                            y = y,
                            w = width,
                            h = height,
                            origL = lIn,
                            l16 = lBase16,
                            clarityCursor = cursor,
                            skinField = skinField,
                            hasSkinField = hasSkinField,
                            scratch = scratch,
                        )
                        opt57?.applyPixelInPlace(
                            nx = normX,
                            ny = normY,
                            x = x,
                            y = y,
                            w = width,
                            h = height,
                            idx = idx,
                            l16 = lBase16,
                            scratch = scratch,
                        )

                        if (isMonochrome) {
                            scratch.a = 0f
                            scratch.b = 0f
                        }
                        dstArgb[idx] = alpha or GamutMap.gamutMapOklabToRgb24(scratch.l, scratch.a, scratch.b, steps = 6)
                        idx++
                    }
                }
                if (localSkinCount > 0) {
                    skinCounter.addAndGet(localSkinCount)
                }
            }
        }

        var outImage = RgbImage(width, height, dstArgb)
        val skinCoverage = skinCounter.get().toFloat() / n.toFloat()

        // Stage 11: Optical Shallow Depth of Field ONLY when explicitly requested via AI recipe (never misfire in offline mode!)
        if (enable57 && aiRecipe != null && aiRecipe.depthOfField.enabled && config.applyAiDof && aiStrength >= 0.02f) {
            val blurAmt = kotlin.math.round(aiRecipe.depthOfField.blurStrength * aiStrength).toInt()
            if (blurAmt >= 2) {
                val dofSpec = aiRecipe.depthOfField.copy(blurStrength = blurAmt)
                outImage = HumanDarkroom.applyDepthOfField(outImage, dofSpec, stats.skinField, inPlace = true)
                appliedDof = dofSpec
            }
        }

        // Apply remaining non-geometry AI creative controls delta (straighten/perspective/crop already committed in Stage 1)
        val safeAiSat = when {
            isMonochrome -> 0
            stats.meanC > 0.080f && aiControlsScaled.saturation > 4 -> 4
            else -> aiControlsScaled.saturation
        }
        val remainingAiControls = aiControlsScaled.copy(
            pop = if (aiPopFoldedIntoPass1) 0 else aiControlsScaled.pop,
            saturation = safeAiSat,
            warmth = if (isMonochrome) 0 else aiControlsScaled.warmth,
            tint = if (isMonochrome) 0 else aiControlsScaled.tint,
            skinTone = if (isMonochrome) 0 else aiControlsScaled.skinTone,
            blueTone = if (isMonochrome) 0 else aiControlsScaled.blueTone,
            hueShiftDeg = if (isMonochrome) 0f else aiControlsScaled.hueShiftDeg,
            straightenDeg = if (didPreAiStraighten) 0f else aiControlsScaled.straightenDeg,
            verticalKeystone = if (didPreAiPerspective) 0 else aiControlsScaled.verticalKeystone,
            horizontalKeystone = if (didPreAiPerspective) 0 else aiControlsScaled.horizontalKeystone,
        )
        if (!remainingAiControls.isZero()) {
            outImage = GooglePhotosAdjuster.applyDelta(outImage, remainingAiControls, inPlace = true)
            totalKeystoneV += remainingAiControls.verticalKeystone
            totalKeystoneH += remainingAiControls.horizontalKeystone
            appliedHorizonDeg += remainingAiControls.straightenDeg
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

        val hasRealPortrait = if (enable57) (signals57?.hasPortrait == true) else (skinCoverage >= 0.025f)
        val rules = buildAppliedRules(
            wb = wb,
            toneParams = toneParams,
            lookParams = lookParams,
            skinCoverage = skinCoverage,
            clarityActive = useClarity,
            subjectConfidence = if (separationStage.isEnabled) stats.subjectConfidence else 0f,
            nightWeight = stats.nightWeight,
            enable57 = enable57,
            hasRealPortrait = hasRealPortrait,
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

        val finalRetainedAreaFrac = (outImage.width.toFloat() * outImage.height.toFloat()) / maxOf(1f, n.toFloat())
        val (rules57List, summary57) = if (enable57 && origAuditProxy != null && signals57 != null) {
            val metrics57 = RulesCatalog57.measureOutputQualityMetrics(
                orig = origAuditProxy,
                out = outImage,
                stats = stats,
                cropRetainedAreaFrac = finalRetainedAreaFrac,
            )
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
                suggestedCrop = suggestedCropMeta,
            ),
            uniforms = uniforms,
            autoControls = autoControls,
        )
    }

    private fun downscaleProxyParallel(image: RgbImage, maxDim: Int): RgbImage {
        val w = image.width
        val h = image.height
        val big = maxOf(w, h)
        if (big <= maxDim) return image.copy()
        val scale = maxDim.toFloat() / big.toFloat()
        val pw = maxOf(1, (w * scale).toInt())
        val ph = maxOf(1, (h * scale).toInt())
        val src = image.argb
        val dst = IntArray(pw * ph)
        ParallelRows.forRowStripes(pw, ph) { _, yStart, yEnd ->
            for (y in yStart until yEnd) {
                val sy = minOf(h - 1, (y * h) / ph) * w
                val row = y * pw
                for (x in 0 until pw) {
                    dst[row + x] = src[sy + minOf(w - 1, (x * w) / pw)]
                }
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
        nightWeight: Float = 0f,
        enable57: Boolean = false,
        hasRealPortrait: Boolean = skinCoverage >= 0.025f,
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
        if (applied57Ops.backlitFaceRescued) {
            list += AppliedRule(id = "L6", label = "Face shadows lifted", strength = 0.78f)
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
        if (hasRealPortrait) {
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
        val subjectLifted = if (enable57) {
            hasRealPortrait || (subjectConfidence >= 0.68f && nightWeight < 0.35f)
        } else {
            subjectConfidence >= 0.45f
        }
        if (subjectLifted) {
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

    /**
     * Fast sampled check for true black-and-white / grayscale photos (~1024 samples, <0.1 ms).
     * Returns true when mean RGB channel spread < 2.2 and < 1.5% of samples have noticeable color.
     */
    private fun detectMonochrome(image: RgbImage): Boolean {
        val px = image.argb
        val n = px.size
        if (n < 4096) return false
        val step = kotlin.math.max(1, n / 1024)
        var samples = 0
        var chromatic = 0
        var sumDiff = 0L
        var minL = 255
        var maxL = 0
        var i = 0
        while (i < n) {
            val p = px[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val hi = kotlin.math.max(r, kotlin.math.max(g, b))
            val lo = kotlin.math.min(r, kotlin.math.min(g, b))
            if (lo < minL) minL = lo
            if (hi > maxL) maxL = hi
            val d = hi - lo
            sumDiff += d
            if (d > 10) chromatic++
            samples++
            i += step
        }
        val meanDiff = sumDiff.toFloat() / samples.toFloat()
        val chromaFrac = chromatic.toFloat() / samples.toFloat()
        return (maxL - minL) >= 24 && meanDiff < 2.2f && chromaFrac < 0.015f
    }

    private fun round3(v: Float): Float = kotlin.math.round(v * 1000f) / 1000f
}
