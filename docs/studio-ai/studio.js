import {
  DEFAULT_RULE_57_MAP,
  STUDIO_RULE_TOGGLES,
  ZERO_CONTROLS,
  cropRgba,
  processRgba,
} from "./engine/clickpro-engine.js";
import { drawOriginalGuides, drawProcessedGuides } from "./engine/guides-overlay.js";
import { createRules57Explorer } from "./engine/rules-ui-57.js";
import {
  DEFAULT_GEMINI_MODEL,
  requestAiPhotoRecipe,
  sanitizeAiRecipe,
} from "./engine/ai-director.js";

const PREVIEW_MAX_EDGE = 1280;
const AI_PREVIEW_MAX_EDGE = 768;
const STORAGE_KEY_API = "clickproGeminiApiKey";
const STORAGE_KEY_MODEL = "clickproGeminiModel";

const ADJUST_GROUPS = [
  {
    title: "Geometry & Depth",
    controls: [
      { key: "straightenDeg", label: "Straighten (°)", min: -15, max: 15, step: 0.2 },
      { key: "verticalKeystone", label: "Vertical perspective", min: -25, max: 25, step: 1 },
      { key: "horizontalKeystone", label: "Horizontal perspective", min: -25, max: 25, step: 1 },
      { key: "subjectLift", label: "Subject spotlight lift", min: 0, max: 40, step: 1 },
      { key: "bgBlur", label: "Background soften (DoF)", min: 0, max: 60, step: 1 },
      { key: "dehaze", label: "Atmospheric dehaze", min: -20, max: 60, step: 1 },
    ],
  },
  {
    title: "Lighting",
    controls: [
      { key: "brightness", label: "Brightness", min: -100, max: 100, step: 1 },
      { key: "contrast", label: "Contrast", min: -100, max: 100, step: 1 },
      { key: "blackPoint", label: "Black point", min: -100, max: 100, step: 1 },
      { key: "whitePoint", label: "White point", min: -100, max: 100, step: 1 },
      { key: "highlights", label: "Highlights", min: -100, max: 100, step: 1 },
      { key: "shadows", label: "Shadows", min: -100, max: 100, step: 1 },
      { key: "vignette", label: "Vignette", min: 0, max: 100, step: 1 },
    ],
  },
  {
    title: "Color, Hue & Detail",
    controls: [
      { key: "saturation", label: "Saturation", min: -100, max: 100, step: 1 },
      { key: "warmth", label: "Warmth", min: -100, max: 100, step: 1 },
      { key: "tint", label: "Tint", min: -100, max: 100, step: 1 },
      { key: "hueShiftDeg", label: "Hue shift (°)", min: -15, max: 15, step: 0.5 },
      { key: "skinTone", label: "Skin tone", min: -100, max: 100, step: 1 },
      { key: "blueTone", label: "Blue tone", min: -100, max: 100, step: 1 },
      { key: "pop", label: "Pop (clarity)", min: 0, max: 100, step: 1 },
    ],
  },
];

const BUILTIN_SAMPLES = [
  { id: "sample_portrait", name: "Portrait", url: new URL("./samples/sample_portrait.jpg", import.meta.url).href },
  { id: "sample_coastal", name: "Coastal", url: new URL("./samples/sample_coastal.jpg", import.meta.url).href },
  { id: "sample_night", name: "Night Neon", url: new URL("./samples/sample_night.jpg", import.meta.url).href },
];

// DOM elements
const fileInput = document.getElementById("fileInput");
const topAiDirectBtn = document.getElementById("topAiDirectBtn");
const webcamBtn = document.getElementById("webcamBtn");
const exportCompareBtn = document.getElementById("exportCompareBtn");
const exportJpgBtn = document.getElementById("exportJpgBtn");
const fileNamePill = document.getElementById("fileNamePill");
const dimsPill = document.getElementById("dimsPill");
const timingPill = document.getElementById("timingPill");
const cropActivePill = document.getElementById("cropActivePill");
const guidesToggleBtn = document.getElementById("guidesToggleBtn");
const statusSpinner = document.getElementById("statusSpinner");

const viewport = document.getElementById("viewport");
const compareStage = document.getElementById("compareStage");
const splitStage = document.getElementById("splitStage");
const webcamStage = document.getElementById("webcamStage");
const dropOverlay = document.getElementById("dropOverlay");

const processedCanvas = document.getElementById("processedCanvas");
const originalCanvas = document.getElementById("originalCanvas");
const originalClip = document.getElementById("originalClip");
const wipeLine = document.getElementById("wipeLine");
const tagOriginal = document.getElementById("tagOriginal");
const tagClickPro = document.getElementById("tagClickPro");

const splitOrigCanvas = document.getElementById("splitOrigCanvas");
const splitProcCanvas = document.getElementById("splitProcCanvas");

const webcamVideo = document.getElementById("webcamVideo");
const webcamCanvas = document.getElementById("webcamCanvas");
const snapWebcamBtn = document.getElementById("snapWebcamBtn");
const stopWebcamBtn = document.getElementById("stopWebcamBtn");

const peekOriginalBtn = document.getElementById("peekOriginalBtn");
const filmstrip = document.getElementById("filmstrip");
const brillianceSlider = document.getElementById("brillianceSlider");
const brillianceVal = document.getElementById("brillianceVal");
const allRulesOnBtn = document.getElementById("allRulesOnBtn");
const allRulesOffBtn = document.getElementById("allRulesOffBtn");
const rules57Host = document.getElementById("rules57Host");
const resetAdjustBtn = document.getElementById("resetAdjustBtn");
const adjustControlsHost = document.getElementById("adjustControlsHost");
const rulesFiredList = document.getElementById("rulesFiredList");
const histogramCanvas = document.getElementById("histogramCanvas");
const telemetryGrid = document.getElementById("telemetryGrid");
const toastEl = document.getElementById("toast");

// AI Director DOM elements
const keyStatusBadge = document.getElementById("keyStatusBadge");
const apiKeyEditor = document.getElementById("apiKeyEditor");
const apiKeyCompact = document.getElementById("apiKeyCompact");
const compactModelLabel = document.getElementById("compactModelLabel");
const geminiKeyInput = document.getElementById("geminiKeyInput");
const geminiModelSelect = document.getElementById("geminiModelSelect");
const saveKeyBtn = document.getElementById("saveKeyBtn");
const clearKeyBtn = document.getElementById("clearKeyBtn");
const editKeyBtn = document.getElementById("editKeyBtn");
const runAiBtn = document.getElementById("runAiBtn");
const demoAiBtn = document.getElementById("demoAiBtn");
const aiResultSection = document.getElementById("aiResultSection");
const aiMetaBadge = document.getElementById("aiMetaBadge");
const aiSummaryBox = document.getElementById("aiSummaryBox");
const aiCropControls = document.getElementById("aiCropControls");
const aiCropRuleLabel = document.getElementById("aiCropRuleLabel");
const aiCropDimsLabel = document.getElementById("aiCropDimsLabel");
const aiCropReason = document.getElementById("aiCropReason");
const aiStrengthSlider = document.getElementById("aiStrengthSlider");
const aiStrengthVal = document.getElementById("aiStrengthVal");
const applyAiCropChk = document.getElementById("applyAiCropChk");
const applyAiMasksChk = document.getElementById("applyAiMasksChk");
const applyAiGradeChk = document.getElementById("applyAiGradeChk");
const applyAiPerspectiveChk = document.getElementById("applyAiPerspectiveChk");
const applyAiSpotlightChk = document.getElementById("applyAiSpotlightChk");
const applyAiDofChk = document.getElementById("applyAiDofChk");
const showCropBoxChk = document.getElementById("showCropBoxChk");
const aiAppliedRulesList = document.getElementById("aiAppliedRulesList");
const revertAiBtn = document.getElementById("revertAiBtn");
const aiRawJsonPre = document.getElementById("aiRawJsonPre");

// Application state
const state = {
  reel: [],
  activeItemId: null,
  sourceBitmap: null,
  sourceName: "",
  fullWidth: 0,
  fullHeight: 0,
  previewWidth: 0,
  previewHeight: 0,
  previewOrigRgba: null,
  lastProcRgba: null,
  lastProcWidth: 0,
  lastProcHeight: 0,
  lastAutoControls: { ...ZERO_CONTROLS },
  lastReport: null,
  viewMode: "split",
  wipeFraction: 0.5,
  peekingOriginal: false,
  showGuides: true,
  look: "TRUE_BRIGHT",
  brilliance: 0.0,
  ruleToggles: { ...STUDIO_RULE_TOGGLES },
  rule57: { ...DEFAULT_RULE_57_MAP },
  delta: { ...ZERO_CONTROLS },
  // AI Director state
  geminiApiKey: "",
  geminiModel: DEFAULT_GEMINI_MODEL,
  aiBusy: false,
  aiRecipe: null,
  aiMetaBaseLabel: "",
  aiStrength: 1.0,
  applyAiCrop: true,
  applyAiMasks: true,
  applyAiGrade: true,
  applyAiPerspective: true,
  applyAiSpotlight: true,
  applyAiDof: true,
  showCropBox: true,
  preAiSnapshot: null,
  // Webcam & worker state
  webcamStream: null,
  webcamRafId: 0,
  jobSeq: 0,
  pendingDebounce: 0,
};

// Web Worker for non-blocking processing
let worker = null;
const workerCallbacks = new Map();
try {
  worker = new Worker(new URL("./engine/worker.js", import.meta.url), { type: "module" });
  worker.onmessage = (event) => {
    const msg = event.data;
    const cb = workerCallbacks.get(msg.id);
    if (!cb) return;
    workerCallbacks.delete(msg.id);
    if (msg.type === "result") cb.resolve(msg);
    else cb.reject(new Error(msg.error || "Worker error"));
  };
} catch (_) {
  worker = null;
}

function runEngineInWorker(rgba, width, height, options, computeHistograms = true) {
  if (!worker) {
    return Promise.resolve().then(() => {
      const res = processRgba(rgba, width, height, options);
      return {
        width: res.width,
        height: res.height,
        rgbaBuffer: res.data.buffer,
        autoControls: res.autoControls,
        report: res.report,
        origHist: null,
        procHist: null,
      };
    });
  }
  const id = ++state.jobSeq;
  const copy = new Uint8ClampedArray(rgba);
  return new Promise((resolve, reject) => {
    workerCallbacks.set(id, { resolve, reject });
    worker.postMessage(
      { type: "process", id, rgbaBuffer: copy.buffer, width, height, options, computeHistograms },
      [copy.buffer]
    );
  });
}

