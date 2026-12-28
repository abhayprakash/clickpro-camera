/**
 * ClickPro AI Photo Director (Non-Generative · Gemini Helium)
 *
 * Sends a compact preview JPEG (<= 768px) to Google Gemini (Structured JSON Output)
 * to obtain a deterministic, non-generative editing recipe spanning ALL 5 photography pillars:
 *   1. Composition & Framing: Rule of Thirds, Looking Room / Lead Room, Horizon Thirds, Edge Clutter Crop
 *   2. Geometry: Horizon straighten + Architectural vertical/horizontal perspective (keystone)
 *   3. Depth & Focus: Optical shallow depth-of-field background softening + atmospheric dehaze
 *   4. Directional Lighting: Subject-anchored Dodge & Burn spotlight (figure-ground separation)
 *   5. Color & Tone: Look selection + Brilliance + 14 linear-light Lighting/Color controls + Hue Shift
 *
 * ZERO pixels are generated or synthesized by AI. Every pixel in the output comes strictly
 * from the original camera photo via deterministic math in `clickpro-engine.js`.
 */

import { DEFAULT_RULE_TOGGLES, LOOKS, STUDIO_RULE_TOGGLES, ZERO_CONTROLS } from "./clickpro-engine.js";

export const DEFAULT_GEMINI_MODEL = "gemini-helium";

export const SUPPORTED_GEMINI_MODELS = Object.freeze([
  { id: "gemini-helium", label: "Gemini Helium (Default · Fast · Free Tier)" },
  { id: "gemini-3.5-flash-lite", label: "Gemini 3.5 Flash-Lite (Fastest · Free Tier)" },
  { id: "gemini-4-neon", label: "Gemini 4 Neon (Frontier · Paid Tier)" },
  { id: "gemini-4-carbon", label: "Gemini 4 Carbon (Deepest · Paid Tier)" },
]);

const SYSTEM_INSTRUCTION = `You are ClickPro's AI Photo Director — an editorial Leica and National Geographic master photo editor directing a strictly NON-GENERATIVE, deterministic optical, geometric & color photography engine.

Your job is to inspect the photograph across ALL FIVE PILLARS of master photography — NOT just color — and return ONLY a bounded JSON editing recipe executed locally on the real pixels (ZERO AI-generated pixels):

PILLAR 1 — COMPOSITION & FRAMING (composition + crop):
- First locate the true visual hero / subject eyes in normalized coordinates (composition.subjectX, composition.subjectY in 0..1), detect gazeDirection ("left", "right", "center", or "none"), and detect horizonY (0..1 or -1 if no visible horizon).
- Actively evaluate and fix composition flaws with a decisive, tasteful crop (0.64 <= width <= 0.94, 0.64 <= height <= 0.94) whenever reframing visibly elevates the shot:
  1. Looking Room / Lead Room: If a person, animal, or moving subject looks or faces left/right, place them on the trailing third (x ≈ 0.33 if facing right, x ≈ 0.67 if facing left) so 60–67% open breathing room sits IN FRONT of their gaze.
  2. Rule of Thirds / Power Points: Move an awkwardly centered subject or eye line onto a 1/3 or 2/3 power line while keeping clean headroom (never slice off heads, chins, hands, or feet!).
  3. Horizon Thirds: If a horizon or coastline splits the image near 50/50 dead center, trim top or bottom so the horizon lands cleanly near the lower third (dramatic sky) or upper third (rich foreground).
  4. Edge Clutter Cleanup: Trim distracting partial poles, bright corner hotspots, trash bins, or half-cut border objects.
- Only set crop.enabled = false if the original framing ALREADY nails Rule of Thirds, Looking Room, and clean edges.

PILLAR 2 — OPTICAL GEOMETRY (controls.straightenDeg, verticalKeystone, horizontalKeystone):
- straightenDeg (-8..+8°): Level any tilted horizon, shoreline, floor, tabletop, or architectural horizontal.
- verticalKeystone (-20..+20): Correct converging vertical lines ("falling buildings", inward-leaning doorways/walls/columns when camera was tilted up → positive +5..+18; tilted down → negative). Use 0 for natural landscapes/portraits with no prominent architecture.
- horizontalKeystone (-18..+18): Gently square off walls/facades/tables photographed slightly off-angle.

PILLAR 3 — FIGURE-GROUND LIGHT SCULPTING (spotlight):
- Direct viewer attention with authentic darkroom Dodge & Burn anchored on the actual subject (spotlight.x, spotlight.y, radiusX, radiusY):
  - subjectLift (0..32): Gently brighten midtones on the hero subject / face / dish / focal landmark so the eye locks onto it immediately.
  - backgroundDim (0..32): Gently dim & quiet distracting outer background margins.
- Enable spotlight whenever a clear hero subject exists (portraits, food, street subjects, landmarks).

PILLAR 4 — OPTICAL DEPTH OF FIELD & ATMOSPHERIC DEPTH (depthOfField + controls.dehaze):
- depthOfField: For portraits, people, food, pets, or close-up subjects against cluttered backgrounds, enable optical background softening (blurStrength 18..36, focusX/focusY on subject, protectSkin=true for people) so the subject pops tack-sharp off a creamy, uncluttered background.
- IMPORTANT: Set depthOfField.enabled = false (blurStrength = 0) for wide landscapes, seascapes, skylines, and architectural shots that should stay crisp front-to-back!
- controls.dehaze (-10..+40): Cut atmospheric mist, veiling glare, or distant haze on outdoor/landscape/street shots to reveal layered depth.

PILLAR 5 — LINEAR-LIGHT TONE & TRUE COLOR (look, brilliance, controls):
ClickPro's deterministic linear-light OKLab/OKLCh base engine ALREADY runs first using your "look" (TRUE_BRIGHT | GOLDEN | CRISP) and "brilliance" (-0.35..+0.35). Keep color/exposure refinements tasteful and photographic (typically -22..+28; hueShiftDeg -8..+8° attenuated on skin). Do NOT rely solely on saturation — lead with Composition, Geometry, Light Direction, and Depth!

In appliedRules, list 3 to 6 concrete rules you ACTUALLY applied, tagging each with its accurate category ("Composition", "Geometry", "Depth", "Lighting", or "Color") and placing non-color rules first.`;

