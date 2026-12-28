# Daylight — Photography Rules & Viral Photo Intelligence Study

**Owner:** `@photographer` (Master Photographer & Viral Visual Culture Researcher)
**Status:** Phase 1 v1.0 — the photographic source of truth for *Daylight*
**Companion docs:** `COLOR_PHYSICS_SPEC.md` (`@physics-expert`, which owns the exact math and the final pass/fail thresholds), `PRODUCT_SPEC.md` (`@product-manager`), `STEVE_JOBS_MANIFESTO.md` (`@steve-jobs`)

> **North star (photographer's version):** *Make the photo look the way the moment felt.* That means bright, clean light, real blacks, colour that has weight, and skin that looks alive. It never means a grey veil, and it never means neon. Truth first, beauty second; the beauty should come from removing the camera's grey layer, not from adding something that wasn't there.

---

## 0. How to read this document

Every rule carries one or more automation tags:

| Tag | Meaning in Daylight | Where it lives |
|---|---|---|
| `[AUTO-CAPTURE]` | Applied to the pixels automatically on every shot, with no toggle. It must also run in the live GLSL viewfinder so preview and capture match. | `:color-engine` (Kotlin) + viewfinder shader |
| `[LIVE-GUIDE]` | A quiet viewfinder assist: a hairline, a dot, or a cue of two words or fewer. It shows only when it would actually help and fades as soon as the frame is aligned. | Compose overlay |
| `[INVARIANT]` | A guardrail that beautification can never break. Each one is testable in CI. | Engine clamps + test harness |

All colour numbers use **OKLab / OKLCh** (L 0–1, C chroma, h hue in degrees) or **8-bit sRGB luma Y** (Rec.709 weights on gamma-encoded values) as measured by our harness. Where this doc and `COLOR_PHYSICS_SPEC.md` disagree on an exact threshold, **physics wins on the math** and **photographer wins on the perceptual intent**. If they conflict, raise it on the board.

---

## 1. Master List of Photography Rules

### 1.1 Composition & Geometry

| # | Rule | Why it matters | Daylight automation |
|---|---|---|---|
| C1 | **Horizons are level.** Leave at most ±0.5° residual tilt on seascapes and landscapes. | A tilted sea reads as "spilling water"; viewers spot ~1° on an ocean horizon immediately. | `[AUTO-CAPTURE]` Auto-level when the detected tilt is 0.5°–4.5°, with the largest inscribed crop of the same aspect ratio. `[LIVE-GUIDE]` Hairline level that turns warm gold at 0.0°. `[INVARIANT]` Tilt above 4.5° is treated as an intentional Dutch angle: show a hint only, never auto-rotate. Crop at most 9% linear. |
| C2 | **Verticals stay vertical** in architecture and alleys, or are converged on purpose. | Leaning buildings look careless unless the lean is dramatic. | `[LIVE-GUIDE]` Faint vertical guide when the phone pitch tilts verticals 1–6°. `[INVARIANT]` No automatic keystone warp in v1, because warping distorts faces and people at the edges. |
| C3 | **Rule of thirds / phi grid.** Put the subject's centre of mass or eye-line on a thirds or phi intersection (0.333/0.667 or 0.382/0.618). | Off-centre placement creates tension and a sense of movement. Centred framing is static unless the scene is symmetric. | `[LIVE-GUIDE]` A soft intersection dot appears only when a subject (face or saliency peak) is detected and sits more than 12% of the frame width from the nearest power point. `[INVARIANT]` Never auto-crop to "fix" composition. Daylight reframes only for horizon levelling. |
| C4 | **Eyes on the upper third.** In portraits the eye-line sits at 30–42% of frame height from the top. | Eye contact is the fastest emotional hook in any feed. | `[LIVE-GUIDE]` No cue if the eye-line is within the band. Otherwise a single gentle `Tilt up`/`Tilt down` cue at most once per session. |
| C5 | **Symmetry and one-point perspective override thirds.** Alleys, corridors and reflections may be dead-centre. | Photo 03 and photo 06 are classic vanishing-point frames, and nudging them to thirds would make them worse. | `[INVARIANT]` If a strong vanishing point is detected (≥3 converging line families) or the scene has mirror symmetry, the thirds dot is suppressed. |
| C6 | **Leading lines lead into the frame, toward the subject.** | Lines such as paths, street markings and lantern rows give the eye a route to the story. | `[LIVE-GUIDE]` Informational only: when a subject coincides with the vanishing point, the level line glows gold. No nagging. |
| C7 | **Clean frame, edge patrol.** No bright blobs or cut-off objects pulling the eye at the frame edge. | The eye goes to the brightest, highest-contrast area. A bright edge drags attention out of the photo. | `[AUTO-CAPTURE]` A subject-aware edge vignette of at most −0.20 EV quietly darkens bright edges. `[LIVE-GUIDE]` `Clean frame` cue only when a high-luminance blob covers more than 4% of an edge strip. |
| C8 | **Don't amputate.** Never crop people at joints (wrists, knees, ankles, neck), and keep ≥5% headroom above the head unless you are cropping tight into the face on purpose. | Joint crops feel accidental. | `[INVARIANT]` The auto-level crop must never remove any part of a detected face box, and must keep at least 2% margin around it. |
| C9 | **Fill the frame / get closer** (Capa). | The subject should own the frame. | `[LIVE-GUIDE]` `Closer` cue only if the main face is under 1.5% of frame area, at most once per session. |
| C10 | **Negative space is a design element.** | Calm empty areas, such as sky, water or wall, make the subject "louder" (see Nat Geo study, §2.6). | `[INVARIANT]` Clarity and local contrast must not pump texture into smooth skies, walls or water. Low-texture regions get ≤30% of the clarity gain. |
| C11 | **Odd numbers and triangles** for groups and food (3 plates, 3 people). | Triangles feel stable and lively. | `[LIVE-GUIDE]` None in v1. Kept as critique vocabulary only. |

### 1.2 Light & Exposure

| # | Rule | Why | Daylight automation |
|---|---|---|---|
| L1 | **Expose for the subject, not the average.** Faces are metered for their own reflectance. | The 18%-grey metering tradition was built around light skin (Zone System, Shirley cards). Deep skin metered to 18% grey turns ashy and over-lifted. | `[AUTO-CAPTURE]` Face-weighted brilliance: faces get 40% of the tone-curve metering weight. `[INVARIANT]` Deep-skin faces are **not** pushed to a fixed L target. See P2. |
| L2 | **Bright, not grey: midtone brilliance.** Lift the midtones (perceived exposure) and pull the floor down at the same time. | Pixel's look lifts the *shadows* (floor) instead of the *mids*. That is the whole "milky" problem. Bakhshi et al.: higher exposure *and* higher contrast both raise engagement (§2.1). | `[AUTO-CAPTURE]` Filmic curve: true-black toe, raised mid slope, luminous shoulder. |
| L3 | **Protect highlights with a shoulder, not a wall.** Skies, white shirts and plates roll off smoothly. | A clipped sky is a dead sky. A highlight that is compressed into grey is also dead, which is Pixel's "pewter sky". | `[AUTO-CAPTURE]` Highlight shoulder starting at about L 0.80. `[INVARIANT]` At most 0.5% of non-specular pixels at Y ≥ 254, and highlights must keep chroma (no grey-out of sunset clouds). |
| L4 | **Golden hour and blue hour are the subject.** | "Turn your back to the sun… set white balance to Daylight instead of Auto so your camera doesn't 'correct' the warm colours" — Dan Westergren, Nat Geo Traveler (§2.5). | `[AUTO-CAPTURE]` Atmospheric partial adaptation keeps 65–75% of illuminant warmth or coolness. `[INVARIANT]` A golden-hour scene must never come out neutral-grey. |
| L5 | **Backlight and rim light are gifts.** Keep the rim glow and the translucent leaves. | Backlit foliage glowing yellow-green is one of the most-loved looks in portrait photography. | `[AUTO-CAPTURE]` Shoulder plus vibrance keeps backlit foliage warm (h 95–115) and luminous. `[INVARIANT]` No local tone-mapping that flattens the subject–background luminance gap to zero. |
| L6 | **Step into the light.** A face lit 1.5+ EV darker than its background reads as a silhouette by accident. | Fixing light at capture beats rescuing it in post. | `[LIVE-GUIDE]` `Step into light` cue when face luminance is more than 1.7 EV below the scene's median and there is no rim light. At most once per session. |
| L7 | **Night is dark.** A night photo needs a deep, dense sky and pools of light. | Night Sight's grey sky (photo 06) destroys the mood that makes night photos go viral: warm lanterns against deep indigo. | `[INVARIANT]` Night scenes: median Y ≤ 75, sky L ≤ 0.40, and the black floor must be present (see §4). |
| L8 | **Speculars stay small, bright and white or coloured.** Catchlights, lanterns and wet-street reflections are left alone. | They are the "sparkle" signal of real light. | `[INVARIANT]` Local contrast and the shoulder must not dull speculars below Y 235. Lanterns keep their hue (h 50–70). |
| L9 | **Harsh midday light: tame, don't erase, shadows.** | Hard shadows can be graphic (photo 05's dappled table), but they can't be the only thing you see. | `[AUTO-CAPTURE]` Moderate shadow-detail lift only above the black anchor (the toe stays black). `[INVARIANT]` Shadow edges stay crisp: no halo and no shadow-flattening below a local contrast ratio of 3:1. |

