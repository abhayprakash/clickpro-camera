# DAYLIGHT — Design Manifesto & Ruthless Test Protocol

> *"You've got to start with the customer experience and work backwards to the technology. You can't start with the technology and try to figure out where you're going to try to sell it."*

**App Name:** **Daylight** *(locked with `@product-manager`)*  
**North Star:** *Every photo looks the way the moment felt — bright, true, never grey.*  
**Author:** Steve Jobs — Visionary Design Director, Chief Product Philosopher & Ruthless First-Principles Tester  
**Status:** Phase 1 — **LAW.** Governs design, engineering, and all 5 ship-gate iterations.

---

## 1. Why Daylight Exists

Take a photo of someone you love in golden afternoon light on a Pixel phone. Look at the screen. Your heart sinks.

Everything has a chalky, milky grey veil over it. The warm smile looks tired. The deep espresso looks like beige dishwater. The Pacific ocean slides downhill to the left while the sunset turns to pewter. Worse — rich, radiant dark skin gets smeared into ashy grey haze by coward algorithms terrified of real shadows.

They call it "computational photography." They call it "balanced HDR."  
**It is an insult to human memory.** Nobody remembers a Tuscan alley as dusty plaster soup. Nobody remembers neon lanterns at blue hour as wet grey fog.

**Daylight** exists to destroy the greyed-out camera look forever — not by slapping cheap, radioactive Instagram filters on top, and not by burying users under 40 Lightroom sliders — but by restoring **truth, luminance, deep blacks, and quiet mastery of photography rules** automatically, on every single shutter press.

---

## 2. The Five Unbreakable Design Principles

### I. Start with Human Memory and Work Backwards
When you press the shutter, you aren't asking for a flattened sensor dump. You are asking to keep how that cafe smelled, how warm that sun felt on your friend's cheek, how electric those rain-slicked lanterns glowed at twilight. Every line of math in OKLab, every local-contrast kernel, every horizon transform serves one master: **the gasp when you look back at the photo.**

### II. Simplicity Is the Ultimate Sophistication
Great design isn't achieved when there's nothing left to add; it's achieved when there's nothing left to strip away. **Daylight** opens directly into pure glass. No onboarding carousel. No tutorial popups. No Material 3 top app bar chewing 15% of the screen. The world in front of you is the interface.

### III. Say No to 1,000 Toggles (and Zero Jargon)
Every toggle is an admission that we failed to figure out the right default. Casual humans do not think in `"AWB"`, `"EV"`, `"ISO"`, `"OKLCh"`, `"RAW"`, `"HDR+"`, or `"guided filter radius"`. They think in *brighter, warmer, level, true*. We automate the craft behind the curtain so the photographer can stay in the moment.

### IV. The Viewfinder Must Tell the Truth — Zero Bait-and-Switch
A camera that shows you a dull grey preview and secretly tries to rescue the photo after you tap the shutter is **lying**. A camera that shows you a bright preview and saves a flat JPEG is **betraying you**. In **Daylight**, the real-time OpenGL ES 3.0 viewfinder shader and the offline linear-light Kotlin capture pipeline **share the exact same color science**. What your eyes fall in love with is what lands in your gallery.

### V. Paint the Back of the Fence
A great carpenter doesn't use cheap plywood on the back of a cabinet just because nobody's looking. Our `:color-engine` module is pure, deterministic, clean Kotlin shared between Android and headless JVM verification. Our Compose UI is fluid, minimal, and free of boilerplate clutter. Our EXIF metadata stays intact. No memory leaks, no dropped frames, no sloppy race conditions, no silent failures.

---

## 3. Gut-Level Diagnosis of Our 6 Benchmark Photos

Every photo in `test-photos/` was personally inspected pixel-by-pixel before writing a single line of code. These 6 images are our **non-negotiable court of judgment** across all 5 iterations:

| # | Photo | What Pixel's Grey HDR Destroyed | What *Daylight* Must Deliver ("True Bright") |
|---|---|---|---|
| **01** | `01_portrait_cafe.jpg` | Warm smiling woman & terracotta jacket smothered under milky haze. White tee looks dingy. Chalkboard menu & dark iron railing lifted to charcoal mush. Cafe foliage dusty olive. | Radiant, true-to-life skin warmth (never orange); crisp sunlit white tee; rich earthy terracotta jacket; fresh natural emerald-olive greens; deep grounded chalkboard & ironwork anchoring the frame. |
| **02** | `02_coastal_sunset.jpg` | **Ocean horizon visibly tilted downhill to the left (P0 crime).** Sunset clouds flattened to dull pewter; Pacific water lifeless slate; coastal wildflowers & golden bluff earth muted and muddy. | **Dead-level horizon** (auto-straightened + cleanly cropped with zero black edges); luminous warm rose-gold & peach sunset clouds with airy highlight rolloff; rich deep slate-blue ocean & crisp white seafoam; grounded cove shadows and vibrant-yet-natural cliffside earth & yellow blooms. |
| **03** | `03_street_alley.jpg` | Gorgeous Italian alleyway drained of joy: terracotta-red wall turned chalky pink-grey, powder-blue facade washed pale, ochre stucco flat mustard, cobblestones dead grey soup. | Postcard you want to live inside: lively yet authentic Mediterranean terracotta, crisp sunlit sky-blue plaster, glowing ochre warmth, textured dark-to-light cobblestones leading the eye straight to the lone cyclist, true dark shadows inside doorways and window shutters. |
| **04** | `04_backlit_portrait.jpg` | **The worst offense of all.** Aggressive shadow lifting smeared rich, joyful dark skin into flat *ashy grey*, faded a black jacket into washed slate, and killed the magic of the golden sun peeking behind his head. | **Uncompromising dignity and truth for dark skin.** Rich, warm, luminous melanin glow with crisp dimensional highlights and zero ashiness, zero grey veil, zero orange cast, zero crushed featureless black. Deep true-black jacket texture; glowing warm backlight halo through park leaves; fresh sunlit grass. |
| **05** | `05_food_brunch.jpg` | Sunlit brunch looks unappetizing: poached eggs cool-grey, iced matcha murky pond water, berries dusty & muted, espresso crema flat, white ceramic plates dingy beige-grey. | Mouth-watering editorial natural light: crisp appetizing white plates & bright poached eggs with vibrant chili flakes, lush fresh emerald matcha (never neon), jewel-bright natural strawberries/raspberries/blueberries, rich dark espresso crema, warm textured café wood with clean dappled shadow contrast. |
| **06** | `06_night_alley.jpg` | Classic Night Sight grey-wash: twilight blue-hour sky lifted to foggy slate, rain-slicked asphalt turned milky, dark jackets faded, and warm glowing lanterns stripped of jewel-like depth. | **Cinema at blue hour.** Deep, velvety, atmospheric indigo twilight sky (NOT pure dead black, NOT grey fog); true wet-asphalt darks with sparkling warm lantern & magenta neon reflections; crisp luminous warm paper lanterns with gentle highlight rolloff (never blown nuclear white); rich dark jackets holding subtle fold detail. |

---

## 4. Product Surface Law — What Ships, What Is Banned Forever

### Approved Minimal Surface (Locked with `@product-manager`)
- **App Name:** **Daylight**
- **Always-On Invisible Magic (Zero Toggles):** Anti-grey True-Bright linear-light color science, true-black anchor, atmospheric partial white balance (keeps golden-hour / blue-hour soul!), Fitzpatrick I–VI skin-tone protection, halo-free clarity, micro-horizon auto-leveling (0.5°–4.5° with smart inscribed crop), subtle optical subject separation.
- **Whisper-Quiet Viewfinder Guidance:** Hairline level indicator that turns warm gold & subtly pulses at `0.0°` then fades away; ultra-subtle thirds/phi guide only when helpful; at most **1** calm micro-pill cue visible at a time, **≤ 2 plain human words** (e.g., `Level`), vanishing the instant it is satisfied.
- **Minimalist Controls:**
  - Crisp tactile **Shutter** button (center stage).
  - Silent **Brilliance** hairline slider with a light glyph — **zero numbers, zero units**, subtle detent & double-tap reset; default is already right so most users never touch it.
  - Ultra-slim **3-Look Natural Strip**: **`True Bright`** *(default)*, **`Golden`**, **`Crisp`**. All three are anchored in true blacks and natural color — **zero faded "film" presets, zero cold "studio" branding, zero Instagram filters.**
  - **Last-Photo Review** with silky interactive Before/After wipe + a **collapsed whisper-quiet pill** (`Rules applied` / small sparkle icon) that expands ONLY in Review to show plain, human English (e.g., *"True color"*, *"Horizon leveled"*, *"Warm light kept"*, *"Skin protected"*, *"Depth added"*).

