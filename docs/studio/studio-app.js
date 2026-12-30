/**
 * ClickPro Unified Web Algorithm Studio Controller (v1.5.0)
 * Powers BOTH:
 *   - /studio-rules/ (data-studio-mode="rules"): 100% offline zero-AI tester (zero AI imports, zero storage, zero network)
 *   - /studio-ai/    (data-studio-mode="ai"):    offline True Color + optional ✦ AI Second Opinion (dynamically imported)
 */
import {
  DEFAULT_RULE_57_MAP,
  STUDIO_RULE_TOGGLES,
  ZERO_CONTROLS,
  cropRgba,
  processRgba,
} from "./engine/clickpro-engine.js";
import { drawOriginalGuides, drawProcessedGuides } from "./engine/guides-overlay.js";
import { createRules57Explorer } from "./engine/rules-ui-57.js";

const IS_AI_MODE = document.documentElement.dataset.studioMode === "ai";
const PREVIEW_MAX_EDGE = 1280;
const MAX_EXPORT_PIXELS = 16_000_000; // Safe below iOS Safari 16.7 MP canvas ceiling
const MAX_REEL_ITEMS = 24;
const THUMB_W = 144;
const THUMB_H = 108;

const SCALED_AI_KEYS = new Set([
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
]);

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

const IMAGE_EXT_RE = /\.(jpe?g|png|webp|gif|bmp|avif|heic|heif)$/i;
const HEIC_EXT_RE = /\.(heic|heif)$/i;

function escapeHtml(str) {
  return String(str ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

// ---------------------------------------------------------------------------
// DOM Elements
// ---------------------------------------------------------------------------

const loadPhotosBtn = document.getElementById("loadPhotosBtn");
const fileInput = document.getElementById("fileInput");
const webcamBtn = document.getElementById("webcamBtn");
const exportMenuBtn = document.getElementById("exportMenuBtn");
const exportDropdown = document.getElementById("exportDropdown");
const exportCompareBtn = document.getElementById("exportCompareBtn");
const exportJpgBtn = document.getElementById("exportJpgBtn");

const fileNamePill = document.getElementById("fileNamePill");
const dimsPill = document.getElementById("dimsPill");
const timingPill = document.getElementById("timingPill");
const cropActivePill = document.getElementById("cropActivePill");
const guidesToggleBtn = document.getElementById("guidesToggleBtn");
const peekOriginalBtn = document.getElementById("peekOriginalBtn");

const alertBanner = document.getElementById("alertBanner");
const alertBannerText = document.getElementById("alertBannerText");
const alertDismissBtn = document.getElementById("alertDismissBtn");

const viewport = document.getElementById("viewport");
const processingOverlay = document.getElementById("processingOverlay");
const processingLabel = document.getElementById("processingLabel");
const processingCancelBtn = document.getElementById("processingCancelBtn");

const compareStage = document.getElementById("compareStage");
const splitStage = document.getElementById("splitStage");
const webcamStage = document.getElementById("webcamStage");
const dropOverlay = document.getElementById("dropOverlay");

const processedCanvas = document.getElementById("processedCanvas");
const originalCanvas = document.getElementById("originalCanvas");
const originalClip = document.getElementById("originalClip");
const wipeLine = document.getElementById("wipeLine");
const wipeHandle = document.getElementById("wipeHandle");
const tagOriginal = document.getElementById("tagOriginal");
const tagClickPro = document.getElementById("tagClickPro");

const splitOrigCanvas = document.getElementById("splitOrigCanvas");
const splitProcCanvas = document.getElementById("splitProcCanvas");

const webcamVideo = document.getElementById("webcamVideo");
const webcamCanvas = document.getElementById("webcamCanvas");
const snapWebcamBtn = document.getElementById("snapWebcamBtn");
const stopWebcamBtn = document.getElementById("stopWebcamBtn");

const filmstrip = document.getElementById("filmstrip");
const brillianceSlider = document.getElementById("brillianceSlider");
const brillianceVal = document.getElementById("brillianceVal");
const brillianceResetBtn = document.getElementById("brillianceResetBtn");
const allRulesOnBtn = document.getElementById("allRulesOnBtn");
const allRulesOffBtn = document.getElementById("allRulesOffBtn");
const rules57Host = document.getElementById("rules57Host");
const resetAdjustBtn = document.getElementById("resetAdjustBtn");
const adjustControlsHost = document.getElementById("adjustControlsHost");
const rulesFiredList = document.getElementById("rulesFiredList");
const histogramCanvas = document.getElementById("histogramCanvas");
const telemetryGrid = document.getElementById("telemetryGrid");
const toastEl = document.getElementById("toast");

// ---------------------------------------------------------------------------
// Application State
// ---------------------------------------------------------------------------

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
  // Default to Wipe view (aligned with Android ReviewScreen)
  viewMode: "wipe",
  wipeFraction: 0.5,
  peekingOriginal: false,
  showGuides: false,
  look: "TRUE_BRIGHT",
  manualBrilliance: 0.0,
  ruleToggles: { ...STUDIO_RULE_TOGGLES },
  rule57: { ...DEFAULT_RULE_57_MAP },
  manualDelta: { ...ZERO_CONTROLS },
  // Optional AI state (only populated in studio-ai)
  geminiApiKey: "",
  geminiModel: "gemini-helium",
  aiBusy: false,
  aiRecipe: null,
  aiMetaBaseLabel: "",
  aiStrength: 1.0,
  applyAiCrop: false,
  applyAiMasks: false,
  applyAiGrade: false,
  applyAiPerspective: false,
  applyAiSpotlight: false,
  applyAiDof: false,
  preAiSnapshot: null,
  // Webcam state
  webcamStream: null,
  webcamRafId: 0,
  pendingDebounce: 0,
};

// Per-reel-photo persisted edits & AI recipes (so switching thumbnails never loses work)
const itemStates = new Map();
let aiController = null;
let rules57Explorer = null;
let activeCancelCallback = null;

// ---------------------------------------------------------------------------
// Coalesced Latest-Wins Worker Queue (Preview separated from Export/Webcam)
// ---------------------------------------------------------------------------

let worker = null;
const workerCallbacks = new Map();
let workerMsgSeq = 0;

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
  worker.onerror = () => {
    for (const cb of workerCallbacks.values()) {
      cb.reject(new Error("Background processing worker encountered an error."));
    }
    workerCallbacks.clear();
  };
} catch (_) {
  worker = null;
}

function runRawInWorker(rgba, width, height, options, computeHistograms = true, transferInput = false) {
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
  const id = ++workerMsgSeq;
  const buf = transferInput ? rgba.buffer : new Uint8ClampedArray(rgba).buffer;
  return new Promise((resolve, reject) => {
    workerCallbacks.set(id, { resolve, reject });
    worker.postMessage(
      { type: "process", id, rgbaBuffer: buf, width, height, options, computeHistograms },
      [buf]
    );
  });
}

