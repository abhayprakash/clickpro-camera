import {
  DEFAULT_RULE_57_MAP,
  STUDIO_RULE_TOGGLES,
  ZERO_CONTROLS,
  cropRgba,
  processRgba,
} from "./engine/clickpro-engine.js";
import { drawOriginalGuides, drawProcessedGuides } from "./engine/guides-overlay.js";
import { createRules57Explorer } from "./engine/rules-ui-57.js";

const PREVIEW_MAX_EDGE = 1280;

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

const fileInput = document.getElementById("fileInput");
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
  webcamStream: null,
  webcamRafId: 0,
  jobSeq: 0,
  pendingDebounce: 0,
};

let rules57Explorer = null;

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
  toastTimer = setTimeout(() => toastEl.classList.add("hidden"), 2600);
}

function escapeHtml(str) {
  return String(str || "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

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

function syncAutoControlBadges(autoControls) {
  for (const [key, badge] of adjustAutoBadges.entries()) {
    const v = autoControls?.[key] ?? 0;
    badge.textContent = `Auto ${formatDeltaVal(key, v)}`;
  }
}

function resetAdjustments() {
  state.delta = { ...ZERO_CONTROLS };
  for (const [key, input] of adjustInputs.entries()) {
    input.value = "0";
    adjustValueLabels.get(key).textContent = formatDeltaVal(key, 0);
  }
  scheduleRender(0);
}

function loadImageElement(src) {
  return new Promise((resolve, reject) => {
    const img = new Image();
    try {
      const resolved = new URL(src, window.location.href);
      if (resolved.origin !== window.location.origin && /^https?:$/.test(resolved.protocol)) {
        img.crossOrigin = "anonymous";
      }
    } catch (_) {
      // Same-origin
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
  if (!state.reel.find((r) => r.id === entry.id)) state.reel.push(entry);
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
  const guides = state.lastReport?.guides || null;
  const appliedCrop = guides?.cropRect?.enabled ? guides.cropRect : null;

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
  drawProcessedGuides(pctx, splitProcCanvas.width, splitProcCanvas.height, state.lastReport?.guides || null, state.showGuides);
}

async function activateImageFromUrl(url, name, reelId = null) {
  try {
    statusSpinner.classList.remove("hidden");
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
    showToast("Loaded photo — 100% deterministic 10-rule engine, zero AI!");
    return true;
  }
  if (pending.srcUrl) {
    try {
      const localUrl = await fetchImageAsObjectUrl(pending.srcUrl, pending.sourceTabId);
      await activateImageFromUrl(localUrl, pending.name || "web-photo.jpg");
      showToast("Loaded photo — 100% deterministic 10-rule engine, zero AI!");
      return true;
    } catch (err) {
      showToast(`Couldn't fetch web image (${err.message}). Drag it directly into Studio.`);
      return false;
    }
  }
  return false;
}

function currentOptions() {
  return {
    look: state.look,
    brilliance: state.brilliance,
    autoLevelHorizon: state.ruleToggles.m6HorizonLevel && state.rule57.C1 !== false,
    ruleToggles: { ...state.ruleToggles },
    enable57Rules: true,
    rule57: { ...state.rule57 },
    delta: { ...state.delta },
  };
}

function scheduleRender(delayMs = 30) {
  clearTimeout(state.pendingDebounce);
  if (delayMs <= 0) renderProcessedPreview();
  else state.pendingDebounce = setTimeout(renderProcessedPreview, delayMs);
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

    processedCanvas.width = res.width;
    processedCanvas.height = res.height;
    processedCanvas.getContext("2d").putImageData(new ImageData(procRgba, res.width, res.height), 0, 0);

    redrawOriginalCanvases();
    redrawProcessedSplitCanvas();

    if (rules57Explorer) {
      rules57Explorer.updateReport(res.report.rules57, res.report.summary57);
    }

    const nonColorTags = [];
    if (res.report.cropMeta?.enabled) {
      nonColorTags.push(res.report.cropMeta.ruleApplied || "Auto-Compose");
    } else if (res.report.signals57?.hasSymmetryOverride && state.rule57.C5 !== false) {
      nonColorTags.push("C5 Symmetry Kept");
    }
    if (res.report.applied57Ops?.skyDensityApplied) {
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
    if (res.report.summary57) {
      nonColorTags.push(`${res.report.summary57.appliedCount}/${res.report.summary57.total} Fired`);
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
    if (reqId >= state.jobSeq) statusSpinner.classList.add("hidden");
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
  if (origHist && procHist) drawHistogram(origHist, procHist);
  const s = report?.sceneSummary;
  if (!s) return;
  const sig = report?.signals57;
  const sum57 = report?.summary57;
  const rows = [
    ["57-Rule Gasp Score", sum57 ? `${sum57.gaspScore} / 100` : "—"],
    ["Rules Active / Fired", sum57 ? `${sum57.enabledCount}/57 (${sum57.appliedCount} fired)` : "—"],
    ["Symmetry / 1-Pt (C5)", sig ? `${Math.round(sig.symmetryScore * 100)}%${sig.hasOnePointPerspective ? " · 1-Pt" : ""}` : "—"],
    ["Sky / Horizon (T6)", sig ? (sig.hasSky ? `Sky ${Math.round(sig.skyCoverage * 100)}%` : "No open sky") : "—"],
    ["Subject pos.", `(${s.subject_x}, ${s.subject_y})`],
    ["Looking gaze X", s.gaze_bias_x],
    ["Edge clutter", `${Math.round((s.edge_clutter || 0) * 100)}%`],
    ["Horizon tilt", `${s.detected_horizon_deg}° → ${s.applied_horizon_deg}°`],
    ["Perspective V", `${s.detected_keystone_v || 0} → ${s.applied_keystone_v || 0}`],
    ["Black floor (p1 L)", s.p1_L],
    ["Midtone (p50 L)", s.p50_L],
    ["Highlight (p99 L)", s.p99_L],
    ["Illuminant CCT", `${s.cct_kelvin} K`],
    ["Skin coverage", `${(s.skin_coverage * 100).toFixed(1)}%`],
  ];
  telemetryGrid.innerHTML = rows
    .map(([k, v]) => `<div class="tel-card"><div class="tel-key">${k}</div><div class="tel-val">${v}</div></div>`)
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
      ctx.lineTo((i / 255) * w, h - Math.min(1, arr[i] / maxVal) * (h - 8));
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
  let f = Math.max(0.02, Math.min(0.98, (clientX - rect.left) / rect.width));
  if (Math.abs(f - 0.5) < 0.018) f = 0.5;
  state.wipeFraction = f;
  if (state.viewMode !== "wipe") setViewMode("wipe");
  else updateWipeVisuals();
}

compareStage.addEventListener("pointerdown", (e) => {
  if (e.button !== 0) return;
  draggingWipe = true;
  compareStage.setPointerCapture(e.pointerId);
  updateWipeFromPointer(e.clientX);
});
compareStage.addEventListener("pointermove", (e) => {
  if (draggingWipe) updateWipeFromPointer(e.clientX);
});
compareStage.addEventListener("pointerup", () => { draggingWipe = false; });
compareStage.addEventListener("pointercancel", () => { draggingWipe = false; });

function setViewMode(mode) {
  state.viewMode = mode;
  document.querySelectorAll(".seg-btn").forEach((btn) => btn.classList.toggle("active", btn.dataset.view === mode));
  updateWipeVisuals();
}
document.querySelectorAll(".seg-btn").forEach((btn) => btn.addEventListener("click", () => setViewMode(btn.dataset.view)));

guidesToggleBtn.addEventListener("click", () => {
  state.showGuides = !state.showGuides;
  guidesToggleBtn.classList.toggle("active", state.showGuides);
  guidesToggleBtn.textContent = state.showGuides ? "Rule Guides: On" : "Rule Guides: Off";
  redrawOriginalCanvases();
  redrawProcessedSplitCanvas();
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
  if (e.code === "Space" && document.activeElement?.tagName !== "INPUT" && document.activeElement?.tagName !== "BUTTON") {
    e.preventDefault();
    if (!state.peekingOriginal) setPeek(true);
  }
});
window.addEventListener("keyup", (e) => {
  if (e.code === "Space" && state.peekingOriginal) setPeek(false);
});

document.querySelectorAll(".rail-tab").forEach((tab) => {
  tab.addEventListener("click", () => {
    const key = tab.dataset.tab;
    document.querySelectorAll(".rail-tab").forEach((t) => t.classList.toggle("active", t === tab));
    document.querySelectorAll(".rail-panel").forEach((p) => p.classList.toggle("active", p.id === `tab-${key}`));
  });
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
  scheduleRender(0);
});
allRulesOffBtn.addEventListener("click", () => {
  for (const k of Object.keys(state.ruleToggles)) state.ruleToggles[k] = false;
  if (rules57Explorer) rules57Explorer.setAll(false);
  scheduleRender(0);
});
resetAdjustBtn.addEventListener("click", resetAdjustments);

function handleFiles(fileList) {
  const files = Array.from(fileList || []).filter((f) => f.type.startsWith("image/"));
  if (files.length === 0) return;
  if (state.webcamStream) stopWebcam();
  files.forEach((file, index) => {
    const objUrl = URL.createObjectURL(file);
    const id = `local-${Date.now()}-${index}`;
    if (index === 0) activateImageFromUrl(objUrl, file.name, id);
    else {
      state.reel.push({ id, name: file.name, sourceUrl: objUrl, thumbUrl: objUrl });
      renderFilmstrip();
    }
  });
}
fileInput.addEventListener("change", (e) => {
  handleFiles(e.target.files);
  fileInput.value = "";
});

let dragDepth = 0;
viewport.addEventListener("dragenter", (e) => { e.preventDefault(); dragDepth++; dropOverlay.classList.remove("hidden"); });
viewport.addEventListener("dragover", (e) => e.preventDefault());
viewport.addEventListener("dragleave", () => { dragDepth = Math.max(0, dragDepth - 1); if (dragDepth === 0) dropOverlay.classList.add("hidden"); });
viewport.addEventListener("drop", (e) => { e.preventDefault(); dragDepth = 0; dropOverlay.classList.add("hidden"); handleFiles(e.dataTransfer?.files); });

const camOffscreen = document.createElement("canvas");
let camBusy = false;
async function startWebcam() {
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ video: { width: { ideal: 1280 }, height: { ideal: 720 } }, audio: false });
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
          const s = Math.min(1, 420 / Math.max(webcamVideo.videoWidth, webcamVideo.videoHeight));
          const cw = Math.max(16, Math.round(webcamVideo.videoWidth * s));
          const ch = Math.max(16, Math.round(webcamVideo.videoHeight * s));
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
              ruleToggles: { ...baseOpts.ruleToggles, m8AutoCompose: false, m9Perspective: false, m10DepthFocus: false },
            },
            false
          );
          if (state.webcamStream) {
            webcamCanvas.width = res.width;
            webcamCanvas.height = res.height;
            webcamCanvas.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(res.rgbaBuffer), res.width, res.height), 0, 0);
            timingPill.textContent = `Live ${res.report.elapsedMs} ms`;
          }
        } catch (_) {
          // Ignore transient drop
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

webcamBtn.addEventListener("click", () => { if (state.webcamStream) stopWebcam(); else startWebcam(); });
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
});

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
    outCanvas.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(res.rgbaBuffer), res.width, res.height), 0, 0);
    const base = state.sourceName.replace(/\.[^.]+$/, "");
    triggerDownload(outCanvas.toDataURL("image/jpeg", 0.95), `clickpro_57rules_${base}.jpg`);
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
  ctx.fillText(`ClickPro All 57 Rules (${state.look.replace("_", " ")})`, pad + oDrawW + gap, pad + 20);
  const base = state.sourceName.replace(/\.[^.]+$/, "");
  triggerDownload(comp.toDataURL("image/png"), `clickpro_57rules_compare_${base}.png`);
  showToast("Saved Before/After comparison PNG!");
});

if (typeof chrome !== "undefined" && chrome.runtime?.onMessage) {
  chrome.runtime.onMessage.addListener((msg) => {
    if (msg?.type === "CLICKPRO_LOAD_PENDING") loadPendingFromExtensionStorage();
  });
}

async function init() {
  buildAdjustSliders();
  if (rules57Host) {
    rules57Explorer = createRules57Explorer({
      hostEl: rules57Host,
      rule57Map: state.rule57,
      onChange: () => {
        // Keep base high-level toggles enabled whenever user adjusts individual 57 rules
        state.ruleToggles = { ...STUDIO_RULE_TOGGLES };
        scheduleRender(0);
      },
    });
  }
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
