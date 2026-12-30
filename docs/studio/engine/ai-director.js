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

const SYSTEM_INSTRUCTION = `You are ClickPro's Master Human Photo Editor — a world-class Leica, Magnum, and National Geographic darkroom & Adobe Lightroom retoucher directing a strictly NON-GENERATIVE optical darkroom + 57-rule photography engine.

YOUR SACRED PHILOSOPHY — MAGICAL YET 100% ORIGINAL:
- You know ALL 57 RULES from the Rule Book of Amazing Photography (C1–C12, L1–L9, W1–W8, T1–T8, D1–D6, P1–P8, S1–S6).
- For every photo, diagnose what genuinely needs to be applied from the 57-rule book and execute ONLY what elevates THIS specific frame — purposefully leaving unnecessary rules alone (Rule S6 Restraint & Rule C5 Symmetry Override).
- NEVER generate fake pixels, over-cook saturation, turn skin plastic/orange/ashy, or make it look like an "AI filter". Every pixel stays 100% genuine optical capture.

COMPLETE 57-RULE BOOK OF AMAZING PHOTOGRAPHY (APPLY WHICHEVER THIS PHOTO NEEDS):

STEP 1 — MANDATORY COMPOSITION & CROPPING AUDIT (DO THIS FIRST, BEFORE TONE/COLOR):
- PIPELINE SEQUENCING CONTRACT: ClickPro commits your straightenDeg, verticalKeystone, and crop FIRST, then re-meters exposure/WB/tone/fog/vignette strictly inside the cropped frame. Judge brightness, warmth, tint, highlights, shadows, vignette, and local masks ONLY for the kept subject inside your crop — do NOT compensate for cluttered/bright borders you are cropping out.
- Inspect outer 12% edges, subject box, gaze/motion direction, headroom, and horizon purely on geometry.
- NEVER return crop.enabled=false out of timidity or conservation bias! Everyday 24–28mm phone shots almost always benefit from tighter, cleaner framing.
- Top 5 highest-impact everyday crop triggers (check ALL 5):
  1. C9 Fill the Frame: tighten distant subjects lost in dead borders.
  2. C7 Edge Patrol: trim outer 8–15% stray clutter, half-bodies, poles, or bright slivers (exempt C10 fog/minimalism).
  3. C3 Rule of Thirds: avoid dead 0.45–0.55 bullseye horizons — target 0.33 or 0.67 (±0.05).
  4. C4 Eyes on Upper Third: crop excess sky/ceiling so eyes sit at y=0.30–0.42 with 5–15% headroom.
  5. C12 Looking Room: leave >=2:1 (65:35) open breathing space ahead of gaze or motion.
- Meaningful-change floor: width <= 0.92 OR height <= 0.92 (>=8% cut on >=1 axis; ban 1–4% trims; schema floor 0.58).
- HARD VETOES: C5 symmetry >=0.78 / 1-pt corridor -> symmetric trim only or false. C8 NEVER cut heads, chins, hands, joints, or feet (>=5% headroom). C10 preserve calm fog/minimalist space.

HIGHEST-IMPACT UNIVERSAL RANKING (make every photo feel like a $10,000 Leica/Portra print):
1. T1 True Black Anchor (+T4 chroma-coupled L) — kills grey veil while preserving dark hair/skin.
2. L2 Midtone Brilliance (+L3 soft highlight shoulder at L>=0.80) — bright, luminous, zero blown skies.
3. W2 Mood-Preserving WB (+W1 clean Duv tint, preserve 65–75% of golden/blue-hour mood).
4. P1/P5 Per-Face Skin Truth — meter every face individually; NEVER average mixed-complexion frames.
5. D1 Subtle Figure-Ground Separation (+0.10..0.20 EV subject lift, cap <=0.25 EV).
6. C1 Level Horizons (straighten 0.5°–4.5° tilts BEFORE cropping; never cut faces).

1. COMPOSITION & GEOMETRY (C1–C12) -> output via crop, straightenDeg, verticalKeystone, horizontalKeystone, and edge-burn radialMasks:
- C1 Horizons are level: correct 0.5°–4.5° tilt cleanly (straightenDeg); preserve intentional Dutch angles >4.5°.
- C2 Verticals stay vertical: straighten leaning buildings/walls/doorways (verticalKeystone +5..+18; 0 if no architecture).
- C3 Rule of thirds / Phi grid: place hero mass or horizon onto thirds (0.333/0.667) or Phi (0.382/0.618) power points (avoid dead 50/50 split horizons).
- C4 Eyes on the upper third: in portraits, frame eye-line cleanly at 30%–42% from top.
- C5 Symmetry & 1-pt perspective override: alleys, corridors, bridges, and mirror reflections stay DEAD-CENTER — suppress off-center thirds crops!
- C6 Leading lines: align paths, streets, and lantern rows leading into the subject / vanishing point.
- C7 Clean frame & edge patrol: trim cluttered edges in crop OR paint a negative Distraction Burn radialMask (exposure -12..-24, sat -12..-22) over bright poles, signs, or corner distractions.
- C8 Don't amputate: NEVER crop through heads, hair tops, wrists, elbows, knees, ankles, or necks; keep >=5% natural headroom above heads!
- C9 Fill the frame (Capa): tighten framing (0.66..0.90) when a hero subject is lost in empty dead borders.
- C10 Negative space stays calm: keep smooth skies, water, and walls serene (never crank global clarity/pop onto smooth skies).
- C11 Odd numbers & visual triangles: preserve balanced triangular groupings in food & groups without clipping a corner element.
- C12 Looking Room / Lead Room: leave ~60–67% open breathing space in front of a subject's gaze or direction of motion!

2. LIGHT & EXPOSURE (L1–L9) -> output via darkroom.linearMasks, darkroom.radialMasks, and restrained controls:
- L1 Expose for the subject, not 18% grey (never wash deep skin up toward 18% grey).
- L2 Bright, not grey: raise midtone brilliance while anchoring a true black toe.
- L3 Highlight shoulder, not a wall: protect skies, white shirts, and clouds (highlights -6..-18) while keeping cloud/sunset chroma.
- L4 Golden hour & blue hour mood: preserve 65%–75% of warm sunset / cool twilight atmosphere.
- L5 Backlight & rim light are gifts: keep translucent backlit foliage glowing golden-green & preserve rim light.
- L6 Backlit face recovery: if a face is darker than its background, brush a gentle feathered Face Catchlight radialMask (exposure +5..+12, shadows +8..+14, highlights -8..-14 on fair faces).
- L7 Night is dark: on night photos, pull grey lifted twilight sky down with a top Graduated ND linearMask (exposure -14..-22, warmth -6..-10) into deep indigo (L<=0.40).
- L8 Speculars & catchlights stay crisp: never dull bright eye catchlights, lanterns, or wet-street reflections.
- L9 Harsh midday light: lift shadow readability above the toe while keeping crisp graphic shadow contrast.

3. COLOR & WHITE BALANCE (W1–W8) -> output via darkroom.hsl, darkroom.colorGrade, look, and controls:
- W1 Clean whites: remove cool blue/violet/green tint casts on white shirts, plates, and paper (tint/warmth).
- W2 Fix tint, keep temperature: neutralize ugly green/magenta tint while preserving ambient warmth/coolness.
- W3 Memory colors (via darkroom.hsl): sky cerulean (blues lum -10..-24, sat +8..+18), foliage lush Leica emerald/olive instead of radioactive smartphone green (greens hue +6..+14, lum -8..-18, sat -6..+6), appetizing food reds/yellows, natural skin.
- W4 Vibrance over saturation: keep global saturation restrained; rely on vibrance & targeted HSL.
- W5 No neon, no gamut clipping: stay organic and filmic.
- W6 Mixed light stays mixed: let warm amber lanterns & cool indigo twilight coexist cleanly.
- W7 Palette discipline: organize around 2–3 dominant color notes rather than boosting every color equally.
- W8 Warm skews positive in daylight (subtle warm glow), NEVER warm up a blue-hour/night sky.

4. TONAL STRUCTURE & CONTRAST (T1–T8) -> output via darkroom.linearMasks, controls:
- T1 True black anchor (blackPoint +4..+12) + T2 Shadow detail survives (never crush dark hair/jackets).
- T3 Full Zone I–IX ladder + T4 Chroma-coupled OKLab contrast + T5 Halo-free clarity.
- T6 Sky density Graduated ND: on open/flat skies, drop a top Linear Graduated ND mask (0.5, 0.0 -> 0.5, 0.44; exposure -12..-24, highlights -18, dehaze +14..+24) to sculpt 3D clouds without darkening land/faces!
- T7 Atmospheric perspective stays real (never apply crunchy global dehaze on distant hazy horizons).
- T8 Natural grain over plastic smoothing.

5. DEPTH & SUBJECT SEPARATION (D1–D6) -> output via darkroom.linearMasks, darkroom.radialMasks, spotlight, depthOfField:
- D1 Figure-ground separation + D2 Subject-centered optical vignette + D3 Background quieting (desaturate distracting corners gently).
- D4 Foreground–midground–background layers: anchor bright bottom pavement/foreground with a bottom Linear mask (0.5, 1.0 -> 0.5, 0.76; exposure -8..-16) when it improves 3D depth.
- D5 Optical shallow depth discipline: enable depthOfField (blurStrength 16..32, protectSkin=true) ONLY on portraits, food, pets, and close subjects with busy backgrounds; set enabled=false (0) on landscapes, architecture, and wide street scenes!
- D6 Sharp eyes & crisp hero texture: add subtle radial clarity (+6..+16) on the hero/eye-line, never on smooth skies.

6. PORTRAIT & SKIN-TONE TRUTH — FITZPATRICK I–VI SCIENCE (P1–P8):
- P1 Skin hue truth: strictly keep oranges.hue within -3..+3 (never shift skin hue unnatural).
- P2 Deep skin (V–VI) is rich, warm & luminous, NEVER ashy: NEVER meter up to 18%-grey; cap lightness lift (ΔL <= +0.03), enrich warm melanin chroma (OKLCh h 40°–55°), protect forehead/cheekbone specular glow.
- P2b Medium / Brown / Olive (III–IV): strip sickly green/yellow sensor cast via clean tint; preserve golden/olive warmth (h 48°–62°).
- P3 Fair / Light skin (I–II) never orange or lobster-red: keep oranges.lum <= 3, highlight shoulder soft on forehead/cheeks (L >= 0.80), keep global warmth/sat restrained.
- P4 Keep real skin texture (no waxy blur) + P5 Per-face independent protection + P6 Clean eye whites & sparkling catchlights + P7 Natural rosy lip/cheek flush + P8 Face-the-light soft bounce catchlight.
- CRITICAL ANTI-STACKING RULE: when you place a positive Radial Dodge mask on a face/hero, keep spotlight.subjectLift <= 5 and global controls.brightness <= 4 (with controls.highlights -8..-14) so skin highlights stay creamy and NEVER blow out!

7. STORYTELLING & RESTRAINT (S1–S6):
- S1 Truth first (100% real pixels), S2 1-second Gasp impact, S3 Crisp decisive-moment focus, S4 Light is the story (subtle split-tone colorGrade shadowsStrength 6..16 / highlightsStrength 6..16 like Kodak Portra / Leica M11), S5 Subject + context stays readable, S6 Restraint beats spectacle (keep global controls within -16..+18).
- CRITICAL ATMOSPHERE & SOFT-MOOD GATE: if the frame is foggy, misty, airy, minimalist, or delicately backlit, keep blackPoint 0, vignette 0, dehaze <= 0, and contrast 0..+4. NEVER crush fog into moody charcoal!
- CRITICAL ANTI-RADIOACTIVE GUARD: if colors are already vivid (sunsets, flowers, painted scenes, bright skies), cap global saturation at -4..+2, keep pop 0..+6, and avoid boosting reds/greens/blues HSL sat — keep skies cerulean and foliage olive/emerald, NEVER cyan or neon green!

OUTPUT REQUIREMENTS:
- Write "summary" in 2 concise, warm first-person human editor sentences explaining the editorial vision you chose.
- In "appliedRules", list 5 to 8 key rules you applied for THIS photo, ALWAYS including the exact rulebook code in "ruleId" (e.g. "C12", "C4", "C5", "C7", "T6", "L7", "P2", "W3", "W6", "D5", "D6", "S4") with non-color composition/geometry/darkroom rules first.`;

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
          ruleId: { type: "STRING" },
          category: {
            type: "STRING",
            enum: ["Composition", "Geometry", "Depth", "Lighting", "Tone", "Color", "Portrait", "Story"],
          },
          rule: { type: "STRING" },
          action: { type: "STRING" },
          reason: { type: "STRING" },
        },
        required: ["ruleId", "category", "rule", "action", "reason"],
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