// Single-slot latest-wins preview scheduler (prevents 25-frame slider backlog!)
let previewRendering = false;
let previewQueued = false;
let previewRenderEpoch = 0;
let previewIdleResolvers = [];

function isPreviewRendering() {
  return previewRendering || previewQueued;
}

function resolvePreviewWaiters() {
  if (!previewRendering && !previewQueued) {
    const list = previewIdleResolvers;
    previewIdleResolvers = [];
    for (const fn of list) fn();
  }
}

async function ensurePreviewAnalyzed() {
  if (state.lastReport && !isPreviewRendering()) return;
  if (!state.previewOrigRgba) return;
  if (!previewRendering && !previewQueued) {
    renderProcessedPreview();
  }
  return new Promise((resolve) => {
    previewIdleResolvers.push(resolve);
  });
}

// ---------------------------------------------------------------------------
// Processing Overlay, Alerts & Toasts (Accessible Live Regions)
// ---------------------------------------------------------------------------

function setProcessing(active, label = "Applying True Color…", opts = {}) {
  if (!viewport || !processingOverlay) return;
  if (active) {
    viewport.classList.add("is-processing");
    processingOverlay.classList.remove("hidden");
    if (processingLabel) processingLabel.textContent = label;
    if (processingCancelBtn) {
      activeCancelCallback = opts.cancellable ? opts.onCancel || null : null;
      processingCancelBtn.classList.toggle("hidden", !opts.cancellable);
    }
  } else {
    viewport.classList.remove("is-processing");
    processingOverlay.classList.add("hidden");
    activeCancelCallback = null;
    if (processingCancelBtn) processingCancelBtn.classList.add("hidden");
  }
}

if (processingCancelBtn) {
  processingCancelBtn.addEventListener("click", () => {
    if (activeCancelCallback) activeCancelCallback();
  });
}

function showAlert(message) {
  if (!alertBanner || !alertBannerText) {
    showToast(message);
    return;
  }
  alertBannerText.textContent = String(message || "");
  alertBanner.classList.remove("hidden");
}

function clearAlert() {
  if (!alertBanner) return;
  alertBanner.classList.add("hidden");
  if (alertBannerText) alertBannerText.textContent = "";
}

if (alertDismissBtn) {
  alertDismissBtn.addEventListener("click", clearAlert);
}

let toastTimer = 0;
function showToast(text, durationMs = 3800) {
  if (!toastEl) return;
  toastEl.textContent = String(text || "");
  toastEl.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toastEl.classList.add("hidden"), durationMs);
}

// ---------------------------------------------------------------------------
// Effective Control Computation (AI Recipe + Independent Manual Adjust Tweaks)
// ---------------------------------------------------------------------------

function aiDeltaContribution(key) {
  if (!state.aiRecipe) return 0;
  const base = state.aiRecipe.delta?.[key] || 0;
  if (key === "verticalKeystone" || key === "horizontalKeystone") {
    return state.applyAiPerspective ? base : 0;
  }
  if (SCALED_AI_KEYS.has(key)) {
    return base * state.aiStrength;
  }
  return base;
}

function effectiveDeltaValue(key) {
  return aiDeltaContribution(key) + (state.manualDelta[key] || 0);
}

function effectiveBrillianceValue() {
  const aiB = state.aiRecipe ? (state.aiRecipe.brilliance || 0) * state.aiStrength : 0;
  return Math.max(-1, Math.min(1, aiB + state.manualBrilliance));
}

function buildEffectiveDelta() {
  const out = { ...ZERO_CONTROLS };
  for (const key of Object.keys(ZERO_CONTROLS)) {
    out[key] = effectiveDeltaValue(key);
  }
  return out;
}

// ---------------------------------------------------------------------------
// Per-Photo State Save / Restore
// ---------------------------------------------------------------------------

function saveActiveItemState() {
  if (!state.activeItemId) return;
  itemStates.set(state.activeItemId, {
    look: state.look,
    manualBrilliance: state.manualBrilliance,
    manualDelta: { ...state.manualDelta },
    ruleToggles: { ...state.ruleToggles },
    rule57: { ...state.rule57 },
    aiRecipe: state.aiRecipe,
    aiMetaBaseLabel: state.aiMetaBaseLabel,
    aiStrength: state.aiStrength,
    applyAiCrop: state.applyAiCrop,
    applyAiMasks: state.applyAiMasks,
    applyAiGrade: state.applyAiGrade,
    applyAiPerspective: state.applyAiPerspective,
    applyAiSpotlight: state.applyAiSpotlight,
    applyAiDof: state.applyAiDof,
    preAiSnapshot: state.preAiSnapshot
      ? {
          look: state.preAiSnapshot.look,
          brilliance: state.preAiSnapshot.brilliance,
          ruleToggles: { ...state.preAiSnapshot.ruleToggles },
          manualDelta: { ...state.preAiSnapshot.manualDelta },
        }
      : null,
  });
}

function restoreOrResetItemState(itemId) {
  const saved = itemId ? itemStates.get(itemId) : null;
  if (saved) {
    state.look = saved.look;
    state.manualBrilliance = saved.manualBrilliance;
    state.manualDelta = { ...saved.manualDelta };
    state.ruleToggles = { ...saved.ruleToggles };
    for (const k of Object.keys(state.rule57)) {
      state.rule57[k] = saved.rule57[k] !== false;
    }
    state.aiRecipe = saved.aiRecipe;
    state.aiMetaBaseLabel = saved.aiMetaBaseLabel;
    state.aiStrength = saved.aiStrength;
    state.applyAiCrop = saved.applyAiCrop;
    state.applyAiMasks = saved.applyAiMasks;
    state.applyAiGrade = saved.applyAiGrade;
    state.applyAiPerspective = saved.applyAiPerspective;
    state.applyAiSpotlight = saved.applyAiSpotlight;
    state.applyAiDof = saved.applyAiDof;
    state.preAiSnapshot = saved.preAiSnapshot;
  } else {
    state.look = "TRUE_BRIGHT";
    state.manualBrilliance = 0;
    state.manualDelta = { ...ZERO_CONTROLS };
    state.ruleToggles = { ...STUDIO_RULE_TOGGLES };
    for (const k of Object.keys(state.rule57)) {
      state.rule57[k] = true;
    }
    state.aiRecipe = null;
    state.aiMetaBaseLabel = "";
    state.aiStrength = 1.0;
    state.applyAiCrop = false;
    state.applyAiMasks = false;
    state.applyAiGrade = false;
    state.applyAiPerspective = false;
    state.applyAiSpotlight = false;
    state.applyAiDof = false;
    state.preAiSnapshot = null;
  }
  if (aiController) aiController.syncAiControlsFromState();
  if (rules57Explorer) rules57Explorer.refresh();
  syncControlsUiFromState();
}

// ---------------------------------------------------------------------------
// Adjust Sliders (with Visible Reset Buttons + Keyboard Home/Backspace)
// ---------------------------------------------------------------------------

const adjustInputs = new Map();
const adjustValueLabels = new Map();
const adjustAutoBadges = new Map();

