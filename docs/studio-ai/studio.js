import {
  STUDIO_RULE_TOGGLES,
  ZERO_CONTROLS,
  cropRgba,
  processRgba,
} from "./engine/clickpro-engine.js";
import { drawOriginalGuides, drawProcessedGuides } from "./engine/guides-overlay.js";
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
const applyAiCropChk = document.getElementById("applyAiCropChk");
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
  delta: { ...ZERO_CONTROLS },
  // AI Director state
  geminiApiKey: "",
  geminiModel: DEFAULT_GEMINI_MODEL,
  aiBusy: false,
  aiRecipe: null,
  applyAiCrop: true,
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
  const isPortrait = (s.skin_coverage || 0) >= 0.02;
  const tilt = s.detected_horizon_deg || 0;
  const sx = s.subject_x ?? 0.5;
  const sy = s.subject_y ?? 0.42;

  if (isPortrait) {
    const gazeDir = (s.gaze_bias_x || 0) < -0.05 ? "left" : "right";
    const cropX = gazeDir === "right" ? 0.10 : 0.04;
    return sanitizeAiRecipe({
      look: "GOLDEN",
      brilliance: 0.10,
      summary:
        "Reframed using Looking Room & Rule of Thirds (eyes on the upper power line with open space ahead of gaze), sculpted a directional subject spotlight (Dodge & Burn), added subtle shallow depth-of-field background softening, and lifted the grey veil with skin-safe color harmony.",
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
        y: 0.04,
        width: 0.84,
        height: 0.86,
        ruleApplied: "Looking Room & Rule of Thirds",
        reason: "Places the subject's eyes on the upper third while opening clean breathing space in front of their gaze.",
      },
      spotlight: {
        enabled: true,
        x: sx,
        y: sy,
        radiusX: 0.28,
        radiusY: 0.36,
        subjectLift: 18,
        backgroundDim: 22,
        reason: "Dodges subject face & upper torso while gently quieting cluttered edges.",
      },
      depthOfField: {
        enabled: true,
        focusX: sx,
        focusY: sy,
        radiusX: 0.25,
        radiusY: 0.35,
        blurStrength: 28,
        protectSkin: true,
        reason: "Keeps face & eyes tack-sharp while smoothly softening busy background texture.",
      },
      controls: {
        brightness: 6,
        contrast: 8,
        blackPoint: 6,
        whitePoint: 4,
        highlights: -6,
        shadows: 14,
        vignette: 8,
        saturation: 8,
        warmth: 10,
        tint: 0,
        skinTone: 10,
        blueTone: 0,
        hueShiftDeg: 3.0,
        pop: 10,
        dehaze: 8,
        straightenDeg: 0,
        verticalKeystone: 0,
        horizontalKeystone: 0,
      },
      appliedRules: [
        {
          category: "Composition",
          rule: "Looking Room & Rule of Thirds",
          action: "Crop 84% × 86%",
          reason: "Places eyes on the upper power line and trims distracting border space behind the subject.",
        },
        {
          category: "Depth",
          rule: "Optical Shallow Depth of Field",
          action: "Background Soften 28 (skin-protected)",
          reason: "Separates the portrait from background clutter with natural lens falloff.",
        },
        {
          category: "Lighting",
          rule: "Subject Spotlight (Dodge & Burn)",
          action: "Subject Lift +18, Background Dim -22",
          reason: "Draws the eye straight to the subject's expression with authentic darkroom light sculpting.",
        },
        {
          category: "Color",
          rule: "True Skin & Foliage Harmony",
          action: "Golden Look, Shadows +14, Hue +3.0°, Skin +10",
          reason: "Clears grey haze while protecting natural Fitzpatrick skin tone.",
        },
      ],
    });
  }

  if (isNight) {
    return sanitizeAiRecipe({
      look: "CRISP",
      brilliance: 0.06,
      summary:
        "Straightened converging street architecture with vertical keystone perspective (+10), trimmed excess upper sky to focus on glowing leading lines, placed a subject spotlight down the lit corridor, and restored deep twilight contrast.",
      composition: {
        sceneType: "night",
        subjectX: 0.5,
        subjectY: 0.56,
        gazeDirection: "none",
        horizonY: -1,
      },
      crop: {
        enabled: true,
        x: 0.04,
        y: 0.08,
        width: 0.90,
        height: 0.84,
        ruleApplied: "Leading Lines Focus",
        reason: "Trims empty dark sky so illuminated storefronts and street lines pull the viewer inward.",
      },
      spotlight: {
        enabled: true,
        x: 0.50,
        y: 0.54,
        radiusX: 0.30,
        radiusY: 0.34,
        subjectLift: 16,
        backgroundDim: 20,
        reason: "Accents the glowing alley vanishing point while framing dark outer edges.",
      },
      depthOfField: {
        enabled: false,
        focusX: 0.5,
        focusY: 0.5,
        radiusX: 0.3,
        radiusY: 0.3,
        blurStrength: 0,
        protectSkin: false,
        reason: "Wide street architecture kept sharp front-to-back.",
      },
      controls: {
        brightness: 4,
        contrast: 10,
        blackPoint: 10,
        whitePoint: 6,
        highlights: -10,
        shadows: 10,
        vignette: 10,
        saturation: 10,
        warmth: 6,
        tint: -2,
        skinTone: 6,
        blueTone: 18,
        hueShiftDeg: -2.0,
        pop: 16,
        dehaze: 14,
        straightenDeg: 0.5,
        verticalKeystone: 10,
        horizontalKeystone: 0,
      },
      appliedRules: [
        {
          category: "Geometry",
          rule: "Vertical Perspective Straightening",
          action: "Vertical Keystone +10, Level +0.5°",
          reason: "Corrects upward-tilted converging building walls so street facades stand vertically upright.",
        },
        {
          category: "Composition",
          rule: "Leading Lines Crop",
          action: "Crop 90% × 84%",
          reason: "Concentrates visual energy along the illuminated street corridor.",
        },
        {
          category: "Lighting",
          rule: "Vanishing-Point Spotlight",
          action: "Subject Lift +16, Background Dim -20",
          reason: "Guides the eye straight down the glowing street while preserving lantern highlight detail.",
        },
        {
          category: "Depth",
          rule: "Atmospheric Night Dehaze",
          action: "Dehaze +14, Blue Tone +18, Pop +16",
          reason: "Cuts urban glare and deepens twilight blues against warm amber reflections.",
        },
      ],
    });
  }

  // Landscape / coastal / general
  return sanitizeAiRecipe({
    look: "GOLDEN",
    brilliance: 0.08,
    summary:
      "Leveled the horizon and reframed it cleanly onto a Rule-of-Thirds line, cut coastal sea mist with atmospheric dehaze (+20) to reveal foreground-to-sky depth, sculpted light toward the sunlit coast, and kept every rock & wave tack-sharp front-to-back.",
    composition: {
      sceneType: "landscape",
      subjectX: 0.52,
      subjectY: 0.58,
      gazeDirection: "none",
      horizonY: s.horizon_y > 0.1 ? s.horizon_y : 0.48,
    },
    crop: {
      enabled: true,
      x: 0.05,
      y: 0.06,
      width: 0.90,
      height: 0.84,
      ruleApplied: "Horizon Thirds Framing",
      reason: "Moves the coastline cleanly onto a Rule-of-Thirds proportion separating sky from foreground.",
    },
    spotlight: {
      enabled: true,
      x: 0.52,
      y: 0.56,
      radiusX: 0.38,
      radiusY: 0.30,
      subjectLift: 12,
      backgroundDim: 16,
      reason: "Subtly illuminates sunlit focal coast while gently grounding the frame edges.",
    },
    depthOfField: {
      enabled: false,
      focusX: 0.5,
      focusY: 0.5,
      radiusX: 0.4,
      radiusY: 0.4,
      blurStrength: 0,
      protectSkin: false,
      reason: "Landscapes stay crisp from foreground rocks to distant clouds.",
    },
    controls: {
      brightness: 6,
      contrast: 10,
      blackPoint: 8,
      whitePoint: 6,
      highlights: -8,
      shadows: 12,
      vignette: 6,
      saturation: 12,
      warmth: 10,
      tint: 0,
      skinTone: 0,
      blueTone: 16,
      hueShiftDeg: 2.5,
      pop: 14,
      dehaze: 20,
      straightenDeg: Math.abs(tilt) >= 0.5 ? 0 : 0.8,
      verticalKeystone: 0,
      horizontalKeystone: 0,
    },
    appliedRules: [
      {
        category: "Composition",
        rule: "Horizon Thirds Framing",
        action: "Crop 90% × 84%",
        reason: "Aligns coastline and dramatic sky along classic Rule-of-Thirds proportions.",
      },
      {
        category: "Geometry",
        rule: "Optical Horizon Leveling",
        action: Math.abs(tilt) >= 0.5 ? `Auto-leveled ${tilt.toFixed(1)}°` : "Level +0.8°",
        reason: "Ensures a mathematically level water/sky horizon line.",
      },
      {
        category: "Depth",
        rule: "Atmospheric Depth & Dehaze",
        action: "Dehaze +20, Pop +14",
        reason: "Clears coastal veiling haze to separate foreground, ocean midground, and sky layers.",
      },
      {
        category: "Color",
        rule: "Golden-Hour Balance",
        action: "Blue Tone +16, Warmth +10, Hue +2.5°",
        reason: "Separates warm sunlit clouds from deep natural ocean blues.",
      },
    ],
  });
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
  state.look = recipe.look;
  state.brilliance = recipe.brilliance;
  state.ruleToggles = { ...recipe.ruleToggles };
  state.delta = { ...recipe.delta };
  state.applyAiCrop = Boolean(recipe.crop?.enabled);
  state.applyAiPerspective =
    Math.abs(recipe.delta?.verticalKeystone || 0) >= 1 || Math.abs(recipe.delta?.horizontalKeystone || 0) >= 1;
  state.applyAiSpotlight = Boolean(recipe.spotlight?.enabled);
  state.applyAiDof = Boolean(recipe.depthOfField?.enabled);

  applyAiCropChk.checked = state.applyAiCrop;
  applyAiCropChk.disabled = !recipe.crop?.enabled;
  applyAiPerspectiveChk.checked = state.applyAiPerspective;
  applyAiPerspectiveChk.disabled = !(
    Math.abs(recipe.delta?.verticalKeystone || 0) >= 1 || Math.abs(recipe.delta?.horizontalKeystone || 0) >= 1
  );
  applyAiSpotlightChk.checked = state.applyAiSpotlight;
  applyAiSpotlightChk.disabled = !recipe.spotlight?.enabled;
  applyAiDofChk.checked = state.applyAiDof;
  applyAiDofChk.disabled = !recipe.depthOfField?.enabled;
  showCropBoxChk.checked = state.showGuides;

  // Automatically reveal Side-by-Side when any framing/geometry rule fires so user sees the real before vs after!
  if ((state.applyAiCrop || state.applyAiPerspective) && state.viewMode === "wipe") {
    setViewMode("split");
  }

  syncControlsUiFromState();
  renderAiRecipeCard(recipe, metaLabel);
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
  aiCropControls.classList.remove("hidden");
  aiCropRuleLabel.textContent = hasCrop
    ? recipe.crop.ruleApplied || "Composition Crop"
    : "Non-Color Optical Controls";
  aiCropDimsLabel.textContent = hasCrop
    ? `${Math.round(recipe.crop.width * 100)}% × ${Math.round(recipe.crop.height * 100)}%`
    : recipe.composition?.sceneType || "active";
  aiCropReason.textContent =
    (hasCrop && recipe.crop.reason) ||
    recipe.spotlight?.reason ||
    recipe.depthOfField?.reason ||
    "Toggle each non-color photography rule independently to inspect its exact effect.";

  aiAppliedRulesList.innerHTML = "";
  for (const r of recipe.appliedRules || []) {
    const cat = (r.category || "Color").toLowerCase();
    const card = document.createElement("div");
    card.className = "ai-rule-card";
    card.innerHTML = `
      <div class="ai-rule-top">
        <span><span class="cat-badge cat-${escapeHtml(cat)}">${escapeHtml(r.category || "Rule")}</span><strong>${escapeHtml(r.rule)}</strong></span>
        <span class="ai-rule-action">${escapeHtml(r.action)}</span>
      </div>
      ${r.reason ? `<p class="ai-rule-reason">${escapeHtml(r.reason)}</p>` : ""}
    `;
    aiAppliedRulesList.appendChild(card);
  }

  const displayJson = {
    mode: "non-generative-5-pillar-recipe",
    look: recipe.look,
    brilliance: recipe.brilliance,
    composition: recipe.composition,
    crop: recipe.crop,
    spotlight: recipe.spotlight,
    depthOfField: recipe.depthOfField,
    controls: recipe.delta,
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
  state.preAiSnapshot = null;
  state.applyAiCrop = false;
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
    showToast("Paste your Gemini API key first (or click 'Preview 5-Pillar AI Recipe').");
    return;
  }

  state.aiBusy = true;
  runAiBtn.disabled = true;
  topAiDirectBtn.disabled = true;
  runAiBtn.textContent = "Analyzing 5 pillars with Gemini…";
  statusSpinner.classList.remove("hidden");

  try {
    const jpegBase64 = encodePreviewJpegBase64();
    const recipe = await requestAiPhotoRecipe({
      apiKey: state.geminiApiKey,
      model: state.geminiModel,
      jpegBase64,
      sceneSummary: state.lastReport?.sceneSummary || null,
      imageWidth: state.fullWidth,
      imageHeight: state.fullHeight,
    });
    applyAiRecipeToState(recipe, `${recipe.model} · ${(recipe.aiElapsedMs / 1000).toFixed(1)}s`);
    showToast("5-pillar AI Director recipe applied — 100% real pixels, zero AI generation!");
  } catch (err) {
    showToast(err.message || String(err));
  } finally {
    state.aiBusy = false;
    runAiBtn.disabled = false;
    topAiDirectBtn.disabled = false;
    runAiBtn.textContent = "✦ Analyze & Process with Gemini AI";
    statusSpinner.classList.add("hidden");
  }
}