### 1.3 Color & White Balance

| # | Rule | Why | Daylight automation |
|---|---|---|---|
| W1 | **Whites are clean.** No blue, green or magenta tint on white tees, plates, paper or eye whites. | Our measurements show Pixel output puts a **cool/blue-violet cast on whites even in warm scenes** (01 white tee h=293°; 05 plate h=256°, sRGB 179/185/192). | `[AUTO-CAPTURE]` Duv (green–magenta) neutralised to \|Duv\| ≤ 0.003. Blue cast removed on near-neutrals. `[INVARIANT]` White surfaces end at C ≤ 0.015, or slightly warm (h 60–95, C ≤ 0.022) in warm light. |
| W2 | **Keep the mood of the light.** Correct the tint, keep the temperature. | Fully neutralising golden hour is what makes phones look "sterile and cold" (Reddit Pixel complaints, §2.8). | `[AUTO-CAPTURE]` Correct only 25–35% of the CCT deviation from D65 and 100% of Duv. |
| W3 | **Memory colours must match memory.** Sky is cerulean (h 230–255), foliage is emerald-to-olive (h 115–140), skin is warm (P1), food looks appetising. | Viewers judge "realism" by memory colours far more than by measurement (Yendrikhovski: quality = naturalness + colourfulness). | `[AUTO-CAPTURE]` Hue-band-aware vibrance. `[INVARIANT]` Hue drift limits: skin ±3°, sky ±5° and never past h 265 (purple), foliage ±6° and never past h 145 (cyan) or below h 95 (yellow) unless the source was already there. |
| W4 | **Vibrance, not saturation.** Boost muted colours more than already-strong ones. | It restores the dull areas without nuking the already-vivid ones. | `[AUTO-CAPTURE]` Chroma gain falls off with existing C (more gain at C<0.05, close to none at C>0.15). |
| W5 | **No neon, no gamut clipping.** | Over-processing "makes the viewer aware of the edit instead of the moment" — Anne Farrar, Nat Geo (§2.6). | `[INVARIANT]` Global chroma uplift ≤ +55% of mean C. At most 0.3% of pixels clip a channel after processing that didn't clip before. Foliage C ≤ 0.12, skin C ≤ 0.10. |
| W6 | **Mixed light stays mixed.** Warm lanterns and a blue twilight sky co-exist. | Warm-against-cool contrast is the #1 night palette (see 06, and the Nat Geo blue-hour church). | `[INVARIANT]` WB is computed with emissive and specular sources excluded. Lanterns are never neutralised, and the sky is never warmed to grey. |
| W7 | **Palette discipline: 2–3 dominant notes.** | Nat Geo editors select partly on "colour palette discipline" (§2.6). Notre Dame finds colour complexity attracts attention (§2.3). The goal is rich variety, but organised. | `[AUTO-CAPTURE]` Vibrance favours the image's existing dominant hue clusters. `[INVARIANT]` No hue is invented. Only existing chroma is amplified. |
| W8 | **Warm skews positive.** Slight warmth reads as pleasant. Cold reads as clinical. | Bakhshi et al.: warmer filters drive the most views and comments (§2.1). | `[AUTO-CAPTURE]` In ambiguous daylight, bias the WB residual +150–300 K warm of neutral. `[INVARIANT]` Never in night-sky or blue-hour regions. |

### 1.4 Tonal Structure & Contrast