function formatDeltaVal(key, v) {
  if (key === "straightenDeg" || key === "hueShiftDeg") {
    return `${v > 0 ? "+" : ""}${Number(v).toFixed(1)}°`;
  }
  return `${v > 0 ? "+" : ""}${Math.round(v)}`;
}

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
      left.className = "slider-label-wrap";
      const label = document.createElement("label");
      label.textContent = ctrl.label;
      label.htmlFor = `adj-${ctrl.key}`;
      const badge = document.createElement("span");
      badge.className = "auto-chip";
      badge.textContent = "Auto 0";
      left.appendChild(label);
      left.appendChild(badge);

      const right = document.createElement("span");
      right.className = "slider-val-actions";

      const valSpan = document.createElement("span");
      valSpan.className = "mono-val";
      valSpan.textContent = formatDeltaVal(ctrl.key, 0);

      const resetBtn = document.createElement("button");
      resetBtn.type = "button";
      resetBtn.className = "slider-reset-btn";
      resetBtn.textContent = "Reset";
      resetBtn.setAttribute("aria-label", `Reset ${ctrl.label} to 0`);

      right.appendChild(valSpan);
      right.appendChild(resetBtn);

      head.appendChild(left);
      head.appendChild(right);

      const input = document.createElement("input");
      input.type = "range";
      input.id = `adj-${ctrl.key}`;
      input.min = String(ctrl.min);
      input.max = String(ctrl.max);
      input.step = String(ctrl.step);
      input.value = "0";

      const applySliderValue = (targetVal, delayMs) => {
        const clamped = Math.max(ctrl.min, Math.min(ctrl.max, targetVal));
        const aiPart = aiDeltaContribution(ctrl.key);
        state.manualDelta[ctrl.key] = clamped - aiPart;
        input.value = String(clamped);
        valSpan.textContent = formatDeltaVal(ctrl.key, clamped);
        saveActiveItemState();
        scheduleRender(delayMs);
      };

      input.addEventListener("input", () => applySliderValue(Number(input.value), 35));
      input.addEventListener("dblclick", () => applySliderValue(0, 0));
      input.addEventListener("keydown", (e) => {
        if (e.key === "Home" || e.key === "Backspace") {
          e.preventDefault();
          applySliderValue(0, 0);
        }
      });
      resetBtn.addEventListener("click", () => applySliderValue(0, 0));

      row.appendChild(head);
      row.appendChild(input);
      adjustControlsHost.appendChild(row);

      adjustInputs.set(ctrl.key, input);
      adjustValueLabels.set(ctrl.key, valSpan);
      adjustAutoBadges.set(ctrl.key, badge);
    }
  }
}

function syncControlsUiFromState() {
  document.querySelectorAll(".look-btn").forEach((b) => {
    const active = b.dataset.look === state.look;
    b.classList.toggle("active", active);
    b.setAttribute("aria-pressed", active ? "true" : "false");
  });

  const effB = effectiveBrillianceValue();
  brillianceSlider.value = String(effB);
  brillianceVal.textContent = (effB > 0 ? "+" : "") + effB.toFixed(2);

  for (const [key, input] of adjustInputs.entries()) {
    const effV = effectiveDeltaValue(key);
    const min = Number(input.min);
    const max = Number(input.max);
    const clamped = Math.max(min, Math.min(max, effV));
    input.value = String(clamped);
    adjustValueLabels.get(key).textContent = formatDeltaVal(key, clamped);
  }
}

function syncAutoControlBadges(autoControls) {
  for (const [key, badge] of adjustAutoBadges.entries()) {
    const v = autoControls?.[key] ?? 0;
    badge.textContent = `Auto ${formatDeltaVal(key, v)}`;
  }
}

function resetAdjustments() {
  state.manualDelta = { ...ZERO_CONTROLS };
  state.manualBrilliance = 0;
  syncControlsUiFromState();
  saveActiveItemState();
  scheduleRender(0);
  showToast(state.aiRecipe ? "Reset manual tweaks back to AI recipe." : "Reset all adjustments to Auto.");
}

// ---------------------------------------------------------------------------
// Image Loading, 144x108 Canvas Thumbnails & ObjectURL Memory Management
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
      // Relative URL
    }
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error("Could not decode image."));
    img.src = src;
  });
}

function makeThumbDataUrl(img) {
  const c = document.createElement("canvas");
  c.width = THUMB_W;
  c.height = THUMB_H;
  const ctx = c.getContext("2d");
  const iw = img.naturalWidth || img.width || THUMB_W;
  const ih = img.naturalHeight || img.height || THUMB_H;
  const scale = Math.max(THUMB_W / iw, THUMB_H / ih);
  const dw = iw * scale;
  const dh = ih * scale;
  ctx.drawImage(img, (THUMB_W - dw) * 0.5, (THUMB_H - dh) * 0.5, dw, dh);
  return c.toDataURL("image/jpeg", 0.78);
}

function revokeItemObjectUrl(item) {
  if (item?.isObjectUrl && item.sourceUrl) {
    try {
      URL.revokeObjectURL(item.sourceUrl);
    } catch (_) {
      // Ignore
    }
  }
}

window.addEventListener("pagehide", () => {
  for (const item of state.reel) {
    revokeItemObjectUrl(item);
  }
});

function addToReel(entry) {
  const existing = state.reel.find((r) => r.id === entry.id);
  if (existing) {
    if (entry.thumbUrl) existing.thumbUrl = entry.thumbUrl;
  } else {
    state.reel.push(entry);
    // Cap reel size and revoke oldest user blob URL to prevent unbounded memory growth
    while (state.reel.length > MAX_REEL_ITEMS) {
      const evictIdx = state.reel.findIndex((r) => r.isObjectUrl && r.id !== state.activeItemId && r.id !== entry.id);
      if (evictIdx < 0) break;
      const [evicted] = state.reel.splice(evictIdx, 1);
      revokeItemObjectUrl(evicted);
      itemStates.delete(evicted.id);
    }
  }
  state.activeItemId = entry.id;
  renderFilmstrip();
}

function renderFilmstrip() {
  filmstrip.innerHTML = "";
  const total = state.reel.length;
  state.reel.forEach((item, idx) => {
    const isActive = item.id === state.activeItemId;
    const saved = itemStates.get(item.id);
    const hasAi = Boolean(isActive ? state.aiRecipe : saved?.aiRecipe);

    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = `reel-item${isActive ? " active" : ""}`;
    btn.title = item.name;
    btn.setAttribute(
      "aria-label",
      `${item.name}, photo ${idx + 1} of ${total}${isActive ? ", selected" : ""}${hasAi ? ", AI edited" : ""}`
    );
    if (isActive) btn.setAttribute("aria-current", "true");

    const img = document.createElement("img");
    img.src = item.thumbUrl || item.sourceUrl;
    img.alt = "";
    img.loading = "lazy";

    const cap = document.createElement("span");
    cap.className = "reel-caption";
    cap.textContent = item.name;

    btn.appendChild(img);
    btn.appendChild(cap);

    if (hasAi) {
      const dot = document.createElement("span");
      dot.className = "reel-ai-dot";
      dot.setAttribute("aria-hidden", "true");
      btn.appendChild(dot);
    }

    btn.addEventListener("click", () => {
      if (item.id === state.activeItemId && !state.webcamStream) return;
      if (state.webcamStream) stopWebcam();
      activateImageFromUrl(item.sourceUrl, item.name, item.id, Boolean(item.isObjectUrl));
    });
    filmstrip.appendChild(btn);
  });
}

