import assert from "node:assert/strict";
import {
  STUDIO_RULE_TOGGLES,
  applyControlDeltaRgba,
  applyDarkroomGradeRgba,
  applyDepthOfFieldRgba,
  applyPerspectiveRgba,
  applySubjectSpotlightRgba,
  cropRgba,
  detectVerticalKeystone,
  processRgba,
} from "../../docs/studio/engine/clickpro-engine.js";
import {
  requestAiPhotoRecipe,
  sanitizeAiRecipe,
  stripMarkdownFences,
} from "../../docs/studio/engine/ai-director.js";

// 1. Verify lossless pixel-exact cropRgba and over-crop safety clamping
{
  const w = 100;
  const h = 80;
  const rgba = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4;
      rgba[o] = x;
      rgba[o + 1] = y;
      rgba[o + 2] = 200;
      rgba[o + 3] = 255;
    }
  }
  const c1 = cropRgba(rgba, w, h, { enabled: true, x: 0.1, y: 0.1, width: 0.8, height: 0.75 });
  assert.equal(c1.width, 80);
  assert.equal(c1.height, 60);
  assert.equal(c1.data[0], 10);
  assert.equal(c1.data[1], 8);
  assert.equal(c1.data[2], 200);

  const c2 = cropRgba(rgba, w, h, { enabled: true, x: 0.8, y: 0.8, width: 0.1, height: 0.1 });
  assert.ok(c2.width >= 50, `Expected width >= 50, got ${c2.width}`);
  assert.ok(c2.height >= 40, `Expected height >= 40, got ${c2.height}`);
  console.log("PASS 1: cropRgba exact pixel slice & >=50% safety clamp");
}

// 2. Verify M9 Architectural Vertical Keystone Detection & Homography Straightening
{
  const w = 240;
  const h = 240;
  const img = new Uint8ClampedArray(w * h * 4);
  // Draw bright building trapezoid converging upward ("falling buildings"):
  // Bottom (y=239): x in [45..195]; Top (y=0): x in [75..165] (leans inward by +30px / -30px)
  for (let y = 0; y < h; y++) {
    const t = y / (h - 1); // 0 at top, 1 at bottom
    const leftEdge = 75 - 30 * t;
    const rightEdge = 165 + 30 * t;
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4;
      const inside = x >= leftEdge && x <= rightEdge;
      img[o] = inside ? 210 : 35;
      img[o + 1] = inside ? 205 : 42;
      img[o + 2] = inside ? 195 : 58;
      img[o + 3] = 255;
    }
  }
  const det = detectVerticalKeystone(img, w, h);
  assert.ok(det.verticalKeystone >= 6, `Expected positive verticalKeystone >= 6, got ${det.verticalKeystone}`);
  const rectified = applyPerspectiveRgba(img, w, h, det.verticalKeystone, 0);
  const detAfter = detectVerticalKeystone(rectified.data, rectified.width, rectified.height);
  assert.ok(
    Math.abs(detAfter.rightSlope - detAfter.leftSlope) < Math.abs(det.rightSlope - det.leftSlope) * 0.5,
    `Expected convergence to drop >50%: before=${det.rightSlope - det.leftSlope}, after=${detAfter.rightSlope - detAfter.leftSlope}`
  );
  console.log(
    `PASS 2: M9 Perspective detected verticalKeystone=+${det.verticalKeystone} and reduced convergence ${(det.rightSlope - det.leftSlope).toFixed(3)} -> ${(detAfter.rightSlope - detAfter.leftSlope).toFixed(3)}`
  );
}

// 3. Verify Subject Spotlight (Dodge & Burn) brightens subject and dims corners
{
  const w = 100;
  const h = 100;
  const img = new Uint8ClampedArray(w * h * 4);
  for (let i = 0; i < w * h; i++) {
    const o = i * 4;
    img[o] = 128; img[o + 1] = 128; img[o + 2] = 128; img[o + 3] = 255;
  }
  const out = applySubjectSpotlightRgba(img, w, h, {
    enabled: true,
    x: 0.35,
    y: 0.40,
    radiusX: 0.22,
    radiusY: 0.25,
    subjectLift: 24,
    backgroundDim: 28,
  });
  const subjO = (40 * w + 35) * 4;
  const cornerO = (95 * w + 95) * 4;
  assert.ok(out.data[subjO] > 140, `Expected subject pixel brightened > 140, got ${out.data[subjO]}`);
  assert.ok(out.data[cornerO] < 112, `Expected far background dimmed < 112, got ${out.data[cornerO]}`);
  console.log(`PASS 3: Subject Spotlight dodged hero (128->${out.data[subjO]}) & burned corner (128->${out.data[cornerO]})`);
}

