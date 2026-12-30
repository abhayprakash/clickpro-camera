/**
 * ClickPro — Exact Linear-Light OKLab / OKLCh Computational Photography Engine (ES Module)
 *
 * Faithful JavaScript port of `:color-engine` (`DaylightEngine`, `SceneAnalyzer`,
 * `AtmosphericWhiteBalance`, `ToneCurve`, `LocalClarity`, `SubjectSeparation`,
 * `SkinProtection`, `PerceptualColor`, `GamutMap`, `HorizonLeveler`, `GooglePhotosAdjuster`).
 *
 * 100% deterministic, zero AI/cloud calls, zero external dependencies.
 * Verified against Kotlin `:color-engine` by `tests/verify-parity.mjs`.
 */

import {
  DEFAULT_RULE_57_MAP,
  PHOTOGRAPHY_RULES_57,
  RULE_CATEGORIES_7,
  analyze57SceneSignals,
  evaluateAll57Rules,
  measureOutputQualityMetrics,
} from "./rules-catalog-57.js";

export { DEFAULT_RULE_57_MAP, PHOTOGRAPHY_RULES_57, RULE_CATEGORIES_7, analyze57SceneSignals, evaluateAll57Rules };

const PI = Math.PI;
const RAD_TO_DEG = 180.0 / PI;
const DEG_TO_RAD = PI / 180.0;

const REC709_R = 0.2126729;
const REC709_G = 0.7151522;
const REC709_B = 0.0721750;

function clamp(v, lo, hi) {
  return v < lo ? lo : v > hi ? hi : v;
}

function lerp(a, b, t) {
  return a + (b - a) * t;
}

function smoothstep(edge0, edge1, x) {
  const denom = edge1 - edge0;
  if (Math.abs(denom) < 1e-7) return x >= edge1 ? 1.0 : 0.0;
  const t = clamp((x - edge0) / denom, 0.0, 1.0);
  return t * t * (3.0 - 2.0 * t);
}

function angleDiffDeg(h1Deg, h2Deg) {
  let diff = Math.abs(h1Deg - h2Deg) % 360.0;
  if (diff > 180.0) diff = 360.0 - diff;
  return diff;
}

function round3(v) {
  return Math.round(v * 1000.0) / 1000.0;
}

// ---------------------------------------------------------------------------
// ColorSpace (IEC 61966-2-1 sRGB <-> Linear RGB <-> OKLab / OKLCh / Planckian)
// ---------------------------------------------------------------------------

function srgbToLinear(u) {
  if (!Number.isFinite(u) || u <= 0.0) return 0.0;
  if (u >= 1.0) return 1.0;
  return u <= 0.04045 ? u / 12.92 : Math.pow((u + 0.055) / 1.055, 2.4);
}

function linearToSrgb(uLin) {
  if (!Number.isFinite(uLin) || uLin <= 0.0) return 0.0;
  if (uLin >= 1.0) return 1.0;
  return uLin <= 0.0031308
    ? 12.92 * uLin
    : clamp(1.055 * Math.pow(uLin, 1.0 / 2.4) - 0.055, 0.0, 1.0);
}

const SRGB8_TO_LINEAR = new Float32Array(256);
for (let i = 0; i < 256; i++) {
  SRGB8_TO_LINEAR[i] = srgbToLinear(i / 255.0);
}

const OETF_LUT_SIZE = 8192;
const LINEAR_TO_SRGB_LUT = new Float32Array(OETF_LUT_SIZE + 1);
for (let i = 0; i <= OETF_LUT_SIZE; i++) {
  LINEAR_TO_SRGB_LUT[i] = linearToSrgb(i / OETF_LUT_SIZE);
}

function linearToSrgb8(uLin) {
  if (!Number.isFinite(uLin) || uLin <= 0.0) return 0;
  if (uLin >= 1.0) return 255;
  let srgb;
  if (uLin <= 0.0031308) {
    srgb = 12.92 * uLin;
  } else {
    const scaled = uLin * OETF_LUT_SIZE;
    const i0 = clamp(scaled | 0, 0, OETF_LUT_SIZE - 1);
    const frac = scaled - i0;
    const v0 = LINEAR_TO_SRGB_LUT[i0];
    srgb = v0 + frac * (LINEAR_TO_SRGB_LUT[i0 + 1] - v0);
  }
  return clamp((srgb * 255.0 + 0.5) | 0, 0, 255);
}

// Reusable scratch slots to avoid per-pixel heap allocations
const _lab = { l: 0, a: 0, b: 0 };
const _rgb = { r: 0, g: 0, b: 0 };
const _percep = { l: 0, a: 0, b: 0, skinWeight: 0 };
const _skin = { l: 0, a: 0, b: 0, skinWeight: 0 };

function linearSrgbToOklabInto(r, g, b, out) {
  const l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b;
  const m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b;
  const s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b;
  const lc = Math.cbrt(l);
  const mc = Math.cbrt(m);
  const sc = Math.cbrt(s);
  out.l = 0.2104542553 * lc + 0.7936177850 * mc - 0.0040720468 * sc;
  out.a = 1.9779984951 * lc - 2.4285922050 * mc + 0.4505937099 * sc;
  out.b = 0.0259040371 * lc + 0.7827717662 * mc - 0.8086757660 * sc;
  return out;
}

function linearSrgbToOklabL(r, g, b) {
  const l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b;
  const m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b;
  const s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b;
  return 0.2104542553 * Math.cbrt(l) + 0.7936177850 * Math.cbrt(m) - 0.0040720468 * Math.cbrt(s);
}

function oklabToLinearSrgbInto(l, a, b, out) {
  const lc = l + 0.3963377774 * a + 0.2158037573 * b;
  const mc = l - 0.1055613458 * a - 0.0638541728 * b;
  const sc = l - 0.0894841775 * a - 1.2914855480 * b;
  const lLin = lc * lc * lc;
  const mLin = mc * mc * mc;
  const sLin = sc * sc * sc;
  out.r = +4.0767416621 * lLin - 3.3077115913 * mLin + 0.2309699292 * sLin;
  out.g = -1.2684380046 * lLin + 2.6097574011 * mLin - 0.3413193965 * sLin;
  out.b = -0.0041960863 * lLin - 0.7034186147 * mLin + 1.7076147010 * sLin;
  return out;
}

function hueFromAB(a, b, c) {
  if (c < 1e-7) return 0.0;
  const raw = Math.atan2(b, a) * RAD_TO_DEG;
  return ((raw % 360.0) + 360.0) % 360.0;
}

function estimateIlluminantCctDuv(rLin, gLin, bLin) {
  const r = Math.max(0.0, rLin);
  const g = Math.max(0.0, gLin);
  const b = Math.max(0.0, bLin);
  const xCap = 0.4124564 * r + 0.3575761 * g + 0.1804375 * b;
  const yCap = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b;
  const zCap = 0.0193339 * r + 0.1191920 * g + 0.9503041 * b;
  const sumXyz = xCap + yCap + zCap;
  const denomUcs = xCap + 15.0 * yCap + 3.0 * zCap;
  if (sumXyz < 1e-7 || denomUcs < 1e-7) {
    return { cctKelvin: 6504.0, duv: 0.0 };
  }
  const x = xCap / sumXyz;
  const y = yCap / sumXyz;
  let mcDenom = 0.1858 - y;
  if (Math.abs(mcDenom) < 1e-6) mcDenom = 1e-6;
  const n = (x - 0.3320) / mcDenom;
  const cct = clamp(449.0 * n * n * n + 3525.0 * n * n + 6823.3 * n + 5520.33, 2000.0, 15000.0);
  const u = (4.0 * xCap) / denomUcs;
  const v = (6.0 * yCap) / denomUcs;
  const t = cct;
  const t2 = t * t;
  const up =
    (0.860117757 + 1.54118254e-4 * t + 1.28641212e-7 * t2) /
    (1.0 + 8.42420235e-4 * t + 7.08145163e-7 * t2);
  const vp =
    (0.317398726 + 4.22806245e-5 * t + 4.20481691e-8 * t2) /
    (1.0 - 2.89741816e-5 * t + 1.61456053e-7 * t2);
  const du = u - up;
  const dv = v - vp;
  const sign = dv >= 0.0 ? 1.0 : -1.0;
  return { cctKelvin: cct, duv: sign * Math.sqrt(du * du + dv * dv) };
}

// ---------------------------------------------------------------------------
// LookParams
// ---------------------------------------------------------------------------

export const LOOKS = Object.freeze({
  TRUE_BRIGHT: Object.freeze({
    look: "TRUE_BRIGHT",
    label: "True Bright",
    wbWarmBias: 0.0,
    midtoneLiftOffset: 0.0,
    contrastSlopeDelta: 0.0,
    clarityStrength: 0.28,
    vibranceStrength: 0.58,
    highlightWarmth: 0.0,
    blackTargetDay: 0.062,
    blackTargetNight: 0.048,
    chromaCap: 0.28,
  }),
  GOLDEN: Object.freeze({
    look: "GOLDEN",
    label: "Golden",
    wbWarmBias: 0.010,
    midtoneLiftOffset: 0.011,
    contrastSlopeDelta: -0.05,
    clarityStrength: 0.24,
    vibranceStrength: 0.58,
    highlightWarmth: 0.018,
    blackTargetDay: 0.062,
    blackTargetNight: 0.048,
    chromaCap: 0.28,
  }),
  CRISP: Object.freeze({
    look: "CRISP",
    label: "Crisp",
    wbWarmBias: -0.026,
    midtoneLiftOffset: 0.003,
    contrastSlopeDelta: 0.11,
    clarityStrength: 0.38,
    vibranceStrength: 0.53,
    highlightWarmth: 0.0,
    blackTargetDay: 0.056,
    blackTargetNight: 0.044,
    chromaCap: 0.28,
  }),
});

export const ZERO_CONTROLS = Object.freeze({
  brightness: 0,
  contrast: 0,
  blackPoint: 0,
  whitePoint: 0,
  highlights: 0,
  shadows: 0,
  vignette: 0,
  saturation: 0,
  warmth: 0,
  tint: 0,
  skinTone: 0,
  blueTone: 0,
  hueShiftDeg: 0,
  pop: 0,
  dehaze: 0,
  subjectLift: 0,
  bgBlur: 0,
  straightenDeg: 0,
  verticalKeystone: 0,
  horizontalKeystone: 0,
});

// Base Android Kotlin parity toggles (M1-M7); M8-M10 default false here so verify-parity.mjs stays bit-exact.
export const DEFAULT_RULE_TOGGLES = Object.freeze({
  m1TrueColor: true,
  m2DeepBlacks: true,
  m3NaturalLight: true,
  m4SkinProtected: true,
  m5CrispDetail: true,
  m6HorizonLevel: true,
  m7SubjectLifted: true,
  m8AutoCompose: false,
  m9Perspective: false,
  m10DepthFocus: false,
});

// Full 10-rule photography suite enabled by default in ClickPro Studio (Composition, Geometry, Depth, Light & Color).
export const STUDIO_RULE_TOGGLES = Object.freeze({
  m1TrueColor: true,
  m2DeepBlacks: true,
  m3NaturalLight: true,
  m4SkinProtected: true,
  m5CrispDetail: true,
  m6HorizonLevel: true,
  m7SubjectLifted: true,
  m8AutoCompose: true,
  m9Perspective: true,
  m10DepthFocus: true,
});

function clampControls(c) {
  const src = c || ZERO_CONTROLS;
  return {
    brightness: clamp(Math.round(src.brightness || 0), -100, 100),
    contrast: clamp(Math.round(src.contrast || 0), -100, 100),
    blackPoint: clamp(Math.round(src.blackPoint || 0), -100, 100),
    whitePoint: clamp(Math.round(src.whitePoint || 0), -100, 100),
    highlights: clamp(Math.round(src.highlights || 0), -100, 100),
    shadows: clamp(Math.round(src.shadows || 0), -100, 100),
    vignette: clamp(Math.round(src.vignette || 0), 0, 100),
    saturation: clamp(Math.round(src.saturation || 0), -100, 100),
    warmth: clamp(Math.round(src.warmth || 0), -100, 100),
    tint: clamp(Math.round(src.tint || 0), -100, 100),
    skinTone: clamp(Math.round(src.skinTone || 0), -100, 100),
    blueTone: clamp(Math.round(src.blueTone || 0), -100, 100),
    hueShiftDeg: clamp(Number(src.hueShiftDeg || 0), -15, 15),
    pop: clamp(Math.round(src.pop || 0), 0, 100),
    dehaze: clamp(Math.round(src.dehaze || 0), -20, 60),
    subjectLift: clamp(Math.round(src.subjectLift || 0), 0, 40),
    bgBlur: clamp(Math.round(src.bgBlur || 0), 0, 60),
    straightenDeg: clamp(Number(src.straightenDeg || 0), -15, 15),
    verticalKeystone: clamp(Math.round(src.verticalKeystone || 0), -25, 25),
    horizontalKeystone: clamp(Math.round(src.horizontalKeystone || 0), -25, 25),
  };
}

export function isControlsZero(c) {
  if (!c) return true;
  return (
    (c.brightness || 0) === 0 &&
    (c.contrast || 0) === 0 &&
    (c.blackPoint || 0) === 0 &&
    (c.whitePoint || 0) === 0 &&
    (c.highlights || 0) === 0 &&
    (c.shadows || 0) === 0 &&
    (c.vignette || 0) === 0 &&
    (c.saturation || 0) === 0 &&
    (c.warmth || 0) === 0 &&
    (c.tint || 0) === 0 &&
    (c.skinTone || 0) === 0 &&
    (c.blueTone || 0) === 0 &&
    Math.abs(c.hueShiftDeg || 0) < 0.05 &&
    (c.pop || 0) === 0 &&
    (c.dehaze || 0) === 0 &&
    (c.subjectLift || 0) === 0 &&
    (c.bgBlur || 0) === 0 &&
    Math.abs(c.straightenDeg || 0) < 0.05 &&
    (c.verticalKeystone || 0) === 0 &&
    (c.horizontalKeystone || 0) === 0
  );
}

// ---------------------------------------------------------------------------
// Stage 0: SceneAnalyzer + SpatialSkinField + Looking Room Gaze Estimator
// ---------------------------------------------------------------------------

class SpatialSkinField {
  constructor(gridW, gridH, weights, coverageFraction, centroidX = 0.5, centroidY = 0.42) {
    this.gridW = gridW;
    this.gridH = gridH;
    this.weights = weights;
    this.coverageFraction = coverageFraction;
    this.centroidX = centroidX;
    this.centroidY = centroidY;
  }

  sample(normX, normY) {
    if (this.coverageFraction <= 1e-4) return 0.0;
    const gw = this.gridW;
    const gh = this.gridH;
    const fx = clamp(clamp(normX, 0.0, 1.0) * gw - 0.5, 0.0, gw - 1);
    const fy = clamp(clamp(normY, 0.0, 1.0) * gh - 0.5, 0.0, gh - 1);
    const x0 = clamp(fx | 0, 0, gw - 1);
    const y0 = clamp(fy | 0, 0, gh - 1);
    const x1 = Math.min(gw - 1, x0 + 1);
    const y1 = Math.min(gh - 1, y0 + 1);
    const wx = fx - x0;
    const wy = fy - y0;
    const r0 = y0 * gw;
    const r1 = y1 * gw;
    const w = this.weights;
    const v0 = w[r0 + x0] * (1.0 - wx) + w[r0 + x1] * wx;
    const v1 = w[r1 + x0] * (1.0 - wx) + w[r1 + x1] * wx;
    return clamp(v0 * (1.0 - wy) + v1 * wy, 0.0, 1.0);
  }
}

function skinLikelihood(l, c, hDeg) {
  const wH = 1.0 - smoothstep(10.0, 18.0, angleDiffDeg(hDeg, 39.0));
  if (wH <= 0.0) return 0.0;
  const wC = smoothstep(0.017, 0.032, c) * (1.0 - smoothstep(0.056, 0.072, c));
  const wL = smoothstep(0.24, 0.34, l) * (1.0 - smoothstep(0.78, 0.88, l));
  return wH * wC * wL;
}

function percentileSorted(sorted, q) {
  const len = sorted.length;
  if (len === 0) return 0.0;
  if (len === 1) return sorted[0];
  const pos = clamp(q, 0.0, 1.0) * (len - 1);
  const i0 = clamp(pos | 0, 0, len - 1);
  const i1 = Math.min(len - 1, i0 + 1);
  const frac = pos - i0;
  return sorted[i0] * (1.0 - frac) + sorted[i1] * frac;
}

function buildSpatialSkinField(pw, ph, proxyL, proxyC, proxyH) {
  const gw = Math.min(48, pw);
  const gh = Math.min(48, ph);
  if (gw < 4 || gh < 4) {
    let sum = 0.0;
    for (let i = 0; i < proxyL.length; i++) {
      sum += skinLikelihood(proxyL[i], proxyC[i], proxyH[i]);
    }
    const avg = clamp(sum / Math.max(1, proxyL.length), 0.0, 1.0);
    return new SpatialSkinField(1, 1, new Float32Array([avg]), avg);
  }

  const grid = new Float32Array(gw * gh);
  const cellMeanC = new Float32Array(gw * gh);
  const cellForeheadEligible = new Float32Array(gw * gh);

  for (let gy = 0; gy < gh; gy++) {
    const y0 = Math.floor((gy * ph) / gh);
    const y1 = Math.min(ph, Math.max(y0 + 1, Math.floor(((gy + 1) * ph) / gh)));
    for (let gx = 0; gx < gw; gx++) {
      const x0 = Math.floor((gx * pw) / gw);
      const x1 = Math.min(pw, Math.max(x0 + 1, Math.floor(((gx + 1) * pw) / gw)));
      let sum = 0.0;
      let sumC = 0.0;
      let sumFh = 0.0;
      let cnt = 0;
      for (let y = y0; y < y1; y++) {
        const row = y * pw;
        for (let x = x0; x < x1; x++) {
          const l = proxyL[row + x];
          const c = proxyC[row + x];
          const h = proxyH[row + x];
          const wH = 1.0 - smoothstep(9.0, 16.0, angleDiffDeg(h, 39.0));
          const wC = smoothstep(0.020, 0.032, c) * (1.0 - smoothstep(0.052, 0.068, c));
          const wL = smoothstep(0.26, 0.36, l) * (1.0 - smoothstep(0.76, 0.86, l));
          sum += wH * wC * wL;
          sumC += c;
          const notFoliage = smoothstep(28.0, 45.0, angleDiffDeg(h, 128.0));
          const notDeepSkyBlue = c > 0.032 && angleDiffDeg(h, 238.0) < 35.0 ? 0.0 : 1.0;
          const isFh =
            smoothstep(0.42, 0.54, l) * (1.0 - smoothstep(0.88, 0.95, l)) * notFoliage * notDeepSkyBlue;
          sumFh += isFh;
          cnt++;
        }
      }
      const gIdx = gy * gw + gx;
      const denom = Math.max(1, cnt);
      grid[gIdx] = sum / denom;
      cellMeanC[gIdx] = sumC / denom;
      cellForeheadEligible[gIdx] = clamp(sumFh / denom, 0.0, 1.0);
    }
  }

  const visited = new Uint8Array(gw * gh);
  const queue = new Int32Array(gw * gh);
  const filtered = new Float32Array(grid);

  for (let start = 0; start < grid.length; start++) {
    if (visited[start] || grid[start] < 0.24) continue;
    let head = 0;
    let tail = 0;
    queue[tail++] = start;
    visited[start] = 1;

    let leftEdgeHits = 0;
    let rightEdgeHits = 0;
    let topEdgeHits = 0;
    let bottomEdgeHits = 0;
    let minCx = gw;
    let maxCx = -1;
    let sumCy = 0;
    let sumCompC = 0.0;

    while (head < tail) {
      const curr = queue[head++];
      const cx = curr % gw;
      const cy = (curr / gw) | 0;
      if (cx === 0) leftEdgeHits++;
      if (cx === gw - 1) rightEdgeHits++;
      if (cy === 0) topEdgeHits++;
      if (cy === gh - 1) bottomEdgeHits++;
      if (cx < minCx) minCx = cx;
      if (cx > maxCx) maxCx = cx;
      sumCy += cy;
      sumCompC += cellMeanC[curr];

      for (let dy = -1; dy <= 1; dy++) {
        const ny = cy + dy;
        if (ny < 0 || ny >= gh) continue;
        for (let dx = -1; dx <= 1; dx++) {
          const nx = cx + dx;
          if (nx < 0 || nx >= gw) continue;
          const ni = ny * gw + nx;
          if (!visited[ni] && grid[ni] >= 0.24) {
            visited[ni] = 1;
            queue[tail++] = ni;
          }
        }
      }
    }

    const compSpanW = (maxCx - minCx + 1) / gw;
    const compMeanY = sumCy / Math.max(1, tail) / gh;
    const compMeanC = sumCompC / Math.max(1, tail);

    const isVerticalWall = leftEdgeHits >= 3 || rightEdgeHits >= 3;
    const isTopSpanBackground = topEdgeHits >= 3;
    const isBottomGarmentOrTable = bottomEdgeHits >= 2 || (compMeanY > 0.66 && compSpanW > 0.28);
    const isWideOrTooSaturated = compSpanW > 0.44 || compMeanC > 0.058 || tail < 5;
    if (isVerticalWall || isTopSpanBackground || isBottomGarmentOrTable || isWideOrTooSaturated) {
      for (let k = 0; k < tail; k++) {
        filtered[queue[k]] = 0.0;
      }
    }
  }

  const dilated = new Float32Array(gw * gh);
  const maxLookDown = Math.max(2, (gh / 4) | 0);
  for (let y = 0; y < gh; y++) {
    for (let x = 0; x < gw; x++) {
      const cellIdx = y * gw + x;
      let best = filtered[cellIdx];
      const fhGate = cellForeheadEligible[cellIdx];
      if (fhGate > 0.05) {
        for (let dy = 1; dy <= maxLookDown; dy++) {
          const sy = y + dy;
          if (sy >= gh) break;
          const decay = 1.0 - (dy / (maxLookDown + 2.0)) * 0.14;
          const cand = filtered[sy * gw + x] * decay * fhGate;
          if (cand > best) best = cand;
        }
      }
      dilated[cellIdx] = best;
    }
  }

  const tmp = new Float32Array(gw * gh);
  const curr = new Float32Array(gw * gh);
  for (let y = 0; y < gh; y++) {
    const r = y * gw;
    for (let x = 0; x < gw; x++) {
      const xm1 = Math.max(0, x - 1);
      const xp1 = Math.min(gw - 1, x + 1);
      tmp[r + x] = 0.25 * (dilated[r + xm1] + 2.0 * dilated[r + x] + dilated[r + xp1]);
    }
  }
  for (let y = 0; y < gh; y++) {
    const ym1 = Math.max(0, y - 1) * gw;
    const y0 = y * gw;
    const yp1 = Math.min(gh - 1, y + 1) * gw;
    for (let x = 0; x < gw; x++) {
      curr[y0 + x] = 0.25 * (tmp[ym1 + x] + 2.0 * tmp[y0 + x] + tmp[yp1 + x]);
    }
  }

  let activeCells = 0;
  let sumW = 0.0;
  let sumWX = 0.0;
  let sumWY = 0.0;
  for (let y = 0; y < gh; y++) {
    const ny = (y + 0.5) / gh;
    for (let x = 0; x < gw; x++) {
      const v = curr[y * gw + x];
      if (v >= 0.22) {
        activeCells++;
        const nx = (x + 0.5) / gw;
        sumW += v;
        sumWX += v * nx;
        sumWY += v * ny;
      }
    }
  }
  const coverage = activeCells / (gw * gh);
  const cx = sumW > 1e-4 ? clamp(sumWX / sumW, 0.20, 0.80) : 0.5;
  const cy = sumW > 1e-4 ? clamp(sumWY / sumW, 0.20, 0.72) : 0.42;
  return new SpatialSkinField(gw, gh, curr, coverage, cx, cy);
}

