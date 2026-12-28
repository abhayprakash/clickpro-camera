/**
 * ClickPro AI Photo Director — Human Darkroom Master (Non-Generative · Gemini Helium)
 *
 * Sends a compact preview JPEG (<= 768px) to Google Gemini (Structured JSON Output)
 * so Gemini edits the photo the way a master human Lightroom / Darkroom retoucher would:
 *   1. Composition & Geometry: Rule of Thirds / Looking Room / Horizon Thirds / Edge Cleanup crop,
 *      horizon leveling, and architectural vertical/horizontal perspective straightening
 *   2. Selective Local Masks (Darkroom Dodge & Burn):
 *      - Up to 2 feathered Linear Gradient ND Filters (sky cloud recovery, foreground grounding, side light)
 *      - Up to 3 feathered Radial Brushes (face bounce-light catchlight, sun rim spill, distraction burn)
 *   3. 8-Channel Per-Color HSL Sculptor: independent Hue/Sat/Lum for reds, oranges (skin-safe),
 *      yellows, greens (lush foliage), cyans, blues (deep skies), purples, magentas
 *   4. 3-Way OKLab Split-Tone Color Grading: subtle shadow/highlight filmic separation
 *   5. Optical Depth of Field & Atmospheric Depth: natural shallow DoF for portraits/close-ups, dehaze
 *
 * ZERO pixels are generated, painted, or hallucinated by AI. Every single pixel comes strictly
 * from the original photograph via smooth deterministic math in `clickpro-engine.js`.
 */

import { HSL_BANDS, LOOKS, STUDIO_RULE_TOGGLES, ZERO_CONTROLS } from "./clickpro-engine.js";

export const DEFAULT_GEMINI_MODEL = "gemini-helium";

export const SUPPORTED_GEMINI_MODELS = Object.freeze([
  { id: "gemini-helium", label: "Gemini Helium (Default · Fast · Free Tier)" },
  { id: "gemini-3.5-flash-lite", label: "Gemini 3.5 Flash-Lite (Fastest · Free Tier)" },
  { id: "gemini-4-neon", label: "Gemini 4 Neon (Frontier · Paid Tier)" },
  { id: "gemini-4-carbon", label: "Gemini 4 Carbon (Deepest · Paid Tier)" },
]);