// 4. Verify M10 Optical Shallow Depth-of-Field keeps subject razor-sharp and softens background clutter
{
  const w = 120;
  const h = 120;
  const img = new Uint8ClampedArray(w * h * 4);
  // High-frequency checkerboard everywhere
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const v = ((x >> 1) + (y >> 1)) % 2 === 0 ? 220 : 40;
      const o = (y * w + x) * 4;
      img[o] = v; img[o + 1] = v; img[o + 2] = v; img[o + 3] = 255;
    }
  }
  const out = applyDepthOfFieldRgba(img, w, h, {
    enabled: true,
    focusX: 0.5,
    focusY: 0.5,
    radiusX: 0.20,
    radiusY: 0.20,
    blurStrength: 35,
    protectSkin: false,
  });
  // Measure contrast at center (in-focus) vs top-left corner (out-of-focus)
  const regionRange = (x0, y0) => {
    let lo = 255, hi = 0;
    for (let y = y0; y < y0 + 12; y++) {
      for (let x = x0; x < x0 + 12; x++) {
        const v = out.data[(y * w + x) * 4];
        if (v < lo) lo = v;
        if (v > hi) hi = v;
      }
    }
    return hi - lo;
  };
  const centerRange = regionRange(54, 54);
  const bgRange = regionRange(4, 4);
  assert.ok(centerRange >= 170, `Expected center tack-sharp (range >= 170), got ${centerRange}`);
  assert.ok(bgRange < 80, `Expected background softly blurred (range < 80), got ${bgRange}`);
  console.log(`PASS 4: M10 Shallow Depth-of-Field kept focus tack-sharp (range=${centerRange}) & softened background (range=${bgRange})`);
}

// 5. Verify M8 Auto-Compose deterministic Rule-of-Thirds crop fires on centered subject in Pure Rules mode
{
  const w = 160;
  const h = 120;
  const img = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4;
      // Centered natural skin-toned face cluster at (0.50, 0.52) with busy background clutter
      const inFace = x >= 66 && x <= 94 && y >= 46 && y <= 78;
      if (inFace) {
        img[o] = 190; img[o + 1] = 152; img[o + 2] = 134;
      } else {
        const tex = ((x * 13 + y * 29) % 40);
        img[o] = 55 + tex; img[o + 1] = 70 + tex; img[o + 2] = 60 + tex;
      }
      img[o + 3] = 255;
    }
  }
  const out = processRgba(img, w, h, {
    look: "TRUE_BRIGHT",
    ruleToggles: { ...STUDIO_RULE_TOGGLES },
  });
  assert.ok(out.width < w || out.height < h, `Expected M8 Auto-Compose to crop frame, got ${out.width}x${out.height}`);
  assert.ok(out.report.rules.some((r) => r.category === "Composition"), "Expected Composition rule in report");
  assert.ok(out.report.rules.some((r) => r.category === "Depth"), "Expected Depth focus rule in portrait report");
  console.log(`PASS 5: Deterministic 10-rule studio fired non-color rules (${w}x${h} -> ${out.width}x${out.height}, rules=${out.report.rules.map(r => r.id).join(",")})`);
}

// 6. Verify hueShiftDeg rotates foliage cleanly while protecting skin & dehaze clears milky veil
{
  const w = 8;
  const h = 8;
  const green = new Uint8ClampedArray(w * h * 4);
  const skin = new Uint8ClampedArray(w * h * 4);
  const haze = new Uint8ClampedArray(w * h * 4);
  for (let i = 0; i < w * h; i++) {
    const o = i * 4;
    green[o] = 90; green[o + 1] = 175; green[o + 2] = 70; green[o + 3] = 255;
    skin[o] = 200; skin[o + 1] = 152; skin[o + 2] = 124; skin[o + 3] = 255;
    haze[o] = 158; haze[o + 1] = 162; haze[o + 2] = 166; haze[o + 3] = 255;
  }
  const gShift = applyControlDeltaRgba(green, w, h, { hueShiftDeg: 10 }, false);
  const sShift = applyControlDeltaRgba(skin, w, h, { hueShiftDeg: 10 }, false);
  const dehazed = applyControlDeltaRgba(haze, w, h, { dehaze: 35 }, false);

  const gDelta = Math.abs(gShift.data[0] - green[0]) + Math.abs(gShift.data[1] - green[1]) + Math.abs(gShift.data[2] - green[2]);
  const sDelta = Math.abs(sShift.data[0] - skin[0]) + Math.abs(sShift.data[1] - skin[1]) + Math.abs(sShift.data[2] - skin[2]);
  assert.ok(gDelta >= 6);
  assert.ok(sDelta < gDelta);
  assert.ok(dehazed.data[0] < haze[0], `Expected dehaze to pull milky haze floor down (${haze[0]} -> ${dehazed.data[0]})`);
  console.log(`PASS 6: hueShiftDeg foliageDelta=${gDelta}, skinDelta=${sDelta}, dehaze veil ${haze[0]}->${dehazed.data[0]}`);
}