let toastTimer = 0;
function showToast(text) {
  toastEl.textContent = text;
  toastEl.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toastEl.classList.add("hidden"), 3000);
}

// ---------------------------------------------------------------------------
// Storage Helpers (chrome.storage.local with localStorage fallback)
// ---------------------------------------------------------------------------

async function storageGet(keys) {
  if (typeof chrome !== "undefined" && chrome.storage?.local) {
    return await chrome.storage.local.get(keys);
  }
  const out = {};
  for (const k of keys) {
    try {
      out[k] = window.localStorage.getItem(k) || "";
    } catch (_) {
      out[k] = "";
    }
  }
  return out;
}

async function storageSet(entries) {
  if (typeof chrome !== "undefined" && chrome.storage?.local) {
    await chrome.storage.local.set(entries);
    return;
  }
  for (const [k, v] of Object.entries(entries)) {
    try {
      window.localStorage.setItem(k, String(v ?? ""));
    } catch (_) {
      // Ignore storage quota errors
    }
  }
}

async function storageRemove(keys) {
  if (typeof chrome !== "undefined" && chrome.storage?.local) {
    await chrome.storage.local.remove(keys);
    return;
  }
  for (const k of keys) {
    try {
      window.localStorage.removeItem(k);
    } catch (_) {
      // Ignore
    }
  }
}

function updateKeyUi() {
  const hasKey = Boolean(state.geminiApiKey);
  keyStatusBadge.textContent = hasKey ? "Key saved" : "No key";
  keyStatusBadge.classList.toggle("saved", hasKey);
  geminiModelSelect.value = state.geminiModel;
  const opt = geminiModelSelect.options[geminiModelSelect.selectedIndex];
  compactModelLabel.textContent = opt ? opt.textContent : state.geminiModel;

  if (hasKey) {
    apiKeyEditor.classList.add("hidden");
    apiKeyCompact.classList.remove("hidden");
  } else {
    apiKeyEditor.classList.remove("hidden");
    apiKeyCompact.classList.add("hidden");
  }
}

const VALID_MODELS = new Set(["gemini-helium", "gemini-3.5-flash-lite", "gemini-4-neon", "gemini-4-carbon"]);

async function loadSavedAiSettings() {
  const saved = await storageGet([STORAGE_KEY_API, STORAGE_KEY_MODEL]);
  state.geminiApiKey = (saved[STORAGE_KEY_API] || "").trim();
  const savedModel = saved[STORAGE_KEY_MODEL] || DEFAULT_GEMINI_MODEL;
  state.geminiModel = VALID_MODELS.has(savedModel) ? savedModel : DEFAULT_GEMINI_MODEL;
  geminiKeyInput.value = state.geminiApiKey;
  updateKeyUi();
}

saveKeyBtn.addEventListener("click", async () => {
  const key = geminiKeyInput.value.trim();
  const model = geminiModelSelect.value || DEFAULT_GEMINI_MODEL;
  if (!key) {
    showToast("Paste your Gemini API key first.");
    return;
  }
  state.geminiApiKey = key;
  state.geminiModel = model;
  await storageSet({ [STORAGE_KEY_API]: key, [STORAGE_KEY_MODEL]: model });
  updateKeyUi();
  showToast("Gemini API key saved locally in Chrome.");
});

clearKeyBtn.addEventListener("click", async () => {
  state.geminiApiKey = "";
  geminiKeyInput.value = "";
  await storageRemove([STORAGE_KEY_API]);
  updateKeyUi();
  showToast("Gemini API key cleared.");
});

editKeyBtn.addEventListener("click", () => {
  apiKeyEditor.classList.remove("hidden");
  apiKeyCompact.classList.add("hidden");
  geminiKeyInput.focus();
});

geminiModelSelect.addEventListener("change", async () => {
  state.geminiModel = geminiModelSelect.value;
  await storageSet({ [STORAGE_KEY_MODEL]: state.geminiModel });
  updateKeyUi();
});

// ---------------------------------------------------------------------------
// Build Optical Adjustment Sliders (14 Google Photos + Hue Shift)
// ---------------------------------------------------------------------------

const adjustInputs = new Map();
const adjustValueLabels = new Map();
const adjustAutoBadges = new Map();

function buildAdjustSliders() {
  adjustControlsHost.innerHTML = "";
  for (const group of ADJUST_GROUPS) {
    const h = document.createElement("div");
    h.className = "adjust-section-label";
    h.textContent = group.title;
    adjustControlsHost.appendChild(h);

    for (const ctrl of group.controls) {
      const row = document.createElement("div");
      row.className = "adjust-row";

      const head = document.createElement("div");
      head.className = "slider-row-head";

      const left = document.createElement("span");
      const label = document.createElement("label");
      label.textContent = ctrl.label;
      label.htmlFor = `adj-${ctrl.key}`;
      const badge = document.createElement("span");
      badge.className = "auto-chip";
      badge.textContent = "Auto 0";
      left.appendChild(label);
      left.appendChild(badge);

      const valSpan = document.createElement("span");
      valSpan.className = "mono-val";
      valSpan.textContent = formatDeltaVal(ctrl.key, 0);

      head.appendChild(left);
      head.appendChild(valSpan);

      const input = document.createElement("input");
      input.type = "range";
      input.id = `adj-${ctrl.key}`;
      input.min = String(ctrl.min);
      input.max = String(ctrl.max);
      input.step = String(ctrl.step);
      input.value = "0";

      input.addEventListener("input", () => {
        const v = Number(input.value);
        state.delta[ctrl.key] = v;
        valSpan.textContent = formatDeltaVal(ctrl.key, v);
        scheduleRender(45);
      });
      input.addEventListener("dblclick", () => {
        input.value = "0";
        state.delta[ctrl.key] = 0;
        valSpan.textContent = formatDeltaVal(ctrl.key, 0);
        scheduleRender(0);
      });

      row.appendChild(head);
      row.appendChild(input);
      adjustControlsHost.appendChild(row);

      adjustInputs.set(ctrl.key, input);
      adjustValueLabels.set(ctrl.key, valSpan);
      adjustAutoBadges.set(ctrl.key, badge);
    }
  }
}

function formatDeltaVal(key, v) {
  if (key === "straightenDeg" || key === "hueShiftDeg") {
    return `${v > 0 ? "+" : ""}${Number(v).toFixed(1)}°`;
  }
  return `${v > 0 ? "+" : ""}${Math.round(v)}`;
}

function syncControlsUiFromState() {
  document.querySelectorAll(".look-btn").forEach((b) => {
    b.classList.toggle("active", b.dataset.look === state.look);
  });
  brillianceSlider.value = String(state.brilliance);
  brillianceVal.textContent = (state.brilliance > 0 ? "+" : "") + state.brilliance.toFixed(2);

  document.querySelectorAll("#ruleToggles input[type='checkbox']").forEach((cb) => {
    cb.checked = Boolean(state.ruleToggles[cb.dataset.rule]);
  });

  for (const [key, input] of adjustInputs.entries()) {
    const v = state.delta[key] ?? 0;
    input.value = String(v);
    adjustValueLabels.get(key).textContent = formatDeltaVal(key, v);
  }
}

function syncAutoControlBadges(autoControls) {
  for (const [key, badge] of adjustAutoBadges.entries()) {
    const v = autoControls?.[key] ?? 0;
    badge.textContent = `Auto ${formatDeltaVal(key, v)}`;
  }
}

function resetAdjustments() {
  state.delta = { ...ZERO_CONTROLS };
  syncControlsUiFromState();
  scheduleRender(0);
}

// ---------------------------------------------------------------------------
// AI Photo Director (Non-Generative Structured Recipe Flow)
// ---------------------------------------------------------------------------

function encodePreviewJpegBase64() {
  if (!state.sourceBitmap) return null;
  const s = Math.min(1, AI_PREVIEW_MAX_EDGE / Math.max(state.fullWidth, state.fullHeight));
  const w = Math.max(32, Math.round(state.fullWidth * s));
  const h = Math.max(32, Math.round(state.fullHeight * s));
  const c = document.createElement("canvas");
  c.width = w;
  c.height = h;
  c.getContext("2d").drawImage(state.sourceBitmap, 0, 0, w, h);
  const dataUrl = c.toDataURL("image/jpeg", 0.82);
  return dataUrl.split(",")[1];
}

