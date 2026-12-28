import assert from "node:assert/strict";
import {
  STUDIO_RULE_TOGGLES,
  applyControlDeltaRgba,
  applyDepthOfFieldRgba,
  applyPerspectiveRgba,
  applySubjectSpotlightRgba,
  cropRgba,
  detectVerticalKeystone,
  processRgba,
} from "../engine/clickpro-engine.js";
import { requestAiPhotoRecipe, sanitizeAiRecipe } from "../engine/ai-director.js";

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

// 7. Verify strict 5-pillar AI recipe sanitizer bounds extreme/malformed LLM outputs
{
  const wild = sanitizeAiRecipe({
    look: "INVALID_LOOK",
    brilliance: 99,
    summary: "Wild test",
    composition: { sceneType: "bad", subjectX: -5, subjectY: 9, gazeDirection: "up", horizonY: 5 },
    crop: { enabled: true, x: 0.9, y: -2, width: 0.05, height: 0.1, ruleApplied: "Test", reason: "Extreme" },
    spotlight: { enabled: true, x: 2, y: -1, radiusX: 0.01, radiusY: 5, subjectLift: 999, backgroundDim: 999 },
    depthOfField: { enabled: true, focusX: 2, focusY: -1, radiusX: 0.01, radiusY: 5, blurStrength: 999 },
    controls: { brightness: 500, contrast: -999, hueShiftDeg: 90, straightenDeg: -45, verticalKeystone: 99, dehaze: 999 },
    appliedRules: [{ category: "Unknown", rule: "R1", action: "A1", reason: "Because" }],
  });
  assert.equal(wild.look, "TRUE_BRIGHT");
  assert.equal(wild.brilliance, 0.45);
  assert.equal(wild.delta.verticalKeystone, 20);
  assert.equal(wild.delta.dehaze, 45);
  assert.equal(wild.spotlight.subjectLift, 35);
  assert.equal(wild.spotlight.backgroundDim, 38);
  assert.equal(wild.depthOfField.blurStrength, 45);
  assert.ok(wild.crop.width >= 0.55 && wild.crop.height >= 0.55);
  console.log("PASS 7: sanitizeAiRecipe strictly bounds all 5-pillar fields");
}

// 8. Verify requestAiPhotoRecipe end-to-end with mocked Gemini Helium 5-pillar JSON -> processRgba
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
                { thought: true, text: "Evaluating 5 photography pillars..." },
                {
                  text: JSON.stringify({
                    look: "GOLDEN",
                    brilliance: 0.1,
                    summary: "Applied Looking Room crop, vertical keystone +8, subject spotlight, shallow DoF, and dehaze.",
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
                      { category: "Composition", rule: "Looking Room", action: "Crop 84% × 86%", reason: "Breathing room ahead of gaze." },
                      { category: "Geometry", rule: "Vertical Perspective", action: "Keystone +8", reason: "Straightens vertical edges." },
                      { category: "Depth", rule: "Shallow Depth Focus", action: "Softness 26", reason: "Isolates portrait hero." },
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
    imageWidth: 160,
    imageHeight: 120,
    fetchImpl: mockFetch,
  });

  assert.equal(capturedUrl, "https://generativelanguage.googleapis.com/v1beta/models/gemini-helium:generateContent");
  assert.equal(capturedHeaders["x-goog-api-key"], "test-key-123");
  assert.equal(capturedBody.generationConfig.temperature, undefined);
  assert.deepEqual(capturedBody.generationConfig.thinkingConfig, { thinkingLevel: "LOW" });
  assert.equal(recipe.model, "gemini-helium");
  assert.equal(recipe.spotlight.enabled, true);
  assert.equal(recipe.depthOfField.enabled, true);
  assert.equal(recipe.delta.verticalKeystone, 8);

  const img = new Uint8ClampedArray(160 * 120 * 4).fill(140);
  for (let i = 3; i < img.length; i += 4) img[i] = 255;
  const out = processRgba(img, 160, 120, {
    look: recipe.look,
    brilliance: recipe.brilliance,
    ruleToggles: recipe.ruleToggles,
    delta: recipe.delta,
    crop: recipe.crop,
    spotlight: recipe.spotlight,
    depthOfField: recipe.depthOfField,
  });
  assert.ok(out.width < 160 && out.height < 120);
  assert.ok(out.report.rules.some((r) => r.category === "Composition" && r.label === "Looking Room"));
  assert.ok(out.report.rules.some((r) => r.category === "Geometry" && r.id === "M9"));
  assert.ok(out.report.rules.some((r) => r.category === "Depth" && r.id === "M10"));
  assert.ok(out.report.rules.some((r) => r.category === "Lighting" && r.id === "M7"));
  console.log(`PASS 8: Mocked Gemini Helium 5-pillar JSON -> processRgba (${out.width}x${out.height}, rules=${out.report.rules.map(r => r.id).join(",")})`);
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

console.log("\nALL 9 PHOTOGRAPHY ENGINE & AI DIRECTOR TESTS PASSED!");