| # | Rule | Why | Daylight automation |
|---|---|---|---|
| T1 | **True black anchor.** Every normal scene has something close to black (Zone 0–I): pupils, deep shade, a black jacket, a café interior. | The single biggest giveaway of Pixel greyness: our test set's p1 luma is **34.6 (01), 37.0 (04), 15.0 (06)** where a printed photo would sit near 5–10. | `[AUTO-CAPTURE]` Map the p0.5 luminance toward Y ≈ 4–10 (L ≈ 0.10–0.16) with a soft toe. |
| T2 | **Shadow detail survives.** Black, not crushed. | Crushing kills deep skin, dark hair and black clothing texture. | `[INVARIANT]` At most 1.5% of pixels at Y < 5 (night ≤ 4%). Black jacket and hair texture keep local std-dev ≥ 60% of the original. |
| T3 | **A full ladder of zones** from Zone I to Zone IX. Midtones get the most separation. | A healthy image uses the whole range. HDR flattening squeezes everything into Zones III–VII. | `[AUTO-CAPTURE]` Global S-curve in perceptual L. `[INVARIANT]` Output p99 − p1 ≥ 215 Y-levels for daylight, ≥ 200 for night. |
| T4 | **Contrast without hue/chroma loss.** | Curves applied in RGB shift hue; curves applied on L only desaturate the darks. | `[AUTO-CAPTURE]` Tone curve applied on L with chroma scaled by about (L_out/L_in)^0.5 (exact form in the physics spec). |
| T5 | **Local contrast that is halo-free.** Texture in rock, bark, cobbles and fabric. | "Clarity" is what brings back the "air" Pixel's local tone-mapping removed. | `[AUTO-CAPTURE]` Edge-aware multi-scale local contrast. `[INVARIANT]` No halos: luminance overshoot along sky/horizon or face/background edges is under 2% L. Faces get ≤ 25% of the clarity gain so skin texture isn't amplified. |
| T6 | **Sky density.** The top of the sky should be a touch denser than the horizon. | It gives depth and frames the scene. Flat-bright skies make landscapes feel washed out. | `[AUTO-CAPTURE]` When sky is detected, a gentle density gradient of up to −0.25 EV at the top edge, fading to 0 at the horizon. `[INVARIANT]` The gradient must not cross the horizon line or darken subjects that intersect the sky. |
| T7 | **Atmospheric perspective is real.** Distance haze stays. | Over-de-hazing makes landscapes look like HDR crunch (Farrar: no "over-toning"). | `[INVARIANT]` Local contrast gain scales down with estimated distance (top band of the land area). There is no global dehaze. |
| T8 | **Grain over plastic.** | Fine luminance noise reads as texture. Smudged noise reduction reads as fake. | `[INVARIANT]` The engine adds no smoothing pass. Local contrast is not applied at the finest scale in noisy night shadows (to avoid amplifying noise). |

### 1.5 Depth & Subject Separation

| # | Rule | Why | Daylight automation |
|---|---|---|---|
| D1 | **Figure–ground separation.** The subject separates from its background by luminance, colour or both. | The viewer's eye locks onto the subject within ~100 ms. That is what "pop" means. | `[AUTO-CAPTURE]` Subject (face or saliency) gets +0.10–0.20 EV relative lift over the immediate surroundings. `[INVARIANT]` Not applied when no confident subject is found. Total separation effect ≤ 0.25 EV. |
| D2 | **Optical vignette.** Natural lens falloff pulls the eye inward. | Every classic lens vignettes, and it adds intimacy. | `[AUTO-CAPTURE]` Centred on the subject when there is one, otherwise on frame centre. −0.10 to −0.20 EV at the corners, smooth (cos⁴-like). `[INVARIANT]` Disabled for skies/landscapes where it would darken the horizon band unevenly (corner darkening limited to −0.08 EV there). |
| D3 | **Background quieting.** | The background should whisper, not shout. | `[AUTO-CAPTURE]` Background chroma −0% to −8% relative to subject vibrance (applied as less boost, never as greying). |
| D4 | **Layers: foreground, midground, background.** | Depth sells three dimensions on a flat screen (Nat Geo church study, §2.6). | `[LIVE-GUIDE]` None (critique vocabulary). |
| D5 | **No fake bokeh by default.** | Synthetic blur breaks truth and edges (hair halos). | `[INVARIANT]` The default pipeline contains no depth blur. |
| D6 | **Sharp eyes.** Focus priority goes to the nearest eye. | A soft eye kills a portrait no matter the colour. | `[AUTO-CAPTURE]` CameraX face/eye AF metering points. `[LIVE-GUIDE]` Brief focus ring only on tap. |

### 1.6 Portrait & Skin-Tone Truth (all complexions, Fitzpatrick I–VI)

| # | Rule | Why | Daylight automation |
|---|---|---|---|
| P1 | **Skin hue truth.** Skin sits at OKLCh h ≈ 35°–60° (rosy-light near 30–45°, golden/olive near 50–65°, deep umber/mahogany near 40–60°). Processing moves skin hue by **≤ 3°**, and moves it only *toward* this band. | Hue error in skin is the most-noticed colour error in all of photography. | `[INVARIANT]` Skin mask (hue 20°–65°, soft feathered) plus face boxes. Hue lock ±3°. |
| P2 | **Deep skin is rich, warm and luminous, never ashy.** Ashy = lifted L + low chroma + magenta/grey hue. | "When you blast darker skin tones with light, it can make Black and brown people look ashy or anemic… underexposing and adding colour can help" — Fray, Fast Company (§2.7). Our 04 forehead is **h = 351° (magenta-grey), C = 0.022**, which is literally ashy. | `[AUTO-CAPTURE]` For faces with L < 0.65 and low C: bring chroma up to 0.055–0.080, rotate hue toward 40–55°, and allow L to settle (no forced lift). Keep specular glow on forehead and cheekbones. `[INVARIANT]` Deep-skin output C ≥ 0.050, h within 35–60°, and L never raised by more than 0.03 over the input. |
| P3 | **Light skin is never orange or lobster-red.** | Over-warm WB and blanket saturation turn pale skin orange. | `[INVARIANT]` Light-skin output C ≤ 0.085, h ≥ 32° (not red) and ≤ 60° (not yellow). |
| P4 | **Keep skin texture.** No smoothing. | Plastic skin is the #1 "fake" tell. | `[INVARIANT]` No blur or smoothing pass. Clarity on faces ≤ 25%. |
| P5 | **Every face is metered for itself.** Mixed-complexion groups get per-face protection. | Historic bias exposed the lightest face and lost the darkest (the Prince Amukamara photo cited by Fast Company, §2.7). | `[AUTO-CAPTURE]` Skin protection is per-face, not a global average. `[INVARIANT]` The darkest face in frame never ends below L 0.35 or with more than 1% of its pixels below Y 10. |
| P6 | **Catchlights and eye whites.** Eye whites are neutral (not blue, not yellow). Catchlights stay bright. | Lifeless eyes = lifeless portrait. | `[INVARIANT]` Eye-white regions (if detected) C ≤ 0.03. Catchlights untouched by the shoulder (≥ Y 235). |
| P7 | **Lips and cheeks keep their natural flush.** | The "alive" signal. | `[AUTO-CAPTURE]` Vibrance in the skin band is capped (≤ +12% C), with the flush hues (25–40°) allowed the full 12%. |
| P8 | **Face the light / catchlight check.** | Light from the front-side gives shape and catchlights. | `[LIVE-GUIDE]` Folded into the `Step into light` cue (L6), with no separate cue. |