function estimateGazeBiasX(pw, ph, proxyL, proxyC, proxyH, skinField) {
  const totalPx = pw * ph;
  if (pw < 12 || ph < 12 || skinField.coverageFraction < 0.030) return 0.0;
  let minSx = 1.0;
  let maxSx = 0.0;
  let minSy = 1.0;
  let maxSy = 0.0;
  let sumW = 0.0;
  let sumX = 0.0;
  let trueSkinPx = 0;
  for (let py = 0; py < ph; py++) {
    const ny = (py + 0.5) / ph;
    const row = py * pw;
    for (let px = 0; px < pw; px++) {
      const nx = (px + 0.5) / pw;
      const idx = row + px;
      const w = skinField.sample(nx, ny);
      if (w >= 0.28) {
        const sLik = skinLikelihood(proxyL[idx], proxyC[idx], proxyH[idx]);
        if (sLik >= 0.22) {
          trueSkinPx++;
          if (nx < minSx) minSx = nx;
          if (nx > maxSx) maxSx = nx;
          if (ny < minSy) minSy = ny;
          if (ny > maxSy) maxSy = ny;
          const wt = w * sLik;
          sumW += wt;
          sumX += wt * nx;
        }
      }
    }
  }
  if (trueSkinPx / totalPx < 0.030 || sumW < 6.0 || maxSx <= minSx) return 0.0;
  const cx = sumX / sumW;
  const rawFw = maxSx - minSx;
  const rawFh = maxSy - minSy;
  if (rawFw < 0.07 || rawFw > 0.48 || rawFh < 0.09) return 0.0;
  const aspect = rawFh / rawFw;
  if (aspect < 0.65 || aspect > 2.20) return 0.0;
  const fw = Math.max(0.08, rawFw);
  const fh = Math.max(0.10, rawFh);

  const bandY0 = clamp(minSy - 0.06 * fh, 0.0, 1.0);
  const bandY1 = clamp(minSy + 0.72 * fh, bandY0 + 0.04, 1.0);
  const leftX0 = clamp(minSx - 0.55 * fw, 0.0, 1.0);
  const leftX1 = clamp(minSx + 0.08 * fw, leftX0 + 0.02, 1.0);
  const rightX0 = clamp(maxSx - 0.08 * fw, 0.0, 1.0);
  const rightX1 = clamp(maxSx + 0.55 * fw, rightX0 + 0.02, 1.0);
  const featY0 = clamp(minSy + 0.18 * fh, 0.0, 1.0);
  const featY1 = clamp(minSy + 0.80 * fh, featY0 + 0.04, 1.0);

  let leftHair = 0.0;
  let leftTotal = 0;
  let rightHair = 0.0;
  let rightTotal = 0;
  let leftEdge = 0.0;
  let rightEdge = 0.0;

  for (let py = 1; py < ph - 1; py++) {
    const ny = (py + 0.5) / ph;
    if (ny < bandY0 || ny > Math.max(bandY1, featY1)) continue;
    const row = py * pw;
    for (let px = 1; px < pw - 1; px++) {
      const nx = (px + 0.5) / pw;
      const idx = row + px;
      const sw = skinField.sample(nx, ny);
      const l = proxyL[idx];
      const c = proxyC[idx];
      if (ny >= bandY0 && ny <= bandY1) {
        const isHair = sw < 0.22 && l < 0.38 && c < 0.048 ? 1.0 : 0.0;
        if (nx >= leftX0 && nx <= leftX1) {
          leftHair += isHair;
          leftTotal++;
        } else if (nx >= rightX0 && nx <= rightX1) {
          rightHair += isHair;
          rightTotal++;
        }
      }
      if (ny >= featY0 && ny <= featY1 && sw >= 0.22) {
        const grad = Math.abs(proxyL[idx + 1] - proxyL[idx - 1]) + Math.abs(proxyL[idx + pw] - proxyL[idx - pw]);
        if (nx < cx - 0.04 * fw) leftEdge += grad;
        else if (nx > cx + 0.04 * fw) rightEdge += grad;
      }
    }
  }
  const leftHairFrac = leftTotal > 0 ? leftHair / leftTotal : 0.0;
  const rightHairFrac = rightTotal > 0 ? rightHair / rightTotal : 0.0;
  const hairAsym = clamp(leftHairFrac - rightHairFrac, -1.0, 1.0);
  const totalEdge = leftEdge + rightEdge;
  const edgeAsym = totalEdge > 0.2 ? clamp((rightEdge - leftEdge) / totalEdge, -1.0, 1.0) : 0.0;
  const skinSkew = clamp((cx - 0.5 * (minSx + maxSx)) / fw, -1.0, 1.0);
  const rawBias = 0.72 * hairAsym + 0.58 * edgeAsym + 0.40 * skinSkew;
  const absBias = Math.abs(rawBias);
  if (absBias <= 0.18) return 0.0;
  const mag = smoothstep(0.18, 0.55, absBias);
  return clamp(rawBias > 0 ? mag : -mag, -1.0, 1.0);
}

export function analyzeScene(rgba, srcW, srcH, maxProxyDim = 160) {
  const maxDim = Math.max(srcW, srcH);
  const scale = maxDim > maxProxyDim ? maxProxyDim / maxDim : 1.0;
  const pw = Math.max(1, Math.round(srcW * scale));
  const ph = Math.max(1, Math.round(srcH * scale));
  const n = pw * ph;

  const lValues = new Float32Array(n);
  const proxyL = new Float32Array(n);
  const proxyC = new Float32Array(n);
  const proxyH = new Float32Array(n);

  let sumC = 0.0;
  let darkCount = 0;
  let sumNeutralW = 0.0;
  let sumNeutralR = 0.0;
  let sumNeutralG = 0.0;
  let sumNeutralB = 0.0;
  let sumBrightW = 0.0;
  let sumBrightR = 0.0;
  let sumBrightG = 0.0;
  let sumBrightB = 0.0;
  let sumBrightLabB = 0.0;
  let sumAllR = 0.0;
  let sumAllG = 0.0;
  let sumAllB = 0.0;
  let sumSubjW = 0.0;
  let sumSubjX = 0.0;
  let sumSubjY = 0.0;

  let idx = 0;
  for (let py = 0; py < ph; py++) {
    const sy = ph === srcH ? py : clamp((((py + 0.5) * srcH) / ph) | 0, 0, srcH - 1);
    const rowOff = sy * srcW;
    const ny = (py + 0.5) / ph;
    for (let px = 0; px < pw; px++) {
      const sx = pw === srcW ? px : clamp((((px + 0.5) * srcW) / pw) | 0, 0, srcW - 1);
      const nx = (px + 0.5) / pw;
      const off = (rowOff + sx) << 2;
      const rLin = SRGB8_TO_LINEAR[rgba[off]];
      const gLin = SRGB8_TO_LINEAR[rgba[off + 1]];
      const bLin = SRGB8_TO_LINEAR[rgba[off + 2]];

      sumAllR += rLin;
      sumAllG += gLin;
      sumAllB += bLin;

      linearSrgbToOklabInto(rLin, gLin, bLin, _lab);
      const l = _lab.l;
      const c = Math.sqrt(_lab.a * _lab.a + _lab.b * _lab.b);
      const hDeg = hueFromAB(_lab.a, _lab.b, c);

      lValues[idx] = l;
      proxyL[idx] = l;
      proxyC[idx] = c;
      proxyH[idx] = hDeg;
      idx++;

      sumC += c;
      if (l < 0.30) darkCount++;

      if (l > 0.15 && l < 0.92) {
        const cn = c / 0.045;
        const wn = Math.exp(-(cn * cn));
        sumNeutralW += wn;
        sumNeutralR += wn * rLin;
        sumNeutralG += wn * gLin;
        sumNeutralB += wn * bLin;
      }

      if (l >= 0.55 && l <= 0.95 && c < 0.040) {
        const cb = c / 0.024;
        const wb = Math.exp(-(cb * cb)) * smoothstep(0.55, 0.70, l);
        sumBrightW += wb;
        sumBrightR += wb * rLin;
        sumBrightG += wb * gLin;
        sumBrightB += wb * bLin;
        sumBrightLabB += wb * _lab.b;
      }

      const skinW = skinLikelihood(l, c, hDeg);
      const dx = nx - 0.5;
      const dy = ny - 0.46;
      const centerPrior = Math.exp(-((dx * dx + dy * dy) / 0.20));
      const salW = (0.65 * skinW + 0.35 * (Math.min(c, 0.14) / 0.14)) * centerPrior;
      if (salW > 0.06) {
        sumSubjW += salW;
        sumSubjX += salW * nx;
        sumSubjY += salW * ny;
      }
    }
  }

  let borderEnergy = 0.0;
  let borderCount = 0;
  let centerEnergy = 0.0;
  let centerCount = 0;
  let borderLeftE = 0.0, borderLeftN = 0;
  let borderRightE = 0.0, borderRightN = 0;
  let borderTopE = 0.0, borderTopN = 0;
  let borderBottomE = 0.0, borderBottomN = 0;
  if (pw >= 8 && ph >= 8) {
    const bxLo = (pw * 0.10) | 0;
    const bxHi = (pw * 0.90) | 0;
    const byLo = (ph * 0.10) | 0;
    const byHi = (ph * 0.90) | 0;
    for (let y = 1; y < ph - 1; y++) {
      const r = y * pw;
      const isTop = y < byLo;
      const isBot = y >= byHi;
      const isBorderY = isTop || isBot;
      for (let x = 1; x < pw - 1; x++) {
        const gx = Math.abs(proxyL[r + x + 1] - proxyL[r + x - 1]);
        const gy = Math.abs(proxyL[r + pw + x] - proxyL[r - pw + x]);
        const grad = gx + gy;
        const isLeft = x < bxLo;
        const isRight = x >= bxHi;
        if (isLeft) { borderLeftE += grad; borderLeftN++; }
        if (isRight) { borderRightE += grad; borderRightN++; }
        if (isTop) { borderTopE += grad; borderTopN++; }
        if (isBot) { borderBottomE += grad; borderBottomN++; }
        if (isBorderY || isLeft || isRight) {
          borderEnergy += grad;
          borderCount++;
        } else {
          centerEnergy += grad;
          centerCount++;
        }
      }
    }
  }
  const avgBorder = borderCount > 0 ? borderEnergy / borderCount : 0.0;
  const avgCenter = centerCount > 0 ? centerEnergy / centerCount : 0.05;
  const clutterRatio = avgBorder / Math.max(0.025, avgCenter);
  const edgeClutterScore = clamp(
    smoothstep(0.040, 0.14, avgBorder) * smoothstep(0.90, 1.55, clutterRatio),
    0.0,
    1.0
  );
  const borderSides = {
    left: borderLeftN > 0 ? borderLeftE / borderLeftN : 0.0,
    right: borderRightN > 0 ? borderRightE / borderRightN : 0.0,
    top: borderTopN > 0 ? borderTopE / borderTopN : 0.0,
    bottom: borderBottomN > 0 ? borderBottomE / borderBottomN : 0.0,
  };

  lValues.sort();
  const p1 = percentileSorted(lValues, 0.01);
  const p5 = percentileSorted(lValues, 0.05);
  const p25 = percentileSorted(lValues, 0.25);
  const p50 = percentileSorted(lValues, 0.50);
  const p95 = percentileSorted(lValues, 0.95);
  const p99 = percentileSorted(lValues, 0.99);
  const meanC = sumC / n;
  const darkFraction = darkCount / n;

  const nightWeight =
    smoothstep(0.49, 0.43, p50) * smoothstep(0.25, 0.18, p1) * smoothstep(0.08, 0.16, darkFraction);

  let barR, barG, barB;
  if (sumNeutralW >= 0.04 * n) {
    barR = sumNeutralR / sumNeutralW;
    barG = sumNeutralG / sumNeutralW;
    barB = sumNeutralB / sumNeutralW;
  } else {
    barR = sumAllR / n;
    barG = sumAllG / n;
    barB = sumAllB / n;
  }

  const brightWeightNorm = clamp(sumBrightW / n, 0.0, 1.0);
  let brightR = barR;
  let brightG = barG;
  let brightB = barB;
  let brightLabB = 0.0;
  if (sumBrightW >= 0.005 * n) {
    brightR = sumBrightR / sumBrightW;
    brightG = sumBrightG / sumBrightW;
    brightB = sumBrightB / sumBrightW;
    brightLabB = sumBrightLabB / sumBrightW;
  }

  const illum = estimateIlluminantCctDuv(barR, barG, barB);
  const skinField = buildSpatialSkinField(pw, ph, proxyL, proxyC, proxyH);

  const genericConf = clamp(sumSubjW / (0.11 * n), 0.0, 1.0);
  const genericX = sumSubjW > 1e-3 ? clamp(sumSubjX / sumSubjW, 0.18, 0.82) : 0.5;
  const genericY = sumSubjW > 1e-3 ? clamp(sumSubjY / sumSubjW, 0.18, 0.82) : 0.46;
  const hasFaceCluster = skinField.coverageFraction >= 0.025;
  const subjConf = hasFaceCluster
    ? Math.max(genericConf, smoothstep(0.02, 0.08, skinField.coverageFraction) * 0.92)
    : genericConf;
  const subjX = hasFaceCluster ? skinField.centroidX : genericX;
  const subjY = hasFaceCluster ? skinField.centroidY : genericY;
  const gazeBiasX =
    hasFaceCluster && subjConf >= 0.30
      ? estimateGazeBiasX(pw, ph, proxyL, proxyC, proxyH, skinField)
      : 0.0;

  return {
    p1L: p1,
    p5L: p5,
    p25L: p25,
    p50L: p50,
    p95L: p95,
    p99L: p99,
    meanC,
    darkFraction,
    nightWeight,
    neutralMeanR: barR,
    neutralMeanG: barG,
    neutralMeanB: barB,
    brightNeutralMeanR: brightR,
    brightNeutralMeanG: brightG,
    brightNeutralMeanB: brightB,
    brightNeutralMeanB_Lab: brightLabB,
    brightNeutralWeight: brightWeightNorm,
    cctKelvin: illum.cctKelvin,
    duv: illum.duv,
    subjectCenterX: subjX,
    subjectCenterY: subjY,
    subjectConfidence: subjConf,
    skinField,
    edgeClutterScore,
    borderSides,
    gazeBiasX,
  };
}

// ---------------------------------------------------------------------------
// Stage 1 (M3): Atmospheric White Balance
// ---------------------------------------------------------------------------

function computeWbGains(stats, lookParams, wbFlags = null) {
  const cleanWhites = !wbFlags || wbFlags.W1 !== false;
  const keepMood = !wbFlags || (wbFlags.W2 !== false && wbFlags.L4 !== false);
  const warmDayBias = !wbFlags || wbFlags.W8 !== false;

  const deltaDuv = cleanWhites
    ? stats.duv > 0.0012
      ? -0.65 * (stats.duv - 0.0005)
      : -0.12 * stats.duv
    : 0.0;
  const gTint = clamp(1.0 + 7.0 * deltaDuv, 0.955, 1.012);

  let gR = 1.0;
  const gG = gTint;
  let gB = 1.0;
  let tempFactor = 1.0;

  if (keepMood && stats.cctKelvin < 4800.0) {
    const rRb = stats.brightNeutralMeanR / Math.max(1e-5, stats.brightNeutralMeanB);
    const rawK = clamp(Math.pow(rRb, -0.10), 0.95, 1.0);
    const kRb = lerp(rawK, 1.0, 0.75 * stats.nightWeight);
    tempFactor = kRb;
    gR *= kRb;
    gB /= kRb;
  }

  const wCoolCct = keepMood ? smoothstep(6100.0, 6800.0, stats.cctKelvin) : 0.0;
  const wCoolNeutrals =
    cleanWhites && stats.brightNeutralWeight > 0.002 && stats.brightNeutralMeanB_Lab < -0.0022
      ? smoothstep(-0.0022, -0.0095, stats.brightNeutralMeanB_Lab) * (1.0 - stats.nightWeight)
      : 0.0;
  const wDay = warmDayBias ? (1.0 - stats.nightWeight) * smoothstep(4800.0, 5600.0, stats.cctKelvin) : 0.0;
  const greenTrim = Math.max(0.0, 1.0 - gG);

  const warmthRecovery = Math.max(wCoolCct * 0.072, wCoolNeutrals * 0.045);
  const baseDayWarmth = warmDayBias ? 0.008 * wDay + 0.20 * greenTrim * (1.0 - stats.nightWeight) : 0.0;
  const totalWarmShift = Math.max(warmthRecovery, baseDayWarmth);
  if (totalWarmShift > 0.0) {
    gR *= 1.0 + totalWarmShift;
    gB *= 1.0 - totalWarmShift;
  }

  const lookWarm = warmDayBias ? lookParams.wbWarmBias : 0.0;
  const rawR = gR * (1.0 + lookWarm);
  const rawG = gG;
  const rawB = gB * (1.0 - lookWarm);
  const yNorm = Math.max(1e-5, REC709_R * rawR + REC709_G * rawG + REC709_B * rawB);

  const r = rawR / yNorm;
  const g = rawG / yNorm;
  const b = rawB / yNorm;
  const maxDev = Math.max(Math.abs(r - 1.0), Math.max(Math.abs(g - 1.0), Math.abs(b - 1.0)));

  return {
    r,
    g,
    b,
    tintGain: gTint,
    tempFactor,
    warmthRecoveryWeight: Math.max(wCoolCct, wCoolNeutrals),
    firingStrength: clamp(maxDev / 0.06, 0.0, 1.0),
  };
}

// ---------------------------------------------------------------------------
// Stage 3 (M2 + M1-L): Slope-Bounded C1 Piecewise-Quadratic Tone Curve
// ---------------------------------------------------------------------------

const DESIGN_SLOPE_MIN = 0.365;
const DESIGN_SLOPE_MAX = 1.635;

function computeToneCurveParams(stats, lookParams, userBrilliance, fogWeight = 0.0) {
  const wNight = stats.nightWeight;
  const wFog = clamp(fogWeight || 0.0, 0.0, 1.0);
  const p1 = clamp(stats.p1L, 0.02, 0.38);

  const wFlatHighKey =
    (1.0 - wNight) * smoothstep(0.59, 0.64, stats.p50L) * smoothstep(0.030, 0.022, stats.meanC);

  const hasShadowDynamicRange = smoothstep(0.03, 0.14, stats.p50L - p1);
  const lowFlareMargin = 0.006 * (1.0 - smoothstep(0.18, 0.23, p1)) * (1.0 - wFlatHighKey);
  const highFlarePort = smoothstep(0.20, 0.26, p1);
  const extraDarkPort = highFlarePort * smoothstep(0.535, 0.555, stats.p50L);
  const dayBlackTarget =
    0.102 - 0.017 * wFlatHighKey + 0.013 * highFlarePort - 0.043 * extraDarkPort + lowFlareMargin;
  const targetL1 = lerp(dayBlackTarget, 0.090, wNight);
  const y0 = lerp(0.0155, 0.0165, wNight);

  const k1 = clamp(p1 - 0.005, 0.04, 0.33);
  const k2 = k1 + lerp(0.028, 0.021, extraDarkPort);
  const k3 =
    wFlatHighKey > 0.5
      ? Math.max(k2 + 0.10, 0.48)
      : clamp(Math.max(k2 + 0.08, lerp(Math.max(0.42, stats.p50L + 0.03), 0.60, wNight)), k2 + 0.08, 0.72);
  const k4 = Math.min(0.91, Math.max(k3 + 0.09, wFlatHighKey > 0.5 ? 0.84 : 0.855));
  const k5 = 1.0;

  const rawY1Des = p1 <= targetL1 ? p1 : Math.max(targetL1, p1 - 0.198);
  const fogRestraint = 1.0 - 0.88 * wFog;
  const y1Des = lerp(p1, rawY1Des, hasShadowDynamicRange * fogRestraint);
  const tP1 = clamp((p1 - k1) / (k2 - k1), 0.0, 1.0);
  const coeffSToe = k1 + (p1 - k1) * (1.0 - 0.5 * tP1);

  const br = clamp(userBrilliance || 0.0, -1.0, 1.0);
  const baseDayP50Lift = lerp(0.046 + 0.048 * smoothstep(0.64, 0.48, stats.p50L), 0.028, wFlatHighKey);
  const dayP50Lift = lerp(baseDayP50Lift, 0.034 - 0.021 * extraDarkPort, highFlarePort);
  const nightP50Shift = 0.006;
  const targetP50 = stats.p50L + lerp(dayP50Lift, nightP50Shift, wNight) + lookParams.midtoneLiftOffset * 0.6;

  let sMidLo, sToe, s3;
  if (wNight > 0.5) {
    sMidLo = clamp(1.20 - 0.04 * wNight + 0.10 * lookParams.contrastSlopeDelta, 0.75, 1.45);
    sToe = clamp((y1Des - (y0 + 0.5 * sMidLo * tP1 * (p1 - k1))) / Math.max(1e-4, coeffSToe), DESIGN_SLOPE_MIN, 1.35);
    const yK1Tmp = y0 + sToe * k1;
    const yK2Tmp = yK1Tmp + 0.5 * (sToe + sMidLo) * (k2 - k1);
    const yK3Des = clamp(
      k3 + 0.016 + lookParams.midtoneLiftOffset * 0.5,
      yK2Tmp + 0.42 * (k3 - k2),
      Math.min(0.76, yK2Tmp + 1.45 * (k3 - k2))
    );
    s3 = clamp((2.0 * (yK3Des - yK2Tmp)) / (k3 - k2) - sMidLo, 0.55, 1.50);
  } else if (wFlatHighKey > 0.5 && stats.p50L > k3 + 0.05) {
    sMidLo = clamp(0.78 + 0.08 * lookParams.contrastSlopeDelta, 0.65, 1.18);
    sToe = clamp((y1Des - (y0 + 0.5 * sMidLo * tP1 * (p1 - k1))) / Math.max(1e-4, coeffSToe), DESIGN_SLOPE_MIN, 1.35);
    const yK1 = y0 + sToe * k1;
    const yK2 = yK1 + 0.5 * (sToe + sMidLo) * (k2 - k1);
    const yK3Des = clamp(yK2 + 1.14 * (k3 - k2), yK2 + 0.55 * (k3 - k2), yK2 + 1.45 * (k3 - k2));
    s3 = clamp((2.0 * (yK3Des - yK2)) / (k3 - k2) - sMidLo, 0.95, DESIGN_SLOPE_MAX);
  } else if (stats.p50L > k2 + 0.02) {
    const sMidLoTmp = p1 > 0.22 ? 1.635 : 1.32;
    sToe = clamp((y1Des - (y0 + 0.5 * sMidLoTmp * tP1 * (p1 - k1))) / Math.max(1e-4, coeffSToe), DESIGN_SLOPE_MIN, 1.35);
    const yK2Tmp = y0 + sToe * k1 + 0.5 * (sToe + sMidLoTmp) * (k2 - k1);
    const neededAvgTmp = (targetP50 - yK2Tmp) / (stats.p50L - k2);
    sMidLo = clamp(neededAvgTmp + 0.07 + 0.10 * lookParams.contrastSlopeDelta, 0.68, DESIGN_SLOPE_MAX);
    sToe = clamp((y1Des - (y0 + 0.5 * sMidLo * tP1 * (p1 - k1))) / Math.max(1e-4, coeffSToe), DESIGN_SLOPE_MIN, 1.35);
    const yK1 = y0 + sToe * k1;
    const yK2 = yK1 + 0.5 * (sToe + sMidLo) * (k2 - k1);
    const neededAvg = (targetP50 - yK2) / (stats.p50L - k2);
    const tP50 = clamp((stats.p50L - k2) / (k3 - k2), 0.15, 1.0);
    s3 = clamp(sMidLo + (2.0 * (neededAvg - sMidLo)) / tP50, 0.55, DESIGN_SLOPE_MAX);
  } else {
    sMidLo = clamp(1.05 + 0.10 * lookParams.contrastSlopeDelta, 0.70, 1.55);
    sToe = clamp((y1Des - (y0 + 0.5 * sMidLo * tP1 * (p1 - k1))) / Math.max(1e-4, coeffSToe), DESIGN_SLOPE_MIN, 1.35);
    s3 = 1.05;
  }

  const yK1 = y0 + sToe * k1;
  const yK2 = yK1 + 0.5 * (sToe + sMidLo) * (k2 - k1);

  const wbHeadroom = clamp(lookParams.wbWarmBias * 1.05, 0.0, 0.030);
  const hiBoost =
    stats.p99L < 0.922 ? (1.0 - wNight) * clamp((0.948 - stats.p99L) * 1.24, 0.0, 0.114) : 0.0;
  const sparkleFactor = Math.max(smoothstep(0.014, 0.055, hiBoost), wNight * 0.65);
  const yTopDes = Math.max(0.955, lerp(0.977, 0.990, sparkleFactor) - wbHeadroom);

  const maxYK3 = yTopDes - 0.39 * (k5 - k3);
  if (yK2 + 0.5 * (sMidLo + s3) * (k3 - k2) > maxYK3) {
    s3 = clamp((2.0 * (maxYK3 - yK2)) / (k3 - k2) - sMidLo, DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX);
  }
  const yK3 = yK2 + 0.5 * (sMidLo + s3) * (k3 - k2);

  const maxYK4Top = yTopDes - 0.375 * (k5 - k4);
  const shoulderPull =
    0.020 * (1.0 - smoothstep(0.012, 0.042, hiBoost)) * (1.0 - 0.85 * wFlatHighKey) * (1.0 - 0.80 * wNight);
  const yK4Des = clamp(
    k4 + hiBoost + 0.008 * wNight + 0.047 * wFlatHighKey - shoulderPull - wbHeadroom * 0.85,
    yK3 + 0.40 * (k4 - k3),
    Math.min(0.954 - wbHeadroom * 0.85, maxYK4Top)
  );

  const maxS4ForTop = (2.0 * (yTopDes - yK3) - s3 * (k4 - k3) - DESIGN_SLOPE_MIN * (k5 - k4)) / (k5 - k3);
  const s4Hi = Math.max(DESIGN_SLOPE_MIN, Math.min(1.58, maxS4ForTop));
  let s4 = clamp((2.0 * (yK4Des - yK3)) / (k4 - k3) - s3, DESIGN_SLOPE_MIN, s4Hi);
  let yK4 = yK3 + 0.5 * (s3 + s4) * (k4 - k3);
  const avg4 = (yTopDes - yK4) / (k5 - k4);
  let s5 = clamp(2.0 * avg4 - s4, DESIGN_SLOPE_MIN, 1.35);

  const rawTop = yK4 + 0.5 * (s4 + s5) * (k5 - k4);
  if (rawTop > 0.991) {
    const baseMinTop = yK2 + DESIGN_SLOPE_MIN * (k5 - k2);
    const targetSpan = Math.max(1e-4, 0.990 - baseMinTop);
    const currentSpan = Math.max(1e-4, rawTop - baseMinTop);
    const lam = clamp(targetSpan / currentSpan, 0.0, 1.0);
    sMidLo = lerp(DESIGN_SLOPE_MIN, sMidLo, lam);
    s3 = lerp(DESIGN_SLOPE_MIN, s3, lam);
    s4 = lerp(DESIGN_SLOPE_MIN, s4, lam);
    s5 = lerp(DESIGN_SLOPE_MIN, s5, lam);
  }

  const finalS0 = clamp(sToe, DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX);
  const finalS1 = finalS0;
  const finalS2 = clamp(sMidLo, DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX);
  const finalS3 = clamp(s3, DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX);
  const finalS4 = clamp(s4, DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX);
  const finalS5 = clamp(s5, DESIGN_SLOPE_MIN, DESIGN_SLOPE_MAX);

  const fy1 = y0 + 0.5 * (finalS0 + finalS1) * k1;
  const fy2 = fy1 + 0.5 * (finalS1 + finalS2) * (k2 - k1);
  const fy3 = fy2 + 0.5 * (finalS2 + finalS3) * (k3 - k2);
  yK4 = fy3 + 0.5 * (finalS3 + finalS4) * (k4 - k3);

  const legacyPull = Math.min(0.145, Math.max(0.0, p1 - targetL1));
  const legacyY1 = Math.max(0.055, p1 - 0.94 * legacyPull);
  const midLiftSummary = clamp(fy3 - k3 + 0.065 * br, -0.12, 0.12);
  const blackPull = Math.max(0.0, p1 - y1Des);

  return {
    p1,
    y1: legacyY1,
    midLift: midLiftSummary,
    hiBoost,
    blackPull,
    blackAnchorStrength: clamp(blackPull / 0.145, 0.0, 1.0),
    userBrilliance: br,
    k1,
    k2,
    k3,
    k4,
    splY0: y0,
    splY1: fy1,
    splY2: fy2,
    splY3: fy3,
    splY4: yK4,
    splS0: finalS0,
    splS1: finalS1,
    splS2: finalS2,
    splS3: finalS3,
    splS4: finalS4,
    splS5: finalS5,
  };
}

