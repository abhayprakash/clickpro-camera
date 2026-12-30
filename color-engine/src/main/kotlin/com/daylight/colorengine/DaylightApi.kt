package com.daylight.colorengine

/**
 * Packed 8-bit sRGB image buffer in `0xAARRGGBB` row-major format (`index = y * width + x`).
 * Directly compatible with Android `Bitmap.getPixels` / `Bitmap.createBitmap(argb, width, height, ARGB_8888)`
 * and JVM `BufferedImage.getRGB` / `setRGB`.
 */
class RgbImage(
    val width: Int,
    val height: Int,
    val argb: IntArray,
) {
    init {
        require(width > 0 && height > 0) {
            "RgbImage dimensions must be positive, got ${width}x${height}"
        }
        require(argb.size == width * height) {
            "RgbImage argb length (${argb.size}) must equal width * height (${width * height})"
        }
    }

    val pixelCount: Int
        get() = width * height

    operator fun component1(): Int = width
    operator fun component2(): Int = height
    operator fun component3(): IntArray = argb

    fun copy(
        width: Int = this.width,
        height: Int = this.height,
        argb: IntArray = this.argb.copyOf(),
    ): RgbImage = RgbImage(width, height, argb)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RgbImage) return false
        return width == other.width && height == other.height && argb.contentEquals(other.argb)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + argb.contentHashCode()
        return result
    }

    override fun toString(): String = "RgbImage(${width}x${height})"
}

/**
 * The three natural Daylight looks. Every look anchors true blacks and enforces natural chroma caps.
 */
enum class Look(val label: String) {
    TRUE_BRIGHT("True Bright"),
    GOLDEN("Golden"),
    CRISP("Crisp"),
}

/**
 * Configuration for a single capture or live preview frame.
 *
 * @property look Active natural look preset (`TRUE_BRIGHT` default).
 * @property brilliance Unitless user brilliance bias in `[-1f, +1f]` (`0f` default).
 * @property autoLevelHorizon Whether automatic micro-horizon leveling (`0.5°..4.5°`) is enabled.
 */
data class DaylightConfig @JvmOverloads constructor(
    val look: Look = Look.TRUE_BRIGHT,
    val brilliance: Float = 0f,
    val autoLevelHorizon: Boolean = true,
    val enable57Rules: Boolean = false,
    val rule57Enabled: Map<String, Boolean> = emptyMap(),
    val aiRecipe: AiPhotoRecipe? = null,
    val aiStrength: Float = 1f,
    val applyAiCrop: Boolean = true,
    val applyAiMasks: Boolean = true,
    val applyAiGrade: Boolean = true,
    val applyAiPerspective: Boolean = true,
    val applyAiSpotlight: Boolean = true,
    val applyAiDof: Boolean = true,
    val applyAutoCompositionCrop: Boolean = false,
)

/**
 * Lightweight pre-AI scene telemetry bundle computed on a compact proxy image (`<= 768px`)
 * so Gemini Helium receives exact 57-rule CV measurements alongside the photo.
 */
data class SceneTelemetry57(
    val sceneSummary: Map<String, Float>,
    val signals57: Signals57,
)

/**
 * Human-readable record of an automatic photography rule that fired on a frame.
 * Labels strictly use plain, jargon-free human English for Last-Photo Review.
 *
 * @property id Internal stable rule identifier (`"M1"`..`"M7"`, `"C1"`, `"T6"`, `"AI"`, etc.).
 * @property label Plain human English label (e.g. `"True color"`, `"Deep blacks"`, `"Natural light"`).
 * @property strength Normalized firing strength in `[0f, 1f]`.
 */
data class AppliedRule(
    val id: String,
    val label: String,
    val strength: Float,
)

/**
 * Summary of automatic photography rules applied during `DaylightEngine.process`.
 */
data class RuleReport(
    val rules: List<AppliedRule>,
    val horizonAngleDeg: Float = 0f,
    val sceneSummary: Map<String, Float> = emptyMap(),
    val rules57: List<Rule57Evaluation> = emptyList(),
    val summary57: Summary57? = null,
    val aiSummary: String? = null,
    val aiModel: String? = null,
    val aiAppliedRules: List<AiAppliedRule> = emptyList(),
    val usedAiDarkroom: Boolean = false,
    val suggestedCrop: CropRect? = null,
)

/**
 * Single-source-of-truth per-frame uniform block shared between Kotlin `DaylightEngine`
 * and the OpenGL ES 3.0 live viewfinder fragment shader (`DaylightShaderSpec`).
 */
