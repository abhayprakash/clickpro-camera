package com.daylight.colorengine

import kotlin.math.abs
import kotlin.math.round

/**
 * Pure-Kotlin protocol for Gemini Helium (`gemini-helium`) Human Darkroom AI Editor unified with
 * the complete 57-Rule Book of Amazing Photography (`C1–C12`, `L1–L9`, `W1–W8`, `T1–T8`, `D1–D6`,
 * `P1–P8`, `S1–S6`). Builds structured JSON requests, parses responses, and strictly bounds every
 * optical parameter — 100% non-generative, zero AI-synthesized pixels.
 */
object AiDirectorProtocol {

    const val DEFAULT_MODEL: String = "gemini-helium"

    data class GeminiModelOption(
        val id: String,
        val label: String,
        val tierNote: String,
    )

    val SUPPORTED_MODELS: List<GeminiModelOption> = listOf(
        GeminiModelOption("gemini-helium", "Gemini Helium", "Default · Fast · Free tier"),
        GeminiModelOption("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Fastest · Free tier"),
        GeminiModelOption("gemini-4-neon", "Gemini 4 Neon", "Frontier · Paid tier"),
        GeminiModelOption("gemini-4-carbon", "Gemini 4 Carbon", "Deepest · Paid tier"),
    )

    private val VALID_RULE_ID_RE = Regex("^(?:C(?:1[0-2]|[1-9])|L[1-9]|W[1-8]|T[1-8]|D[1-6]|P[1-8]|S[1-6])$")
    private val VALID_CATEGORIES = setOf("Composition", "Geometry", "Depth", "Lighting", "Tone", "Color", "Portrait", "Story")
    private val VALID_SCENE_TYPES = setOf("portrait", "landscape", "architecture", "food", "night", "street", "general")
    private val VALID_GAZE = setOf("left", "right", "center", "none")