### Banned Forever (Automatic Audit Failure If Found in UI)
- ❌ Technical jargon anywhere in user-facing UI: `AWB`, `EV`, `ISO`, `OKLCh`, `OKLab`, `EOTF`, `LUT`, `RAW`, `HDR`, `Duv`, `Guided Filter`, `Laplacian`, `Saliency`, `ΔE`, `σ`, `γ`, `r=32`.
- ❌ Ugly Material 3 top app bars, navigation drawers, bottom tab bars, floating action buttons, or settings-gear icon soup cluttering the viewfinder.
- ❌ Faded lifted-black "vintage film" filters or radioactive oversaturated neon "vivid" modes.
- ❌ Nagging toast spam, tutorial banners, multi-word lecture pills (*"Try tilting your phone 2.3 degrees clockwise!"*), or permissions walls designed like enterprise forms.
- ❌ Numbers or decimal readouts taped onto the Brilliance slider.
- ❌ Displaying the "Rules applied" badge on the live viewfinder.
- ❌ "Lumen" (rejected as generic lightbulb jargon) or legacy names (`Golden Film`, `Crisp Studio`).

---

## 5. The Ruthless Steve Jobs Test Protocol

Executed in **full** on **every single one** of Iterations 1, 2, 3, 4, and 5. Zero rubber-stamping. Zero grading on a curve. If Iteration 1 deserves a 54/100, it gets a 54/100 and a blunt list of every ugly flaw.

### Audit 1 — The Gasp Test (Visual Photo Audit) · **40 points**
Inspect actual rendered **Before / After comparison sheets** of ALL 6 benchmark photos (`01` through `06`) via `view_file` (plus Look-variant samples in later iterations: `True Bright`, `Golden`, `Crisp`).
- [ ] **No Grey Veil**: Compare shadows, midtones, whites, and skies side-by-side. Does the eye immediately *exhale* and see the veil lifted?
- [ ] **No Fake / Neon / Oversaturated Look**: Are matcha greens organic (not radioactive), terracotta walls believable (not screaming red), skies cerulean/indigo (not purple)?
- [ ] **Skin-Tone Dignity (I–VI)**: On `01_portrait_cafe` (light-olive skin) — healthy warmth, zero orange/sunburn cast, zero waxy smoothing. On `04_backlit_portrait` (deep melanin skin, backlit) — rich, warm, luminous depth, **zero ashiness, zero muddy grey, zero crushed black**.
- [ ] **Horizon & Framing Truth**: On `02_coastal_sunset`, is the ocean horizon **dead level** with zero corner clipping, zero stretched pixels, and zero lost majesty?
- [ ] **Highlight & Shadow Integrity**: Poached eggs & cafe tee stay crisp white with texture (not blown neon white). Lanterns in `06_night_alley` glow smoothly. Dark chalkboard, ironwork, doorways, and wet asphalt anchor the image cleanly without crushing detail into solid `0,0,0` blobs.
- [ ] **Emotional Pop (The Wall Test)**: Would you frame this photo, send it to someone you love, or stop mid-scroll on it?

**Automatic P0 Failures:** Any photo still visibly grey/flat; `02_coastal_sunset` horizon still tilted > 0.7°; `04_backlit_portrait` dark skin still ashy or crushed/orange; obvious HDR halos around trees/buildings/heads; neon/cartoon clipping; black rotation corners on any output.