const SYSTEM_INSTRUCTION = `You are ClickPro's Master Human Photo Editor — a world-class Leica, Magnum, and National Geographic darkroom & Adobe Lightroom retoucher directing a strictly NON-GENERATIVE optical darkroom engine.

YOUR SACRED PHILOSOPHY — MAGICAL YET 100% ORIGINAL:
- NEVER destroy the authenticity, natural light, or emotional truth of the photograph.
- NEVER over-cook saturation, turn skin plastic/orange, fake daytime out of an overcast café, or make it look like an "AI filter".
- Make the viewer gasp "wow, how did my camera capture this moment so beautifully?" while every single face, texture, building, and cloud stays 100% genuine.
- Think like a real human retoucher opening this RAW photo in Lightroom Classic: instead of cranking global sliders, you sculpt light locally with feathered masks, harmonize individual color families with HSL, add a whisper of timeless split-tone depth, and refine framing & geometry.

STEP 1 — READ THE SOUL & LIGHT OF THE PHOTO (composition + summary):
- Locate the primary visual hero / eyes (subjectX, subjectY in 0..1), detect gazeDirection ("left"|"right"|"center"|"none"), detect horizonY (0..1 or -1), and identify sceneType.
- Write "summary" in concise, warm, first-person human editor notes (2 sentences max) explaining the editorial vision you chose for this specific photo.

STEP 2 — COMPOSITION & GEOMETRY (crop + straightenDeg + verticalKeystone + horizontalKeystone):
- Evaluate Rule of Thirds, Looking Room / Lead Room (leave ~60-67% open space in front of a subject's gaze/direction of motion), Horizon Thirds (avoid 50/50 split horizons), Headroom, and Edge Clutter.
- Apply a tasteful crop (0.66 <= width <= 0.94, 0.66 <= height <= 0.94) whenever reframing genuinely strengthens the visual story. NEVER slice off heads, hair tops, hands, or feet.
- Level tilted horizons/tables (straightenDeg -7..+7°). Straighten inward-leaning buildings/walls/doorways (verticalKeystone +5..+18; 0 when no prominent architecture).

STEP 3 — SELECTIVE LOCAL LIGHTROOM MASKS (darkroom.linearMasks + darkroom.radialMasks):
THIS IS WHERE HUMAN MAGIC HAPPENS! Paint real, softly feathered darkroom masks instead of blunt global sliders:
- linearMasks (0 to 2 Graduated ND Filters; startX/Y = 100% strength edge, endX/Y = 0% feathered fade):
  * Overbright/flat sky? Drop a Graduated ND Sky Filter from top (0.5, 0.0) fading near the horizon (0.5, 0.42) with exposure -12..-24, highlights -18, dehaze +14..+24, warmth +4..+10 or saturation +8 -> recovers dramatic 3D clouds & rich sky without darkening faces below!
  * Distracting bright pavement/bottom edge? Ground it from bottom (0.5, 1.0) to (0.5, 0.72) with exposure -10..-18 so the eye rises cleanly to the subject!
  * Directional window/sunlight? Enhance the existing natural light direction softly (exposure +6..+12, warmth +8..+14).
- radialMasks (1 to 3 Local Dodge/Burn/Light Brushes):
  * Face / Hero Catchlight Brush right on the subject (exposure +5..+12, shadows +8..+14, highlights -8..-14 on bright/fair faces, clarity +6..+14, subtle warmth +2..+5) -> looks like a soft bounce reflector illuminated their expression naturally without ever blowing out cheek/forehead highlights!
  * Distraction Burn Brush on a bright background wall, harsh corner sign, or cluttered edge (exposure -12..-24, saturation -12..-22) -> quiets visual noise effortlessly!
  * Focal Texture / Golden Rim Brush on sunlit water, lanterns, food sheen, or architectural centerpiece!

STEP 4 — 8-CHANNEL PER-COLOR HSL SCULPTOR (darkroom.hsl):
Sculpt individual color families with human taste (leave unused bands at 0):
- greens / yellows: tame harsh radioactive smartphone foliage into lush Leica emerald/olive (greens hue +6..+14, lum -8..-18, sat -6..+8).
- blues / cyans: deepen pale washed-out skies & oceans (blues lum -10..-24, sat +8..+18, hue +2..+6).
- oranges (SKIN RANGE): keep skin luminous and healthy (hue strictly -3..+3, sat -4..+6, lum +0..+6; keep lum <= 3 on fair/sunlit faces to preserve skin texture).
- reds / purples / magentas: polish terracotta, florals, twilight, sunset glow cleanly.

STEP 5 — SUBTLE FILM SPLIT-TONE COLOR GRADE (darkroom.colorGrade):
Add delicate 3D tonal depth like Kodak Portra / Leica M11 (keep strengths restrained 6..18 so it feels invisible yet unmistakable):
- e.g. cool slate-indigo shadows (shadowsHueDeg ~215..245, shadowsStrength 7..14) + warm champagne/sunlit highlights (highlightsHueDeg ~52..72, highlightsStrength 8..16), or warm espresso shadows for cozy indoor portraits.

STEP 6 — OPTICAL DEPTH & RESTRAINED GLOBAL FINISH (depthOfField + spotlight + look + controls):
- depthOfField: Enable subtle natural lens background softening (blurStrength 16..32, protectSkin=true for people) ONLY for portraits, food, pets, and close subjects with busy backgrounds. Set enabled=false (blurStrength=0) for landscapes, architecture, and wide street scenes!
- spotlight: Gentle figure-ground reinforcement (backgroundDim 8..20). CRITICAL — NEVER DOUBLE-STACK BRIGHTNESS: when you already placed a positive Radial Dodge brush on the face/hero, keep spotlight.subjectLift <= 5 and global controls.brightness <= 4 (with controls.highlights -8..-14) so skin highlights stay creamy and textured!
- Keep global controls (brightness, contrast, saturation, warmth) restrained (-16..+18) since your local masks and HSL are doing the precision human sculpting!

In appliedRules, list 4 to 6 concrete edits in human-friendly photography language, tagged with accurate category ("Composition", "Geometry", "Lighting", "Depth", or "Color") with non-color and local darkroom steps first.`;