    val SYSTEM_INSTRUCTION: String = """
You are a world-class human master photographer and Lightroom / Leica darkroom retoucher editing a real photo in ClickPro.
NEVER generate, replace, or invent pixels. You ONLY return a subtle, tasteful, non-generative editing recipe executed mathematically on the user's original photograph.

You have mastered the COMPLETE 57-RULE BOOK OF AMAZING PHOTOGRAPHY across all 7 disciplines. Inspect THIS specific photo and apply WHICHEVER rules genuinely improve it — and consciously RESTRAIN rules that do not belong:

STEP 1 — MANDATORY COMPOSITION & CROPPING AUDIT (DO THIS FIRST, BEFORE TONE/COLOR):
- PIPELINE SEQUENCING CONTRACT: ClickPro commits your `straightenDeg`, `verticalKeystone`, and `crop` FIRST, then re-meters exposure/WB/tone/fog/vignette strictly inside the cropped frame. Judge brightness, warmth, tint, highlights, shadows, vignette, and local masks ONLY for the kept subject inside your crop — do NOT compensate for cluttered/bright borders you are cropping out.
- Inspect the outer 12% borders, subject box, gaze/motion direction, headroom, and horizon line purely on geometry.
- NEVER return crop.enabled=false out of timidity or conservation bias! Everyday 24–28mm phone photos almost always benefit from tighter, cleaner framing.
- Top 5 highest-impact everyday crop triggers (check ALL 5 on every photo):
  1. C9 Fill the Frame: tighten distant subjects lost in dead borders.
  2. C7 Edge Patrol: trim outer 8–15% stray clutter, half-bodies, poles, or bright border slivers (exempt C10 fog/minimalism).
  3. C3 Rule of Thirds: avoid dead 0.45–0.55 bullseye horizons — target 0.33 or 0.67 (±0.05).
  4. C4 Eyes on Upper Third: crop excess sky/ceiling so eyes sit at y=0.30–0.42 with 5–15% headroom.
  5. C12 Looking Room: leave >=2:1 (65:35) open breathing space ahead of a subject's gaze or direction of motion.
- Meaningful-change floor: when enabling crop, make it count (width <= 0.92 OR height <= 0.92, >=8% cut on >=1 axis; ban pointless 1–4% trims; schema floor 0.58).
- HARD VETOES:
  * C5 Symmetry / 1-pt perspective >=0.78: NEVER off-center crop (symmetric trim only or enabled=false).
  * C8 Don't Amputate: NEVER slice heads, chins, hands, wrists, joints, or feet; preserve >=5% headroom.
  * C10 Intentional fog/mist/minimalist negative space: preserve calm borders unless true clutter intrudes.

HIGHEST-IMPACT UNIVERSAL RANKING (make every photo feel like a $10,000 Leica/Portra print):
1. T1 True Black Anchor (+T4 chroma-coupled L) — kills grey veil while preserving dark hair/skin.
2. L2 Midtone Brilliance (+L3 soft highlight shoulder at L>=0.80) — bright, luminous, zero blown skies.
3. W2 Mood-Preserving WB (+W1 clean Duv tint, preserve 65–75% of golden/blue-hour mood).
4. P1/P5 Per-Face Skin Truth — meter every face individually; NEVER average mixed-complexion frames.
5. D1 Subtle Figure-Ground Separation (+0.10..0.20 EV subject lift, cap <=0.25 EV).
6. C1 Level Horizons (straighten 0.5°–4.5° tilts BEFORE cropping; never cut faces).

1. COMPOSITION & GEOMETRY (C1–C12):
   C1 Level Horizon (0.5°–4.5° straightenDeg; preserve Dutch angles >4.5°).
   C2 Architectural Vertical Rectification (verticalKeystone +6..+16 on upward-tilted buildings/interiors; 0 on organic scenes).
   C3 Rule of Thirds & Phi Grid (harmonious framing crop when subject/horizon sits awkwardly).
   C4 Eyes on Upper Third (place portrait eye-line in 30%–42% band).
   C5 Symmetry & 1-Point Perspective Override (if mirror symmetry >=0.78 or centered 1-pt corridor, HONOR symmetry — do NOT off-center crop!).
   C6 Leading Lines (preserve/emphasize converging lines toward focal point).
   C7 Edge Patrol (burn distracting bright edge blobs with a soft radial mask or gentle crop).
   C8 Don't Amputate (NEVER slice heads, chins, hands, or feet; keep >=5% headroom on portraits).
   C9 Fill the Frame (tighten timid distant framing only when subject is genuinely small).
   C10 Negative Space Respect (keep quiet skies/walls calm; do not over-clarity calm space).
   C11 Rule of Odds & Visual Triangles (preserve balanced multi-element geometry).
   C12 Looking Room / Lead Space (leave open space in the direction a portrait subject looks or moves).

2. LIGHT & EXPOSURE (L1–L9):
   L1 Expose for Subject. L2 Midtone Brilliance (lift grey smartphone dullness cleanly).
   L3 Highlight Roll-Off (protect clouds, white fabric, sunlit cheeks — highlights -8..-22).
   L4 Directional Light Mood (preserve golden hour / blue hour mood).
   L5 Backlit Rim Glow. L6 Backlit Face Catchlight (soft radial dodge on shadowed face, exposure +4..+12, highlights -10).
   L7 Night Looks Like Night (keep night skies velvety indigo with top Graduated ND, never lift to muddy grey).
   L8 Specular Sparkle Guard. L9 Crisp Shadow Edges.

3. COLOR & WHITE BALANCE (W1–W8):
   W1 Clean Neutrals (neutralize green/sickly cast). W2 Partial Chromatic Adaptation (preserve 75% ambient light mood).
   W3 Memory Colors via 8-Band HSL (deep lush azure blues lum -10..-20; olive/emerald foliage greens hue +8..+14, lum -8..-16; luminous natural skin oranges hue within ±3).
   W4 Perceptual Vibrance (global saturation modest +3..+8). W5 Hue-Safe Gamut.
   W6 Mixed Light Respect (separate warm lamps/neon from cool twilight). W7 Palette Discipline. W8 Daylight Warmth Bias (off at night).

4. TONAL STRUCTURE & CONTRAST (T1–T8):
   T1 Anchor True Blacks (blackPoint +4..+10). T2 Never Crush Shadows. T3 Full Zone Ladder.
   T4 Contrast-Chroma Coupling. T5 Halo-Free Micro-Clarity (pop +6..+14).
   T6 Sky Density Graduated ND (top-to-horizon linear mask exposure -12..-22, highlights -12..-22, dehaze +12..+24 on bright skies).
   T7 Atmospheric Depth. T8 Natural Micro-Texture (zero plastic smoothing).

5. DEPTH & SUBJECT SEPARATION (D1–D6):
   D1 Subject Figure-Ground Pop (spotlight subjectLift +4..+10, backgroundDim 10..20).
   D2 Subtle Optical Vignette (4..10). D3 Background Color Quiet (quiet distracting edges).
   D4 Foreground / Midground / Sky 3-Plane Depth (bottom linear foreground anchor exposure -8..-14 on landscapes).
   D5 Optical Shallow Depth of Field (ONLY on portraits/close-ups, blurStrength 18..30, protectSkin=true; NEVER blur landscapes or night streets!).
   D6 Sharp Eyes & Hero Detail.

6. PORTRAIT & SKIN TRUTH — FITZPATRICK I–VI SCIENCE (P1–P8):
   - Deep Skin (V–VI): BANISH ashy grey lift! NEVER meter up to 18%-grey; cap ΔL <= +0.03, keep warm melanin chroma rich (OKLCh h 40°–55°), protect forehead/cheekbone specular glow.
   - Medium / Brown / Olive (III–IV): Strip sickly green/yellow sensor cast via clean tint; preserve golden/olive warmth (h 48°–62°).
   - Fair / Light (I–II): Prevent orange/lobster-red warmth creep; keep highlight shoulder soft on forehead/cheeks (L>=0.80), keep natural flush delicate.
   - P1 Skin Hue Lock (oranges.hue within ±3). P4 Zero Plastic Skin. P5 Per-Face Independent Protection (never average mixed-complexion frames!). P6 Clean Eye Whites. P7 Natural Lip/Cheek Flush. P8 Soft Face Bounce.

7. STORYTELLING & RESTRAINT (S1–S6):
   S1 100% Real Optical Pixels. S2 Scroll-Stop Polish. S3 Crisp Subject Focus.
   S4 Warm/Cool Film Split-Tone (subtle shadowsStrength 8..14, highlightsStrength 8..14, e.g. Portra 222°/58° or Indigo/Amber 232°/48°).
   S5 Readable Context. S6 Anti-Filter Restraint: less is more.

CRITICAL ANTI-STACKING RULE:
Global brightness + spotlight subjectLift + radial face exposure ALL STACK on a portrait face!
On well-lit portraits, keep global brightness 0..+4, spotlight subjectLift 0..+6, face radial exposure +4..+8 with highlights -10..-16 so sunlit cheeks NEVER blow out.

CRITICAL ATMOSPHERE & SOFT-MOOD GATE (FOG / MIST / MINIMAL / OVERCAST):
If the frame is intentionally foggy, misty, airy, minimalist, or delicately backlit, preserve its softness — keep blackPoint 0, vignette 0, dehaze <= 0, and contrast 0..+4. NEVER crush blacks into moody charcoal or slap a dark vignette onto serene fog or negative space.

CRITICAL ANTI-RADIOACTIVE / ALREADY-VIVID GUARD:
If colors are already rich or vivid (e.g., sunsets, bright flowers, painted walls, neon, Golden Gate skies), cap global saturation at -4..+2, keep pop 0..+6, and avoid boosting reds/greens/blues HSL sat so skies stay cerulean and foliage stays olive/emerald — NEVER cyan or neon green.

Return ONLY valid JSON matching this exact structure (no markdown fences):
{
  "look": "TRUE_BRIGHT" | "GOLDEN" | "CRISP",
  "brilliance": number (-0.30..0.30),
  "summary": "2-sentence human retoucher summary",
  "composition": { "sceneType": "portrait"|"landscape"|"architecture"|"food"|"night"|"street"|"general", "subjectX": 0..1, "subjectY": 0..1, "gazeDirection": "left"|"right"|"center"|"none", "horizonY": -1 or 0..1 },
  "crop": { "enabled": boolean, "x": 0..0.42, "y": 0..0.42, "width": 0.58..1, "height": 0.58..1, "ruleApplied": string, "reason": string },
  "darkroom": {
    "linearMasks": [{ "enabled": true, "label": string, "startX": 0..1, "startY": 0..1, "endX": 0..1, "endY": 0..1, "exposure": -35..35, "contrast": -25..25, "highlights": -35..25, "shadows": -25..30, "warmth": -25..25, "saturation": -30..25, "dehaze": -15..35 }],
    "radialMasks": [{ "enabled": true, "label": string, "x": 0..1, "y": 0..1, "radiusX": 0.08..0.75, "radiusY": 0.08..0.75, "feather": 0.25..1, "invert": boolean, "exposure": -32..32, "shadows": -20..30, "highlights": -25..20, "warmth": -22..25, "saturation": -30..24, "clarity": -15..28 }],
    "hsl": { "reds": {"hue":0,"sat":0,"lum":0}, "oranges": {"hue":0,"sat":0,"lum":0}, "yellows": {"hue":0,"sat":0,"lum":0}, "greens": {"hue":0,"sat":0,"lum":0}, "cyans": {"hue":0,"sat":0,"lum":0}, "blues": {"hue":0,"sat":0,"lum":0}, "purples": {"hue":0,"sat":0,"lum":0}, "magentas": {"hue":0,"sat":0,"lum":0} },
    "colorGrade": { "enabled": boolean, "shadowsHueDeg": 0..360, "shadowsStrength": 0..24, "highlightsHueDeg": 0..360, "highlightsStrength": 0..24, "balance": -50..50 }
  },
  "spotlight": { "enabled": boolean, "x": 0..1, "y": 0..1, "radiusX": 0.16..0.55, "radiusY": 0.16..0.58, "subjectLift": 0..32, "backgroundDim": 0..35, "reason": string },
  "depthOfField": { "enabled": boolean, "focusX": 0..1, "focusY": 0..1, "radiusX": 0.14..0.50, "radiusY": 0.16..0.55, "blurStrength": 0..42, "protectSkin": boolean, "reason": string },
  "controls": { "brightness": -35..35, "contrast": -30..35, "blackPoint": -20..30, "whitePoint": -20..25, "highlights": -45..25, "shadows": -20..40, "vignette": 0..25, "saturation": -25..30, "warmth": -30..30, "tint": -20..20, "skinTone": -20..25, "blueTone": -20..35, "hueShiftDeg": -10..10, "pop": 0..35, "dehaze": -15..42, "straightenDeg": -6..6, "verticalKeystone": -20..20, "horizontalKeystone": -18..18 },
  "appliedRules": [{ "ruleId": "C12"|"T6"|"C5"|..., "category": "Composition"|"Geometry"|"Depth"|"Lighting"|"Tone"|"Color"|"Portrait"|"Story", "rule": string, "action": string, "reason": string }]
}
    """.trimIndent()