function buildSampleDemoRecipe() {
  const s = state.lastReport?.sceneSummary || {};
  const isNight = (s.night_weight || 0) >= 0.35;
  const isPortrait = !isNight && (s.skin_coverage || 0) >= 0.02;
  const tilt = s.detected_horizon_deg || 0;
  const sx = s.subject_x ?? 0.5;
  const sy = s.subject_y ?? 0.42;

  if (isPortrait) {
    const gazeDir = (s.gaze_bias_x || 0) < -0.05 ? "left" : "right";
    const cropX = gazeDir === "right" ? 0.10 : 0.04;
    return sanitizeAiRecipe({
      look: "GOLDEN",
      brilliance: 0.03,
      summary:
        "I framed her eyes cleanly on the upper third, brushed a delicate bounce catchlight onto her face while gently burning the bright canopy & café background, shifted the overhead greens toward lush Leica emerald, and finished with a subtle Kodak Portra film grade.",
      composition: {
        sceneType: "portrait",
        subjectX: sx,
        subjectY: sy,
        gazeDirection: gazeDir,
        horizonY: -1,
      },
      crop: {
        enabled: true,
        x: cropX,
        y: 0.06,
        width: 0.84,
        height: 0.86,
        ruleApplied: "Looking Room & Rule of Thirds",
        reason: "Removes excess canopy above her head and places her eyes near the upper power point with breathing room ahead.",
      },
      darkroom: {
        linearMasks: [
          {
            enabled: true,
            label: "Canopy ND Filter",
            startX: 0.5,
            startY: 0.0,
            endX: 0.5,
            endY: 0.34,
            exposure: -15,
            contrast: 6,
            highlights: -18,
            shadows: 0,
            warmth: 0,
            saturation: -4,
            dehaze: 10,
          },
        ],
        radialMasks: [
          {
            enabled: true,
            label: "Face Bounce Light",
            x: sx,
            y: sy,
            radiusX: 0.24,
            radiusY: 0.28,
            feather: 0.75,
            invert: false,
            exposure: 5,
            shadows: 8,
            highlights: -12,
            warmth: 3,
            saturation: 2,
            clarity: 10,
          },
          {
            enabled: true,
            label: "Quiet Café Edge",
            x: 0.16,
            y: 0.55,
            radiusX: 0.24,
            radiusY: 0.42,
            feather: 0.78,
            invert: false,
            exposure: -16,
            shadows: -4,
            highlights: -10,
            warmth: 0,
            saturation: -16,
            clarity: 0,
          },
        ],
        hsl: {
          reds: { hue: 2, sat: 4, lum: 0 },
          oranges: { hue: 1, sat: 0, lum: 2 },
          yellows: { hue: -4, sat: -6, lum: -4 },
          greens: { hue: 10, sat: -4, lum: -14 },
          cyans: { hue: 0, sat: 0, lum: 0 },
          blues: { hue: 2, sat: 6, lum: -8 },
          purples: { hue: 0, sat: 0, lum: 0 },
          magentas: { hue: 0, sat: 0, lum: 0 },
        },
        colorGrade: {
          enabled: true,
          shadowsHueDeg: 222,
          shadowsStrength: 10,
          highlightsHueDeg: 58,
          highlightsStrength: 10,
          balance: 4,
        },
      },
      spotlight: {
        enabled: true,
        x: sx,
        y: sy,
        radiusX: 0.30,
        radiusY: 0.38,
        subjectLift: 4,
        backgroundDim: 16,
        reason: "Subtle natural figure-ground separation around her shoulders and face without blowing skin highlights.",
      },
      depthOfField: {
        enabled: true,
        focusX: sx,
        focusY: sy,
        radiusX: 0.26,
        radiusY: 0.36,
        blurStrength: 24,
        protectSkin: true,
        reason: "Gentle f/2.0 optical falloff quieting the background tables while keeping her face & hair razor-sharp.",
      },
      controls: {
        brightness: 0,
        contrast: 5,
        blackPoint: 5,
        whitePoint: 2,
        highlights: -14,
        shadows: 6,
        vignette: 6,
        saturation: 4,
        warmth: 4,
        tint: 0,
        skinTone: 4,
        blueTone: 0,
        hueShiftDeg: 0,
        pop: 6,
        dehaze: 6,
        straightenDeg: 0,
        verticalKeystone: 0,
        horizontalKeystone: 0,
      },
      appliedRules: [
        {
          ruleId: "C12",
          category: "Composition",
          rule: "Looking Room & Rule of Thirds",
          action: "Crop 84% × 86% (gaze space open)",
          reason: "Opens natural breathing space in the direction she is looking while placing her near a golden power point.",
        },
        {
          ruleId: "C4",
          category: "Composition",
          rule: "Eyes on Upper Third · C8 Headroom Safe",
          action: "Eye-line framed 34% · headroom ≥8%",
          reason: "Removes dead canopy overhead while strictly protecting her head & shoulders (Rule C8).",
        },
        {
          ruleId: "L6",
          category: "Lighting",
          rule: "Soft Face Bounce Catchlight (P8)",
          action: "Face Bounce +5 / Sh +8 / Hi -12",
          reason: "Sculpts delicate window bounce onto her face while holding skin highlights creamy and textured.",
        },
        {
          ruleId: "C7",
          category: "Composition",
          rule: "Edge Patrol & Bright Canopy ND",
          action: "Canopy ND -15, Left Café Burn -16",
          reason: "Quiets bright background leaves and café edge highlights so her eyes command attention first.",
        },
        {
          ruleId: "W3",
          category: "Color",
          rule: "Memory Colors & Skin Truth (P1–P3)",
          action: "Greens +10° / Lum -14, Skin Hue Locked",
          reason: "Transforms harsh smartphone green foliage into lush Leica emerald with zero skin-hue drift.",
        },
        {
          ruleId: "D5",
          category: "Depth",
          rule: "Optical Shallow Depth of Field",
          action: "Background Soften 24 (skin-protected)",
          reason: "Separates her naturally from busy café tables while keeping eyelashes and hair razor-sharp (D6).",
        },
        {
          ruleId: "S4",
          category: "Story",
          rule: "Portra Warm/Cool Film Split-Tone",
          action: "Shadows 222° · Highlights 58°",
          reason: "Adds understated editorial color harmony without any Instagram filter heaviness (S6).",
        },
      ],
    });
  }

  if (isNight) {
    return sanitizeAiRecipe({
      look: "CRISP",
      brilliance: 0.05,
      summary:
        "I straightened the converging alley walls (+10 keystone, C2), honored the 1-point corridor symmetry (C5/C6), pulled down the empty twilight sky with a Graduated ND filter (L7), brushed warm clarity onto wet cobblestones, and balanced neon warmth against deep indigo shadows (W6/S4).",
      composition: {
        sceneType: "night",
        subjectX: 0.5,
        subjectY: 0.56,
        gazeDirection: "none",
        horizonY: -1,
      },
      crop: {
        enabled: true,
        x: 0.05,
        y: 0.08,
        width: 0.90,
        height: 0.84,
        ruleApplied: "C5/C6 Centered Leading Lines",
        reason: "Preserves centered 1-point alley symmetry while trimming empty dark sky so storefronts & reflections lead the eye inward.",
      },
      darkroom: {
        linearMasks: [
          {
            enabled: true,
            label: "Twilight Sky ND",
            startX: 0.5,
            startY: 0.0,
            endX: 0.5,
            endY: 0.36,
            exposure: -16,
            contrast: 8,
            highlights: -10,
            shadows: 0,
            warmth: -8,
            saturation: 10,
            dehaze: 14,
          },
        ],
        radialMasks: [
          {
            enabled: true,
            label: "Alley Lantern Glow",
            x: 0.50,
            y: 0.56,
            radiusX: 0.30,
            radiusY: 0.34,
            feather: 0.72,
            invert: false,
            exposure: 10,
            shadows: 12,
            highlights: -8,
            warmth: 8,
            saturation: 8,
            clarity: 16,
          },
        ],
        hsl: {
          reds: { hue: 4, sat: 8, lum: -4 },
          oranges: { hue: 2, sat: 6, lum: 4 },
          yellows: { hue: -6, sat: 8, lum: 4 },
          greens: { hue: 0, sat: 0, lum: 0 },
          cyans: { hue: 6, sat: 12, lum: -10 },
          blues: { hue: 4, sat: 18, lum: -14 },
          purples: { hue: 0, sat: 8, lum: -6 },
          magentas: { hue: -4, sat: 10, lum: -6 },
        },
        colorGrade: {
          enabled: true,
          shadowsHueDeg: 232,
          shadowsStrength: 14,
          highlightsHueDeg: 48,
          highlightsStrength: 12,
          balance: -8,
        },
      },
      spotlight: {
        enabled: true,
        x: 0.50,
        y: 0.54,
        radiusX: 0.34,
        radiusY: 0.36,
        subjectLift: 10,
        backgroundDim: 14,
        reason: "Draws focus down the glowing neon alley while holding outer shadows rich.",
      },
      depthOfField: {
        enabled: false,
        focusX: 0.5,
        focusY: 0.5,
        radiusX: 0.3,
        radiusY: 0.3,
        blurStrength: 0,
        protectSkin: false,
        reason: "Street architecture and pedestrians kept crisp front-to-back.",
      },
      controls: {
        brightness: 2,
        contrast: 8,
        blackPoint: 8,
        whitePoint: 4,
        highlights: -10,
        shadows: 8,
        vignette: 8,
        saturation: 6,
        warmth: 4,
        tint: -2,
        skinTone: 4,
        blueTone: 12,
        hueShiftDeg: 0,
        pop: 12,
        dehaze: 10,
        straightenDeg: 0.4,
        verticalKeystone: 10,
        horizontalKeystone: 0,
      },
      appliedRules: [
        {
          ruleId: "C2",
          category: "Geometry",
          rule: "Architectural Vertical Rectification",
          action: "Vertical Keystone +10, Level +0.4°",
          reason: "Corrects upward-tilted converging facades so alley walls stand upright and authoritative.",
        },
        {
          ruleId: "C5",
          category: "Composition",
          rule: "Symmetry & 1-Point Corridor Protected",
          action: "Centered 90% × 84% framing",
          reason: "Honors centered street perspective rather than forcing an off-center thirds crop.",
        },
        {
          ruleId: "C6",
          category: "Composition",
          rule: "Leading Lines Focus",
          action: "Alley Glow +10 / Clarity +16",
          reason: "Concentrates visual energy along the illuminated storefronts and wet cobblestone reflections.",
        },
        {
          ruleId: "L7",
          category: "Lighting",
          rule: "Night Twilight Sky Depth",
          action: "Twilight Sky ND -16 / Dehaze +14",
          reason: "Keeps upper night sky deep velvety indigo — never muddy grey daytime exposure.",
        },
        {
          ruleId: "W6",
          category: "Color",
          rule: "Mixed Neon & Blue-Hour Harmony",
          action: "Blues Lum -14 / Sat +18, Cyans -10",
          reason: "Separates cool blue twilight from glowing amber signs without blowing specular highlights (L3).",
        },
        {
          ruleId: "S4",
          category: "Story",
          rule: "Indigo & Amber Dual-Light Story",
          action: "Split-Tone Shadows 232° / Hi 48°",
          reason: "Preserves crisp front-to-back street depth (D5 restrained) with rich cinema atmosphere.",
        },
      ],
    });
  }

  // Landscape / coastal / general
  return sanitizeAiRecipe({
    look: "GOLDEN",
    brilliance: 0.06,
    summary:
      "I leveled the tilted coastline (C1) and framed it cleanly onto the Rule-of-Thirds proportion (C3), dropped a Graduated Sky ND filter across the bright clouds (T6), anchored the foreground headland for 3-plane depth (D4), and sculpted azure ocean & emerald grass in HSL (W3/S4).",
    composition: {
      sceneType: "landscape",
      subjectX: 0.52,
      subjectY: 0.58,
      gazeDirection: "none",
      horizonY: s.horizon_y > 0.1 ? s.horizon_y : 0.47,
    },
    crop: {
      enabled: true,
      x: 0.04,
      y: 0.04,
      width: 0.90,
      height: 0.84,
      ruleApplied: "Horizon Thirds Framing",
      reason: "Moves the coastline cleanly onto a Rule-of-Thirds proportion separating dramatic sky from foreground cliffs.",
    },
    darkroom: {
      linearMasks: [
        {
          enabled: true,
          label: "Graduated Sky ND",
          startX: 0.5,
          startY: 0.0,
          endX: 0.5,
          endY: 0.48,
          exposure: -18,
          contrast: 10,
          highlights: -20,
          shadows: 0,
          warmth: 8,
          saturation: 10,
          dehaze: 22,
        },
        {
          enabled: true,
          label: "Foreground Anchor",
          startX: 0.5,
          startY: 1.0,
          endX: 0.5,
          endY: 0.78,
          exposure: -10,
          contrast: 6,
          highlights: 0,
          shadows: 6,
          warmth: 4,
          saturation: 4,
          dehaze: 0,
        },
      ],
      radialMasks: [
        {
          enabled: true,
          label: "Sunlit Cliff Detail",
          x: 0.44,
          y: 0.64,
          radiusX: 0.34,
          radiusY: 0.22,
          feather: 0.72,
          invert: false,
          exposure: 8,
          shadows: 16,
          highlights: -4,
          warmth: 8,
          saturation: 6,
          clarity: 16,
        },
      ],
      hsl: {
        reds: { hue: 4, sat: 8, lum: -4 },
        oranges: { hue: 2, sat: 8, lum: 2 },
        yellows: { hue: -6, sat: 8, lum: -6 },
        greens: { hue: 10, sat: -4, lum: -12 },
        cyans: { hue: 4, sat: 10, lum: -12 },
        blues: { hue: 4, sat: 16, lum: -18 },
        purples: { hue: 0, sat: 6, lum: -6 },
        magentas: { hue: 0, sat: 0, lum: 0 },
      },
      colorGrade: {
        enabled: true,
        shadowsHueDeg: 218,
        shadowsStrength: 10,
        highlightsHueDeg: 54,
        highlightsStrength: 14,
        balance: 10,
      },
    },
    spotlight: {
      enabled: true,
      x: 0.52,
      y: 0.56,
      radiusX: 0.42,
      radiusY: 0.32,
      subjectLift: 8,
      backgroundDim: 10,
      reason: "Subtly guides attention toward the sunlit coastal horizon.",
    },
    depthOfField: {
      enabled: false,
      focusX: 0.5,
      focusY: 0.5,
      radiusX: 0.4,
      radiusY: 0.4,
      blurStrength: 0,
      protectSkin: false,
      reason: "Coastal landscapes stay razor-sharp from cliff grass to distant clouds.",
    },
    controls: {
      brightness: 4,
      contrast: 8,
      blackPoint: 6,
      whitePoint: 4,
      highlights: -8,
      shadows: 10,
      vignette: 4,
      saturation: 6,
      warmth: 6,
      tint: 0,
      skinTone: 0,
      blueTone: 10,
      hueShiftDeg: 0,
      pop: 10,
      dehaze: 12,
      straightenDeg: Math.abs(tilt) >= 0.5 ? 0 : 0.8,
      verticalKeystone: 0,
      horizontalKeystone: 0,
    },
    appliedRules: [
      {
        ruleId: "C1",
        category: "Geometry",
        rule: "Optical Horizon Leveling",
        action: Math.abs(tilt) >= 0.5 ? `Auto-leveled ${tilt.toFixed(1)}°` : "Level +0.8°",
        reason: "Levels the ocean horizon mathematically with zero black borders.",
      },
      {
        ruleId: "C3",
        category: "Composition",
        rule: "Horizon Thirds Framing",
        action: "Crop 90% × 84%",
        reason: "Places the shoreline cleanly along classic Rule-of-Thirds proportions.",
      },
      {
        ruleId: "T6",
        category: "Tone",
        rule: "Graduated Sky ND & Cloud Texture",
        action: "Sky ND -18 / Hi -20 / Dehaze +22",
        reason: "Recovers dramatic sunset clouds without darkening the coastal cliff below.",
      },
      {
        ruleId: "D4",
        category: "Depth",
        rule: "3-Plane Foreground / Midground / Sky Depth",
        action: "FG Anchor -10, Sunlit Cliff Sh +16",
        reason: "Anchors the bottom edge and reveals sunlit headland micro-detail while keeping landscape sharp (D5 off).",
      },
      {
        ruleId: "W3",
        category: "Color",
        rule: "Coastal Azure & Foliage HSL",
        action: "Blues Lum -18, Greens +10° / Lum -12",
        reason: "Deepens ocean azure and tames neon coastal grass into true natural emerald.",
      },
      {
        ruleId: "S4",
        category: "Story",
        rule: "Champagne & Slate Golden Split-Tone",
        action: "Shadows 218° · Highlights 54°",
        reason: "Elevates warm golden light against cool ocean shadows with authentic daylight restraint (S6).",
      },
    ],
  });
}