const HSL_BAND_SCHEMA = {
  type: "OBJECT",
  properties: {
    hue: { type: "INTEGER" },
    sat: { type: "INTEGER" },
    lum: { type: "INTEGER" },
  },
  required: ["hue", "sat", "lum"],
};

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
    darkroom: {
      type: "OBJECT",
      properties: {
        linearMasks: {
          type: "ARRAY",
          items: {
            type: "OBJECT",
            properties: {
              enabled: { type: "BOOLEAN" },
              label: { type: "STRING" },
              startX: { type: "NUMBER" },
              startY: { type: "NUMBER" },
              endX: { type: "NUMBER" },
              endY: { type: "NUMBER" },
              exposure: { type: "INTEGER" },
              contrast: { type: "INTEGER" },
              highlights: { type: "INTEGER" },
              shadows: { type: "INTEGER" },
              warmth: { type: "INTEGER" },
              saturation: { type: "INTEGER" },
              dehaze: { type: "INTEGER" },
            },
            required: [
              "enabled",
              "label",
              "startX",
              "startY",
              "endX",
              "endY",
              "exposure",
              "contrast",
              "highlights",
              "shadows",
              "warmth",
              "saturation",
              "dehaze",
            ],
          },
        },
        radialMasks: {
          type: "ARRAY",
          items: {
            type: "OBJECT",
            properties: {
              enabled: { type: "BOOLEAN" },
              label: { type: "STRING" },
              x: { type: "NUMBER" },
              y: { type: "NUMBER" },
              radiusX: { type: "NUMBER" },
              radiusY: { type: "NUMBER" },
              feather: { type: "NUMBER" },
              invert: { type: "BOOLEAN" },
              exposure: { type: "INTEGER" },
              shadows: { type: "INTEGER" },
              highlights: { type: "INTEGER" },
              warmth: { type: "INTEGER" },
              saturation: { type: "INTEGER" },
              clarity: { type: "INTEGER" },
            },
            required: [
              "enabled",
              "label",
              "x",
              "y",
              "radiusX",
              "radiusY",
              "feather",
              "invert",
              "exposure",
              "shadows",
              "highlights",
              "warmth",
              "saturation",
              "clarity",
            ],
          },
        },
        hsl: {
          type: "OBJECT",
          properties: {
            reds: HSL_BAND_SCHEMA,
            oranges: HSL_BAND_SCHEMA,
            yellows: HSL_BAND_SCHEMA,
            greens: HSL_BAND_SCHEMA,
            cyans: HSL_BAND_SCHEMA,
            blues: HSL_BAND_SCHEMA,
            purples: HSL_BAND_SCHEMA,
            magentas: HSL_BAND_SCHEMA,
          },
          required: ["reds", "oranges", "yellows", "greens", "cyans", "blues", "purples", "magentas"],
        },
        colorGrade: {
          type: "OBJECT",
          properties: {
            enabled: { type: "BOOLEAN" },
            shadowsHueDeg: { type: "INTEGER" },
            shadowsStrength: { type: "INTEGER" },
            highlightsHueDeg: { type: "INTEGER" },
            highlightsStrength: { type: "INTEGER" },
            balance: { type: "INTEGER" },
          },
          required: [
            "enabled",
            "shadowsHueDeg",
            "shadowsStrength",
            "highlightsHueDeg",
            "highlightsStrength",
            "balance",
          ],
        },
      },
      required: ["linearMasks", "radialMasks", "hsl", "colorGrade"],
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
  required: [
    "look",
    "brilliance",
    "summary",
    "composition",
    "crop",
    "darkroom",
    "spotlight",
    "depthOfField",
    "controls",
    "appliedRules",
  ],
};

function clampNum(v, lo, hi, fallback = 0) {
  const n = Number(v);
  if (!Number.isFinite(n)) return fallback;
  return n < lo ? lo : n > hi ? hi : n;
}

const VALID_CATEGORIES = new Set(["Composition", "Geometry", "Depth", "Lighting", "Color"]);
const VALID_GAZE = new Set(["left", "right", "center", "none"]);
const VALID_SCENES = new Set(["portrait", "landscape", "street", "architecture", "food", "night", "general"]);