const RESPONSE_SCHEMA = {
  type: "OBJECT",
  properties: {
    look: {
      type: "STRING",
      enum: ["TRUE_BRIGHT", "GOLDEN", "CRISP"],
    },
    brilliance: { type: "NUMBER" },
    summary: { type: "STRING" },
    composition: {
      type: "OBJECT",
      properties: {
        sceneType: {
          type: "STRING",
          enum: ["portrait", "landscape", "street", "architecture", "food", "night", "general"],
        },
        subjectX: { type: "NUMBER" },
        subjectY: { type: "NUMBER" },
        gazeDirection: {
          type: "STRING",
          enum: ["left", "right", "center", "none"],
        },
        horizonY: { type: "NUMBER" },
      },
      required: ["sceneType", "subjectX", "subjectY", "gazeDirection", "horizonY"],
    },
    crop: {
      type: "OBJECT",
      properties: {
        enabled: { type: "BOOLEAN" },
        x: { type: "NUMBER" },
        y: { type: "NUMBER" },
        width: { type: "NUMBER" },
        height: { type: "NUMBER" },
        ruleApplied: { type: "STRING" },
        reason: { type: "STRING" },
      },
      required: ["enabled", "x", "y", "width", "height", "ruleApplied", "reason"],
    },
    spotlight: {
      type: "OBJECT",
      properties: {
        enabled: { type: "BOOLEAN" },
        x: { type: "NUMBER" },
        y: { type: "NUMBER" },
        radiusX: { type: "NUMBER" },
        radiusY: { type: "NUMBER" },
        subjectLift: { type: "INTEGER" },
        backgroundDim: { type: "INTEGER" },
        reason: { type: "STRING" },
      },
      required: ["enabled", "x", "y", "radiusX", "radiusY", "subjectLift", "backgroundDim", "reason"],
    },
    depthOfField: {
      type: "OBJECT",
      properties: {
        enabled: { type: "BOOLEAN" },
        focusX: { type: "NUMBER" },
        focusY: { type: "NUMBER" },
        radiusX: { type: "NUMBER" },
        radiusY: { type: "NUMBER" },
        blurStrength: { type: "INTEGER" },
        protectSkin: { type: "BOOLEAN" },
        reason: { type: "STRING" },
      },
      required: ["enabled", "focusX", "focusY", "radiusX", "radiusY", "blurStrength", "protectSkin", "reason"],
    },
    controls: {
      type: "OBJECT",
      properties: {
        brightness: { type: "INTEGER" },
        contrast: { type: "INTEGER" },
        blackPoint: { type: "INTEGER" },
        whitePoint: { type: "INTEGER" },
        highlights: { type: "INTEGER" },
        shadows: { type: "INTEGER" },
        vignette: { type: "INTEGER" },
        saturation: { type: "INTEGER" },
        warmth: { type: "INTEGER" },
        tint: { type: "INTEGER" },
        skinTone: { type: "INTEGER" },
        blueTone: { type: "INTEGER" },
        hueShiftDeg: { type: "NUMBER" },
        pop: { type: "INTEGER" },
        dehaze: { type: "INTEGER" },
        straightenDeg: { type: "NUMBER" },
        verticalKeystone: { type: "INTEGER" },
        horizontalKeystone: { type: "INTEGER" },
      },
      required: [
        "brightness",
        "contrast",
        "blackPoint",
        "whitePoint",
        "highlights",
        "shadows",
        "vignette",
        "saturation",
        "warmth",
        "tint",
        "skinTone",
        "blueTone",
        "hueShiftDeg",
        "pop",
        "dehaze",
        "straightenDeg",
        "verticalKeystone",
        "horizontalKeystone",
      ],
    },
    appliedRules: {
      type: "ARRAY",
      items: {
        type: "OBJECT",
        properties: {
          category: {
            type: "STRING",
            enum: ["Composition", "Geometry", "Depth", "Lighting", "Color"],
          },
          rule: { type: "STRING" },
          action: { type: "STRING" },
          reason: { type: "STRING" },
        },
        required: ["category", "rule", "action", "reason"],
      },
    },
  },
  required: ["look", "brilliance", "summary", "composition", "crop", "spotlight", "depthOfField", "controls", "appliedRules"],
};

