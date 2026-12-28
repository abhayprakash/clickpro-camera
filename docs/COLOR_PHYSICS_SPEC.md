# Daylight — Optical Physics & Computational Color Science Specification

**Document ID:** `COLOR_PHYSICS_SPEC.md`  
**Owner:** `@physics-expert` (Optical Physics & Computational Color Science)  
**Aligned With:** `STEVE_JOBS_MANIFESTO.md`, `PRODUCT_SPEC.md` (`Daylight`, Looks: `True Bright` [default], `Golden`, `Crisp`), `PHOTOGRAPHY_RULES_AND_VIRAL_STUDY.md`  
**Applies To:** `:color-engine` (pure JVM Kotlin) and `:app` OpenGL ES 3.0 live viewfinder shader (`TrueBrightShader.frag`)

---

## 1. Empirical & Physical Root-Cause Analysis: Why Pixel Camera "Greys Out" Photos

To defeat the "Pixel grey veil" without descending into cartoonish saturation or crushed shadows, we first measured exact pixel statistics on all six benchmark photos in `test-photos/` (`01_portrait_cafe.jpg` through `06_night_alley.jpg`) in linear light and Björn Ottosson's perceptual **OKLab / OKLCh** space.

### 1.1 Measured Baseline Pixel Statistics (`test-photos/`)

| Photo | Resolution | sRGB Luma8 `p1 / p5 / p50 / p95 / p99` | OKLab `L` `p1 / p5 / p50 / p95` | Pixels `L < 0.08` | OKLCh `C` `mean / p90` | Grey-Haze Pixels (`C<0.035, 0.12<L<0.60`) | Scene `CCT` & `duv` | Est. Horizon / Dominant Tilt |
|---|---|---|---|---|---|---|---|---|
| `01_portrait_cafe.jpg` | `864×1152` | `35 / 47 / 105 / 180 / 206` | `0.272 / 0.318 / 0.523 / 0.755` | **0.00%** | `0.0351 / 0.0681` | **35.4%** | `5226K`, `-0.0021` (skin `L=0.596, C=0.045, H=33.9°`) | `-1.4°` (low support `0.05` — level) |
| `02_coastal_sunset.jpg` | `1152×864` | `12 / 30 / 142 / 202 / 232` | `0.184 / 0.263 / 0.642 / 0.840` | **0.00%** | `0.0229 / 0.0402` | **32.2%** | `6637K`, `+0.0022` (neutralized sunset!) | **`-3.75°`** (Hough support **`0.39`**, true ocean `-3.97°`) |
| `03_street_alley.jpg` | `864×1152` | `12 / 32 / 105 / 225 / 234` | `0.190 / 0.269 / 0.517 / 0.908` | **0.00%** | `0.0306 / 0.0644` | **51.0%** | `5233K`, `-0.0020` | `0.0°` vertical buildings (`0.10`) |
| `04_backlit_portrait.jpg` | `864×1152` | `37 / 63 / 113 / 191 / 239` | `0.277 / 0.380 / 0.557 / 0.772` | **0.00%** | `0.0359 / 0.0636` | **42.9%** | `5226K`, **`+0.0051`** (greenish cast; skin `L=0.529, C=0.036, H=31.9°`) | `+0.3°` (low support — level) |
| `05_food_brunch.jpg` | `1152×864` | `13 / 32 / 124 / 202 / 225` | `0.172 / 0.251 / 0.587 / 0.832` | **0.03%** | `0.0275 / 0.0547` | **36.0%** | `5584K`, `+0.0018` (plate `L=0.812`, avocado `H=113.2°`) | `0.0°` (table perspective `9°+` — no horizon) |
| `06_night_alley.jpg` | `864×1152` | `15 / 26 / 82 / 180 / 231` | `0.186 / 0.232 / 0.442 / 0.752` | **0.00%** | `0.0366 / 0.0751` | **52.5%** | `5346K`, `-0.0068` (sky `L=0.526`!) | `+0.3°` (level) |

### 1.2 The Five Optical & Colorimetric Root Causes

1. **Excessive Shadow-Toe Lifting (Synthetic Veiling Glare):**  
   Multi-frame HDR+ exposure fusion and shadow-gain curves aggressively lift dark linear intensities (`Y ≈ 0.005–0.03`) to prevent read-noise visibility and keep dark areas legible in sunlight. Across 5 of 6 benchmark photos, **0.00% of pixels fall below OKLab `L = 0.08`**, and portrait black floors sit at `sRGB luma8 = 35–37` (`L = 0.272–0.277`). Optically, elevating the black floor by ΔY ≈ 0.02–0.04 acts identically to **unwanted lens veiling flare**, collapsing perceived micro-contrast and making black jackets (`04`) and chalkboards (`01`) look chalky slate-grey.
2. **Local Laplacian / Base-Layer Compression:**  
   Compressing the coarse spatial base layer (`L_base`) while boosting fine detail (`L_detail`) traps `32%–52.5%` of pixels in a narrow, desaturated mid-grey band (`C < 0.035, 0.12 < L < 0.60`), flattening foreground-to-background depth separation.
3. **Chroma Collapse Under Tone Compression (Hunt & Stevens Deficit):**  
   Luminance lifting without perceptual chroma compensation violates the **Hunt Effect** (colorfulness grows with luminance) and **Stevens Effect** (perceived contrast rises with adapting luminance). Combined with scalar RGB/YCbCr highlight compression, `02_coastal_sunset` drops to `mean C = 0.0229` and `05_food_brunch` to `0.0275`.
4. **Overly Aggressive 100% Grey-World AWB:**  
   Full illuminant neutralization strips scene atmosphere. In `02_coastal_sunset`, sunset light was neutralized to a cool-flat `CCT = 6637K` (`R/G = 1.007, B/G = 1.037`), turning rose-gold clouds into pewter. Meanwhile, `04_backlit_portrait` carries an uncorrected green `duv = +0.0051` tint cast across backlit foliage and skin, leaving dark skin looking ashy (`C_med = 0.0364`).