function sanitizeDarkroom(rawDarkroom) {
  const dr = rawDarkroom && typeof rawDarkroom === "object" ? rawDarkroom : {};

  const linearMasks = Array.isArray(dr.linearMasks)
    ? dr.linearMasks
        .filter((m) => m && typeof m === "object" && m.enabled)
        .slice(0, 2)
        .map((m) => ({
          enabled: true,
          label: String(m.label || "Graduated Filter").slice(0, 48),
          startX: Math.round(clampNum(m.startX, -0.1, 1.1, 0.5) * 1000) / 1000,
          startY: Math.round(clampNum(m.startY, -0.1, 1.1, 0.0) * 1000) / 1000,
          endX: Math.round(clampNum(m.endX, -0.1, 1.1, 0.5) * 1000) / 1000,
          endY: Math.round(clampNum(m.endY, -0.1, 1.1, 0.45) * 1000) / 1000,
          exposure: Math.round(clampNum(m.exposure, -35, 30, 0)),
          contrast: Math.round(clampNum(m.contrast, -25, 25, 0)),
          highlights: Math.round(clampNum(m.highlights, -30, 25, 0)),
          shadows: Math.round(clampNum(m.shadows, -25, 30, 0)),
          warmth: Math.round(clampNum(m.warmth, -25, 25, 0)),
          saturation: Math.round(clampNum(m.saturation, -30, 25, 0)),
          dehaze: Math.round(clampNum(m.dehaze, -10, 35, 0)),
        }))
    : [];

  const radialMasks = Array.isArray(dr.radialMasks)
    ? dr.radialMasks
        .filter((m) => m && typeof m === "object" && m.enabled)
        .slice(0, 3)
        .map((m) => ({
          enabled: true,
          label: String(m.label || "Local Light Brush").slice(0, 48),
          x: Math.round(clampNum(m.x, 0.04, 0.96, 0.5) * 1000) / 1000,
          y: Math.round(clampNum(m.y, 0.04, 0.96, 0.45) * 1000) / 1000,
          radiusX: Math.round(clampNum(m.radiusX, 0.10, 0.65, 0.24) * 1000) / 1000,
          radiusY: Math.round(clampNum(m.radiusY, 0.10, 0.65, 0.28) * 1000) / 1000,
          feather: Math.round(clampNum(m.feather, 0.30, 1.0, 0.68) * 100) / 100,
          invert: Boolean(m.invert),
          exposure: Math.round(clampNum(m.exposure, -32, 32, 0)),
          shadows: Math.round(clampNum(m.shadows, -20, 30, 0)),
          highlights: Math.round(clampNum(m.highlights, -25, 20, 0)),
          warmth: Math.round(clampNum(m.warmth, -22, 25, 0)),
          saturation: Math.round(clampNum(m.saturation, -30, 24, 0)),
          clarity: Math.round(clampNum(m.clarity, -15, 28, 0)),
        }))
    : [];

  const hslIn = dr.hsl && typeof dr.hsl === "object" ? dr.hsl : {};
  const hsl = {};
  for (const band of HSL_BANDS) {
    const b = hslIn[band.key] && typeof hslIn[band.key] === "object" ? hslIn[band.key] : {};
    hsl[band.key] = {
      hue: Math.round(clampNum(b.hue, -band.maxHue, band.maxHue, 0)),
      sat: Math.round(clampNum(b.sat, -band.maxSat, band.maxSat, 0)),
      lum: Math.round(clampNum(b.lum, -band.maxLum, band.maxLum, 0)),
    };
  }

  const cgIn = dr.colorGrade && typeof dr.colorGrade === "object" ? dr.colorGrade : {};
  const shStr = Math.round(clampNum(cgIn.shadowsStrength, 0, 24, 0));
  const hiStr = Math.round(clampNum(cgIn.highlightsStrength, 0, 24, 0));
  const cgEnabled = Boolean(cgIn.enabled) && (shStr >= 2 || hiStr >= 2);
  const colorGrade = {
    enabled: cgEnabled,
    shadowsHueDeg: Math.round(((clampNum(cgIn.shadowsHueDeg, 0, 360, 225) % 360) + 360) % 360),
    shadowsStrength: cgEnabled ? shStr : 0,
    highlightsHueDeg: Math.round(((clampNum(cgIn.highlightsHueDeg, 0, 360, 58) % 360) + 360) % 360),
    highlightsStrength: cgEnabled ? hiStr : 0,
    balance: Math.round(clampNum(cgIn.balance, -50, 50, 0)),
  };

  return { linearMasks, radialMasks, hsl, colorGrade };
}

