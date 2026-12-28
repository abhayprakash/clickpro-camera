# Daylight — Iteration 2 Release Notes ("Respect the Human")

**Status:** Build gate PASS · Steve REJECT 73/100 (floor I2 ≥ 65 cleared, +10 over Iter 1) · 2 P0 portrait bugs block Iter 3/shipping.

## Scores & Reviews
- **Steve Jobs:** 73 / 100 (REJECT) — Gasp 26/40, Viewfinder 16/20, Automation 12/20, Craft 16/20. 02, 03, 05, 06 are breathtaking gasps! 01 and 04 have P0 portrait posterization/halo bugs (`iter2_steve_jobs_review.md`).
- **Photographer:** 60/100 — wins: 02 dead-level ocean (0.00° residual, 0 black corners), 06 night sky L .421, crush within cap (Y<5 1.1–1.4% day, 3.08% night), 05 avocado/matcha vibrant. P0s: 01 skin mask leak onto terracotta jacket/pavement (~40px salmon halo); 04 pink forehead (`h≈15°`), jaw banding, navy jacket (`h266`) (#31).
- **Physics Expert:** Found mathematical smoking guns (#32): (1) ToneCurve slope cliff (knee stretched to 0.873, max slope 5.19× at L=0.41, causing bimodal banding on 04); (2) SkinProtection `wGlareBand` (±85°) + 48×48 Gaussian blur bleeding onto 01 jacket/pavement and injecting `+a` magenta.

## Build & Test
- `./gradlew :color-engine:test :app:testDebugUnitTest :app:assembleDebug` → SUCCESS, 0 warnings.
- **46/46 tests** (color-engine 24, app 22). APK 19 MB.

## Iteration 3 Hotfix & Feature Scope (Gate 3A + Gate 3B)
1. **[P0 Hotfix]** ToneCurve composed slope invariant `0.35 ≤ d(evaluate)/dL ≤ 1.65` on `[0.03, 0.96]` (no slope cliffs, max step ≤ 3/255, zero `B=0` clipping).
2. **[P0 Hotfix]** SkinProtection: delete `wGlareBand` and fixed `+a` injection; replace Gaussian blur with edge-aware spatial likelihood gate + gentle hue rotation (`|Δh| ≤ 2.5°` toward 42°).
3. **[P1 Hotfix]** Dark jacket neutral charcoal (`C ≤ 0.018`), pale-blue facade exemption (`03`), highlight air (`01`), berries (`05`).
4. **[M7]** Subtle Optical Subject Separation (radial vignette + bg darken ≤ 0.12 EV).
5. **[Gate 3B]** OpenGL ES 3.0 shared fragment shader (`DaylightShaderSpec`) + automated JVM parity gate (mean ΔE00 ≤ 1.0, p99 ≤ 2.5) + real-time GL viewfinder (`DaylightGlViewfinder`) + Whisper-Quiet Live Viewfinder Guidance (magnetic horizon gold pulse, thirds ring, ≤2-word cue pills w/ strict anti-nag rules).