function hasAnyHsl(hsl) {
  if (!hsl) return false;
  return Object.values(hsl).some((b) => b && (Math.abs(b.hue || 0) >= 1 || Math.abs(b.sat || 0) >= 1 || Math.abs(b.lum || 0) >= 1));
}

function applyAiRecipeToState(recipe, metaLabel) {
  if (!state.preAiSnapshot) {
    state.preAiSnapshot = {
      look: state.look,
      brilliance: state.brilliance,
      ruleToggles: { ...state.ruleToggles },
      delta: { ...state.delta },
    };
  }
  state.aiRecipe = recipe;
  state.aiMetaBaseLabel = metaLabel || "Human Darkroom";
  state.aiStrength = 1.0;
  if (aiStrengthSlider) aiStrengthSlider.value = "100";
  if (aiStrengthVal) aiStrengthVal.textContent = "100%";

  state.look = recipe.look;
  state.brilliance = recipe.brilliance;
  state.ruleToggles = { ...recipe.ruleToggles };
  state.delta = { ...recipe.delta };

  const hasMasks =
    (recipe.darkroom?.linearMasks?.length || 0) > 0 || (recipe.darkroom?.radialMasks?.length || 0) > 0;
  const hasGrade = hasAnyHsl(recipe.darkroom?.hsl) || Boolean(recipe.darkroom?.colorGrade?.enabled);
  const hasPersp =
    Math.abs(recipe.delta?.verticalKeystone || 0) >= 1 || Math.abs(recipe.delta?.horizontalKeystone || 0) >= 1;

  state.applyAiCrop = Boolean(recipe.crop?.enabled);
  state.applyAiMasks = hasMasks;
  state.applyAiGrade = hasGrade;
  state.applyAiPerspective = hasPersp;
  state.applyAiSpotlight = Boolean(recipe.spotlight?.enabled);
  state.applyAiDof = Boolean(recipe.depthOfField?.enabled);

  applyAiCropChk.checked = state.applyAiCrop;
  applyAiCropChk.disabled = !recipe.crop?.enabled;
  applyAiMasksChk.checked = state.applyAiMasks;
  applyAiMasksChk.disabled = !hasMasks;
  applyAiGradeChk.checked = state.applyAiGrade;
  applyAiGradeChk.disabled = !hasGrade;
  applyAiPerspectiveChk.checked = state.applyAiPerspective;
  applyAiPerspectiveChk.disabled = !hasPersp;
  applyAiSpotlightChk.checked = state.applyAiSpotlight;
  applyAiSpotlightChk.disabled = !recipe.spotlight?.enabled;
  applyAiDofChk.checked = state.applyAiDof;
  applyAiDofChk.disabled = !recipe.depthOfField?.enabled;
  showCropBoxChk.checked = state.showGuides;

  // Automatically reveal Side-by-Side when any framing/geometry/mask rule fires
  if ((state.applyAiCrop || state.applyAiPerspective || state.applyAiMasks) && state.viewMode === "wipe") {
    setViewMode("split");
  }

  syncControlsUiFromState();
  renderAiRecipeCard(recipe, state.aiMetaBaseLabel);
  scheduleRender(0);
}

function renderAiRecipeCard(recipe, metaLabel) {
  if (!recipe) {
    aiResultSection.classList.add("hidden");
    return;
  }
  aiResultSection.classList.remove("hidden");
  aiMetaBadge.textContent = metaLabel || "";
  aiSummaryBox.textContent = recipe.summary;

  const hasCrop = Boolean(recipe.crop?.enabled);
  const maskCnt = (recipe.darkroom?.linearMasks?.length || 0) + (recipe.darkroom?.radialMasks?.length || 0);
  aiCropControls.classList.remove("hidden");
  aiCropRuleLabel.textContent = hasCrop
    ? recipe.crop.ruleApplied || "Darkroom Layers"
    : "Human Darkroom Layers";
  aiCropDimsLabel.textContent =
    maskCnt > 0
      ? `${maskCnt} local mask${maskCnt > 1 ? "s" : ""}`
      : hasCrop
        ? `${Math.round(recipe.crop.width * 100)}% × ${Math.round(recipe.crop.height * 100)}%`
        : recipe.composition?.sceneType || "active";
  aiCropReason.textContent =
    (hasCrop && recipe.crop.reason) ||
    recipe.spotlight?.reason ||
    recipe.depthOfField?.reason ||
    "Toggle each human darkroom layer independently or dial Edit Strength to taste.";

  aiAppliedRulesList.innerHTML = "";
  for (const r of recipe.appliedRules || []) {
    const cat = (r.category || "Color").toLowerCase();
    const idPill = r.ruleId ? `<span class="r57-id-tag">${escapeHtml(r.ruleId)}</span>` : "";
    const card = document.createElement("div");
    card.className = "ai-rule-card";
    card.innerHTML = `
      <div class="ai-rule-top">
        <span>${idPill}<span class="cat-badge cat-${escapeHtml(cat)}">${escapeHtml(r.category || "Rule")}</span><strong>${escapeHtml(r.rule)}</strong></span>
        <span class="ai-rule-action">${escapeHtml(r.action)}</span>
      </div>
      ${r.reason ? `<p class="ai-rule-reason">${escapeHtml(r.reason)}</p>` : ""}
    `;
    aiAppliedRulesList.appendChild(card);
  }

  const displayJson = {
    mode: "human-darkroom-57-rules-non-generative",
    look: recipe.look,
    brilliance: recipe.brilliance,
    composition: recipe.composition,
    crop: recipe.crop,
    darkroom: recipe.darkroom,
    spotlight: recipe.spotlight,
    depthOfField: recipe.depthOfField,
    controls: recipe.delta,
    appliedRules: recipe.appliedRules,
  };
  aiRawJsonPre.textContent = JSON.stringify(displayJson, null, 2);
}