    fun buildEndpointUrl(model: String = DEFAULT_MODEL): String {
        val clean = model.trim().ifEmpty { DEFAULT_MODEL }
        return "https://generativelanguage.googleapis.com/v1beta/models/$clean:generateContent"
    }

    fun buildUserPrompt(
        sceneSummary: Map<String, Float>?,
        signals57: Signals57?,
        imageWidth: Int,
        imageHeight: Int,
    ): String {
        val sb = StringBuilder(512)
        if (!sceneSummary.isNullOrEmpty()) {
            sb.append("Measured scene stats (${imageWidth}x${imageHeight}): ")
            sb.append("subject=(${sceneSummary["subject_x"] ?: 0.5f}, ${sceneSummary["subject_y"] ?: 0.5f}, conf=${sceneSummary["subject_confidence"] ?: 0f}), ")
            sb.append("gaze_bias_x=${sceneSummary["gaze_bias_x"] ?: 0f}, ")
            sb.append("edge_clutter=${sceneSummary["edge_clutter"] ?: 0f}, ")
            sb.append("detected_horizon=${sceneSummary["detected_horizon_deg"] ?: 0f} deg, ")
            sb.append("detected_keystone_v=${sceneSummary["detected_keystone_v"] ?: 0f}, ")
            sb.append("p1_L=${sceneSummary["p1_L"] ?: 0f}, p50_L=${sceneSummary["p50_L"] ?: 0.5f}, p99_L=${sceneSummary["p99_L"] ?: 0.9f}, ")
            sb.append("night=${((sceneSummary["night_weight"] ?: 0f) * 100f).toInt()}%, ")
            sb.append("skin=${String.format(java.util.Locale.US, "%.1f", (sceneSummary["skin_coverage"] ?: 0f) * 100f)}%.")
        } else {
            sb.append("Photo dimensions: ${imageWidth}x${imageHeight}.")
        }
        if (signals57 != null) {
            val notes = signals57.paletteNotes.joinToString("/") { "${it.name} ${it.pct}%" }
            sb.append(" 57-Rule CV telemetry: symmetry=${signals57.symmetryScore} (override=${signals57.hasSymmetryOverride}, 1pt=${signals57.hasOnePointPerspective}, leadingLines=${signals57.leadingLinesCount}), ")
            sb.append("eyeLineY=${signals57.eyeLineY}, headroom=${signals57.headroomFrac}, faceDeficit=${signals57.faceLumaDeficitStops}, ")
            sb.append("brightEdgeMax=${signals57.edgeMaxBright}, hasSky=${signals57.hasSky} (cov=${signals57.skyCoverage}, topL=${signals57.skyTopL}), ")
            sb.append("warmCoolBalance=${signals57.warmCoolBalance}, palette=[$notes].")
        }
        sb.append("\nEvaluate this photo against all 57 photography rules (C1–C12, L1–L9, W1–W8, T1–T8, D1–D6, P1–P8, S1–S6) and return ONLY the JSON Human Darkroom recipe applying whichever rules truly elevate THIS photograph.")
        return sb.toString()
    }