/**
 * Strictly validates and bounds a Human Darkroom AI recipe so no extreme or malformed
 * LLM output can ever corrupt, over-cook, over-warp, or over-crop a user's real photo.
 */
export function sanitizeAiRecipe(raw) {
  const obj = raw && typeof raw === "object" ? raw : {};
  const look = typeof obj.look === "string" && LOOKS[obj.look] ? obj.look : "TRUE_BRIGHT";
  const brilliance = Math.round(clampNum(obj.brilliance, -0.40, 0.40, 0) * 100) / 100;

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
    brightness: Math.round(clampNum(cIn.brightness, -40, 40, 0)),
    contrast: Math.round(clampNum(cIn.contrast, -40, 40, 0)),
    blackPoint: Math.round(clampNum(cIn.blackPoint, -32, 32, 0)),
    whitePoint: Math.round(clampNum(cIn.whitePoint, -32, 32, 0)),
    highlights: Math.round(clampNum(cIn.highlights, -40, 40, 0)),
    shadows: Math.round(clampNum(cIn.shadows, -40, 40, 0)),
    vignette: Math.round(clampNum(cIn.vignette, 0, 40, 0)),
    saturation: Math.round(clampNum(cIn.saturation, -40, 40, 0)),
    warmth: Math.round(clampNum(cIn.warmth, -40, 40, 0)),
    tint: Math.round(clampNum(cIn.tint, -28, 28, 0)),
    skinTone: Math.round(clampNum(cIn.skinTone, -30, 35, 0)),
    blueTone: Math.round(clampNum(cIn.blueTone, -32, 40, 0)),
    hueShiftDeg: Math.round(clampNum(cIn.hueShiftDeg, -10, 10, 0) * 10) / 10,
    pop: Math.round(clampNum(cIn.pop, 0, 40, 0)),
    dehaze: Math.round(clampNum(cIn.dehaze, -15, 42, 0)),
    straightenDeg: Math.round(clampNum(cIn.straightenDeg, -8, 8, 0) * 10) / 10,
    verticalKeystone: Math.round(clampNum(cIn.verticalKeystone, -20, 20, 0)),
    horizontalKeystone: Math.round(clampNum(cIn.horizontalKeystone, -18, 18, 0)),
  };

  const rawCrop = obj.crop && typeof obj.crop === "object" ? obj.crop : {};
  let cropEnabled = Boolean(rawCrop.enabled);
  let cw = clampNum(rawCrop.width, 0.58, 1.0, 1.0);
  let ch = clampNum(rawCrop.height, 0.58, 1.0, 1.0);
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

  const darkroom = sanitizeDarkroom(obj.darkroom);

  const rawSpot = obj.spotlight && typeof obj.spotlight === "object" ? obj.spotlight : {};
  const spotLift = Math.round(clampNum(rawSpot.subjectLift, 0, 32, 0));
  const spotDim = Math.round(clampNum(rawSpot.backgroundDim, 0, 35, 0));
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

  const rawDof = obj.depthOfField && typeof obj.depthOfField === "object" ? obj.depthOfField : {};
  const dofBlur = Math.round(clampNum(rawDof.blurStrength, 0, 42, 0));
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
          rule: String(item.rule || "Darkroom Edit").slice(0, 60),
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
    darkroom,
    spotlight,
    depthOfField,
    summary: String(
      obj.summary || "Edited like a master human retoucher: balanced local light masks, per-color HSL harmony, filmic split-tone depth, and clean framing with 100% original pixels."
    ).slice(0, 440),
    appliedRules,
  };
}

/**
 * Calls the Google Gemini REST API directly from the extension with a compact base64 JPEG
 * and returns a sanitized, non-generative Human Darkroom editing recipe.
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
            text: `Edit this photograph as a master human Lightroom / Darkroom photographer — preserving 100% of its originality and authentic light while elevating it magically with selective local masks (Graduated ND filters & Radial Dodge/Burn brushes), 8-channel per-color HSL harmony, subtle split-tone depth, and intentional composition & geometry. ${telemetryHint}`,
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