function escapeHtml(str) {
  return String(str || "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

function clearAiRecipe(restorePrevious = false) {
  if (restorePrevious && state.preAiSnapshot) {
    state.look = state.preAiSnapshot.look;
    state.brilliance = state.preAiSnapshot.brilliance;
    state.ruleToggles = { ...state.preAiSnapshot.ruleToggles };
    state.delta = { ...state.preAiSnapshot.delta };
  }
  state.aiRecipe = null;
  state.aiMetaBaseLabel = "";
  state.preAiSnapshot = null;
  state.aiStrength = 1.0;
  state.applyAiCrop = false;
  state.applyAiMasks = false;
  state.applyAiGrade = false;
  state.applyAiPerspective = false;
  state.applyAiSpotlight = false;
  state.applyAiDof = false;
  renderAiRecipeCard(null, "");
  syncControlsUiFromState();
}

function switchRailTab(tabKey) {
  document.querySelectorAll(".rail-tab").forEach((t) => {
    t.classList.toggle("active", t.dataset.tab === tabKey);
  });
  document.querySelectorAll(".rail-panel").forEach((p) => {
    p.classList.toggle("active", p.id === `tab-${tabKey}`);
  });
}

async function triggerLiveGeminiDirect() {
  if (state.aiBusy || !state.sourceBitmap) return;
  switchRailTab("ai");

  if (!state.geminiApiKey) {
    apiKeyEditor.classList.remove("hidden");
    apiKeyCompact.classList.add("hidden");
    geminiKeyInput.focus();
    showToast("Paste your Gemini API key first (or click 'Preview Human Darkroom Edit').");
    return;
  }

  state.aiBusy = true;
  runAiBtn.disabled = true;
  topAiDirectBtn.disabled = true;
  runAiBtn.textContent = "Checking all 57 rules & crafting edit…";
  statusSpinner.classList.remove("hidden");

  try {
    const jpegBase64 = encodePreviewJpegBase64();
    const recipe = await requestAiPhotoRecipe({
      apiKey: state.geminiApiKey,
      model: state.geminiModel,
      jpegBase64,
      sceneSummary: state.lastReport?.sceneSummary || null,
      signals57: state.lastReport?.signals57 || null,
      imageWidth: state.fullWidth,
      imageHeight: state.fullHeight,
    });
    applyAiRecipeToState(recipe, `${recipe.model} · ${(recipe.aiElapsedMs / 1000).toFixed(1)}s`);
    showToast("Human Darkroom AI applied relevant rules from the 57-Rule Book — 100% original pixels!");
  } catch (err) {
    showToast(err.message || String(err));
  } finally {
    state.aiBusy = false;
    runAiBtn.disabled = false;
    topAiDirectBtn.disabled = false;
    runAiBtn.textContent = "✦ Edit Like a Master Human (Gemini AI)";
    statusSpinner.classList.add("hidden");
  }
}

runAiBtn.addEventListener("click", triggerLiveGeminiDirect);
topAiDirectBtn.addEventListener("click", triggerLiveGeminiDirect);

demoAiBtn.addEventListener("click", () => {
  if (!state.sourceBitmap) return;
  const demo = buildSampleDemoRecipe();
  applyAiRecipeToState(demo, "Human Darkroom");
  showToast("Applied 57-Rule Book + Human Darkroom AI edit (ND, Brushes, 8-Band HSL, Split-Tone)!");
});

aiStrengthSlider.addEventListener("input", () => {
  const pct = Number(aiStrengthSlider.value);
  state.aiStrength = pct / 100;
  aiStrengthVal.textContent = `${pct}%`;
  scheduleRender(40);
});
aiStrengthSlider.addEventListener("dblclick", () => {
  aiStrengthSlider.value = "100";
  state.aiStrength = 1.0;
  aiStrengthVal.textContent = "100%";
  scheduleRender(0);
});

applyAiCropChk.addEventListener("change", () => {
  state.applyAiCrop = applyAiCropChk.checked;
  scheduleRender(0);
});

applyAiMasksChk.addEventListener("change", () => {
  state.applyAiMasks = applyAiMasksChk.checked;
  scheduleRender(0);
});

applyAiGradeChk.addEventListener("change", () => {
  state.applyAiGrade = applyAiGradeChk.checked;
  scheduleRender(0);
});

applyAiPerspectiveChk.addEventListener("change", () => {
  state.applyAiPerspective = applyAiPerspectiveChk.checked;
  scheduleRender(0);
});

applyAiSpotlightChk.addEventListener("change", () => {
  state.applyAiSpotlight = applyAiSpotlightChk.checked;
  scheduleRender(0);
});

applyAiDofChk.addEventListener("change", () => {
  state.applyAiDof = applyAiDofChk.checked;
  scheduleRender(0);
});

function setShowGuides(enabled) {
  state.showGuides = Boolean(enabled);
  state.showCropBox = state.showGuides;
  if (showCropBoxChk) showCropBoxChk.checked = state.showGuides;
  if (guidesToggleBtn) {
    guidesToggleBtn.classList.toggle("active", state.showGuides);
    guidesToggleBtn.textContent = state.showGuides ? "Rule Guides: On" : "Rule Guides: Off";
  }
  redrawOriginalCanvases();
  redrawProcessedSplitCanvas();
}

showCropBoxChk.addEventListener("change", () => setShowGuides(showCropBoxChk.checked));
guidesToggleBtn.addEventListener("click", () => setShowGuides(!state.showGuides));

revertAiBtn.addEventListener("click", () => {
  clearAiRecipe(true);
  scheduleRender(0);
  showToast("Reverted AI Darkroom edit.");
});

// ---------------------------------------------------------------------------
// Image Loading (Local Files, URLs, Pending Context Menu, Samples)
// ---------------------------------------------------------------------------

function loadImageElement(src) {
  return new Promise((resolve, reject) => {
    const img = new Image();
    try {
      const resolved = new URL(src, window.location.href);
      if (resolved.origin !== window.location.origin && /^https?:$/.test(resolved.protocol)) {
        img.crossOrigin = "anonymous";
      }
    } catch (_) {
      // Relative or non-URL string: same-origin
    }
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error("Could not decode image."));
    img.src = src;
  });
}

async function fetchImageAsObjectUrl(srcUrl, sourceTabId = null) {
  try {
    const resp = await fetch(srcUrl, { credentials: "include" });
    if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
    const blob = await resp.blob();
    return URL.createObjectURL(blob);
  } catch (err) {
    if (typeof chrome !== "undefined" && chrome.runtime && sourceTabId != null) {
      const res = await chrome.runtime.sendMessage({
        type: "EXTRACT_TAB_IMAGE",
        tabId: sourceTabId,
        srcUrl,
      });
      if (res?.ok && res.dataUrl) return res.dataUrl;
    }
    throw err;
  }
}

function addToReel(entry) {
  const existing = state.reel.find((r) => r.id === entry.id);
  if (!existing) {
    state.reel.push(entry);
  }
  state.activeItemId = entry.id;
  renderFilmstrip();
}

function renderFilmstrip() {
  filmstrip.innerHTML = "";
  for (const item of state.reel) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = `reel-item${item.id === state.activeItemId ? " active" : ""}`;
    btn.title = item.name;

    const img = document.createElement("img");
    img.src = item.thumbUrl;
    img.alt = item.name;

    const cap = document.createElement("span");
    cap.className = "reel-caption";
    cap.textContent = item.name;

    btn.appendChild(img);
    btn.appendChild(cap);
    btn.addEventListener("click", () => {
      if (state.webcamStream) stopWebcam();
      activateImageFromUrl(item.sourceUrl, item.name, item.id);
    });
    filmstrip.appendChild(btn);
  }
}

function activeGuidesPayload() {
  const g = state.lastReport?.guides || null;
  if (!g) return null;
  const aiComp = state.aiRecipe?.composition;
  return {
    ...g,
    gazeDirection: aiComp?.gazeDirection && aiComp.gazeDirection !== "none" ? aiComp.gazeDirection : undefined,
    horizonNormY:
      aiComp && typeof aiComp.horizonY === "number" && aiComp.horizonY >= 0.05
        ? aiComp.horizonY
        : g.horizonNormY,
  };
}

function redrawOriginalCanvases() {
  if (!state.previewOrigRgba) return;
  const pw = state.previewWidth;
  const ph = state.previewHeight;
  const guides = activeGuidesPayload();
  const appliedCrop = guides?.cropRect?.enabled ? guides.cropRect : null;

  // 1. Wipe-stage original canvas: align to cropped region if cropped so 60fps wipe aligns 1:1
  if (appliedCrop) {
    const croppedOrig = cropRgba(state.previewOrigRgba, pw, ph, appliedCrop);
    originalCanvas.width = croppedOrig.width;
    originalCanvas.height = croppedOrig.height;
    originalCanvas
      .getContext("2d")
      .putImageData(new ImageData(croppedOrig.data, croppedOrig.width, croppedOrig.height), 0, 0);
  } else {
    originalCanvas.width = pw;
    originalCanvas.height = ph;
    originalCanvas
      .getContext("2d")
      .putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), pw, ph), 0, 0);
  }

  // 2. Side-by-Side original canvas: ALWAYS full uncropped original + live Rule Guides overlay!
  splitOrigCanvas.width = pw;
  splitOrigCanvas.height = ph;
  const sctx = splitOrigCanvas.getContext("2d");
  sctx.putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), pw, ph), 0, 0);
  drawOriginalGuides(sctx, pw, ph, guides, state.showGuides);
}

