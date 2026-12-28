import assert from "node:assert/strict";
import { applyControlDeltaRgba, cropRgba, processRgba } from "../engine/clickpro-engine.js";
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
  // Top-left pixel of cropped result must be original pixel (10, 8)
  assert.equal(c1.data[0], 10);
  assert.equal(c1.data[1], 8);
  assert.equal(c1.data[2], 200);

  // Over-aggressive crop must be clamped to >= 50% width/height
  const c2 = cropRgba(rgba, w, h, { enabled: true, x: 0.8, y: 0.8, width: 0.1, height: 0.1 });
  assert.ok(c2.width >= 50, `Expected width >= 50, got ${c2.width}`);
  assert.ok(c2.height >= 40, `Expected height >= 40, got ${c2.height}`);
  console.log("PASS 1: cropRgba exact pixel slice & >=50% safety clamp");
}

// 2. Verify hueShiftDeg rotates foliage/non-skin hues cleanly while protecting skin
{
  const w = 4;
  const h = 4;
  // Green pixel vs natural skin pixel
  const green = new Uint8ClampedArray(w * h * 4);
  const skin = new Uint8ClampedArray(w * h * 4);
  for (let i = 0; i < w * h; i++) {
    const o = i * 4;
    green[o] = 90; green[o + 1] = 175; green[o + 2] = 70; green[o + 3] = 255;
    skin[o] = 200; skin[o + 1] = 152; skin[o + 2] = 124; skin[o + 3] = 255;
  }
  const gShift = applyControlDeltaRgba(green, w, h, { hueShiftDeg: 10 }, false);
  const sShift = applyControlDeltaRgba(skin, w, h, { hueShiftDeg: 10 }, false);

  const gDelta = Math.abs(gShift.data[0] - green[0]) + Math.abs(gShift.data[1] - green[1]) + Math.abs(gShift.data[2] - green[2]);
  const sDelta = Math.abs(sShift.data[0] - skin[0]) + Math.abs(sShift.data[1] - skin[1]) + Math.abs(sShift.data[2] - skin[2]);
  assert.ok(gDelta >= 6, `Expected clear hue shift on foliage, got total RGB delta ${gDelta}`);
  assert.ok(sDelta < gDelta, `Expected skin hue shift (${sDelta}) attenuated vs foliage (${gDelta})`);
  console.log(`PASS 2: hueShiftDeg foliageDelta=${gDelta}, skinProtectedDelta=${sDelta}`);
}

// 3. Verify strict AI recipe sanitizer bounds extreme/malformed LLM outputs
{
  const wild = sanitizeAiRecipe({
    look: "INVALID_LOOK",
    brilliance: 99,
    summary: "Wild test",
    crop: { enabled: true, x: 0.9, y: -2, width: 0.05, height: 0.1, ruleApplied: "Test", reason: "Extreme" },
    controls: { brightness: 500, contrast: -999, hueShiftDeg: 90, straightenDeg: -45, pop: 100, vignette: -10 },
    appliedRules: [{ rule: "R1", action: "A1", reason: "Because" }],
  });
  assert.equal(wild.look, "TRUE_BRIGHT");
  assert.equal(wild.brilliance, 0.45);
  assert.equal(wild.delta.brightness, 45);
  assert.equal(wild.delta.contrast, -45);
  assert.equal(wild.delta.hueShiftDeg, 12);
  assert.equal(wild.delta.straightenDeg, -8);
  assert.equal(wild.delta.pop, 45);
  assert.equal(wild.delta.vignette, 0);
  assert.ok(wild.crop.width >= 0.55 && wild.crop.height >= 0.55);
  assert.ok(wild.crop.x + wild.crop.width <= 1.001);
  assert.ok(wild.crop.y + wild.crop.height <= 1.001);
  console.log("PASS 3: sanitizeAiRecipe strictly bounds extreme/invalid LLM outputs");
}

// 4. Verify requestAiPhotoRecipe end-to-end with mocked Gemini Helium Structured JSON response -> processRgba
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
                {
                  thought: true,
                  text: "Inspecting framing and exposure before generating recipe...",
                },
                {
                  text: JSON.stringify({
                    look: "GOLDEN",
                    brilliance: 0.1,
                    summary: "Cropped left clutter for Looking Room and warmed overcast cast.",
                    crop: {
                      enabled: true,
                      x: 0.1,
                      y: 0.05,
                      width: 0.85,
                      height: 0.88,
                      ruleApplied: "Looking Room",
                      reason: "Keeps open space in front of subject gaze.",
                    },
                    controls: {
                      brightness: 10,
                      contrast: 8,
                      blackPoint: 5,
                      whitePoint: 4,
                      highlights: -5,
                      shadows: 12,
                      vignette: 10,
                      saturation: 10,
                      warmth: 12,
                      tint: 0,
                      skinTone: 8,
                      blueTone: 6,
                      hueShiftDeg: 3.0,
                      pop: 14,
                      straightenDeg: 0.8,
                    },
                    appliedRules: [
                      { rule: "Looking Room", action: "Crop 85% x 88%", reason: "More breathing room ahead of gaze." },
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
  assert.equal(capturedBody.generationConfig.responseMimeType, "application/json");
  assert.equal(capturedBody.contents[0].parts[1].inlineData.mimeType, "image/jpeg");
  assert.equal(recipe.model, "gemini-helium");
  assert.equal(recipe.look, "GOLDEN");
  assert.equal(recipe.crop.enabled, true);

  // Execute the returned non-generative recipe directly through clickpro-engine.js!
  const img = new Uint8ClampedArray(160 * 120 * 4).fill(140);
  for (let i = 3; i < img.length; i += 4) img[i] = 255;
  const out = processRgba(img, 160, 120, {
    look: recipe.look,
    brilliance: recipe.brilliance,
    delta: recipe.delta,
    crop: recipe.crop,
  });
  assert.ok(out.width < 160 && out.height < 120, `Expected cropped+straightened dims < 160x120, got ${out.width}x${out.height}`);
  assert.ok(out.report.rules.some((r) => r.id === "AI" && r.label === "Looking Room"));
  console.log(`PASS 4: Mocked Gemini Helium JSON recipe -> processRgba (${out.width}x${out.height}, rules=${out.report.rules.length})`);
}

// 5. Verify 401 auth-key activation hint is included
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
  console.log("PASS 5: 401 error appends 1-minute AI Studio auth-key activation tip");
}

console.log("\nALL 5 AI PHOTO DIRECTOR TESTS PASSED!");