// ---------------------------------------------------------------------------
// Canvas Rendering (True Uncropped Original, Aligned Wipe, Guides Everywhere)
// ---------------------------------------------------------------------------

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

function redrawAllCanvases() {
  if (!state.previewOrigRgba) return;
  const pw = state.previewWidth;
  const ph = state.previewHeight;
  const guides = activeGuidesPayload();
  const appliedCrop = guides?.cropRect?.enabled ? guides.cropRect : null;
  const showingFullOriginal = state.peekingOriginal || state.viewMode === "original";

  // 1. Clean processed canvas (with optional Rule Guides drawn over it for Wipe / ClickPro)
  if (state.lastProcRgba && state.lastProcWidth > 0 && state.lastProcHeight > 0) {
    processedCanvas.width = state.lastProcWidth;
    processedCanvas.height = state.lastProcHeight;
    const pctx = processedCanvas.getContext("2d");
    pctx.putImageData(
      new ImageData(new Uint8ClampedArray(state.lastProcRgba), state.lastProcWidth, state.lastProcHeight),
      0,
      0
    );
    if (state.showGuides) {
      drawProcessedGuides(pctx, state.lastProcWidth, state.lastProcHeight, guides, true);
    }

    // Split processed canvas
    splitProcCanvas.width = state.lastProcWidth;
    splitProcCanvas.height = state.lastProcHeight;
    const spctx = splitProcCanvas.getContext("2d");
    spctx.putImageData(
      new ImageData(new Uint8ClampedArray(state.lastProcRgba), state.lastProcWidth, state.lastProcHeight),
      0,
      0
    );
    if (state.showGuides) {
      drawProcessedGuides(spctx, state.lastProcWidth, state.lastProcHeight, guides, true);
    }
  }

  // 2. Compare-stage Original canvas:
  //    - In Original view or Hold-to-Peek: ALWAYS show the true uncropped full-frame original!
  //    - In Wipe view: align cleanly to cropped region (and target processed aspect if straightened/keystoned)
  if (showingFullOriginal) {
    originalCanvas.width = pw;
    originalCanvas.height = ph;
    const octx = originalCanvas.getContext("2d");
    octx.putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), pw, ph), 0, 0);
    if (state.showGuides && !state.peekingOriginal) {
      drawOriginalGuides(octx, pw, ph, guides, true);
    }
  } else if (appliedCrop) {
    const croppedOrig = cropRgba(state.previewOrigRgba, pw, ph, appliedCrop);
    const targetW = state.lastProcWidth || croppedOrig.width;
    const targetH = state.lastProcHeight || croppedOrig.height;
    originalCanvas.width = targetW;
    originalCanvas.height = targetH;
    const octx = originalCanvas.getContext("2d");
    if (croppedOrig.width === targetW && croppedOrig.height === targetH) {
      octx.putImageData(new ImageData(croppedOrig.data, croppedOrig.width, croppedOrig.height), 0, 0);
    } else {
      // Scale cleanly to match post-level/perspective processed canvas without CSS stretching
      const tmp = document.createElement("canvas");
      tmp.width = croppedOrig.width;
      tmp.height = croppedOrig.height;
      tmp.getContext("2d").putImageData(new ImageData(croppedOrig.data, croppedOrig.width, croppedOrig.height), 0, 0);
      octx.drawImage(tmp, 0, 0, targetW, targetH);
    }
    if (state.showGuides) {
      drawProcessedGuides(octx, targetW, targetH, guides, true);
    }
  } else {
    const targetW = state.lastProcWidth || pw;
    const targetH = state.lastProcHeight || ph;
    originalCanvas.width = targetW;
    originalCanvas.height = targetH;
    const octx = originalCanvas.getContext("2d");
    if (pw === targetW && ph === targetH) {
      octx.putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), pw, ph), 0, 0);
    } else {
      const tmp = document.createElement("canvas");
      tmp.width = pw;
      tmp.height = ph;
      tmp.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), pw, ph), 0, 0);
      octx.drawImage(tmp, 0, 0, targetW, targetH);
    }
    if (state.showGuides) {
      drawOriginalGuides(octx, targetW, targetH, guides, true);
    }
  }

  // 3. Split-stage Original canvas: ALWAYS full uncropped original + live Rule Guides overlay
  splitOrigCanvas.width = pw;
  splitOrigCanvas.height = ph;
  const sctx = splitOrigCanvas.getContext("2d");
  sctx.putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), pw, ph), 0, 0);
  if (state.showGuides) {
    drawOriginalGuides(sctx, pw, ph, guides, true);
  }
}