function evaluateToneCurve(lIn, params) {
  const l = clamp(lIn, 0.0, 1.0);
  let d, yA, sA, sB, h;
  if (l < params.k1) {
    d = l;
    yA = params.splY0;
    sA = params.splS0;
    sB = params.splS1;
    h = params.k1;
  } else if (l < params.k2) {
    d = l - params.k1;
    yA = params.splY1;
    sA = params.splS1;
    sB = params.splS2;
    h = params.k2 - params.k1;
  } else if (l < params.k3) {
    d = l - params.k2;
    yA = params.splY2;
    sA = params.splS2;
    sB = params.splS3;
    h = params.k3 - params.k2;
  } else if (l < params.k4) {
    d = l - params.k3;
    yA = params.splY3;
    sA = params.splS3;
    sB = params.splS4;
    h = params.k4 - params.k3;
  } else {
    d = l - params.k4;
    yA = params.splY4;
    sA = params.splS4;
    sB = params.splS5;
    h = 1.0 - params.k4;
  }
  const slopeGrad = (sB - sA) / Math.max(1e-5, h);
  const lSpl = clamp(yA + sA * d + 0.5 * slopeGrad * d * d, 0.014, 0.994);
  if (Math.abs(params.userBrilliance) <= 1e-4) return lSpl;
  const gamma = Math.pow(2.0, -0.38 * params.userBrilliance);
  return clamp(Math.pow(lSpl, gamma), 0.014, 0.994);
}

// ---------------------------------------------------------------------------
// Stage 4 (M5): Streaming Halo-Free 2-Scale Bilateral Clarity
// ---------------------------------------------------------------------------

const CLARITY_SIGMA_R = 0.075;
const INV_TWO_SIGMA_R_SQ = 1.0 / (2.0 * CLARITY_SIGMA_R * CLARITY_SIGMA_R);
const L16_MAX = 1.5;
const L16_TO_FLOAT = L16_MAX / 65535.0;
const FLOAT_TO_L16 = 65535.0 / L16_MAX;

function encodeL16(l) {
  return clamp(Math.round(clamp(l, 0.0, L16_MAX) * FLOAT_TO_L16), 0, 65535);
}

function decodeL16(u16) {
  return u16 * L16_TO_FLOAT;
}

function separableBilateral9Tap(w, h, src, radius) {
  const s1 = Math.max(1, (radius / 4) | 0);
  const s2 = Math.max(2, (radius / 2) | 0);
  const s3 = Math.max(3, ((radius * 3) / 4) | 0);
  const s4 = Math.max(4, radius);
  const offsets = new Int32Array([-s4, -s3, -s2, -s1, 0, s1, s2, s3, s4]);
  const sigmaS = radius * 0.55;
  const inv2s2 = 1.0 / (2.0 * sigmaS * sigmaS);
  const spatialW = new Float32Array(9);
  for (let i = 0; i < 9; i++) {
    const d = offsets[i];
    spatialW[i] = Math.exp(-d * d * inv2s2);
  }
  const tmp = new Float32Array(w * h);
  const lastX = w - 1;
  for (let y = 0; y < h; y++) {
    const row = y * w;
    for (let x = 0; x < w; x++) {
      const center = src[row + x];
      let sumW = 0.0;
      let sumV = 0.0;
      for (let k = 0; k < 9; k++) {
        let sx = x + offsets[k];
        if (sx < 0) sx = 0;
        else if (sx > lastX) sx = lastX;
        const v = src[row + sx];
        const diff = v - center;
        const wt = spatialW[k] * Math.exp(-diff * diff * INV_TWO_SIGMA_R_SQ);
        sumW += wt;
        sumV += wt * v;
      }
      tmp[row + x] = sumW > 1e-6 ? sumV / sumW : center;
    }
  }
  const lastY = h - 1;
  for (let y = 0; y < h; y++) {
    const row = y * w;
    for (let x = 0; x < w; x++) {
      const center = tmp[row + x];
      let sumW = 0.0;
      let sumV = 0.0;
      for (let k = 0; k < 9; k++) {
        let sy = y + offsets[k];
        if (sy < 0) sy = 0;
        else if (sy > lastY) sy = lastY;
        const v = tmp[sy * w + x];
        const diff = v - center;
        const wt = spatialW[k] * Math.exp(-diff * diff * INV_TWO_SIGMA_R_SQ);
        sumW += wt;
        sumV += wt * v;
      }
      src[row + x] = sumW > 1e-6 ? sumV / sumW : center;
    }
  }
  return src;
}

class StreamingClarityContext {
  constructor(width, height, lBase16, dw, dh, blurredDown, fineOffsets, fineSpatialW) {
    this.width = width;
    this.height = height;
    this.lBase16 = lBase16;
    this.dw = dw;
    this.dh = dh;
    this.blurredDown = blurredDown;
    this.fineOffsets = fineOffsets;
    this.fineSpatialW = fineSpatialW;
    this.maxOffset = fineOffsets[fineOffsets.length - 1];
    this.ringSize = 2 * this.maxOffset + 1;
    this.horizRing = new Array(this.ringSize);
    for (let i = 0; i < this.ringSize; i++) {
      this.horizRing[i] = new Float32Array(width);
    }
    this.computedRowY = new Int32Array(this.ringSize).fill(-1);
  }

  prepareRow(y) {
    const minNeeded = Math.max(0, y - this.maxOffset);
    const maxNeeded = Math.min(this.height - 1, y + this.maxOffset);
    for (let ry = minNeeded; ry <= maxNeeded; ry++) {
      const slot = ry % this.ringSize;
      if (this.computedRowY[slot] !== ry) {
        this._computeHorizontalFineRow(ry, this.horizRing[slot]);
        this.computedRowY[slot] = ry;
      }
    }
  }

  _computeHorizontalFineRow(ry, dstRow) {
    const w = this.width;
    const rowOff = ry * w;
    const l16 = this.lBase16;
    const offsets = this.fineOffsets;
    const spatialW = this.fineSpatialW;
    const taps = offsets.length;
    const lastX = w - 1;
    for (let x = 0; x < w; x++) {
      const center = decodeL16(l16[rowOff + x]);
      let sumW = 0.0;
      let sumV = 0.0;
      for (let k = 0; k < taps; k++) {
        let sx = x + offsets[k];
        if (sx < 0) sx = 0;
        else if (sx > lastX) sx = lastX;
        const v = decodeL16(l16[rowOff + sx]);
        const diff = v - center;
        const wt = spatialW[k] * Math.exp(-diff * diff * INV_TWO_SIGMA_R_SQ);
        sumW += wt;
        sumV += wt * v;
      }
      dstRow[x] = sumW > 1e-6 ? sumV / sumW : center;
    }
  }

  clarifyPixel(x, y, lIn, lTm, skinWeight, strength) {
    const dw = this.dw;
    const dh = this.dh;
    const fy = clamp(((y + 0.5) * dh) / this.height - 0.5, 0.0, dh - 1);
    const y0 = clamp(fy | 0, 0, dh - 1);
    const y1 = Math.min(dh - 1, y0 + 1);
    const wy = fy - y0;
    const fx = clamp(((x + 0.5) * dw) / this.width - 0.5, 0.0, dw - 1);
    const x0 = clamp(fx | 0, 0, dw - 1);
    const x1 = Math.min(dw - 1, x0 + 1);
    const wx = fx - x0;

    const r0 = y0 * dw;
    const r1 = y1 * dw;
    const bd = this.blurredDown;
    const v00 = bd[r0 + x0];
    const v10 = bd[r0 + x1];
    const v01 = bd[r1 + x0];
    const v11 = bd[r1 + x1];

    const d00 = v00 - lIn;
    const d10 = v10 - lIn;
    const d01 = v01 - lIn;
    const d11 = v11 - lIn;
    const w00 = (1.0 - wx) * (1.0 - wy) * Math.exp(-d00 * d00 * INV_TWO_SIGMA_R_SQ);
    const w10 = wx * (1.0 - wy) * Math.exp(-d10 * d10 * INV_TWO_SIGMA_R_SQ);
    const w01 = (1.0 - wx) * wy * Math.exp(-d01 * d01 * INV_TWO_SIGMA_R_SQ);
    const w11 = wx * wy * Math.exp(-d11 * d11 * INV_TWO_SIGMA_R_SQ);
    const wSumCoarse = w00 + w10 + w01 + w11;
    const blurCoarse =
      wSumCoarse > 1e-6 ? (w00 * v00 + w10 * v10 + w01 * v01 + w11 * v11) / wSumCoarse : lIn;

    const ringSize = this.ringSize;
    const ring = this.horizRing;
    const centerH = ring[y % ringSize][x];
    let sumWF = 0.0;
    let sumVF = 0.0;
    const lastY = this.height - 1;
    const offsets = this.fineOffsets;
    const spatialW = this.fineSpatialW;
    const taps = offsets.length;
    for (let k = 0; k < taps; k++) {
      let sy = y + offsets[k];
      if (sy < 0) sy = 0;
      else if (sy > lastY) sy = lastY;
      const v = ring[sy % ringSize][x];
      const diff = v - centerH;
      const wt = spatialW[k] * Math.exp(-diff * diff * INV_TWO_SIGMA_R_SQ);
      sumWF += wt;
      sumVF += wt * v;
    }
    const blurFine = sumWF > 1e-6 ? sumVF / sumWF : centerH;

    const dCoarse = lIn - blurCoarse;
    const dFine = lIn - blurFine;
    const deltaMulti = 0.72 * dCoarse + 0.28 * dFine;
    const wEdge = Math.exp(-deltaMulti * deltaMulti * INV_TWO_SIGMA_R_SQ);
    const wRange = smoothstep(0.15, 0.30, lTm) * (1.0 - smoothstep(0.74, 0.88, lTm));
    const wSkinAtten = 1.0 - 0.62 * clamp(skinWeight, 0.0, 1.0);
    return clamp(lTm + strength * wSkinAtten * wRange * deltaMulti * wEdge, 0.032, 0.988);
  }
}

function prepareStreamingClarity(width, height, lBase16) {
  if (width < 4 || height < 4) return null;
  const minDim = Math.min(width, height);
  const r1Full = Math.max(4, (0.025 * minDim) | 0);
  const r2 = Math.max(2, (0.006 * minDim) | 0);

  const dw = Math.max(2, ((width + 1) / 2) | 0);
  const dh = Math.max(2, ((height + 1) / 2) | 0);
  const down = new Float32Array(dw * dh);
  for (let dy = 0; dy < dh; dy++) {
    const y0 = Math.min(height - 1, dy * 2);
    const y1 = Math.min(height - 1, y0 + 1);
    const r0 = y0 * width;
    const r1 = y1 * width;
    for (let dx = 0; dx < dw; dx++) {
      const x0 = Math.min(width - 1, dx * 2);
      const x1 = Math.min(width - 1, x0 + 1);
      down[dy * dw + dx] =
        0.25 *
        (decodeL16(lBase16[r0 + x0]) +
          decodeL16(lBase16[r0 + x1]) +
          decodeL16(lBase16[r1 + x0]) +
          decodeL16(lBase16[r1 + x1]));
    }
  }

  const radiusHalf = Math.max(2, ((r1Full + 1) / 2) | 0);
  const blurredDown = separableBilateral9Tap(dw, dh, down, radiusHalf);

  const step1 = Math.max(1, (r2 / 2) | 0);
  const step2 = Math.max(2, r2);
  const fineOffsets = new Int32Array([-step2, -step1, 0, step1, step2]);
  const fineSpatialW = new Float32Array([0.15, 0.25, 0.30, 0.25, 0.15]);

  return new StreamingClarityContext(width, height, lBase16, dw, dh, blurredDown, fineOffsets, fineSpatialW);
}

// ---------------------------------------------------------------------------
// Stage 5 (M7): Subject Separation
// ---------------------------------------------------------------------------

function vignetteWeight(normX, normY, centerX, centerY) {
  const dx = normX - centerX;
  const dy = (normY - centerY) / 0.88;
  return smoothstep(0.105, 0.43, dx * dx + dy * dy);
}

function vignetteStrengthForConfidence(subjectConfidence) {
  const wConf = smoothstep(0.25, 0.65, subjectConfidence);
  return lerp(0.024, 0.072, wConf);
}

function vignetteStrengthForScene(subjectConfidence, nightWeight) {
  return vignetteStrengthForConfidence(subjectConfidence) * (1.0 - 0.50 * clamp(nightWeight || 0.0, 0.0, 1.0));
}

// ---------------------------------------------------------------------------
// Stage 6 (M1-C + M4): Skin Protection & Perceptual Color
// ---------------------------------------------------------------------------

function applySkinProtectionCartesian(lIn, aIn, bIn, cIn, hIn, lMapped, baseChromaScale, spatialSkinWeight, out) {
  const wSpatial = smoothstep(0.16, 0.54, spatialSkinWeight);
  if (wSpatial <= 1e-4 || cIn < 1e-5) {
    out.l = lMapped;
    out.a = aIn * baseChromaScale;
    out.b = bIn * baseChromaScale;
    out.skinWeight = 0.0;
    return out;
  }

  const wHCore = 1.0 - smoothstep(13.0, 22.0, angleDiffDeg(hIn, 39.0));
  const wCCore = smoothstep(0.018, 0.030, cIn) * (1.0 - smoothstep(0.064, 0.088, cIn));
  const wLCore = smoothstep(0.32, 0.42, lIn) * (1.0 - smoothstep(0.78, 0.88, lIn));
  const wCore = wSpatial * wHCore * wCCore * wLCore;

  const wFaceInterior = smoothstep(0.20, 0.48, spatialSkinWeight);
  const wCoolBacklit =
    wFaceInterior *
    smoothstep(0.004, 0.012, aIn) *
    smoothstep(0.007, 0.015, cIn) *
    (1.0 - smoothstep(0.042, 0.058, cIn)) *
    smoothstep(0.40, 0.52, lIn) *
    (1.0 - smoothstep(0.89, 0.96, lIn)) *
    (1.0 - smoothstep(40.0, 56.0, angleDiffDeg(hIn, 336.0)));

  const wSkin = clamp(Math.max(wCore, 0.96 * wCoolBacklit), 0.0, 1.0);
  if (wSkin <= 1e-4) {
    out.l = lMapped;
    out.a = aIn * baseChromaScale;
    out.b = bIn * baseChromaScale;
    out.skinWeight = 0.0;
    return out;
  }

  const ashyFactor =
    (1.0 - smoothstep(0.028, 0.041, cIn)) *
    (1.0 - smoothstep(0.58, 0.68, lIn)) *
    smoothstep(0.26, 0.38, lMapped);
  const maxSkinScale = lerp(1.12, 1.62, ashyFactor);
  const targetScale = Math.min(baseChromaScale, maxSkinScale);
  const finalScale = lerp(baseChromaScale, targetScale, wSkin);

  const targetHue = lerp(36.5, 41.0, wCoolBacklit);
  let rawSignedDelta = targetHue - hIn;
  if (rawSignedDelta > 180.0) rawSignedDelta -= 360.0;
  if (rawSignedDelta < -180.0) rawSignedDelta += 360.0;

  let rotDeg = 0.0;
  if (rawSignedDelta > 0.0) {
    const coolExtra = 11.5 * smoothstep(35.0, 24.0, hIn);
    const glareRot = rawSignedDelta * 0.96 * wCoolBacklit;
    const coreMaxRot = (0.5 + coolExtra) * wCore;
    rotDeg = Math.max(Math.min(rawSignedDelta, coreMaxRot), glareRot);
  }

  const rotRad = rotDeg * DEG_TO_RAD;
  const cs = Math.cos(rotRad);
  const sn = Math.sin(rotRad);
  const aRot = aIn * cs - bIn * sn;
  const bRot = aIn * sn + bIn * cs;

  const melaninLift =
    0.015 *
    wCore *
    smoothstep(0.32, 0.44, lMapped) *
    (1.0 - smoothstep(0.032, 0.041, cIn)) *
    (1.0 - smoothstep(0.56, 0.64, lIn));
  const darkShadowCap = lerp(Math.max(cIn * 1.12, 0.128 * lMapped), 0.16, smoothstep(0.26, 0.36, lMapped));
  const targetC = Math.min(cIn * finalScale + melaninLift, darkShadowCap);
  const finalRatio = cIn > 1e-5 ? targetC / cIn : finalScale;

  const specRolloff = 0.022 * wFaceInterior * smoothstep(0.73, 0.89, lMapped);
  const lOut = Math.max(0.01, lMapped - specRolloff);

  out.l = lOut;
  out.a = aRot * finalRatio;
  out.b = bRot * finalRatio;
  out.skinWeight = wSkin;
  return out;
}

function applyPerceptualColorInto(
  lIn,
  aIn,
  bIn,
  lMapped,
  lookParams,
  nightWeight,
  spatialSkinWeight,
  vigW,
  vigStrength,
  enableTrueColor,
  enableSkinProtection,
  out
) {
  const cIn = Math.sqrt(aIn * aIn + bIn * bIn);
  if (cIn < 1e-6) {
    let a0 = 0.0;
    let b0 = 0.0;
    if (enableTrueColor && lookParams.highlightWarmth > 1e-5) {
      const hw = lookParams.highlightWarmth;
      const wNeutralWhite = smoothstep(0.70, 0.85, lMapped);
      const wMidWarm =
        smoothstep(0.28, 0.48, lMapped) * (1.0 - smoothstep(0.74, 0.88, lMapped)) * (1.0 - wNeutralWhite);
      if (wMidWarm > 0.0) {
        a0 = hw * 0.34 * wMidWarm;
        b0 = hw * 0.88 * wMidWarm;
      }
      if (hw >= 0.008) {
        const wShadowSplit = 1.0 - smoothstep(0.10, 0.24, lMapped);
        b0 -= 0.0025 * wShadowSplit;
      }
    }
    out.l = lMapped;
    out.a = a0;
    out.b = b0;
    out.skinWeight = 0.0;
    return out;
  }

  const hIn = hueFromAB(aIn, bIn, cIn);
  let hDeg = hIn;
  let sC = 1.0;
  let wBrightCoolCast = 0.0;
  let wCeruleanMid = 0.0;

  if (enableTrueColor) {
    const wDarkNeutral = smoothstep(0.54, 0.36, lIn);
    const baseLow = lerp(0.006, 0.015, wDarkNeutral);
    const baseHigh = lerp(0.020, 0.032, wDarkNeutral);

    wCeruleanMid =
      (1.0 - smoothstep(16.0, 28.0, angleDiffDeg(hIn, 230.0))) *
      smoothstep(0.52, 0.62, lIn) *
      (1.0 - smoothstep(0.79, 0.86, lIn));

    const effLow = lerp(baseLow, 0.004, wCeruleanMid);
    const effHigh = lerp(baseHigh, 0.016, wCeruleanMid);
    const wChromaBase = smoothstep(effLow, effHigh, cIn);

    const isCoolBrightNeutral =
      (lIn > 0.78 || (lIn > 0.66 && hIn > 258.0)) &&
      cIn < 0.038 &&
      hIn >= 220.0 &&
      hIn <= 335.0 &&
      wCeruleanMid < 0.25;
    const wWhiteGuard = isCoolBrightNeutral
      ? 1.0 - 0.88 * smoothstep(0.66, 0.78, lIn) * (1.0 - smoothstep(0.018, 0.038, cIn))
      : 1.0;
    const wChroma = wChromaBase * wWhiteGuard;

    const hiVibranceTaper = lerp(
      1.0 - 0.84 * smoothstep(0.76, 0.90, lMapped),
      1.0 - 0.55 * smoothstep(0.80, 0.92, lMapped),
      wCeruleanMid
    );

    const cDecayScale = lerp(0.058, 0.042, nightWeight);
    const cRatio = Math.pow(cIn / cDecayScale, 1.60);
    const vividTaper = 1.0 - 0.55 * smoothstep(0.09, 0.18, cIn);
    const vBoost = lookParams.vibranceStrength * 1.62 * wChroma * hiVibranceTaper * vividTaper * Math.exp(-cRatio);
    sC = 1.0 + vBoost + 0.22 * wCeruleanMid * smoothstep(0.005, 0.014, cIn);

    const wDarkCoolCast =
      smoothstep(0.60, 0.42, lIn) *
      (1.0 - smoothstep(0.018, 0.029, cIn)) *
      (1.0 - smoothstep(35.0, 60.0, angleDiffDeg(hIn, 280.0)));
    if (wDarkCoolCast > 0.0) sC = lerp(sC, 0.50, wDarkCoolCast);

    wBrightCoolCast =
      smoothstep(0.76, 0.84, lIn) *
      (1.0 - smoothstep(0.028, 0.044, cIn)) *
      (1.0 - smoothstep(24.0, 44.0, angleDiffDeg(hIn, 282.0)));
    if (wBrightCoolCast > 0.0) sC = lerp(sC, 0.56, wBrightCoolCast);

    const lRatio = clamp(lMapped / Math.max(0.08, lIn), 0.45, 1.35);
    const hkBalance = clamp(Math.pow(lRatio, 0.12), 0.90, 1.06);
    sC *= hkBalance;
  }

  let lOut = lMapped;
  let skinW = 0.0;
  let hasPostSkin = false;
  let postSkinA = 0.0;
  let postSkinB = 0.0;

  if (enableSkinProtection) {
    applySkinProtectionCartesian(lIn, aIn, bIn, cIn, hDeg, lMapped, sC, spatialSkinWeight, _skin);
    lOut = _skin.l;
    skinW = _skin.skinWeight;
    if (skinW > 1e-4) {
      const cSkin = Math.sqrt(_skin.a * _skin.a + _skin.b * _skin.b);
      sC = cIn > 1e-5 ? cSkin / cIn : sC;
      hDeg = hueFromAB(_skin.a, _skin.b, cSkin);
      hasPostSkin = true;
      postSkinA = _skin.a;
      postSkinB = _skin.b;
    }
  }

  let wFol = 0.0;
  let wBlue = 0.0;
  if (enableTrueColor) {
    if (nightWeight > 0.05 && skinW < 0.2) {
      const wCoolHue = 1.0 - smoothstep(18.0, 38.0, angleDiffDeg(hIn, 256.0));
      if (wCoolHue > 0.0) {
        const wSkyBand = smoothstep(0.26, 0.42, lIn) * (1.0 - smoothstep(0.66, 0.80, lIn));
        lOut = Math.max(0.036, lOut - 0.095 * nightWeight * wCoolHue * wSkyBand);
      }
    }

    wFol = 1.0 - smoothstep(15.0, 32.0, angleDiffDeg(hDeg, 125.0));
    if (wFol > 0.0 && skinW < 0.3) {
      sC = lerp(sC, Math.min(sC, 1.46), 0.45 * wFol);
      if (hDeg >= 96.0 && hDeg <= 120.0 && wFol > 0.45) {
        const shiftStrength = smoothstep(0.45, 0.95, wFol);
        hDeg = (hDeg + 2.5 * shiftStrength) % 360.0;
      }
    }

    wBlue = 1.0 - smoothstep(22.0, 45.0, angleDiffDeg(hDeg, 255.0));
    if (wBlue > 0.0 && cIn < 0.095 && skinW < 0.2) {
      const wSkyL = smoothstep(0.32, 0.55, lIn);
      sC = lerp(sC, Math.min(sC, 1.48), 0.35 * wBlue * wSkyL);
      const maxAllowedBlueHue = lerp(258.0, 263.0, nightWeight);
      if (hDeg > maxAllowedBlueHue && hDeg < 305.0) {
        const pullBack = smoothstep(maxAllowedBlueHue, 285.0, hDeg) * 0.78;
        hDeg = lerp(hDeg, maxAllowedBlueHue - 3.0, pullBack);
      }
    }
  }

  const tShadowDay = 0.24 + 0.76 * smoothstep(0.11, 0.25, lOut);
  const tShadowNight = 0.38 + 0.62 * smoothstep(0.025, 0.12, lOut);
  const tShadow = enableTrueColor ? lerp(tShadowDay, tShadowNight, nightWeight) : 1.0;
  const effectiveCap = Math.min(lookParams.chromaCap, lerp(0.26, 0.22, nightWeight));
  const bgChromaFactor = 1.0 - 0.06 * clamp(vigStrength / 0.065, 0.0, 1.15) * vigW;
  const taper = tShadow * bgChromaFactor;

  let outA, outB;
  if (hasPostSkin && wFol <= 0.0 && wBlue <= 0.0) {
    const rawC = Math.sqrt(postSkinA * postSkinA + postSkinB * postSkinB);
    const cappedC = Math.min(effectiveCap, rawC * taper);
    const ratio = rawC > 1e-6 ? cappedC / rawC : 0.0;
    outA = postSkinA * ratio;
    outB = postSkinB * ratio;
  } else {
    const cOut = Math.max(0.0, Math.min(effectiveCap, cIn * sC * taper));
    const rad = hDeg * DEG_TO_RAD;
    outA = cOut * Math.cos(rad);
    outB = cOut * Math.sin(rad);
  }

  if (enableTrueColor && lookParams.highlightWarmth > 1e-5) {
    const hw = lookParams.highlightWarmth;
    const wNeutralWhite =
      smoothstep(0.70, 0.85, lOut) * (1.0 - smoothstep(0.015, 0.035, cIn));
    const wWarmPrint =
      smoothstep(0.26, 0.48, lOut) *
      (1.0 - smoothstep(0.76, 0.90, lOut)) *
      (1.0 - wNeutralWhite) *
      (1.0 - 0.65 * skinW);
    if (wWarmPrint > 0.0) {
      outA += hw * 0.34 * wWarmPrint;
      outB += hw * 0.88 * wWarmPrint;
    }
    if (hw >= 0.008) {
      const wShadowSplit = (1.0 - smoothstep(0.10, 0.24, lOut)) * (1.0 - 0.80 * skinW);
      outB -= 0.0025 * wShadowSplit;
    }
  }

  if (enableTrueColor) {
    const wSunNeutral =
      smoothstep(0.68, 0.78, lIn) *
      smoothstep(0.70, 0.76, lMapped) *
      (1.0 - smoothstep(0.019, 0.033, cIn)) *
      (1.0 - smoothstep(65.0, 92.0, angleDiffDeg(hIn, 240.0))) *
      (1.0 - smoothstep(0.15, 0.40, wCeruleanMid)) *
      (1.0 - skinW);
    const neutralWarm = Math.max(wBrightCoolCast * (1.0 - skinW), 0.90 * wSunNeutral);
    if (neutralWarm > 0.0) {
      outB += 0.0115 * neutralWarm * (1.0 - smoothstep(0.91, 0.98, lOut));
    }
  }

  out.l = lOut;
  out.a = outA;
  out.b = outB;
  out.skinWeight = skinW;
  return out;
}