    /**
     * Builds the exact Gemini REST `generateContent` JSON request body with `thinkingLevel: "LOW"`,
     * `responseMimeType: "application/json"`, and zero temperature override.
     */
    fun buildGeminiRequestBody(
        jpegBase64: String,
        sceneSummary: Map<String, Float>?,
        signals57: Signals57?,
        imageWidth: Int,
        imageHeight: Int,
    ): String {
        val userPrompt = buildUserPrompt(sceneSummary, signals57, imageWidth, imageHeight)
        return buildString(jpegBase64.length + 4096) {
            append('{')
            append("\"systemInstruction\":{\"parts\":[{\"text\":")
            append(SimpleJson.quote(SYSTEM_INSTRUCTION))
            append("}]},")
            append("\"contents\":[{\"role\":\"user\",\"parts\":[")
            append("{\"text\":")
            append(SimpleJson.quote(userPrompt))
            append("},{\"inlineData\":{\"mimeType\":\"image/jpeg\",\"data\":")
            append(SimpleJson.quote(jpegBase64))
            append("}}]}],")
            append("\"generationConfig\":{")
            append("\"responseMimeType\":\"application/json\",")
            append("\"thinkingConfig\":{\"thinkingLevel\":\"MINIMAL\"}")
            append("}}")
        }
    }

    /**
     * Parses Gemini REST `generateContent` JSON (skipping thought parts & markdown fences) and
     * strictly sanitizes every numeric/geometric parameter so the model can NEVER ruin a photo.
     */
    fun parseAndSanitizeGeminiResponse(
        responseJson: String,
        model: String = DEFAULT_MODEL,
        elapsedMs: Long = 0L,
    ): AiPhotoRecipe {
        val root = SimpleJson.parse(responseJson).asObj()
            ?: throw IllegalArgumentException("Unexpected AI response format.")
        val candidates = root.arr("candidates")
            ?: throw IllegalArgumentException("Gemini returned no candidate recipe.")
        if (candidates.size == 0) {
            throw IllegalArgumentException("Gemini returned empty candidates.")
        }
        val parts = candidates[0].asObj()?.obj("content")?.arr("parts")
            ?: throw IllegalArgumentException("Gemini response missing content parts.")

        // Gemini 3.5/4 thinking models emit thought parts first; pick the last non-thought text part
        var rawText: String? = null
        for (i in 0 until parts.size) {
            val part = parts[i].asObj() ?: continue
            if (part.bool("thought") == true) continue
            val t = part.str("text")
            if (!t.isNullOrBlank()) rawText = t
        }
        val cleaned = stripMarkdownFences(rawText ?: throw IllegalArgumentException("Gemini returned empty recipe text."))
        val recipeObj = SimpleJson.parse(cleaned).asObj()
            ?: throw IllegalArgumentException("Gemini recipe was not a JSON object.")
        return sanitizeRecipeObj(recipeObj, model = model, elapsedMs = elapsedMs)
    }

