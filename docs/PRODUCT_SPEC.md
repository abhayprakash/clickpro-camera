# Daylight — Product Spec (v1.0)

Owner: product-manager · Aligned with: steve-jobs (name, looks, UI red lines — see `STEVE_JOBS_MANIFESTO.md`), photographer (numeric targets — `PHOTOGRAPHY_RULES_AND_VIRAL_STUDY.md` (§4 numeric targets, §4.3 restraint caps)), physics-expert (color math — `COLOR_PHYSICS.md`).
**Rule of authority:** this spec defines *what & when*. Exact constants/thresholds live in the photographer's and physicist's docs and in `color-engine` code (single source of truth: `LookParams` / `RuleThresholds` data classes). Numbers shown here marked *(initial)* are starting values, tuned per iteration.

---

## 1. Product Identity & Core Promise

| | |
|---|---|
| **Name** | **Daylight** (locked with @steve-jobs, #7/#8). Alt rejected: Lumen (generic, crowded). |
| **North star** | *Every photo looks the way the moment felt — bright, true, never grey.* |
| **Enemy** | The milky grey HDR veil: lifted/muddy blacks, compressed midtones, desaturated skin & food. |
| **Equal enemy** | Instagram neon: clipped chroma, orange skin, crunchy halos. If it looks fake it fails as hard as grey. |
| **Persona** | "Mum, on a trip." Opens app → taps shutter → gasps at the result. Never reads a manual. |
| **Success metric** | Blind side-by-side vs. original: ≥ 90% of reviewers prefer Daylight; 0 reviewers call it "fake" or "grey". |

### Principles → product consequences
1. Start from emotional memory → default look (`True Bright`) is right for ~all shots; settings are optional.
2. Simplicity → 5 visible controls total, zero menus, zero jargon (banned list in Manifesto §Red-Lines).
3. Truth → viewfinder = capture (shared math, parity-tested).
4. Paint the fence → one engine, no filename hacks, deterministic, tested.

---

## 2. Automatic Rule Application Matrix

Legend: **A** = automatic on every shot · **V** = shown live in viewfinder · **R** = reported in Review · **U** = user-adjustable.

### 2.1 Always-On Invisible Magic (zero toggles; runs on every capture AND in the live shader)

| # | Rule | What it does (plain) | Mechanism (see COLOR_PHYSICS.md) | Guardrails / acceptance metric | Live shader? | Review label (human words) |
|---|---|---|---|---|---|---|
| M1 | **Anti-Grey True-Bright Color** | Restores the brightness and richness the eye saw | Linear-light → OKLab. Midtone lightness lift via smooth curve (not gamma-slam); chroma restored by adaptive vibrance (low-chroma pixels boosted more than already-saturated ones); gamut-mapped by chroma reduction, never RGB clip | Mean OKLab L of mid-band ≥ +0.04 vs input when input is flat; 99th-pct chroma ≤ *(initial)* 0.30; clipped-channel pixels ≤ 0.5% added; no hue rotation > 4° (except WB) | ✔ | "True color" |
| M2 | **Anchored Blacks** | Real blacks without crushing | Estimate shadow floor (p0.5–p1) → anchor near L≈0.02–0.04 with soft toe; preserve shadow detail (toe slope ≥ *(initial)* 0.6) | p1 luma in 4–10/255 *(initial)*; ≤ 1.5% pixels at exact 0; no lifted fog on night/wet asphalt | ✔ | "Deep blacks" |
| M3 | **Atmospheric White Balance** | Remove ugly cast, keep the mood | Partial (≈70% *(initial)*) illuminant correction toward neutral in chromatic-adaptation space (Bradford/linear RGB); correction magnitude capped; protected when dominant warm/blue-hour signature is detected (golden hour, lantern, blue twilight) | Residual cast on neutral-ish surfaces ≤ ΔE 4; golden-hour/blue-hour a\*b\* warmth keeps ≥ 70% of original | ✔ (global gains passed as uniforms) | "Natural light" |
| M4 | **Skin-Tone Protection** | Skin stays dignified: never ashy, never orange | Soft skin-likelihood mask in OKLCh (hue band ≈ 20°–60°, mid chroma, plausible L range, spatial smoothing) → caps chroma boost & hue shift, preserves L-ordering; dark-skin floor so shadows lift luminous not grey | Skin hue shift ≤ 3°; skin chroma change within −5%/+12%; dark-skin mean L ≥ pre-lift, never grey (chroma ≥ 0.04) | ✔ (mask computed per-pixel in shader from same formula) | "Skin protected" |
| M5 | **Halo-Free Clarity** | Crisp texture, no glow rings | Edge-aware local contrast (guided/bilateral on L, large radius + edge stopping), strength tapered in smooth regions & skin; shared coefficient for shader approx | Halo metric (overshoot ring at strong edges) ≤ 2% of edge step; skin clarity ≤ 40% of global | ✔ (reduced-tap approximation; capture uses full) | "Crisp detail" |
| M6 | **Micro-Horizon Auto-Level** | Straighten slightly crooked horizons | Dominant-line/horizon detection (gravity sensor + image Hough on strong near-horizontal lines). Apply only if \|tilt\| ∈ **[0.5°, 4.5°]** AND confidence ≥ *(initial)* 0.7; rotate + largest-inscribed-rect crop (≤ 6% FOV loss) — never black corners; >4.5° treated as intentional → no change (V-hint only); <0.5° untouched | Residual tilt ≤ 0.3°; 0 false positives on level benchmark photos; 0 black pixels at edges | ✖ (viewfinder shows level line instead; crop applied to capture, preview shows crop frame subtly after 0.5° snap) | "Horizon leveled" |
| M7 | **Subtle Optical Subject Separation** | Subject gently pops from background | Saliency/face-center → soft elliptical mask; background −0.10…−0.15 EV *(initial)* + −8% chroma *(initial)*, feathered ≥ 30% of frame short side; skipped when no clear subject | No visible vignette ring (gradient ≤ 0.3 EV/10% frame); never darkens faces; ≤ 0.15 EV | ✔ (radial approximation from detected subject uniform) | "Subject lifted" |

Execution order (fixed, both Kotlin & GLSL): M3 WB → linear light → M2 black anchor → M1 tone+color → M4 skin guard (limits M1) → M5 clarity → M7 separation → look params → gamut map → sRGB encode. M6 geometry is applied last at capture (and as crop preview in viewfinder).

### 2.2 Whisper-Quiet Live Viewfinder Guidance (dissolves when satisfied; never nags)

| Element | Behavior | Anti-nag rules |
|---|---|---|
| **Magnetic horizon level line** | Hairline, white 60% α, appears only when tilt ≠ 0 and ≤ 15°. Magnetic snap within ±0.4° (haptic tick). At **0.0° (±0.3° dwell 250 ms)** turns **warm gold**, one subtle pulse, then fades out in 400 ms. Hidden when phone is pointed >35° up/down (no horizon meaning). | Never shows when device roughly level; no re-trigger for 3 s after fade. |
| **Rule-of-thirds / Phi target** | Only if subject detected (face or saliency, confidence ≥ *(initial)* 0.6). Shows a single tiny soft ring on the nearest power-point (thirds ∪ phi, whichever is closer to the subject centroid) — NOT a full grid. Dissolves when subject centroid within 4% of the point. | Not shown on moving subjects/panning; max once per 6 s. |
| **Micro-pill coaching cue** | Single pill, **≤ 2 words**, max 1 visible, 1.8 s on screen. Cue vocabulary (closed set): `Level` (tilt 0.5–4.5° not yet leveled & device steady), `Step into light` (face mean luma low & backlit scene), `Clean frame` (subject touches frame edge / strong edge clutter), `Hold steady` (motion blur risk). | Min 4 s between any cues; each cue type ≤ 3× per session; suppressed during shutter/touch; none if frame is already good; user dismiss by ignoring. |
| **Banned in viewfinder** | Rule badge, histograms, EV/ISO/AWB text, grid by default, zoom lens-name soup. | — |

### 2.3 Minimalist Controls (Jobs-approved) — the full list

| Control | Spec |
|---|---|
| **WYSIWYG viewfinder** | GL ES 3.0 shader applies M1–M5, M7 + current Look + Brilliance in real time. Parity gate: shader output vs Kotlin engine on the same frame ΔE00 mean ≤ 1.0, p99 ≤ 2.5 *(final threshold set by @physics-expert)*. |
| **Shutter** | Large circular, bottom-center. Press = 40 ms scale-down + haptic "click"; release = ring fills & pops; capture-to-thumbnail ≤ 700 ms *(target)*; no double-fire; shutter never blocked by processing (queue). |
| **Brilliance dial** | A hairline vertical/horizontal light glyph; finger slide changes brightness bias (unitless, ≈ ±0.7 EV effective, applied in M1 curve—not a naive gain; highlights roll off). Double-tap → resets to 0. No numbers. Auto-fades after 1.5 s idle. |
| **Look bar** | 3 chips, thin: **True Bright** (default; faithful, bright, neutral-warm, anchored blacks), **Golden** (warmer WB bias +, gentle warm highlights, rich ambers; skin guard on), **Crisp** (cleaner cooler-neutral WB, +clarity, slightly higher micro-contrast, still natural chroma). All: black point anchored, chroma ≤ M1 cap, no fade, no lifted blacks, no teal-orange. Swipe viewfinder horizontally or tap chip. Persisted. |
| **Last-photo review** | Thumbnail (bottom-left) → full-screen. Before/After **interactive wipe** (drag vertical divider; 60 fps; "Original" / "Daylight" tiny labels). Collapsed **"Rules applied"** pill → expands to the human-word labels of rules that actually fired for that photo (from the table above). Share + delete + back only. |
| **Camera flip** | Single glyph, top-right or beside shutter. |
| **Permissions** | One friendly camera permission screen (single sentence + button). Location off by default (EXIF location optional via system dialog only if user enables later — out of scope v1). |

Nothing else ships in v1: no video, no pro mode, no filters beyond the 3 Looks, no settings screen, no watermark, no cloud, no ads.

---

## 3. Android Technical Requirements

| Area | Requirement |
|---|---|
| Language/UI | Kotlin 2.x, Jetpack Compose (full-bleed, dark canvas, custom components; **no Material3 TopAppBar/FAB defaults**). minSdk 26, target/compileSdk 35. Portrait-first; landscape rotates UI glyphs gracefully. |
| Camera | CameraX 1.4.x (Preview + ImageCapture + ImageAnalysis for tilt/subject/luma stats) with Camera2 interop where needed (capture request options: highest-quality JPEG, disable device "beauty/HDR+" tone mapping where the vendor allows via `CONTROL_TONEMAP_MODE`/`NOISE_REDUCTION` options, request YUV/JPEG at max res, `CONTROL_AE_EXPOSURE_COMPENSATION` for Brilliance when it must affect sensor exposure). Prefer capture of un-"greyed" source (e.g. `JPEG` with `EDGE/TONEMAP` hints; evaluate RAW→DNG-free path only if cheap). |
| Live viewfinder | Preview frames routed to a `SurfaceTexture` → **OpenGL ES 3.0** `GLSurfaceView`/`TextureView` renderer running the Daylight fragment shader (external OES sampler → linear → engine math). Shader source is generated from/validated against `color-engine` constants (single `LookParams` source). 60 fps target on mid-range device; graceful fallback to GLES-free path never shows a different look (falls back to Compose `RenderEffect` or unprocessed + "capture is still Daylight" invariant is a **P1** failure; avoid). |
| Capture pipeline | JPEG from CameraX → decode with `inSampleSize` safety & EXIF orientation → `color-engine` (analysis pass + render pass) → rotate/crop (M6) → encode JPEG q=95 sRGB (Display-P3 if source has P3 ICC; preserve profile) → MediaStore. Runs on `Dispatchers.Default`, bounded concurrency 1–2, bitmap reuse, OOM-safe tiling for > 48 MP. |
| `:color-engine` module | **Pure Kotlin/JVM** (no `android.*`). Contents: color spaces (sRGB↔linear↔OKLab/OKLCh), tone/black-anchor curves, WB estimator, skin mask, clarity filter, subject separation, horizon estimator (image-based), rule decision engine (`RuleReport` listing which rules fired + strengths), `Look`s, `Brilliance`, image buffer abstraction (`FloatImage`/`IntArray ARGB`). Deterministic (no RNG without seed). Android `:app` and the JVM CLI/test harness call the **same** `DaylightEngine.process(image, look, brilliance): Result(image, report)`. |
| Test harness | `:color-engine:test` (JUnit) incl. golden-image/property tests; a JVM **CLI task** `:color-engine:renderBenchmarks` that runs the production engine over `test-photos/*.jpg` and writes `iterations/iterN/{after,before_after_sheet,metrics.json,report.json}` for Steve's Gasp Test. Metric asserts: not-grey (mean mid-L, p1 anchor, chroma), skin hue drift, horizon residual, halo metric, clipping, black-corner check. |
| Shader/Kotlin parity | `ShaderParityTest` (instrumented or JVM GLSL-transpile/emulation) + shared constants file; per-iteration parity report (ΔE00 mean/p99) over benchmark frames. Fail build at threshold. |
| Storage | MediaStore `Pictures/Daylight/` (scoped storage; no WRITE_EXTERNAL_STORAGE on API ≥ 29, IS_PENDING pattern). **EXIF preserved** (copy all tags via `ExifInterface`; set orientation normalized to 1 after bake-in; add `Software=Daylight`; write DateTimeOriginal, make/model, exposure data, GPS if present, ICC). Original kept? **v1: also save original as hidden app-private sidecar (for Before/After), pruned with the gallery item.** |
| Quality | No crashes on rotation/process-death/permission denial; StrictMode clean; no leaked bitmaps/GL contexts; lifecycle-safe CameraX; Detekt/ktlint-clean; 0 compiler warnings target. Cold start to live preview ≤ 1.2 s on mid-range. |
| Strings | All user-facing strings in `strings.xml`; CI grep test fails on banned jargon list (AWB, EV, ISO, OKLCh, RAW, HDR, LUT, …). |
| Dev-device reality | No physical device on the VM: UI verified via Compose `@Preview`/Paparazzi-style or Robolectric screenshot renders where feasible and layout dumps; GL shader verified through JVM reference implementation + shader source lint. Android build verified with `assembleDebug` (+ unit tests). State honestly in each iteration what was *not* device-tested. |

---

## 4. Five-Iteration Build & Test Plan

Every iteration = **Build → Run engine on all 6 photos → Steve Jobs 4-Audit (`iterations/iterN_steve_jobs_review.md`) → Fix list → PM regression review**. Score floor per iteration (Manifesto rubric): I1 ≥ 50, I2 ≥ 65, I3 ≥ 80, I4 ≥ 90, **I5 ≥ 95 with 0 P0/P1**. Each iteration produces `iterations/iterN/` artifacts: after-photos, Before/After sheets, `metrics.json`, build/test log, UI layout capture, `RELEASE_NOTES.md`.

### Iteration 1 — "Kill the Grey" (Engine core + visible proof)
**Scope:** `:color-engine`: sRGB/linear/OKLab, M1 True-Bright + M2 Anchored Blacks + basic M3 WB; Look `True Bright` only; benchmark CLI renders 6 photos + before/after sheets; app skeleton: CameraX preview + shutter + MediaStore save calling engine (no GL yet), minimal Compose UI.
**Exit gates:** `:color-engine:test` + `:app:assembleDebug` green; all 6 photos measurably less grey (p1 anchored, mid-L ↑, chroma ↑) per metrics.json; no neon (chroma cap holds); APK installs-ready; known-gaps list published (skin/horizon/clarity/GL not yet).
**Expected weak spots (be honest):** skin ashiness on 04, tilt on 02, halos not yet an issue.

### Iteration 2 — "Respect the Human" (Skin, horizon, clarity)
**Scope:** M4 Skin-Tone Protection, M6 Micro-Horizon (detector + inscribed crop; 02 fixed, others untouched), M5 Halo-Free Clarity; `RuleReport`; EXIF-preserving save; Brilliance (engine side); Compose UI: full-bleed viewfinder, shutter, thumbnail (still no GL).
**Exit gates:** 02 residual tilt ≤ 0.7° (target ≤ 0.3°) with zero black corners; 0 false rotations on 01/03/04/05/06; 04 skin: no ash/orange per hue/chroma/L metrics + visual; halo metric ≤ 2%; unit tests for horizon (synthetic ±tilt sweep) and skin mask.

### Iteration 3 — "The Viewfinder Tells the Truth" (GL parity + guidance)
**Scope:** OpenGL ES 3.0 shader for live preview (M1–M5, M7 approx, Looks, Brilliance) from shared constants; parity harness vs Kotlin (ΔE00 thresholds); M7 Subject Separation; live Whisper-Quiet Guidance (level line w/ gold pulse + haptic, power-point ring, cue pill state machine with anti-nag limits, unit-tested); ImageAnalysis tilt/subject/luma pipeline.
**Exit gates:** parity mean ΔE00 ≤ 1.0 / p99 ≤ 2.5 on benchmark frames; cue state-machine tests (never >1 pill, ≥4 s spacing, ≤3×/session); level-line logic tests (gold at 0.0° ±0.3°, hidden when >35° pitch); shader compiles on ES 3.0 lint; no preview/capture lie.

### Iteration 4 — "Looks, Review & Real-World Hardening"
**Scope:** `Golden` & `Crisp` looks (engine + shader), Look bar UI, Last-Photo Review with interactive Before/After wipe + Rules-Applied pill (from `RuleReport`), Brilliance dial UX, permission flow, error states (storage full, camera busy), rotation/process death, performance (capture latency, memory/tiling), night/backlit tuning (06, 04), jargon-grep test, UI layout renders/screenshots.
**Exit gates:** All 3 Looks pass Gasp Test on all 6 photos (no grey, no neon, anchored blacks) — 18 renders reviewed; capture latency & memory budgets met; no P0; ≤ 3 P1; Zero-Clutter audit ≥ 17/20 with screenshot evidence.

### Iteration 5 — "Insanely Great" (Polish, ship-gate)
**Scope:** Fix every open P0/P1/P2 from I1–I4; final tuning pass per photo; animation/haptic polish; app icon & wordmark (gold-warm Daylight identity); full regression (engine, parity, UI, jargon, EXIF, MediaStore, lifecycle); release build (`assembleRelease` unsigned or debug-signed) + final README/RELEASE_NOTES; honest known-limitations.
**Exit gates (Ship Gate Law):** Steve ≥ 95/100; 0 P0; 0 P1; every one of 6 photos × 3 Looks passes; all automated gates green (tests, parity, jargon, metrics); PM ship-readiness checklist (§5) fully ticked.

---

## 5. PM Regression Tracker & Ship-Readiness Checklist

Maintained in `iterations/REGRESSION_TRACKER.md` (PM updates after each Steve review). Tracked metrics per photo per iteration: mean mid-L, p1 luma, 99th chroma, skin ΔH/ΔC (01, 04), horizon residual (02) & false-rotation count (others), halo %, clipped %, parity ΔE00, tests passed/failed, APK size, score. **Regression = any metric worse than previous iteration beyond tolerance, or any previously-passing photo/audit failing → blocks iteration sign-off.**

Ship checklist: ☐ name/identity consistent (strings, manifest label, icon) ☐ north star demonstrable in Before/After ☐ matrix rules all fire & report ☐ viewfinder minimal ☐ no banned jargon ☐ parity green ☐ EXIF/MediaStore verified ☐ builds & tests green ☐ honest limitations doc ☐ Steve sign-off.

## 6. Out of Scope (v1) — Explicit "No"
Video, Pro/manual mode, RAW capture, portrait-blur AI, filters beyond 3 Looks, social features, cloud, accounts, ads, watermark, settings screen, tablet/foldable-specific layouts.

## 7. Open Questions (resolve by Iteration 1 kickoff)
1. @photographer: confirm numeric ranges for M1–M7 (esp. p1 luma, mid-L lift, chroma ceiling per scene).
2. @physics-expert: confirm parity ΔE threshold and whether M5 uses full guided filter in GLSL or reduced-tap approx.
3. @android-engineer: device-less GL verification strategy; Camera2 tonemap-hint availability.

## 8. Benchmark Facts Adopted from @photographer (measured; binding for gates)
- **02 coastal**: horizon tilted ≈ −3.6° (rises to right) → clockwise correction, inscribed-crop scale ≈ 0.924 (within the ≤6% FOV budget). Detector must be length-weighted Hough/LSD (naive max-gradient gives wrong sign). Gate: −3.6° ± 0.4° detected, residual ≤ 0.3°.
- **04 backlit**: dark skin currently ashy (C≈0.02–0.035). Target skin C 0.060–0.080, h 40–55°, ΔL ≤ +0.03; "black" jacket L≈0.49 → target 0.25–0.33.
- **Cool-cast whites** (01 tee, 05 plate) must neutralize while warm scenes keep mood. Black-point floors p1 Y: 01=34.6, 04=37.0, 06=15.0 (anchor *down toward* the §4.1 targets). 06 sky L 0.53 → 0.28–0.38.
- Where the photographer's and physicist's numbers conflict, **the physicist's thresholds win** (per #12); conflicts are logged in the regression tracker.