// ---------------------------------------------------------------------------
// Stage 7: 6-Step Hue-Preserving OKLCh Gamut Mapping
// ---------------------------------------------------------------------------

function gamutMapOklabToLinearSrgbInto(l, a, b, out, steps = 6) {
  const lc = clamp(l, 0.0, 1.0);
  if (lc <= 0.0) {
    out.r = 0.0;
    out.g = 0.0;
    out.b = 0.0;
    return out;
  }
  if (lc >= 1.0) {
    out.r = 1.0;
    out.g = 1.0;
    out.b = 1.0;
    return out;
  }

  oklabToLinearSrgbInto(lc, a, b, out);
  const eps = 1e-4;
  if (
    out.r >= -eps &&
    out.r <= 1.0 + eps &&
    out.g >= -eps &&
    out.g <= 1.0 + eps &&
    out.b >= -eps &&
    out.b <= 1.0 + eps
  ) {
    out.r = clamp(out.r, 0.0, 1.0);
    out.g = clamp(out.g, 0.0, 1.0);
    out.b = clamp(out.b, 0.0, 1.0);
    return out;
  }

  let lo = 0.0;
  let hi = 1.0;
  let bestR = lc * lc * lc;
  let bestG = bestR;
  let bestB = bestR;

  for (let i = 0; i < steps; i++) {
    const mid = 0.5 * (lo + hi);
    oklabToLinearSrgbInto(lc, mid * a, mid * b, out);
    if (
      out.r >= 0.0 &&
      out.r <= 1.0 &&
      out.g >= 0.0 &&
      out.g <= 1.0 &&
      out.b >= 0.0 &&
      out.b <= 1.0
    ) {
      lo = mid;
      bestR = out.r;
      bestG = out.g;
      bestB = out.b;
    } else {
      hi = mid;
    }
  }

  out.r = clamp(bestR, 0.0, 1.0);
  out.g = clamp(bestG, 0.0, 1.0);
  out.b = clamp(bestB, 0.0, 1.0);
  return out;
}

// ---------------------------------------------------------------------------
// Stage 8 (M6): Gradient-Voted Hough Micro-Horizon Auto-Level & Inscribed Crop
// ---------------------------------------------------------------------------

export function detectHorizon(rgba, srcW, srcH, maxProxyDim = 384) {
  if (srcW < 16 || srcH < 16) {
    return { detectedAngleDeg: 0, support: 0, spanFraction: 0, spreadDeg: 0, shouldAutoLevel: false };
  }
  const maxDim = Math.max(srcW, srcH);
  const scale = maxDim > maxProxyDim ? maxProxyDim / maxDim : 1.0;
  const w = Math.max(16, Math.round(srcW * scale));
  const h = Math.max(16, Math.round(srcH * scale));

  const luma = new Float32Array(w * h);
  if (w === srcW && h === srcH) {
    for (let i = 0; i < w * h; i++) {
      const o = i << 2;
      luma[i] = 0.2126 * rgba[o] + 0.7152 * rgba[o + 1] + 0.0722 * rgba[o + 2];
    }
  } else {
    const scaleX = srcW / w;
    const scaleY = srcH / h;
    for (let py = 0; py < h; py++) {
      const fy0 = py * scaleY;
      const fy1 = Math.min(srcH, (py + 1) * scaleY);
      const iy0 = clamp(Math.floor(fy0), 0, srcH - 1);
      const iy1 = clamp(Math.floor(fy1 - 1e-4), iy0, srcH - 1);
      for (let px = 0; px < w; px++) {
        const fx0 = px * scaleX;
        const fx1 = Math.min(srcW, (px + 1) * scaleX);
        const ix0 = clamp(Math.floor(fx0), 0, srcW - 1);
        const ix1 = clamp(Math.floor(fx1 - 1e-4), ix0, srcW - 1);
        let sumY = 0.0;
        let sumW = 0.0;
        for (let sy = iy0; sy <= iy1; sy++) {
          const wy = Math.min(fy1, sy + 1) - Math.max(fy0, sy);
          if (wy <= 0.0) continue;
          const row = sy * srcW;
          for (let sx = ix0; sx <= ix1; sx++) {
            const wx = Math.min(fx1, sx + 1) - Math.max(fx0, sx);
            if (wx <= 0.0) continue;
            const wt = wx * wy;
            const o = (row + sx) << 2;
            sumY += wt * (0.2126 * rgba[o] + 0.7152 * rgba[o + 1] + 0.0722 * rgba[o + 2]);
            sumW += wt;
          }
        }
        luma[py * w + px] = sumW > 1e-6 ? sumY / sumW : 0.0;
      }
    }
  }

  const tmpBlur = new Float32Array(w * h);
  for (let y = 0; y < h; y++) {
    const row = y * w;
    for (let x = 0; x < w; x++) {
      const xm1 = Math.max(0, x - 1);
      const xp1 = Math.min(w - 1, x + 1);
      tmpBlur[row + x] = 0.25 * (luma[row + xm1] + 2.0 * luma[row + x] + luma[row + xp1]);
    }
  }
  for (let y = 0; y < h; y++) {
    const ym1 = Math.max(0, y - 1) * w;
    const y0 = y * w;
    const yp1 = Math.min(h - 1, y + 1) * w;
    for (let x = 0; x < w; x++) {
      luma[y0 + x] = 0.25 * (tmpBlur[ym1 + x] + 2.0 * tmpBlur[y0 + x] + tmpBlur[yp1 + x]);
    }
  }

  const stepDeg = 0.10;
  const minDeg = -8.0;
  const numThetas = 161;
  const rhoOffset = w + h;
  const numRhos = (w + h) * 2;
  const totalBins = numThetas * numRhos;

  const votes = new Float32Array(totalBins);
  const minXBin = new Int32Array(totalBins).fill(w);
  const maxXBin = new Int32Array(totalBins).fill(-1);

  const marginY = Math.max(2, (h * 0.04) | 0);
  const marginX = Math.max(2, (w * 0.02) | 0);
  const cxH = (w - 1) * 0.5;
  const cyH = (h - 1) * 0.5;

  const sinTable = new Float64Array(numThetas);
  const cosTable = new Float64Array(numThetas);
  for (let t = 0; t < numThetas; t++) {
    const rad = (minDeg + t * stepDeg) * DEG_TO_RAD;
    sinTable[t] = Math.sin(rad);
    cosTable[t] = Math.cos(rad);
  }

  for (let y = marginY; y < h - marginY; y++) {
    const rPrev = (y - 1) * w;
    const rCurr = y * w;
    const rNext = (y + 1) * w;
    const dyC = y - cyH;
    for (let x = marginX; x < w - marginX; x++) {
      const gx =
        luma[rPrev + x + 1] + 2.0 * luma[rCurr + x + 1] + luma[rNext + x + 1] -
        (luma[rPrev + x - 1] + 2.0 * luma[rCurr + x - 1] + luma[rNext + x - 1]);
      const gy =
        luma[rNext + x - 1] + 2.0 * luma[rNext + x] + luma[rNext + x + 1] -
        (luma[rPrev + x - 1] + 2.0 * luma[rPrev + x] + luma[rPrev + x + 1]);
      const mag = Math.sqrt(gx * gx + gy * gy);
      if (mag <= 42.0) continue;
      if (Math.abs(gy) > 4.0 * Math.abs(gx)) {
        const thetaDeg = Math.atan(-gx / gy) * RAD_TO_DEG;
        if (thetaDeg >= minDeg && thetaDeg <= 8.0) {
          const exactTBin = (thetaDeg - minDeg) / stepDeg;
          const tCenter = clamp(Math.round(exactTBin), 0, numThetas - 1);
          const dxC = x - cxH;
          for (let dt = -1; dt <= 1; dt++) {
            const tBin = tCenter + dt;
            if (tBin < 0 || tBin >= numThetas) continue;
            const qDeg = minDeg + tBin * stepDeg;
            const distDeg = Math.abs(thetaDeg - qDeg);
            const wAngle = Math.max(0.0, 1.0 - distDeg / (1.5 * stepDeg));
            if (wAngle <= 0.0) continue;
            const exactRho = (-dxC * sinTable[tBin] + dyC * cosTable[tBin]) / 1.5 + rhoOffset;
            const r0 = Math.floor(exactRho);
            const rFrac = exactRho - r0;
            for (let dr = 0; dr <= 1; dr++) {
              const rBin = r0 + dr;
              if (rBin < 0 || rBin >= numRhos) continue;
              const wRho = dr === 0 ? 1.0 - rFrac : rFrac;
              const idx = tBin * numRhos + rBin;
              votes[idx] += wAngle * wRho;
              if (x < minXBin[idx]) minXBin[idx] = x;
              if (x > maxXBin[idx]) maxXBin[idx] = x;
            }
          }
        }
      }
    }
  }

  const peaks = [];
  for (let pass = 0; pass < 3; pass++) {
    let bestScore = 0.0;
    let bestT = 0;
    let bestR = 0;
    for (let tBin = 0; tBin < numThetas; tBin++) {
      const base = tBin * numRhos;
      for (let rBin = 0; rBin < numRhos; rBin++) {
        const v = votes[base + rBin];
        if (v <= bestScore) continue;
        let tooClose = false;
        for (let k = 0; k < peaks.length; k++) {
          if (Math.abs(peaks[k].tBin - tBin) <= 2 && Math.abs(peaks[k].rBin - rBin) <= 1) {
            tooClose = true;
            break;
          }
        }
        if (!tooClose) {
          bestScore = v;
          bestT = tBin;
          bestR = rBin;
        }
      }
    }
    if (bestScore <= 0.0) break;
    const idx = bestT * numRhos + bestR;
    const span = maxXBin[idx] >= minXBin[idx] ? maxXBin[idx] - minXBin[idx] + 1 : 0;
    peaks.push({ score: bestScore, tBin: bestT, rBin: bestR, thetaDeg: minDeg + bestT * stepDeg, spanPx: span });
  }

  if (peaks.length === 0) {
    return { detectedAngleDeg: 0, support: 0, spanFraction: 0, spreadDeg: 0, shouldAutoLevel: false, horizonNormY: -1 };
  }

  const p1 = peaks[0];
  let refinedTheta = p1.thetaDeg;
  if (p1.tBin >= 1 && p1.tBin < numThetas - 1) {
    const vm = votes[(p1.tBin - 1) * numRhos + p1.rBin];
    const vc = votes[p1.tBin * numRhos + p1.rBin];
    const vp = votes[(p1.tBin + 1) * numRhos + p1.rBin];
    const denom = vm - 2.0 * vc + vp;
    if (Math.abs(denom) > 1e-4) {
      const delta = clamp((0.5 * (vm - vp)) / denom, -0.5, 0.5);
      refinedTheta = minDeg + (p1.tBin + delta) * stepDeg;
    }
  }

  const supportH = p1.score / Math.max(1.0, w / 2.0);
  const spanFraction = p1.spanPx / w;
  let competing = null;
  for (let i = 1; i < peaks.length; i++) {
    if (Math.abs(peaks[i].thetaDeg - p1.thetaDeg) > 0.90) {
      competing = peaks[i];
      break;
    }
  }
  const dominanceRatio = competing && competing.score > 0.0 ? p1.score / competing.score : 10.0;
  const spread = competing ? Math.abs(competing.thetaDeg - p1.thetaDeg) : 0.0;

  const isConfident = supportH >= 0.18 && dominanceRatio >= 1.35 && spanFraction >= 0.24;
  const absTheta = Math.abs(refinedTheta);
  const shouldAutoLevel = isConfident && absTheta >= 0.5 && absTheta <= 4.5;
  const rhoPx = (p1.rBin - rhoOffset) * 1.5;
  const cosRef = Math.max(0.5, Math.cos(refinedTheta * DEG_TO_RAD));
  const horizonNormY = isConfident ? clamp((cyH + rhoPx / cosRef) / h, 0.08, 0.92) : -1;

  return {
    detectedAngleDeg: isConfident ? refinedTheta : 0.0,
    support: supportH,
    spanFraction,
    spreadDeg: spread,
    shouldAutoLevel,
    horizonNormY,
  };
}

function catmullRom(xIn) {
  const x = Math.abs(xIn);
  if (x <= 1.0) return (1.5 * x - 2.5) * x * x + 1.0;
  if (x < 2.0) return ((-0.5 * x + 2.5) * x - 4.0) * x + 2.0;
  return 0.0;
}

export function rotateAndInscribedCropRgba(rgba, srcW, srcH, detectedThetaDeg) {
  if (Math.abs(detectedThetaDeg) < 1e-4) {
    return { data: new Uint8ClampedArray(rgba), width: srcW, height: srcH };
  }
  const thetaRad = detectedThetaDeg * DEG_TO_RAD;
  const phi = Math.abs(thetaRad);
  const cosPhi = Math.cos(phi);
  const sinPhi = Math.sin(phi);

  const safeW = Math.max(4.0, srcW - 3.0);
  const safeH = Math.max(4.0, srcH - 3.0);
  const s = clamp(
    Math.min(safeW / (srcW * cosPhi + srcH * sinPhi), safeH / (srcW * sinPhi + srcH * cosPhi)),
    0.5,
    1.0
  );
  const outW = Math.max(2, Math.floor(s * srcW));
  const outH = Math.max(2, Math.floor(s * srcH));

  const cosT = Math.cos(thetaRad);
  const sinT = Math.sin(thetaRad);
  const cxSrc = (srcW - 1) * 0.5;
  const cySrc = (srcH - 1) * 0.5;
  const cxOut = (outW - 1) * 0.5;
  const cyOut = (outH - 1) * 0.5;

  const dst = new Uint8ClampedArray(outW * outH * 4);
  let outOff = 0;

  for (let oy = 0; oy < outH; oy++) {
    const dy = oy - cyOut;
    for (let ox = 0; ox < outW; ox++) {
      const dx = ox - cxOut;
      const fx = cxSrc + dx * cosT - dy * sinT;
      const fy = cySrc + dx * sinT + dy * cosT;

      const ix = Math.floor(fx);
      const iy = Math.floor(fy);
      const tx = fx - ix;
      const ty = fy - iy;

      const wx0 = catmullRom(-1.0 - tx);
      const wx1 = catmullRom(-tx);
      const wx2 = catmullRom(1.0 - tx);
      const wx3 = catmullRom(2.0 - tx);
      const wy0 = catmullRom(-1.0 - ty);
      const wy1 = catmullRom(-ty);
      const wy2 = catmullRom(1.0 - ty);
      const wy3 = catmullRom(2.0 - ty);

      const x0 = clamp(ix - 1, 0, srcW - 1);
      const x1 = clamp(ix, 0, srcW - 1);
      const x2 = clamp(ix + 1, 0, srcW - 1);
      const x3 = clamp(ix + 2, 0, srcW - 1);

      let sumR = 0.0;
      let sumG = 0.0;
      let sumB = 0.0;

      for (let ky = 0; ky <= 3; ky++) {
        const wy = ky === 0 ? wy0 : ky === 1 ? wy1 : ky === 2 ? wy2 : wy3;
        const row = clamp(iy - 1 + ky, 0, srcH - 1) * srcW;
        const o0 = (row + x0) << 2;
        const o1 = (row + x1) << 2;
        const o2 = (row + x2) << 2;
        const o3 = (row + x3) << 2;

        sumR += wy * (wx0 * rgba[o0] + wx1 * rgba[o1] + wx2 * rgba[o2] + wx3 * rgba[o3]);
        sumG += wy * (wx0 * rgba[o0 + 1] + wx1 * rgba[o1 + 1] + wx2 * rgba[o2 + 1] + wx3 * rgba[o3 + 1]);
        sumB += wy * (wx0 * rgba[o0 + 2] + wx1 * rgba[o1 + 2] + wx2 * rgba[o2 + 2] + wx3 * rgba[o3 + 2]);
      }

      const alphaIdx = (clamp(iy, 0, srcH - 1) * srcW + clamp(ix, 0, srcW - 1)) << 2;
      dst[outOff++] = clamp((sumR + 0.5) | 0, 0, 255);
      dst[outOff++] = clamp((sumG + 0.5) | 0, 0, 255);
      dst[outOff++] = clamp((sumB + 0.5) | 0, 0, 255);
      dst[outOff++] = rgba[alphaIdx + 3];
    }
  }
  return { data: dst, width: outW, height: outH };
}

// ---------------------------------------------------------------------------
// Stage 9 (M9): Architectural Vertical / Horizontal Perspective & Keystone
// ---------------------------------------------------------------------------

/**
 * Detects converging vertical lines (camera tilted up/down on buildings, walls, doorways).
 * Returns a suggested `verticalKeystone` in [-18, +18] when strong opposite-side convergence is found.
 */
export function detectVerticalKeystone(rgba, srcW, srcH, maxProxyDim = 240) {
  if (srcW < 32 || srcH < 32) {
    return { verticalKeystone: 0, confidence: 0, leftSlope: 0, rightSlope: 0 };
  }
  const maxDim = Math.max(srcW, srcH);
  const scale = maxDim > maxProxyDim ? maxProxyDim / maxDim : 1.0;
  const w = Math.max(24, Math.round(srcW * scale));
  const h = Math.max(24, Math.round(srcH * scale));
  const luma = new Float32Array(w * h);

  for (let py = 0; py < h; py++) {
    const sy = clamp((((py + 0.5) * srcH) / h) | 0, 0, srcH - 1);
    const row = sy * srcW;
    for (let px = 0; px < w; px++) {
      const sx = clamp((((px + 0.5) * srcW) / w) | 0, 0, srcW - 1);
      const o = (row + sx) << 2;
      luma[py * w + px] = 0.2126 * rgba[o] + 0.7152 * rgba[o + 1] + 0.0722 * rgba[o + 2];
    }
  }

  // 2 passes of separable [1, 2, 1]/4 binomial smoothing remove pixel-staircase aliasing before Sobel
  const tmpSmooth = new Float32Array(w * h);
  for (let pass = 0; pass < 2; pass++) {
    for (let y = 0; y < h; y++) {
      const r = y * w;
      for (let x = 0; x < w; x++) {
        tmpSmooth[r + x] =
          0.25 * (luma[r + Math.max(0, x - 1)] + 2.0 * luma[r + x] + luma[r + Math.min(w - 1, x + 1)]);
      }
    }
    for (let y = 0; y < h; y++) {
      const rm = Math.max(0, y - 1) * w;
      const r0 = y * w;
      const rp = Math.min(h - 1, y + 1) * w;
      for (let x = 0; x < w; x++) {
        luma[r0 + x] = 0.25 * (tmpSmooth[rm + x] + 2.0 * tmpSmooth[r0 + x] + tmpSmooth[rp + x]);
      }
    }
  }

  // Separate left-side and right-side strong near-vertical edges
  let leftSumM = 0.0, leftW = 0.0, leftCount = 0;
  let rightSumM = 0.0, rightW = 0.0, rightCount = 0;
  const xLeftMax = (w * 0.42) | 0;
  const xRightMin = (w * 0.58) | 0;
  const yMin = Math.max(2, (h * 0.06) | 0);
  const yMax = Math.min(h - 2, (h * 0.90) | 0);

  for (let y = yMin; y < yMax; y++) {
    const rp = (y - 1) * w;
    const rc = y * w;
    const rn = (y + 1) * w;
    for (let x = 2; x < w - 2; x++) {
      if (x > xLeftMax && x < xRightMin) continue;
      const gx =
        luma[rp + x + 1] + 2.0 * luma[rc + x + 1] + luma[rn + x + 1] -
        (luma[rp + x - 1] + 2.0 * luma[rc + x - 1] + luma[rn + x - 1]);
      const gy =
        luma[rn + x - 1] + 2.0 * luma[rn + x] + luma[rn + x + 1] -
        (luma[rp + x - 1] + 2.0 * luma[rp + x] + luma[rp + x + 1]);
      const mag = Math.sqrt(gx * gx + gy * gy);
      if (mag < 64.0) continue;
      if (Math.abs(gx) <= 2.5 * Math.abs(gy)) continue;
      // Tangent slope m = dx / dy = -gy / gx
      const m = -gy / gx;
      if (Math.abs(m) > 0.35) continue;
      const wt = mag;
      if (x <= xLeftMax) {
        leftSumM += m * wt;
        leftW += wt;
        leftCount++;
      } else {
        rightSumM += m * wt;
        rightW += wt;
        rightCount++;
      }
    }
  }

  const minEdges = Math.max(18, Math.round(h * 0.16));
  if (leftCount < minEdges || rightCount < minEdges || leftW <= 1e-4 || rightW <= 1e-4) {
    return { verticalKeystone: 0, confidence: 0, leftSlope: 0, rightSlope: 0 };
  }

  const leftSlope = leftSumM / leftW;
  const rightSlope = rightSumM / rightW;
  // Require true opposite-side convergence (left leaning inward right, right leaning inward left, or vice versa)
  const oppositeLean = leftSlope * rightSlope < -0.0004;
  if (!oppositeLean) {
    return { verticalKeystone: 0, confidence: 0, leftSlope: round3(leftSlope), rightSlope: round3(rightSlope) };
  }

  const convergence = 0.5 * (rightSlope - leftSlope);
  // Convert dx/dy convergence into normalized projective parameter p = (verticalKeystone / 100) * 0.65
  // Note: edges sit around |u| ~ 0.65 rather than 1.0, so p_est ~ convergence * (h / w) / 0.65
  const pEst = (convergence * (h / Math.max(1, w))) / 0.65;
  // Damp to 75% for natural architectural feel (pure 100% can look subtly top-heavy)
  const rawKv = (pEst / 0.65) * 100.0 * 0.75;
  const kv = Math.round(clamp(rawKv, -18, 18));
  const confidence = clamp(
    smoothstep(minEdges, minEdges * 3, Math.min(leftCount, rightCount)) *
      smoothstep(0.018, 0.08, Math.abs(convergence)),
    0.0,
    1.0
  );

  if (Math.abs(kv) < 3 || confidence < 0.35) {
    return { verticalKeystone: 0, confidence: round3(confidence), leftSlope: round3(leftSlope), rightSlope: round3(rightSlope) };
  }
  return {
    verticalKeystone: kv,
    confidence: round3(confidence),
    leftSlope: round3(leftSlope),
    rightSlope: round3(rightSlope),
  };
}

/**
 * Applies exact 2D projective homography (vertical & horizontal keystone straightening)
 * with exact inscribed scale (zero black corners) and Catmull-Rom bicubic sampling.
 *
 * - `verticalKeystone > 0`: widens top (fixes tilted-up "falling buildings" convergence).
 * - `verticalKeystone < 0`: widens bottom (fixes tilted-down convergence).
 * - `horizontalKeystone > 0`: widens right edge (fixes angled facade from left).
 */
export function applyPerspectiveRgba(rgba, srcW, srcH, verticalKeystone = 0, horizontalKeystone = 0) {
  const kv = clamp(Number(verticalKeystone || 0), -25, 25);
  const kh = clamp(Number(horizontalKeystone || 0), -25, 25);
  if (Math.abs(kv) < 0.25 && Math.abs(kh) < 0.25) {
    return { data: new Uint8ClampedArray(rgba), width: srcW, height: srcH };
  }

  const p = (kv / 100.0) * 0.65;
  const q = (kh / 100.0) * 0.65;
  // Exact inscribed scale s guarantees |u_src| <= 1 and |v_src| <= 1 at all 4 output corners
  const s = 1.0 / (1.0 + Math.abs(p) + Math.abs(q));

  const outW = srcW;
  const outH = srcH;
  const dst = new Uint8ClampedArray(outW * outH * 4);
  const halfSrcW = (srcW - 1) * 0.5;
  const halfSrcH = (srcH - 1) * 0.5;
  const invOutW = outW > 1 ? 2.0 / (outW - 1) : 0.0;
  const invOutH = outH > 1 ? 2.0 / (outH - 1) : 0.0;

  let outOff = 0;
  for (let oy = 0; oy < outH; oy++) {
    const v = oy * invOutH - 1.0;
    const sv = s * v;
    const baseDenom = 1.0 - p * sv;
    for (let ox = 0; ox < outW; ox++) {
      const u = ox * invOutW - 1.0;
      const su = s * u;
      const denom = baseDenom - q * su;
      const invD = 1.0 / Math.max(0.2, denom);
      const uSrc = su * invD;
      const vSrc = sv * invD;

      const fx = (uSrc + 1.0) * halfSrcW;
      const fy = (vSrc + 1.0) * halfSrcH;
      const ix = Math.floor(fx);
      const iy = Math.floor(fy);
      const tx = fx - ix;
      const ty = fy - iy;

      const wx0 = catmullRom(-1.0 - tx);
      const wx1 = catmullRom(-tx);
      const wx2 = catmullRom(1.0 - tx);
      const wx3 = catmullRom(2.0 - tx);
      const wy0 = catmullRom(-1.0 - ty);
      const wy1 = catmullRom(-ty);
      const wy2 = catmullRom(1.0 - ty);
      const wy3 = catmullRom(2.0 - ty);

      const x0 = clamp(ix - 1, 0, srcW - 1);
      const x1 = clamp(ix, 0, srcW - 1);
      const x2 = clamp(ix + 1, 0, srcW - 1);
      const x3 = clamp(ix + 2, 0, srcW - 1);

      let sumR = 0.0;
      let sumG = 0.0;
      let sumB = 0.0;

      for (let ky = 0; ky <= 3; ky++) {
        const wy = ky === 0 ? wy0 : ky === 1 ? wy1 : ky === 2 ? wy2 : wy3;
        const row = clamp(iy - 1 + ky, 0, srcH - 1) * srcW;
        const o0 = (row + x0) << 2;
        const o1 = (row + x1) << 2;
        const o2 = (row + x2) << 2;
        const o3 = (row + x3) << 2;

        sumR += wy * (wx0 * rgba[o0] + wx1 * rgba[o1] + wx2 * rgba[o2] + wx3 * rgba[o3]);
        sumG += wy * (wx0 * rgba[o0 + 1] + wx1 * rgba[o1 + 1] + wx2 * rgba[o2 + 1] + wx3 * rgba[o3 + 1]);
        sumB += wy * (wx0 * rgba[o0 + 2] + wx1 * rgba[o1 + 2] + wx2 * rgba[o2 + 2] + wx3 * rgba[o3 + 2]);
      }

      const alphaIdx = (clamp(iy, 0, srcH - 1) * srcW + clamp(ix, 0, srcW - 1)) << 2;
      dst[outOff++] = clamp((sumR + 0.5) | 0, 0, 255);
      dst[outOff++] = clamp((sumG + 0.5) | 0, 0, 255);
      dst[outOff++] = clamp((sumB + 0.5) | 0, 0, 255);
      dst[outOff++] = rgba[alphaIdx + 3];
    }
  }
  return { data: dst, width: outW, height: outH };
}