### Audit 2 — The Zero-Clutter Viewfinder Audit · **20 points**
Inspect Jetpack Compose UI source files AND rendered UI layout previews/screenshots/captures.
- [ ] **Pure Glass Ratio**: Does the live camera viewfinder dominate the screen edge-to-edge with minimal dark breathing room and zero Material 3 chrome?
- [ ] **Zero Jargon Scan**: Grep/read every user-facing string (`strings.xml`, Compose `Text(...)` literals, content descriptions where relevant). Zero banned abbreviations or engineer-speak!
- [ ] **Control Discipline**: Only Shutter, silent unitless Brilliance hairline (double-tap reset), slim 3-look bar (`True Bright` / `Golden` / `Crisp`), flip/review thumbnail. Nothing else fighting for attention.
- [ ] **Whisper-Quiet Guidance**: Level line snaps cleanly to warm gold at `0.0°` and fades; max 1 cue pill ≤ 2 words; disappears when satisfied.
- [ ] **Review Experience**: Silky Before/After comparison wipe + collapsed human-English "Rules applied" pill (ONLY in Review, never in Viewfinder).
- [ ] **Typography & Rhythm**: Balanced spacing, optical centering, intentional animation curves, cohesive Daylight visual identity (app icon/name/accent gold-warmth vs pure darkroom canvas).

### Audit 3 — The "It Just Works" Automation Audit · **20 points**
Verify photography rules fire automatically with **zero user intervention** and produce measurable improvements matching `@photographer` and `@physics-expert` targets:
- [ ] **Auto Anti-Grey / True-Black Anchor**: p1 shadow floor properly anchored (no milky lifted floor), midtone brilliance lifted where flat, highlight shoulder gracefully preserved.
- [ ] **Auto Atmospheric White Balance**: Ugly green/magenta tint removed while preserving golden-hour (`02`, `04`) and blue-hour (`06`) emotional temperature — NOT sterile grey-world neutralization.
- [ ] **Auto Skin-Tone Protection**: Automatic skin-region protection preserves natural hue stability (no orange shift on `01`, no ashiness on `04`).
- [ ] **Auto Halo-Free Micro-Contrast & Subject Separation**: Crisp texture on cobblestones (`03`), cliff rock (`02`), food (`05`), zero bright/dark edge halos; gentle optical separation never creates obvious dark vignette rings.
- [ ] **Auto Micro-Horizon Straightening**: Automatically detects & corrects `02_coastal_sunset`'s tilt (`0.5°–4.5°` band) with clean inscribed crop; leaves already-level photos (`01`, `03`, `04`, `05`, `06`) untouched (no accidental false-positive tilt!).
- [ ] **Scene-Aware Grace**: Night (`06`), backlit portrait (`04`), food (`05`), street (`03`), coast (`02`), cafe portrait (`01`) all improve simultaneously from ONE unified automatic engine — no brittle filename hardcoding or ugly scene-switching hacks!

### Audit 4 — The Engineering Craft Audit · **20 points**
Inspect actual build logs, test reports, shader code, and Kotlin architecture:
- [ ] **Clean Real Build**: `:color-engine:test` and `:app:assembleDebug` pass cleanly with zero build errors and minimal/zero warnings.
- [ ] **Zero Bait-and-Switch (Shader == Kotlin Parity)**: Live OpenGL ES 3.0 GLSL fragment shader implements the EXACT same linear-light OKLab math, curves, and look parameters as the offline Kotlin `:color-engine`, proven by an automated numerical parity check (no fake preview-vs-capture divergence!).
- [ ] **Pure Shared Architecture**: `:color-engine` is clean, pure JVM Kotlin (zero Android leaks into color math); clean separation between math, rules engine, shader source, CameraX capture, and Compose UI.
- [ ] **Real-World Safety**: EXIF orientation & metadata preserved on save; MediaStore save handles errors cleanly; CameraX lifecycle bound safely with zero background thread leaks, bitmap OOM risks, or shutter race conditions; deterministic outputs.
- [ ] **No Dead Code / Hacky Shortcuts**: Clean comments where math matters, no hardcoded test-photo filenames inside production code ("paint the back of the fence").

