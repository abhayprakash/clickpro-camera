/**
 * ClickPro AI Photo Director (Non-Generative)
 *
 * Sends a compact preview JPEG (<= 768px) to Google Gemini (Structured JSON Output)
 * to obtain a deterministic, non-generative editing recipe:
 *   - Semantic photography crop (Rule of Thirds, Looking Room, edge cleanup)
 *   - Horizon straighten angle
 *   - Look selection + Brilliance + 14 linear-light Lighting/Color/Detail controls + Hue Shift
 *   - Plain-English photographer critique explaining each rule applied
 *
 * ZERO pixels are generated or synthesized by AI. Every pixel in the output comes strictly
 * from the original camera photo via deterministic math in `clickpro-engine.js`.
 */

import { DEFAULT_RULE_TOGGLES, LOOKS, ZERO_CONTROLS } from "./clickpro-engine.js";

export const DEFAULT_GEMINI_MODEL = "gemini-helium";

export const SUPPORTED_GEMINI_MODELS = Object.freeze([
  { id: "gemini-helium", label: "Gemini Helium (Default · Fast · Free Tier)" },
  { id: "gemini-3.5-flash-lite", label: "Gemini 3.5 Flash-Lite (Fastest · Free Tier)" },
  { id: "gemini-4-neon", label: "Gemini 4 Neon (Frontier · Paid Tier)" },
  { id: "gemini-4-carbon", label: "Gemini 4 Carbon (Deepest · Paid Tier)" },
]);

const SYSTEM_INSTRUCTION = `You are ClickPro's AI Photo Director — an editorial Leica and National Geographic master photo editor directing a strictly NON-GENERATIVE, deterministic optical color & framing engine.

Your job is to inspect the photo and return ONLY a bounded JSON editing recipe that makes the photo look bright, natural, vivid, and timeless — killing the muddy grey smartphone HDR veil WITHOUT ever inventing, hallucinating, or painting pixels.

IMPORTANT PIPELINE CONTEXT:
ClickPro's deterministic 7-rule linear-light OKLab/OKLCh engine ALREADY runs first using the "look" and "brilliance" you pick:
- TRUE_BRIGHT: clean natural daylight, balanced contrast, vivid true color
- GOLDEN: warm golden-hour highlights & gentle glow
- CRISP: punchier contrast & sharper texture detail for architecture, street, and landscapes

Your "controls" values are REFINEMENTS layered cleanly in linear light on top of that base Look (0 = keep ClickPro's automatic base result unchanged). Keep refinements tasteful and photographic — never cartoon-saturated or blown out:
- brightness, contrast, shadows, highlights, warmth, saturation: usually between -25 and +30
- blackPoint, whitePoint, tint, skinTone, blueTone: usually between -20 and +25
- vignette, pop: 0 to 30
- hueShiftDeg: -10 to +10 degrees (global OKLab hue polish attenuated on skin — e.g. +3 to +6 for lush emerald foliage or subtle golden shift; 0 if colors are already accurate)
- straightenDeg: -6 to +6 degrees ONLY if the photo visibly tilts and needs extra leveling

SEMANTIC CROP RULES (crop):
Only set crop.enabled = true when cropping genuinely improves composition under classic photography rules:
1. Looking Room / Lead Room: leave more open space in front of a person's/subject's gaze or direction of motion.
2. Rule of Thirds: move an awkwardly centered or edge-crowded subject closer to a 1/3 power line.
3. Edge Clutter Cleanup: trim distracting partial poles, trash bins, bright corner distractions, or half-cut objects at the borders.
4. Preserve at least 68% of the original width and 68% of the original height (0.68 <= width <= 1.0, 0.68 <= height <= 1.0, and x + width <= 1.0, y + height <= 1.0). Never slice off heads, hands, or feet. If framing is already strong, set crop.enabled = false with x=0, y=0, width=1, height=1.`;