// ---------------------------------------------------------------------------
// Stage 10: Subject-Anchored Directional Light Sculpting (Dodge & Burn)
// ---------------------------------------------------------------------------

/**
 * Applies studio-style Figure-Ground separation anchored on the actual subject focal zone:
 * - Dodges (gently brightens midtones) inside the subject ellipse (`subjectLift` in 0..40)
 * - Burns (gently dims & slightly quiets chroma) outside the focal zone (`backgroundDim` in 0..45)
 */
export function applySubjectSpotlightRgba(rgba, width, height, spotlight, inPlace = false) {
  if (!spotlight || !spotlight.enabled) {
    return { data: inPlace ? rgba : new Uint8ClampedArray(rgba), width, height };
  }
  const lift = clamp(Number(spotlight.subjectLift || 0), 0, 40) / 100.0;
  const dim = clamp(Number(spotlight.backgroundDim || 0), 0, 45) / 100.0;
  if (lift < 0.005 && dim < 0.005) {
    return { data: inPlace ? rgba : new Uint8ClampedArray(rgba), width, height };
  }

  const fx = clamp(Number(spotlight.x ?? 0.5), 0.12, 0.88);
  const fy = clamp(Number(spotlight.y ?? 0.44), 0.12, 0.88);
  const rx = clamp(Number(spotlight.radiusX ?? 0.30), 0.14, 0.65);
  const ry = clamp(Number(spotlight.radiusY ?? 0.36), 0.14, 0.65);
  const invRx = 1.0 / rx;
  const invRy = 1.0 / ry;

  const dst = inPlace ? rgba : new Uint8ClampedArray(rgba.length);
  const invW = 1.0 / width;
  const invH = 1.0 / height;

  let idx = 0;
  for (let y = 0; y < height; y++) {
    const ny = (y + 0.5) * invH;
    const dy = (ny - fy) * invRy;
    const dy2 = dy * dy;
    for (let x = 0; x < width; x++) {
      const o = idx << 2;
      const nx = (x + 0.5) * invW;
      const dx = (nx - fx) * invRx;
      const d = Math.sqrt(dx * dx + dy2);

      // Smooth subject dodge inside d < 1.15, smooth background burn outside d > 0.95
      const wIn = 1.0 - smoothstep(0.25, 1.18, d);
      const wOut = smoothstep(0.92, 2.25, d);

      const rLin = SRGB8_TO_LINEAR[rgba[o]];
      const gLin = SRGB8_TO_LINEAR[rgba[o + 1]];
      const bLin = SRGB8_TO_LINEAR[rgba[o + 2]];
      linearSrgbToOklabInto(rLin, gLin, bLin, _lab);

      let lOut = _lab.l;
      let aOut = _lab.a;
      let bOut = _lab.b;

      if (lift > 0.0 && wIn > 1e-4) {
        // Midtone-centered dodge protects specular highlights from blowing out
        const midMask = smoothstep(0.06, 0.24, lOut) * (1.0 - smoothstep(0.78, 0.96, lOut));
        lOut = clamp(lOut + lift * 0.24 * wIn * midMask, 0.005, 0.996);
      }

      if (dim > 0.0 && wOut > 1e-4) {
        lOut = clamp(lOut * (1.0 - dim * 0.52 * wOut), 0.005, 0.996);
        // Slightly quiet peripheral chroma so the illuminated hero commands attention
        const cQuiet = 1.0 - dim * 0.22 * wOut;
        aOut *= cQuiet;
        bOut *= cQuiet;
      }

      gamutMapOklabToLinearSrgbInto(lOut, aOut, bOut, _rgb, 5);
      dst[o] = linearToSrgb8(_rgb.r);
      dst[o + 1] = linearToSrgb8(_rgb.g);
      dst[o + 2] = linearToSrgb8(_rgb.b);
      dst[o + 3] = rgba[o + 3];
      idx++;
    }
  }
  return { data: dst, width, height };
}

// ---------------------------------------------------------------------------
// Stage 10B: Human Darkroom Engine (Local Masks + 8-Band HSL + Split-Toning)
// ---------------------------------------------------------------------------

export const HSL_BANDS = Object.freeze([
  { key: "reds", centerDeg: 27, halfWidth: 24, maxHue: 16, maxSat: 35, maxLum: 28 },
  { key: "oranges", centerDeg: 54, halfWidth: 24, maxHue: 6, maxSat: 16, maxLum: 22 }, // skin-safe
  { key: "yellows", centerDeg: 96, halfWidth: 28, maxHue: 18, maxSat: 35, maxLum: 28 },
  { key: "greens", centerDeg: 142, halfWidth: 34, maxHue: 18, maxSat: 35, maxLum: 30 },
  { key: "cyans", centerDeg: 195, halfWidth: 32, maxHue: 18, maxSat: 35, maxLum: 30 },
  { key: "blues", centerDeg: 252, halfWidth: 36, maxHue: 18, maxSat: 35, maxLum: 32 },
  { key: "purples", centerDeg: 298, halfWidth: 32, maxHue: 18, maxSat: 35, maxLum: 28 },
  { key: "magentas", centerDeg: 340, halfWidth: 28, maxHue: 16, maxSat: 35, maxLum: 28 },
]);

/**
 * Executes authentic Lightroom / Darkroom master edits in a single fused linear-light OKLab pass:
 *  1. Linear Gradient Masks (Graduated ND sky recovery, foreground grounding, side directional light)
 *  2. Multi-Zone Radial Masks (face bounce-light catchlight, sun rim spill, distraction burn)
 *  3. 8-Channel Per-Color HSL Sculptor (independent hue/sat/lum per color family; neutral & skin protected)
 *  4. 3-Way OKLab Split-Tone Color Grading (subtle shadow/highlight filmic separation; pure black/white/skin safe)
 *
 * ZERO pixels are generated or synthesized. Every adjustment is smooth, feathered, optical math.
 */
export function applyDarkroomGradeRgba(rgba, width, height, darkroom, skinField = null, inPlace = false) {
  if (!darkroom || typeof darkroom !== "object") {
    return { data: inPlace ? rgba : new Uint8ClampedArray(rgba), width, height, summary: null };
  }
  const strength = clamp(Number(darkroom.strength ?? 1.0), 0.0, 1.0);
  if (strength < 0.01) {
    return { data: inPlace ? rgba : new Uint8ClampedArray(rgba), width, height, summary: null };
  }

  // 1. Pre-compile active Linear Gradient Masks (max 2)
  const linearMasks = [];
  if (Array.isArray(darkroom.linearMasks)) {
    for (const m of darkroom.linearMasks.slice(0, 2)) {
      if (!m || !m.enabled) continue;
      const sx = clamp(Number(m.startX ?? 0.5), -0.2, 1.2);
      const sy = clamp(Number(m.startY ?? 0.0), -0.2, 1.2);
      const ex = clamp(Number(m.endX ?? 0.5), -0.2, 1.2);
      const ey = clamp(Number(m.endY ?? 0.45), -0.2, 1.2);
      const vx = ex - sx;
      const vy = ey - sy;
      const len2 = vx * vx + vy * vy;
      if (len2 < 1e-4) continue;
      const exp = (clamp(Number(m.exposure || 0), -35, 30) / 100.0) * strength;
      const con = (clamp(Number(m.contrast || 0), -25, 25) / 100.0) * strength;
      const hi = (clamp(Number(m.highlights || 0), -30, 25) / 100.0) * strength;
      const sh = (clamp(Number(m.shadows || 0), -25, 30) / 100.0) * strength;
      const warm = (clamp(Number(m.warmth || 0), -25, 25) / 100.0) * strength;
      const sat = (clamp(Number(m.saturation || 0), -30, 25) / 100.0) * strength;
      const dh = (clamp(Number(m.dehaze || 0), -10, 35) / 100.0) * strength;
      if (
        Math.abs(exp) + Math.abs(con) + Math.abs(hi) + Math.abs(sh) + Math.abs(warm) + Math.abs(sat) + Math.abs(dh) <
        0.008
      ) {
        continue;
      }
      linearMasks.push({
        label: String(m.label || "Graduated Filter"),
        sx, sy, ex, ey, vx, vy, invLen2: 1.0 / len2,
        exp, con, hi, sh, warm, sat, dh,
      });
    }
  }

  // 2. Pre-compile active Radial Masks (max 3)
  const radialMasks = [];
  let needLocalClarity = false;
  if (Array.isArray(darkroom.radialMasks)) {
    for (const m of darkroom.radialMasks.slice(0, 3)) {
      if (!m || !m.enabled) continue;
      const cx = clamp(Number(m.x ?? 0.5), 0.02, 0.98);
      const cy = clamp(Number(m.y ?? 0.45), 0.02, 0.98);
      const rx = clamp(Number(m.radiusX ?? 0.25), 0.08, 0.75);
      const ry = clamp(Number(m.radiusY ?? 0.25), 0.08, 0.75);
      const feather = clamp(Number(m.feather ?? 0.65), 0.25, 1.0);
      const invert = Boolean(m.invert);
      const exp = (clamp(Number(m.exposure || 0), -32, 32) / 100.0) * strength;
      const sh = (clamp(Number(m.shadows || 0), -20, 30) / 100.0) * strength;
      const hi = (clamp(Number(m.highlights || 0), -25, 20) / 100.0) * strength;
      const warm = (clamp(Number(m.warmth || 0), -22, 25) / 100.0) * strength;
      const sat = (clamp(Number(m.saturation || 0), -30, 24) / 100.0) * strength;
      const clar = (clamp(Number(m.clarity || 0), -15, 28) / 100.0) * strength;
      if (Math.abs(exp) + Math.abs(sh) + Math.abs(hi) + Math.abs(warm) + Math.abs(sat) + Math.abs(clar) < 0.008) {
        continue;
      }
      if (Math.abs(clar) >= 0.015) needLocalClarity = true;
      radialMasks.push({
        label: String(m.label || "Local Brush"),
        cx, cy, invRx: 1.0 / rx, invRy: 1.0 / ry,
        edge0: Math.max(0.05, 1.0 - feather * 0.75),
        edge1: 1.0 + feather * 0.75,
        invert,
        exp, sh, hi, warm, sat, clar,
      });
    }
  }

  // 3. Pre-compile active 8-Channel HSL Color Bands
  const activeHsl = [];
  if (darkroom.hsl && typeof darkroom.hsl === "object") {
    for (const band of HSL_BANDS) {
      const bIn = darkroom.hsl[band.key];
      if (!bIn || typeof bIn !== "object") continue;
      const hue = clamp(Number(bIn.hue || 0), -band.maxHue, band.maxHue) * strength;
      const sat = (clamp(Number(bIn.sat || 0), -band.maxSat, band.maxSat) / 100.0) * strength;
      const lum = (clamp(Number(bIn.lum || 0), -band.maxLum, band.maxLum) / 100.0) * strength;
      if (Math.abs(hue) < 0.25 && Math.abs(sat) < 0.01 && Math.abs(lum) < 0.01) continue;
      activeHsl.push({
        key: band.key,
        centerDeg: band.centerDeg,
        halfWidth: band.halfWidth,
        hue,
        sat,
        lum,
      });
    }
  }

  // 4. Pre-compile 3-Way OKLab Split-Tone Color Grade
  let cg = null;
  if (darkroom.colorGrade && darkroom.colorGrade.enabled) {
    const shStr = clamp(Number(darkroom.colorGrade.shadowsStrength || 0), 0, 28) * strength;
    const hiStr = clamp(Number(darkroom.colorGrade.highlightsStrength || 0), 0, 28) * strength;
    if (shStr >= 1.0 || hiStr >= 1.0) {
      const shRad = clamp(Number(darkroom.colorGrade.shadowsHueDeg || 225), 0, 360) * DEG_TO_RAD;
      const hiRad = clamp(Number(darkroom.colorGrade.highlightsHueDeg || 62), 0, 360) * DEG_TO_RAD;
      const bal = (clamp(Number(darkroom.colorGrade.balance || 0), -50, 50) / 100.0) * 0.22;
      cg = {
        shA: Math.cos(shRad) * shStr * 0.00072,
        shB: Math.sin(shRad) * shStr * 0.00072,
        hiA: Math.cos(hiRad) * hiStr * 0.00072,
        hiB: Math.sin(hiRad) * hiStr * 0.00072,
        bal,
        shadowsStrength: Math.round(shStr),
        highlightsStrength: Math.round(hiStr),
      };
    }
  }

  if (linearMasks.length === 0 && radialMasks.length === 0 && activeHsl.length === 0 && !cg) {
    return { data: inPlace ? rgba : new Uint8ClampedArray(rgba), width, height, summary: null };
  }

  // Optional fast blurred L buffer for local radial clarity (face eyes / hero texture)
  let blurredL = null;
  if (needLocalClarity && width >= 8 && height >= 8) {
    const n = width * height;
    const lRaw = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const o = i << 2;
      lRaw[i] = linearSrgbToOklabL(SRGB8_TO_LINEAR[rgba[o]], SRGB8_TO_LINEAR[rgba[o + 1]], SRGB8_TO_LINEAR[rgba[o + 2]]);
    }
    const r = clamp(Math.round(Math.max(width, height) * 0.009), 2, 10);
    const win = 2 * r + 1;
    const invWin = 1.0 / win;
    const tmp = new Float32Array(n);
    blurredL = new Float32Array(n);
    for (let y = 0; y < height; y++) {
      const row = y * width;
      let acc = 0.0;
      for (let k = -r; k <= r; k++) acc += lRaw[row + clamp(k, 0, width - 1)];
      for (let x = 0; x < width; x++) {
        tmp[row + x] = acc * invWin;
        acc += lRaw[row + clamp(x + r + 1, 0, width - 1)] - lRaw[row + clamp(x - r, 0, width - 1)];
      }
    }
    for (let x = 0; x < width; x++) {
      let acc = 0.0;
      for (let k = -r; k <= r; k++) acc += tmp[clamp(k, 0, height - 1) * width + x];
      for (let y = 0; y < height; y++) {
        blurredL[y * width + x] = acc * invWin;
        acc += tmp[clamp(y + r + 1, 0, height - 1) * width + x] - tmp[clamp(y - r, 0, height - 1) * width + x];
      }
    }
  }

  const dst = inPlace ? rgba : new Uint8ClampedArray(rgba.length);
  const invW = 1.0 / width;
  const invH = 1.0 / height;
  const hasSkinField = Boolean(skinField && skinField.coverageFraction >= 0.015);
  const numLin = linearMasks.length;
  const numRad = radialMasks.length;
  const numHsl = activeHsl.length;

  let idx = 0;
  for (let y = 0; y < height; y++) {
    const ny = (y + 0.5) * invH;
    for (let x = 0; x < width; x++) {
      const o = idx << 2;
      const nx = (x + 0.5) * invW;

      const rLin = SRGB8_TO_LINEAR[rgba[o]];
      const gLin = SRGB8_TO_LINEAR[rgba[o + 1]];
      const bLin = SRGB8_TO_LINEAR[rgba[o + 2]];
      linearSrgbToOklabInto(rLin, gLin, bLin, _lab);

      let lOut = _lab.l;
      let aOut = _lab.a;
      let bOut = _lab.b;
      let touched = false;

      // A. Linear Gradient Masks (Graduated ND filters)
      for (let i = 0; i < numLin; i++) {
        const m = linearMasks[i];
        const t = ((nx - m.sx) * m.vx + (ny - m.sy) * m.vy) * m.invLen2;
        const w = 1.0 - smoothstep(0.0, 1.0, t);
        if (w <= 1e-4) continue;
        touched = true;

        if (m.exp !== 0.0) {
          const midProtect = smoothstep(0.02, 0.14, lOut) * (1.0 - smoothstep(0.92, 0.995, lOut));
          lOut = clamp(lOut + m.exp * 0.28 * w * (0.35 + 0.65 * midProtect), 0.005, 0.996);
        }
        if (m.hi !== 0.0) {
          const wHi = smoothstep(0.45, 0.85, lOut);
          lOut = clamp(lOut + m.hi * 0.22 * w * wHi, 0.005, 0.996);
        }
        if (m.sh !== 0.0) {
          const wSh = smoothstep(0.03, 0.18, lOut) * (1.0 - smoothstep(0.32, 0.60, lOut));
          lOut = clamp(lOut + m.sh * 0.22 * w * wSh, 0.005, 0.996);
        }
        if (m.con !== 0.0) {
          lOut = clamp(lOut - m.con * 0.10 * w * Math.sin(2.0 * PI * lOut), 0.005, 0.996);
        }
        if (m.dh !== 0.0) {
          const cHere = Math.sqrt(aOut * aOut + bOut * bOut);
          const wHaze = (1.0 - smoothstep(0.03, 0.15, cHere)) * smoothstep(0.18, 0.55, lOut);
          lOut = clamp((lOut - m.dh * 0.16 * w * wHaze) * (1.0 + m.dh * 0.14 * w * (lOut - 0.45)), 0.005, 0.996);
          const dhSat = 1.0 + m.dh * 0.30 * w;
          aOut *= dhSat;
          bOut *= dhSat;
        }
        if (m.sat !== 0.0) {
          const sScale = Math.max(0.25, 1.0 + m.sat * 0.72 * w);
          aOut *= sScale;
          bOut *= sScale;
        }
        if (m.warm !== 0.0) {
          const wLum = smoothstep(0.06, 0.24, lOut) * (1.0 - smoothstep(0.90, 0.99, lOut));
          aOut += m.warm * 0.012 * w * wLum;
          bOut += m.warm * 0.030 * w * wLum;
        }
      }

      // B. Multi-Zone Radial Masks (Face bounce light, directional sun spill, distraction burn)
      for (let i = 0; i < numRad; i++) {
        const m = radialMasks[i];
        const dx = (nx - m.cx) * m.invRx;
        const dy = (ny - m.cy) * m.invRy;
        const d = Math.sqrt(dx * dx + dy * dy);
        let w = 1.0 - smoothstep(m.edge0, m.edge1, d);
        if (m.invert) w = 1.0 - w;
        if (w <= 1e-4) continue;
        touched = true;

        if (m.exp !== 0.0) {
          const midMask = smoothstep(0.04, 0.20, lOut) * (1.0 - smoothstep(0.84, 0.98, lOut));
          lOut = clamp(lOut + m.exp * 0.26 * w * (0.30 + 0.70 * midMask), 0.005, 0.996);
        }
        if (m.sh !== 0.0) {
          const wSh = smoothstep(0.03, 0.18, lOut) * (1.0 - smoothstep(0.32, 0.62, lOut));
          lOut = clamp(lOut + m.sh * 0.24 * w * wSh, 0.005, 0.996);
        }
        if (m.hi !== 0.0) {
          const wHi = smoothstep(0.50, 0.86, lOut);
          lOut = clamp(lOut + m.hi * 0.20 * w * wHi, 0.005, 0.996);
        }
        if (m.clar !== 0.0 && blurredL) {
          const hp = _lab.l - blurredL[idx];
          const midGate = smoothstep(0.08, 0.24, lOut) * (1.0 - smoothstep(0.82, 0.96, lOut));
          lOut = clamp(lOut + clamp(hp * m.clar * 1.45 * w * midGate, -0.06, 0.06), 0.005, 0.996);
        }
        if (m.sat !== 0.0) {
          const sScale = Math.max(0.25, 1.0 + m.sat * 0.68 * w);
          aOut *= sScale;
          bOut *= sScale;
        }
        if (m.warm !== 0.0) {
          const wLum = smoothstep(0.08, 0.25, lOut) * (1.0 - smoothstep(0.90, 0.99, lOut));
          aOut += m.warm * 0.011 * w * wLum;
          bOut += m.warm * 0.028 * w * wLum;
        }
      }

      // C. 8-Channel Per-Color HSL Sculptor (neutral & skin-safe)
      if (numHsl > 0) {
        const cNow = Math.sqrt(aOut * aOut + bOut * bOut);
        if (cNow > 0.007) {
          const cGate = smoothstep(0.007, 0.026, cNow);
          const hDeg = hueFromAB(aOut, bOut, cNow);
          let dHue = 0.0;
          let dSat = 0.0;
          let dLum = 0.0;
          for (let k = 0; k < numHsl; k++) {
            const b = activeHsl[k];
            const dist = angleDiffDeg(hDeg, b.centerDeg);
            if (dist >= b.halfWidth) continue;
            const wBand = 0.5 * (1.0 + Math.cos((PI * dist) / b.halfWidth));
            dHue += b.hue * wBand;
            dSat += b.sat * wBand;
            dLum += b.lum * wBand;
          }
          if (Math.abs(dHue) > 0.05 || Math.abs(dSat) > 0.004 || Math.abs(dLum) > 0.004) {
            touched = true;
            const cNew = clamp(cNow * Math.max(0.18, 1.0 + dSat * 0.68 * cGate), 0.0, 0.28);
            const hRad = (hDeg + dHue * cGate) * DEG_TO_RAD;
            aOut = cNew * Math.cos(hRad);
            bOut = cNew * Math.sin(hRad);
            if (Math.abs(dLum) > 0.004) {
              const lGate = smoothstep(0.06, 0.22, lOut) * (1.0 - smoothstep(0.84, 0.98, lOut));
              lOut = clamp(lOut + dLum * 0.22 * cGate * lGate, 0.005, 0.996);
            }
          }
        }
      }

      // D. 3-Way OKLab Split-Tone Color Grading (protects pure blacks, specular whites, and skin)
      if (cg) {
        const wSh = smoothstep(0.55 + cg.bal, 0.14 + cg.bal, lOut) * smoothstep(0.02, 0.12, lOut);
        const wHi = smoothstep(0.45 + cg.bal, 0.84 + cg.bal, lOut) * (1.0 - smoothstep(0.92, 0.99, lOut));
        if (wSh > 1e-4 || wHi > 1e-4) {
          touched = true;
          const wSkin = hasSkinField ? skinField.sample(nx, ny) : 0.0;
          const skinAtten = 1.0 - 0.65 * smoothstep(0.15, 0.45, wSkin);
          aOut += (cg.shA * wSh + cg.hiA * wHi) * skinAtten;
          bOut += (cg.shB * wSh + cg.hiB * wHi) * skinAtten;
        }
      }

      if (!touched) {
        dst[o] = rgba[o];
        dst[o + 1] = rgba[o + 1];
        dst[o + 2] = rgba[o + 2];
        dst[o + 3] = rgba[o + 3];
        idx++;
        continue;
      }

      const cFinal = Math.sqrt(aOut * aOut + bOut * bOut);
      if (cFinal > 0.28) {
        const sc = 0.28 / cFinal;
        aOut *= sc;
        bOut *= sc;
      }

      gamutMapOklabToLinearSrgbInto(lOut, aOut, bOut, _rgb, 5);
      dst[o] = linearToSrgb8(_rgb.r);
      dst[o + 1] = linearToSrgb8(_rgb.g);
      dst[o + 2] = linearToSrgb8(_rgb.b);
      dst[o + 3] = rgba[o + 3];
      idx++;
    }
  }

  return {
    data: dst,
    width,
    height,
    summary: {
      linearCount: linearMasks.length,
      radialCount: radialMasks.length,
      hslBands: activeHsl.map((b) => b.key),
      colorGrade: cg,
      linearMasks,
      radialMasks,
    },
  };
}

// ---------------------------------------------------------------------------
// Stage 11 (M10): Optical Shallow Depth-of-Field / Background Softening
// ---------------------------------------------------------------------------