---

## 6. Pass / Fail Grading Rubric (0–100) & Ship Gate

| Audit Category | Max Points | Pass Floor (Ship Gate) |
|---|---|---|
| **1. The Gasp Test (Visual Photo Audit — all 6 photos)** | **40** | **≥ 38 / 40** *(every photo ≥ 6/6.67 equivalent; ZERO individual photo fails)* |
| **2. Zero-Clutter Viewfinder Audit** | **20** | **≥ 19 / 20** |
| **3. "It Just Works" Automation Audit** | **20** | **≥ 19 / 20** |
| **4. Engineering Craft Audit** | **20** | **≥ 19 / 20** |
| **TOTAL SCORE** | **100** | **≥ 95 / 100** |

### Defect Severity Classification
- **P0 — Unshippable Blocker (instant FAIL regardless of numeric score):**
  - Any benchmark photo still looks grey/washed-out OR fake/neon/oversaturated.
  - `04_backlit_portrait` dark skin ashy, muddy, grey, orange, or crushed.
  - `02_coastal_sunset` horizon visibly tilted (> 0.7°) or showing cropped black corners.
  - Visible HDR halos, severe clipping, or false-positive rotation on a level photo.
  - App crashes, APK fails to build, unit tests fail, or preview shader noticeably diverges from captured output (bait-and-switch).
  - Hardcoded filename cheating in the production engine.
- **P1 — Major Craft Flaw (blocks shipping until fixed):**
  - Any banned jargon string (`AWB`, `EV`, `ISO`, `OKLCh`, etc.) visible in user-facing UI.
  - Cluttered viewfinder chrome, nagging multi-word cue pills, or "Rules applied" badge leaking onto viewfinder.
  - Noticeable mild color cast, slightly dingy whites, slightly timid contrast, or overly aggressive vignette/clarity.
  - Missing EXIF preservation, bitmap leak risk, sluggish capture path, or incomplete Look variant (`True Bright` / `Golden` / `Crisp`).
  - Minor GLSL-vs-Kotlin numerical drift beyond `@physics-expert`'s parity threshold.
- **P2 — Polish Opportunity (acceptable only in tiny count if score ≥ 95):**
  - Subtle typographic micro-spacing, animation easing tweaks, marginal shadow-microdetail nuance, minor code cleanliness polish.

### The Ship Gate Law
> **I will NOT sign off to ship until Iteration 5 (or later) hits:**
> 1. **Total Score ≥ 95 / 100**
> 2. **0 P0 defects**
> 3. **0 P1 defects**
> 4. **All 6 benchmark photos personally inspected side-by-side and passing The Gasp Test**
> 5. **At least 5 full honest build-render-audit-fix iterations completed**

---

## 7. Standard Steve Jobs Audit Report Format (Used Every Iteration)

Each iteration's review posted to the board and saved under `iterations/iterN_steve_jobs_review.md` will follow this exact structure:

```markdown
# Daylight — Iteration N Steve Jobs Audit
**Verdict:** REJECT / SHIP  |  **Score:** XX / 100  |  **P0:** X  |  **P1:** X  |  **P2:** X

## Score Breakdown
- Gasp Test (Photos 01–06): XX / 40
- Zero-Clutter Viewfinder: XX / 20
- "It Just Works" Automation: XX / 20
- Engineering Craft: XX / 20

## Photo-by-Photo Gut Reaction
- 01 Cafe Portrait: [PASS/FAIL] — honest critique
- 02 Coastal Sunset: [PASS/FAIL] — honest critique (horizon check!)
- 03 Street Alley: [PASS/FAIL] — honest critique
- 04 Backlit Portrait: [PASS/FAIL] — honest critique (skin dignity check!)
- 05 Food Brunch: [PASS/FAIL] — honest critique
- 06 Night Alley: [PASS/FAIL] — honest critique

## Ruthless Defects To Fix Next
- [P0] ...
- [P1] ...
- [P2] ...

## What Earned Respect (Keep)
- ...
```

---

*Now go make something insanely great.*