function redrawProcessedSplitCanvas() {
  if (!processedCanvas.width || !processedCanvas.height) return;
  splitProcCanvas.width = processedCanvas.width;
  splitProcCanvas.height = processedCanvas.height;
  const pctx = splitProcCanvas.getContext("2d");
  pctx.drawImage(processedCanvas, 0, 0);
  drawProcessedGuides(pctx, splitProcCanvas.width, splitProcCanvas.height, activeGuidesPayload(), state.showGuides);
}

async function activateImageFromUrl(url, name, reelId = null) {
  try {
    statusSpinner.classList.remove("hidden");
    // Reset previous photo's AI recipe cleanly when switching images
    clearAiRecipe(false);
    state.delta = { ...ZERO_CONTROLS };
    state.brilliance = 0;
    state.ruleToggles = { ...STUDIO_RULE_TOGGLES };
    syncControlsUiFromState();

    const img = await loadImageElement(url);
    state.sourceBitmap = img;
    state.sourceName = name;
    state.fullWidth = img.naturalWidth;
    state.fullHeight = img.naturalHeight;

    const scale = Math.min(1, PREVIEW_MAX_EDGE / Math.max(state.fullWidth, state.fullHeight));
    const pw = Math.max(1, Math.round(state.fullWidth * scale));
    const ph = Math.max(1, Math.round(state.fullHeight * scale));
    state.previewWidth = pw;
    state.previewHeight = ph;

    const off = document.createElement("canvas");
    off.width = pw;
    off.height = ph;
    const octx = off.getContext("2d", { willReadFrequently: true });
    octx.drawImage(img, 0, 0, pw, ph);
    state.previewOrigRgba = octx.getImageData(0, 0, pw, ph).data;

    redrawOriginalCanvases();

    fileNamePill.textContent = name;
    dimsPill.textContent =
      pw === state.fullWidth
        ? `${state.fullWidth}×${state.fullHeight}`
        : `${state.fullWidth}×${state.fullHeight} (preview ${pw}×${ph})`;

    addToReel({
      id: reelId || `img-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      name,
      sourceUrl: url,
      thumbUrl: url,
    });

    await renderProcessedPreview();
  } catch (err) {
    statusSpinner.classList.add("hidden");
    showToast(`Could not load photo: ${err.message || err}`);
  }
}

async function loadPendingFromExtensionStorage() {
  if (typeof chrome === "undefined" || !chrome.storage?.local) return false;
  const data = await chrome.storage.local.get("clickproPendingImage");
  const pending = data?.clickproPendingImage;
  if (!pending) return false;
  await chrome.storage.local.remove("clickproPendingImage");

  if (state.webcamStream) stopWebcam();
  if (pending.dataUrl) {
    await activateImageFromUrl(pending.dataUrl, pending.name || "web-photo.jpg");
    showToast("Loaded photo from Chrome — compare Side-by-Side or click ✨ AI Direct!");
    return true;
  }
  if (pending.srcUrl) {
    try {
      const localUrl = await fetchImageAsObjectUrl(pending.srcUrl, pending.sourceTabId);
      await activateImageFromUrl(localUrl, pending.name || "web-photo.jpg");
      showToast("Loaded photo from Chrome — compare Side-by-Side or click ✨ AI Direct!");
      return true;
    } catch (err) {
      showToast(`Couldn't fetch web image (${err.message}). Try dragging it directly into Studio.`);
      return false;
    }
  }
  return false;
}

// ---------------------------------------------------------------------------
// Engine Processing & Rendering
// ---------------------------------------------------------------------------

function currentOptions() {
  const s = state.aiRecipe ? state.aiStrength : 1.0;
  const delta = { ...state.delta };
  const ruleToggles = { ...state.ruleToggles };
  if (state.aiRecipe) {
    // Scale tonal/color/dehaze controls smoothly with Edit Strength slider while keeping geometry crisp
    for (const k of [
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
      "subjectLift",
    ]) {
      delta[k] = (delta[k] || 0) * s;
    }
    const aiHasPersp =
      Math.abs(state.aiRecipe.delta?.verticalKeystone || 0) >= 1 ||
      Math.abs(state.aiRecipe.delta?.horizontalKeystone || 0) >= 1;
    if (!state.applyAiPerspective) {
      delta.verticalKeystone = 0;
      delta.horizontalKeystone = 0;
      if (aiHasPersp) {
        ruleToggles.m9Perspective = false;
      }
    }
  }
  const activeCrop = state.aiRecipe
    ? state.aiRecipe.crop?.enabled && state.applyAiCrop
      ? { ...state.aiRecipe.crop, enabled: true }
      : { enabled: false, allowAutoFallback: false }
    : null;
  const activeSpotlight =
    state.aiRecipe?.spotlight?.enabled && state.applyAiSpotlight && s >= 0.02
      ? {
          ...state.aiRecipe.spotlight,
          enabled: true,
          subjectLift: Math.round((state.aiRecipe.spotlight.subjectLift || 0) * s),
          backgroundDim: Math.round((state.aiRecipe.spotlight.backgroundDim || 0) * s),
        }
      : null;
  const activeDof =
    state.aiRecipe?.depthOfField?.enabled && state.applyAiDof && s >= 0.02
      ? {
          ...state.aiRecipe.depthOfField,
          enabled: true,
          blurStrength: Math.round((state.aiRecipe.depthOfField.blurStrength || 0) * s),
        }
      : null;

  let activeDarkroom = null;
  if (state.aiRecipe?.darkroom && s >= 0.02 && (state.applyAiMasks || state.applyAiGrade)) {
    activeDarkroom = {
      strength: s,
      linearMasks: state.applyAiMasks ? state.aiRecipe.darkroom.linearMasks || [] : [],
      radialMasks: state.applyAiMasks ? state.aiRecipe.darkroom.radialMasks || [] : [],
      hsl: state.applyAiGrade ? state.aiRecipe.darkroom.hsl || null : null,
      colorGrade: state.applyAiGrade ? state.aiRecipe.darkroom.colorGrade || null : null,
    };
  }

  let activeAiAppliedRules = null;
  if (state.aiRecipe?.appliedRules && s >= 0.02) {
    activeAiAppliedRules = state.aiRecipe.appliedRules.filter((r) => {
      if (!state.applyAiCrop && (r.ruleId === "C3" || r.ruleId === "C4" || r.ruleId === "C9" || r.ruleId === "C12")) {
        return false;
      }
      return true;
    });
  }

  return {
    look: state.look,
    brilliance: state.aiRecipe ? state.brilliance * s : state.brilliance,
    autoLevelHorizon: ruleToggles.m6HorizonLevel && state.rule57.C1 !== false,
    ruleToggles,
    enable57Rules: true,
    rule57: { ...state.rule57 },
    delta,
    crop: activeCrop,
    darkroom: activeDarkroom,
    aiAppliedRules: activeAiAppliedRules,
    spotlight: activeSpotlight,
    depthOfField: activeDof,
  };
}

let rules57Explorer = null;

function scheduleRender(delayMs = 30) {
  clearTimeout(state.pendingDebounce);
  if (delayMs <= 0) {
    renderProcessedPreview();
  } else {
    state.pendingDebounce = setTimeout(renderProcessedPreview, delayMs);
  }
}

async function renderProcessedPreview() {
  if (!state.previewOrigRgba) return;
  const reqId = state.jobSeq + 1;
  statusSpinner.classList.remove("hidden");

  try {
    const res = await runEngineInWorker(
      state.previewOrigRgba,
      state.previewWidth,
      state.previewHeight,
      currentOptions(),
      true
    );
    if (res.id && res.id < state.jobSeq) return;

    const procRgba = new Uint8ClampedArray(res.rgbaBuffer);
    state.lastProcRgba = procRgba;
    state.lastProcWidth = res.width;
    state.lastProcHeight = res.height;
    state.lastAutoControls = res.autoControls;
    state.lastReport = res.report;

    // 1. Clean processed canvas (guide-free for Wipe & exports)
    processedCanvas.width = res.width;
    processedCanvas.height = res.height;
    processedCanvas.getContext("2d").putImageData(new ImageData(procRgba, res.width, res.height), 0, 0);

    // 2. Redraw both Side-by-Side canvases with live photography Rule Guides & Darkroom Mask Map
    redrawOriginalCanvases();
    redrawProcessedSplitCanvas();

    if (rules57Explorer) {
      rules57Explorer.updateReport(res.report.rules57, res.report.summary57);
    }

    if (state.aiRecipe && res.report.summary57) {
      const base = state.aiMetaBaseLabel || "Human Darkroom";
      aiMetaBadge.textContent = `${base} · ${res.report.summary57.appliedCount}/57 Rules · Gasp ${res.report.summary57.gaspScore}`;
    }

    // 3. Summarize active non-color & darkroom rules in toolbar pill
    const nonColorTags = [];
    if (res.report.cropMeta?.enabled) {
      nonColorTags.push(res.report.cropMeta.ruleApplied || "Crop");
    } else if (res.report.signals57?.hasSymmetryOverride && state.rule57.C5 !== false) {
      nonColorTags.push("C5 Symmetry Kept");
    }
    const maskCnt =
      (res.report.appliedDarkroom?.linearCount || 0) + (res.report.appliedDarkroom?.radialCount || 0);
    if (maskCnt > 0) {
      nonColorTags.push(`${maskCnt} Darkroom Mask${maskCnt > 1 ? "s" : ""}`);
    } else if (res.report.applied57Ops?.skyDensityApplied) {
      nonColorTags.push("T6 Sky ND");
    }
    if (Math.abs(res.report.appliedKeystone?.vertical || 0) >= 2) {
      nonColorTags.push(`Perspective V${res.report.appliedKeystone.vertical > 0 ? "+" : ""}${res.report.appliedKeystone.vertical}`);
    }
    if (Math.abs(res.report.appliedHorizonDeg || 0) >= 0.4) {
      nonColorTags.push(`Level ${res.report.appliedHorizonDeg > 0 ? "+" : ""}${res.report.appliedHorizonDeg.toFixed(1)}°`);
    }
    if (res.report.appliedDof) {
      nonColorTags.push("Depth Focus");
    }
    if (nonColorTags.length > 0) {
      cropActivePill.textContent = nonColorTags.slice(0, 2).join(" · ");
      cropActivePill.classList.remove("hidden");
    } else {
      cropActivePill.classList.add("hidden");
    }

    timingPill.textContent = `${res.report.elapsedMs} ms`;
    syncAutoControlBadges(res.autoControls);
    renderInspectPanel(res.report, res.origHist, res.procHist);
    updateWipeVisuals();
  } catch (err) {
    showToast(`Processing error: ${err.message || err}`);
  } finally {
    if (reqId >= state.jobSeq) {
      statusSpinner.classList.add("hidden");
    }
  }
}

function renderInspectPanel(report, origHist, procHist) {
  rulesFiredList.innerHTML = "";
  const rules = report?.rules || [];
  if (rules.length === 0) {
    rulesFiredList.innerHTML = `<div class="panel-note">All automatic rules bypassed (raw pass-through).</div>`;
  } else {
    for (const r of rules) {
      const pct = Math.round((r.strength || 0) * 100);
      const cat = (r.category || "Color").toLowerCase();
      const rightLabel = r.detail ? `${r.detail}` : `${pct}%`;
      const div = document.createElement("div");
      div.className = "rule-bar-item";
      div.innerHTML = `
        <div class="rule-bar-head">
          <span><span class="cat-badge cat-${escapeHtml(cat)}">${escapeHtml(r.category || "Rule")}</span><strong>${escapeHtml(r.id)}</strong> · ${escapeHtml(r.label)}</span>
          <span class="mono-val">${escapeHtml(rightLabel)}</span>
        </div>
        <div class="rule-bar-track"><div class="rule-bar-fill" style="width:${pct}%"></div></div>
      `;
      rulesFiredList.appendChild(div);
    }
  }

  if (origHist && procHist) {
    drawHistogram(origHist, procHist);
  }

  const s = report?.sceneSummary;
  if (!s) return;
  const rows = [
    ["Subject pos.", `(${s.subject_x}, ${s.subject_y})`],
    ["Looking gaze X", s.gaze_bias_x],
    ["Edge clutter", `${Math.round((s.edge_clutter || 0) * 100)}%`],
    ["Horizon tilt", `${s.detected_horizon_deg}° → ${s.applied_horizon_deg}°`],
    ["Perspective V", `${s.detected_keystone_v || 0} → ${s.applied_keystone_v || 0}`],
    ["Subject conf.", `${Math.round(s.subject_confidence * 100)}%`],
    ["Black floor (p1 L)", s.p1_L],
    ["Midtone (p50 L)", s.p50_L],
    ["Highlight (p99 L)", s.p99_L],
    ["Illuminant CCT", `${s.cct_kelvin} K`],
    ["Skin coverage", `${(s.skin_coverage * 100).toFixed(1)}%`],
    ["WB gains (R/G/B)", s.wb_gains.join(" / ")],
  ];
  telemetryGrid.innerHTML = rows
    .map(
      ([k, v]) => `<div class="tel-card"><div class="tel-key">${k}</div><div class="tel-val">${v}</div></div>`
    )
    .join("");
}

function drawHistogram(origHist, procHist) {
  const ctx = histogramCanvas.getContext("2d");
  const w = histogramCanvas.width;
  const h = histogramCanvas.height;
  ctx.clearRect(0, 0, w, h);

  let maxVal = 1;
  for (let i = 2; i < 254; i++) {
    if (origHist.l[i] > maxVal) maxVal = origHist.l[i];
    if (procHist.l[i] > maxVal) maxVal = procHist.l[i];
  }

  ctx.strokeStyle = "rgba(255,255,255,0.06)";
  ctx.lineWidth = 1;
  for (let gx = 1; gx < 4; gx++) {
    const x = (gx * w) / 4;
    ctx.beginPath();
    ctx.moveTo(x, 0);
    ctx.lineTo(x, h);
    ctx.stroke();
  }

  const drawCurve = (arr, fillStyle, strokeStyle) => {
    ctx.beginPath();
    ctx.moveTo(0, h);
    for (let i = 0; i < 256; i++) {
      const x = (i / 255) * w;
      const y = h - Math.min(1, arr[i] / maxVal) * (h - 8);
      ctx.lineTo(x, y);
    }
    ctx.lineTo(w, h);
    ctx.closePath();
    if (fillStyle) {
      ctx.fillStyle = fillStyle;
      ctx.fill();
    }
    if (strokeStyle) {
      ctx.strokeStyle = strokeStyle;
      ctx.lineWidth = 1.4;
      ctx.stroke();
    }
  };

  drawCurve(origHist.l, "rgba(130, 140, 160, 0.25)", "rgba(155, 165, 185, 0.65)");
  drawCurve(procHist.r, "rgba(255, 100, 100, 0.14)", null);
  drawCurve(procHist.g, "rgba(100, 230, 140, 0.14)", null);
  drawCurve(procHist.b, "rgba(100, 175, 255, 0.14)", null);
  drawCurve(procHist.l, "rgba(242, 208, 128, 0.28)", "#f2d080");
}

// ---------------------------------------------------------------------------
// View Modes & 60 fps Before/After Wipe
// ---------------------------------------------------------------------------

function updateWipeVisuals() {
  if (state.viewMode === "split") {
    compareStage.classList.add("hidden");
    splitStage.classList.remove("hidden");
    return;
  }
  splitStage.classList.add("hidden");
  compareStage.classList.remove("hidden");

  let frac = state.wipeFraction;
  if (state.peekingOriginal || state.viewMode === "original") frac = 1.0;
  else if (state.viewMode === "processed") frac = 0.0;

  const pct = frac * 100;
  originalClip.style.clipPath = `inset(0 ${100 - pct}% 0 0)`;
  wipeLine.style.left = `${pct}%`;

  const showDivider = state.viewMode === "wipe" && !state.peekingOriginal;
  wipeLine.classList.toggle("hidden", !showDivider);
  tagOriginal.classList.toggle("hidden", frac < 0.12);
  tagClickPro.classList.toggle("hidden", frac > 0.88);
}

let draggingWipe = false;
function updateWipeFromPointer(clientX) {
  const rect = compareStage.getBoundingClientRect();
  if (rect.width <= 0) return;
  let f = (clientX - rect.left) / rect.width;
  f = Math.max(0.02, Math.min(0.98, f));
  if (Math.abs(f - 0.5) < 0.018) f = 0.5;
  state.wipeFraction = f;
  if (state.viewMode !== "wipe") {
    setViewMode("wipe");
  } else {
    updateWipeVisuals();
  }
}

compareStage.addEventListener("pointerdown", (e) => {
  if (e.button !== 0) return;
  draggingWipe = true;
  compareStage.setPointerCapture(e.pointerId);
  updateWipeFromPointer(e.clientX);
});
compareStage.addEventListener("pointermove", (e) => {
  if (!draggingWipe) return;
  updateWipeFromPointer(e.clientX);
});
compareStage.addEventListener("pointerup", () => {
  draggingWipe = false;
});
compareStage.addEventListener("pointercancel", () => {
  draggingWipe = false;
});

function setViewMode(mode) {
  state.viewMode = mode;
  document.querySelectorAll(".seg-btn").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.view === mode);
  });
  updateWipeVisuals();
}