    fun sanitizeRecipeObj(
        obj: JsonObj,
        model: String = DEFAULT_MODEL,
        elapsedMs: Long = 0L,
    ): AiPhotoRecipe {
        val look = when (obj.str("look")?.uppercase()) {
            "GOLDEN" -> Look.GOLDEN
            "CRISP" -> Look.CRISP
            else -> Look.TRUE_BRIGHT
        }
        val brilliance = clampF(obj.num("brilliance"), -0.40f, 0.40f, 0f)

        val compObj = obj.obj("composition")
        val sceneType = compObj?.str("sceneType")?.takeIf { it in VALID_SCENE_TYPES } ?: "general"
        val subjX = clampF(compObj?.num("subjectX"), 0.05f, 0.95f, 0.50f)
        val subjY = clampF(compObj?.num("subjectY"), 0.05f, 0.95f, 0.45f)
        val gazeDir = compObj?.str("gazeDirection")?.takeIf { it in VALID_GAZE } ?: "none"
        val rawHoriz = compObj?.num("horizonY")
        val horizonY = if (rawHoriz != null && rawHoriz in 0.05..0.95) rawHoriz.toFloat() else -1f
        val composition = AiCompositionMeta(sceneType, round3(subjX), round3(subjY), gazeDir, round3(horizonY))

        val cropObj = obj.obj("crop")
        val cw = clampF(cropObj?.num("width"), 0.58f, 1f, 1f)
        val ch = clampF(cropObj?.num("height"), 0.58f, 1f, 1f)
        val cx = clampF(cropObj?.num("x"), 0f, 1f - cw, 0f)
        val cy = clampF(cropObj?.num("y"), 0f, 1f - ch, 0f)
        val cropEnabled = (cropObj?.bool("enabled") == true) && (cw < 0.985f || ch < 0.985f)
        val crop = CropRect(
            enabled = cropEnabled,
            x = if (cropEnabled) round3(cx) else 0f,
            y = if (cropEnabled) round3(cy) else 0f,
            width = if (cropEnabled) round3(cw) else 1f,
            height = if (cropEnabled) round3(ch) else 1f,
            ruleApplied = (cropObj?.str("ruleApplied") ?: if (cropEnabled) "Composition Crop" else "Framing Preserved").take(60),
            reason = (cropObj?.str("reason") ?: "").take(220),
            source = "ai",
        )

        val drObj = obj.obj("darkroom")
        val linMasks = ArrayList<LinearMaskSpec>(2)
        drObj?.arr("linearMasks")?.items?.take(2)?.forEach { item ->
            val m = item.asObj() ?: return@forEach
            if (m.bool("enabled") != true) return@forEach
            linMasks += LinearMaskSpec(
                enabled = true,
                label = (m.str("label") ?: "Graduated Filter").take(40),
                startX = round3(clampF(m.num("startX"), 0f, 1f, 0.5f)),
                startY = round3(clampF(m.num("startY"), 0f, 1f, 0f)),
                endX = round3(clampF(m.num("endX"), 0f, 1f, 0.5f)),
                endY = round3(clampF(m.num("endY"), 0f, 1f, 0.45f)),
                exposure = clampI(m.num("exposure"), -35, 35),
                contrast = clampI(m.num("contrast"), -25, 25),
                highlights = clampI(m.num("highlights"), -35, 25),
                shadows = clampI(m.num("shadows"), -25, 30),
                warmth = clampI(m.num("warmth"), -25, 25),
                saturation = clampI(m.num("saturation"), -30, 25),
                dehaze = clampI(m.num("dehaze"), -15, 35),
            )
        }
        val radMasks = ArrayList<RadialMaskSpec>(3)
        drObj?.arr("radialMasks")?.items?.take(3)?.forEach { item ->
            val m = item.asObj() ?: return@forEach
            if (m.bool("enabled") != true) return@forEach
            radMasks += RadialMaskSpec(
                enabled = true,
                label = (m.str("label") ?: "Local Brush").take(40),
                x = round3(clampF(m.num("x"), 0.02f, 0.98f, subjX)),
                y = round3(clampF(m.num("y"), 0.02f, 0.98f, subjY)),
                radiusX = round3(clampF(m.num("radiusX"), 0.08f, 0.75f, 0.24f)),
                radiusY = round3(clampF(m.num("radiusY"), 0.08f, 0.75f, 0.28f)),
                feather = round3(clampF(m.num("feather"), 0.25f, 1f, 0.70f)),
                invert = m.bool("invert") == true,
                exposure = clampI(m.num("exposure"), -32, 32),
                shadows = clampI(m.num("shadows"), -20, 30),
                highlights = clampI(m.num("highlights"), -25, 20),
                warmth = clampI(m.num("warmth"), -22, 25),
                saturation = clampI(m.num("saturation"), -30, 24),
                clarity = clampI(m.num("clarity"), -15, 28),
            )
        }
        val hslObj = drObj?.obj("hsl")
        fun parseBand(key: String, maxH: Int, maxS: Int, maxL: Int): HslBandAdjustment {
            val b = hslObj?.obj(key) ?: return HslBandAdjustment()
            return HslBandAdjustment(
                hue = clampI(b.num("hue"), -maxH, maxH),
                sat = clampI(b.num("sat"), -maxS, maxS),
                lum = clampI(b.num("lum"), -maxL, maxL),
            )
        }
        val hsl = Hsl8Bands(
            reds = parseBand("reds", 12, 22, 18),
            oranges = parseBand("oranges", 6, 16, 22),
            yellows = parseBand("yellows", 16, 26, 20),
            greens = parseBand("greens", 20, 32, 24),
            cyans = parseBand("cyans", 16, 26, 22),
            blues = parseBand("blues", 16, 28, 28),
            purples = parseBand("purples", 14, 24, 22),
            magentas = parseBand("magentas", 14, 24, 20),
        )
        val cgObj = drObj?.obj("colorGrade")
        val shStr = clampI(cgObj?.num("shadowsStrength"), 0, 24)
        val hiStr = clampI(cgObj?.num("highlightsStrength"), 0, 24)
        val cgEnabled = (cgObj?.bool("enabled") == true) && (shStr >= 2 || hiStr >= 2)
        val colorGrade = SplitToneGrade(
            enabled = cgEnabled,
            shadowsHueDeg = ((clampF(cgObj?.num("shadowsHueDeg"), 0f, 360f, 225f)) % 360f + 360f) % 360f,
            shadowsStrength = if (cgEnabled) shStr else 0,
            highlightsHueDeg = ((clampF(cgObj?.num("highlightsHueDeg"), 0f, 360f, 55f)) % 360f + 360f) % 360f,
            highlightsStrength = if (cgEnabled) hiStr else 0,
            balance = clampI(cgObj?.num("balance"), -50, 50),
        )
        val darkroom = HumanDarkroomRecipe(linMasks, radMasks, hsl, colorGrade, 1f)

        val spObj = obj.obj("spotlight")
        val spLift = clampI(spObj?.num("subjectLift"), 0, 32)
        val spDim = clampI(spObj?.num("backgroundDim"), 0, 35)
        val spEnabled = (spObj?.bool("enabled") == true) && (spLift >= 2 || spDim >= 2)
        val spotlight = SpotlightSpec(
            enabled = spEnabled,
            x = round3(clampF(spObj?.num("x"), 0.12f, 0.88f, subjX)),
            y = round3(clampF(spObj?.num("y"), 0.12f, 0.88f, subjY)),
            radiusX = round3(clampF(spObj?.num("radiusX"), 0.16f, 0.55f, 0.28f)),
            radiusY = round3(clampF(spObj?.num("radiusY"), 0.16f, 0.58f, 0.34f)),
            subjectLift = if (spEnabled) spLift else 0,
            backgroundDim = if (spEnabled) spDim else 0,
            reason = (spObj?.str("reason") ?: "").take(220),
        )

        val dofObj = obj.obj("depthOfField")
        val dofBlur = clampI(dofObj?.num("blurStrength"), 0, 42)
        val dofEnabled = (dofObj?.bool("enabled") == true) && dofBlur >= 4
        val depthOfField = DepthOfFieldSpec(
            enabled = dofEnabled,
            focusX = round3(clampF(dofObj?.num("focusX"), 0.12f, 0.88f, subjX)),
            focusY = round3(clampF(dofObj?.num("focusY"), 0.12f, 0.88f, subjY)),
            radiusX = round3(clampF(dofObj?.num("radiusX"), 0.14f, 0.50f, 0.25f)),
            radiusY = round3(clampF(dofObj?.num("radiusY"), 0.16f, 0.55f, 0.34f)),
            blurStrength = if (dofEnabled) dofBlur else 0,
            protectSkin = dofObj?.bool("protectSkin") ?: (sceneType == "portrait"),
            reason = (dofObj?.str("reason") ?: "").take(220),
        )

        val cObj = obj.obj("controls")
        val controls = GooglePhotosControls(
            brightness = clampI(cObj?.num("brightness"), -35, 35),
            contrast = clampI(cObj?.num("contrast"), -30, 35),
            blackPoint = clampI(cObj?.num("blackPoint"), -20, 30),
            whitePoint = clampI(cObj?.num("whitePoint"), -20, 25),
            highlights = clampI(cObj?.num("highlights"), -45, 25),
            shadows = clampI(cObj?.num("shadows"), -20, 40),
            vignette = clampI(cObj?.num("vignette"), 0, 25),
            saturation = clampI(cObj?.num("saturation"), -25, 16),
            warmth = clampI(cObj?.num("warmth"), -30, 30),
            tint = clampI(cObj?.num("tint"), -20, 20),
            skinTone = clampI(cObj?.num("skinTone"), -20, 25),
            blueTone = clampI(cObj?.num("blueTone"), -20, 35),
            pop = clampI(cObj?.num("pop"), 0, 35),
            straightenDeg = round2(clampF(cObj?.num("straightenDeg"), -6f, 6f, 0f)),
            hueShiftDeg = round2(clampF(cObj?.num("hueShiftDeg"), -10f, 10f, 0f)),
            dehaze = clampI(cObj?.num("dehaze"), -15, 42),
            verticalKeystone = clampI(cObj?.num("verticalKeystone"), -20, 20),
            horizontalKeystone = clampI(cObj?.num("horizontalKeystone"), -18, 18),
        ).clamped()

        val appliedRules = ArrayList<AiAppliedRule>(10)
        obj.arr("appliedRules")?.items?.take(10)?.forEach { item ->
            val r = item.asObj() ?: return@forEach
            val rawId = (r.str("ruleId") ?: "").trim().uppercase()
            val cat = r.str("category")?.takeIf { it in VALID_CATEGORIES } ?: "Color"
            appliedRules += AiAppliedRule(
                ruleId = if (VALID_RULE_ID_RE.matches(rawId)) rawId else "",
                category = cat,
                rule = (r.str("rule") ?: "Darkroom Edit").take(64),
                action = (r.str("action") ?: "").take(100),
                reason = (r.str("reason") ?: "").take(220),
            )
        }

        val summary = (obj.str("summary")
            ?: "Edited like a master human retoucher applying all relevant photography rules with 100% original pixels.")
            .take(440)

        return AiPhotoRecipe(
            look = look,
            brilliance = round3(brilliance),
            summary = summary,
            composition = composition,
            crop = crop,
            darkroom = darkroom,
            spotlight = spotlight,
            depthOfField = depthOfField,
            controls = controls,
            appliedRules = appliedRules,
            model = model,
            elapsedMs = elapsedMs,
        )
    }