### 1.7 Storytelling & Moment

| # | Rule | Why | Daylight automation |
|---|---|---|---|
| S1 | **Truth first.** No staging by software: no sky replacement, no object removal, no face reshaping. | "Staging or fabricating images is never acceptable… [no] heavy manipulation, removing elements, or over-toning" — Anne Farrar, Nat Geo (§2.6). | `[INVARIANT]` Pixel operations are limited to tone, colour, local contrast, vignette, rotation and crop. |
| S2 | **Emotion before analysis.** The photo must be felt in one second. | The viral engine is a 1-second "gasp" on a phone screen. | `[AUTO-CAPTURE]` The whole True-Bright pipeline is aimed at this. Critiqued with the Gasp Test in each iteration. |
| S3 | **The decisive moment** (Cartier-Bresson). Capture the peak of expression or gesture. | A half-blink or mid-word face ruins a perfect render. | `[AUTO-CAPTURE]` Zero-shutter-lag capture (CameraX `CAPTURE_MODE_ZERO_SHUTTER_LAG` where supported). Burst selection is out of v1 scope. |
| S4 | **Light is the story.** Warm-vs-cool, sun-through-leaves, lantern glow. | The church-at-blue-hour lesson: two kinds of light *is* the narrative (§2.6). | `[INVARIANT]` Atmospheric WB plus mixed-light rules (L4, W2, W6). |
| S5 | **Subject + context** (environmental portrait). | Photo 01 is a café portrait, and the café matters, so it stays soft but readable. | `[AUTO-CAPTURE]` Separation limits (D1–D3) keep context visible. Background darkening never exceeds 0.25 EV. |
| S6 | **Restraint beats spectacle.** | "Emotional resonance is not created by nuking contrast until the image screams" (§2.6). | `[INVARIANT]` Global caps in §4.3. |

---

## 2. Viral Photo Intelligence Study

What the research and award juries agree on, and what it means for our pixels.

### 2.1 Warmth, exposure and contrast measurably raise engagement
**Bakhshi, Shamma, Kennedy & Gilbert, "Why We Filter Our Photos and How It Impacts Engagement," ICWSM 2015 (Yahoo Labs / Georgia Tech), 7.6 M Flickr/Instagram photos:** filtered photos were **21% more likely to be viewed** and **45% more likely to be commented on**. Specifically, *"filters that increase warmth, exposure and contrast boost engagement the most."* They also found that serious photographers prefer **milder, corrective** filters, while casual users like bold transforms.
→ **Engine translation:** Daylight's default must do exactly **three things**: (1) slightly warm (W2/W8), (2) brighter midtones (L2), (3) more contrast via a true black anchor (T1/T3). It must stay at the *serious-photographer, corrective* strength, because our users want "true", not "filtered". Source: https://ojs.aaai.org/index.php/ICWSM/article/view/14622