function separableBoxBlurRgba(src, width, height, radius) {
  const r = clamp(Math.round(radius), 1, 24);
  const n = width * height;
  const tmp = new Uint8ClampedArray(n * 4);
  const dst = new Uint8ClampedArray(n * 4);
  const win = 2 * r + 1;
  const invWin = 1.0 / win;

  // Horizontal pass (O(1) sliding window)
  for (let y = 0; y < height; y++) {
    const rowOff = y * width;
    let sumR = 0, sumG = 0, sumB = 0;
    for (let k = -r; k <= r; k++) {
      const sx = clamp(k, 0, width - 1);
      const o = (rowOff + sx) << 2;
      sumR += src[o];
      sumG += src[o + 1];
      sumB += src[o + 2];
    }
    for (let x = 0; x < width; x++) {
      const o = (rowOff + x) << 2;
      tmp[o] = (sumR * invWin + 0.5) | 0;
      tmp[o + 1] = (sumG * invWin + 0.5) | 0;
      tmp[o + 2] = (sumB * invWin + 0.5) | 0;
      tmp[o + 3] = src[o + 3];

      const xRem = clamp(x - r, 0, width - 1);
      const xAdd = clamp(x + r + 1, 0, width - 1);
      const oRem = (rowOff + xRem) << 2;
      const oAdd = (rowOff + xAdd) << 2;
      sumR += src[oAdd] - src[oRem];
      sumG += src[oAdd + 1] - src[oRem + 1];
      sumB += src[oAdd + 2] - src[oRem + 2];
    }
  }

  // Vertical pass (O(1) sliding window)
  for (let x = 0; x < width; x++) {
    let sumR = 0, sumG = 0, sumB = 0;
    for (let k = -r; k <= r; k++) {
      const sy = clamp(k, 0, height - 1);
      const o = (sy * width + x) << 2;
      sumR += tmp[o];
      sumG += tmp[o + 1];
      sumB += tmp[o + 2];
    }
    for (let y = 0; y < height; y++) {
      const o = (y * width + x) << 2;
      dst[o] = (sumR * invWin + 0.5) | 0;
      dst[o + 1] = (sumG * invWin + 0.5) | 0;
      dst[o + 2] = (sumB * invWin + 0.5) | 0;
      dst[o + 3] = tmp[o + 3];

      const yRem = clamp(y - r, 0, height - 1);
      const yAdd = clamp(y + r + 1, 0, height - 1);
      const oRem = (yRem * width + x) << 2;
      const oAdd = (yAdd * width + x) << 2;
      sumR += tmp[oAdd] - tmp[oRem];
      sumG += tmp[oAdd + 1] - tmp[oRem + 1];
      sumB += tmp[oAdd + 2] - tmp[oRem + 2];
    }
  }
  return dst;
}

/**
 * Optical Shallow Depth-of-Field falloff: keeps the subject elliptical focal plane 100% tack-sharp
 * while smoothly softening distracting background clutter with a 2-pass optical Gaussian blur.
 */
export function applyDepthOfFieldRgba(rgba, width, height, dofSpec, skinField = null) {
  if (!dofSpec || !dofSpec.enabled || width < 16 || height < 16) {
    return { data: new Uint8ClampedArray(rgba), width, height };
  }
  const strength = clamp(Number(dofSpec.blurStrength || 0), 0, 60);
  if (strength < 2) {
    return { data: new Uint8ClampedArray(rgba), width, height };
  }

  const fx = clamp(Number(dofSpec.focusX ?? 0.5), 0.12, 0.88);
  const fy = clamp(Number(dofSpec.focusY ?? 0.44), 0.12, 0.88);
  const rx = clamp(Number(dofSpec.radiusX ?? 0.24), 0.12, 0.55);
  const ry = clamp(Number(dofSpec.radiusY ?? 0.34), 0.14, 0.62);
  const invRx = 1.0 / rx;
  const invRy = 1.0 / ry;

  // Scale blur radius proportionally to image size so preview & full-res export match visually
  const maxDim = Math.max(width, height);
  const blurRadius = clamp(Math.round(maxDim * 0.0075 * (strength / 30.0)), 2, 18);
  // 2 passes of separable box blur give a smooth tent/Gaussian optical bokeh falloff
  let blurred = separableBoxBlurRgba(rgba, width, height, blurRadius);
  blurred = separableBoxBlurRgba(blurred, width, height, Math.max(1, Math.round(blurRadius * 0.75)));

  const dst = new Uint8ClampedArray(rgba.length);
  const invW = 1.0 / width;
  const invH = 1.0 / height;
  const maxBlend = clamp(0.45 + (strength / 60.0) * 0.55, 0.0, 1.0);
  const protectSkin = Boolean(dofSpec.protectSkin && skinField && skinField.coverageFraction >= 0.015);

  let idx = 0;
  for (let y = 0; y < height; y++) {
    const ny = (y + 0.5) * invH;
    const dy = (ny - fy) * invRy;
    const dy2 = dy * dy;
    for (let x = 0; x < width; x++) {
      const o = idx << 2;
      const nx = (x + 0.5) * invW;
      const dx = (nx - fx) * invRx;
      const d = Math.sqrt(dx * dx + dy2);

      let wBlur = smoothstep(0.82, 1.85, d) * maxBlend;
      if (protectSkin && wBlur > 0.0) {
        const sp = skinField.sample(nx, ny);
        wBlur *= 1.0 - smoothstep(0.14, 0.42, sp);
      }

      if (wBlur <= 1e-4) {
        dst[o] = rgba[o];
        dst[o + 1] = rgba[o + 1];
        dst[o + 2] = rgba[o + 2];
        dst[o + 3] = rgba[o + 3];
      } else {
        const invB = 1.0 - wBlur;
        dst[o] = (rgba[o] * invB + blurred[o] * wBlur + 0.5) | 0;
        dst[o + 1] = (rgba[o + 1] * invB + blurred[o + 1] * wBlur + 0.5) | 0;
        dst[o + 2] = (rgba[o + 2] * invB + blurred[o + 2] * wBlur + 0.5) | 0;
        dst[o + 3] = rgba[o + 3];
      }
      idx++;
    }
  }
  return { data: dst, width, height };
}

// ---------------------------------------------------------------------------
// Stage 11B: Deterministic 57-Rule Optical Pass (Zero AI — Pure Math)
// ---------------------------------------------------------------------------

/**
 * Applies the deterministic non-AI optical rules from the 57-Rule Photography Study:
 *  - T6: Sky density graduated ND (up to -0.22 EV top-down above horizon, masked off faces & foreground silhouettes)
 *  - L7: Night sky deepener (pulls lifted grey Night-Sight sky into twilight indigo while keeping warm lanterns)
 *  - C7: Edge patrol bright-blob quietener (up to -0.18 EV along distracting bright border strips > 4%)
 *  - L6 / P8: Backlit face catchlight recovery (P2-safe anti-ash warm chroma on deep skin)
 *  - D3: Background quieting (-6% relative chroma outside hero subject ellipse; never greys out)
 *  - D4: 3-plane depth foreground anchor (-0.08 EV whisper grounding on landscapes/streets)
 *  - D6: Sharp eyes / hero micro-acutance (eye-line band / hero focus; preserves P4 skin & L8/P6 speculars)
 */
export function applyRules57OpticalPassRgba(
  rgba,
  width,
  height,
  stats,
  signals,
  rule57,
  inPlace = false,
  darkroomSummary = null
) {
  const ops = {
    skyDensityApplied: false,
    nightSkyDeepened: false,
    edgePatrolBurned: false,
    backlitFaceRescued: false,
    bgQuieted: false,
    foregroundAnchored: false,
    subjectSharpened: false,
  };
  if (!signals || !rule57 || width < 16 || height < 16) {
    return { data: inPlace ? rgba : new Uint8ClampedArray(rgba), width, height, ops };
  }

  // Overlap detection so AI Darkroom masks and deterministic 57-rule optical passes complement rather than double-stack
  const drLin = Array.isArray(darkroomSummary?.linearMasks) ? darkroomSummary.linearMasks : [];
  const drRad = Array.isArray(darkroomSummary?.radialMasks) ? darkroomSummary.radialMasks : [];
  const aiHasTopSkyNd = drLin.some((m) => m.sy < 0.25 && (m.exp < -0.02 || m.hi < -0.04));
  const aiHasBottomAnchor = drLin.some((m) => m.sy > 0.75 && m.exp < -0.02);
  const aiHasFaceDodge = drRad.some((m) => (m.exp || 0) > 0.02 || (m.sh || 0) > 0.04);

  const isOn = (id) => rule57[id] !== false;
  const skinField = stats.skinField;
  const hasSkinField = Boolean(skinField && skinField.coverageFraction >= 0.015);
  const subCx = stats.subjectCenterX;
  const subCy = stats.subjectCenterY;

  const fogLike = Boolean(stats.isFogLike);
  const doT6Sky = !fogLike && isOn("T6") && !aiHasTopSkyNd && signals.hasSky && stats.nightWeight < 0.45;
  const doL7Night = isOn("L7") && !aiHasTopSkyNd && stats.nightWeight >= 0.40 && signals.upperBandL > 0.39;
  const blobs = signals.edgeBrightBlobs || { top: 0, bottom: 0, left: 0, right: 0, maxFrac: 0 };
  const doC7Edge = !fogLike && isOn("C7") && blobs.maxFrac > 0.18;
  const doL6Face =
    (isOn("L6") || isOn("P8")) &&
    !aiHasFaceDodge &&
    signals.hasPortrait &&
    Boolean(signals.faceBox) &&
    signals.faceLumaDeficitEv >= 0.65;
  const doD3BgQuiet = isOn("D3") && stats.subjectConfidence >= 0.45;
  const doD4Depth = isOn("D4") && !aiHasBottomAnchor && !signals.hasPortrait && (signals.depthLayers?.spread || 0) >= 0.08;
  const doD6Sharp = isOn("D6") && stats.subjectConfidence >= 0.45;
  const guardSpeculars = isOn("L8") || isOn("P6");

  if (!doT6Sky && !doL7Night && !doC7Edge && !doL6Face && !doD3BgQuiet && !doD4Depth && !doD6Sharp) {
    return { data: inPlace ? rgba : new Uint8ClampedArray(rgba), width, height, ops };
  }

  ops.skyDensityApplied = doT6Sky;
  ops.nightSkyDeepened = doL7Night;
  ops.edgePatrolBurned = doC7Edge;
  ops.backlitFaceRescued = doL6Face;
  ops.bgQuieted = doD3BgQuiet;
  ops.foregroundAnchored = doD4Depth;
  ops.subjectSharpened = doD6Sharp;

  // Fast 1-pass blurred L for D6 Sharp Eyes / Subject Micro-Acutance
  let blurredL = null;
  if (doD6Sharp) {
    const n = width * height;
    const lRaw = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const o = i << 2;
      lRaw[i] = linearSrgbToOklabL(SRGB8_TO_LINEAR[rgba[o]], SRGB8_TO_LINEAR[rgba[o + 1]], SRGB8_TO_LINEAR[rgba[o + 2]]);
    }
    const r = clamp(Math.round(Math.max(width, height) * 0.004), 1, 5);
    const invWin = 1.0 / (2 * r + 1);
    const tmp = new Float32Array(n);
    blurredL = new Float32Array(n);
    for (let y = 0; y < height; y++) {
      const row = y * width;
      let acc = 0.0;
      for (let k = -r; k <= r; k++) acc += lRaw[row + clamp(k, 0, width - 1)];
      for (let x = 0; x < width; x++) {
        tmp[row + x] = acc * invWin;
        acc += lRaw[row + clamp(x + r + 1, 0, width - 1)] - lRaw[row + clamp(x - r, 0, width - 1)];
      }
    }
    for (let x = 0; x < width; x++) {
      let acc = 0.0;
      for (let k = -r; k <= r; k++) acc += tmp[clamp(k, 0, height - 1) * width + x];
      for (let y = 0; y < height; y++) {
        blurredL[y * width + x] = acc * invWin;
        acc += tmp[clamp(y + r + 1, 0, height - 1) * width + x] - tmp[clamp(y - r, 0, height - 1) * width + x];
      }
    }
  }

  const skyHorizonY = clamp(signals.skyHorizonY || 0.44, 0.20, 0.72);
  const fb = signals.faceBox;
  const fCx = fb ? 0.5 * (fb.minX + fb.maxX) : subCx;
  const fCy = fb ? 0.5 * (fb.minY + fb.maxY) : subCy;
  const fRx = fb ? Math.max(0.10, (fb.maxX - fb.minX) * 0.65) : 0.18;
  const fRy = fb ? Math.max(0.12, (fb.maxY - fb.minY) * 0.65) : 0.22;
  const deepSkinFace = signals.faceMedianL < 0.56;
  const eyeY = signals.eyeLineY > 0 ? signals.eyeLineY : subCy;

  const edgeTopOn = doC7Edge && blobs.top > 0.10;
  const edgeBotOn = doC7Edge && blobs.bottom > 0.10;
  const edgeLeftOn = doC7Edge && blobs.left > 0.10;
  const edgeRightOn = doC7Edge && blobs.right > 0.10;

  const dst = inPlace ? rgba : new Uint8ClampedArray(rgba.length);
  const invW = 1.0 / width;
  const invH = 1.0 / height;
  let idx = 0;

  for (let y = 0; y < height; y++) {
    const ny = (y + 0.5) * invH;
    for (let x = 0; x < width; x++) {
      const nx = (x + 0.5) * invW;
      const o = idx << 2;

      const rLin = SRGB8_TO_LINEAR[rgba[o]];
      const gLin = SRGB8_TO_LINEAR[rgba[o + 1]];
      const bLin = SRGB8_TO_LINEAR[rgba[o + 2]];
      linearSrgbToOklabInto(rLin, gLin, bLin, _lab);

      const lIn = _lab.l;
      let lOut = lIn;
      let aOut = _lab.a;
      let bOut = _lab.b;
      let touched = false;

      // L8 / P6: Protect specular highlights & eye catchlights (Y >= 235 ~ L >= 0.91)
      const isSpecular = guardSpeculars && lIn >= 0.91;
      const wSkin = hasSkinField ? skinField.sample(nx, ny) : 0.0;
      const dSub = Math.hypot((nx - subCx) / 0.28, (ny - subCy) / 0.34);

      // 1. T6: Optical Sky Density Graduated ND (top -> horizon, sky pixels only)
      if (doT6Sky && ny < skyHorizonY && !isSpecular && lOut > 0.34) {
        const wGrad = 1.0 - smoothstep(0.0, skyHorizonY, ny);
        const wSkyPixel = smoothstep(0.34, 0.52, lOut) * (1.0 - smoothstep(0.15, 0.42, wSkin));
        const w = wGrad * wSkyPixel;
        if (w > 1e-4) {
          touched = true;
          const hiBias = 0.45 + 0.55 * smoothstep(0.45, 0.88, lOut);
          lOut = clamp(lOut - 0.052 * w * hiBias, 0.014, 0.994);
          // Retain cerulean / sunset sky chroma subtly as density deepens
          aOut *= 1.0 + 0.06 * w;
          bOut *= 1.0 + 0.08 * w;
        }
      }

      // 2. L7: Night Sky Deepener (pulls grey Night-Sight twilight sky down without touching warm lanterns)
      if (doL7Night && ny < 0.40 && !isSpecular && lOut > 0.22 && lOut < 0.74) {
        const cNow = Math.sqrt(aOut * aOut + bOut * bOut);
        const hNow = cNow > 1e-5 ? hueFromAB(aOut, bOut, cNow) : 240;
        const isWarmLantern = cNow > 0.05 && hNow >= 18 && hNow <= 92;
        if (!isWarmLantern) {
          const wNight = (1.0 - smoothstep(0.06, 0.40, ny)) * (1.0 - smoothstep(0.20, 0.45, wSkin));
          if (wNight > 1e-4) {
            touched = true;
            lOut = clamp(lOut - 0.065 * wNight * smoothstep(0.22, 0.48, lOut), 0.02, 0.994);
          }
        }
      }

      // 3. C7: Edge Patrol Bright-Blob Quietener (outer 10% border strips > 4% bright)
      if (doC7Edge && !isSpecular && lOut > 0.62 && dSub > 0.95 && wSkin < 0.18) {
        let wEdge = 0.0;
        if (edgeTopOn && ny < 0.11) wEdge = Math.max(wEdge, 1.0 - smoothstep(0.0, 0.11, ny));
        if (edgeBotOn && ny > 0.89) wEdge = Math.max(wEdge, smoothstep(0.89, 1.0, ny));
        if (edgeLeftOn && nx < 0.11) wEdge = Math.max(wEdge, 1.0 - smoothstep(0.0, 0.11, nx));
        if (edgeRightOn && nx > 0.89) wEdge = Math.max(wEdge, smoothstep(0.89, 1.0, nx));
        if (wEdge > 1e-4) {
          touched = true;
          const wBright = smoothstep(0.62, 0.85, lOut);
          lOut = clamp(lOut - (0.018 * (1.0 - 0.5 * (stats.nightWeight || 0.0))) * wEdge * wBright, 0.014, 0.994);
          aOut *= 1.0 - 0.08 * wEdge * wBright;
          bOut *= 1.0 - 0.08 * wEdge * wBright;
        }
      }

      // 4. L6 / P8: Backlit Face Catchlight Recovery (respects P2 anti-ash on deep skin)
      if (doL6Face && !isSpecular && lOut < 0.78) {
        const dFace = Math.hypot((nx - fCx) / fRx, (ny - fCy) / fRy);
        const wFace = (1.0 - smoothstep(0.35, 1.35, dFace)) * smoothstep(0.08, 0.35, lOut);
        if (wFace > 1e-4) {
          touched = true;
          if (deepSkinFace) {
            // P2 invariant: warm luminous chroma boost, keep L lift <= +0.022
            lOut = clamp(lOut + 0.022 * wFace, 0.014, 0.994);
            aOut *= 1.0 + 0.08 * wFace;
            bOut *= 1.0 + 0.10 * wFace;
          } else {
            lOut = clamp(lOut + 0.038 * wFace * (1.0 - smoothstep(0.62, 0.78, lOut)), 0.014, 0.994);
          }
        }
      }

      // 5. D3: Background Quieting (-6% relative chroma outside hero subject; never greys out)
      if (doD3BgQuiet && dSub > 0.90 && wSkin < 0.20) {
        const wBg = smoothstep(0.90, 1.50, dSub);
        if (wBg > 1e-4) {
          touched = true;
          const sQuiet = 1.0 - 0.06 * wBg;
          aOut *= sQuiet;
          bOut *= sQuiet;
        }
      }

      // 6. D4: Foreground 3-Plane Depth Anchor (gentle bottom grounding on wide landscapes/streets)
      if (doD4Depth && ny > 0.78 && !isSpecular && lOut < 0.78) {
        const wFg = smoothstep(0.78, 1.0, ny) * (1.0 - smoothstep(0.60, 0.78, lOut));
        if (wFg > 1e-4) {
          touched = true;
          lOut = clamp(lOut - 0.020 * wFg, 0.014, 0.994);
        }
      }

      // 7. D6: Sharp Eyes & Crisp Subject Detail (localized micro-acutance on eye-line / hero; protects P4 cheek skin)
      if (doD6Sharp && blurredL && !isSpecular && lOut > 0.12 && lOut < 0.88) {
        let wSharp = 0.0;
        if (signals.hasPortrait && fb) {
          // Focus specifically on the portrait eye-line band so eyes sparkle while cheek pores stay P4-smooth
          const dxEye = (nx - fCx) / Math.max(0.08, (fb.maxX - fb.minX) * 0.58);
          const dyEye = (ny - eyeY) / 0.07;
          const dEye = Math.hypot(dxEye, dyEye);
          wSharp = 1.0 - smoothstep(0.35, 1.15, dEye);
        } else if (dSub < 1.05) {
          wSharp = 1.0 - smoothstep(0.35, 1.05, dSub);
        }
        if (wSharp > 1e-4) {
          const hp = lIn - blurredL[idx];
          if (Math.abs(hp) > 0.002) {
            touched = true;
            lOut = clamp(lOut + clamp(hp * 0.24 * wSharp, -0.028, 0.028), 0.014, 0.994);
          }
        }
      }

      if (!touched) {
        dst[o] = rgba[o];
        dst[o + 1] = rgba[o + 1];
        dst[o + 2] = rgba[o + 2];
        dst[o + 3] = rgba[o + 3];
        idx++;
        continue;
      }

      gamutMapOklabToLinearSrgbInto(lOut, aOut, bOut, _rgb, 5);
      dst[o] = linearToSrgb8(_rgb.r);
      dst[o + 1] = linearToSrgb8(_rgb.g);
      dst[o + 2] = linearToSrgb8(_rgb.b);
      dst[o + 3] = rgba[o + 3];
      idx++;
    }
  }

  return { data: dst, width, height, ops };
}

// ---------------------------------------------------------------------------
// Stage 12 (M8): Deterministic Composition Crop (C3, C4, C5, C7, C8, C9, C12)
// ---------------------------------------------------------------------------

/**
 * Computes a safe, aspect-preserving photography composition crop using deterministic scene signals:
 *  0. C5 Symmetry & One-Point Perspective Override: suppresses off-center thirds crops on symmetric corridors/alleys
 *  1. C12 Looking Room / Lead Room when a portrait subject faces left or right (`|gazeBiasX| >= 0.16`)
 *  2. C4 Eyes on Upper Third when a portrait's eye-line sits outside 28%–44% from the top
 *  3. C3 Horizon Thirds when a detected horizon cuts near the dead center (`0.43..0.57`)
 *  4. C3 Rule of Thirds / Phi placement when a clear subject sits awkwardly centered or edge-crowded
 *  5. C9 Fill the Frame (Capa) when a confident portrait/hero sits too small with excess empty borders
 *  6. C7 Edge Clutter Cleanup when busy border distractions dominate outer margins
 *  All crops obey C8 Don't Amputate (never slice faceBox, maintain >= 5% headroom).
 */
export function computeAutoCompositionCrop(stats, horizonEst, srcW, srcH, signals = null, rule57 = null) {
  const noCrop = {
    enabled: false,
    x: 0,
    y: 0,
    width: 1,
    height: 1,
    ruleApplied: "Framing Preserved",
    reason: "Original composition already balances subject and borders cleanly.",
  };
  if (!stats || srcW < 32 || srcH < 32) return noCrop;

  const isOn = (id) => !rule57 || rule57[id] !== false;
  const sx = stats.subjectCenterX;
  const sy = stats.subjectCenterY;
  const conf = stats.subjectConfidence;
  const gaze = stats.gazeBiasX || 0;
  const hasFace = (stats.skinField?.coverageFraction || 0) >= 0.020 && stats.nightWeight < 0.55;
  const sides = stats.borderSides || { left: 0, right: 0, top: 0, bottom: 0 };
  const fb = signals?.faceBox || null;

  // 0. C5 Symmetry & One-Point Perspective Override: never push symmetric corridors/alleys off-center!
  if (isOn("C5") && signals?.hasSymmetryOverride) {
    if (isOn("C7") && stats.edgeClutterScore >= 0.34) {
      const trim = clamp(0.06 + (stats.edgeClutterScore - 0.30) * 0.15, 0.06, 0.10);
      return {
        enabled: true,
        x: round3(trim * 0.5),
        y: round3(trim * 0.5),
        width: round3(1.0 - trim),
        height: round3(1.0 - trim),
        ruleApplied: "C5 Symmetry & Edge Cleanup",
        reason: "Preserves centered symmetry / one-point perspective while symmetrically cleaning outer border clutter.",
      };
    }
    return {
      ...noCrop,
      ruleApplied: "C5 Symmetry Preserved",
      reason: "Detected strong symmetry or one-point perspective — kept centered composition intact instead of forcing thirds.",
    };
  }

  // Helper: solve largest aspect-preserving crop of scale s placing (sx, sy) near (tx, ty) while enforcing C8 Don't Amputate
  const solveForTarget = (tx, ty, targetScale) => {
    const sc = clamp(targetScale, 0.72, 0.90);
    let x = clamp(sx - tx * sc, 0.0, 1.0 - sc);
    let y = clamp(sy - ty * sc, 0.0, 1.0 - sc);

    // C8 Safety margin: never slice near subject/faceBox & preserve >= 5% headroom above head
    if (isOn("C8") && fb) {
      const safeLeft = Math.max(0.0, fb.minX - 0.03);
      const safeRight = Math.min(1.0, fb.maxX + 0.03);
      const safeTop = Math.max(0.0, fb.headTopY - 0.05);
      const safeBot = Math.min(1.0, fb.maxY + 0.04);
      if (x > safeLeft) x = clamp(safeLeft, 0.0, 1.0 - sc);
      if (x + sc < safeRight) x = clamp(safeRight - sc, 0.0, 1.0 - sc);
      if (y > safeTop) y = clamp(safeTop, 0.0, 1.0 - sc);
      if (y + sc < safeBot) y = clamp(safeBot - sc, 0.0, 1.0 - sc);
    } else {
      const minPadX = 0.10 * sc;
      const minPadTop = hasFace ? 0.14 * sc : 0.10 * sc;
      const minPadBot = 0.10 * sc;
      if (sx - x < minPadX) x = clamp(sx - minPadX, 0.0, 1.0 - sc);
      if (x + sc - sx < minPadX) x = clamp(sx + minPadX - sc, 0.0, 1.0 - sc);
      if (sy - y < minPadTop) y = clamp(sy - minPadTop, 0.0, 1.0 - sc);
      if (y + sc - sy < minPadBot) y = clamp(sy + minPadBot - sc, 0.0, 1.0 - sc);
    }
    return { x: round3(x), y: round3(y), width: round3(sc), height: round3(sc) };
  };

  // 1. C12 Looking Room / Lead Room for portraits with clear facing direction
  if (isOn("C12") && hasFace && Math.abs(gaze) >= 0.16) {
    const lookingRight = gaze > 0;
    const targetX = lookingRight ? 0.35 : 0.65;
    const targetY = 0.36;
    const rect = solveForTarget(targetX, targetY, 0.82);
    const newSx = (sx - rect.x) / rect.width;
    const oldDist = Math.abs(sx - targetX);
    const newDist = Math.abs(newSx - targetX);
    if (newDist + 0.025 < oldDist || stats.edgeClutterScore >= 0.22) {
      return {
        enabled: true,
        ...rect,
        ruleApplied: "Looking Room & Rule of Thirds",
        reason: lookingRight
          ? "Shifts subject toward the left third so open breathing space sits ahead of their right-facing gaze."
          : "Shifts subject toward the right third so open breathing space sits ahead of their left-facing gaze.",
      };
    }
  }

  // 2. C4 Eyes on Upper Third when a portrait's eye-line sits outside 28%–44% from top
  if (isOn("C4") && hasFace && signals?.eyeLineY > 0 && (signals.eyeLineY < 0.26 || signals.eyeLineY > 0.44)) {
    const targetX = sx > 0.42 && sx < 0.58 && isOn("C3") ? (sides.left > sides.right ? 0.38 : 0.62) : clamp(sx, 0.34, 0.66);
    const rect = solveForTarget(targetX, 0.35, 0.84);
    const newEyeY = (signals.eyeLineY - rect.y) / rect.height;
    if (Math.abs(newEyeY - 0.35) + 0.03 < Math.abs(signals.eyeLineY - 0.35)) {
      return {
        enabled: true,
        ...rect,
        ruleApplied: "Eyes on Upper Third (C4)",
        reason: "Reframes portrait vertically so the subject's eye-line sits right on the upper third (30%–42%) with natural headroom.",
      };
    }
  }

  // 3. C3 Horizon Thirds when a confident horizon splits the frame near dead-center (50/50)
  const hY = horizonEst?.horizonNormY ?? -1;
  if (isOn("C3") && hY > 0.43 && hY < 0.57) {
    const trimTopMore = sides.top >= sides.bottom && hY >= 0.49;
    const targetH = 0.84;
    const targetW = 0.90;
    const x = round3(sides.left > sides.right ? 0.07 : 0.03);
    const y = round3(trimTopMore ? 0.14 : 0.02);
    return {
      enabled: true,
      x,
      y,
      width: targetW,
      height: targetH,
      ruleApplied: "Horizon Thirds Framing",
      reason: trimTopMore
        ? "Moves the centered horizon toward the upper third to emphasize foreground depth."
        : "Moves the centered horizon toward the lower third to open up the sky.",
    };
  }

  // 4. C3 Rule of Thirds / Phi Subject Placement when subject is confident & dead-center or edge-crowded
  if (isOn("C3") && conf >= 0.36) {
    const distLeftThird = Math.abs(sx - 0.333);
    const distRightThird = Math.abs(sx - 0.667);
    const nearCenterX = sx > 0.42 && sx < 0.58;
    let targetX;
    if (nearCenterX) {
      targetX = sides.left > sides.right ? 0.36 : 0.64;
    } else {
      targetX = distLeftThird <= distRightThird ? 0.34 : 0.66;
    }
    const targetY = hasFace || sy < 0.54 ? 0.36 : 0.64;
    const oldErr = Math.hypot(sx - targetX, sy - targetY);
    if (oldErr >= 0.085) {
      const rect = solveForTarget(targetX, targetY, 0.84);
      const newSx = (sx - rect.x) / rect.width;
      const newSy = (sy - rect.y) / rect.height;
      const newErr = Math.hypot(newSx - targetX, newSy - targetY);
      if (newErr + 0.02 < oldErr) {
        return {
          enabled: true,
          ...rect,
          ruleApplied: "Rule of Thirds Framing",
          reason: "Reframes the primary subject closer to a Rule-of-Thirds power point while trimming outer dead space.",
        };
      }
    }
  }

  // 5. C9 Fill the Frame (Capa) when a small portrait/subject is lost in excessive empty margins
  if (isOn("C9") && hasFace && fb && fb.areaFrac < 0.025 && conf >= 0.48) {
    const rect = solveForTarget(clamp(sx, 0.35, 0.65), 0.36, 0.78);
    return {
      enabled: true,
      ...rect,
      ruleApplied: "Fill the Frame (C9)",
      reason: "Gets closer to a small subject so their expression commands the frame cleanly.",
    };
  }

  // 6. C7 Edge Clutter Cleanup when borders have distracting detail
  if (isOn("C7") && stats.edgeClutterScore >= 0.25) {
    const trim = clamp(0.06 + stats.edgeClutterScore * 0.08, 0.06, 0.13);
    const w = round3(1.0 - trim);
    const h = round3(1.0 - trim);
    const lrSum = Math.max(1e-4, sides.left + sides.right);
    const tbSum = Math.max(1e-4, sides.top + sides.bottom);
    const x = round3(clamp((sides.left / lrSum) * trim, 0.0, trim));
    const y = round3(clamp((sides.top / tbSum) * trim, 0.0, trim));
    return {
      enabled: true,
      x,
      y,
      width: w,
      height: h,
      ruleApplied: "Edge Clutter Cleanup",
      reason: "Trims distracting high-contrast border clutter so the viewer's eye stays locked on the main scene.",
    };
  }

  return noCrop;
}