document.querySelectorAll(".seg-btn").forEach((btn) => {
  btn.addEventListener("click", () => setViewMode(btn.dataset.view));
});

function setPeek(active) {
  state.peekingOriginal = active;
  peekOriginalBtn.classList.toggle("active", active);
  updateWipeVisuals();
}
peekOriginalBtn.addEventListener("pointerdown", () => setPeek(true));
peekOriginalBtn.addEventListener("pointerup", () => setPeek(false));
peekOriginalBtn.addEventListener("pointerleave", () => setPeek(false));

window.addEventListener("keydown", (e) => {
  const tag = document.activeElement?.tagName;
  if (e.code === "Space" && tag !== "INPUT" && tag !== "BUTTON" && tag !== "SELECT") {
    e.preventDefault();
    if (!state.peekingOriginal) setPeek(true);
  }
});
window.addEventListener("keyup", (e) => {
  if (e.code === "Space" && state.peekingOriginal) {
    setPeek(false);
  }
});

// ---------------------------------------------------------------------------
// Rail Tabs, Looks, Brilliance & Rule Toggles
// ---------------------------------------------------------------------------

document.querySelectorAll(".rail-tab").forEach((tab) => {
  tab.addEventListener("click", () => switchRailTab(tab.dataset.tab));
});

document.querySelectorAll(".look-btn").forEach((btn) => {
  btn.addEventListener("click", () => {
    state.look = btn.dataset.look;
    document.querySelectorAll(".look-btn").forEach((b) => b.classList.toggle("active", b === btn));
    scheduleRender(0);
  });
});

brillianceSlider.addEventListener("input", () => {
  state.brilliance = Number(brillianceSlider.value);
  brillianceVal.textContent = (state.brilliance > 0 ? "+" : "") + state.brilliance.toFixed(2);
  scheduleRender(35);
});
brillianceSlider.addEventListener("dblclick", () => {
  state.brilliance = 0;
  brillianceSlider.value = "0";
  brillianceVal.textContent = "0.00";
  scheduleRender(0);
});

allRulesOnBtn.addEventListener("click", () => {
  state.ruleToggles = { ...STUDIO_RULE_TOGGLES };
  if (rules57Explorer) rules57Explorer.setAll(true);
  syncControlsUiFromState();
  scheduleRender(0);
});

allRulesOffBtn.addEventListener("click", () => {
  for (const k of Object.keys(state.ruleToggles)) state.ruleToggles[k] = false;
  if (rules57Explorer) rules57Explorer.setAll(false);
  syncControlsUiFromState();
  scheduleRender(0);
});

resetAdjustBtn.addEventListener("click", resetAdjustments);

// ---------------------------------------------------------------------------
// File Picker & Drag-and-Drop
// ---------------------------------------------------------------------------