// 7. Verify strict Human Darkroom AI recipe sanitizer bounds extreme/malformed LLM outputs
{
  const wild = sanitizeAiRecipe({
    look: "INVALID_LOOK",
    brilliance: 99,
    summary: "Wild test",
    composition: { sceneType: "bad", subjectX: -5, subjectY: 9, gazeDirection: "up", horizonY: 5 },
    crop: { enabled: true, x: 0.9, y: -2, width: 0.05, height: 0.1, ruleApplied: "Test", reason: "Extreme" },
    spotlight: { enabled: true, x: 2, y: -1, radiusX: 0.01, radiusY: 5, subjectLift: 999, backgroundDim: 999 },
    depthOfField: { enabled: true, focusX: 2, focusY: -1, radiusX: 0.01, radiusY: 5, blurStrength: 999 },
    darkroom: {
      linearMasks: [
        { enabled: true, label: "M1", startX: 0.5, startY: 0, endX: 0.5, endY: 0.5, exposure: -999, dehaze: 999 },
        { enabled: true, label: "M2", startX: 0.5, startY: 1, endX: 0.5, endY: 0.6, exposure: 999 },
        { enabled: true, label: "M3-overflow", startX: 0, startY: 0, endX: 1, endY: 1, exposure: 10 },
      ],
      radialMasks: [
        { enabled: true, label: "R1", x: 0.5, y: 0.4, radiusX: 0.2, radiusY: 0.2, exposure: 999, clarity: 999 },
        { enabled: true, label: "R2", x: 0.2, y: 0.2, radiusX: 0.2, radiusY: 0.2, exposure: -999 },
        { enabled: true, label: "R3", x: 0.8, y: 0.8, radiusX: 0.2, radiusY: 0.2, exposure: -15 },
        { enabled: true, label: "R4-overflow", x: 0.5, y: 0.5, radiusX: 0.2, radiusY: 0.2, exposure: 10 },
      ],
      hsl: {
        oranges: { hue: 45, sat: 99, lum: -99 },
        greens: { hue: -99, sat: -99, lum: 99 },
      },
      colorGrade: {
        enabled: true,
        shadowsHueDeg: 225,
        shadowsStrength: 99,
        highlightsHueDeg: 58,
        highlightsStrength: 99,
        balance: 999,
      },
    },
    controls: { brightness: 500, contrast: -999, hueShiftDeg: 90, straightenDeg: -45, verticalKeystone: 99, dehaze: 999 },
    appliedRules: [{ category: "Unknown", rule: "R1", action: "A1", reason: "Because" }],
  });
  assert.equal(wild.look, "TRUE_BRIGHT");
  assert.equal(wild.brilliance, 0.40);
  assert.equal(wild.delta.verticalKeystone, 20);
  assert.equal(wild.delta.dehaze, 42);
  assert.equal(wild.spotlight.subjectLift, 32);
  assert.equal(wild.spotlight.backgroundDim, 35);
  assert.equal(wild.depthOfField.blurStrength, 42);
  assert.ok(wild.crop.width >= 0.58 && wild.crop.height >= 0.58);
  assert.equal(wild.darkroom.linearMasks.length, 2);
  assert.equal(wild.darkroom.linearMasks[0].exposure, -35);
  assert.equal(wild.darkroom.linearMasks[0].dehaze, 35);
  assert.equal(wild.darkroom.radialMasks.length, 3);
  assert.equal(wild.darkroom.radialMasks[0].exposure, 32);
  assert.equal(wild.darkroom.radialMasks[0].clarity, 28);
  assert.equal(wild.darkroom.hsl.oranges.hue, 6);
  assert.equal(wild.darkroom.hsl.oranges.sat, 16);
  assert.equal(wild.darkroom.hsl.oranges.lum, -22);
  assert.equal(wild.darkroom.colorGrade.shadowsStrength, 24);
  assert.equal(wild.darkroom.colorGrade.highlightsStrength, 24);
  assert.equal(wild.darkroom.colorGrade.balance, 50);
  console.log("PASS 7: sanitizeAiRecipe strictly bounds all Human Darkroom & 5-pillar fields");
}