// ---------------------------------------------------------------------------
// GooglePhotosAdjuster (Auto Recipe + 14-Control Linear-Light Refinement)
// ---------------------------------------------------------------------------

function computeAutoControls(stats, wb, toneParams, lookParams, vigStrength, clarityActive, skinCoverage, appliedHorizonDeg) {
  const blackPull = toneParams.p1 - toneParams.y1;
  const blackPoint = clamp(Math.round(blackPull * 290.0), -100, 100);
  const wbHeadroomApprox = Math.max(0.0, lookParams.wbWarmBias * 0.25);
  const whitePoint = clamp(Math.round((toneParams.hiBoost - wbHeadroomApprox) * 340.0), -100, 100);

  const p50Mapped = evaluateToneCurve(stats.p50L, toneParams);
  const brightness = clamp(Math.round((p50Mapped - stats.p50L) * 420.0), -100, 100);

  const avgMidSlope = 0.5 * (toneParams.splS2 + toneParams.splS3);
  const contrast = clamp(Math.round((avgMidSlope - 1.0) * 78.0 + lookParams.contrastSlopeDelta * 120.0), -100, 100);

  const shadowRef = 0.32;
  const shadows = clamp(Math.round((evaluateToneCurve(shadowRef, toneParams) - shadowRef) * 180.0), -100, 100);

  const hiRef = 0.88;
  const highlights = clamp(
    Math.round((evaluateToneCurve(hiRef, toneParams) - hiRef - lookParams.highlightWarmth * 0.4) * 260.0),
    -100,
    100
  );

  const vignette = vigStrength > 0.0 ? clamp(Math.round(vigStrength * 340.0), 0, 100) : 0;
  const saturation = clamp(Math.round(lookParams.vibranceStrength * 48.0), -100, 100);
  const warmth = clamp(Math.round((wb.r - wb.b) * 190.0 + lookParams.highlightWarmth * 1200.0), -100, 100);
  const tint = clamp(Math.round((1.0 - wb.tintGain) * 700.0), -100, 100);
  const skinTone = skinCoverage >= 0.015 ? clamp(Math.round(12.0 + skinCoverage * 240.0), 0, 100) : 0;

  let skyBlueSignal = 0.0;
  if (stats.nightWeight >= 0.25) skyBlueSignal = stats.nightWeight * 36.0;
  else if (stats.p50L >= 0.56 && stats.cctKelvin >= 6200.0) skyBlueSignal = 16.0;
  const blueTone = clamp(Math.round(skyBlueSignal), 0, 100);

  const pop = clarityActive ? clamp(Math.round(lookParams.clarityStrength * 85.0), 0, 100) : 0;
  const straightenDeg = Math.abs(appliedHorizonDeg) >= 0.5 ? Math.round(appliedHorizonDeg * 100.0) / 100.0 : 0.0;

  return clampControls({
    brightness,
    contrast,
    blackPoint,
    whitePoint,
    highlights,
    shadows,
    vignette,
    saturation,
    warmth,
    tint,
    skinTone,
    blueTone,
    pop,
    straightenDeg,
  });
}

function buildLightingLut(d) {
  const size = 1025;
  const lut = new Float32Array(size);
  const br = d.brightness / 100.0;
  const ct = d.contrast / 100.0;
  const bp = d.blackPoint / 100.0;
  const wp = d.whitePoint / 100.0;
  const hi = d.highlights / 100.0;
  const sh = d.shadows / 100.0;

  const gamma = Math.pow(2.0, -0.42 * br);
  const contrastK = 0.095 * ct;

  for (let i = 0; i < size; i++) {
    const u = i / (size - 1);
    let l = u;
    if (bp !== 0.0) l += -bp * 0.085 * (1.0 - smoothstep(0.02, 0.42, u)) * smoothstep(0.0, 0.04, u);
    if (wp !== 0.0) l += wp * 0.085 * smoothstep(0.45, 0.92, u) * (1.0 - smoothstep(0.95, 1.0, u));
    if (sh !== 0.0) l += sh * 0.140 * smoothstep(0.03, 0.18, u) * (1.0 - smoothstep(0.32, 0.62, u));
    if (hi !== 0.0) l += hi * 0.130 * smoothstep(0.44, 0.72, u) * (1.0 - smoothstep(0.92, 1.0, u));
    l = clamp(l, 0.002, 0.998);
    if (br !== 0.0) l = Math.pow(l, gamma);
    if (ct !== 0.0) l = clamp(l - contrastK * Math.sin(2.0 * PI * l), 0.002, 0.998);
    if (i > 0 && l < lut[i - 1]) l = lut[i - 1];
    lut[i] = clamp(l, 0.002, 0.998);
  }
  return lut;
}

function evalLightingLut(lut, lIn) {
  const scaled = clamp(lIn, 0.0, 1.0) * (lut.length - 1);
  const lo = clamp(scaled | 0, 0, lut.length - 2);
  const t = scaled - lo;
  return lut[lo] + (lut[lo + 1] - lut[lo]) * t;
}

export function applyControlDeltaRgba(rgba, width, height, delta, inPlace = false) {
  const d = clampControls(delta);
  if (isControlsZero(d)) {
    return { data: inPlace ? rgba : new Uint8ClampedArray(rgba), width, height };
  }

  const n = width * height;
  const dst = inPlace ? rgba : new Uint8ClampedArray(n * 4);

  const wNorm = d.warmth / 100.0;
  const tNorm = d.tint / 100.0;
  const rawR = clamp(1.0 + 0.14 * wNorm, 0.80, 1.24);
  const rawG = clamp(1.0 - 0.10 * tNorm, 0.84, 1.18);
  const rawB = clamp(1.0 - 0.14 * wNorm, 0.80, 1.24);
  const yNorm = Math.max(1e-5, REC709_R * rawR + REC709_G * rawG + REC709_B * rawB);
  const wbR = rawR / yNorm;
  const wbG = rawG / yNorm;
  const wbB = rawB / yNorm;

  const hasLightingCurve =
    d.brightness !== 0 ||
    d.contrast !== 0 ||
    d.blackPoint !== 0 ||
    d.whitePoint !== 0 ||
    d.highlights !== 0 ||
    d.shadows !== 0;
  const lLut = hasLightingCurve ? buildLightingLut(d) : null;
  const needWb = d.warmth !== 0 || d.tint !== 0;

  const popStrength = (d.pop / 100.0) * 0.48;
  const usePop = d.pop > 0 && width >= 4 && height >= 4;

  const vg = d.vignette / 100.0;
  const sat = d.saturation / 100.0;
  const satScale = sat >= 0.0 ? 1.0 + 0.68 * sat : Math.max(0.04, 1.0 + 0.96 * sat);
  const sk = d.skinTone / 100.0;
  const bl = d.blueTone / 100.0;
  const hueDeg = d.hueShiftDeg;
  const dh = d.dehaze / 100.0;

  const needVig = d.vignette !== 0;
  const needSat = d.saturation !== 0;
  const needSkin = d.skinTone !== 0;
  const needBlue = d.blueTone !== 0;
  const needHue = Math.abs(hueDeg) >= 0.05;
  const needDehaze = d.dehaze !== 0;
  const needSkinMask = usePop || needSkin || needHue || needDehaze;

  const hasPixelOps =
    hasLightingCurve || needWb || usePop || needVig || needSat || needSkin || needBlue || needHue || needDehaze;

  if (hasPixelOps) {
    let clarityCtx = null;
    if (usePop) {
      const l16 = new Uint16Array(n);
      for (let i = 0; i < n; i++) {
        const o = i << 2;
        let rLin = SRGB8_TO_LINEAR[rgba[o]];
        let gLin = SRGB8_TO_LINEAR[rgba[o + 1]];
        let bLin = SRGB8_TO_LINEAR[rgba[o + 2]];
        if (needWb) {
          rLin *= wbR;
          gLin *= wbG;
          bLin *= wbB;
        }
        const lIn = linearSrgbToOklabL(rLin, gLin, bLin);
        const lMapped = lLut ? evalLightingLut(lLut, lIn) : lIn;
        l16[i] = encodeL16(lMapped);
      }
      clarityCtx = prepareStreamingClarity(width, height, l16);
    }

    let idx = 0;
    for (let y = 0; y < height; y++) {
      if (clarityCtx) clarityCtx.prepareRow(y);
      const ny = (y + 0.5) / height - 0.5;
      const ny2 = ny * ny;
      for (let x = 0; x < width; x++) {
        const o = idx << 2;
        let rLin = SRGB8_TO_LINEAR[rgba[o]];
        let gLin = SRGB8_TO_LINEAR[rgba[o + 1]];
        let bLin = SRGB8_TO_LINEAR[rgba[o + 2]];
        if (needWb) {
          rLin *= wbR;
          gLin *= wbG;
          bLin *= wbB;
        }
        linearSrgbToOklabInto(rLin, gLin, bLin, _lab);
        const lMapped = lLut ? evalLightingLut(lLut, _lab.l) : _lab.l;
        let aOut = _lab.a;
        let bOut = _lab.b;

        let wSk = 0.0;
        if (needSkinMask) {
          const c = Math.sqrt(aOut * aOut + bOut * bOut);
          if (c >= 0.015 && c <= 0.080 && _lab.l >= 0.22 && _lab.l <= 0.90) {
            wSk = skinLikelihood(_lab.l, c, hueFromAB(aOut, bOut, c));
          }
        }

        let lOut = clarityCtx
          ? clarityCtx.clarifyPixel(x, y, lMapped, lMapped, wSk, popStrength)
          : lMapped;
        lOut = clamp(lOut, 0.005, 0.996);

        if (needDehaze) {
          const cHere = Math.sqrt(aOut * aOut + bOut * bOut);
          const wHaze = (1.0 - smoothstep(0.03, 0.14, cHere)) * smoothstep(0.16, 0.55, lOut);
          const veilPull = dh * 0.18 * wHaze;
          lOut = clamp((lOut - veilPull * 0.65) * (1.0 + dh * 0.16 * (lOut - 0.45)), 0.005, 0.996);
          const satBoost = 1.0 + dh * 0.34 * (1.0 - 0.72 * wSk);
          aOut *= satBoost;
          bOut *= satBoost;
        }

        if (needVig) {
          const nx = (x + 0.5) / width - 0.5;
          const wVig = smoothstep(0.08, 0.48, nx * nx + ny2);
          lOut = clamp(lOut * (1.0 - 0.34 * vg * wVig), 0.005, 0.996);
        }

        if (needSat) {
          aOut *= satScale;
          bOut *= satScale;
        }

        if (needHue) {
          // Gentle global OKLab hue harmony rotation, attenuated 78% on skin tones so faces stay natural
          const effDeg = hueDeg * (1.0 - 0.78 * wSk);
          const rad = effDeg * DEG_TO_RAD;
          const cs = Math.cos(rad);
          const sn = Math.sin(rad);
          const ar = aOut * cs - bOut * sn;
          const br = aOut * sn + bOut * cs;
          aOut = ar;
          bOut = br;
        }

        if (needSkin && wSk > 1e-4) {
          const rotRad = sk * 8.5 * wSk * DEG_TO_RAD;
          const cs = Math.cos(rotRad);
          const sn = Math.sin(rotRad);
          const cScale = 1.0 + (sk >= 0.0 ? 0.28 : 0.22) * sk * wSk;
          const ar = (aOut * cs - bOut * sn) * cScale;
          const br = (aOut * sn + bOut * cs) * cScale;
          aOut = ar;
          bOut = br;
        }

        if (needBlue) {
          const cNow = Math.sqrt(aOut * aOut + bOut * bOut);
          if (cNow > 0.004) {
            const hDeg = hueFromAB(aOut, bOut, cNow);
            const wBl =
              (1.0 - smoothstep(22.0, 44.0, angleDiffDeg(hDeg, 238.0))) * smoothstep(0.005, 0.020, cNow);
            if (wBl > 1e-4) {
              lOut = clamp(lOut - 0.080 * bl * wBl * smoothstep(0.22, 0.50, lOut), 0.005, 0.996);
              const cScale = 1.0 + 0.55 * bl * wBl;
              const targetH = hDeg + bl * 6.0 * wBl * (hDeg < 248.0 ? 1.0 : -0.4);
              const rad = targetH * DEG_TO_RAD;
              const cNew = clamp(cNow * cScale, 0.0, 0.27);
              aOut = cNew * Math.cos(rad);
              bOut = cNew * Math.sin(rad);
            }
          }
        }

        const cFinal = Math.sqrt(aOut * aOut + bOut * bOut);
        if (cFinal > 0.28) {
          const sc = 0.28 / cFinal;
          aOut *= sc;
          bOut *= sc;
        }

        gamutMapOklabToLinearSrgbInto(lOut, aOut, bOut, _rgb, 6);
        dst[o] = linearToSrgb8(_rgb.r);
        dst[o + 1] = linearToSrgb8(_rgb.g);
        dst[o + 2] = linearToSrgb8(_rgb.b);
        dst[o + 3] = rgba[o + 3];
        idx++;
      }
    }
  } else if (!inPlace) {
    dst.set(rgba);
  }

  let out = { data: dst, width, height };
  if (Math.abs(d.verticalKeystone) >= 1 || Math.abs(d.horizontalKeystone) >= 1) {
    out = applyPerspectiveRgba(out.data, out.width, out.height, d.verticalKeystone, d.horizontalKeystone);
  }
  if (Math.abs(d.straightenDeg) >= 0.05) {
    out = rotateAndInscribedCropRgba(out.data, out.width, out.height, -d.straightenDeg);
  }
  return out;
}

// ---------------------------------------------------------------------------
// Main ClickPro Pipeline (`processRgba`)
// ---------------------------------------------------------------------------

/**
 * Runs the full ClickPro 10-rule computational photography pipeline on an RGBA Uint8ClampedArray:
 *  - Color & Tone: M1 True color, M2 Deep blacks, M3 Natural light, M4 Skin protected, M5 Crisp detail
 *  - Geometry: M6 Horizon leveled, M9 Architectural perspective / vertical keystone
 *  - Light & Depth: M7 Subject spotlight (dodge & burn), M10 Optical shallow depth-of-field
 *  - Composition: M8 Auto-Compose (Looking Room, Rule of Thirds, Horizon Thirds, Edge Clutter) or AI Crop
 */