async function activateImageFromUrl(url, name, reelId = null, isObjectUrl = false) {
  // Immediately abort any in-flight Gemini AI request so Photo A's recipe never lands on Photo B
  if (aiController) aiController.abortInFlight();
  saveActiveItemState();
  clearAlert();

  // Immediately clear stale report so Gemini/demo can NEVER send Photo A's telemetry with Photo B
  state.lastReport = null;
  previewRenderEpoch++;
  const myEpoch = previewRenderEpoch;

  setProcessing(true, `Loading ${name}…`);

  try {
    const img = await loadImageElement(url);
    if (myEpoch !== previewRenderEpoch) return;

    const targetId = reelId || `img-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    restoreOrResetItemState(targetId);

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

    // Show the newly loaded source photo immediately (dimmed 55% under shimmer) so canvases are NEVER blank!
    state.lastProcRgba = new Uint8ClampedArray(state.previewOrigRgba);
    state.lastProcWidth = pw;
    state.lastProcHeight = ph;
    redrawAllCanvases();
    updateWipeVisuals();

    fileNamePill.textContent = name;
    dimsPill.textContent =
      pw === state.fullWidth
        ? `${state.fullWidth}×${state.fullHeight}`
        : `${state.fullWidth}×${state.fullHeight} (${pw}×${ph})`;

    const thumbUrl = makeThumbDataUrl(img);
    addToReel({
      id: targetId,
      name,
      sourceUrl: url,
      thumbUrl,
      isObjectUrl,
    });

    await renderProcessedPreview();
  } catch (err) {
    setProcessing(false);
    const heicHint = HEIC_EXT_RE.test(name)
      ? " Most desktop/Android browsers cannot decode Apple HEIC files directly — convert to JPG/WebP or open in Safari."
      : "";
    showAlert(`Could not load "${name}": ${err.message || err}.${heicHint}`);
  }
}

// ---------------------------------------------------------------------------
// Engine Processing & Rendering (Coalesced Latest-Wins)
// ---------------------------------------------------------------------------

function currentOptions() {
  const s = state.aiRecipe ? state.aiStrength : 1.0;
  const delta = buildEffectiveDelta();
  const ruleToggles = { ...state.ruleToggles };

  if (state.aiRecipe) {
    const aiHasPersp =
      Math.abs(state.aiRecipe.delta?.verticalKeystone || 0) >= 1 ||
      Math.abs(state.aiRecipe.delta?.horizontalKeystone || 0) >= 1;
    if (!state.applyAiPerspective && aiHasPersp) {
      ruleToggles.m9Perspective = false;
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
    brilliance: effectiveBrillianceValue(),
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
  if (previewRendering) {
    previewQueued = true;
    return;
  }

  previewRendering = true;
  previewQueued = false;
  const epoch = previewRenderEpoch;
  if (!state.aiBusy) {
    setProcessing(true, "Applying True Color…");
  }

  try {
    const res = await runRawInWorker(
      state.previewOrigRgba,
      state.previewWidth,
      state.previewHeight,
      currentOptions(),
      true,
      false
    );

    if (epoch === previewRenderEpoch) {
      const procRgba = new Uint8ClampedArray(res.rgbaBuffer);
      state.lastProcRgba = procRgba;
      state.lastProcWidth = res.width;
      state.lastProcHeight = res.height;
      state.lastAutoControls = res.autoControls;
      state.lastReport = res.report;

      redrawAllCanvases();
      updateWipeVisuals();

      if (rules57Explorer) {
        rules57Explorer.updateReport(res.report.rules57, res.report.summary57);
      }
      if (aiController) {
        aiController.updateMetaBadge(res.report.summary57);
      }

      const nonColorTags = [];
      if (res.report.cropMeta?.enabled) {
        nonColorTags.push(res.report.cropMeta.ruleApplied || "Reframed");
      } else if (res.report.signals57?.hasSymmetryOverride && state.rule57.C5 !== false) {
        nonColorTags.push("C5 Symmetry Kept");
      }
      const maskCnt =
        (res.report.appliedDarkroom?.linearCount || 0) + (res.report.appliedDarkroom?.radialCount || 0);
      if (maskCnt > 0) {
        nonColorTags.push(`${maskCnt} Mask${maskCnt > 1 ? "s" : ""}`);
      } else if (res.report.applied57Ops?.skyDensityApplied) {
        nonColorTags.push("T6 Sky ND");
      }
      if (Math.abs(res.report.appliedKeystone?.vertical || 0) >= 2) {
        nonColorTags.push(
          `Perspective V${res.report.appliedKeystone.vertical > 0 ? "+" : ""}${res.report.appliedKeystone.vertical}`
        );
      }
      if (Math.abs(res.report.appliedHorizonDeg || 0) >= 0.4) {
        nonColorTags.push(
          `Level ${res.report.appliedHorizonDeg > 0 ? "+" : ""}${res.report.appliedHorizonDeg.toFixed(1)}°`
        );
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
    }
  } catch (err) {
    showAlert(`Processing error: ${err.message || err}`);
  } finally {
    previewRendering = false;
    if (previewQueued) {
      previewQueued = false;
      renderProcessedPreview();
    } else {
      if (!state.aiBusy) setProcessing(false);
      resolvePreviewWaiters();
    }
  }
}

// ---------------------------------------------------------------------------
// Inspect Panel (Full 57-Rule Telemetry Cards + Escaped HTML + Histogram)
// ---------------------------------------------------------------------------

function renderInspectPanel(report, origHist, procHist) {
  rulesFiredList.innerHTML = "";
  const rules = report?.rules || [];
  if (rules.length === 0) {
    rulesFiredList.innerHTML = `<div class="panel-note">All automatic rules bypassed (raw pass-through).</div>`;
  } else {
    for (const r of rules) {
      const pct = Math.max(0, Math.min(100, Math.round((r.strength || 0) * 100)));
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
  const s57 = report?.signals57;
  const sum57 = report?.summary57;

  const rows = [];
  if (sum57) {
    rows.push(["57-Rule Polish Score", `${sum57.gaspScore} / 100`]);
    rows.push(["Rules Active / Fired", `${sum57.enabledCount}/57 · ${sum57.appliedCount} applied`]);
  }
  if (s57) {
    rows.push([
      "Symmetry / 1-Pt (C5)",
      `${Math.round((s57.symmetryScore || 0) * 100)}%${s57.hasSymmetryOverride ? " (Override)" : ""}`,
    ]);
    rows.push([
      "Sky / Horizon (T6)",
      s57.hasSky ? `Sky ${Math.round((s57.skyCoverage || 0) * 100)}%` : "No open sky",
    ]);
  }
  rows.push(
    ["Subject pos.", `(${s.subject_x}, ${s.subject_y})`],
    ["Looking gaze X", s.gaze_bias_x],
    ["Edge clutter", `${Math.round((s.edge_clutter || 0) * 100)}%`],
    ["Horizon tilt", `${s.detected_horizon_deg}° → ${s.applied_horizon_deg}°`],
    ["Perspective V", `${s.detected_keystone_v || 0} → ${s.applied_keystone_v || 0}`],
    ["Subject conf.", `${Math.round((s.subject_confidence || 0) * 100)}%`],
    ["Black floor (p1 L)", s.p1_L],
    ["Midtone (p50 L)", s.p50_L],
    ["Highlight (p99 L)", s.p99_L],
    ["Illuminant CCT", `${s.cct_kelvin} K`],
    ["Skin coverage", `${((s.skin_coverage || 0) * 100).toFixed(1)}%`],
    ["WB gains (R/G/B)", Array.isArray(s.wb_gains) ? s.wb_gains.join(" / ") : "—"]
  );

  telemetryGrid.innerHTML = rows
    .map(
      ([k, v]) =>
        `<div class="tel-card"><div class="tel-key">${escapeHtml(k)}</div><div class="tel-val">${escapeHtml(v)}</div></div>`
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

  ctx.strokeStyle = "rgba(255,255,255,0.08)";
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

  drawCurve(origHist.l, "rgba(161, 161, 170, 0.22)", "rgba(161, 161, 170, 0.62)");
  drawCurve(procHist.r, "rgba(248, 113, 113, 0.14)", null);
  drawCurve(procHist.g, "rgba(93, 211, 158, 0.14)", null);
  drawCurve(procHist.b, "rgba(125, 211, 252, 0.14)", null);
  drawCurve(procHist.l, "rgba(233, 196, 106, 0.28)", "#e9c46a");
}

// ---------------------------------------------------------------------------
// View Modes, Accessible 60 fps Wipe Slider & Safe Peek Original
// ---------------------------------------------------------------------------

function updateWipeVisuals() {
  if (state.viewMode === "split" && !state.peekingOriginal) {
    compareStage.classList.add("hidden");
    splitStage.classList.remove("hidden");
    return;
  }
  splitStage.classList.add("hidden");
  compareStage.classList.remove("hidden");

  const showingFullOrig = state.peekingOriginal || state.viewMode === "original";
  let frac = state.wipeFraction;
  if (showingFullOrig) frac = 1.0;
  else if (state.viewMode === "processed") frac = 0.0;

  // In Original/Peek mode, make originalClip non-positioned flow so true uncropped aspect sizes cleanly
  if (showingFullOrig) {
    processedCanvas.classList.add("hidden");
    originalClip.style.position = "relative";
    originalClip.style.clipPath = "none";
  } else {
    processedCanvas.classList.remove("hidden");
    originalClip.style.position = "absolute";
    const pct = frac * 100;
    originalClip.style.clipPath = `inset(0 ${100 - pct}% 0 0)`;
    wipeLine.style.left = `${pct}%`;
  }

  const pctRounded = Math.round(state.wipeFraction * 100);
  if (wipeHandle) {
    wipeHandle.setAttribute("aria-valuenow", String(pctRounded));
    wipeHandle.setAttribute("aria-valuetext", `Original ${pctRounded}%, ClickPro ${100 - pctRounded}%`);
  }

  const showDivider = state.viewMode === "wipe" && !state.peekingOriginal;
  wipeLine.classList.toggle("hidden", !showDivider);

  // Smooth continuous opacity fade for Wipe side tags
  const origAlpha = frac < 0.08 ? 0 : Math.min(1, (frac - 0.08) / 0.14);
  const procAlpha = frac > 0.92 ? 0 : Math.min(1, (0.92 - frac) / 0.14);
  tagOriginal.style.opacity = String(origAlpha);
  tagClickPro.style.opacity = String(procAlpha);
  tagOriginal.classList.toggle("hidden", origAlpha <= 0.01);
  tagClickPro.classList.toggle("hidden", procAlpha <= 0.01);
}

let draggingWipe = false;
function setWipeFraction(f) {
  let clamped = Math.max(0.02, Math.min(0.98, f));
  if (Math.abs(clamped - 0.5) < 0.015) clamped = 0.5;
  state.wipeFraction = clamped;
  if (state.viewMode !== "wipe") {
    setViewMode("wipe");
  } else {
    updateWipeVisuals();
  }
}

function updateWipeFromPointer(clientX) {
  const rect = compareStage.getBoundingClientRect();
  if (rect.width <= 0) return;
  setWipeFraction((clientX - rect.left) / rect.width);
}

compareStage.addEventListener("pointerdown", (e) => {
  if (e.button !== 0 && e.pointerType === "mouse") return;
  if (state.viewMode === "original" || state.peekingOriginal) return;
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

if (wipeHandle) {
  wipeHandle.addEventListener("keydown", (e) => {
    const step = e.shiftKey ? 0.1 : 0.02;
    if (e.key === "ArrowLeft") {
      e.preventDefault();
      setWipeFraction(state.wipeFraction - step);
    } else if (e.key === "ArrowRight") {
      e.preventDefault();
      setWipeFraction(state.wipeFraction + step);
    } else if (e.key === "Home") {
      e.preventDefault();
      setWipeFraction(0.02);
    } else if (e.key === "End") {
      e.preventDefault();
      setWipeFraction(0.98);
    }
  });
}

function setViewMode(mode) {
  const prevFullOrig = state.viewMode === "original";
  state.viewMode = mode;
  document.querySelectorAll(".seg-btn").forEach((btn) => {
    const active = btn.dataset.view === mode;
    btn.classList.toggle("active", active);
    btn.setAttribute("aria-pressed", active ? "true" : "false");
  });
  if (prevFullOrig !== (mode === "original")) {
    redrawAllCanvases();
  }
  updateWipeVisuals();
}

document.querySelectorAll(".seg-btn").forEach((btn) => {
  btn.addEventListener("click", () => setViewMode(btn.dataset.view));
});

function setPeek(active) {
  if (state.peekingOriginal === active) return;
  state.peekingOriginal = active;
  peekOriginalBtn.classList.toggle("active", active);
  peekOriginalBtn.setAttribute("aria-pressed", active ? "true" : "false");
  redrawAllCanvases();
  updateWipeVisuals();
}

peekOriginalBtn.addEventListener("pointerdown", (e) => {
  e.preventDefault();
  setPeek(true);
});
peekOriginalBtn.addEventListener("pointerup", () => setPeek(false));
peekOriginalBtn.addEventListener("pointerleave", () => setPeek(false));
peekOriginalBtn.addEventListener("pointercancel", () => setPeek(false));
peekOriginalBtn.addEventListener("blur", () => setPeek(false));
peekOriginalBtn.addEventListener("keydown", (e) => {
  if (e.code === "Space" || e.key === "Enter") {
    e.preventDefault();
    setPeek(true);
  }
});
peekOriginalBtn.addEventListener("keyup", (e) => {
  if (e.code === "Space" || e.key === "Enter") {
    e.preventDefault();
    setPeek(false);
  }
});

window.addEventListener("keydown", (e) => {
  const tag = document.activeElement?.tagName;
  if (e.code === "Space" && tag !== "INPUT" && tag !== "BUTTON" && tag !== "SELECT" && tag !== "TEXTAREA") {
    e.preventDefault();
    if (!state.peekingOriginal) setPeek(true);
  }
});
window.addEventListener("keyup", (e) => {
  if (e.code === "Space" && state.peekingOriginal) {
    setPeek(false);
  }
});

function setShowGuides(enabled) {
  state.showGuides = Boolean(enabled);
  const showCropBoxChk = document.getElementById("showCropBoxChk");
  if (showCropBoxChk) showCropBoxChk.checked = state.showGuides;
  if (guidesToggleBtn) {
    guidesToggleBtn.classList.toggle("active", state.showGuides);
    guidesToggleBtn.setAttribute("aria-pressed", state.showGuides ? "true" : "false");
    guidesToggleBtn.textContent = state.showGuides ? "Guides: On" : "Guides: Off";
  }
  redrawAllCanvases();
}

guidesToggleBtn.addEventListener("click", () => setShowGuides(!state.showGuides));

// ---------------------------------------------------------------------------
// Accessible Rail Tabs (role="tab" / aria-selected / role="tabpanel")
// ---------------------------------------------------------------------------

function switchRailTab(tabKey) {
  document.querySelectorAll(".rail-tab").forEach((t) => {
    const active = t.dataset.tab === tabKey;
    t.classList.toggle("active", active);
    t.setAttribute("aria-selected", active ? "true" : "false");
  });
  document.querySelectorAll(".rail-panel").forEach((p) => {
    const active = p.id === `tab-${tabKey}`;
    p.classList.toggle("active", active);
    p.hidden = !active;
  });
}

document.querySelectorAll(".rail-tab").forEach((tab) => {
  tab.addEventListener("click", () => switchRailTab(tab.dataset.tab));
});

// ---------------------------------------------------------------------------
// Looks, Brilliance & 57-Rule Global Buttons
// ---------------------------------------------------------------------------

document.querySelectorAll(".look-btn").forEach((btn) => {
  btn.addEventListener("click", () => {
    state.look = btn.dataset.look;
    syncControlsUiFromState();
    saveActiveItemState();
    scheduleRender(0);
  });
});

function applyBrillianceValue(targetVal, delayMs) {
  const clamped = Math.max(-1, Math.min(1, targetVal));
  const aiB = state.aiRecipe ? (state.aiRecipe.brilliance || 0) * state.aiStrength : 0;
  state.manualBrilliance = clamped - aiB;
  brillianceSlider.value = String(clamped);
  brillianceVal.textContent = (clamped > 0 ? "+" : "") + clamped.toFixed(2);
  saveActiveItemState();
  scheduleRender(delayMs);
}

brillianceSlider.addEventListener("input", () => applyBrillianceValue(Number(brillianceSlider.value), 35));
brillianceSlider.addEventListener("dblclick", () => applyBrillianceValue(0, 0));
brillianceSlider.addEventListener("keydown", (e) => {
  if (e.key === "Home" || e.key === "Backspace") {
    e.preventDefault();
    applyBrillianceValue(0, 0);
  }
});
if (brillianceResetBtn) {
  brillianceResetBtn.addEventListener("click", () => applyBrillianceValue(0, 0));
}

allRulesOnBtn.addEventListener("click", () => {
  state.ruleToggles = state.aiRecipe
    ? { ...STUDIO_RULE_TOGGLES, m8AutoCompose: false, m10DepthFocus: false }
    : { ...STUDIO_RULE_TOGGLES };
  if (rules57Explorer) rules57Explorer.setAll(true);
  syncControlsUiFromState();
  saveActiveItemState();
  scheduleRender(0);
});

allRulesOffBtn.addEventListener("click", () => {
  for (const k of Object.keys(state.ruleToggles)) state.ruleToggles[k] = false;
  if (rules57Explorer) rules57Explorer.setAll(false);
  syncControlsUiFromState();
  saveActiveItemState();
  scheduleRender(0);
});

resetAdjustBtn.addEventListener("click", resetAdjustments);

// ---------------------------------------------------------------------------
// Keyboard-Accessible File Picker & Drag-and-Drop (Empty MIME + HEIC aware)
// ---------------------------------------------------------------------------

if (loadPhotosBtn && fileInput) {
  loadPhotosBtn.addEventListener("click", () => fileInput.click());
}

function isSupportedImageFile(file) {
  if (!file) return false;
  if (file.type && file.type.startsWith("image/")) return true;
  if (!file.type && IMAGE_EXT_RE.test(file.name || "")) return true;
  return false;
}

function handleFiles(fileList) {
  const all = Array.from(fileList || []);
  const files = all.filter(isSupportedImageFile);
  if (files.length === 0) {
    if (all.length > 0) {
      showAlert("Unsupported file type. Please choose JPG, PNG, WebP, or AVIF images.");
    }
    return;
  }
  if (state.webcamStream) stopWebcam();

  files.forEach((file, index) => {
    const objUrl = URL.createObjectURL(file);
    const id = `local-${Date.now()}-${index}-${Math.random().toString(36).slice(2, 5)}`;
    if (index === 0) {
      activateImageFromUrl(objUrl, file.name, id, true);
    } else {
      // Generate lightweight 144x108 thumbnail asynchronously so 48MP blobs aren't bound to <img>
      loadImageElement(objUrl)
        .then((img) => {
          const thumbUrl = makeThumbDataUrl(img);
          state.reel.push({ id, name: file.name, sourceUrl: objUrl, thumbUrl, isObjectUrl: true });
          while (state.reel.length > MAX_REEL_ITEMS) {
            const evictIdx = state.reel.findIndex((r) => r.isObjectUrl && r.id !== state.activeItemId && r.id !== id);
            if (evictIdx < 0) break;
            const [evicted] = state.reel.splice(evictIdx, 1);
            revokeItemObjectUrl(evicted);
            itemStates.delete(evicted.id);
          }
          renderFilmstrip();
        })
        .catch(() => {
          URL.revokeObjectURL(objUrl);
          showToast(`Skipped unreadable image: ${file.name}`);
        });
    }
  });

  if (files.length > 1) {
    showToast(`Loading ${files.length} photos into Test Reel.`);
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
// Live Webcam Tester (uses independent aux worker jobs, never drops previews)
// ---------------------------------------------------------------------------

const camOffscreen = document.createElement("canvas");
let camBusy = false;

async function startWebcam() {
  if (!webcamVideo || !webcamStage) return;
  clearAlert();
  try {
    if (!navigator.mediaDevices?.getUserMedia) {
      throw new Error("Camera access requires HTTPS or localhost.");
    }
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
    if (webcamBtn) webcamBtn.setAttribute("aria-pressed", "true");
    showToast("Live webcam preview active (color & tone rules running live).");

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
          const res = await runRawInWorker(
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
            false,
            true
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
    showAlert(`Webcam unavailable: ${err.message || err}`);
  }
}

function stopWebcam() {
  cancelAnimationFrame(state.webcamRafId);
  if (state.webcamStream) {
    state.webcamStream.getTracks().forEach((t) => t.stop());
    state.webcamStream = null;
  }
  if (webcamVideo) webcamVideo.srcObject = null;
  if (webcamStage) webcamStage.classList.add("hidden");
  if (webcamBtn) webcamBtn.setAttribute("aria-pressed", "false");
  updateWipeVisuals();
}

if (webcamBtn) {
  webcamBtn.addEventListener("click", () => {
    if (state.webcamStream) stopWebcam();
    else startWebcam();
  });
}
if (stopWebcamBtn) stopWebcamBtn.addEventListener("click", stopWebcam);

if (snapWebcamBtn) {
  snapWebcamBtn.addEventListener("click", () => {
  if (!state.webcamStream || webcamVideo.videoWidth <= 0) return;
  const snap = document.createElement("canvas");
  snap.width = webcamVideo.videoWidth;
  snap.height = webcamVideo.videoHeight;
  snap.getContext("2d").drawImage(webcamVideo, 0, 0);
  stopWebcam();
  snap.toBlob(
    (blob) => {
      if (!blob) return;
      const objUrl = URL.createObjectURL(blob);
      const ts = new Date().toISOString().replace(/[:.]/g, "-").slice(11, 19);
      activateImageFromUrl(objUrl, `webcam_${ts}.jpg`, null, true);
      showToast("Captured webcam frame — drag Wipe to inspect!");
    },
    "image/jpeg",
    0.94
  );
});
}

// ---------------------------------------------------------------------------
// Export Dropdown & Async canvas.toBlob() Exports (<= 16 MP iOS-Safe)
// ---------------------------------------------------------------------------

function closeExportMenu() {
  if (!exportDropdown || !exportMenuBtn) return;
  exportDropdown.classList.add("hidden");
  exportMenuBtn.setAttribute("aria-expanded", "false");
}

if (exportMenuBtn && exportDropdown) {
  exportMenuBtn.addEventListener("click", (e) => {
    e.stopPropagation();
    const opening = exportDropdown.classList.contains("hidden");
    exportDropdown.classList.toggle("hidden", !opening);
    exportMenuBtn.setAttribute("aria-expanded", opening ? "true" : "false");
  });
  document.addEventListener("click", (e) => {
    if (!exportDropdown.classList.contains("hidden") && !exportDropdown.contains(e.target) && e.target !== exportMenuBtn) {
      closeExportMenu();
    }
  });
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") closeExportMenu();
  });
}

function downloadCanvasAsBlob(canvas, mime, quality, filename) {
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (blob) => {
        if (!blob) {
          reject(new Error("Browser failed to encode export image."));
          return;
        }
        const url = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = url;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 10000);
        resolve();
      },
      mime,
      quality
    );
  });
}

exportJpgBtn.addEventListener("click", async () => {
  closeExportMenu();
  if (!state.sourceBitmap) return;
  exportJpgBtn.disabled = true;

  const totalPx = state.fullWidth * state.fullHeight;
  let expW = state.fullWidth;
  let expH = state.fullHeight;
  let clampedNote = "";
  if (totalPx > MAX_EXPORT_PIXELS) {
    const scale = Math.sqrt(MAX_EXPORT_PIXELS / totalPx);
    expW = Math.max(1, Math.floor(state.fullWidth * scale));
    expH = Math.max(1, Math.floor(state.fullHeight * scale));
    clampedNote = " (16 MP safe limit)";
  }

  setProcessing(true, `Exporting ${expW}×${expH} JPEG…`);

  try {
    const fullCanvas = document.createElement("canvas");
    fullCanvas.width = expW;
    fullCanvas.height = expH;
    const fctx = fullCanvas.getContext("2d", { willReadFrequently: true });
    if (!fctx) throw new Error("Canvas memory limit reached on this device.");
    fctx.drawImage(state.sourceBitmap, 0, 0, expW, expH);
    const fullRgba = fctx.getImageData(0, 0, expW, expH).data;

    // Transfer the fresh ImageData buffer directly (avoids redundant 64 MB copy!)
    const res = await runRawInWorker(fullRgba, expW, expH, currentOptions(), false, true);

    const outCanvas = document.createElement("canvas");
    outCanvas.width = res.width;
    outCanvas.height = res.height;
    const octx = outCanvas.getContext("2d");
    if (!octx) throw new Error("Output canvas allocation failed.");
    octx.putImageData(new ImageData(new Uint8ClampedArray(res.rgbaBuffer), res.width, res.height), 0, 0);

    const base = state.sourceName.replace(/\.[^.]+$/, "");
    await downloadCanvasAsBlob(outCanvas, "image/jpeg", 0.95, `clickpro_${base}.jpg`);
    showToast(`Saved ${res.width}×${res.height} JPEG${clampedNote} (${res.report.elapsedMs} ms)`);
  } catch (err) {
    showAlert(`Export failed: ${err.message || err}`);
  } finally {
    exportJpgBtn.disabled = false;
    if (!previewRendering && !state.aiBusy) setProcessing(false);
  }
});

exportCompareBtn.addEventListener("click", async () => {
  closeExportMenu();
  if (!state.lastProcRgba || !state.previewOrigRgba) return;
  try {
    const ow = state.previewWidth;
    const oh = state.previewHeight;
    const pw = state.lastProcWidth;
    const ph = state.lastProcHeight;
    const targetH = Math.max(oh, ph);
    const oDrawW = Math.round((ow * targetH) / oh);
    const pDrawW = Math.round((pw * targetH) / ph);
    const gap = 14;
    const pad = 16;

    const cleanOrig = document.createElement("canvas");
    cleanOrig.width = ow;
    cleanOrig.height = oh;
    cleanOrig.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(state.previewOrigRgba), ow, oh), 0, 0);

    const cleanProc = document.createElement("canvas");
    cleanProc.width = pw;
    cleanProc.height = ph;
    cleanProc.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(state.lastProcRgba), pw, ph), 0, 0);

    const comp = document.createElement("canvas");
    comp.width = oDrawW + pDrawW + gap + pad * 2;
    comp.height = targetH + pad * 2 + 34;
    const ctx = comp.getContext("2d");
    ctx.fillStyle = "#000000";
    ctx.fillRect(0, 0, comp.width, comp.height);

    ctx.drawImage(cleanOrig, pad, pad + 30, oDrawW, targetH);
    ctx.drawImage(cleanProc, pad + oDrawW + gap, pad + 30, pDrawW, targetH);

    ctx.font = "600 16px -apple-system, BlinkMacSystemFont, Segoe UI, sans-serif";
    ctx.fillStyle = "#a1a1aa";
    ctx.fillText("Original", pad, pad + 20);
    ctx.fillStyle = "#e9c46a";
    const label = state.aiRecipe
      ? `ClickPro AI Second Opinion (${state.look.replace("_", " ")})`
      : `ClickPro True Color (${state.look.replace("_", " ")})`;
    ctx.fillText(label, pad + oDrawW + gap, pad + 20);

    const base = state.sourceName.replace(/\.[^.]+$/, "");
    await downloadCanvasAsBlob(comp, "image/png", undefined, `clickpro_compare_${base}.png`);
    showToast("Saved Before/After comparison PNG.");
  } catch (err) {
    showAlert(`Comparison export failed: ${err.message || err}`);
  }
});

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
        // Never overwrite AI recipe's disabled deterministic crop/DoF flags when toggling a 57-rule checkbox!
        state.ruleToggles = state.aiRecipe
          ? { ...STUDIO_RULE_TOGGLES, m8AutoCompose: false, m10DepthFocus: false }
          : { ...STUDIO_RULE_TOGGLES };
        saveActiveItemState();
        scheduleRender(0);
      },
    });
  }

  // Strictly lazy-load AI controller ONLY in studio-ai/ (studio-rules/ loads ZERO AI code)
  if (IS_AI_MODE) {
    const { initAiPanel } = await import("./ai-panel.js");
    aiController = initAiPanel({
      state,
      showToast,
      showAlert,
      clearAlert,
      setProcessing,
      switchRailTab,
      syncControlsUiFromState,
      scheduleRender,
      saveActiveItemState,
      renderFilmstrip,
      setShowGuides,
      ensurePreviewAnalyzed,
      isPreviewRendering,
    });
  }

  for (const s of BUILTIN_SAMPLES) {
    state.reel.push({ id: s.id, name: s.name, sourceUrl: s.url, thumbUrl: s.url, isObjectUrl: false });
  }
  renderFilmstrip();

  setViewMode("wipe");
  setShowGuides(false);

  const first = BUILTIN_SAMPLES[0];
  await activateImageFromUrl(first.url, first.name, first.id, false);
}

init();