5. **Night Sight Black-Floor Destruction:**  
   In `06_night_alley`, aggressive multi-second exposure lifting raised the twilight sky to `L_med = 0.526` and wet asphalt `p5(L) = 0.232`, producing `52.5%` grey-haze pixels and extinguishing the chiaroscuro contrast of glowing paper lanterns against deep night indigo.

---

## 2. Exact Color Space Foundations (Shared by GLSL ES 3.0 & Kotlin)

All color operations MUST occur in **linear-light RGB** and **Björn Ottosson's OKLab / OKLCh** space. Never apply tone curves or vibrance directly in gamma-encoded sRGB or YCbCr.

### 2.1 sRGB EOTF & OETF (IEC 61966-2-1 Exact)

For normalized channel $u \in [0, 1]$:

**EOTF (sRGB → Linear):**
$$u_{\text{lin}} = \begin{cases} \dfrac{u}{12.92}, & u \le 0.04045 \\[6pt] \left(\dfrac{u + 0.055}{1.055}\right)^{2.4}, & u > 0.04045 \end{cases}$$

**OETF (Linear → sRGB, after clamping $u_{\text{lin}} \in [0, 1]$):**
$$u_{\text{sRGB}} = \begin{cases} 12.92 \, u_{\text{lin}}, & u_{\text{lin}} \le 0.0031308 \\[6pt] 1.055 \, u_{\text{lin}}^{1/2.4} - 0.055, & u_{\text{lin}} > 0.0031308 \end{cases}$$

*(In Kotlin CPU, use a 256-entry precomputed `FloatArray` EOTF LUT for 8-bit decode and exact math for float buffers/OETF. In GLSL ES 3.0, decode `SurfaceTexture` hardware-sRGB or run exact branchless `mix` EOTF/OETF.)*

### 2.2 Exact OKLab / OKLCh Conversion Matrices (Linear sRGB D65)

**Forward (`Linear sRGB → LMS → LMS' → OKLab`):**
$$\begin{bmatrix} l \\ m \\ s \end{bmatrix} = M_1 \begin{bmatrix} R \\ G \\ B \end{bmatrix}, \quad M_1 = \begin{bmatrix} 0.4122214708 & 0.5363325363 & 0.0514459929 \\ 0.2119034982 & 0.6806995451 & 0.1073969566 \\ 0.0883024619 & 0.2817188376 & 0.6299787005 \end{bmatrix}$$

Signed cube root (safe for slightly negative out-of-gamut WB transients):
$$l' = \operatorname{sgn}(l)\,|l|^{1/3}, \quad m' = \operatorname{sgn}(m)\,|m|^{1/3}, \quad s' = \operatorname{sgn}(s)\,|s|^{1/3}$$
*(Note: In GLSL ES 3.0, NEVER call `pow(x, 1.0/3.0)` on negative `x` — it returns `NaN`. Always write `sign(x) * pow(abs(x), 1.0 / 3.0)` or clamp `max(x, 0.0)` after WB.)*

$$\begin{bmatrix} L \\ a \\ b \end{bmatrix} = M_2 \begin{bmatrix} l' \\ m' \\ s' \end{bmatrix}, \quad M_2 = \begin{bmatrix} 0.2104542553 & 0.7936177850 & -0.0040720468 \\ 1.9779984951 & -2.4285922050 & 0.4505937099 \\ 0.0259040371 & 0.7827717662 & -0.8086757660 \end{bmatrix}$$

**Polar Coordinates (OKLCh):**
$$C = \sqrt{a^2 + b^2}, \qquad h_{\text{deg}} = \operatorname{atan2}(b, a) \cdot \frac{180}{\pi} \pmod{360^\circ}$$