function clampNum(v, lo, hi, fallback = 0) {
  const n = Number(v);
  if (!Number.isFinite(n)) return fallback;
  return n < lo ? lo : n > hi ? hi : n;
}

const VALID_CATEGORIES = new Set(["Composition", "Geometry", "Depth", "Lighting", "Color"]);
const VALID_GAZE = new Set(["left", "right", "center", "none"]);
const VALID_SCENES = new Set(["portrait", "landscape", "street", "architecture", "food", "night", "general"]);

/**
 * Strictly validates and bounds an AI-returned JSON recipe so no malformed or extreme
 * LLM output can ever corrupt, blow out, over-warp, or over-crop a user's real photo.
 */
export function sanitizeAiRecipe(raw) {
  const obj = raw && typeof raw === "object" ? raw : {};
  const look = typeof obj.look === "string" && LOOKS[obj.look] ? obj.look : "TRUE_BRIGHT";
  const brilliance = Math.round(clampNum(obj.brilliance, -0.45, 0.45, 0) * 100) / 100;

  const compIn = obj.composition && typeof obj.composition === "object" ? obj.composition : {};
  const composition = {
    sceneType: VALID_SCENES.has(compIn.sceneType) ? compIn.sceneType : "general",
    subjectX: Math.round(clampNum(compIn.subjectX, 0.08, 0.92, 0.5) * 1000) / 1000,
    subjectY: Math.round(clampNum(compIn.subjectY, 0.08, 0.92, 0.45) * 1000) / 1000,
    gazeDirection: VALID_GAZE.has(compIn.gazeDirection) ? compIn.gazeDirection : "none",
    horizonY:
      Number.isFinite(Number(compIn.horizonY)) && Number(compIn.horizonY) >= 0.05 && Number(compIn.horizonY) <= 0.95
        ? Math.round(Number(compIn.horizonY) * 1000) / 1000
        : -1,
  };

  const cIn = obj.controls && typeof obj.controls === "object" ? obj.controls : {};
  const delta = {
    ...ZERO_CONTROLS,
    brightness: Math.round(clampNum(cIn.brightness, -45, 45, 0)),
    contrast: Math.round(clampNum(cIn.contrast, -45, 45, 0)),
    blackPoint: Math.round(clampNum(cIn.blackPoint, -35, 35, 0)),
    whitePoint: Math.round(clampNum(cIn.whitePoint, -35, 35, 0)),
    highlights: Math.round(clampNum(cIn.highlights, -45, 45, 0)),
    shadows: Math.round(clampNum(cIn.shadows, -45, 45, 0)),
    vignette: Math.round(clampNum(cIn.vignette, 0, 45, 0)),
    saturation: Math.round(clampNum(cIn.saturation, -45, 45, 0)),
    warmth: Math.round(clampNum(cIn.warmth, -45, 45, 0)),
    tint: Math.round(clampNum(cIn.tint, -30, 30, 0)),
    skinTone: Math.round(clampNum(cIn.skinTone, -35, 40, 0)),
    blueTone: Math.round(clampNum(cIn.blueTone, -35, 45, 0)),
    hueShiftDeg: Math.round(clampNum(cIn.hueShiftDeg, -12, 12, 0) * 10) / 10,
    pop: Math.round(clampNum(cIn.pop, 0, 45, 0)),
    dehaze: Math.round(clampNum(cIn.dehaze, -15, 45, 0)),
    straightenDeg: Math.round(clampNum(cIn.straightenDeg, -8, 8, 0) * 10) / 10,
    verticalKeystone: Math.round(clampNum(cIn.verticalKeystone, -20, 20, 0)),
    horizontalKeystone: Math.round(clampNum(cIn.horizontalKeystone, -18, 18, 0)),
  };

  // Validate normalized semantic crop box (enforce >= 55% frame preservation)
  const rawCrop = obj.crop && typeof obj.crop === "object" ? obj.crop : {};
  let cropEnabled = Boolean(rawCrop.enabled);
  let cw = clampNum(rawCrop.width, 0.55, 1.0, 1.0);
  let ch = clampNum(rawCrop.height, 0.55, 1.0, 1.0);
  let cx = clampNum(rawCrop.x, 0.0, 1.0 - cw, 0.0);
  let cy = clampNum(rawCrop.y, 0.0, 1.0 - ch, 0.0);

  if (cw >= 0.985 && ch >= 0.985) {
    cropEnabled = false;
    cx = 0;
    cy = 0;
    cw = 1;
    ch = 1;
  }

  const crop = {
    enabled: cropEnabled,
    x: Math.round(cx * 1000) / 1000,
    y: Math.round(cy * 1000) / 1000,
    width: Math.round(cw * 1000) / 1000,
    height: Math.round(ch * 1000) / 1000,
    ruleApplied: String(rawCrop.ruleApplied || (cropEnabled ? "Composition Crop" : "Framing Preserved")).slice(0, 60),
    reason: String(rawCrop.reason || "").slice(0, 220),
  };

  // Validate Subject Spotlight (Directional Dodge & Burn)
  const rawSpot = obj.spotlight && typeof obj.spotlight === "object" ? obj.spotlight : {};
  const spotLift = Math.round(clampNum(rawSpot.subjectLift, 0, 35, 0));
  const spotDim = Math.round(clampNum(rawSpot.backgroundDim, 0, 38, 0));
  const spotEnabled = Boolean(rawSpot.enabled) && (spotLift >= 2 || spotDim >= 2);
  const spotlight = {
    enabled: spotEnabled,
    x: Math.round(clampNum(rawSpot.x, 0.12, 0.88, composition.subjectX) * 1000) / 1000,
    y: Math.round(clampNum(rawSpot.y, 0.12, 0.88, composition.subjectY) * 1000) / 1000,
    radiusX: Math.round(clampNum(rawSpot.radiusX, 0.16, 0.55, 0.28) * 1000) / 1000,
    radiusY: Math.round(clampNum(rawSpot.radiusY, 0.16, 0.58, 0.34) * 1000) / 1000,
    subjectLift: spotEnabled ? spotLift : 0,
    backgroundDim: spotEnabled ? spotDim : 0,
    reason: String(rawSpot.reason || "").slice(0, 220),
  };

  // Validate Optical Shallow Depth of Field
  const rawDof = obj.depthOfField && typeof obj.depthOfField === "object" ? obj.depthOfField : {};
  const dofBlur = Math.round(clampNum(rawDof.blurStrength, 0, 45, 0));
  const dofEnabled = Boolean(rawDof.enabled) && dofBlur >= 4;
  const depthOfField = {
    enabled: dofEnabled,
    focusX: Math.round(clampNum(rawDof.focusX, 0.12, 0.88, composition.subjectX) * 1000) / 1000,
    focusY: Math.round(clampNum(rawDof.focusY, 0.12, 0.88, composition.subjectY) * 1000) / 1000,
    radiusX: Math.round(clampNum(rawDof.radiusX, 0.14, 0.50, 0.25) * 1000) / 1000,
    radiusY: Math.round(clampNum(rawDof.radiusY, 0.16, 0.55, 0.34) * 1000) / 1000,
    blurStrength: dofEnabled ? dofBlur : 0,
    protectSkin: rawDof.protectSkin !== undefined ? Boolean(rawDof.protectSkin) : composition.sceneType === "portrait",
    reason: String(rawDof.reason || "").slice(0, 220),
  };

  const appliedRules = Array.isArray(obj.appliedRules)
    ? obj.appliedRules
        .filter((item) => item && typeof item === "object")
        .slice(0, 8)
        .map((item) => ({
          category: VALID_CATEGORIES.has(item.category) ? item.category : "Color",
          rule: String(item.rule || "Adjustment").slice(0, 60),
          action: String(item.action || "").slice(0, 100),
          reason: String(item.reason || "").slice(0, 220),
        }))
    : [];

  return {
    look,
    brilliance,
    ruleToggles: { ...STUDIO_RULE_TOGGLES, m8AutoCompose: false, m9Perspective: false, m10DepthFocus: false },
    composition,
    delta,
    crop,
    spotlight,
    depthOfField,
    summary: String(
      obj.summary || "Applied non-generative composition, geometry, lighting direction, depth, and optical color refinements."
    ).slice(0, 420),
    appliedRules,
  };
}