// 8. Verify requestAiPhotoRecipe end-to-end with mocked Gemini Helium Human Darkroom JSON -> processRgba
{
  let capturedUrl = "";
  let capturedHeaders = null;
  let capturedBody = null;
  const mockFetch = async (url, init) => {
    capturedUrl = url;
    capturedHeaders = init.headers;
    capturedBody = JSON.parse(init.body);
    return {
      ok: true,
      json: async () => ({
        candidates: [
          {
            content: {
              parts: [
                { thought: true, text: "Evaluating Human Darkroom masks, HSL, split-tone & 5 pillars..." },
                {
                  text: JSON.stringify({
                    look: "GOLDEN",
                    brilliance: 0.1,
                    summary: "Applied Graduated ND sky mask, face bounce light, HSL greens, split-tone, Looking Room crop, keystone +8, spotlight, and shallow DoF.",
                    composition: { sceneType: "portrait", subjectX: 0.46, subjectY: 0.42, gazeDirection: "right", horizonY: -1 },
                    crop: {
                      enabled: true,
                      x: 0.1,
                      y: 0.05,
                      width: 0.84,
                      height: 0.86,
                      ruleApplied: "Looking Room",
                      reason: "Keeps open space in front of subject gaze.",
                    },
                    spotlight: {
                      enabled: true,
                      x: 0.46,
                      y: 0.42,
                      radiusX: 0.28,
                      radiusY: 0.34,
                      subjectLift: 16,
                      backgroundDim: 20,
                      reason: "Dodges subject face while quieting background.",
                    },
                    depthOfField: {
                      enabled: true,
                      focusX: 0.46,
                      focusY: 0.42,
                      radiusX: 0.25,
                      radiusY: 0.34,
                      blurStrength: 26,
                      protectSkin: true,
                      reason: "Softens cluttered background optically.",
                    },
                    darkroom: {
                      linearMasks: [
                        {
                          enabled: true,
                          label: "Sky Graduated ND",
                          startX: 0.5,
                          startY: 0.0,
                          endX: 0.5,
                          endY: 0.42,
                          exposure: -14,
                          highlights: -16,
                          dehaze: 10,
                          warmth: -4,
                          saturation: 6,
                        },
                      ],
                      radialMasks: [
                        {
                          enabled: true,
                          label: "Face Catchlight",
                          x: 0.46,
                          y: 0.40,
                          radiusX: 0.22,
                          radiusY: 0.26,
                          feather: 0.72,
                          invert: false,
                          exposure: 12,
                          shadows: 14,
                          warmth: 4,
                          clarity: 10,
                        },
                      ],
                      hsl: {
                        greens: { hue: 10, sat: -14, lum: -10 },
                        blues: { hue: -4, sat: 12, lum: -12 },
                      },
                      colorGrade: {
                        enabled: true,
                        shadowsHueDeg: 225,
                        shadowsStrength: 10,
                        highlightsHueDeg: 58,
                        highlightsStrength: 8,
                        balance: 6,
                      },
                    },
                    controls: {
                      brightness: 8,
                      contrast: 8,
                      blackPoint: 5,
                      whitePoint: 4,
                      highlights: -5,
                      shadows: 12,
                      vignette: 8,
                      saturation: 10,
                      warmth: 10,
                      tint: 0,
                      skinTone: 8,
                      blueTone: 6,
                      hueShiftDeg: 3.0,
                      pop: 12,
                      dehaze: 12,
                      straightenDeg: 0.8,
                      verticalKeystone: 8,
                      horizontalKeystone: 0,
                    },
                    appliedRules: [
                      { ruleId: "T6", category: "Tone", rule: "Sky Graduated ND", action: "Top ND -14", reason: "Recovers sky texture gently." },
                      { ruleId: "C12", category: "Composition", rule: "Looking Room", action: "Crop 84% × 86%", reason: "Breathing room ahead of gaze." },
                      { ruleId: "C2", category: "Geometry", rule: "Vertical Perspective", action: "Keystone +8", reason: "Straightens vertical edges." },
                      { ruleId: "D5", category: "Depth", rule: "Shallow Depth Focus", action: "Softness 26", reason: "Isolates portrait hero." },
                      { ruleId: "S4", category: "Story", rule: "Warm/Cool Film Split-Tone", action: "Sh 225° / Hi 58°", reason: "Editorial color contrast." },
                    ],
                  }),
                },
              ],
            },
          },
        ],
      }),
    };
  };

  const recipe = await requestAiPhotoRecipe({
    apiKey: "test-key-123",
    jpegBase64: "AAAA",
    sceneSummary: {
      p1_L: 0.14,
      p50_L: 0.52,
      p99_L: 0.92,
      cct_kelvin: 5600,
      skin_coverage: 0.08,
      subject_x: 0.46,
      subject_y: 0.42,
      gaze_bias_x: 0.14,
      edge_clutter: 0.18,
      detected_horizon_deg: 0.4,
      detected_keystone_v: 6,
    },
    signals57: {
      symmetryScore: 0.42,
      hasSymmetryOverride: false,
      hasOnePointPerspective: false,
      leadingLines: [],
      eyeLineY: 0.36,
      headroomFrac: 0.16,
      faceLumaDeficitEv: 0.5,
      edgeBrightBlobs: { maxFrac: 0.08 },
      hasSky: true,
      skyCoverage: 0.28,
      warmCoolBalance: 0.35,
      paletteNotes: [{ name: "Green", pct: 40 }, { name: "Orange", pct: 32 }],
    },
    imageWidth: 160,
    imageHeight: 120,
    fetchImpl: mockFetch,
  });

  assert.equal(capturedUrl, "https://generativelanguage.googleapis.com/v1beta/models/gemini-helium:generateContent");
  assert.equal(capturedHeaders["x-goog-api-key"], "test-key-123");
  assert.equal(capturedBody.generationConfig.temperature, undefined);
  assert.deepEqual(capturedBody.generationConfig.thinkingConfig, { thinkingLevel: "MINIMAL" });
  const sysText = capturedBody.systemInstruction.parts[0].text;
  for (const code of ["C1", "C5", "C8", "C12", "L1", "L7", "W1", "W8", "T1", "T6", "D1", "D6", "P1", "P8", "S1", "S6"]) {
    assert.ok(sysText.includes(code), `Expected 57-Rule Book code ${code} in Gemini Helium system prompt`);
  }
  const userText = capturedBody.contents[0].parts.find((p) => typeof p.text === "string")?.text || "";
  assert.ok(userText.includes("57-Rule CV telemetry"), "Expected 57-Rule CV telemetry in user prompt");
  assert.equal(recipe.model, "gemini-helium");
  assert.equal(recipe.spotlight.enabled, true);
  assert.equal(recipe.depthOfField.enabled, true);
  assert.equal(recipe.delta.verticalKeystone, 8);
  assert.equal(recipe.darkroom.linearMasks.length, 1);
  assert.equal(recipe.darkroom.radialMasks.length, 1);
  assert.equal(recipe.darkroom.colorGrade.enabled, true);
  assert.equal(recipe.appliedRules[0].ruleId, "T6");
  assert.equal(recipe.appliedRules[1].ruleId, "C12");
  assert.equal(recipe.appliedRules[4].category, "Story");

  // Sky + land + portrait-like scene so T6 overlap-suppression & full 57-rule crediting are verified
  const img = new Uint8ClampedArray(160 * 120 * 4);
  for (let y = 0; y < 120; y++) {
    for (let x = 0; x < 160; x++) {
      const o = (y * 160 + x) * 4;
      if (y < 46) {
        img[o] = 185; img[o + 1] = 200; img[o + 2] = 222;
      } else {
        img[o] = 90; img[o + 1] = 115; img[o + 2] = 78;
      }
      img[o + 3] = 255;
    }
  }
  const out = processRgba(img, 160, 120, {
    look: recipe.look,
    brilliance: recipe.brilliance,
    ruleToggles: recipe.ruleToggles,
    enable57Rules: true,
    delta: recipe.delta,
    crop: recipe.crop,
    darkroom: recipe.darkroom,
    aiAppliedRules: recipe.appliedRules,
    spotlight: recipe.spotlight,
    depthOfField: recipe.depthOfField,
  });
  assert.ok(out.width < 160 && out.height < 120);
  assert.ok(out.report.rules.some((r) => r.category === "Composition" && r.label === "Looking Room"));
  assert.ok(out.report.rules.some((r) => r.category === "Geometry" && r.id === "M9"));
  assert.ok(out.report.rules.some((r) => r.category === "Depth" && r.id === "M10"));
  assert.ok(out.report.rules.some((r) => r.category === "Lighting" && r.id === "M7"));
  assert.ok(out.report.rules.some((r) => r.id === "DK"), "Expected DK Local Darkroom Masks rule");
  assert.ok(out.report.rules.some((r) => r.id === "HSL"), "Expected HSL Per-Color Sculptor rule");
  assert.ok(out.report.rules.some((r) => r.id === "CG"), "Expected CG Film Split-Tone rule");
  assert.ok(out.report.guides?.darkroom?.linearMasks?.length === 1, "Expected darkroom guides metadata");
  assert.equal(out.report.rules57.length, 57, "Expected full 57-rule report alongside AI Darkroom");
  assert.equal(out.report.summary57.offCount, 0, "Expected zero false OFF rules when AI Darkroom runs");
  assert.equal(out.report.applied57Ops.skyDensityApplied, false, "Expected overlap-aware engine to skip duplicate T6 Sky ND when AI already applied top ND mask");
  for (const id of ["C2", "C12", "T6", "W3", "D5", "S4"]) {
    assert.equal(out.report.rules57.find((r) => r.id === id)?.status, "APPLIED", `Expected rule ${id} to be credited as APPLIED`);
  }
  console.log(`PASS 8: Mocked Gemini Helium 57-Rule Book + Human Darkroom -> processRgba (${out.width}x${out.height}, applied=${out.report.summary57.appliedCount}/57, off=0, overlap-safe)`);
}

