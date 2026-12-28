# Daylight — Iteration 1 Release Notes ("Kill the Grey")

**Status:** Build gate PASS · Product gate NOT yet "gasp" · Floor I1 ≥ 50 cleared.

## Scores
| Reviewer | Result |
|---|---|
| Steve Jobs | **REJECT 63/100** — P0 2 · P1 4 · P2 2 (Gasp 23/40, Viewfinder 13/20, Automation 12/20, Craft 15/20) — `iter1_steve_jobs_review.md` |
| Photographer | **52/100** — remaining P0s: 02 horizon, 04 ashy skin, 06 sky (#22) |
| Physics | **PASS for Iter-1 scope** (M1–M3 + bounds); 5 findings queued for Iter 2 (#21) |

## Build & Test
- `gradle :color-engine:test :app:testDebugUnitTest :app:assembleDebug` → BUILD SUCCESSFUL (29 s), 0 warnings.
- **28/28 tests**: color-engine 16/16 (ColorSpace, GamutMap, ToneCurve, DaylightEngineIter1, EngineVersion); app 12/12 (BannedJargonGuard 3, CameraUiState 6, CaptureQueue 3).
- APK: `app/build/outputs/apk/debug/app-debug.apk` (18 MB). Not device-tested (no device on VM).

## What shipped
Engine: sRGB/linear/OKLab/OKLCh, 6-step hue-preserving gamut map, M3 Atmospheric WB, M2 slope-bounded black anchor (slope ≤ 1.48), M1 true-bright + adaptive vibrance, Look presets (True Bright tuned; Golden/Crisp stubs), `renderBenchmarks` harness. App: CameraX preview+capture, darkroom Compose UI, shutter/flip/thumbnail, engine→MediaStore pipeline w/ EXIF, private original sidecar, banned-jargon guard.

## Per-photo metrics (before → after, `iter1/metrics.json`, TRUE_BRIGHT)
| Photo | p1_L | p50_L | p99 luma8 | mean_C | grey_haze % | clipped % | crushed % | skin h° | horizon° |
|---|---|---|---|---|---|---|---|---|---|
| 01_portrait_cafe.jpg | 0.2553→0.0919 | 0.523→0.572 | 207→213 | 0.0354→0.0412 (+16%) | 34.68→22.69 | 0.026→0.017 | 0.0→0.003 | 31.3→29.89 | 0.0→0.0 |
| 02_coastal_sunset.jpg | 0.1559→0.0651 | 0.6467→0.6618 | 231→230 | 0.0231→0.028 (+21%) | 31.3→17.6 | 0.001→0.018 | 0.008→0.595 | 55.17→51.14 | -3.5→-3.5 |
| 03_street_alley.jpg | 0.1539→0.0422 | 0.5204→0.5857 | 235→233 | 0.031→0.034 (+10%) | 49.75→36.62 | 0.062→0.623 | 0.016→0.791 | 38.25→36.14 | 0.0→0.0 |
| 04_backlit_portrait.jpg | 0.2653→0.1015 | 0.5489→0.5992 | 239→237 | 0.036→0.0426 (+18%) | 42.9→29.25 | 0.119→0.012 | 0.0→0.067 | 36.2→34.83 | 0.0→0.0 |
| 05_food_brunch.jpg | 0.1582→0.0672 | 0.5862→0.6134 | 225→225 | 0.0278→0.0324 (+17%) | 35.99→24.91 | 0.108→0.034 | 0.024→0.674 | 54.27→53.76 | 0.0→0.0 |
| 06_night_alley.jpg | 0.169→0.0304 | 0.4386→0.3827 | 232→230 | 0.037→0.0405 (+9%) | 51.98→39.93 | 0.691→0.216 | 0.0→0.824 | 46.56→46.68 | 0.0→0.0 |

## Known gaps / defects carried to Iteration 2
- **P0** 02 horizon −3.5° uncorrected (M6). **P0** 04 dark skin ashy + lighter, jacket lifted (M4). **P0** 06 sky L≈0.52 (locked target **0.32–0.42**, P0 line **0.45**).
- **P1** 03 clipped 0.06→0.62 %; cooler bright neutrals (01/03/04/05); magenta hue drift (04 forehead 351→339°, 02 sky 262→274°, sea 252→289°); toe over-crush (Y<5 2.4–3.2 %, 06: 8.4 %); highlights compressed (p99 213–225 vs 232–248); chroma gain +14–21 % vs +25–50 % target; preview≠capture until Iter 3 GL shader.
- Not yet built: M4/M5/M6/M7, GL viewfinder, guidance, Look bar, Brilliance, Review.

## Iteration 2 exit gates (reconciled: PRODUCT_SPEC §4 + #21 + #22 + #23 + #25 + PM)
1. 02: residual tilt ≤ 0.3° (hard fail > 0.7°), inscribed crop ≈ 0.92, 0 black corners; 01/03/04/05/06 untouched (0 false rotations).
2. 04: skin h 40–55°, C 0.060–0.080, ΔL ≤ +0.03, never grey/orange; jacket L ≤ 0.38 (target .25–.33); no forehead glare chalk.
3. 06: sky L_med 0.32–0.42 (≤ 0.45 P0 ceiling); lanterns L>0.72 intact.
4. Y<5 ≤ 1.5 % (night ≤ 3.5–4.0 %); p1_luma8 4–12; clipped ≤ input + 0.2 % (03 ≤ 0.25 %).
5. mean_C gain ≥ +25 %, p99_C ≤ 0.24; whites C ≤ 0.022; sky h ≤ 265°; skin |Δh| ≤ 3°, others ≤ 5°; no cooling of bright neutrals.
6. p99 luma8 232–248 on 01/05; halo overshoot ≤ 2 %.
7. PM visible-delta: mean ΔE_OK(before,after) ≥ 0.04 per photo; regression-guard unit test.
8. App: Brilliance dial, Review w/ Rules-applied pill (never in viewfinder), EXIF + RuleReport sidecar; tests green.
9. Score floor I2 ≥ 65.