/**
 * Calls the Google Gemini REST API directly from the extension with a compact base64 JPEG
 * and returns a sanitized, non-generative 5-pillar photography editing recipe.
 */
export async function requestAiPhotoRecipe({
  apiKey,
  model = DEFAULT_GEMINI_MODEL,
  jpegBase64,
  sceneSummary = null,
  imageWidth = 0,
  imageHeight = 0,
  fetchImpl = globalThis.fetch,
}) {
  const cleanKey = (apiKey || "").trim();
  if (!cleanKey) {
    throw new Error("Enter your Gemini API key in the AI Director tab to analyze photos.");
  }
  if (!jpegBase64) {
    throw new Error("No photo data available to analyze.");
  }

  const telemetryHint = sceneSummary
    ? `Measured scene stats (${imageWidth}x${imageHeight}): subject=(${sceneSummary.subject_x}, ${sceneSummary.subject_y}, conf=${sceneSummary.subject_confidence}), gaze_bias_x=${sceneSummary.gaze_bias_x}, edge_clutter=${sceneSummary.edge_clutter}, detected_horizon=${sceneSummary.detected_horizon_deg} deg (y=${sceneSummary.horizon_y}), detected_keystone_v=${sceneSummary.detected_keystone_v}, p1_L=${sceneSummary.p1_L}, p50_L=${sceneSummary.p50_L}, p99_L=${sceneSummary.p99_L}, CCT=${sceneSummary.cct_kelvin}K, night=${Math.round((sceneSummary.night_weight || 0) * 100)}%, skin=${((sceneSummary.skin_coverage || 0) * 100).toFixed(1)}%.`
    : `Photo dimensions: ${imageWidth}x${imageHeight}.`;

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;

  const payload = {
    systemInstruction: {
      parts: [{ text: SYSTEM_INSTRUCTION }],
    },
    contents: [
      {
        role: "user",
        parts: [
          {
            text: `Analyze this photograph across all 5 non-generative photography pillars (Composition/Rule-of-Thirds/Looking-Room crop, Optical Geometry/Horizon/Keystone, Subject Spotlight Dodge & Burn, Optical Shallow Depth-of-Field, and Linear-Light Tone & Color) and return the optimal JSON editing recipe. ${telemetryHint}`,
          },
          {
            inlineData: {
              mimeType: "image/jpeg",
              data: jpegBase64,
            },
          },
        ],
      },
    ],
    generationConfig: {
      thinkingConfig: {
        thinkingLevel: "LOW",
      },
      responseMimeType: "application/json",
      responseSchema: RESPONSE_SCHEMA,
    },
  };

  const t0 = performance.now();
  const resp = await fetchImpl(endpoint, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-goog-api-key": cleanKey,
    },
    body: JSON.stringify(payload),
  });

  if (!resp.ok) {
    let detail = `HTTP ${resp.status}`;
    try {
      const errJson = await resp.json();
      if (errJson?.error?.message) detail = errJson.error.message;
    } catch (_) {
      // Keep status text
    }
    const hint =
      resp.status === 401
        ? " (Tip: brand-new AI Studio auth keys can take up to 1 minute to activate — wait 60s and retry.)"
        : "";
    throw new Error(`Gemini API error: ${detail}${hint}`);
  }

  const data = await resp.json();
  const parts = data?.candidates?.[0]?.content?.parts || [];
  const textPart =
    parts.find((p) => typeof p?.text === "string" && !p.thought) ||
    parts.find((p) => typeof p?.text === "string");
  const text = textPart?.text;
  if (!text) {
    throw new Error("Gemini returned an empty response. Please try again.");
  }

  let parsed;
  try {
    parsed = JSON.parse(text);
  } catch (err) {
    throw new Error(`Could not parse AI recipe JSON: ${err.message}`);
  }

  const sanitized = sanitizeAiRecipe(parsed);
  return {
    ...sanitized,
    model,
    aiElapsedMs: Math.round(performance.now() - t0),
    rawJson: parsed,
  };
}