// 9. Verify 401 auth-key activation hint is included
{
  const mock401 = async () => ({
    ok: false,
    status: 401,
    json: async () => ({ error: { message: "API key not valid." } }),
  });
  await assert.rejects(
    () =>
      requestAiPhotoRecipe({
        apiKey: "new-key-999",
        jpegBase64: "AAAA",
        imageWidth: 64,
        imageHeight: 64,
        fetchImpl: mock401,
      }),
    /up to 1 minute to activate/
  );
  console.log("PASS 9: 401 error appends 1-minute AI Studio auth-key activation tip");
}

// 10. Verify Human Darkroom Engine (Graduated ND, Radial Dodge/Burn, 8-channel HSL, 3-way Split-Tone)
{
  // 10A. Linear Graduated ND Sky Mask darkens top sky while leaving bottom foreground bit-exact
  const w = 80;
  const h = 80;
  const flat = new Uint8ClampedArray(w * h * 4);
  for (let i = 0; i < w * h; i++) {
    const o = i * 4;
    flat[o] = 160; flat[o + 1] = 175; flat[o + 2] = 195; flat[o + 3] = 255;
  }
  const ndOut = applyDarkroomGradeRgba(flat, w, h, {
    linearMasks: [
      { enabled: true, label: "Sky ND", startX: 0.5, startY: 0.0, endX: 0.5, endY: 0.45, exposure: -25 },
    ],
  });
  const topO = (4 * w + 40) * 4;
  const botO = (68 * w + 40) * 4; // y = 0.85
  assert.ok(ndOut.data[topO] < 145, `Expected top sky darkened < 145, got ${ndOut.data[topO]}`);
  const botDiff =
    Math.abs(ndOut.data[botO] - flat[botO]) +
    Math.abs(ndOut.data[botO + 1] - flat[botO + 1]) +
    Math.abs(ndOut.data[botO + 2] - flat[botO + 2]);
  assert.equal(botDiff, 0, `Expected bottom foreground pixel bit-exact unchanged (diff=0), got ${botDiff}`);

  // 10B. Radial Dodge & Burn brushes brighten hero & burn distraction independently
  const radOut = applyDarkroomGradeRgba(flat, w, h, {
    radialMasks: [
      { enabled: true, label: "Face Bounce", x: 0.25, y: 0.25, radiusX: 0.16, radiusY: 0.16, feather: 0.65, exposure: 24 },
      { enabled: true, label: "Distraction Burn", x: 0.78, y: 0.78, radiusX: 0.16, radiusY: 0.16, feather: 0.65, exposure: -24 },
    ],
  });
  const dodgeO = (20 * w + 20) * 4;
  const burnO = (62 * w + 62) * 4;
  assert.ok(radOut.data[dodgeO] > 176, `Expected dodged zone > 176, got ${radOut.data[dodgeO]}`);
  assert.ok(radOut.data[burnO] < 142, `Expected burned zone < 142, got ${radOut.data[burnO]}`);

  // 10C. 8-Channel HSL shifts green foliage cleanly while keeping pure neutral grey bit-exact
  const swatch = new Uint8ClampedArray(2 * 1 * 4);
  // Pixel 0: lush green foliage; Pixel 1: pure neutral grey
  swatch[0] = 85; swatch[1] = 175; swatch[2] = 70; swatch[3] = 255;
  swatch[4] = 128; swatch[5] = 128; swatch[6] = 128; swatch[7] = 255;
  const hslOut = applyDarkroomGradeRgba(swatch, 2, 1, {
    hsl: { greens: { hue: 16, sat: -20, lum: -18 } },
  });
  const greenDiff =
    Math.abs(hslOut.data[0] - swatch[0]) +
    Math.abs(hslOut.data[1] - swatch[1]) +
    Math.abs(hslOut.data[2] - swatch[2]);
  assert.ok(greenDiff >= 12, `Expected green foliage shifted >= 12, got ${greenDiff}`);
  assert.equal(hslOut.data[4], 128);
  assert.equal(hslOut.data[5], 128);
  assert.equal(hslOut.data[6], 128);

  // 10D. 3-Way OKLab Split-Tone adds shadow/highlight separation while preserving pure black & pure white bit-exact
  const tones = new Uint8ClampedArray(4 * 1 * 4);
  // 0: pure black, 1: dark shadow grey, 2: bright highlight grey, 3: pure white
  tones.set([0, 0, 0, 255, 58, 58, 58, 255, 212, 212, 212, 255, 255, 255, 255, 255]);
  const cgOut = applyDarkroomGradeRgba(tones, 4, 1, {
    colorGrade: {
      enabled: true,
      shadowsHueDeg: 240, // cool slate blue
      shadowsStrength: 22,
      highlightsHueDeg: 65, // warm cream gold
      highlightsStrength: 22,
      balance: 0,
    },
  });
  // Pure black and pure white remain bit-exact
  assert.deepEqual([cgOut.data[0], cgOut.data[1], cgOut.data[2]], [0, 0, 0]);
  assert.deepEqual([cgOut.data[12], cgOut.data[13], cgOut.data[14]], [255, 255, 255]);
  // Shadow leans cool (B > R), highlight leans warm (R > B)
  assert.ok(cgOut.data[6] > cgOut.data[4], `Expected cool shadow tint (B > R), got rgb(${cgOut.data[4]},${cgOut.data[5]},${cgOut.data[6]})`);
  assert.ok(cgOut.data[8] > cgOut.data[10], `Expected warm highlight tint (R > B), got rgb(${cgOut.data[8]},${cgOut.data[9]},${cgOut.data[10]})`);

  console.log(
    `PASS 10: Human Darkroom Engine verified (Sky ND 160->${ndOut.data[topO]} fgDiff=${botDiff}, Dodge ${radOut.data[dodgeO]}/Burn ${radOut.data[burnO]}, HSL greenDiff=${greenDiff} grey=128, SplitTone sh=${cgOut.data[4]}/${cgOut.data[6]} hi=${cgOut.data[8]}/${cgOut.data[10]})`
  );
}