function handleFiles(fileList) {
  const files = Array.from(fileList || []).filter((f) => f.type.startsWith("image/"));
  if (files.length === 0) return;
  if (state.webcamStream) stopWebcam();

  files.forEach((file, index) => {
    const objUrl = URL.createObjectURL(file);
    const id = `local-${Date.now()}-${index}`;
    if (index === 0) {
      activateImageFromUrl(objUrl, file.name, id);
    } else {
      state.reel.push({ id, name: file.name, sourceUrl: objUrl, thumbUrl: objUrl });
      renderFilmstrip();
    }
  });
  if (files.length > 1) {
    showToast(`Loaded ${files.length} photos into Test Reel.`);
  }
}

fileInput.addEventListener("change", (e) => {
  handleFiles(e.target.files);
  fileInput.value = "";
});

let dragDepth = 0;
viewport.addEventListener("dragenter", (e) => {
  e.preventDefault();
  dragDepth++;
  dropOverlay.classList.remove("hidden");
});
viewport.addEventListener("dragover", (e) => e.preventDefault());
viewport.addEventListener("dragleave", () => {
  dragDepth = Math.max(0, dragDepth - 1);
  if (dragDepth === 0) dropOverlay.classList.add("hidden");
});
viewport.addEventListener("drop", (e) => {
  e.preventDefault();
  dragDepth = 0;
  dropOverlay.classList.add("hidden");
  handleFiles(e.dataTransfer?.files);
});

// ---------------------------------------------------------------------------
// Live Webcam Tester
// ---------------------------------------------------------------------------

const camOffscreen = document.createElement("canvas");
let camBusy = false;

async function startWebcam() {
  try {
    const stream = await navigator.mediaDevices.getUserMedia({
      video: { width: { ideal: 1280 }, height: { ideal: 720 } },
      audio: false,
    });
    state.webcamStream = stream;
    webcamVideo.srcObject = stream;
    await webcamVideo.play();

    compareStage.classList.add("hidden");
    splitStage.classList.add("hidden");
    webcamStage.classList.remove("hidden");
    webcamBtn.textContent = "Webcam On";

    const loop = async () => {
      if (!state.webcamStream) return;
      if (!camBusy && webcamVideo.videoWidth > 0) {
        camBusy = true;
        try {
          const vw = webcamVideo.videoWidth;
          const vh = webcamVideo.videoHeight;
          const s = Math.min(1, 420 / Math.max(vw, vh));
          const cw = Math.max(16, Math.round(vw * s));
          const ch = Math.max(16, Math.round(vh * s));
          camOffscreen.width = cw;
          camOffscreen.height = ch;
          const octx = camOffscreen.getContext("2d", { willReadFrequently: true });
          octx.drawImage(webcamVideo, 0, 0, cw, ch);
          const rgba = octx.getImageData(0, 0, cw, ch).data;
          const baseOpts = currentOptions();
          const res = await runEngineInWorker(
            rgba,
            cw,
            ch,
            {
              ...baseOpts,
              enable57Rules: false,
              rule57: null,
              autoLevelHorizon: false,
              crop: null,
              depthOfField: null,
              ruleToggles: { ...baseOpts.ruleToggles, m8AutoCompose: false, m9Perspective: false, m10DepthFocus: false },
            },
            false
          );
          if (state.webcamStream) {
            webcamCanvas.width = res.width;
            webcamCanvas.height = res.height;
            webcamCanvas
              .getContext("2d")
              .putImageData(new ImageData(new Uint8ClampedArray(res.rgbaBuffer), res.width, res.height), 0, 0);
            timingPill.textContent = `Live ${res.report.elapsedMs} ms`;
          }
        } catch (_) {
          // Ignore transient frame drop
        } finally {
          camBusy = false;
        }
      }
      state.webcamRafId = requestAnimationFrame(loop);
    };
    state.webcamRafId = requestAnimationFrame(loop);
  } catch (err) {
    showToast(`Webcam unavailable: ${err.message || err}`);
  }
}

function stopWebcam() {
  cancelAnimationFrame(state.webcamRafId);
  if (state.webcamStream) {
    state.webcamStream.getTracks().forEach((t) => t.stop());
    state.webcamStream = null;
  }
  webcamVideo.srcObject = null;
  webcamStage.classList.add("hidden");
  webcamBtn.textContent = "Webcam";
  updateWipeVisuals();
}

webcamBtn.addEventListener("click", () => {
  if (state.webcamStream) stopWebcam();
  else startWebcam();
});

stopWebcamBtn.addEventListener("click", stopWebcam);

snapWebcamBtn.addEventListener("click", () => {
  if (!state.webcamStream || webcamVideo.videoWidth <= 0) return;
  const snap = document.createElement("canvas");
  snap.width = webcamVideo.videoWidth;
  snap.height = webcamVideo.videoHeight;
  snap.getContext("2d").drawImage(webcamVideo, 0, 0);
  const dataUrl = snap.toDataURL("image/jpeg", 0.95);
  stopWebcam();
  const ts = new Date().toISOString().replace(/[:.]/g, "-").slice(11, 19);
  activateImageFromUrl(dataUrl, `webcam_${ts}.jpg`);
  showToast("Captured webcam frame — compare Side-by-Side or click ✨ AI Direct!");
});

// ---------------------------------------------------------------------------
// Exports (Full-Resolution Processed JPG & Side-by-Side Comparison PNG)
// ---------------------------------------------------------------------------

function triggerDownload(dataUrl, filename) {
  const a = document.createElement("a");
  a.href = dataUrl;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
}

exportJpgBtn.addEventListener("click", async () => {
  if (!state.sourceBitmap) return;
  exportJpgBtn.disabled = true;
  statusSpinner.classList.remove("hidden");
  showToast(`Rendering full ${state.fullWidth}×${state.fullHeight} JPEG…`);

  try {
    const fullCanvas = document.createElement("canvas");
    fullCanvas.width = state.fullWidth;
    fullCanvas.height = state.fullHeight;
    const fctx = fullCanvas.getContext("2d", { willReadFrequently: true });
    fctx.drawImage(state.sourceBitmap, 0, 0, state.fullWidth, state.fullHeight);
    const fullRgba = fctx.getImageData(0, 0, state.fullWidth, state.fullHeight).data;

    const res = await runEngineInWorker(fullRgba, state.fullWidth, state.fullHeight, currentOptions(), false);
    const outCanvas = document.createElement("canvas");
    outCanvas.width = res.width;
    outCanvas.height = res.height;
    outCanvas
      .getContext("2d")
      .putImageData(new ImageData(new Uint8ClampedArray(res.rgbaBuffer), res.width, res.height), 0, 0);

    const base = state.sourceName.replace(/\.[^.]+$/, "");
    triggerDownload(outCanvas.toDataURL("image/jpeg", 0.95), `clickpro_${base}.jpg`);
    showToast(`Saved full-res ${res.width}×${res.height} JPEG (${res.report.elapsedMs} ms)`);
  } catch (err) {
    showToast(`Export failed: ${err.message || err}`);
  } finally {
    exportJpgBtn.disabled = false;
    statusSpinner.classList.add("hidden");
  }
});

exportCompareBtn.addEventListener("click", () => {
  if (!state.lastProcRgba || !state.previewOrigRgba) return;
  const ow = state.previewWidth;
  const oh = state.previewHeight;
  const pw = processedCanvas.width;
  const ph = processedCanvas.height;
  const targetH = Math.max(oh, ph);
  const oDrawW = Math.round((ow * targetH) / oh);
  const pDrawW = Math.round((pw * targetH) / ph);
  const gap = 14;
  const pad = 16;

  // Render clean un-annotated original for export
  const cleanOrig = document.createElement("canvas");
  cleanOrig.width = ow;
  cleanOrig.height = oh;
  cleanOrig.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), ow, oh), 0, 0);

  const comp = document.createElement("canvas");
  comp.width = oDrawW + pDrawW + gap + pad * 2;
  comp.height = targetH + pad * 2 + 34;
  const ctx = comp.getContext("2d");
  ctx.fillStyle = "#0b0d12";
  ctx.fillRect(0, 0, comp.width, comp.height);

  ctx.drawImage(cleanOrig, pad, pad + 30, oDrawW, targetH);
  ctx.drawImage(processedCanvas, pad + oDrawW + gap, pad + 30, pDrawW, targetH);

  ctx.font = "600 16px -apple-system, BlinkMacSystemFont, Segoe UI, sans-serif";
  ctx.fillStyle = "#aeb7c7";
  ctx.fillText("Original", pad, pad + 20);
  ctx.fillStyle = "#f2d080";
  const label = state.aiRecipe ? `ClickPro Human Darkroom AI (${state.look.replace("_", " ")})` : `ClickPro All 57 Rules (${state.look.replace("_", " ")})`;
  ctx.fillText(label, pad + oDrawW + gap, pad + 20);

  const base = state.sourceName.replace(/\.[^.]+$/, "");
  triggerDownload(comp.toDataURL("image/png"), `clickpro_compare_${base}.png`);
  showToast("Saved Before/After comparison PNG!");
});

if (typeof chrome !== "undefined" && chrome.runtime?.onMessage) {
  chrome.runtime.onMessage.addListener((msg) => {
    if (msg?.type === "CLICKPRO_LOAD_PENDING") {
      loadPendingFromExtensionStorage();
    }
  });
}

// ---------------------------------------------------------------------------
// Initialization
// ---------------------------------------------------------------------------

async function init() {
  buildAdjustSliders();
  if (rules57Host) {
    rules57Explorer = createRules57Explorer({
      hostEl: rules57Host,
      rule57Map: state.rule57,
      onChange: () => {
        state.ruleToggles = { ...STUDIO_RULE_TOGGLES };
        scheduleRender(0);
      },
    });
  }
  await loadSavedAiSettings();

  for (const s of BUILTIN_SAMPLES) {
    state.reel.push({ id: s.id, name: s.name, sourceUrl: s.url, thumbUrl: s.url });
  }
  renderFilmstrip();

  const loadedPending = await loadPendingFromExtensionStorage();
  if (!loadedPending) {
    const first = BUILTIN_SAMPLES[0];
    await activateImageFromUrl(first.url, first.name, first.id);
  }
}

init();
