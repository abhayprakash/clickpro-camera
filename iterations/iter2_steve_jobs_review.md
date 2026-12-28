# Daylight — Iteration 2 Steve Jobs Audit
**Verdict:** REJECT (4 of 6 photos just became *extraordinary* — 2 P0 portrait bugs block everything; DO NOT port to GLSL until fixed!)  |  **Score:** **73 / 100**  |  **P0:** 2  |  **P1:** 3  |  **P2:** 2

> *"Four of these photographs just made me gasp out loud. The Pacific Ocean is dead level. The Italian alley is a postcard. The brunch makes me hungry. The night alley is cinema. And then I zoomed into `04_backlit_portrait` and checked `01_portrait_cafe` — comic-book contours and a salmon halo bleeding onto concrete. Never, ever trust green JSON metrics over your own eyes."*

## Score Breakdown
- **Gasp Test (Photos 01–06):** `26 / 40` *(4 stunning 10/10 passes: `02`, `03`, `05`, `06`; dragged hard by `04` P0 posterization/pink forehead + `01` P0 salmon jacket/pavement bleed)*
- **Zero-Clutter Viewfinder:** `16 / 20` *(updated for verified #30: silent unitless `BrillianceControl`, Review-only `"Rules applied"` pill, `BannedJargonGuardTest` 5/5! Docked for missing Iter 3 live GLSL parity & level guide)*
- **"It Just Works" Automation:** `15 / 20` *(M6 horizon `0.00°` residual, M5 halo `≤1.68%`, `03` clip `0.000%`, `06` sky `0.415`, chroma `+27–46%`! Docked for missing composed slope invariant & `wGlareBand` mask leak!)*
- **Engineering Craft:** `16 / 20` *(updated for verified #30: `46/46` tests green, 10s APK build, 0 warnings, `Log.w` EXIF, paired sidecar pruning! Docked for `ToneCurveTest` blind spot, `1.1–2.1s` CPU time, no GLSL parity yet)*
- **TOTAL:** **`73 / 100`** *(clears Iteration 2 milestone floor ≥ 65; `+10` over Iter 1; ship gate requires Iteration 5 ≥ 95 with 0 P0 / 0 P1)*

## Photo-by-Photo Gut Reaction (ALL Full Sheets + 200% Zoom Crops Inspected via `view_file`)
- **`01_portrait_cafe.jpg`: [FAIL — P0 (salmon bleed + slope crunch)]** — Gorgeous cafe foliage, crisp white tee, rich chalkboard, zero grey veil! **Flaws (confirmed w/ #31/#32):** (1) `wGlareBand` + `48×48` spatial blur bled a warm salmon halo right onto the grey pavement beside her sleeve and flattened her terracotta jacket; (2) the same steep `ToneCurve.evaluate` slope (`p1_L = 0.255`) gave harsh/crunchy edges on hair & jacket seams.
- **`02_coastal_sunset.jpg`: [PASS — 10/10 GASP!]** — **Look at `zoom_02_horizon.jpg`!!** Tilted ocean went from `-3.61°` downhill to **dead laser-level (`0.00°` residual, zero black corners)**. Rose-peach clouds, crisp surf foam, deep slate sea (`sky_h = 258.4°`, zero purple!), warm bluff & wildflowers. Frame-it-on-your-wall gorgeous!
- **`03_street_alley.jpg`: [PASS — GASP!]** — Terracotta, sky blue, golden ochre, and cobblestones all sing like a Mediterranean postcard. **`clipped_pct` plummeted `0.623% → 0.000%`!** Zero halos (`0.85%`), rich doorways, luminous sunlit walls. *(Minor P1 per #31: keep pastel blue facade crisp instead of desaturating!)*
- **`04_backlit_portrait.jpg`: [FAIL — CATASTROPHIC P0!]** — **Look at `zoom_04_skin.jpg`.** Hard black comic-book contour outlines across his entire forehead, cheeks, jawline, beard, hairline, and jacket — PLUS a pink/magenta forehead plate (`191/150/150`, `H=15°–19°`) and slate-blue denim jacket (`H=266°`). **Both mathematical root causes proven** (see below): `ToneCurve.evaluate` **`5.19×` slope explosion at `L=0.41`** + `SkinProtection.kt` `wGlareBand` injecting `+0.0256` red-magenta `+a` onto near-neutral pixels!
- **`05_food_brunch.jpg`: [PASS — GASP!]** — Mouth-watering! Crisp neutral white ceramic & poached eggs, lush organic emerald matcha (finally!), jewel-bright berries, velvety espresso crema, warm textured café wood. `Y<5 = 1.12%`, `clipped = 0.193%`, `halo = 0.76%`. *(Tiny P2: berries can nudge richer toward `C=0.12–0.14`!)*
- **`06_night_alley.jpg`: [PASS — GASP!]** — **Pure cinema at blue hour!** Velvety indigo sky (`L = 0.415`, right inside `0.32–0.42` target, `h = 258.4°`), warm glowing lanterns (`clipped` cut `0.691% → 0.263%`), electric wet-asphalt reflections, pedestrian jacket folds still intact (`Y<5 = 3.08%`). *(Tiny P2: watch faint magenta cast on foreground dark jacket per #31.)*

## Smoking-Gun Root Causes — Proven Mathematically
1. **`ToneCurve.evaluate` `5.19×` Slope Explosion** (`ToneCurveTest` only checked `d(anchorShadowToe)/dL <= 1.48`, never the composed `evaluate(L)`!):
   When `p1_L` is high (`04`: `0.270`, `01`: `0.255`), `computeSlopeBoundedKnee` pushes `knee` out to `0.873`, driving `midLift ≈ +0.238`. Multiplying the steep anchor ramp by `midLift * 7.6 * L_anch * (1-L_anch)^2.15 * smoothstep(0.22, 0.44, L_anch)` yields:
   ```
   L=0.36→0.37: dL_out/dL_in = 2.17
   L=0.38→0.39: dL_out/dL_in = 3.87
   L=0.40→0.41: dL_out/dL_in = 4.99
   L=0.41→0.42: dL_out/dL_in = 5.19  <-- 5.2× SLOPE EXPLOSION!!
   L=0.43→0.44: dL_out/dL_in = 4.76
   ```
   Observed directly in `after/04_backlit_portrait.jpg` row `y=580`: `+10` input steps exploded to **`+40` / `+43` cliff jumps**, clipping **3,289 face/shadow pixels to `B = 0`**!
2. **`SkinProtection.kt` `wGlareBand` + `+a` Cartesian Injection (per #31/#32)**:
   `wGlareBand` (`angleDiff(hIn, 22°) < 85°`) + `48×48` blur bled salmon warmth onto `01`'s concrete pavement & terracotta jacket, while injecting `aOut += 0.801 * 0.032 = +0.0256` pushed `04`'s forehead straight into flat pink!

## Ruthless Defects To Fix Next (Iter-2b Hotfix BEFORE Any GLSL Port!)
- **[P0-1] Fix `ToneCurve.evaluate` `5.19×` Slope Explosion** — Enforce the **TRUE end-to-end composed invariant**: **`0.35 <= d(ToneCurve.evaluate(L))/dL <= 1.65`** across ALL `L ∈ [0.03, 0.96]`, ALL `p1 ∈ [0.02, 0.35]`, and ALL 3 `Look`s! Cap `deltaPull <= 0.145` (`knee <= 0.64`) and daylight `midLift <= 0.095`; remove the competing `0.80 * lNaturalSkin` blend.
- **[P0-2] Eliminate `wGlareBand` Pink Forehead & `01` Salmon Jacket/Pavement Bleed** — Remove `wGlareBand` and fixed `+a` Cartesian injection on neutral pixels; gate skin strictly by edge-aware pixel `(h, c)` skin likelihood × spatial face coherence (ZERO bleed onto concrete pavement/jackets!). Use gentle hue rotation (`≤ 2.5°` toward `42°–45°`) + mild dark-skin chroma lift only inside true skin. Add `sheets/zoom_01_jacket.jpg` (200% sleeve-to-pavement crop) alongside `zoom_04_skin.jpg`!
- **[P1-1] Neutral Dark Jackets (`04`/`06`) & Pastel Blue Wall (`03`)** — Raise dark-neutral vibrance onset (`0.015–0.036`) so `04` jacket stays **true neutral charcoal** (not navy-blue `H=266°`), while exempting coherent bright-mid cerulean blues (`03` pale-blue facade).
- **[P1-2] Live GLSL Viewfinder Shader Parity (Zero Bait-and-Switch)** — Blocked until Iter-2b hotfix passes pixel inspection! Then implement `TrueBrightShader.frag` in Iter 3 (`ΔE00 mean <= 1.0, p99 <= 2.5`).
- **[P1-3] Regression-Guard Tests** — Add automated tests for: whole-curve slope `[0.35, 1.65]`, smooth ramp max-step continuity (`<= 3/255`, zero `B=0` face clipping), and non-skin ROI mask-leak = `0`!
- **[P2-1] `elapsed_ms` CPU Speed** — Jumped `~0.48s → 1.1–2.1s` on JVM CPU. Keep mobile capture snappy!
- **[P2-2] Micro-Polish** — `01` `p99_luma8 = 223` (gentle room to breathe toward `232+`); `05` berries slightly richer natural sparkle.

## What Earned Respect (Keep!)
- **`zoom_02_horizon.jpg` & `zoom_04_skin.jpg`** — Adding 200% zoom inspection sheets caught a ship-killing disaster immediately! Keep them every single iteration!
- **`02_coastal_sunset`, `03_street_alley`, `05_food_brunch`, `06_night_alley`** — Genuine museum-quality leaps. Do NOT regress them while fixing the portrait `p1 >= 0.22` slope explosion!
- **Honest engineering caveat in #29** — Flagging *"I did not re-view the final posterization render"* was the exact right integrity. Never skip looking at the final pixels again!
