import { DEFAULT_RULE_TOGGLES, ZERO_CONTROLS, cropRgba, processRgba } from "./engine/clickpro-engine.js";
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
    title: "Color & Hue",
    controls: [
      { key: "saturation", label: "Saturation", min: -100, max: 100, step: 1 },
      { key: "warmth", label: "Warmth", min: -100, max: 100, step: 1 },
      { key: "tint", label: "Tint", min: -100, max: 100, step: 1 },
      { key: "hueShiftDeg", label: "Hue shift (°)", min: -15, max: 15, step: 0.5 },
      { key: "skinTone", label: "Skin tone", min: -100, max: 100, step: 1 },
      { key: "blueTone", label: "Blue tone", min: -100, max: 100, step: 1 },
    ],
  },
  {
    title: "Detail & Framing",
    controls: [
      { key: "pop", label: "Pop", min: 0, max: 100, step: 1 },
      { key: "straightenDeg", label: "Straighten (°)", min: -15, max: 15, step: 0.2 },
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
  viewMode: "wipe",
  wipeFraction: 0.5,
  peekingOriginal: false,
  look: "TRUE_BRIGHT",
  brilliance: 0.0,
  ruleToggles: { ...DEFAULT_RULE_TOGGLES },
  delta: { ...ZERO_CONTROLS },
  // AI Director state
  geminiApiKey: "",
  geminiModel: DEFAULT_GEMINI_MODEL,
  aiBusy: false,
  aiRecipe: null,
  applyAiCrop: true,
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

  if (isPortrait) {
    return sanitizeAiRecipe({
      look: "GOLDEN",
      brilliance: 0.12,
      summary:
        "Tightened framing with a gentle Rule-of-Thirds & headroom crop to trim distracting left/bottom clutter, lifted shadows to clear the grey veil, added +3.5° foliage hue harmony, and kept skin luminous and natural.",
      crop: {
        enabled: true,
        x: 0.08,
        y: 0.04,
        width: 0.84,
        height: 0.88,
        ruleApplied: "Rule of Thirds & Edge Cleanup",
        reason: "Places the subject's eyes near the upper third while trimming empty left-edge distractions.",
      },
      controls: {
        brightness: 8,
        contrast: 8,
        blackPoint: 6,
        whitePoint: 4,
        highlights: -6,
        shadows: 14,
        vignette: 12,
        saturation: 8,
        warmth: 10,
        tint: 0,
        skinTone: 10,
        blueTone: 0,
        hueShiftDeg: 3.5,
        pop: 12,
        straightenDeg: 0,
      },
      appliedRules: [
        {
          rule: "Rule of Thirds Crop",
          action: "Crop 84% × 88%",
          reason: "Removes peripheral clutter and places eyes neatly on the upper power line.",
        },
        {
          rule: "Anti-Grey Shadow Lift",
          action: "Shadows +14, Brightness +8, Blacks +6",
          reason: "Opens shadowed folds while preserving crisp deep blacks.",
        },
        {
          rule: "Color & Hue Harmony",
          action: "Golden Look, Warmth +10, Hue +3.5°, Skin +10",
          reason: "Richer greens and sunlit warmth with skin-protected hue attenuation.",
        },
      ],
    });
  }

  if (isNight) {
    return sanitizeAiRecipe({
      look: "CRISP",
      brilliance: 0.06,
      summary:
        "Deepened twilight blacks and cool sky blues while preserving warm lantern highlights, added crisp micro-contrast on wet cobblestones, and trimmed excess top sky to lead the eye down the alley.",
      crop: {
        enabled: true,
        x: 0.04,
        y: 0.08,
        width: 0.92,
        height: 0.86,
        ruleApplied: "Leading Lines Focus",
        reason: "Trims empty upper sky so the glowing lanterns and wet street leading lines dominate the frame.",
      },
      controls: {
        brightness: 4,
        contrast: 12,
        blackPoint: 10,
        whitePoint: 6,
        highlights: -10,
        shadows: 10,
        vignette: 14,
        saturation: 12,
        warmth: 6,
        tint: -2,
        skinTone: 6,
        blueTone: 18,
        hueShiftDeg: -2.0,
        pop: 18,
        straightenDeg: 0,
      },
      appliedRules: [
        {
          rule: "Leading Lines Crop",
          action: "Crop 92% × 86%",
          reason: "Concentrates visual energy along the illuminated street corridor.",
        },
        {
          rule: "Highlight Protection",
          action: "Highlights -10, Black point +10",
          reason: "Keeps bright paper lanterns textured while deepening night shadows.",
        },
        {
          rule: "Blue-Hour Contrast",
          action: "Blue tone +18, Pop +18, Hue -2.0°",
          reason: "Deepens twilight indigo against warm amber street reflections.",
        },
      ],
    });
  }

  // Landscape / coastal / general
  return sanitizeAiRecipe({
    look: "GOLDEN",
    brilliance: 0.10,
    summary:
      "Placed the horizon cleanly on the lower third with a balanced panoramic trim, warmed sunset clouds while deepening coastal blues, and added crisp rock/water micro-contrast without halos.",
    crop: {
      enabled: true,
      x: 0.05,
      y: 0.06,
      width: 0.90,
      height: 0.86,
      ruleApplied: "Horizon Thirds Framing",
      reason: "Balances dramatic sky layers against dark foreground coastline.",
    },
    controls: {
      brightness: 6,
      contrast: 12,
      blackPoint: 8,
      whitePoint: 8,
      highlights: -8,
      shadows: 12,
      vignette: 8,
      saturation: 14,
      warmth: 12,
      tint: 0,
      skinTone: 0,
      blueTone: 16,
      hueShiftDeg: 2.5,
      pop: 16,
      straightenDeg: Math.abs(tilt) >= 0.5 ? 0 : 0.6,
    },
    appliedRules: [
      {
        rule: "Horizon Thirds Crop",
        action: "Crop 90% × 86%",
        reason: "Aligns coastline and dramatic sky along classic Rule-of-Thirds proportions.",
      },
      {
        rule: "Atmospheric Depth",
        action: "Contrast +12, Blue tone +16, Warmth +12",
        reason: "Clears coastal mist while separating warm sunlit clouds from ocean blues.",
      },
      {
        rule: "Optical Micro-Contrast",
        action: "Pop +16, Hue +2.5°",
        reason: "Restores crisp rock and wave texture with zero generated artifacts.",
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
  applyAiCropChk.checked = state.applyAiCrop;
  showCropBoxChk.checked = state.showCropBox;

  syncControlsUiFromState();
  renderAiRecipeCard(recipe, metaLabel);
  scheduleRender(0);
}

function renderAiRecipeCard(recipe, metaLabel) {
  if (!recipe) {
    aiResultSection.classList.add("hidden");
    cropActivePill.classList.add("hidden");
    return;
  }
  aiResultSection.classList.remove("hidden");
  aiMetaBadge.textContent = metaLabel || "";
  aiSummaryBox.textContent = recipe.summary;

  if (recipe.crop && recipe.crop.enabled) {
    aiCropControls.classList.remove("hidden");
    aiCropRuleLabel.textContent = recipe.crop.ruleApplied || "Composition Crop";
    aiCropDimsLabel.textContent = `${Math.round(recipe.crop.width * 100)}% × ${Math.round(recipe.crop.height * 100)}%`;
    aiCropReason.textContent = recipe.crop.reason || "Semantic composition trim preserving full optical detail.";
    cropActivePill.classList.toggle("hidden", !state.applyAiCrop);
  } else {
    aiCropControls.classList.add("hidden");
    cropActivePill.classList.add("hidden");
  }

  aiAppliedRulesList.innerHTML = "";
  for (const r of recipe.appliedRules || []) {
    const card = document.createElement("div");
    card.className = "ai-rule-card";
    card.innerHTML = `
      <div class="ai-rule-top">
        <strong>${escapeHtml(r.rule)}</strong>
        <span class="ai-rule-action">${escapeHtml(r.action)}</span>
      </div>
      ${r.reason ? `<p class="ai-rule-reason">${escapeHtml(r.reason)}</p>` : ""}
    `;
    aiAppliedRulesList.appendChild(card);
  }

  const displayJson = {
    mode: "non-generative-optical-recipe",
    look: recipe.look,
    brilliance: recipe.brilliance,
    crop: recipe.crop,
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
    showToast("Paste your Gemini API key first (or click 'Preview Sample AI Recipe').");
    return;
  }

  state.aiBusy = true;
  runAiBtn.disabled = true;
  topAiDirectBtn.disabled = true;
  runAiBtn.textContent = "Analyzing with Gemini…";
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
    showToast("AI Director recipe applied — 100% optical pixels, zero AI generation!");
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
  applyAiRecipeToState(demo, "Sample Recipe");
  showToast("Applied Sample Non-Generative AI Recipe (crop + hue + lighting)!");
});

applyAiCropChk.addEventListener("change", () => {
  state.applyAiCrop = applyAiCropChk.checked;
  cropActivePill.classList.toggle("hidden", !(state.aiRecipe?.crop?.enabled && state.applyAiCrop));
  scheduleRender(0);
});

showCropBoxChk.addEventListener("change", () => {
  state.showCropBox = showCropBoxChk.checked;
  redrawOriginalCanvases();
});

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

function redrawOriginalCanvases() {
  if (!state.previewOrigRgba) return;
  const pw = state.previewWidth;
  const ph = state.previewHeight;
  const cropRect = state.aiRecipe?.crop;
  const cropApplied = Boolean(cropRect?.enabled && state.applyAiCrop);

  // 1. Wipe-stage original canvas: match cropped region when AI crop is active so wipe aligns 1:1!
  if (cropApplied) {
    const croppedOrig = cropRgba(state.previewOrigRgba, pw, ph, cropRect);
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

  // 2. Side-by-Side original canvas: show FULL original + golden Rule-of-Thirds AI crop overlay!
  splitOrigCanvas.width = pw;
  splitOrigCanvas.height = ph;
  const sctx = splitOrigCanvas.getContext("2d");
  sctx.putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), pw, ph), 0, 0);

  if (cropRect?.enabled && state.showCropBox) {
    const rx = Math.round(cropRect.x * pw);
    const ry = Math.round(cropRect.y * ph);
    const rw = Math.round(cropRect.width * pw);
    const rh = Math.round(cropRect.height * ph);

    // Dim trimmed outer regions
    sctx.save();
    sctx.fillStyle = "rgba(8, 10, 15, 0.56)";
    sctx.fillRect(0, 0, pw, ry);
    sctx.fillRect(0, ry + rh, pw, ph - (ry + rh));
    sctx.fillRect(0, ry, rx, rh);
    sctx.fillRect(rx + rw, ry, pw - (rx + rw), rh);

    // Subtle Rule-of-Thirds interior grid
    sctx.strokeStyle = "rgba(242, 208, 128, 0.38)";
    sctx.lineWidth = Math.max(1, pw / 600);
    for (let i = 1; i <= 2; i++) {
      const gx = rx + (rw * i) / 3;
      const gy = ry + (rh * i) / 3;
      sctx.beginPath();
      sctx.moveTo(gx, ry);
      sctx.lineTo(gx, ry + rh);
      sctx.moveTo(rx, gy);
      sctx.lineTo(rx + rw, gy);
      sctx.stroke();
    }

    // Crisp warm-gold crop frame border
    sctx.strokeStyle = "#f2d080";
    sctx.lineWidth = Math.max(2, pw / 320);
    sctx.strokeRect(rx + 1, ry + 1, rw - 2, rh - 2);
    sctx.restore();
  }
}

async function activateImageFromUrl(url, name, reelId = null) {
  try {
    statusSpinner.classList.remove("hidden");
    // Reset previous photo's AI recipe cleanly when switching images
    clearAiRecipe(false);
    state.delta = { ...ZERO_CONTROLS };
    state.brilliance = 0;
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
    showToast("Loaded photo from Chrome — drag divider or click ✨ AI Direct!");
    return true;
  }
  if (pending.srcUrl) {
    try {
      const localUrl = await fetchImageAsObjectUrl(pending.srcUrl, pending.sourceTabId);
      await activateImageFromUrl(localUrl, pending.name || "web-photo.jpg");
      showToast("Loaded photo from Chrome — drag divider or click ✨ AI Direct!");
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
  const activeCrop =
    state.aiRecipe?.crop?.enabled && state.applyAiCrop ? { ...state.aiRecipe.crop, enabled: true } : null;
  return {
    look: state.look,
    brilliance: state.brilliance,
    autoLevelHorizon: state.ruleToggles.m6HorizonLevel,
    ruleToggles: { ...state.ruleToggles },
    delta: { ...state.delta },
    crop: activeCrop,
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
  redrawOriginalCanvases();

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

    processedCanvas.width = res.width;
    processedCanvas.height = res.height;
    processedCanvas.getContext("2d").putImageData(new ImageData(procRgba, res.width, res.height), 0, 0);

    splitProcCanvas.width = res.width;
    splitProcCanvas.height = res.height;
    splitProcCanvas.getContext("2d").drawImage(processedCanvas, 0, 0);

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
      const div = document.createElement("div");
      div.className = "rule-bar-item";
      div.innerHTML = `
        <div class="rule-bar-head">
          <span><strong>${escapeHtml(r.id)}</strong> · ${escapeHtml(r.label)}</span>
          <span class="mono-val">${pct}%</span>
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
    ["Black floor (p1 L)", s.p1_L],
    ["Midtone (p50 L)", s.p50_L],
    ["Highlight (p99 L)", s.p99_L],
    ["Mean Chroma", s.mean_C],
    ["Illuminant CCT", `${s.cct_kelvin} K`],
    ["Planckian Duv", s.duv],
    ["Night weight", `${Math.round(s.night_weight * 100)}%`],
    ["Skin coverage", `${(s.skin_coverage * 100).toFixed(1)}%`],
    ["Subject conf.", `${Math.round(s.subject_confidence * 100)}%`],
    ["Looking gaze X", s.gaze_bias_x],
    ["Horizon tilt", `${s.detected_horizon_deg}° → ${s.applied_horizon_deg}°`],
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
  state.ruleToggles = { ...DEFAULT_RULE_TOGGLES };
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
          const res = await runEngineInWorker(
            rgba,
            cw,
            ch,
            { ...currentOptions(), autoLevelHorizon: false, crop: null },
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
  showToast("Captured webcam frame — drag divider or click ✨ AI Direct!");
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
  const ow = splitOrigCanvas.width;
  const oh = splitOrigCanvas.height;
  const pw = processedCanvas.width;
  const ph = processedCanvas.height;
  const targetH = Math.max(oh, ph);
  const oDrawW = Math.round((ow * targetH) / oh);
  const pDrawW = Math.round((pw * targetH) / ph);
  const gap = 14;
  const pad = 16;

  const comp = document.createElement("canvas");
  comp.width = oDrawW + pDrawW + gap + pad * 2;
  comp.height = targetH + pad * 2 + 34;
  const ctx = comp.getContext("2d");
  ctx.fillStyle = "#0b0d12";
  ctx.fillRect(0, 0, comp.width, comp.height);

  ctx.drawImage(splitOrigCanvas, pad, pad + 30, oDrawW, targetH);
  ctx.drawImage(processedCanvas, pad + oDrawW + gap, pad + 30, pDrawW, targetH);

  ctx.font = "600 16px -apple-system, BlinkMacSystemFont, Segoe UI, sans-serif";
  ctx.fillStyle = "#aeb7c7";
  ctx.fillText("Original", pad, pad + 20);
  ctx.fillStyle = "#f2d080";
  const label = state.aiRecipe ? `ClickPro AI Director (${state.look.replace("_", " ")})` : `ClickPro (${state.look.replace("_", " ")})`;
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