// 11. Verify Complete 57-Rule Deterministic Engine (Catalog, C5 Symmetry, T6 Sky ND, C7 Edge Patrol & Per-Rule Toggles)
{
  const { PHOTOGRAPHY_RULES_57, RULE_CATEGORIES_7 } = await import("../../docs/studio/engine/clickpro-engine.js");
  assert.equal(PHOTOGRAPHY_RULES_57.length, 57, `Expected 57 canonical photography rules, got ${PHOTOGRAPHY_RULES_57.length}`);
  assert.equal(RULE_CATEGORIES_7.length, 7, "Expected 7 photography disciplines");
  const ids = new Set(PHOTOGRAPHY_RULES_57.map((r) => r.id));
  assert.equal(ids.size, 57, "Expected 57 unique rule IDs");
  for (const requiredId of ["C1", "C5", "C6", "C7", "C8", "C9", "C10", "C11", "C12", "L1", "L7", "W1", "W8", "T1", "T6", "D1", "D6", "P1", "P8", "S1", "S6"]) {
    assert.ok(ids.has(requiredId), `Missing canonical rule ${requiredId}`);
  }

  // 11A. Bright Sky Landscape -> T6 Sky Density Graduated ND fires & evaluates all 57 rules
  const w = 160;
  const h = 120;
  const skyScene = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4;
      if (y < 52) {
        // Bright smooth sky top
        skyScene[o] = 178; skyScene[o + 1] = 194; skyScene[o + 2] = 216;
      } else {
        // Textured dark-green land bottom
        const tex = ((x * 7 + y * 13) % 24);
        skyScene[o] = 52 + tex; skyScene[o + 1] = 74 + tex; skyScene[o + 2] = 44 + tex;
      }
      skyScene[o + 3] = 255;
    }
  }
  const resSkyOn = processRgba(skyScene, w, h, {
    look: "TRUE_BRIGHT",
    ruleToggles: { ...STUDIO_RULE_TOGGLES },
    enable57Rules: true,
  });
  assert.equal(resSkyOn.report.rules57.length, 57);
  assert.equal(resSkyOn.report.summary57.total, 57);
  assert.equal(resSkyOn.report.summary57.enabledCount, 57);
  assert.ok(resSkyOn.report.applied57Ops.skyDensityApplied, "Expected T6 Sky Density ND to fire on open bright sky");
  assert.equal(resSkyOn.report.rules57.find((r) => r.id === "T6").status, "APPLIED");
  assert.ok(resSkyOn.report.summary57.gaspScore >= 50 && resSkyOn.report.summary57.gaspScore <= 100);

  // Turning off T6 individually must turn off skyDensityApplied and mark T6 OFF
  const resSkyOff = processRgba(skyScene, w, h, {
    look: "TRUE_BRIGHT",
    ruleToggles: { ...STUDIO_RULE_TOGGLES },
    enable57Rules: true,
    rule57: { T6: false },
  });
  assert.equal(resSkyOff.report.applied57Ops.skyDensityApplied, false);
  assert.equal(resSkyOff.report.rules57.find((r) => r.id === "T6").status, "OFF");
  assert.equal(resSkyOff.report.summary57.enabledCount, 56);

  // 11B. Mirror-symmetric corridor -> C5 Symmetry Override fires and preserves centered framing (no off-center thirds crop)
  const symImg = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const dx = Math.abs(x - w / 2) / (w / 2);
      const v = Math.round(40 + dx * 165);
      const o = (y * w + x) * 4;
      symImg[o] = v; symImg[o + 1] = v; symImg[o + 2] = Math.min(255, v + 12); symImg[o + 3] = 255;
    }
  }
  const resSym = processRgba(symImg, w, h, {
    look: "TRUE_BRIGHT",
    ruleToggles: { ...STUDIO_RULE_TOGGLES },
    enable57Rules: true,
  });
  assert.ok(resSym.report.signals57.hasSymmetryOverride, `Expected C5 symmetry override on mirror corridor (sym=${resSym.report.signals57.symmetryScore})`);
  assert.equal(resSym.report.rules57.find((r) => r.id === "C5").status, "APPLIED");
  assert.equal(resSym.width, w, "Expected C5 symmetry override to prevent off-center thirds crop");

  console.log(
    `PASS 11: Full 57-Rule Engine verified (57/57 catalog, T6 Sky ND on/off toggle, C5 symmetry override sym=${resSym.report.signals57.symmetryScore}, Gasp=${resSkyOn.report.summary57.gaspScore}/100)`
  );
}