runAiBtn.addEventListener("click", triggerLiveGeminiDirect);
topAiDirectBtn.addEventListener("click", triggerLiveGeminiDirect);

demoAiBtn.addEventListener("click", () => {
  if (!state.sourceBitmap) return;
  const demo = buildSampleDemoRecipe();
  applyAiRecipeToState(demo, "5-Pillar Sample");
  showToast("Applied 5-pillar sample recipe (Composition + Geometry + Depth + Spotlight + Color)!");
});

applyAiCropChk.addEventListener("change", () => {
  state.applyAiCrop = applyAiCropChk.checked;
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
  showToast("Reverted AI Director recipe.");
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
  const delta = { ...state.delta };
  if (state.aiRecipe && !state.applyAiPerspective) {
    delta.verticalKeystone = 0;
    delta.horizontalKeystone = 0;
  }
  const activeCrop = state.aiRecipe
    ? state.aiRecipe.crop?.enabled && state.applyAiCrop
      ? { ...state.aiRecipe.crop, enabled: true }
      : { enabled: false, allowAutoFallback: false }
    : null;
  const activeSpotlight =
    state.aiRecipe?.spotlight?.enabled && state.applyAiSpotlight
      ? { ...state.aiRecipe.spotlight, enabled: true }
      : null;
  const activeDof =
    state.aiRecipe?.depthOfField?.enabled && state.applyAiDof
      ? { ...state.aiRecipe.depthOfField, enabled: true }
      : null;

  return {
    look: state.look,
    brilliance: state.brilliance,
    autoLevelHorizon: state.ruleToggles.m6HorizonLevel,
    ruleToggles: { ...state.ruleToggles },
    delta,
    crop: activeCrop,
    spotlight: activeSpotlight,
    depthOfField: activeDof,
  };
}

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

    // 2. Redraw both Side-by-Side canvases with live photography Rule Guides
    redrawOriginalCanvases();
    redrawProcessedSplitCanvas();

    // 3. Summarize active non-color rules in toolbar pill
    const nonColorTags = [];
    if (res.report.cropMeta?.enabled) {
      nonColorTags.push(res.report.cropMeta.ruleApplied || "Crop");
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

document.querySelectorAll("#ruleToggles input[type='checkbox']").forEach((cb) => {
  cb.addEventListener("change", () => {
    state.ruleToggles[cb.dataset.rule] = cb.checked;
    scheduleRender(0);
  });
});

allRulesOnBtn.addEventListener("click", () => {
  state.ruleToggles = { ...STUDIO_RULE_TOGGLES };
  syncControlsUiFromState();
  scheduleRender(0);
});

allRulesOffBtn.addEventListener("click", () => {
  for (const k of Object.keys(state.ruleToggles)) state.ruleToggles[k] = false;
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
  const label = state.aiRecipe ? `ClickPro AI Director (${state.look.replace("_", " ")})` : `ClickPro 10-Rule (${state.look.replace("_", " ")})`;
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
