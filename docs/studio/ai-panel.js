/**
 * ClickPro Optional AI Second Opinion Panel (Dynamically loaded ONLY in studio-ai/)
 * - Tab-scoped sessionStorage by default + opt-in "Remember on this device" (localStorage)
 * - Auto-reads pasted key on Run AI + Enter submits + Show/Hide eye toggle
 * - AbortController with 25s timeout + Cancel button + cross-photo race protection
 * - Full HTTP 400/401/403/404/429 persistent dismissible alert banner
 */
import { STUDIO_RULE_TOGGLES, ZERO_CONTROLS } from "./engine/clickpro-engine.js";
import {
  DEFAULT_GEMINI_MODEL,
  SUPPORTED_GEMINI_MODELS,
  requestAiPhotoRecipe,
  sanitizeAiRecipe,
} from "./engine/ai-director.js";

const STORAGE_KEY_API = "clickproGeminiApiKey";
const STORAGE_KEY_MODEL = "clickproGeminiModel";
const STORAGE_KEY_REMEMBER = "clickproGeminiRemember";
const AI_PREVIEW_MAX_EDGE = 768;

function escapeHtml(str) {
  return String(str || "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function hasAnyHsl(hsl) {
  if (!hsl) return false;
  return Object.values(hsl).some(
    (b) => b && (Math.abs(b.hue || 0) >= 1 || Math.abs(b.sat || 0) >= 1 || Math.abs(b.lum || 0) >= 1)
  );
}

export function initAiPanel(ctx) {
  const { state } = ctx;

  const topAiDirectBtn = document.getElementById("topAiDirectBtn");
  const keyStatusBadge = document.getElementById("keyStatusBadge");
  const apiKeyEditor = document.getElementById("apiKeyEditor");
  const apiKeyCompact = document.getElementById("apiKeyCompact");
  const compactModelLabel = document.getElementById("compactModelLabel");
  const geminiKeyInput = document.getElementById("geminiKeyInput");
  const toggleKeyVisBtn = document.getElementById("toggleKeyVisBtn");
  const rememberKeyChk = document.getElementById("rememberKeyChk");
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
  const aiStrengthResetBtn = document.getElementById("aiStrengthResetBtn");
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

  if (!geminiModelSelect || !runAiBtn) return null;

  // Populate model dropdown from single source of truth
  geminiModelSelect.innerHTML = SUPPORTED_GEMINI_MODELS.map(
    (m) => `<option value="${escapeHtml(m.id)}">${escapeHtml(m.label)}</option>`
  ).join("");
  const validModelIds = new Set(SUPPORTED_GEMINI_MODELS.map((m) => m.id));

  let activeAbortController = null;

  // -------------------------------------------------------------------------
  // Browser Key Storage (sessionStorage default + opt-in localStorage)
  // -------------------------------------------------------------------------

  function readStorage(key) {
    try {
      const s = window.sessionStorage.getItem(key);
      if (s !== null) return s;
    } catch (_) {
      // Ignore storage access errors
    }
    try {
      return window.localStorage.getItem(key) || "";
    } catch (_) {
      return "";
    }
  }

  function persistKey(key, remember) {
    try {
      if (key) window.sessionStorage.setItem(STORAGE_KEY_API, key);
      else window.sessionStorage.removeItem(STORAGE_KEY_API);
    } catch (_) {
      // Ignore
    }
    try {
      if (remember && key) {
        window.localStorage.setItem(STORAGE_KEY_API, key);
        window.localStorage.setItem(STORAGE_KEY_REMEMBER, "1");
      } else {
        window.localStorage.removeItem(STORAGE_KEY_API);
        window.localStorage.removeItem(STORAGE_KEY_REMEMBER);
      }
    } catch (_) {
      // Ignore
    }
  }

  function persistModel(model) {
    try {
      window.sessionStorage.setItem(STORAGE_KEY_MODEL, model);
    } catch (_) {
      // Ignore
    }
    try {
      if (rememberKeyChk?.checked) {
        window.localStorage.setItem(STORAGE_KEY_MODEL, model);
      }
    } catch (_) {
      // Ignore
    }
  }

  function updateKeyUi(authFailed = false) {
    const hasKey = Boolean(state.geminiApiKey);
    const remembered = Boolean(rememberKeyChk?.checked);
    if (authFailed) {
      keyStatusBadge.textContent = "Check key";
      keyStatusBadge.classList.remove("saved");
    } else if (hasKey) {
      keyStatusBadge.textContent = remembered ? "Saved on device" : "Session key";
      keyStatusBadge.classList.add("saved");
    } else {
      keyStatusBadge.textContent = "No key";
      keyStatusBadge.classList.remove("saved");
    }

    geminiModelSelect.value = validModelIds.has(state.geminiModel) ? state.geminiModel : DEFAULT_GEMINI_MODEL;
    const opt = geminiModelSelect.options[geminiModelSelect.selectedIndex];
    compactModelLabel.textContent = opt ? opt.textContent : state.geminiModel;

    if (hasKey && !authFailed) {
      apiKeyEditor.classList.add("hidden");
      apiKeyCompact.classList.remove("hidden");
    } else {
      apiKeyEditor.classList.remove("hidden");
      apiKeyCompact.classList.add("hidden");
    }
  }

  function loadSavedSettings() {
    let remembered = false;
    try {
      remembered = window.localStorage.getItem(STORAGE_KEY_REMEMBER) === "1";
    } catch (_) {
      remembered = false;
    }
    if (rememberKeyChk) rememberKeyChk.checked = remembered;

    state.geminiApiKey = readStorage(STORAGE_KEY_API).trim();
    const savedModel = readStorage(STORAGE_KEY_MODEL) || DEFAULT_GEMINI_MODEL;
    state.geminiModel = validModelIds.has(savedModel) ? savedModel : DEFAULT_GEMINI_MODEL;
    geminiKeyInput.value = state.geminiApiKey;
    updateKeyUi(false);
  }

  function commitKeyFromInput(silent = false) {
    const typed = geminiKeyInput.value.trim();
    const model = geminiModelSelect.value || DEFAULT_GEMINI_MODEL;
    state.geminiModel = validModelIds.has(model) ? model : DEFAULT_GEMINI_MODEL;
    persistModel(state.geminiModel);

    if (!typed) {
      if (!silent) ctx.showToast("Paste your Gemini API key first.");
      return false;
    }
    state.geminiApiKey = typed;
    persistKey(typed, Boolean(rememberKeyChk?.checked));
    updateKeyUi(false);
    if (!silent) {
      ctx.showToast(
        rememberKeyChk?.checked
          ? "Gemini API key saved on this device."
          : "Gemini API key ready for this browser tab."
      );
    }
    return true;
  }

  saveKeyBtn.addEventListener("click", () => {
    commitKeyFromInput(false);
  });

  clearKeyBtn.addEventListener("click", () => {
    state.geminiApiKey = "";
    geminiKeyInput.value = "";
    if (rememberKeyChk) rememberKeyChk.checked = false;
    persistKey("", false);
    updateKeyUi(false);
    ctx.clearAlert();
    ctx.showToast("Gemini API key cleared.");
  });

  editKeyBtn.addEventListener("click", () => {
    apiKeyEditor.classList.remove("hidden");
    apiKeyCompact.classList.add("hidden");
    geminiKeyInput.value = state.geminiApiKey;
    geminiKeyInput.focus();
  });

  if (toggleKeyVisBtn) {
    toggleKeyVisBtn.addEventListener("click", () => {
      const showing = geminiKeyInput.type === "text";
      geminiKeyInput.type = showing ? "password" : "text";
      toggleKeyVisBtn.setAttribute("aria-pressed", showing ? "false" : "true");
      toggleKeyVisBtn.setAttribute("aria-label", showing ? "Show API key" : "Hide API key");
      toggleKeyVisBtn.title = showing ? "Show API key" : "Hide API key";
    });
  }

  if (rememberKeyChk) {
    rememberKeyChk.addEventListener("change", () => {
      const key = geminiKeyInput.value.trim() || state.geminiApiKey;
      persistKey(key, rememberKeyChk.checked);
      if (state.geminiApiKey) updateKeyUi(false);
    });
  }

  geminiModelSelect.addEventListener("change", () => {
    state.geminiModel = geminiModelSelect.value;
    persistModel(state.geminiModel);
    updateKeyUi(false);
  });

  geminiKeyInput.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      if (commitKeyFromInput(true)) {
        triggerLiveGeminiDirect();
      }
    }
  });

  // -------------------------------------------------------------------------
  // AI Recipe Application & UI Rendering
  // -------------------------------------------------------------------------

  function encodePreviewJpegBase64() {
    if (!state.sourceBitmap) return null;
    const s = Math.min(1, AI_PREVIEW_MAX_EDGE / Math.max(state.fullWidth, state.fullHeight));
    const w = Math.max(32, Math.round(state.fullWidth * s));
    const h = Math.max(32, Math.round(state.fullHeight * s));
    const c = document.createElement("canvas");
    c.width = w;
    c.height = h;
    c.getContext("2d").drawImage(state.sourceBitmap, 0, 0, w, h);
    const dataUrl = c.toDataURL("image/jpeg", 0.80);
    return dataUrl.split(",")[1];
  }

  function syncAiControlsFromState() {
    const recipe = state.aiRecipe;
    const pct = Math.round((state.aiStrength ?? 1) * 100);
    if (aiStrengthSlider) aiStrengthSlider.value = String(pct);
    if (aiStrengthVal) aiStrengthVal.textContent = `${pct}%`;

    if (!recipe) {
      aiResultSection.classList.add("hidden");
      return;
    }

    const hasMasks =
      (recipe.darkroom?.linearMasks?.length || 0) > 0 || (recipe.darkroom?.radialMasks?.length || 0) > 0;
    const hasGrade = hasAnyHsl(recipe.darkroom?.hsl) || Boolean(recipe.darkroom?.colorGrade?.enabled);
    const hasPersp =
      Math.abs(recipe.delta?.verticalKeystone || 0) >= 1 || Math.abs(recipe.delta?.horizontalKeystone || 0) >= 1;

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
    if (showCropBoxChk) showCropBoxChk.checked = state.showGuides;

    renderAiRecipeCard(recipe, state.aiMetaBaseLabel);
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
      "Dial Edit Strength or toggle individual darkroom layers without affecting manual Adjust sliders.";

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

  function applyAiRecipeToState(recipe, metaLabel) {
    if (!state.preAiSnapshot) {
      state.preAiSnapshot = {
        look: state.look,
        brilliance: state.manualBrilliance,
        ruleToggles: { ...state.ruleToggles },
        manualDelta: { ...state.manualDelta },
      };
    }
    state.aiRecipe = recipe;
    state.aiMetaBaseLabel = metaLabel || "AI Second Opinion";
    state.aiStrength = 1.0;

    state.look = recipe.look;
    state.ruleToggles = { ...recipe.ruleToggles };
    // Keep manual overrides zeroed when applying a fresh AI recipe so Adjust sliders display exact recipe values
    state.manualDelta = { ...ZERO_CONTROLS };
    state.manualBrilliance = 0;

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

    syncAiControlsFromState();
    ctx.syncControlsUiFromState();
    ctx.saveActiveItemState();
    ctx.renderFilmstrip();
    ctx.scheduleRender(0);
  }

  function clearAiRecipe(restorePrevious = false) {
    if (restorePrevious && state.preAiSnapshot) {
      state.look = state.preAiSnapshot.look;
      state.manualBrilliance = state.preAiSnapshot.brilliance;
      state.ruleToggles = { ...state.preAiSnapshot.ruleToggles };
      state.manualDelta = { ...state.preAiSnapshot.manualDelta };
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
    syncAiControlsFromState();
    ctx.syncControlsUiFromState();
  }

  function abortInFlight() {
    if (activeAbortController) {
      activeAbortController.abort();
      activeAbortController = null;
    }
  }

  async function triggerLiveGeminiDirect() {
    if (state.aiBusy || !state.sourceBitmap) return;
    ctx.switchRailTab("ai");
    ctx.clearAlert();

    // Auto-read key directly from the input field if user pasted it without clicking Save first
    const typedKey = geminiKeyInput.value.trim();
    const effectiveKey = typedKey || state.geminiApiKey;
    if (!effectiveKey) {
      apiKeyEditor.classList.remove("hidden");
      apiKeyCompact.classList.add("hidden");
      geminiKeyInput.focus();
      ctx.showAlert("Paste your Google AI Studio Gemini API key first, or click 'Preview Darkroom Edit (No Key)'.");
      return;
    }
    if (typedKey && typedKey !== state.geminiApiKey) {
      commitKeyFromInput(true);
    }

    const requestPhotoId = state.activeItemId;
    activeAbortController = new AbortController();
    const { signal } = activeAbortController;

    state.aiBusy = true;
    runAiBtn.disabled = true;
    if (topAiDirectBtn) topAiDirectBtn.disabled = true;
    runAiBtn.textContent = "Analyzing photo with Gemini…";
    ctx.setProcessing(true, "Asking Gemini AI…", { cancellable: true, onCancel: abortInFlight });

    try {
      // Ensure fresh CV telemetry for the CURRENT photo (never stale Photo A telemetry!)
      await ctx.ensurePreviewAnalyzed();
      if (signal.aborted || state.activeItemId !== requestPhotoId) return;

      const jpegBase64 = encodePreviewJpegBase64();
      const recipe = await requestAiPhotoRecipe({
        apiKey: state.geminiApiKey,
        model: state.geminiModel,
        jpegBase64,
        sceneSummary: state.lastReport?.sceneSummary || null,
        signals57: state.lastReport?.signals57 || null,
        imageWidth: state.fullWidth,
        imageHeight: state.fullHeight,
        signal,
        timeoutMs: 25000,
      });

      if (signal.aborted || state.activeItemId !== requestPhotoId) return;

      applyAiRecipeToState(recipe, `${recipe.model} · ${(recipe.aiElapsedMs / 1000).toFixed(1)}s`);
      ctx.showToast("AI Second Opinion applied — 100% real optical pixels.");
    } catch (err) {
      if (err?.name === "AbortError") {
        ctx.showToast("AI request canceled.");
      } else {
        ctx.showAlert(err?.message || String(err));
        if (err?.isAuthError) {
          updateKeyUi(true);
          geminiKeyInput.focus();
        }
      }
    } finally {
      activeAbortController = null;
      state.aiBusy = false;
      runAiBtn.disabled = false;
      if (topAiDirectBtn) topAiDirectBtn.disabled = false;
      runAiBtn.textContent = "✦ Ask AI Second Opinion (Gemini)";
      if (!ctx.isPreviewRendering()) {
        ctx.setProcessing(false);
      }
    }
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
          "Framed eyes cleanly on the upper third with open looking room, brushed soft bounce catchlight onto the face while quieting bright edges, sculpted lush greens, and finished with a subtle warm/cool film grade.",
        composition: { sceneType: "portrait", subjectX: sx, subjectY: sy, gazeDirection: gazeDir, horizonY: -1 },
        crop: {
          enabled: true,
          x: cropX,
          y: 0.06,
          width: 0.84,
          height: 0.86,
          ruleApplied: "Looking Room & Rule of Thirds",
          reason: "Places eyes near the upper power point with breathing room ahead of gaze.",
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
          reason: "Subtle natural figure-ground separation without blowing skin highlights.",
        },
        depthOfField: {
          enabled: true,
          focusX: sx,
          focusY: sy,
          radiusX: 0.26,
          radiusY: 0.36,
          blurStrength: 24,
          protectSkin: true,
          reason: "Gentle optical falloff quieting background tables while keeping face & hair sharp.",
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
          { ruleId: "C12", category: "Composition", rule: "Looking Room & Rule of Thirds", action: "Crop 84% × 86%", reason: "Opens natural breathing space ahead of gaze." },
          { ruleId: "C4", category: "Composition", rule: "Eyes on Upper Third · C8 Headroom Safe", action: "Eye-line 34%", reason: "Protects head & shoulders while trimming excess canopy." },
          { ruleId: "L6", category: "Lighting", rule: "Soft Face Bounce Catchlight (P8)", action: "Face +5 / Hi -12", reason: "Sculpts soft bounce light while holding skin highlights creamy." },
          { ruleId: "C7", category: "Composition", rule: "Edge Patrol & Canopy ND", action: "Canopy ND -15", reason: "Quiets bright background leaves and café edge highlights." },
          { ruleId: "W3", category: "Color", rule: "Memory Colors & Skin Truth (P1–P3)", action: "Greens +10° / Lum -14", reason: "Tames harsh green foliage with zero skin-hue drift." },
          { ruleId: "D5", category: "Depth", rule: "Optical Shallow Depth of Field", action: "Soften 24 (skin-safe)", reason: "Separates portrait subject naturally from background clutter." },
          { ruleId: "S4", category: "Story", rule: "Portra Warm/Cool Film Split-Tone", action: "Sh 222° · Hi 58°", reason: "Adds understated editorial color harmony." },
        ],
      });
    }

    if (isNight) {
      return sanitizeAiRecipe({
        look: "CRISP",
        brilliance: 0.05,
        summary:
          "Straightened converging alley walls (+10 keystone, C2), honored centered 1-point symmetry (C5/C6), pulled twilight sky into deep indigo with a Graduated ND filter (L7), and balanced amber glow against cool shadows (W6/S4).",
        composition: { sceneType: "night", subjectX: 0.5, subjectY: 0.56, gazeDirection: "none", horizonY: -1 },
        crop: {
          enabled: true,
          x: 0.05,
          y: 0.08,
          width: 0.90,
          height: 0.84,
          ruleApplied: "C5/C6 Centered Leading Lines",
          reason: "Preserves 1-point corridor symmetry while trimming empty dark sky.",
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
          reason: "Draws focus down the illuminated street while holding outer shadows deep.",
        },
        depthOfField: {
          enabled: false,
          focusX: 0.5,
          focusY: 0.5,
          radiusX: 0.3,
          radiusY: 0.3,
          blurStrength: 0,
          protectSkin: false,
          reason: "Street architecture kept crisp front-to-back.",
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
          { ruleId: "C2", category: "Geometry", rule: "Architectural Vertical Rectification", action: "Keystone +10", reason: "Straightens converging facades." },
          { ruleId: "C5", category: "Composition", rule: "Symmetry & 1-Point Corridor Protected", action: "Centered 90% × 84%", reason: "Honors centered street perspective." },
          { ruleId: "L7", category: "Lighting", rule: "Night Twilight Sky Depth", action: "Sky ND -16", reason: "Keeps night sky velvety indigo." },
          { ruleId: "W6", category: "Color", rule: "Mixed Neon & Blue-Hour Harmony", action: "Blues Lum -14", reason: "Separates cool twilight from warm amber signs." },
          { ruleId: "S4", category: "Story", rule: "Indigo & Amber Split-Tone", action: "Sh 232° / Hi 48°", reason: "Preserves crisp street depth with rich atmosphere." },
        ],
      });
    }

    return sanitizeAiRecipe({
      look: "GOLDEN",
      brilliance: 0.06,
      summary:
        "Leveled the coastline (C1) onto a Rule-of-Thirds horizon (C3), dropped a Graduated Sky ND filter across bright clouds (T6), anchored the foreground headland for 3-plane depth (D4), and sculpted azure ocean & emerald grass in HSL (W3/S4).",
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
        reason: "Separates dramatic sky from foreground cliffs on Rule-of-Thirds proportions.",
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
        reason: "Guides attention toward the sunlit coastal horizon.",
      },
      depthOfField: {
        enabled: false,
        focusX: 0.5,
        focusY: 0.5,
        radiusX: 0.4,
        radiusY: 0.4,
        blurStrength: 0,
        protectSkin: false,
        reason: "Coastal landscapes stay sharp front-to-back.",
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
        { ruleId: "C1", category: "Geometry", rule: "Optical Horizon Leveling", action: Math.abs(tilt) >= 0.5 ? `Auto-leveled ${tilt.toFixed(1)}°` : "Level +0.8°", reason: "Levels the ocean horizon cleanly." },
        { ruleId: "C3", category: "Composition", rule: "Horizon Thirds Framing", action: "Crop 90% × 84%", reason: "Frames shoreline onto Rule-of-Thirds." },
        { ruleId: "T6", category: "Tone", rule: "Graduated Sky ND & Cloud Texture", action: "Sky ND -18 / Dehaze +22", reason: "Recovers cloud texture without darkening cliffs." },
        { ruleId: "D4", category: "Depth", rule: "3-Plane Foreground / Midground / Sky", action: "FG Anchor -10", reason: "Anchors bottom edge while keeping landscape crisp." },
        { ruleId: "W3", category: "Color", rule: "Coastal Azure & Foliage HSL", action: "Blues -18 / Greens +10°", reason: "Deepens ocean azure and tames bright grass." },
        { ruleId: "S4", category: "Story", rule: "Champagne & Slate Split-Tone", action: "Sh 218° · Hi 54°", reason: "Elevates golden coastal light subtly." },
      ],
    });
  }

  // Event bindings
  runAiBtn.addEventListener("click", triggerLiveGeminiDirect);
  if (topAiDirectBtn) topAiDirectBtn.addEventListener("click", triggerLiveGeminiDirect);

  if (demoAiBtn) {
    demoAiBtn.addEventListener("click", async () => {
      if (!state.sourceBitmap) return;
      ctx.clearAlert();
      await ctx.ensurePreviewAnalyzed();
      const demo = buildSampleDemoRecipe();
      applyAiRecipeToState(demo, "Offline Darkroom Preview");
      ctx.showToast("Applied offline Darkroom Preview — 100% real optical pixels.");
    });
  }

  function setStrengthPct(pct) {
    const clamped = Math.max(0, Math.min(100, Math.round(pct)));
    state.aiStrength = clamped / 100;
    aiStrengthSlider.value = String(clamped);
    aiStrengthVal.textContent = `${clamped}%`;
    ctx.syncControlsUiFromState();
    ctx.saveActiveItemState();
    ctx.scheduleRender(35);
  }

  aiStrengthSlider.addEventListener("input", () => setStrengthPct(Number(aiStrengthSlider.value)));
  aiStrengthSlider.addEventListener("dblclick", () => setStrengthPct(100));
  aiStrengthSlider.addEventListener("keydown", (e) => {
    if (e.key === "Home" || e.key === "Backspace") {
      e.preventDefault();
      setStrengthPct(100);
    }
  });
  if (aiStrengthResetBtn) {
    aiStrengthResetBtn.addEventListener("click", () => setStrengthPct(100));
  }

  applyAiCropChk.addEventListener("change", () => {
    state.applyAiCrop = applyAiCropChk.checked;
    ctx.saveActiveItemState();
    ctx.scheduleRender(0);
  });
  applyAiMasksChk.addEventListener("change", () => {
    state.applyAiMasks = applyAiMasksChk.checked;
    ctx.saveActiveItemState();
    ctx.scheduleRender(0);
  });
  applyAiGradeChk.addEventListener("change", () => {
    state.applyAiGrade = applyAiGradeChk.checked;
    ctx.saveActiveItemState();
    ctx.scheduleRender(0);
  });
  applyAiPerspectiveChk.addEventListener("change", () => {
    state.applyAiPerspective = applyAiPerspectiveChk.checked;
    ctx.syncControlsUiFromState();
    ctx.saveActiveItemState();
    ctx.scheduleRender(0);
  });
  applyAiSpotlightChk.addEventListener("change", () => {
    state.applyAiSpotlight = applyAiSpotlightChk.checked;
    ctx.saveActiveItemState();
    ctx.scheduleRender(0);
  });
  applyAiDofChk.addEventListener("change", () => {
    state.applyAiDof = applyAiDofChk.checked;
    ctx.saveActiveItemState();
    ctx.scheduleRender(0);
  });
  if (showCropBoxChk) {
    showCropBoxChk.addEventListener("change", () => ctx.setShowGuides(showCropBoxChk.checked));
  }

  revertAiBtn.addEventListener("click", () => {
    clearAiRecipe(true);
    ctx.saveActiveItemState();
    ctx.renderFilmstrip();
    ctx.scheduleRender(0);
    ctx.showToast("Reverted AI Second Opinion.");
  });

  loadSavedSettings();

  return {
    abortInFlight,
    clearAiRecipe,
    syncAiControlsFromState,
    updateMetaBadge(summary57) {
      if (state.aiRecipe && summary57) {
        const base = state.aiMetaBaseLabel || "AI Second Opinion";
        aiMetaBadge.textContent = `${base} · ${summary57.appliedCount}/57 Rules · Polish ${summary57.gaspScore}`;
      }
    },
  };
}