// 12. Verify C8 Don't Amputate safety guard protects portrait head/face from an aggressive AI crop
{
  const w = 160;
  const h = 120;
  const portrait = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4;
      // Portrait face block centered at y in [18..54] (0.15..0.45), x in [62..98]
      const inFace = x >= 62 && x <= 98 && y >= 18 && y <= 54;
      if (inFace) {
        portrait[o] = 196; portrait[o + 1] = 154; portrait[o + 2] = 132;
      } else {
        portrait[o] = 48; portrait[o + 1] = 64; portrait[o + 2] = 56;
      }
      portrait[o + 3] = 255;
    }
  }
  const out = processRgba(portrait, w, h, {
    look: "GOLDEN",
    ruleToggles: { ...STUDIO_RULE_TOGGLES, m8AutoCompose: false, m10DepthFocus: false },
    enable57Rules: true,
    crop: {
      enabled: true,
      x: 0.08,
      y: 0.34, // Would chop right through the face without C8 guard!
      width: 0.84,
      height: 0.62,
      ruleApplied: "Rule of Thirds",
      reason: "Test aggressive crop",
    },
  });
  assert.ok(out.report.signals57.faceBox, "Expected synthetic portrait faceBox detection");
  assert.ok(
    out.report.cropMeta.y <= out.report.signals57.faceBox.headTopY,
    `Expected C8 guard to pull crop y (${out.report.cropMeta.y}) <= headTopY (${out.report.signals57.faceBox.headTopY})`
  );
  console.log(
    `PASS 12: C8 Don't Amputate guard pulled aggressive AI crop y=0.34 -> ${out.report.cropMeta.y} (headTopY=${out.report.signals57.faceBox.headTopY})`
  );
}