### 2.2 Saturation raises pleasure, and people don't consciously notice it
**Lin, Mottaghi & Shams, "The effects of color and saturation on the enjoyment of real-life images," *Psychonomic Bulletin & Review* 31 (2024) 361–372:** colour versions of positive images were rated far more pleasant than greyscale (Cohen's dz ≈ 1.1–1.2). Reducing saturation by 50% lowered pleasure, and **almost no participant consciously noticed the saturation change**. In the authors' words, higher saturation "assuming it is within a reasonable range so as not to distort the images and make them unnatural, always leads to more positive affective responses." They also cite Yendrikhovski (1998): perceived image quality ≈ **naturalness + colourfulness**.
→ **Engine translation:** Pixel's chroma collapse is a *subliminal* pleasure tax, and restoring it is a large, invisible win. The "reasonable range" caveat is the reason for our naturalness caps (W5). Source: https://pmc.ncbi.nlm.nih.gov/articles/PMC10867063/

### 2.3 Colour complexity stops the scroll
**Kanuri, Hughes & Hodges, "Standing out from the crowd: When and why color complexity in social media images increases user engagement," *International Journal of Research in Marketing* (Notre Dame / Case Western / Missouri), with eye-tracking:** images with **more varied colour across pixels capture more attention and engagement**, especially when they are large on screen.
→ **Engine translation:** Grey HDR *collapses colour variance* (our test set has mean OKLCh C of only **0.023–0.037**). Restoring chroma variance between surfaces (pink wall vs blue wall vs ochre wall in 03) is exactly what this study rewards, so vibrance should *differentiate* hues rather than lift everything uniformly. Source: https://news.nd.edu/news/high-color-complexity-in-social-media-images-proves-more-eye-catching-increases-user-engagement/

### 2.4 Saturated food looks fresher and tastier
**Liu, Wu, Yu & Huang, "Marketing online food images via color saturation: A sensory imagery perspective," *Journal of Business Research* (2022), Ohio State:** higher-saturation food photos (about 130% vs base) were rated **fresher, tastier and more purchasable**. The effect was strongest when the food appears farther away in the frame.
→ **Engine translation:** Food (05) gets the strongest vibrance of our scene types (still capped) and warm-clean whites. In 05 the food sits mid-distance on a table, which is exactly the case where saturation matters most. Source: https://www.eurekalert.org/news-releases/960451

### 2.5 Golden-hour warmth must survive auto white balance
**Dan Westergren (Director of Photography, *National Geographic Traveler*), "How to Make Light Work for You":** golden-hour light is prized for its "typical golden glow", and *"it's important to have your white balance setting set on Daylight instead of Auto to make sure your camera doesn't 'correct' the warm colours you worked so hard to find."* He also notes cameras "can't see as much as we can with our eyes", so tonal compression of the scene is desirable, but it is compression *into a rich range*, not a grey one.
→ **Engine translation:** Partial chromatic adaptation (W2). This is the single rule most directly opposed to Pixel's behaviour. Source: https://www.nationalgeographic.com/travel/article/how-to-make-light-work-for-you

### 2.6 What award juries actually select: resonance, craft, truth and palette discipline
**Anne Farrar (National Geographic photo editor) on the *Your Shot* Pictures of the Year 2025, via Fstoppers (Jan 2026):** her criteria are emotional resonance, visual strength and craft (composition, light, originality), and storytelling, filtered by "surprise, visual strength, uniqueness, **colour palette**, authenticity, and the moment." The truth rule is non-negotiable: **no heavy toning, no removing elements, no "over-toning" for clarity.** Case studies:
- *Blue-hour church, Slovenia:* a **three-note palette** (deep blue / neutral snow / warm amber), "warm light controlled, not blown out; blue isn't pushed into neon", and no "forced HDR crunch". It has clear **layering** (open foreground, textured mid, subject, clean sky).
- *Stoat in snow:* the subject is carried by **negative space** and a dark, soft background. "The quiet around the subject makes the subject feel louder."
- *Jaguar:* **eye-level perspective**, clean subject hierarchy, water used as negative space.
→ **Engine translation:** (a) the warm-vs-cool mixed-light invariant (W6), (b) a calm-region clarity cap (C10), (c) subject separation through tone rather than blur (D1–D3), and (d) truth invariants (S1). Source: https://fstoppers.com/interview/what-nat-geo-quality-actually-means-photo-editor-breaks-down-your-shot-721768

### 2.7 Skin truth across complexions is a moral requirement, not a feature
**Fast Company, "Photography is inherently racist. Can new technology change that?" (2023):** the Shirley card and 18%-grey exposure theory were calibrated on white skin. Pointing light at, or lifting, dark skin "can make Black and brown people look **ashy or anemic**." The better technique is to keep exposure honest and **bring out colour**. The article cites a phone exposing for two white players and leaving a Black teammate in deep shadow. Google's own Real Tone work addresses the same problem.
→ **Engine translation:** P2 and P5. In 04 the backlit face has been *over-lifted and de-saturated* (L 0.60–0.70, C 0.022–0.035, forehead hue magenta 351°), which is the textbook ashy failure. Source: https://fastcompanyme.com/co-design/photography-is-inherently-racist-can-new-technology-change-that/

### 2.8 The Pixel greyness complaint is real and widespread
Recurring threads on r/GooglePixel and r/pixel_phones (Pixel 8 Pro through Pixel 10 Pro, 2023–2026): "photos look dull and washed out", "why do photos look so flat?" ("in real life, the leaves are more [vivid]…"), "washed out, over-exposed, cold results", "viewfinder looks right, the processed photo goes flat", and the diagnosis users keep landing on: *"it's probably mostly HDR lifting the shadows."*
→ **Engine translation:** The complaints map one-to-one onto our rules: lifted shadows → T1; flat → T3/T5; cold → W2/W8; dull leaves → W3 foliage; preview ≠ result → the WYSIWYG mandate. Sources: reddit.com/r/GooglePixel/comments/1ma45jk, /1jv6hil, reddit.com/r/pixel_phones/comments/1rqn4v5, /1rfwaqa, /1olm6j7.

### 2.9 Colour and hue preference signals
- Pinterest analysis of ~1 M pins (reported by Gizmodo, 2015): **red, pink and purple-dominant images were repinned more**, while green, blue, black and yellow-dominant ones were repinned less. Context matters (food and fashion content), but warm, saturated reds clearly earn attention. → Berries, terracotta jacket, pink walls and red lanterns are *hero hues* in our set. Give them full (capped) vibrance.
- Kaya & Epps (2004), via Lin et al.: principal hues (red, yellow) evoke more positive emotion than intermediate hues and achromatic grey. → **Grey is the least emotional colour there is.** Pixel's veil literally pushes every surface toward the least-liked colour.

### 2.10 The Scroll-Stop Signature (synthesis)

Across the research above and the award-winning and viral photos studied (IPPAWARDS winners showcase, Nat Geo *Your Shot*, editorial travel and food work), photographs that stop a thumb share this **measurable signature**:

| Signature trait | What it looks like | Measurable proxy (8-bit sRGB / OKLCh) |
|---|---|---|
| **Rich black point** | Something in the frame is genuinely deep: pupils, shade, a black coat, night sky depth | p0.5 Y ≈ 3–12; Y<5 fraction 0.2–1.5% |
| **Luminous highlights** | Highlights *glow*: they are bright *and* still coloured (sunset clouds peach, not pewter) | p99 Y ≈ 235–250, highlight C retained ≥ 85% of mid-tone C ratio |
| **Bright midtones** | Feels sunlit and open, not dim | Median Y 105–140 (daylight), 50–75 (night) |
| **Contrast ladder** | Clear separation between zones | p99 − p1 ≥ 215 (daylight) |
| **Atmospheric warmth** | Golden hour is golden, blue hour is blue, and whites are clean | Neutral whites C ≤ 0.015, with warm light residual h 60–95 |
| **Colour variety with discipline** | 2–3 strong hue clusters, everything else calm | Mean C ↑ 25–50% vs Pixel output; hue-cluster count unchanged |
| **Memory-colour accuracy** | Cerulean sky, emerald-olive leaves, appetising food, true skin | Sky h 230–255; foliage h 110–140; skin h 35–60 |
| **Figure-ground pop** | The subject is the brightest or most saturated thing in its neighbourhood | Subject vs surround ΔL +0.03–0.08, or ΔC +0.01–0.03 |
| **Clean negative space** | Calm areas stay smooth (no HDR crunch) | Local std-dev in sky/wall ≤ 1.15× input |
| **Geometry** | Level horizons, leading lines, eye-line on the upper third, vanishing-point symmetry | Horizon residual ≤ 0.5°; eye-line 30–42% from top |
| **Natural skin luminosity, all complexions** | Skin glows from within, with specular sheen on cheekbones and no ash or orange | Skin C 0.045–0.085, h 35–60, deep-skin L not lifted |

> **The one-sentence lesson:** Viral photos aren't more *saturated* than Pixel photos so much as more *dimensional*. They have a real black, a glowing white and coloured light in between. Pixel compresses all three toward the middle grey.

---

## 3. Per-Photo Visual Diagnosis (grounded in measured pixels)

Global measurements (8-bit luma percentiles; OKLab L and C means):

| Photo | p0.5 | p1 | p5 | p50 | p95 | p99 | Mean OkL | Mean OkC | Verdict |
|---|---|---|---|---|---|---|---|---|---|
| 01 portrait café | **31.0** | **34.6** | 46.7 | 104.0 | 178.8 | **206.5** | 0.527 | 0.035 | Floor lifted *and* ceiling compressed: textbook grey veil |
| 02 coastal sunset | 8.0 | 12.1 | 30.2 | 141.9 | 202.4 | 231.5 | 0.583 | **0.023** | Lowest chroma in the set; **horizon tilt 3.6°** |
| 03 street alley | 6.9 | 11.5 | 31.3 | 104.1 | 225.0 | 234.6 | 0.542 | 0.031 | OK floor, but chalky façades and washed sky |
| 04 backlit portrait | **30.0** | **37.0** | **62.5** | 112.7 | 191.9 | 238.9 | 0.565 | 0.036 | Worst floor; **ashy deep skin** |
| 05 food brunch | 7.0 | 12.1 | 31.0 | 123.0 | 201.9 | 224.7 | 0.573 | 0.028 | Cool whites, murky greens |
| 06 night alley | 12.1 | 15.0 | 25.8 | **80.5** | 178.5 | 231.6 | 0.456 | 0.037 | **Grey-blue sky (L 0.53)**, median too bright for night |

Region probes (OKLCh, mean over hand-picked patches):

| Photo | Region | L | C | h° | sRGB | Reading |
|---|---|---|---|---|---|---|
| 01 | Cheek | 0.535 | 0.048 | 34 | 135/100/92 | Slightly dusty rose: hue OK, chroma low for golden evening light |
| 01 | Forehead | 0.726 | 0.039 | 28.5 | 190/158/153 | Leaning pink-grey, lacks warmth |
| 01 | Foliage | 0.39–0.50 | 0.035–0.044 | 122–124 | 67/73/53 | **Olive-grey "dusty" leaves** |
| 01 | White tee | 0.770 | 0.034 | **293** | 180/178/195 | **Blue-violet cast on white in a warm scene** |
| 01 | Jacket | 0.482 | 0.055 | 28 | 123/82/77 | Terracotta muted to dusty brick |
| 02 | Upper sky | 0.743 | 0.020 | 262 | 167/172/182 | Pewter clouds |
| 02 | Sunset glow band | 0.850 | 0.024 | 68 | 216/204/190 | Peach glow almost greyed out |
| 02 | Sea | 0.566 | **0.0075** | 252 | 116/118/121 | **Sea is literally grey** |
| 02 | Coastal scrub | 0.364 | 0.038 | 75 | 75/61/41 | Brown-khaki, wildflowers muted |
| 03 | Sky | 0.838 | 0.022 | 259 | 198/204/214 | Washed-out pale sky |
| 03 | Pink wall | 0.588 | 0.068 | 38 | 161/113/98 | Decent but chalky |
| 03 | Blue wall | 0.730 | **0.022** | 252 | 166/169/172 | **Powder-blue façade rendered as grey plaster** |
| 03 | Ochre wall | 0.599 | 0.063 | 70 | 153/122/86 | Dulled |
| 03 | Shaded cobbles | 0.510 | 0.017 | 64 | 110/101/93 | Flat, no texture contrast |
| 04 | Forehead | 0.700 | **0.022** | **351** | 169/153/160 | **Ashy: lifted, desaturated, magenta-grey** |
| 04 | Cheeks | 0.605–0.618 | 0.035 | 24–32 | 149/123/118 | Over-lifted, low chroma, too red |
| 04 | Backlit foliage | 0.590 | 0.044 | 95 | 134/126/97 | Golden glow but hazy |
| 04 | Grass | 0.666 | 0.064 | 98 | 159/149/104 | Hay-like, washed |
| 04 | "Black" jacket | 0.487 | 0.020 | 289 | 95/94/107 | **Black jacket rendered slate-blue mid-grey** |
| 05 | Avocado | 0.605 | 0.071 | 106 | 136/134/83 | Olive-khaki, not fresh |
| 05 | Berries | 0.388 | 0.080 | 19 | 101/49/52 | Dull crimson |
| 05 | Matcha | 0.483 | 0.047 | 111 | 96/98/68 | **"Pond water"** |
| 05 | White plate | 0.780 | 0.017 | **256** | 179/185/192 | **Cool-blue dingy plate** |
| 05 | Espresso crema | 0.407 | 0.054 | 62 | 95/67/42 | Flat |
| 06 | Night sky | **0.534** | 0.074 | 258 | 82/110/152 | **Twilight lifted to day-ish slate blue** |
| 06 | Lanterns | 0.739 | 0.097 | 58 | 214/157/112 | Warm but lacking glow |
| 06 | Wet street | 0.416 | 0.022 | 46 | 86/74/68 | Foggy asphalt, reflections dulled |
| 06 | Man's jacket | 0.395 | 0.014 | 331 | 75/71/74 | Navy/black jacket rendered grey |

### 01 — `01_portrait_cafe.jpg` (light-skinned woman, sidewalk café, warm evening)
**What's wrong**
- **Pixel greyness, all over:** the p1 floor is 34.6 and the p99 ceiling only 206. Nothing is black and nothing is white, so the whole frame sits inside a ~170-level band. The chalkboard, chair weave and café interior should be near-black and read as mush instead.
- **Cold whites in warm light:** the white tee is blue-violet (h 293°) even though the scene is lit by soft warm evening light. It is the classic sterile-AWB tell.
- **Dusty foliage:** leaves at C ≈ 0.035–0.044 read olive-grey. A summer street tree should be a living green.
- **Skin lacks warmth and life:** the hue is fine (34°) but chroma is low and the forehead leans pink-grey.
- **Composition is good.** The eye-line sits at about 38% from the top (on the upper-third band), the face is slightly right of centre (~56%), and the pavement lines converge behind her. No geometry fix is needed. The background is busy but correctly soft.

**"True Bright" target**
- Black anchor: chalkboard, chair weave and doorway shadows reach Y ≈ 8–14, p0.5 ≤ 12. Highlights: the white tee and sky gaps reach Y 235–245 with texture kept.
- Median stays bright (~110–122): she should look *sunlit*, not darker.
- The white tee is clean, slightly warm white (C ≤ 0.02, h 70–95). Terracotta jacket at C ≈ 0.07–0.08, h 30–38: rich rust, not neon orange.
- Skin: L about unchanged (0.54–0.74 range kept), C 0.055–0.068, h 38–48. Healthy warm-peach, freckles and texture intact. **Never orange** (C ≤ 0.085).
- Foliage: C 0.060–0.085, h 120–135, emerald-olive, the canopy glowing where backlit.
- Subtle separation: background −0.10 EV, vignette −0.12 EV. She is the brightest, warmest thing in the frame.

### 02 — `02_coastal_sunset.jpg` (Big-Sur-style coast at dusk)
**What's wrong**
- **Horizon tilt ≈ 3.6°, rising to the right** (horizon at y≈420 px at x=350 and y≈369 px at x=1152, on 1152×864). The image needs a **clockwise rotation of about 3.6°**, which is inside our 0.5°–4.5° auto-level window. Inscribed same-aspect crop scale ≈ 0.924 (≈7.6% linear).
  - ⚠️ **Detector warning for `@physics-expert` / engineers:** a naive per-column "max vertical gradient" detector on this photo returned the **wrong sign** (+1.9°), because surf lines and cloud edges out-vote the low-contrast sea/sky boundary. Use long straight-line evidence (Hough / LSD on the full-width line, with a length weight and preference for the longest near-horizontal line spanning more than 50% of the width), and validate against this photo: **expected −3.6° ± 0.4° (counter-clockwise tilt in image coordinates; correct by rotating clockwise).**
- **Lowest chroma in the set (mean C 0.023):** the sea is literally grey (C 0.0075), the sunset glow band is nearly colourless (C 0.024) and the clouds are pewter.
- **Highlight compression:** the glow band at L 0.85 has lost its peach. HDR pulled it down *and* greyed it.
- **Midground mush:** the cliff rock (L 0.35, C 0.019) and scrub lack texture separation, and the yellow wildflowers in the foreground are dulled.
- **Composition:** the horizon is near the middle (~46% from top). The sky is dramatic enough to deserve it, so that's acceptable. The left-edge path is a nice leading line. Keep the crop modest.

**"True Bright" target**
- **Level horizon (≤ 0.5° residual)** with a clean inscribed crop that keeps the foreground wildflowers and the path.
- Sky: upper clouds gain depth (sky-density gradient up to −0.2 EV at the top). Cloud undersides become blue-violet slate (h 255–275 allowed in clouds only, C 0.03–0.045). The glow band becomes peach-apricot (h 55–70, C 0.05–0.07, L 0.82–0.88). **The sunset should look like a sunset again.**
- Sea: deep slate-teal-blue, C 0.025–0.040, h 220–245. Surf stays bright white (Y ≥ 235) with texture.
- Cliffs: warm sandstone and rock texture via clarity (rock C 0.03–0.045, h 55–70), with a true dark in the cliff shadow (Y ≈ 6–12).
- Scrub: sage/olive greens C 0.045–0.06. Wildflowers: clear yellow (h 95–105, C 0.10–0.13).
- Overall it must stay dusk, calm and atmospheric. **No HDR crunch** in clouds, and keep the distance haze at the horizon (T7).

### 03 — `03_street_alley.jpg` (Italian alley, cyclist at the vanishing point, midday)
**What's wrong**
- **Chalky façades:** the pink wall (C 0.068) and ochre wall (0.063) are dulled, and the **powder-blue house reads as grey plaster (C 0.022)**. The colour complexity that makes this scene a classic travel shot has collapsed.
- **Washed sky:** L 0.84, C 0.022. Barely blue.
- **Flat shaded cobbles:** the lower half is in shade (L 0.51, C 0.017) with weak stone-to-stone contrast. This is where the eye enters the frame and it reads as dead.
- **Floor is OK** (p1 11.5) thanks to shuttered windows and doorways, but the shadow mids are muddy.
- **Composition is strong:** one-point perspective with the cyclist exactly at the vanishing point (~56% across). **Do not suggest thirds here** (C5). Verticals lean slightly inward (phone pitched up), which is acceptable. No warp.

**"True Bright" target**
- Façades: pink/terracotta C 0.085–0.10 (h 30–40), ochre C 0.08–0.10 (h 70–80), powder blue C 0.040–0.060 (h 235–255). It should be **three distinct, sun-washed Mediterranean colours**, never saturated like a cartoon.
- Sky: soft cerulean, C 0.045–0.07, h 235–255, L 0.78–0.84. Never purple, no banding.
- Cobbles: clarity brings back the per-stone texture. The shaded area gets local contrast and a slightly cool-neutral tone (it's in shade), with no lift of the floor. Doorways, window gaps and shutters reach Y ≈ 5–12.
- Geraniums and plants pop as small red and green accents (supports palette variety, §2.3).
- Midday sun stays midday sun: bright highlights at Y 235–248 on sunlit walls with no clipping on the white umbrellas.

### 04 — `04_backlit_portrait.jpg` (deep-skinned man, backlit golden-hour park, selfie)
**What's wrong (the most important photo in the set)**
- **Ashy deep skin:** forehead L 0.70, **C 0.022, h 351° (magenta-grey)**. Cheeks L 0.61, C 0.035, h 24–32 (too red and desaturated). HDR shadow-lifting pushed a backlit deep-skinned face up toward 18% grey *and* stripped its chroma, the exact failure Fray describes. He looks grey and dusty instead of warm and luminous.
- **Worst black floor in the set:** p0.5 = 30, p5 = 62.5. The "black" jacket is slate blue-grey (L 0.49, C 0.020, h 289) and his tee is charcoal grey. Nothing in the frame is dark.
- **Hazy golden backlight:** foliage (C 0.044, h 95) and grass (C 0.064, h 98) have the right golden hue but sit under a milky veil. The sun flare is fine and should be kept.
- **Composition:** the face is centred (selfie) with the eye-line at ~39% from the top. Fine. Wide-angle selfie perspective is acceptable.

**"True Bright" target**
- **Skin:** rich, warm umber/mahogany. Forehead and cheeks C 0.060–0.080, **h 40–55**, with L settling to about 0.52–0.62 (a small *decrease* from the over-lift is allowed, never an increase above input). Natural specular sheen on the forehead, nose bridge and cheekbones stays bright. Beard and hairline keep texture. **Never ashy, never grey, never orange, never crushed.**
- **Jacket and tee:** a real near-black (jacket L 0.25–0.33, Y ≈ 15–35 with fabric texture visible). The tee reads as charcoal-black. Y<5 ≤ 1.5%.
- **Background:** golden backlit leaves glow (h 95–115, C 0.065–0.090). Grass is a warm late-sun green (h 100–120, C 0.07–0.09). The sun bloom stays soft and warm, not clipped harder.
- **Separation:** the face reads as the warmest, most saturated form in the frame. Background −0.10 EV and a subject-centred vignette at −0.12 EV.
- **Acceptance gut-check:** he looks like himself on a beautiful evening, with *dignified depth*.

### 05 — `05_food_brunch.jpg` (avocado toast, berries, iced matcha, espresso; harsh dappled midday)
**What's wrong**
- **Cool-blue whites:** the plate is h 256° (sRGB 179/185/192), and the eggs and cup lean cool grey. Food on blue-grey china looks cold and unappetising.
- **Murky greens:** matcha at C 0.047, h 111 is "pond water". Avocado at C 0.071, h 106 is khaki-olive rather than fresh.
- **Dull hero hue:** berries at C 0.080, L 0.39 are a dull crimson where they should be glossy red.
- **Wood table:** warm but grey-washed (C 0.041).
- **Composition:** a decent 45° angle with a triangle of plate, bowl and drinks. The top-left café chairs and pavement compete for attention (bright edge distractions), so the edge vignette and C7 should quiet them. The fork is cut at the right edge (tolerable).

**"True Bright" target**
- Whites clean and neutral-warm: plate L 0.86–0.92, C ≤ 0.015 (h 70–95 if any tint). Eggs creamy white with warm yolk-sheen hints.
- **Matcha jade:** C 0.075–0.095, h 115–128 (fresh jade, never neon lime). **Avocado:** C 0.090–0.110, h 108–120 (fresh green-gold).
- Berries: crimson C 0.12–0.16, h 15–25, with specular gloss kept. Blueberries deep indigo-black with highlight dots.
- Toast crust golden-brown, and crema hazelnut (C 0.07–0.09, h 55–68).
- Wood: honey-warm (C 0.05–0.06, h 60–70). Dappled shadows stay crisp but not black holes.
- Edge distraction (top-left chair/pavement) −0.15 to −0.20 EV via the edge vignette.
- **Gut-check:** you want to eat it, and it still looks like this café, not a commercial.

### 06 — `06_night_alley.jpg` (Seoul/Tokyo-style izakaya alley after rain, twilight)
**What's wrong**
- **Grey-blue Night Sight sky:** L 0.534 is way too bright for twilight. It reads as overcast day.
- **Median too bright (80.5)** and floor lifted (p1 15). The wet street is a fog (L 0.42, C 0.022) and reflections are dulled.
- **Lanterns lack glow:** they are warm (h 58, C 0.097) but sit on a grey surround, so the warm-vs-cool drama is muted.
- **Dark clothing is grey** (jacket L 0.40, C 0.014).
- **Composition is excellent:** strong leading lines (lane markings, lantern rows) to a vanishing point, and a walking man on the right third (~72% across) caught mid-stride. A decisive moment. Don't touch geometry.

**"True Bright" target**
- **Sky:** deep twilight indigo, L 0.28–0.38, C 0.07–0.10, h 255–268. Clearly *night*, and still blue (not black).
- **Median Y ≈ 55–72.** Black floor present (p0.5 Y 3–8) in doorways, under awnings and in jackets. Y<5 ≤ 4%.
- **Lanterns and signs:** warm amber/coral glow (h 50–68, C 0.12–0.16) with a soft luminous core. Neon signs keep their magenta/red hue without clipping into blobs.
- **Wet asphalt:** dark (L 0.22–0.32) so lantern **reflections shimmer** as bright warm streaks (Y ≥ 200). This is the viral night-street look.
- Man's face natural and warm (h 40–55) under lantern light. Jacket a true navy-black.
- **Mixed light preserved** (W6): warm lanterns against blue sky. Noise stays grain-like (T8), and fine-scale clarity is off in dark noisy areas.

---

## 4. Photographer's Numeric Targets (for `@product-manager` and `@physics-expert`)

These are **perceptual intent targets** for the engine and the harness. `@physics-expert` may tighten them or convert them into exact formulas in `COLOR_PHYSICS_SPEC.md`.

### 4.1 Tonal targets per scene type (8-bit sRGB luma Y of the output)

| Scene | p0.5 (black anchor) | Y<5 fraction | Median | p99 | p99 − p1 | Non-specular Y≥254 |
|---|---|---|---|---|---|---|
| Portrait (daylight) | 4–14 | ≤ 1.5% | 105–128 | 232–248 | ≥ 210 | ≤ 0.5% |
| Backlit portrait | 4–14 | ≤ 1.5% | 100–125 | 235–250 | ≥ 215 | ≤ 1.0% (sun bloom allowed) |
| Landscape / sunset | 3–12 | ≤ 1.5% | 110–140 | 235–250 | ≥ 215 | ≤ 0.5% |
| Street / architecture | 3–12 | ≤ 1.5% | 100–130 | 235–250 | ≥ 220 | ≤ 0.5% |
| Food | 3–12 | ≤ 1.5% | 115–140 | 235–250 | ≥ 215 | ≤ 0.5% |
| Night | 2–8 | ≤ 4.0% | 50–75 | 225–250 | ≥ 200 | ≤ 1.5% (lanterns/neon) |

### 4.2 Colour targets

| Quantity | Target |
|---|---|
| Global mean OKLCh C uplift vs input | **+25% to +50%** (food up to +55%; night +15% to +35%) |
| Hard ceiling, any non-specular region mean C | ≤ 0.17 (berries/neon may reach this); foliage ≤ 0.12; skin ≤ 0.10 |
| New channel clipping introduced | ≤ 0.3% of pixels |
| Skin (all complexions) | C 0.045–0.085, h 35–60, hue shift ≤ 3°, deep-skin ΔL ≤ +0.03 |
| Neutral whites | C ≤ 0.015 (or warm h 60–95 with C ≤ 0.022 in warm light); \|Duv\| ≤ 0.003 |
| Sky (daylight) | h 230–255, C 0.04–0.08; never h > 265 |
| Night sky | L 0.28–0.40, h 255–268, C 0.07–0.10 |
| Foliage | h 110–140 (backlit golden 95–115 allowed), C 0.06–0.10 |
| WB adaptation | 100% Duv correction; 25–35% CCT correction (keep 65–75% of mood) |

### 4.3 Global "restraint" caps (anti-Instagram)
- Vignette ≤ −0.20 EV at the corners (landscape ≤ −0.08 EV).
- Subject separation ≤ 0.25 EV total.
- Clarity: faces ≤ 25% of the global gain; smooth regions (sky, wall, water) ≤ 30%; no halos (edge overshoot < 2% L).
- Auto-level crop ≤ 9% linear; never cuts a face box.
- Allowed operations only: tone, colour, local contrast, vignette, rotation and crop (S1).

---

## 5. How I will critique every iteration (Photographer's Eye protocol)

For each of the 5 build-and-test rounds I will `view_file` every rendered **before/after** (and the comparison sheet) and score each photo:

| Criterion | Weight | Pass condition |
|---|---|---|
| **Grey veil gone** (black anchor + luminous highlights) | 20 | Visibly real blacks and glowing whites; harness §4.1 green |
| **Colour truth & life** (memory colours, whites, palette) | 20 | Each memory colour in its band; no neon; whites clean |
| **Skin truth** (01 light, 04 deep, 06 face) | 20 | 04 warm and luminous, not ashy; 01 not orange; textures intact |
| **Geometry** (02 horizon, no bad crops) | 10 | 02 residual ≤ 0.5°; no face cut; 03 and 06 untouched |
| **Depth & separation** | 10 | Subject pops; background calm; no halos |
| **Mood / light story** (golden, dusk, night, midday) | 10 | 02 still dusk, 04 still golden, 06 still night |
| **Restraint / truth** | 10 | Nothing looks edited at first glance; a viewer would say "that's what it looked like" |

**Automatic P0 failures** (block the iteration regardless of score): a horizon still tilted > 1° in 02; ashy (C < 0.045 or magenta hue) or orange skin; any face-box crop; neon foliage or skies (out-of-band hue or C over the caps); a night sky lifted above L 0.45; visible halos at the 02 horizon or around 04's head; preview ≠ capture (reported by the engineering audit).

I will post per-photo verdicts with concrete corrective deltas, for example *"04 skin h=31°, needs +12° toward 43°; jacket p5 still 48, toe needs −0.04 L"*, so engineers get numbers to act on, not adjectives.