export function processRgba(rgba, width, height, options = {}) {
  const lookKey = options.look && LOOKS[options.look] ? options.look : "TRUE_BRIGHT";
  const lookParams = LOOKS[lookKey];
  const brilliance = clamp(Number(options.brilliance || 0), -1.0, 1.0);
  const enable57 = Boolean(options.enable57Rules || options.rule57);
  const rule57 = enable57 ? { ...DEFAULT_RULE_57_MAP, ...(options.rule57 || {}) } : null;

  const toggles = { ...DEFAULT_RULE_TOGGLES, ...(options.ruleToggles || {}) };
  if (rule57) {
    toggles.m6HorizonLevel = toggles.m6HorizonLevel && rule57.C1 !== false;
    toggles.m9Perspective = toggles.m9Perspective && rule57.C2 !== false;
    toggles.m8AutoCompose =
      toggles.m8AutoCompose &&
      (rule57.C3 !== false ||
        rule57.C4 !== false ||
        rule57.C7 !== false ||
        rule57.C9 !== false ||
        rule57.C12 !== false);
    toggles.m10DepthFocus = toggles.m10DepthFocus && rule57.D5 !== false;
    toggles.m7SubjectLifted = toggles.m7SubjectLifted && (rule57.D1 !== false || rule57.D2 !== false);
    toggles.m1TrueColor = toggles.m1TrueColor && (rule57.W3 !== false || rule57.W4 !== false || rule57.T4 !== false);
    toggles.m2DeepBlacks =
      toggles.m2DeepBlacks &&
      (rule57.T1 !== false || rule57.L2 !== false || rule57.L3 !== false || rule57.T3 !== false);
    toggles.m3NaturalLight =
      toggles.m3NaturalLight &&
      (rule57.W1 !== false || rule57.W2 !== false || rule57.L4 !== false || rule57.W8 !== false);
    toggles.m4SkinProtected =
      toggles.m4SkinProtected &&
      (rule57.P1 !== false ||
        rule57.P2 !== false ||
        rule57.P3 !== false ||
        rule57.P4 !== false ||
        rule57.P5 !== false ||
        rule57.P7 !== false);
    toggles.m5CrispDetail = toggles.m5CrispDetail && rule57.T5 !== false;
  }
  const autoLevelHorizon = options.autoLevelHorizon !== false && toggles.m6HorizonLevel;

  const tStart = performance.now();

  // Stage 0: Scene analysis (160px proxy + 48x48 spatial skin coherence field + Looking Room gaze)
  const stats = analyzeScene(rgba, width, height);

  // Stage 8 detect: Horizon estimation before pixel mutation
  let detectedHorizonDeg = 0.0;
  let shouldAutoLevelHorizon = false;
  let horizonEst = { detectedAngleDeg: 0, support: 0, spanFraction: 0, spreadDeg: 0, shouldAutoLevel: false, horizonNormY: -1 };
  if (autoLevelHorizon || toggles.m8AutoCompose || enable57) {
    horizonEst = detectHorizon(rgba, width, height);
    if (autoLevelHorizon) {
      detectedHorizonDeg = horizonEst.detectedAngleDeg;
      shouldAutoLevelHorizon = horizonEst.shouldAutoLevel;
    }
  }

  // Stage 0B: Full 57-Rule Scene Signal Analysis (symmetry, vanishing lines, sky ND, eye-line, edge blobs, palette)
  const signals57 = enable57 ? analyze57SceneSignals(rgba, width, height, stats, horizonEst) : null;

  // Stage 9 detect: Architectural vertical convergence (only when M9 toggle is active)
  let detectedKeystone = { verticalKeystone: 0, confidence: 0, leftSlope: 0, rightSlope: 0 };
  if (toggles.m9Perspective) {
    detectedKeystone = detectVerticalKeystone(rgba, width, height);
  }

  // Fast sampled true monochrome (B&W) check matching Android DaylightEngine.kt
  let isMonochrome = false;
  const pxCount = width * height;
  if (pxCount >= 4096) {
    const step = Math.max(1, Math.floor(pxCount / 1024));
    let samples = 0, chromatic = 0, sumDiff = 0, minL = 255, maxL = 0;
    for (let pi = 0; pi < pxCount; pi += step) {
      const po = pi << 2;
      const rr = rgba[po], gg = rgba[po + 1], bb = rgba[po + 2];
      const hi = rr > gg ? (rr > bb ? rr : bb) : (gg > bb ? gg : bb);
      const lo = rr < gg ? (rr < bb ? rr : bb) : (gg < bb ? gg : bb);
      if (lo < minL) minL = lo;
      if (hi > maxL) maxL = hi;
      const d = hi - lo;
      sumDiff += d;
      if (d > 10) chromatic++;
      samples++;
    }
    isMonochrome = (maxL - minL) >= 24 && sumDiff / samples < 2.2 && chromatic / samples < 0.015;
  }
  const lumaSpan = stats.p99L - stats.p1L;
  const isFogLike = !isMonochrome && stats.nightWeight < 0.35 && stats.p50L > 0.36 && lumaSpan < 0.44 && stats.meanC < 0.045;
  stats.isFogLike = isFogLike;

  // Stage 1 (M3): Atmospheric WB (locked neutral on true B&W photos)
  const wb = toggles.m3NaturalLight && !isMonochrome
    ? computeWbGains(stats, lookParams, rule57)
    : { r: 1.0, g: 1.0, b: 1.0, tintGain: 1.0, tempFactor: 1.0, warmthRecoveryWeight: 0.0, firingStrength: 0.0 };

  // Stage 3 (M2 + M1-L): Tone curve (with fog shadow restraint)
  const toneParams = computeToneCurveParams(stats, lookParams, brilliance, isFogLike ? 1.0 : 0.0);
  const useToneCurve = toggles.m2DeepBlacks;

  const baseVigStrength =
    toggles.m7SubjectLifted && (!rule57 || rule57.D2 !== false)
      ? vignetteStrengthForScene(stats.subjectConfidence, stats.nightWeight)
      : 0.0;
  const vigStrength = isFogLike ? 0.0 : baseVigStrength;

  const n = width * height;
  const wbR = wb.r;
  const wbG = wb.g;
  const wbB = wb.b;

  const useClarity =
    toggles.m5CrispDetail && lookParams.clarityStrength > 1e-4 && width >= 4 && height >= 4;

  let clarityCtx = null;
  if (useClarity) {
    const lBase16 = new Uint16Array(n);
    for (let i = 0; i < n; i++) {
      const o = i << 2;
      const rLin = SRGB8_TO_LINEAR[rgba[o]] * wbR;
      const gLin = SRGB8_TO_LINEAR[rgba[o + 1]] * wbG;
      const bLin = SRGB8_TO_LINEAR[rgba[o + 2]] * wbB;
      lBase16[i] = encodeL16(linearSrgbToOklabL(rLin, gLin, bLin));
    }
    clarityCtx = prepareStreamingClarity(width, height, lBase16);
  }

  const dst = new Uint8ClampedArray(n * 4);
  const invW = 1.0 / width;
  const invH = 1.0 / height;
  const clarityStrength = lookParams.clarityStrength;
  const vigEnabled = toggles.m7SubjectLifted && vigStrength > 0.0;
  const skinField = stats.skinField;
  const nightWeight = stats.nightWeight;
  const subCx = stats.subjectCenterX;
  const subCy = stats.subjectCenterY;

  let protectedSkinPixels = 0;
  let idx = 0;

  for (let y = 0; y < height; y++) {
    if (clarityCtx) clarityCtx.prepareRow(y);
    const normY = (y + 0.5) * invH;
    for (let x = 0; x < width; x++) {
      const normX = (x + 0.5) * invW;
      const o = idx << 2;

      const rLin = SRGB8_TO_LINEAR[rgba[o]] * wbR;
      const gLin = SRGB8_TO_LINEAR[rgba[o + 1]] * wbG;
      const bLin = SRGB8_TO_LINEAR[rgba[o + 2]] * wbB;

      linearSrgbToOklabInto(rLin, gLin, bLin, _lab);
      const lIn = _lab.l;
      const aIn = _lab.a;
      const bIn = _lab.b;

      let lTm;
      if (useToneCurve) {
        lTm = evaluateToneCurve(lIn, toneParams);
      } else if (Math.abs(brilliance) > 1e-4) {
        lTm = clamp(Math.pow(clamp(lIn, 0.0, 1.0), Math.pow(2.0, -0.38 * brilliance)), 0.014, 0.994);
      } else {
        lTm = clamp(lIn, 0.0, 1.0);
      }

      const spW = toggles.m4SkinProtected ? skinField.sample(normX, normY) : 0.0;
      let approxSkin = 0.0;
      if (spW > 0.08) {
        const c = Math.sqrt(aIn * aIn + bIn * bIn);
        approxSkin = Math.min(spW, skinLikelihood(lIn, c, hueFromAB(aIn, bIn, c)));
      }

      let lMapped = clarityCtx
        ? clarityCtx.clarifyPixel(x, y, lIn, lTm, approxSkin, clarityStrength)
        : lTm;

      let wVig = 0.0;
      if (vigEnabled) {
        wVig = vignetteWeight(normX, normY, subCx, subCy);
        lMapped = clamp(lMapped * (1.0 - vigStrength * wVig), 0.014, 0.994);
      }

      applyPerceptualColorInto(
        lIn,
        aIn,
        bIn,
        lMapped,
        lookParams,
        nightWeight,
        spW,
        wVig,
        vigStrength,
        toggles.m1TrueColor,
        toggles.m4SkinProtected,
        _percep
      );

      if (_percep.skinWeight >= 0.28 && spW >= 0.20) {
        protectedSkinPixels++;
      }

      if (isMonochrome) {
        _percep.a = 0.0;
        _percep.b = 0.0;
      }
      gamutMapOklabToLinearSrgbInto(_percep.l, _percep.a, _percep.b, _rgb, 6);
      dst[o] = linearToSrgb8(_rgb.r);
      dst[o + 1] = linearToSrgb8(_rgb.g);
      dst[o + 2] = linearToSrgb8(_rgb.b);
      dst[o + 3] = rgba[o + 3];
      idx++;
    }
  }

  let out = { data: dst, width, height };

  // Stage 10: Subject-Anchored Dodge & Burn Spotlight (before crop so coordinates match original scene!)
  const clampedDelta = clampControls(options.delta);
  let appliedSpotlight = null;
  const allowAutoSpotlight = toggles.m7SubjectLifted && (!rule57 || rule57.D1 !== false);
  if (options.spotlight && options.spotlight.enabled) {
    const sp = {
      enabled: true,
      x: options.spotlight.x ?? subCx,
      y: options.spotlight.y ?? subCy,
      radiusX: options.spotlight.radiusX ?? 0.28,
      radiusY: options.spotlight.radiusY ?? 0.34,
      subjectLift: clamp((options.spotlight.subjectLift || 0) + clampedDelta.subjectLift, 0, 40),
      backgroundDim: clamp(options.spotlight.backgroundDim || 0, 0, 45),
    };
    if (sp.subjectLift >= 2 || sp.backgroundDim >= 2) {
      out = applySubjectSpotlightRgba(out.data, out.width, out.height, sp, true);
      appliedSpotlight = sp;
    }
  } else if (
    clampedDelta.subjectLift >= 2 ||
    (allowAutoSpotlight && (toggles.m8AutoCompose || toggles.m10DepthFocus || enable57) && stats.subjectConfidence >= 0.45)
  ) {
    const autoLift = allowAutoSpotlight && stats.subjectConfidence >= 0.45 ? Math.round(10 + stats.subjectConfidence * 8) : 0;
    const autoDim = allowAutoSpotlight && stats.subjectConfidence >= 0.45 ? Math.round(10 + stats.subjectConfidence * 10) : 0;
    const sp = {
      enabled: true,
      x: subCx,
      y: subCy,
      radiusX: 0.28,
      radiusY: 0.35,
      subjectLift: clamp(autoLift + clampedDelta.subjectLift, 0, 40),
      backgroundDim: autoDim,
    };
    if (sp.subjectLift >= 2 || sp.backgroundDim >= 2) {
      out = applySubjectSpotlightRgba(out.data, out.width, out.height, sp, true);
      appliedSpotlight = sp;
    }
  }

  // Stage 10B: Human Darkroom Local Masks (Graduated ND + Radial Brushes), 8-Band HSL & Split-Tone Grade
  let appliedDarkroom = null;
  if (options.darkroom) {
    const drRes = applyDarkroomGradeRgba(out.data, out.width, out.height, options.darkroom, skinField, true);
    out = { data: drRes.data, width: drRes.width, height: drRes.height };
    appliedDarkroom = drRes.summary;
  }

  // Stage 10C: Deterministic 57-Rule Optical Pass (C7 Edge Patrol, D3 Bg Quiet, D6 Sharp Eyes + non-overlapping T6/L7/L6/D4)
  // Overlap-aware with AI Darkroom so AI masks & 57-rule optical physics complement without double-stacking.
  let applied57Ops = null;
  if (enable57 && signals57) {
    const r57Res = applyRules57OpticalPassRgba(
      out.data,
      out.width,
      out.height,
      stats,
      signals57,
      rule57,
      true,
      appliedDarkroom
    );
    out = { data: r57Res.data, width: r57Res.width, height: r57Res.height };
    applied57Ops = r57Res.ops;
  }

  // Stage 11 (M10): Optical Shallow Depth-of-Field / Background Softening (before crop/rotation)
  let appliedDof = null;
  const hasFaceCluster = skinField.coverageFraction >= 0.025;
  if (options.depthOfField && options.depthOfField.enabled) {
    const blurAmt = clamp((options.depthOfField.blurStrength || 0) + clampedDelta.bgBlur, 0, 60);
    if (blurAmt >= 2) {
      const dofSpec = {
        enabled: true,
        focusX: options.depthOfField.focusX ?? subCx,
        focusY: options.depthOfField.focusY ?? subCy,
        radiusX: options.depthOfField.radiusX ?? 0.24,
        radiusY: options.depthOfField.radiusY ?? 0.34,
        blurStrength: blurAmt,
        protectSkin: options.depthOfField.protectSkin ?? hasFaceCluster,
      };
      out = applyDepthOfFieldRgba(out.data, out.width, out.height, dofSpec, skinField);
      appliedDof = dofSpec;
    }
  } else if (clampedDelta.bgBlur >= 2) {
    const dofSpec = {
      enabled: true,
      focusX: subCx,
      focusY: subCy,
      radiusX: 0.25,
      radiusY: 0.34,
      blurStrength: clampedDelta.bgBlur,
      protectSkin: hasFaceCluster,
    };
    out = applyDepthOfFieldRgba(out.data, out.width, out.height, dofSpec, skinField);
    appliedDof = dofSpec;
  } else if (toggles.m10DepthFocus && hasFaceCluster && stats.subjectConfidence >= 0.55 && stats.nightWeight < 0.45) {
    // Auto shallow DoF ONLY on daylight/indoor portrait scenes — never auto-blur night street scenes or landscapes
    const dofSpec = {
      enabled: true,
      focusX: subCx,
      focusY: subCy,
      radiusX: 0.26,
      radiusY: 0.36,
      blurStrength: 22,
      protectSkin: true,
    };
    out = applyDepthOfFieldRgba(out.data, out.width, out.height, dofSpec, skinField);
    appliedDof = dofSpec;
  }

  // Stage 8 (M6): Auto Horizon Leveling
  let appliedHorizonDeg = 0.0;
  if (autoLevelHorizon && shouldAutoLevelHorizon) {
    out = rotateAndInscribedCropRgba(out.data, out.width, out.height, detectedHorizonDeg);
    appliedHorizonDeg = -detectedHorizonDeg;
  }

  // Stage 9 (M9): Auto Perspective / Keystone Straightening (skipped if AI/user already provides manual keystone)
  let appliedAutoKeystoneV = 0;
  if (toggles.m9Perspective && detectedKeystone.verticalKeystone !== 0 && clampedDelta.verticalKeystone === 0) {
    out = applyPerspectiveRgba(out.data, out.width, out.height, detectedKeystone.verticalKeystone, 0);
    appliedAutoKeystoneV = detectedKeystone.verticalKeystone;
  }

  // Optional user / AI Director optical lighting, color, hue, dehaze, perspective & manual straighten
  if (!isControlsZero(clampedDelta)) {
    out = applyControlDeltaRgba(out.data, out.width, out.height, clampedDelta, true);
  }

  const totalKeystoneV = appliedAutoKeystoneV + clampedDelta.verticalKeystone;
  const totalKeystoneH = clampedDelta.horizontalKeystone;

  // Stage 12 (M8): Non-generative Composition Crop (AI Director semantic crop OR deterministic 57-rule Auto-Compose)
  let appliedCrop = null;
  let cropMeta = null;
  if (options.crop && options.crop.enabled) {
    // Rule C8 Don't Amputate safety guard on AI crops: never slice a detected portrait face/head
    const safeCrop = { ...options.crop };
    if (enable57 && rule57?.C8 !== false && signals57?.faceBox) {
      const fb = signals57.faceBox;
      const cw = clamp(Number(safeCrop.width || 1), 0.50, 1.0);
      const ch = clamp(Number(safeCrop.height || 1), 0.50, 1.0);
      let cx = clamp(Number(safeCrop.x || 0), 0.0, 1.0 - cw);
      let cy = clamp(Number(safeCrop.y || 0), 0.0, 1.0 - ch);
      const safeTop = Math.max(0.0, fb.headTopY - 0.04);
      const safeBot = Math.min(1.0, fb.maxY + 0.03);
      const safeLeft = Math.max(0.0, fb.minX - 0.03);
      const safeRight = Math.min(1.0, fb.maxX + 0.03);
      if (cy > safeTop) cy = clamp(safeTop, 0.0, 1.0 - ch);
      if (cy + ch < safeBot) cy = clamp(safeBot - ch, 0.0, 1.0 - ch);
      if (cx > safeLeft) cx = clamp(safeLeft, 0.0, 1.0 - cw);
      if (cx + cw < safeRight) cx = clamp(safeRight - cw, 0.0, 1.0 - cw);
      safeCrop.x = round3(cx);
      safeCrop.y = round3(cy);
    }
    const cropped = cropRgba(out.data, out.width, out.height, safeCrop);
    if (cropped.width < out.width || cropped.height < out.height) {
      out = { data: cropped.data, width: cropped.width, height: cropped.height };
      appliedCrop = cropped.rect;
      cropMeta = {
        ...cropped.rect,
        enabled: true,
        source: "ai",
        ruleApplied: options.crop.ruleApplied || "AI Composition Crop",
        reason: options.crop.reason || "Semantic photography framing crop.",
      };
    }
  } else if (toggles.m8AutoCompose && (!options.crop || options.crop.allowAutoFallback)) {
    const autoCrop = computeAutoCompositionCrop(stats, horizonEst, out.width, out.height, signals57, rule57);
    if (autoCrop.enabled) {
      const cropped = cropRgba(out.data, out.width, out.height, autoCrop);
      if (cropped.width < out.width || cropped.height < out.height) {
        out = { data: cropped.data, width: cropped.width, height: cropped.height };
        appliedCrop = cropped.rect;
        cropMeta = {
          ...cropped.rect,
          enabled: true,
          source: "auto",
          ruleApplied: autoCrop.ruleApplied,
          reason: autoCrop.reason,
        };
      }
    }
  }

  const skinCoverage = protectedSkinPixels / n;
  const autoControls = computeAutoControls(
    stats,
    wb,
    toneParams,
    lookParams,
    vigStrength,
    useClarity,
    skinCoverage,
    appliedHorizonDeg
  );

  // Build plain-English categorized Applied Rules report (non-color rules surfaced first!)
  const rules = [];
  if (cropMeta) {
    const trimFrac = 1.0 - cropMeta.width * cropMeta.height;
    rules.push({
      id: cropMeta.source === "ai" ? "AI" : "M8",
      category: "Composition",
      label: cropMeta.ruleApplied,
      detail: `${Math.round(cropMeta.width * 100)}% × ${Math.round(cropMeta.height * 100)}%`,
      strength: round3(clamp(trimFrac / 0.32, 0.30, 1.0)),
    });
  } else if (enable57 && signals57?.hasSymmetryOverride && rule57.C5 !== false) {
    rules.push({
      id: "C5",
      category: "Composition",
      label: "Symmetry / 1-pt perspective kept",
      detail: signals57.hasOnePointPerspective ? `${signals57.leadingLines.length} converging lines` : `${Math.round(signals57.symmetryScore * 100)}% mirror`,
      strength: round3(clamp(Math.max(signals57.symmetryScore, 0.65), 0.4, 1.0)),
    });
  }
  const totalLevelDeg = appliedHorizonDeg + clampedDelta.straightenDeg;
  if (Math.abs(totalLevelDeg) >= 0.4) {
    rules.push({
      id: "M6",
      category: "Geometry",
      label: "Horizon leveled",
      detail: `${totalLevelDeg > 0 ? "+" : ""}${totalLevelDeg.toFixed(1)}°`,
      strength: round3(clamp(Math.abs(totalLevelDeg) / 4.5, 0.25, 1.0)),
    });
  }
  if (Math.abs(totalKeystoneV) >= 2 || Math.abs(totalKeystoneH) >= 2) {
    rules.push({
      id: "M9",
      category: "Geometry",
      label: "Perspective straightened",
      detail: `V${totalKeystoneV >= 0 ? "+" : ""}${totalKeystoneV} / H${totalKeystoneH >= 0 ? "+" : ""}${totalKeystoneH}`,
      strength: round3(clamp((Math.abs(totalKeystoneV) + Math.abs(totalKeystoneH)) / 20.0, 0.25, 1.0)),
    });
  }
  if (applied57Ops?.skyDensityApplied) {
    rules.push({
      id: "T6",
      category: "Tone",
      label: "Sky density graduated ND",
      detail: `−0.22 EV above y=${signals57.skyHorizonY}`,
      strength: 0.72,
    });
  }
  if (applied57Ops?.nightSkyDeepened) {
    rules.push({
      id: "L7",
      category: "Lighting",
      label: "Night twilight sky depth",
      detail: `Night ${Math.round(stats.nightWeight * 100)}%`,
      strength: 0.76,
    });
  }
  if (applied57Ops?.edgePatrolBurned) {
    rules.push({
      id: "C7",
      category: "Composition",
      label: "Edge patrol bright-blob burn",
      detail: `Gentle edge balance`,
      strength: 0.58,
    });
  }
  if (applied57Ops?.backlitFaceRescued) {
    rules.push({
      id: "L6",
      category: "Lighting",
      label: "Backlit face catchlight",
      detail: `Deficit ${signals57.faceLumaDeficitEv} EV rescued`,
      strength: 0.68,
    });
  }
  if (appliedDof) {
    rules.push({
      id: "M10",
      category: "Depth",
      label: "Shallow depth focus",
      detail: `Softness ${Math.round(appliedDof.blurStrength)}`,
      strength: round3(clamp(appliedDof.blurStrength / 45.0, 0.25, 1.0)),
    });
  }
  if (appliedSpotlight) {
    rules.push({
      id: "M7",
      category: "Lighting",
      label: "Subject spotlight (Dodge & Burn)",
      detail: `Lift +${Math.round(appliedSpotlight.subjectLift)}, Dim -${Math.round(appliedSpotlight.backgroundDim)}`,
      strength: round3(clamp((appliedSpotlight.subjectLift + appliedSpotlight.backgroundDim) / 50.0, 0.30, 1.0)),
    });
  } else if (toggles.m7SubjectLifted && stats.subjectConfidence >= 0.45) {
    rules.push({
      id: "M7",
      category: "Lighting",
      label: "Subject lifted",
      strength: round3(clamp(stats.subjectConfidence, 0.30, 1.0)),
    });
  }
  if (applied57Ops?.bgQuieted || applied57Ops?.foregroundAnchored || applied57Ops?.subjectSharpened) {
    const parts = [];
    if (applied57Ops.bgQuieted) parts.push("D3 bg-quiet");
    if (applied57Ops.foregroundAnchored) parts.push("D4 fg-anchor");
    if (applied57Ops.subjectSharpened) parts.push("D6 sharp-eyes");
    rules.push({
      id: "D3",
      category: "Depth",
      label: "Depth layers & micro-acutance",
      detail: parts.join(" · "),
      strength: 0.62,
    });
  }
  if (appliedDarkroom) {
    const maskTotal = (appliedDarkroom.linearCount || 0) + (appliedDarkroom.radialCount || 0);
    if (maskTotal > 0) {
      rules.push({
        id: "DK",
        category: "Lighting",
        label: "Local darkroom masks",
        detail: `${appliedDarkroom.linearCount} grad · ${appliedDarkroom.radialCount} radial`,
        strength: round3(clamp(0.45 + maskTotal * 0.14, 0.35, 1.0)),
      });
    }
    if (appliedDarkroom.hslBands && appliedDarkroom.hslBands.length > 0) {
      rules.push({
        id: "HSL",
        category: "Color",
        label: "Per-color HSL sculpting",
        detail: `${appliedDarkroom.hslBands.length} bands (${appliedDarkroom.hslBands.slice(0, 3).join(", ")})`,
        strength: round3(clamp(0.35 + appliedDarkroom.hslBands.length * 0.10, 0.30, 1.0)),
      });
    }
    if (appliedDarkroom.colorGrade) {
      rules.push({
        id: "CG",
        category: "Color",
        label: "Split-tone color grade",
        detail: `Sh ${appliedDarkroom.colorGrade.shadowsStrength} · Hi ${appliedDarkroom.colorGrade.highlightsStrength}`,
        strength: round3(
          clamp((appliedDarkroom.colorGrade.shadowsStrength + appliedDarkroom.colorGrade.highlightsStrength) / 36.0, 0.25, 1.0)
        ),
      });
    }
  }
  if (Math.abs(clampedDelta.dehaze) >= 4) {
    rules.push({
      id: "DH",
      category: "Depth",
      label: "Atmospheric dehaze",
      detail: `${clampedDelta.dehaze > 0 ? "+" : ""}${clampedDelta.dehaze}`,
      strength: round3(clamp(Math.abs(clampedDelta.dehaze) / 40.0, 0.25, 1.0)),
    });
  }
  if (toggles.m1TrueColor) {
    const str = clamp(
      0.55 * (lookParams.vibranceStrength / 0.65) + 0.45 * Math.min(1.0, Math.abs(toneParams.midLift) / 0.08),
      0.20,
      1.0
    );
    rules.push({ id: "M1", category: "Color", label: "True color", strength: round3(str) });
  }
  if (toggles.m2DeepBlacks && toneParams.blackAnchorStrength >= 0.05) {
    rules.push({ id: "M2", category: "Tone", label: "Deep blacks", strength: round3(toneParams.blackAnchorStrength) });
  }
  if (toggles.m3NaturalLight && wb.firingStrength >= 0.04) {
    rules.push({ id: "M3", category: "Color", label: "Natural light", strength: round3(wb.firingStrength) });
  }
  if (toggles.m4SkinProtected && skinCoverage >= 0.015) {
    rules.push({ id: "M4", category: "Color", label: "Skin protected", strength: round3(clamp(skinCoverage / 0.12, 0.25, 1.0)) });
  }
  if (useClarity) {
    rules.push({ id: "M5", category: "Detail", label: "Crisp detail", strength: round3(clamp(lookParams.clarityStrength / 0.40, 0.20, 1.0)) });
  }

  // Full 57-Rule Live Telemetry & Audit Evaluation
  let rules57 = null;
  let summary57 = null;
  if (enable57 && signals57) {
    const metrics57 = measureOutputQualityMetrics(rgba, width, height, out.data, out.width, out.height, stats, signals57);
    const eval57 = evaluateAll57Rules({
      rule57,
      toggles,
      stats,
      signals: signals57,
      metrics: metrics57,
      horizonEst,
      appliedHorizonDeg: totalLevelDeg,
      detectedHorizonDeg,
      totalKeystoneV,
      totalKeystoneH,
      cropMeta,
      appliedSpotlight,
      appliedDarkroom,
      aiAppliedRules: options.aiAppliedRules || null,
      appliedDof,
      applied57Ops,
      wb,
      toneParams,
      useClarity,
      skinCoverage,
    });
    rules57 = eval57.rules57;
    summary57 = eval57.summary57;
  }

  const elapsedMs = Math.round(performance.now() - tStart);

  return {
    data: out.data,
    width: out.width,
    height: out.height,
    autoControls,
    report: {
      rules,
      rules57,
      summary57,
      signals57,
      applied57Ops,
      horizonAngleDeg: Math.abs(appliedHorizonDeg) >= 0.5 ? detectedHorizonDeg : 0.0,
      appliedHorizonDeg: round3(totalLevelDeg),
      appliedKeystone: { vertical: totalKeystoneV, horizontal: totalKeystoneH },
      appliedCrop,
      cropMeta,
      appliedSpotlight,
      appliedDarkroom,
      appliedDof,
      guides: {
        subjectX: round3(appliedSpotlight?.x ?? appliedDof?.focusX ?? stats.subjectCenterX),
        subjectY: round3(appliedSpotlight?.y ?? appliedDof?.focusY ?? stats.subjectCenterY),
        subjectConfidence: round3(stats.subjectConfidence),
        gazeBiasX: round3(stats.gazeBiasX),
        horizonNormY: round3(horizonEst.horizonNormY),
        cropRect: cropMeta,
        spotlight: appliedSpotlight,
        darkroom: appliedDarkroom,
        dof: appliedDof,
        signals57: signals57
          ? {
              hasSymmetryOverride: signals57.hasSymmetryOverride && (!rule57 || rule57.C5 !== false),
              leadingLines: !rule57 || rule57.C6 !== false ? signals57.leadingLines : [],
              vanishingPoint: signals57.vanishingPoint,
              eyeLineY: !rule57 || rule57.C4 !== false ? signals57.eyeLineY : -1,
              skyDensityApplied: Boolean(applied57Ops?.skyDensityApplied),
              skyHorizonY: signals57.skyHorizonY,
              triangleNodes: !rule57 || rule57.C11 !== false ? signals57.triangleNodes : [],
            }
          : null,
      },
      elapsedMs,
      sceneSummary: {
        p1_L: round3(stats.p1L),
        p50_L: round3(stats.p50L),
        p95_L: round3(stats.p95L),
        p99_L: round3(stats.p99L),
        mean_C: round3(stats.meanC),
        night_weight: round3(stats.nightWeight),
        cct_kelvin: Math.round(stats.cctKelvin),
        duv: Number(stats.duv.toFixed(4)),
        skin_coverage: round3(skinCoverage),
        subject_confidence: round3(stats.subjectConfidence),
        subject_x: round3(stats.subjectCenterX),
        subject_y: round3(stats.subjectCenterY),
        gaze_bias_x: round3(stats.gazeBiasX),
        edge_clutter: round3(stats.edgeClutterScore),
        detected_horizon_deg: round3(detectedHorizonDeg),
        applied_horizon_deg: round3(totalLevelDeg),
        horizon_y: round3(horizonEst.horizonNormY),
        detected_keystone_v: detectedKeystone.verticalKeystone,
        applied_keystone_v: totalKeystoneV,
        wb_gains: [round3(wb.r), round3(wb.g), round3(wb.b)],
      },
    },
  };
}

/**
 * Lossless pixel-exact semantic crop from normalized rectangle `{ x, y, width, height }` in `[0..1]`.
 * Enforces safe minimum `50%` width/height preservation so an AI recipe can never over-crop a photo.
 */
export function cropRgba(rgba, srcW, srcH, rect) {
  if (!rect || !rect.enabled) {
    return {
      data: new Uint8ClampedArray(rgba),
      width: srcW,
      height: srcH,
      rect: { x: 0, y: 0, width: 1, height: 1 },
    };
  }
  const nw = clamp(Number(rect.width || 1), 0.50, 1.0);
  const nh = clamp(Number(rect.height || 1), 0.50, 1.0);
  const nx = clamp(Number(rect.x || 0), 0.0, 1.0 - nw);
  const ny = clamp(Number(rect.y || 0), 0.0, 1.0 - nh);

  const x0 = clamp(Math.round(nx * srcW), 0, Math.max(0, srcW - 2));
  const y0 = clamp(Math.round(ny * srcH), 0, Math.max(0, srcH - 2));
  const cw = clamp(Math.round(nw * srcW), 2, srcW - x0);
  const ch = clamp(Math.round(nh * srcH), 2, srcH - y0);

  if (x0 === 0 && y0 === 0 && cw === srcW && ch === srcH) {
    return {
      data: new Uint8ClampedArray(rgba),
      width: srcW,
      height: srcH,
      rect: { x: 0, y: 0, width: 1, height: 1 },
    };
  }

  const dst = new Uint8ClampedArray(cw * ch * 4);
  const rowBytes = cw * 4;
  for (let y = 0; y < ch; y++) {
    const srcStart = ((y0 + y) * srcW + x0) * 4;
    dst.set(rgba.subarray(srcStart, srcStart + rowBytes), y * rowBytes);
  }
  return {
    data: dst,
    width: cw,
    height: ch,
    rect: {
      x: round3(x0 / srcW),
      y: round3(y0 / srcH),
      width: round3(cw / srcW),
      height: round3(ch / srcH),
    },
  };
}

/**
 * Computes 256-bin RGB + Luma histograms for Original vs Processed comparison in the Studio UI.
 */
export function computeHistogram(rgba) {
  const r = new Uint32Array(256);
  const g = new Uint32Array(256);
  const b = new Uint32Array(256);
  const l = new Uint32Array(256);
  const len = rgba.length;
  // Stride on very large buffers for instant UI redraw
  const stride = len > 4 * 500_000 ? 16 : 4;
  for (let i = 0; i < len; i += stride) {
    const rv = rgba[i];
    const gv = rgba[i + 1];
    const bv = rgba[i + 2];
    r[rv]++;
    g[gv]++;
    b[bv]++;
    const lv = clamp((0.2126 * rv + 0.7152 * gv + 0.0722 * bv + 0.5) | 0, 0, 255);
    l[lv]++;
  }
  return { r, g, b, l };
}