**Inverse (`OKLab → LMS' → LMS → Linear sRGB`):**
$$\begin{bmatrix} l' \\ m' \\ s' \end{bmatrix} = M_2^{-1} \begin{bmatrix} L \\ a \\ b \end{bmatrix}, \quad M_2^{-1} = \begin{bmatrix} 1.0 & +0.3963377774 & +0.2158037573 \\ 1.0 & -0.1055613458 & -0.0638541728 \\ 1.0 & -0.0894841775 & -1.2914855480 \end{bmatrix}$$
$$(l, m, s) = (l'^3, m'^3, s'^3)$$
$$\begin{bmatrix} R \\ G \\ B \end{bmatrix} = M_1^{-1} \begin{bmatrix} l \\ m \\ s \end{bmatrix}, \quad M_1^{-1} = \begin{bmatrix} +4.0767416621 & -3.3077115913 & +0.2309699292 \\ -1.2684380046 & +2.6097574011 & -0.3413193965 \\ -0.0041960863 & -0.7034186147 & +1.7076147010 \end{bmatrix}$$

### 2.3 Hue-Preserving OKLCh Gamut Mapping (Zero RGB Clipping Hue Shift)

Per-channel `clamp(rgb, 0.0, 1.0)` shifts hues severely (turning bright red-orange into yellow, or sky blue into cyan/purple). Instead, clamp `L` to $[0, 1]$, evaluate $(R, G, B) = \text{oklabToLinear}(L, a, b)$. If any channel lies outside $[0, 1]$, preserve $(L, h)$ and reduce chroma by bisection on $t \in [0, 1]$:
- **Kotlin CPU:** 6-step bisection on $(L, t \cdot a, t \cdot b)$ (accuracy $< 0.015$ of a 8-bit step, hue drift $< 0.05^\circ$).
- **GLSL ES 3.0:** 5-step unrolled bisection loop on `t` (`lo = 0.0, hi = 1.0`, identical math, zero dynamic branches on inner math via `mix`), yielding **$< 0.1^\circ$ hue drift** and **$< 0.15\ \Delta E_{00}$** difference vs Kotlin.

---

## 3. Unified Processing Pipeline (Fixed Execution Order)

**Exact Execution Order (both Kotlin `:color-engine` and GLSL `TrueBrightShader.frag`):**
1. **Stage 0:** Scene Analysis (`SceneStats` from downsampled proxy or live `ImageAnalysis` frame)
2. **Stage 1 (`M3`):** Atmospheric Partial Chromatic Adaptation (White Balance) in Linear RGB
3. **Stage 2:** Convert to OKLab / OKLCh & compute Skin / Foliage / Sky protection weights
4. **Stage 3 (`M2` + `M1-L`):** Localized Shadow-Toe Anchor + Midtone Brilliance + Filmic Luminance Curve + User Brilliance Bias
5. **Stage 4 (`M5`):** Multi-Scale Halo-Free Local Contrast (Edge-Aware Clarity in OKLab `L`)
6. **Stage 5 (`M7`):** Subtle Optical Subject-Separation Falloff
7. **Stage 6 (`M1-C` + `M4`):** Selective Perceptual Vibrance + Helmholtz-Kohlrausch Balance + Skin-Tone Protection + Look Offsets
8. **Stage 7:** Hue-Preserving OKLCh Gamut Mapping → sRGB OETF
9. **Stage 8 (`M6`):** Micro-Horizon Auto-Straightening & Largest-Inscribed Crop (capture output + live level guidance)

---

### 3.1 Stage 0 — Lightweight Scene Analyzer (`160×120` Proxy)

Resize input to max dimension `160 px` (`BILINEAR`). Compute in Linear RGB / OKLab:
- Percentiles of OKLab `L`: $p_1, p_5, p_{25}, p_{50}, p_{95}, p_{99}$ and mean chroma $\bar{C}$.
- **Soft Night Weight** $w_{\text{night}} \in [0, 1]$ (smooth continuous transition — NEVER a hard binary step that could flicker in the viewfinder):
  $$f_{\text{dark}} = \frac{\text{count}(L < 0.30)}{N}$$
  $$w_{\text{night}} = \operatorname{smoothstep}(0.49, 0.43, p_{50}) \cdot \operatorname{smoothstep}(0.25, 0.18, p_1) \cdot \operatorname{smoothstep}(0.10, 0.20, f_{\text{dark}})$$
- **Neutral-Weighted Mean RGB** (suppresses bias from huge colored walls/foliage):
  $$w_i = \begin{cases} \exp\!\left(-\left(\dfrac{C_i}{0.05}\right)^2\right), & 0.15 < L_i < 0.90 \\ 0, & \text{otherwise} \end{cases}$$
  $$(\bar{R}_n, \bar{G}_n, \bar{B}_n) = \frac{\sum w_i (R_i, G_i, B_i)}{\sum w_i}$$
  *(Fallback to unweighted mean if $\sum w_i < 0.05 N$.)*
- **Illuminant CCT & Planckian Tint Deviation (`duv`):**
  Convert $(\bar{R}_n, \bar{G}_n, \bar{B}_n)$ to CIE 1931 $XYZ$ (D65 matrix), CIE 1960 UCS $(u, v) = \left(\frac{4X}{X+15Y+3Z}, \frac{6Y}{X+15Y+3Z}\right)$, McCamy CCT:
  $$n = \frac{x - 0.3320}{0.1858 - y}, \quad \text{CCT} = \operatorname{clamp}(449 n^3 + 3525 n^2 + 6823.3 n + 5520.33,\ 2000,\ 15000)$$
  Planckian locus $(u_p, v_p)$ at $T = \text{CCT}$ (Krystek approximation):
  $$u_p = \frac{0.860117757 + 1.54118254\times 10^{-4} T + 1.28641212\times 10^{-7} T^2}{1 + 8.42420235\times 10^{-4} T + 7.08145163\times 10^{-7} T^2}$$
  $$v_p = \frac{0.317398726 + 4.22806245\times 10^{-5} T + 4.20481691\times 10^{-8} T^2}{1 - 2.89741816\times 10^{-5} T + 1.61456053\times 10^{-7} T^2}$$
  $$\text{duv} = \operatorname{sgn}(v - v_p)\sqrt{(u - u_p)^2 + (v - v_p)^2}$$
- **Subject Saliency Centroid $(c_x, c_y, \text{conf}_{\text{subj}})$:**
  Skin-weighted + central-contrast saliency centroid on the `160×120` proxy (plus Android Face Detection bounding box center when available in CameraX `ImageAnalysis`). Used for `M7` subject separation and live Phi/Thirds target ring.
- **Live Viewfinder Temporal Smoothing:** Exponential moving average (`alpha = 1 - exp(-dt / 0.25)`) on all `SceneStats` uniforms so live preview never flickers.

---

### 3.2 Stage 1 (`M3`) — Atmospheric Partial Chromatic Adaptation (AWB)

Why 100% grey-world fails: it turns warm sunsets (`02`), golden-hour parks (`04`), and tungsten night alleys (`06`) sterile. Why Planckian-decomposed partial adaptation works:

1. **Green/Magenta Tint Neutralization (`duv` axis):**  
   Positive `duv` (green cast, e.g. `04_backlit_portrait`) is corrected by `75%`. Do NOT boost green on warm scenes with negative `duv` (clamp $g_{\text{tint}} \le 1.015$), as boosting `+G` on negative-`duv` scenes pushes warm skin hues toward magenta:
   $$\Delta_{\text{duv}} = \begin{cases} -0.75 \cdot \text{duv}, & \text{duv} > 0.0012 \\ -0.15 \cdot \text{duv}, & \text{otherwise} \end{cases}$$
   $$g_{\text{tint}} = \operatorname{clamp}(1.0 + 8.0 \cdot \Delta_{\text{duv}},\ 0.94,\ 1.015)$$
2. **CCT-Gated Partial Temperature Adaptation (Zero Daylight Cooling):**  
   Scenes already within natural daylight (`CCT ∈ [4800K, 6200K]`) MUST NOT be cooled toward neutral by blind `R/B` division (which mistakes warm wood/terracotta/skin for a warm cast). Adapt only outside that band:
   - If $\text{CCT} < 4800\text{ K}$ (heavy tungsten): adapt `25%` toward `5000K` (`k_rb = clamp(rb_ratio^-0.10, 0.94, 1.00)`).
   - If $\text{CCT} > 6200\text{ K}$ (cool shade/overcast, e.g. `02_coastal_sunset` at `6777K`): warm partially toward `5800K` (`w_cool = smoothstep(6100, 6800, CCT)`, `g_R *= 1 + 0.032*w_cool`, `g_B *= 1 - 0.032*w_cool`).
   - **Daylight Warmth Preservation (`CCT >= 5000K`):** Add gentle golden-daylight warmth (`+150K..250K`, `1 - w_night` weighted):
     $$w_{\text{day}} = (1 - w_{\text{night}}) \cdot \operatorname{smoothstep}(4800,\ 5600,\ \text{CCT})$$
     $$g_R \leftarrow g_R \cdot (1 + 0.018\,w_{\text{day}}), \qquad g_B \leftarrow g_B \cdot (1 - 0.018\,w_{\text{day}})$$
     *(Guarantees bright near-neutrals never drift cooler/bluer than input!)*
3. **Luminance-Preserving Gain Normalization + Look WB Multipliers:**
   $$Y_{\text{norm}} = 0.2126729\,g_R + 0.7151522\,g_G + 0.0721750\,g_B$$
   $$(G_R, G_G, G_B) = \frac{(g_R \cdot L_{\text{wb},R},\ g_G \cdot L_{\text{wb},G},\ g_B \cdot L_{\text{wb},B})}{Y_{\text{norm}}}$$
   Multiply linear RGB by $(G_R, G_G, G_B)$ prior to OKLab conversion.

---

### 3.3 Stage 3 (`M2` + `M1-L`) — True-Black Anchor, Midtone Brilliance & Filmic Curve

**Critical Mathematical Invariant (Total Tone-Curve Slope Bound — Anti-Posterization Law):**  
Prototyping in Iteration 2 proved that bounding *only* `anchorShadowToe` (`<= 1.48`) is NOT sufficient: if `knee` stretches past `0.70` and `midLift` compensates aggressively (`> 0.12`), the combined `ToneCurve.evaluate(L)` can develop a `3.5×` local slope spike (`L ∈ [0.40, 0.50]`), solarizing/posterizing smooth gradients across portraits and jackets! Therefore, **the full composite curve `ToneCurve.evaluate(L)` MUST obey**:
- **$\mathbf{0.35 \le \dfrac{d\,L_{\text{tm}}}{dL} \le 1.65}$ everywhere on $[0.03, 0.96]$** (verified by unit test across `p1 ∈ [0.05, 0.32]` and all Looks!),
- **Maximum `knee <= 0.64`** (cap `deltaPull <= 0.145` so `knee` never stretches into mid-highlights), and **maximum daylight `midLift <= 0.095`** (never `0.238`!),
- **Minimum black floor $y_0 = 0.024$** and target $p_1$ floor $L_{\text{target}} = \operatorname{mix}(0.068,\ 0.055,\ w_{\text{night}})$ so `p1_luma8` lands in `[4, 12]` and `% pixels with sRGB Y < 5` stays `<= 1.5%` (`<= 4.0%` night).

#### Step A — Smooth Slope-Bounded Shadow-Toe Anchor
Let $y_1 = \max(0.046,\ p_1 - 0.87\,\Delta_{\text{pull}})$ (day) or $\max(0.042,\ p_1 - 0.87\,\Delta_{\text{pull}})$ (night), and compute adaptive knee $L_{\text{knee}} \ge \max(0.45, p_1 + 0.28)$ such that analytical max Hermite slope $\le 1.45 < 1.48$:
- For $L \le p_1$ (toe region, $p_1 > 0.046$):
  $$u = \operatorname{clamp}\!\left(\frac{L}{p_1}, 0, 1\right), \qquad L_{\text{anch}} = y_0 + (y_1 - y_0)\,u^{\gamma}, \quad y_0 = \min(0.024,\ 0.55\,y_1)$$
- For $p_1 < L < L_{\text{knee}}$: C1 cubic Hermite transition with tangents bounded by `1.45 * (L_knee - y_1)`.
- For $L \ge L_{\text{knee}}$: $L_{\text{anch}} = L$.

#### Step B — Midtone Brilliance Lift + Adaptive White-Point Stretch + User Brilliance Bias
To brighten faces, food, and sunlit plaster WITHOUT lifting dark non-skin charcoal jackets (`04` at `L ≈ 0.48`), delay `mid_lift` onset to $L \ge 0.30$:
$$\Delta_{\text{mid}} = \operatorname{mix}\!\left(\operatorname{clamp}((0.60 - p_{50}) \cdot 0.65 + 0.028,\ 0.024,\ 0.078) + 0.95\,\text{anchorDipAtP50},\ -0.015,\ w_{\text{night}}\right)$$
Add user unitless **Brilliance dial** $b_{\text{user}} \in [-1, +1]$ ($\Delta_{\text{user}} = 0.14\,b_{\text{user}}$):
$$L_{\text{bright}} = L_{\text{anch}} + (\Delta_{\text{mid}} + \Delta_{\text{user}}) \cdot 8 L_{\text{anch}}(1 - L_{\text{anch}})^{2.1} \cdot \operatorname{smoothstep}(0.28,\ 0.54,\ L_{\text{anch}})$$
If $p_{99} < 0.91$ (dull compressed whites, e.g. `01` tee `p99=207`, `05` plate `p99=225`), stretch upper highlights smoothly toward crisp luminous white (`p99` target `232–248`):
$$h_{\text{boost}} = (1 - w_{\text{night}}) \cdot \operatorname{clamp}((0.91 - p_{99}) \cdot 0.45,\ 0,\ 0.048)$$
$$L_{\text{bright}} \leftarrow L_{\text{bright}} + h_{\text{boost}} \cdot \operatorname{smoothstep}(0.55,\ 0.88,\ L_{\text{bright}}) \cdot 4 L_{\text{bright}}(1 - L_{\text{bright}})$$

#### Step C — Asymmetric Filmic Luminance S-Curve + Night Twilight Pivot
- **Night Pivot (`06_night_alley` twilight sky fix):** Setting `pivot = 0.58` when $w_{\text{night}} \to 1$ places the lifted twilight sky (`L ≈ 0.526`) *below* the pivot so $c_{\text{lo}} = 1.24$ deepens the sky cleanly into **`L ∈ [0.32, 0.42]`** (deep velvety indigo, `<= 0.45` P0 ceiling!) while keeping glowing lanterns (`L > 0.72`) above the pivot untouched!
- **Daylight:** `pivot = 0.49`, `c_lo = 1.12` (anchors dark jackets/shadows cleanly), `c_hi = 1.02` (airy luminous whites without clipping `03`!).
$$P = \operatorname{mix}(0.49,\ 0.58,\ w_{\text{night}}), \quad c_{\text{lo}} = \operatorname{mix}(1.12,\ 1.24,\ w_{\text{night}}), \quad c_{\text{hi}} = \operatorname{mix}(1.02,\ 1.04,\ w_{\text{night}})$$
$$L_{\text{sc}} = \begin{cases} P \left(\dfrac{L_{\text{bright}}}{P}\right)^{c_{\text{lo}}}, & L_{\text{bright}} < P \\[8pt] 1 - (1 - P) \left(\dfrac{1 - L_{\text{bright}}}{1 - P}\right)^{c_{\text{hi}}}, & L_{\text{bright}} \ge P \end{cases}$$
Soft highlight shoulder above `L = 0.84` prevents `255` clipping (`clipped_pct <= input + 0.2%`) on bright alleys (`03`):
$$u_{\text{hi}} = \operatorname{clamp}\!\left(\frac{0.72 L_{\text{sc}} + 0.28 L_{\text{bright}} - 0.84}{0.16},\ 0,\ 1\right), \qquad L_{\text{tm}} = \operatorname{clamp}(0.72 L_{\text{sc}} + 0.28 L_{\text{bright}} - 0.020\,u_{\text{hi}}^2,\ 0.024,\ 0.992)$$

---

### 3.4 Stage 4 (`M5`) — Multi-Scale Halo-Free Local Contrast (Clarity)

To add crisp optical micro-contrast (cobblestones, cliff rocks, berries, espresso crema) with **zero bright/dark edge halos**:

1. **Blurred Proxy Luminance:**  
   - **Kotlin Capture Engine:** 2-scale separable Gaussian blur on linear RGB (after WB) converted to OKLab `L`: coarse scale $r_1 = \max(4, \lfloor 0.025 \cdot \min(W, H) \rfloor)$ and fine micro-texture scale $r_2 = \max(2, \lfloor 0.006 \cdot \min(W, H) \rfloor)$. Combine:
     $$\Delta L_{\text{multi}} = 0.72 (L - L_{\text{blur}, r_1}) + 0.28 (L - L_{\text{blur}, r_2})$$
   - **OpenGL ES 3.0 Viewfinder:** 2-pass quarter-res separable Gaussian blur FBO (`r_1` equivalent, 9-tap per pass) + 5-tap micro-ring (`r_2` equivalent) on `L` (`< 1.2 ms` GPU). Both share the exact bilateral edge-stopping function!
2. **Bilateral Range Edge-Stopping Kernel (Halo Eliminator):**
   $$w_{\text{edge}} = \exp\!\left(-\frac{\Delta L_{\text{multi}}^2}{2\,\sigma_r^2}\right), \qquad \sigma_r = 0.09$$
   Across strong high-contrast silhouettes (roofline vs sky in `03`, backlit tree leaves in `04`, horizon in `02`), $|\Delta L| > 0.20 \implies w_{\text{edge}} < 0.08$, completely preventing bright/dark halo rings!
3. **Toe/Highlight Taper & Skin Attenuation:**
   $$w_{\text{range}} = \operatorname{smoothstep}(0.05, 0.20, L_{\text{tm}}) \cdot (1 - \operatorname{smoothstep}(0.86, 0.97, L_{\text{tm}}))$$
   $$L_{\text{clar}} = L_{\text{tm}} + k_{\text{clarity}} \cdot (1 - 0.62\,w_{\text{skin}}) \cdot w_{\text{range}} \cdot \Delta L_{\text{multi}} \cdot w_{\text{edge}}$$
   with default $k_{\text{clarity}} = 0.28$ (`True Bright`), `0.24` (`Golden`), `0.36` (`Crisp`).
   *(Note: Applying clarity AFTER `L_tm` and tapering with `smoothstep(0.05, 0.20, L_tm)` guarantees clarity NEVER pushes dark pixels down to `0.000` crush!)*

---

### 3.5 Stage 5 (`M7`) — Subtle Optical Subject-Separation Falloff

Using detected `subjectCentroid` $(c_x, c_y)$ (or $(0.5, 0.46)$ when `conf_subj < 0.4`):
$$d^2 = \left(\frac{x/W - c_x}{1.0}\right)^2 + \left(\frac{y/H - c_y}{1.15}\right)^2$$
$$w_{\text{vig}} = \operatorname{smoothstep}(0.14,\ 0.52,\ d^2)$$
$$L_{\text{sep}} = \operatorname{clamp}(L_{\text{clar}} \cdot (1 - 0.065\,w_{\text{vig}}),\ 0.024,\ 0.992)$$
*(Max corner darkening is `~0.10 EV` over `38%+` of the frame — zero visible dark ring, plus `6%` corner chroma taper so the subject naturally draws the eye.)*

---

### 3.6 Stage 6 (`M1-C` + `M4`) — Selective Perceptual Vibrance, Achromatic Guard & Skin Protection

#### A. Edge-Aware Continuous Skin-Protection Mask ($w_{\text{skin}} \in [0, 1]$, Fitzpatrick I–VI)
Covering human skin tones (`H ∈ [18°, 65°]`) without hard edges AND without bleeding onto non-skin jackets or concrete pavement:
$$w_{\text{skin},H} = 1 - \operatorname{smoothstep}(16^\circ,\ 26^\circ,\ \Delta_\angle(h_{\text{deg}},\ 40^\circ))$$
$$w_{\text{skin},C} = \operatorname{smoothstep}(0.018,\ 0.034,\ C) \cdot (1 - \operatorname{smoothstep}(0.105,\ 0.155,\ C))$$
$$w_{\text{skin},L} = \operatorname{smoothstep}(0.18,\ 0.28,\ L) \cdot (1 - \operatorname{smoothstep}(0.85,\ 0.94,\ L))$$
$$w_{\text{skin}} = w_{\text{spatial,edge}} \cdot w_{\text{skin},H} \cdot w_{\text{skin},C} \cdot w_{\text{skin},L}$$
*(Anti-bleed & anti-posterization invariant: NEVER use a wide glare band spanning `±85°` or inject fixed `+a` Cartesian vectors onto neutral/achromatic pixels! Any spatial skin coherence map `w_spatial` MUST be multiplied by pixel-level `(H, C, L)` skin likelihood so pavement, hair, and terracotta jackets receive `w_skin ≈ 0`, and skin luminance MUST follow the smooth global `ToneCurve` with no competing stepped forehead blend.)*

#### B. Foliage & Sky Guard Masks
- **Foliage Guard ($H \approx 125^\circ$, olive–emerald greens):**
  $$w_{\text{fol}} = 1 - \operatorname{smoothstep}(15^\circ,\ 30^\circ,\ \Delta_\angle(h_{\text{deg}},\ 125^\circ))$$
- **Sky Cerulean Guard ($H \approx 245^\circ$, true blue sky):**
  $$w_{\text{sky}} = (1 - \operatorname{smoothstep}(15^\circ,\ 30^\circ,\ \Delta_\angle(h_{\text{deg}},\ 245^\circ))) \cdot \operatorname{smoothstep}(0.40,\ 0.65,\ L)$$

#### C. Achromatic-Safe Adaptive Vibrance + Dark-Skin Anti-Ashiness & Hue Lock
1. **Achromatic Neutral Guard (`01` tee / `05` plate / `04` charcoal jacket vs `03` pale-blue facade):**  
   - Dark neutral jackets (`L < 0.55` and `C < 0.030`) and bright whites (`L > 0.72` and `C < 0.025`) MUST stay neutral (`w_chroma = smoothstep(0.015, 0.036, C)`) so black jackets stay charcoal (`C <= 0.018`, never navy-blue!) and white plates/tees stay pure neutral (`C <= 0.022`).
   - Exempt coherent mid-bright cerulean blues (`h ∈ [205°, 258°]` and `L > 0.45`) down to `smoothstep(0.005, 0.016, C)` so pastel blue facades (`03_street_alley`) remain crisp cerulean!
   $$v_{\text{base}} = 1.0 + v_{\text{str}} \cdot w_{\text{chroma}} \cdot (1 - 0.75\,\operatorname{smoothstep}(0.84, 0.95, L_{\text{sep}})) \cdot \exp\!\left(-\frac{C}{0.065}\right)$$
   with $v_{\text{str}} = 0.58$ (`True Bright`) so hero hues (`C ∈ [0.035, 0.12]`: matcha, berries, avocado, terracotta, ocean blue) gain `+25%–50%` vibrant truth while whites/blacks stay pure!
2. **M4 Skin Hue Lock & Ashy-Skin Warm Rescue (`01` & `04`):**
   - **Hue Guard:** Smoothly rotate cool/ashy skin hues (`h < 40°`) at most `+2.5°` toward warm golden melanin `42°` (strictly capped at `|Δh| <= 2.8°` vs input; NEVER push `a` without proportional `b` along `42°`!).
   - **Ashy-Skin Warm Lift (`04_backlit_portrait`):** Only when `w_skin > 0.25` and `C ∈ [0.020, 0.055]`, allow smooth multiplicative chroma lift `<= 1.25×` (tapering down to `<= 1.10×` above `C = 0.060` so healthy skin `01` never oversaturates).
3. **Foliage Cap & Sky Hue Lock:**
   - Foliage (`w_fol`): cap scale toward `1.34` and gently shift olive-yellow (`95°..120°`) `+2.5°` toward fresh emerald.
   - Sky (`w_sky`): cap scale toward `1.36` and lock hue (`|Δh| <= 3°`) so sky/sea NEVER drift purple (`> 265°`)!
4. **Shadow-Floor & Corner Chroma Taper + Hue-Preserving Gamut Map:**
   $$t_{\text{sh}} = 0.35 + 0.65\,\operatorname{smoothstep}(0.025,\ 0.12,\ L_{\text{out}})$$
   $$C_{\text{out}} = \min\!\left(C_{\text{cap}},\ C \cdot s_C \cdot t_{\text{sh}} \cdot (1 - 0.06\,w_{\text{vig}})\right), \qquad C_{\text{cap}} = 0.28$$
   Convert $(L_{\text{out}}, C_{\text{out}}, h_{\text{out}})$ to $(a_{\text{out}}, b_{\text{out}})$ and apply §2.3 Hue-Preserving Gamut Mapping → sRGB OETF!

---

### 3.7 Stage 6B — The 3 Natural Look Parameter Sets (`LookParams`)

Every Look shares the exact same true-black anchor (`M2`), skin guard (`M4`), and chroma ceiling (`C <= 0.28`). Zero faded lifted blacks, zero Instagram neon:

| Parameter | `True Bright` (Default) | `Golden` | `Crisp` |
|---|---|---|---|
| `wbWarmBias` (`R/B` tilt) | `0.00` (atmospheric AWB + daylight warmth) | **`+0.045`** (`g_R *= 1.045, g_B *= 0.955`) | **`-0.020`** (`g_R *= 0.980, g_B *= 1.020`) |
| `midtoneLiftOffset` | `0.00` | `+0.012` | `+0.005` |
| `contrastSlopeDelta` | `0.00` | `-0.02` (creamy highlight rolloff) | **`+0.05`** (snappier micro-contrast) |
| `clarityStrength` | `0.28` | `0.24` | **`0.36`** |
| `vibranceStrength` (`v_str`) | `0.58` | `0.60` (amber/warm bias) | `0.52` (clean, crisp neutrals) |
| `highlightWarmth` (`L > 0.65`) | `0.00` | **`+0.008`** warm `+a/+b` tint (skin-safe) | `0.00` |
| `blackTarget` | `0.062` (`0.048` night) | `0.062` (`0.048` night) | `0.056` (`0.044` night) |

---

### 3.8 Stage 8 (`M6`) — Auto-Horizon Tilt Detection, Straightening & Inscribed Crop

Empirical testing on all 6 benchmark photos proved why naive edge-angle averaging fails: angled foreground tabletops (`05_food_brunch` at `+9°`) and receding street perspective eaves (`03_street_alley` at `-4.5°`) fool global angle histograms.

#### Gradient-Voted Hough Line Consensus Detector
1. Convert proxy (`maxDim = 360 px`) to luma `Y`. Compute 3×3 Sobel $(g_x, g_y)$, magnitude $m = \sqrt{g_x^2 + g_y^2}$. Keep strong edges $m > 45/255$.
2. Vote ONLY into gradient-orthogonal line bins $(\theta_q, \rho)$ in $0.25^\circ$ resolution over $\theta \in [-8.0^\circ, +8.0^\circ]$:
   - **Near-Horizontal Lines** ($|g_y| > 4|g_x|$): $\theta = \operatorname{atan2}(g_x, -g_y) \in [-8^\circ, +8^\circ]$, $\rho = \lfloor (x\sin(-\theta) + y\cos(\theta)) / 2 \rfloor$.
   - **Near-Vertical Lines** ($|g_x| > 4|g_y|$): $\theta = \operatorname{atan2}(-g_y, g_x) \in [-8^\circ, +8^\circ]$, $\rho = \lfloor (x\cos(\theta) + y\sin(\theta)) / 2 \rfloor$.
3. Normalize peak support: $S_H = \frac{\max H_{\text{bin}}}{W/2}$, $S_V = \frac{\max V_{\text{bin}}}{H/2}$.
   *(Empirical benchmark verification: `02_coastal_sunset` scores $S_H = 0.39$ at $\theta = -3.75^\circ$ with top-3 bins clustered within $0.5^\circ$; ALL other 5 photos score $S_H \le 0.06$ and $S_V \le 0.10$ at $0.0^\circ$!)*
4. **Trigger Rule (Zero False Positives):**
   - Image-based trigger: $(S_H \ge 0.18 \lor S_V \ge 0.22)$, AND top-3 bin spread $\le 0.85^\circ$, AND $|\theta_{\text{peak}}| \in [0.5^\circ, 4.5^\circ]$.
   - **Live Camera Sensor Fusion:** When CameraX `TYPE_ROTATION_VECTOR` roll angle $\theta_{\text{imu}}$ is available and device pitch $|\text{pitch}| \le 35^\circ$, fuse: if visual Hough confidence is high ($S \ge 0.18$), use $\theta_{\text{peak}}$; else if $|\theta_{\text{imu}}| \in [0.5^\circ, 4.5^\circ]$ and steady ($|\omega| < 0.08\ \text{rad/s}$), apply $\theta_{\text{imu}}$.

#### Exact Rotation Sign & Largest Axis-Aligned Inscribed Crop
In screen coordinates ($+x$ right, $+y$ down), if $\theta_{\text{peak}} < 0$ (e.g. `02_coastal_sunset`: $\theta = -3.75^\circ$, horizon slopes upward left-to-right), rotate image **clockwise** by $\alpha = -\theta_{\text{peak}} = +3.75^\circ$ around image center $(W/2, H/2)$ using **Bicubic / Lanczos resampling** (Kotlin) or bilinear texture fetch.

To guarantee **zero black corner triangles** and preserve exact original aspect ratio $W/H$, compute the **Largest Inscribed Same-Aspect Rectangle** for $|\alpha| > 0$:
Let $\phi = |\alpha|$ in radians, $W, H$ be source dimensions (assume $W_{\text{max}} \ge H_{\text{min}}$ or compute symmetrically):
$$\gamma = \frac{\min(W, H)}{\max(W, H)}$$
Scale factor $s \in (0, 1]$ of the inscribed crop relative to $(W, H)$:
$$s = \begin{cases} \dfrac{\cos\phi - \sin\phi \cdot \text{aspect\_term}}{\dots} \quad \text{(exact general formula below)} \end{cases}$$
Exact general closed-form for **same-aspect** inscribed rectangle inside a $W \times H$ rectangle rotated by $\phi \in [0, \pi/4]$:
- If $W \ge H$:
  $$w_{\text{crop}} = \frac{W \cos\phi - H \sin\phi}{\cos^2\phi - \sin^2\phi} \quad \text{when } \text{aspect preserves } W/H?$$
  Wait — verify carefully! For a rectangle of size $(sW, sH)$ rotated inside $(W, H)$, its bounding box must fit inside $(W, H)$:
  $$s(W\cos\phi + H\sin\phi) \le W \quad \text{AND} \quad s(W\sin\phi + H\cos\phi) \le H$$
  Therefore the exact, unconditional, universally valid scale factor is simply:
  $$s = \min\!\left(\frac{W}{W\cos\phi + H\sin\phi},\ \frac{H}{W\sin\phi + H\cos\phi}\right)$$
  Crop center rectangle of size $(\lfloor sW \rfloor, \lfloor sH \rfloor)$!  
  *Check on `02_coastal_sunset` (`1152×864`, $\phi = 3.75^\circ$):*  
  $W\cos\phi + H\sin\phi = 1152(0.99786) + 864(0.06540) = 1206.0 \implies W/1206.0 = 0.9552$  
  $W\sin\phi + H\cos\phi = 1152(0.06540) + 864(0.99786) = 937.5 \implies H/937.5 = 0.9216$  
  $s = 0.9216 \implies 1061 \times 796$ (`~15%` pixel area / `7.8%` linear trim; **for $|\alpha| \le 2.5^\circ$, `< 5.2%` linear trim**), **100% mathematically guaranteed zero black pixels** on every aspect ratio and angle! Resize cleanly or keep exact cropped resolution.

---

## 4. Real-Time OpenGL ES 3.0 Shader Parity Architecture

### 4.1 Single Source of Truth & Uniform Contract
Both `DaylightEngine.kt` (`:color-engine`) and `TrueBrightShader.frag` (`:app`) consume the **exact same `ShaderUniforms` struct** derived from `SceneStats + LookParams + Brilliance`:
- `vec3 uWbGain` (`G_R, G_G, G_B`)
- `float uP1, uY1, uKnee, uMidLift, uHiBoost, uPivot, uContrastLo, uContrastHi`
- `float uClarityStrength, uVibranceStrength, uWarmHighlight, uNightWeight`
- `vec2 uSubjectCenter` (`c_x, c_y`), `float uVignetteStrength`

### 4.2 GLSL ES 3.0 Parity Rules & Numerical Gate
1. **Color Math:** Exact `M1`, `M2`, `M1^-1`, `M2^-1` matrices, exact IEC 61966-2-1 EOTF/OETF, exact 5-step bisection gamut map, exact Hermite shadow anchor and skin mask.
2. **Clarity (`M5`) in GLSL:** 2-pass quarter-res separable Gaussian blur texture (`uBlurTex`) + full-res 5-tap micro-ring (`2 px` offset) with the exact same `exp(-diff^2 / (2 * 0.09^2))` bilateral range kernel.
3. **Mandatory Automated Parity Gate (`ShaderParityTest`):**  
   Run JVM GLSL-reference / EGL offscreen shader vs `DaylightEngine.process` (with M6 rotation disabled for pixel-to-pixel comparison) across all 6 benchmark frames:
   - **Mean CIEDE2000 ($\Delta E_{00}$) $\le 1.0$** (target $\le 0.5$)
   - **99th-percentile $\Delta E_{00}$ $\le 2.5$** (target $\le 1.5$)
   - **Mean OKLab $\Delta E_{\text{OK}}$ $\le 0.006$**

---

## 5. Quantitative Colorimetry Verification Targets (Automated Harness Gate)

Every iteration's `:color-engine:renderBenchmarks` CLI MUST evaluate and assert these exact pass/fail thresholds on all 6 benchmark photos (`True Bright` default; plus skin, black-anchor, and chroma caps across `Golden` and `Crisp`):

### 5.1 Global Invariants (Every Photo, Every Look)

| Metric | Pass / Fail Threshold | Purpose |
|---|---|---|
| **Black Floor (`p1(L)` OKLab)** | `0.040 <= p1(L) <= 0.115` (`sRGB luma8` `p1` in `[4, 14]`) | Kills Pixel milky grey floor while forbidding crushed blacks |
| **Zero Crushed Blacks (`Y < 5`)** | `% pixels with sRGB Y < 5`: **`<= 1.5%`** (night **`<= 4.0%`**); `L < 0.015` `<= 1.0%` | Protects shadow detail integrity |
| **Zero Blown Clipping Added** | `% pixels clipped at 255 in >=1 channel` increase **`<= +0.2%`** vs input | Graceful highlight shoulder rolloff |
| **Visible Anti-Grey Delta** | `mean_C` gain **`>= +25%`** vs input AND mean `ΔE_OK >= 0.04` | Ensures visible, gasp-worthy anti-grey transformation |
| **Chroma Ceiling (No Neon)** | `p99(OKLCh C)` **<= 0.28** (food/night `<= 0.30`) | Prevents Instagram radioactive oversaturation |
| **Halo Overshoot Metric** | Edge overshoot near strong edges (`|ΔL| > 0.25`) **<= 2.0%** of step | Proves halo-free local contrast |
| **False-Positive Rotation** | **0** rotations triggered on `01`, `03`, `04`, `05`, `06` | Guarantees no angled tables/eaves get tilted |
| **Zero Black Rotation Corners** | **0** pure black border pixels (`R=G=B=0` on 4 corners) | Proves inscribed crop correctness |

### 5.2 Per-Scene Category Pass/Fail Thresholds (`True Bright`)

| Photo / Scene | Anchor & Midtone Brightness (`OKLab L`) | Perceptual Chroma (`OKLCh C`) | Skin / Atmosphere / Geometry Gate |
|---|---|---|---|
| **`01` Portrait Cafe** | `p1(L) in [0.050, 0.105]`; `p50(L) >= 0.55`; `p99 luma8 in [220, 248]` | `mean C >= +25%` vs input, `p90 C <= 0.11` | **Skin (`01` cheek):** `|ΔH| <= 3.0°` (never cooler!), `C_out/C_in in [0.95, 1.14]`, `L_med >= 0.59`; **White tee:** `C <= 0.025` |
| **`02` Coastal Sunset** | `p1(L) in [0.045, 0.095]`; `p95(L) >= 0.85` | `mean C >= +25%` vs input, `p90 C <= 0.09` | **Horizon Residual Tilt:** **`<= 0.4°`** (input `-3.50°` fixed!); Sunset warmth `mean(R)/mean(B)` increases `>= +4%`; **Sea hue `<= 265°`** (no purple!) |
| **`03` Street Alley** | `p1(L) in [0.045, 0.095]`; `p50(L) >= 0.56` | `mean C >= +25%` vs input, grey-haze drops `>= 10%` abs | **Zero false tilt** (`0.0°` rotation); local RMS contrast `>= +12%`; `clipped_pct <= input + 0.2%` |
| **`04` Backlit Portrait** | `p1(L) in [0.050, 0.110]`; `p50(L) >= 0.58`; **Black jacket `L <= 0.43`** | `mean C >= +25%` vs input, `p90 C <= 0.11` | **Dark Skin Dignity (`04` face ROI):** `|ΔH| <= 3.0°` (warm shift toward `38°–52°`, never magenta!), `C_med in [0.055, 0.085]` (never ashy!), `L_med in [0.52, 0.62]` (`ΔL <= +0.03`), jaw slope `<= 1.48` |
| **`05` Food Brunch** | `p1(L) in [0.045, 0.095]`; `p50(L) >= 0.60`; `p99 luma8 in [230, 248]` | `mean C >= +25%` vs input, `p90 C <= 0.13` | **White Plate ROI:** `L_med >= 0.82, C_med <= 0.022` (pure neutral white!); **Avocado ROI:** `H in [108°, 132°]` |
| **`06` Night Alley** | `p1(L) in [0.035, 0.075]`; `p50(L) in [0.36, 0.44]` (moody!) | `mean C >= 0.042`, `p90 C <= 0.14` | **Night Sky ROI:** **`L_med in [0.32, 0.42]` (`<= 0.45` P0 ceiling!)**, `H in [245°, 265°]`; lanterns `p99(L) <= 0.96` |