const RESPONSE_SCHEMA = {
  type: "OBJECT",
  properties: {
    look: {
      type: "STRING",
      enum: ["TRUE_BRIGHT", "GOLDEN", "CRISP"],
    },
    brilliance: { type: "NUMBER" },
    summary: { type: "STRING" },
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
        straightenDeg: { type: "NUMBER" },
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
        "straightenDeg",
      ],
    },
    appliedRules: {
      type: "ARRAY",
      items: {
        type: "OBJECT",
        properties: {
          rule: { type: "STRING" },
          action: { type: "STRING" },
          reason: { type: "STRING" },
        },
        required: ["rule", "action", "reason"],
      },
    },
  },
  required: ["look", "brilliance", "summary", "crop", "controls", "appliedRules"],
};

function clampNum(v, lo, hi, fallback = 0) {
  const n = Number(v);
  if (!Number.isFinite(n)) return fallback;
  return n < lo ? lo : n > hi ? hi : n;
}

/**
 * Strictly validates and bounds an AI-returned JSON recipe so no malformed or extreme
 * LLM output can ever corrupt, blow out, or over-crop a user's real photo.
 */
export function sanitizeAiRecipe(raw) {
  const obj = raw && typeof raw === "object" ? raw : {};
  const look = typeof obj.look === "string" && LOOKS[obj.look] ? obj.look : "TRUE_BRIGHT";
  const brilliance = Math.round(clampNum(obj.brilliance, -0.45, 0.45, 0) * 100) / 100;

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
    straightenDeg: Math.round(clampNum(cIn.straightenDeg, -8, 8, 0) * 10) / 10,
  };

  // Validate normalized semantic crop box (enforce >= 55% frame preservation)
  const rawCrop = obj.crop && typeof obj.crop === "object" ? obj.crop : {};
  let cropEnabled = Boolean(rawCrop.enabled);
  let cw = clampNum(rawCrop.width, 0.55, 1.0, 1.0);
  let ch = clampNum(rawCrop.height, 0.55, 1.0, 1.0);
  let cx = clampNum(rawCrop.x, 0.0, 1.0 - cw, 0.0);
  let cy = clampNum(rawCrop.y, 0.0, 1.0 - ch, 0.0);

  // If crop barely trims anything (< 2% on both axes), disable it cleanly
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

  const appliedRules = Array.isArray(obj.appliedRules)
    ? obj.appliedRules
        .filter((item) => item && typeof item === "object")
        .slice(0, 8)
        .map((item) => ({
          rule: String(item.rule || "Adjustment").slice(0, 60),
          action: String(item.action || "").slice(0, 100),
          reason: String(item.reason || "").slice(0, 220),
        }))
    : [];

  return {
    look,
    brilliance,
    ruleToggles: { ...DEFAULT_RULE_TOGGLES },
    delta,
    crop,
    summary: String(obj.summary || "Applied non-generative optical lighting, color, and composition refinements.").slice(0, 400),
    appliedRules,
  };
}

/**
 * Calls the Google Gemini REST API directly from the extension with a compact base64 JPEG
 * and returns a sanitized, non-generative editing recipe.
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
    ? `Measured linear-light scene stats (${imageWidth}x${imageHeight}): black floor p1_L=${sceneSummary.p1_L}, midtone p50_L=${sceneSummary.p50_L}, highlight p99_L=${sceneSummary.p99_L}, CCT=${sceneSummary.cct_kelvin}K, Duv=${sceneSummary.duv}, night=${Math.round((sceneSummary.night_weight || 0) * 100)}%, skin=${((sceneSummary.skin_coverage || 0) * 100).toFixed(1)}%, detected horizon=${sceneSummary.detected_horizon_deg} deg.`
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
            text: `Analyze this photograph and return the optimal NON-GENERATIVE optical editing recipe (Look, brilliance, subtle color/hue/lighting refinements, and optional Rule-of-Thirds / Looking Room / edge-clutter crop). ${telemetryHint}`,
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