// 13. Verify v1.5 Protocol Hardening: stripMarkdownFences, last non-thought part, HTTP 400/403/404/429, AbortController & S1-S6 bypass
{
  assert.equal(stripMarkdownFences("```json\n{\"look\":\"GOLDEN\"}\n```"), '{"look":"GOLDEN"}');

  // Last non-thought part + markdown fences
  const mockFenced = async () => ({
    ok: true,
    json: async () => ({
      candidates: [
        {
          content: {
            parts: [
              { thought: true, text: "thinking..." },
              { text: "preamble text" },
              { text: "```json\n{\"look\":\"CRISP\",\"brilliance\":0.05,\"summary\":\"Final\",\"controls\":{},\"appliedRules\":[]}\n```" },
            ],
          },
        },
      ],
    }),
  });
  const fencedRecipe = await requestAiPhotoRecipe({
    apiKey: "test-key",
    jpegBase64: "AAAA",
    imageWidth: 64,
    imageHeight: 64,
    fetchImpl: mockFenced,
  });
  assert.equal(fencedRecipe.look, "CRISP");

  // HTTP 400 API_KEY_INVALID, 403, 404, 429
  for (const [status, msg, expectedRe, expectAuth] of [
    [400, "API key not valid. Please pass a valid API key.", /Invalid Gemini API key/, true],
    [403, "Permission denied", /HTTP 403/, true],
    [404, "Model not found", /HTTP 404/, false],
    [429, "Quota exceeded", /HTTP 429/, false],
  ]) {
    let caught = null;
    try {
      await requestAiPhotoRecipe({
        apiKey: "bad-key",
        jpegBase64: "AAAA",
        imageWidth: 64,
        imageHeight: 64,
        fetchImpl: async () => ({ ok: false, status, json: async () => ({ error: { message: msg } }) }),
      });
    } catch (err) {
      caught = err;
    }
    assert.ok(caught, `Expected HTTP ${status} to reject`);
    assert.match(caught.message, expectedRe);
    assert.equal(Boolean(caught.isAuthError), expectAuth, `isAuthError mismatch for HTTP ${status}`);
  }

  // AbortController cancels cleanly
  const ac = new AbortController();
  ac.abort();
  await assert.rejects(
    () =>
      requestAiPhotoRecipe({
        apiKey: "test-key",
        jpegBase64: "AAAA",
        imageWidth: 64,
        imageHeight: 64,
        signal: ac.signal,
        fetchImpl: async () => ({ ok: true, json: async () => ({}) }),
      }),
    (err) => err?.name === "AbortError"
  );

  // S1-S6 bypass: disabling all 57 rules marks S1-S6 as OFF
  const { PHOTOGRAPHY_RULES_57 } = await import("../../docs/studio/engine/clickpro-engine.js");
  const allOff = {};
  for (const r of PHOTOGRAPHY_RULES_57) allOff[r.id] = false;
  const px = new Uint8ClampedArray(32 * 32 * 4).fill(128);
  const resBypass = processRgba(px, 32, 32, {
    look: "TRUE_BRIGHT",
    ruleToggles: { ...STUDIO_RULE_TOGGLES },
    enable57Rules: true,
    rule57: allOff,
  });
  assert.equal(resBypass.report.summary57.enabledCount, 0);
  assert.equal(resBypass.report.summary57.offCount, 57, "Expected all 57 rules including S1-S6 to report OFF when bypassed");

  console.log("PASS 13: v1.5 protocol (MINIMAL, stripMarkdownFences, last part, 400/403/404/429, AbortController) & S1-S6 bypass verified");
}

console.log("\nALL 13 HUMAN DARKROOM, 57-RULE ENGINE & AI DIRECTOR TESTS PASSED!");