data class ShaderUniforms(
    val wbGainR: Float = 1f,
    val wbGainG: Float = 1f,
    val wbGainB: Float = 1f,
    val p1: Float = 0.058f,
    val y1: Float = 0.058f,
    val knee: Float = 0.45f,
    val midLift: Float = 0f,
    val hiBoost: Float = 0f,
    val pivot: Float = 0.48f,
    val contrastLo: Float = 1.08f,
    val contrastHi: Float = 1.08f,
    val clarityStrength: Float = 0f,
    val vibranceStrength: Float = 0.42f,
    val warmHighlight: Float = 0f,
    val nightWeight: Float = 0f,
    val subjectCenterX: Float = 0.5f,
    val subjectCenterY: Float = 0.46f,
    val vignetteStrength: Float = 0f,
    val chromaCap: Float = 0.28f,
    val skinProtectionStrength: Float = 0f,
    // C1 piecewise-quadratic tone spline knots [0, k1, k2, k3, k4, 1], heights y0..y4, slopes s0..s5
    val toneK1: Float = 0.09f,
    val toneK2: Float = 0.126f,
    val toneK3: Float = 0.56f,
    val toneK4: Float = 0.87f,
    val toneY0: Float = 0.017f,
    val toneY1: Float = 0.058f,
    val toneY2: Float = 0.092f,
    val toneY3: Float = 0.58f,
    val toneY4: Float = 0.88f,
    val toneS0: Float = 0.85f,
    val toneS1: Float = 0.85f,
    val toneS2: Float = 1.15f,
    val toneS3: Float = 1.05f,
    val toneS4: Float = 0.90f,
    val toneS5: Float = 0.75f,
    val userBrilliance: Float = 0f,
) {
    fun wbGainArray(): FloatArray = floatArrayOf(wbGainR, wbGainG, wbGainB)
    fun subjectCenterArray(): FloatArray = floatArrayOf(subjectCenterX, subjectCenterY)
    fun toneKnotsKArray(): FloatArray = floatArrayOf(toneK1, toneK2, toneK3, toneK4)
    fun toneKnotsY0To3Array(): FloatArray = floatArrayOf(toneY0, toneY1, toneY2, toneY3)
    fun toneSlopes0To3Array(): FloatArray = floatArrayOf(toneS0, toneS1, toneS2, toneS3)
    fun toneTailArray(): FloatArray = floatArrayOf(toneY4, toneS4, toneS5, userBrilliance)
}

/**
 * Lightweight live viewfinder analysis produced by `DaylightEngine.analyzePreviewFrame(...)`
 * for real-time OpenGL ES 3.0 shader uniform updates and whisper-quiet composition/light guidance.
 *
 * @property skinField Row-major unsigned 8-bit (`[0..255]`) spatial skin field for `uSkinFieldTex` (`GL_R8`).
 */
data class PreviewAnalysis(
    val uniforms: ShaderUniforms,
    val subjectX: Float,
    val subjectY: Float,
    val subjectConfidence: Float,
    val isLowLight: Boolean,
    val edgeClutterScore: Float,
    val estimatedHorizonDeg: Float = 0f,
    val meanLuma: Float = 0.5f,
    val skinField: ByteArray = ByteArray(1),
    val skinFieldWidth: Int = 1,
    val skinFieldHeight: Int = 1,
    val gazeBiasX: Float = 0f,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PreviewAnalysis) return false
        return uniforms == other.uniforms &&
            subjectX == other.subjectX &&
            subjectY == other.subjectY &&
            subjectConfidence == other.subjectConfidence &&
            isLowLight == other.isLowLight &&
            edgeClutterScore == other.edgeClutterScore &&
            estimatedHorizonDeg == other.estimatedHorizonDeg &&
            meanLuma == other.meanLuma &&
            skinFieldWidth == other.skinFieldWidth &&
            skinFieldHeight == other.skinFieldHeight &&
            gazeBiasX == other.gazeBiasX &&
            skinField.contentEquals(other.skinField)
    }

    override fun hashCode(): Int {
        var result = uniforms.hashCode()
        result = 31 * result + subjectX.hashCode()
        result = 31 * result + subjectY.hashCode()
        result = 31 * result + subjectConfidence.hashCode()
        result = 31 * result + isLowLight.hashCode()
        result = 31 * result + edgeClutterScore.hashCode()
        result = 31 * result + estimatedHorizonDeg.hashCode()
        result = 31 * result + meanLuma.hashCode()
        result = 31 * result + skinFieldWidth
        result = 31 * result + skinFieldHeight
        result = 31 * result + gazeBiasX.hashCode()
        result = 31 * result + skinField.contentHashCode()
        return result
    }
}

/**
 * Output of `DaylightEngine.process`: processed sRGB image, human-readable rule report,
 * exact shader uniforms, and the Google Photos-equivalent auto-computed control recipe.
 */
data class DaylightResult(
    val image: RgbImage,
    val report: RuleReport,
    val uniforms: ShaderUniforms,
    val autoControls: GooglePhotosControls = GooglePhotosControls.ZERO,
)