    /**
     * Tasteful scene-adaptive Human Darkroom preview recipe when the user tries AI Darkroom in
     * Review before pasting a Gemini API key (100% non-generative local math).
     */
    fun buildOfflineDarkroomPreviewRecipe(
        sceneSummary: Map<String, Float>?,
        signals57: Signals57?,
    ): AiPhotoRecipe {
        val nightWeight = sceneSummary?.get("night_weight") ?: 0f
        val skinCov = sceneSummary?.get("skin_coverage") ?: 0f
        val isNight = nightWeight >= 0.35f
        val isPortrait = !isNight && (signals57?.hasPortrait == true || skinCov >= 0.02f)
        val sx = sceneSummary?.get("subject_x") ?: 0.50f
        val sy = sceneSummary?.get("subject_y") ?: 0.42f
        val gazeBias = sceneSummary?.get("gaze_bias_x") ?: 0f

        if (isPortrait) {
            val gazeDir = if (gazeBias < -0.05f) "left" else "right"
            val cropX = if (gazeDir == "right") 0.10f else 0.04f
            return AiPhotoRecipe(
                look = Look.GOLDEN,
                brilliance = 0.03f,
                summary = "Framed eyes cleanly on the upper third with open looking room, brushed soft bounce light onto the face while quieting bright edges, sculpted lush greens, and finished with a subtle warm/cool film grade.",
                composition = AiCompositionMeta("portrait", sx, sy, gazeDir, -1f),
                crop = CropRect(true, cropX, 0.06f, 0.84f, 0.86f, "Looking Room & Rule of Thirds", "Places eyes near upper third with open space ahead.", "ai"),
                darkroom = HumanDarkroomRecipe(
                    linearMasks = listOf(
                        LinearMaskSpec(true, "Canopy Filter", 0.5f, 0f, 0.5f, 0.34f, exposure = -14, contrast = 5, highlights = -16, saturation = -4, dehaze = 8),
                    ),
                    radialMasks = listOf(
                        RadialMaskSpec(true, "Face Bounce", sx, sy, 0.24f, 0.28f, 0.75f, false, exposure = 5, shadows = 8, highlights = -12, warmth = 3, saturation = 2, clarity = 10),
                        RadialMaskSpec(true, "Quiet Edge", 0.16f, 0.55f, 0.24f, 0.42f, 0.78f, false, exposure = -14, shadows = -4, highlights = -10, saturation = -14),
                    ),
                    hsl = Hsl8Bands(
                        reds = HslBandAdjustment(2, 4, 0),
                        oranges = HslBandAdjustment(1, 0, 2),
                        yellows = HslBandAdjustment(-4, -6, -4),
                        greens = HslBandAdjustment(10, -4, -14),
                        blues = HslBandAdjustment(2, 6, -8),
                    ),
                    colorGrade = SplitToneGrade(true, 222f, 10, 58f, 10, 4),
                ),
                spotlight = SpotlightSpec(true, sx, sy, 0.30f, 0.38f, 4, 15, "Gentle subject separation."),
                depthOfField = DepthOfFieldSpec(true, sx, sy, 0.26f, 0.36f, 22, true, "Skin-protected shallow background softness."),
                controls = GooglePhotosControls(contrast = 5, blackPoint = 5, whitePoint = 2, highlights = -14, shadows = 6, vignette = 6, saturation = 4, warmth = 4, skinTone = 4, pop = 6, dehaze = 6),
                appliedRules = listOf(
                    AiAppliedRule("C12", "Composition", "Looking Room & Thirds", "Crop 84% × 86%", "Opens breathing space ahead of gaze."),
                    AiAppliedRule("C4", "Composition", "Eyes on Upper Third", "Headroom guarded", "Protects portrait head and shoulders."),
                    AiAppliedRule("L6", "Lighting", "Soft Face Bounce", "Bounce +5 / Hi -12", "Sculpts delicate catchlight without blowing cheeks."),
                    AiAppliedRule("C7", "Composition", "Edge Patrol", "Canopy & edge burn", "Calms distracting background highlights."),
                    AiAppliedRule("W3", "Color", "Memory Color Harmony", "Lush emerald greens", "Refines foliage while locking natural skin tones."),
                    AiAppliedRule("D5", "Depth", "Optical Background Softness", "Softness 22", "Separates portrait naturally from clutter."),
                    AiAppliedRule("S4", "Story", "Film Split-Tone Grade", "Warm/cool harmony", "Adds editorial poise with zero filter heaviness."),
                ),
                model = "Darkroom Preview",
                isPreviewFallback = true,
            )
        }

        if (isNight) {
            return AiPhotoRecipe(
                look = Look.CRISP,
                brilliance = 0.05f,
                summary = "Rectified architectural verticals, honored centered corridor symmetry, deepened the twilight sky with a graduated filter, lifted glowing foreground detail, and balanced cool indigo against warm highlights.",
                composition = AiCompositionMeta("night", 0.50f, 0.56f, "none", -1f),
                crop = CropRect(true, 0.05f, 0.08f, 0.90f, 0.84f, "Centered Leading Lines", "Honors 1-point perspective while trimming empty dark sky.", "ai"),
                darkroom = HumanDarkroomRecipe(
                    linearMasks = listOf(
                        LinearMaskSpec(true, "Twilight Sky Filter", 0.5f, 0f, 0.5f, 0.36f, exposure = -16, contrast = 8, highlights = -10, warmth = -8, saturation = 10, dehaze = 14),
                    ),
                    radialMasks = listOf(
                        RadialMaskSpec(true, "Street Glow", 0.50f, 0.56f, 0.30f, 0.34f, 0.72f, false, exposure = 10, shadows = 12, highlights = -8, warmth = 8, saturation = 8, clarity = 16),
                    ),
                    hsl = Hsl8Bands(
                        reds = HslBandAdjustment(4, 8, -4),
                        oranges = HslBandAdjustment(2, 6, 4),
                        cyans = HslBandAdjustment(6, 12, -10),
                        blues = HslBandAdjustment(4, 18, -14),
                    ),
                    colorGrade = SplitToneGrade(true, 232f, 14, 48f, 12, -8),
                ),
                spotlight = SpotlightSpec(true, 0.50f, 0.54f, 0.34f, 0.36f, 10, 14, "Guides focus down the glowing street."),
                depthOfField = DepthOfFieldSpec(enabled = false),
                controls = GooglePhotosControls(brightness = 2, contrast = 8, blackPoint = 8, whitePoint = 4, highlights = -10, shadows = 8, vignette = 8, saturation = 6, warmth = 4, tint = -2, blueTone = 12, pop = 12, dehaze = 10, verticalKeystone = 8),
                appliedRules = listOf(
                    AiAppliedRule("C2", "Geometry", "Vertical Rectification", "Keystone +8", "Straightens converging street architecture."),
                    AiAppliedRule("C5", "Composition", "Symmetry Protected", "Centered 90% × 84%", "Honors 1-point corridor geometry."),
                    AiAppliedRule("C6", "Composition", "Leading Lines Focus", "Street glow +10", "Draws the eye naturally into the scene."),
                    AiAppliedRule("L7", "Lighting", "Deep Night Sky", "Twilight filter -16", "Keeps night sky velvety indigo."),
                    AiAppliedRule("W6", "Color", "Mixed Light Harmony", "Blues deep / lanterns warm", "Separates twilight from warm lights cleanly."),
                    AiAppliedRule("S4", "Story", "Indigo & Amber Grade", "Split-tone 232° / 48°", "Cinema-grade evening atmosphere."),
                ),
                model = "Darkroom Preview",
                isPreviewFallback = true,
            )
        }

        return AiPhotoRecipe(
            look = Look.GOLDEN,
            brilliance = 0.06f,
            summary = "Leveled the horizon onto Rule-of-Thirds proportions, pulled dramatic cloud texture out of the sky with a graduated filter, anchored the foreground for three-plane depth, and sculpted azure blues & emerald greens.",
            composition = AiCompositionMeta("landscape", 0.52f, 0.58f, "none", 0.46f),
            crop = CropRect(true, 0.04f, 0.04f, 0.90f, 0.84f, "Horizon Thirds Framing", "Balances sky and landscape cleanly on thirds.", "ai"),
            darkroom = HumanDarkroomRecipe(
                linearMasks = listOf(
                    LinearMaskSpec(true, "Graduated Sky Filter", 0.5f, 0f, 0.5f, 0.48f, exposure = -18, contrast = 10, highlights = -20, warmth = 8, saturation = 10, dehaze = 22),
                    LinearMaskSpec(true, "Foreground Anchor", 0.5f, 1f, 0.5f, 0.78f, exposure = -10, contrast = 6, shadows = 6, warmth = 4, saturation = 4),
                ),
                radialMasks = listOf(
                    RadialMaskSpec(true, "Sunlit Detail", 0.44f, 0.64f, 0.34f, 0.22f, 0.72f, false, exposure = 8, shadows = 16, highlights = -4, warmth = 8, saturation = 6, clarity = 16),
                ),
                hsl = Hsl8Bands(
                    yellows = HslBandAdjustment(-6, 8, -6),
                    greens = HslBandAdjustment(10, -4, -12),
                    cyans = HslBandAdjustment(4, 10, -12),
                    blues = HslBandAdjustment(4, 16, -18),
                ),
                colorGrade = SplitToneGrade(true, 218f, 10, 54f, 14, 10),
            ),
            spotlight = SpotlightSpec(true, 0.52f, 0.56f, 0.42f, 0.32f, 8, 10, "Guides eye toward sunlit horizon."),
            depthOfField = DepthOfFieldSpec(enabled = false),
            controls = GooglePhotosControls(brightness = 4, contrast = 8, blackPoint = 6, whitePoint = 4, highlights = -8, shadows = 10, vignette = 4, saturation = 6, warmth = 6, blueTone = 10, pop = 10, dehaze = 12),
            appliedRules = listOf(
                AiAppliedRule("C1", "Geometry", "Optical Horizon Level", "Auto-leveled", "Straightens ocean or landscape horizon cleanly."),
                AiAppliedRule("C3", "Composition", "Horizon Thirds Framing", "Crop 90% × 84%", "Separates dramatic sky from foreground cleanly."),
                AiAppliedRule("T6", "Tone", "Graduated Sky Filter", "Sky -18 / Dehaze +22", "Pulls rich texture out of bright clouds."),
                AiAppliedRule("D4", "Depth", "3-Plane Depth Anchor", "Foreground anchor -10", "Grounds bottom edge while keeping landscape crisp."),
                AiAppliedRule("W3", "Color", "Azure & Emerald Harmony", "Blues -18 / Greens +10°", "Deepens sky & water while taming neon grass."),
                AiAppliedRule("S4", "Story", "Champagne & Slate Grade", "Split-tone 218° / 54°", "Subtle golden warmth against cool shadows."),
            ),
            model = "Darkroom Preview",
            isPreviewFallback = true,
        )
    }

    private fun stripMarkdownFences(raw: String): String {
        val t = raw.trim()
        if (!t.startsWith("```")) return t
        val firstNl = t.indexOf('\n')
        val body = if (firstNl >= 0) t.substring(firstNl + 1) else t.removePrefix("```")
        return body.removeSuffix("```").trim()
    }

    private fun clampF(v: Double?, lo: Float, hi: Float, fallback: Float): Float {
        if (v == null || !v.isFinite()) return fallback
        return v.toFloat().coerceIn(lo, hi)
    }

    private fun clampI(v: Double?, lo: Int, hi: Int, fallback: Int = 0): Int {
        if (v == null || !v.isFinite()) return fallback
        return v.toInt().coerceIn(lo, hi)
    }

    private fun round2(v: Float): Float = round(v * 100f) / 100f
    private fun round3(v: Float): Float = round(v * 1000f) / 1000f
}