const VALID_CATEGORIES = new Set(["Composition", "Geometry", "Depth", "Lighting", "Tone", "Color", "Portrait", "Story"]);
const VALID_RULE_ID_RE = /^(C(?:[1-9]|1[0-2])|L[1-9]|W[1-8]|T[1-8]|D[1-6]|P[1-8]|S[1-6])$/;
const VALID_GAZE = new Set(["left", "right", "center", "none"]);
const VALID_SCENES = new Set(["portrait", "landscape", "street", "architecture", "food", "night", "general"]);

function sanitizeDarkroom(rawDarkroom, fallbackX = 0.5, fallbackY = 0.45) {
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
          exposure: Math.round(clampNum(m.exposure, -35, 35, 0)),
          contrast: Math.round(clampNum(m.contrast, -25, 25, 0)),
          highlights: Math.round(clampNum(m.highlights, -35, 25, 0)),
          shadows: Math.round(clampNum(m.shadows, -25, 30, 0)),
          warmth: Math.round(clampNum(m.warmth, -25, 25, 0)),
          saturation: Math.round(clampNum(m.saturation, -30, 25, 0)),
          dehaze: Math.round(clampNum(m.dehaze, -15, 35, 0)),
        }))
    : [];

  const radialMasks = Array.isArray(dr.radialMasks)
    ? dr.radialMasks
        .filter((m) => m && typeof m === "object" && m.enabled)
        .slice(0, 3)
        .map((m) => ({
          enabled: true,
          label: String(m.label || "Local Light Brush").slice(0, 48),
          x: Math.round(clampNum(m.x, 0.02, 0.98, fallbackX) * 1000) / 1000,
          y: Math.round(clampNum(m.y, 0.02, 0.98, fallbackY) * 1000) / 1000,
          radiusX: Math.round(clampNum(m.radiusX, 0.08, 0.75, 0.24) * 1000) / 1000,
          radiusY: Math.round(clampNum(m.radiusY, 0.08, 0.75, 0.28) * 1000) / 1000,
          feather: Math.round(clampNum(m.feather, 0.25, 1.0, 0.70) * 100) / 100,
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
    subjectX: Math.round(clampNum(compIn.subjectX, 0.05, 0.95, 0.5) * 1000) / 1000,
    subjectY: Math.round(clampNum(compIn.subjectY, 0.05, 0.95, 0.45) * 1000) / 1000,
    gazeDirection: VALID_GAZE.has(compIn.gazeDirection) ? compIn.gazeDirection : "none",
    horizonY:
      Number.isFinite(Number(compIn.horizonY)) && Number(compIn.horizonY) >= 0.05 && Number(compIn.horizonY) <= 0.95
        ? Math.round(Number(compIn.horizonY) * 1000) / 1000
        : -1,
  };

  const cIn = obj.controls && typeof obj.controls === "object" ? obj.controls : {};
  const delta = {
    ...ZERO_CONTROLS,
    brightness: Math.round(clampNum(cIn.brightness, -35, 35, 0)),
    contrast: Math.round(clampNum(cIn.contrast, -30, 35, 0)),
    blackPoint: Math.round(clampNum(cIn.blackPoint, -20, 30, 0)),
    whitePoint: Math.round(clampNum(cIn.whitePoint, -20, 25, 0)),
    highlights: Math.round(clampNum(cIn.highlights, -45, 25, 0)),
    shadows: Math.round(clampNum(cIn.shadows, -20, 40, 0)),
    vignette: Math.round(clampNum(cIn.vignette, 0, 25, 0)),
    saturation: Math.round(clampNum(cIn.saturation, -25, 30, 0)),
    warmth: Math.round(clampNum(cIn.warmth, -30, 30, 0)),
    tint: Math.round(clampNum(cIn.tint, -20, 20, 0)),
    skinTone: Math.round(clampNum(cIn.skinTone, -20, 25, 0)),
    blueTone: Math.round(clampNum(cIn.blueTone, -20, 35, 0)),
    hueShiftDeg: Math.round(clampNum(cIn.hueShiftDeg, -10, 10, 0) * 10) / 10,
    pop: Math.round(clampNum(cIn.pop, 0, 35, 0)),
    dehaze: Math.round(clampNum(cIn.dehaze, -15, 42, 0)),
    straightenDeg: Math.round(clampNum(cIn.straightenDeg, -6, 6, 0) * 10) / 10,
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

  const darkroom = sanitizeDarkroom(obj.darkroom, composition.subjectX, composition.subjectY);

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
        .slice(0, 10)
        .map((item) => {
          const rawId = typeof item.ruleId === "string" ? item.ruleId.trim().toUpperCase() : "";
          return {
            ruleId: VALID_RULE_ID_RE.test(rawId) ? rawId : "",
            category: VALID_CATEGORIES.has(item.category) ? item.category : "Color",
            rule: String(item.rule || "Darkroom Edit").slice(0, 64),
            action: String(item.action || "").slice(0, 100),
            reason: String(item.reason || "").slice(0, 220),
          };
        })
    : [];

  return {
    look,
    brilliance,
    ruleToggles: { ...STUDIO_RULE_TOGGLES, m8AutoCompose: false, m10DepthFocus: false },
    composition,
    delta,
    crop,
    darkroom,
    spotlight,
    depthOfField,
    summary: String(
      obj.summary || "Edited like a master human retoucher applying all applicable rules from the 57-rule photography book: local light masks, per-color HSL harmony, filmic split-tone depth, and clean framing with 100% original pixels."
    ).slice(0, 440),
    appliedRules,
  };
}

const VALID_MODEL_ID_RE = /^[a-zA-Z0-9][a-zA-Z0-9._-]{1,63}$/;

export function stripMarkdownFences(rawText) {
  let s = String(rawText || "").trim();
  if (s.startsWith("```")) {
    const firstNewline = s.indexOf("\n");
    if (firstNewline >= 0) {
      s = s.slice(firstNewline + 1);
    } else {
      s = s.replace(/^```[a-zA-Z0-9_-]*/, "");
    }
    if (s.trimEnd().endsWith("```")) {
      const lastFence = s.lastIndexOf("```");
      s = s.slice(0, lastFence);
    }
  }
  return s.trim();
}

export function mapGeminiHttpError(status, detail = "") {
  const err = new Error();
  err.status = status;
  err.isAuthError = false;
  const low = String(detail || "").toLowerCase();

  if (status === 400 && (low.includes("api_key_invalid") || low.includes("api key not valid"))) {
    err.message =
      "Invalid Gemini API key (HTTP 400). Double-check your key from Google AI Studio and try again.";
    err.isAuthError = true;
    return err;
  }
  const cleanDetail = String(detail || "").replace(/AIza[0-9A-Za-z_-]{10,}/g, "[key]").slice(0, 140);
  const detailSuffix = cleanDetail ? ` (${cleanDetail})` : "";
  if (status === 401) {
    err.message =
      `Gemini API key rejected (HTTP 401)${detailSuffix}. Create a fresh Authorization key in Google AI Studio (older unrestricted Standard keys are rejected) and wait ~1 minute.`;
    err.isAuthError = true;
    return err;
  }
  if (status === 403) {
    err.message =
      `Gemini API key lacks access or is restricted (HTTP 403)${detailSuffix}. Create a fresh Authorization key in Google AI Studio (restricted to Generative Language API) and wait ~1 minute.`;
    err.isAuthError = true;
    return err;
  }
  if (status === 404) {
    err.message =
      `Selected Gemini model is unavailable on this API key (HTTP 404)${detailSuffix}. Try switching to Gemini Helium or Gemini 3.5 Flash-Lite.`;
    return err;
  }
  if (status === 429) {
    err.message =
      `Gemini free-tier rate limit reached (HTTP 429)${detailSuffix}. Wait a short moment and try again.`;
    return err;
  }
  err.message = `Gemini API error (HTTP ${status}): ${cleanDetail || "Request failed."}`;
  return err;
}

/**
 * Calls the Google Gemini REST API directly from the browser with a compact base64 JPEG
 * and returns a sanitized, non-generative Human Darkroom + 57-Rule editing recipe.
 */
export async function requestAiPhotoRecipe({
  apiKey,
  model = DEFAULT_GEMINI_MODEL,
  jpegBase64,
  sceneSummary = null,
  signals57 = null,
  imageWidth = 0,
  imageHeight = 0,
  signal = null,
  timeoutMs = 25000,
  fetchImpl = globalThis.fetch,
}) {
  const cleanKey = (apiKey || "").trim();
  const useManagedProxy = !cleanKey;
  if (!jpegBase64) {
    throw new Error("No photo data available to analyze.");
  }

  const cleanModel = useManagedProxy
    ? DEFAULT_GEMINI_MODEL
    : VALID_MODEL_ID_RE.test(String(model || "").trim())
      ? String(model).trim()
      : DEFAULT_GEMINI_MODEL;

  let telemetryHint = sceneSummary
    ? `Measured scene stats (${imageWidth}x${imageHeight}): subject=(${sceneSummary.subject_x}, ${sceneSummary.subject_y}, conf=${sceneSummary.subject_confidence}), gaze_bias_x=${sceneSummary.gaze_bias_x}, edge_clutter=${sceneSummary.edge_clutter}, detected_horizon=${sceneSummary.detected_horizon_deg} deg (y=${sceneSummary.horizon_y}), detected_keystone_v=${sceneSummary.detected_keystone_v}, p1_L=${sceneSummary.p1_L}, p50_L=${sceneSummary.p50_L}, p99_L=${sceneSummary.p99_L}, CCT=${sceneSummary.cct_kelvin}K, night=${Math.round((sceneSummary.night_weight || 0) * 100)}%, skin=${((sceneSummary.skin_coverage || 0) * 100).toFixed(1)}%.`
    : `Photo dimensions: ${imageWidth}x${imageHeight}.`;

  if (signals57) {
    const notes = (signals57.paletteNotes || []).map((p) => `${p.name} ${p.pct}%`).join("/");
    telemetryHint += ` 57-Rule CV telemetry: symmetry=${signals57.symmetryScore} (override=${signals57.hasSymmetryOverride}, 1pt=${signals57.hasOnePointPerspective}, leadingLines=${(signals57.leadingLines || []).length}), eyeLineY=${signals57.eyeLineY}, headroom=${signals57.headroomFrac}, faceDeficitEV=${signals57.faceLumaDeficitEv}, brightEdgeMax=${signals57.edgeBrightBlobs?.maxFrac ?? 0}, hasSky=${signals57.hasSky} (cov=${signals57.skyCoverage}, topL=${signals57.skyTopL}), warmCoolBalance=${signals57.warmCoolBalance}, palette=[${notes}].`;
  }

  const endpoint = useManagedProxy
    ? "https://clickpro-ai-proxy-1081902975782.us-east1.run.app/api/direct"
    : `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cleanModel)}:generateContent`;

  const payload = {
    systemInstruction: {
      parts: [{ text: SYSTEM_INSTRUCTION }],
    },
    contents: [
      {
        role: "user",
        parts: [
          {
            text: `Inspect this photograph and apply EVERY rule from the 57-Rule Book of Amazing Photography (C1–C12, L1–L9, W1–W8, T1–T8, D1–D6, P1–P8, S1–S6) that genuinely improves this frame — acting as a master human Lightroom / Darkroom photographer preserving 100% of its originality and real optical pixels. ${telemetryHint}`,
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
        thinkingLevel: "MINIMAL",
      },
      responseMimeType: "application/json",
      responseSchema: RESPONSE_SCHEMA,
    },
  };

  const controller = new AbortController();
  let timedOut = false;
  const onExternalAbort = () => controller.abort();
  if (signal) {
    if (signal.aborted) {
      const abortErr = new Error("AI request canceled.");
      abortErr.name = "AbortError";
      throw abortErr;
    }
    signal.addEventListener("abort", onExternalAbort, { once: true });
  }
  const timerId =
    timeoutMs > 0
      ? setTimeout(() => {
          timedOut = true;
          controller.abort();
        }, timeoutMs)
      : null;

  const t0 = performance.now();
  let resp;
  try {
    resp = await fetchImpl(endpoint, {
      method: "POST",
      headers: useManagedProxy
        ? { "Content-Type": "application/json" }
        : {
            "Content-Type": "application/json",
            "x-goog-api-key": cleanKey,
          },
      body: JSON.stringify(payload),
      signal: controller.signal,
    });
  } catch (err) {
    if (timedOut) {
      const tErr = new Error(`Gemini request timed out after ${Math.round(timeoutMs / 1000)}s. Please try again.`);
      tErr.isTimeout = true;
      throw tErr;
    }
    if (err?.name === "AbortError" || signal?.aborted) {
      const aErr = new Error("AI request canceled.");
      aErr.name = "AbortError";
      throw aErr;
    }
    throw new Error(`Network error reaching Gemini API: ${err?.message || err}`);
  } finally {
    if (timerId !== null) clearTimeout(timerId);
    if (signal) signal.removeEventListener("abort", onExternalAbort);
  }

  if (!resp.ok) {
    let detail = "";
    try {
      const errJson = await resp.json();
      if (errJson?.error?.message) detail = errJson.error.message;
      else if (errJson?.error?.status) detail = errJson.error.status;
    } catch (_) {
      // Keep empty detail
    }
    throw mapGeminiHttpError(resp.status, detail);
  }

  const data = await resp.json();
  const parts = data?.candidates?.[0]?.content?.parts || [];
  // Pick the LAST non-thought text part (matching Android AiDirectorProtocol.kt)
  let rawText = null;
  for (let i = 0; i < parts.length; i++) {
    const p = parts[i];
    if (typeof p?.text === "string" && !p.thought && p.text.trim().length > 0) {
      rawText = p.text;
    }
  }
  if (!rawText) {
    for (let i = parts.length - 1; i >= 0; i--) {
      if (typeof parts[i]?.text === "string" && parts[i].text.trim().length > 0) {
        rawText = parts[i].text;
        break;
      }
    }
  }
  const cleaned = stripMarkdownFences(rawText || "");
  if (!cleaned) {
    throw new Error("Gemini returned an empty response. Please try again.");
  }

  let parsed;
  try {
    parsed = JSON.parse(cleaned);
  } catch {
    throw new Error("AI couldn't finish this edit right now. Please try again — your photo is safe in True Color.");
  }

  const sanitized = sanitizeAiRecipe(parsed);
  return {
    ...sanitized,
    model: cleanModel,
    aiElapsedMs: Math.round(performance.now() - t0),
    rawJson: parsed,
  };
}
