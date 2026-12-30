package com.daylight.colorengine

/**
 * Single-source-of-truth OpenGL ES 3.0 live viewfinder shader specification shared between
 * `:color-engine` (`ShaderUniforms`, `PreviewAnalysis`, `ToneCurve`, `PerceptualColor`,
 * `SubjectSeparation`, `GamutMap`) and `:app`'s live camera renderer.
 *
 * Implements exact linear-light OKLab/OKLCh rendering with:
 * - Stage 1 (`M3`): Atmospheric White Balance (`uWbGain`)
 * - Stage 3 (`M2` + `M1-L`): Exact C1 5-segment piecewise-quadratic spline + monotonic Brilliance power warp
 * - Stage 4 (`M5`): Multi-scale (fine + coarse normalized-UV) halo-free bilateral micro-clarity (`uClarityStrength`, `uTexelSize`)
 * - Stage 5 (`M7`): Elliptical Subject Separation (`uSubjectCenter`, `uVignetteStrength`) + -6% bg chroma taper
 * - Stage 6 (`M1-C` + `M4`): Achromatic-safe vibrance, dark-charcoal guard, cerulean facade exemption,
 *   `uSkinFieldTex`-gated Fitzpatrick I-VI skin protection (zero pink forehead, zero pavement halo),
 *   night sky density, foliage/cerulean guards, shadow taper, highlight warmth
 * - Stage 7: 6-step OKLab chroma bisection gamut map -> sRGB OETF
 */
object DaylightShaderSpec {

    // Vertex shader uniforms
    const val UNIFORM_TEX_MATRIX = "uTexMatrix"
    const val UNIFORM_CROP_SCALE = "uCropScale"
    const val UNIFORM_CROP_OFFSET = "uCropOffset"

    // Fragment shader uniforms
    const val UNIFORM_CAMERA_TEX = "uCameraTex"
    const val UNIFORM_SKIN_FIELD_TEX = "uSkinFieldTex"
    const val UNIFORM_TEXEL_SIZE = "uTexelSize"
    const val UNIFORM_WB_GAIN = "uWbGain"
    const val UNIFORM_TONE_KNOTS_K = "uToneKnotsK"
    const val UNIFORM_TONE_Y03 = "uToneY03"
    const val UNIFORM_TONE_S03 = "uToneS03"
    const val UNIFORM_TONE_TAIL = "uToneTail"
    const val UNIFORM_CLARITY_STRENGTH = "uClarityStrength"
    const val UNIFORM_VIBRANCE_STRENGTH = "uVibranceStrength"
    const val UNIFORM_WARM_HIGHLIGHT = "uWarmHighlight"
    const val UNIFORM_NIGHT_WEIGHT = "uNightWeight"
    const val UNIFORM_SUBJECT_CENTER = "uSubjectCenter"
    const val UNIFORM_VIGNETTE_STRENGTH = "uVignetteStrength"
    const val UNIFORM_CHROMA_CAP = "uChromaCap"
    const val UNIFORM_SKIN_PROTECTION = "uSkinProtection"

    val ALL_FRAGMENT_UNIFORMS: List<String> = listOf(
        UNIFORM_CAMERA_TEX,
        UNIFORM_SKIN_FIELD_TEX,
        UNIFORM_TEXEL_SIZE,
        UNIFORM_WB_GAIN,
        UNIFORM_TONE_KNOTS_K,
        UNIFORM_TONE_Y03,
        UNIFORM_TONE_S03,
        UNIFORM_TONE_TAIL,
        UNIFORM_CLARITY_STRENGTH,
        UNIFORM_VIBRANCE_STRENGTH,
        UNIFORM_WARM_HIGHLIGHT,
        UNIFORM_NIGHT_WEIGHT,
        UNIFORM_SUBJECT_CENTER,
        UNIFORM_VIGNETTE_STRENGTH,
        UNIFORM_CHROMA_CAP,
        UNIFORM_SKIN_PROTECTION,
    )

    val VERTEX_SHADER: String = """
#version 300 es
layout(location = 0) in vec4 aPosition;
layout(location = 1) in vec2 aTexCoord;

uniform mat4 $UNIFORM_TEX_MATRIX;
uniform vec2 $UNIFORM_CROP_SCALE;
uniform vec2 $UNIFORM_CROP_OFFSET;

out vec2 vTexCoord;
out vec2 vScreenUv;
out vec2 vSkinUv;

void main() {
    gl_Position = aPosition;
    vScreenUv = vec2(aPosition.x * 0.5 + 0.5, 0.5 - aPosition.y * 0.5);
    vSkinUv = vec2(
        clamp(vScreenUv.x * $UNIFORM_CROP_SCALE.x + $UNIFORM_CROP_OFFSET.x, 0.0, 1.0),
        clamp(vScreenUv.y * $UNIFORM_CROP_SCALE.y + $UNIFORM_CROP_OFFSET.y, 0.0, 1.0)
    );
    vec2 cropped = aTexCoord * $UNIFORM_CROP_SCALE + $UNIFORM_CROP_OFFSET;
    vec4 transformed = $UNIFORM_TEX_MATRIX * vec4(cropped, 0.0, 1.0);
    vTexCoord = transformed.xy;
}
""".trimStart()

    val FRAGMENT_SHADER: String = buildFragmentShader(externalOes = true)

    val FRAGMENT_SHADER_2D: String = buildFragmentShader(externalOes = false)

    fun buildFragmentShader(externalOes: Boolean = true): String {
        val extLine = if (externalOes) "#extension GL_OES_EGL_image_external_essl3 : require\n" else ""
        val samplerType = if (externalOes) "samplerExternalOES" else "sampler2D"
        return """
#version 300 es
$extLine
precision highp float;

in vec2 vTexCoord;
in vec2 vScreenUv;
in vec2 vSkinUv;

uniform $samplerType $UNIFORM_CAMERA_TEX;
uniform sampler2D $UNIFORM_SKIN_FIELD_TEX;
uniform vec2 $UNIFORM_TEXEL_SIZE;
uniform vec3 $UNIFORM_WB_GAIN;
uniform vec4 $UNIFORM_TONE_KNOTS_K;   // (k1, k2, k3, k4)
uniform vec4 $UNIFORM_TONE_Y03;       // (y0, y1, y2, y3)
uniform vec4 $UNIFORM_TONE_S03;       // (s0, s1, s2, s3)
uniform vec4 $UNIFORM_TONE_TAIL;      // (y4, s4, s5, userBrilliance)
uniform float $UNIFORM_CLARITY_STRENGTH;
uniform float $UNIFORM_VIBRANCE_STRENGTH;
uniform float $UNIFORM_WARM_HIGHLIGHT;
uniform float $UNIFORM_NIGHT_WEIGHT;
uniform vec2 $UNIFORM_SUBJECT_CENTER;
uniform float $UNIFORM_VIGNETTE_STRENGTH;
uniform float $UNIFORM_CHROMA_CAP;
uniform float $UNIFORM_SKIN_PROTECTION;

out vec4 fragColor;

const float PI_F = 3.14159265359;
const float RAD_TO_DEG = 57.2957795131;
const float DEG_TO_RAD = 0.01745329252;

vec3 srgbToLinear(vec3 srgb) {
    vec3 c = clamp(srgb, 0.0, 1.0);
    vec3 lo = c / 12.92;
    vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));
    return mix(lo, hi, step(vec3(0.04045), c));
}

vec3 linearToSrgb(vec3 lin) {
    vec3 c = clamp(lin, 0.0, 1.0);
    vec3 lo = c * 12.92;
    vec3 hi = 1.055 * pow(max(c, vec3(1e-6)), vec3(1.0 / 2.4)) - 0.055;
    return mix(lo, hi, step(vec3(0.0031308), c));
}

vec3 signedCbrt(vec3 v) {
    return sign(v) * pow(max(abs(v), vec3(1e-7)), vec3(1.0 / 3.0));
}

vec3 linearSrgbToOklab(vec3 rgb) {
    float l = 0.4122214708 * rgb.r + 0.5363325363 * rgb.g + 0.0514459929 * rgb.b;
    float m = 0.2119034982 * rgb.r + 0.6806995451 * rgb.g + 0.1073969566 * rgb.b;
    float s = 0.0883024619 * rgb.r + 0.2817188376 * rgb.g + 0.6299787005 * rgb.b;
    vec3 lmsC = signedCbrt(vec3(l, m, s));
    float L = 0.2104542553 * lmsC.x + 0.7936177850 * lmsC.y - 0.0040720468 * lmsC.z;
    float a = 1.9779984951 * lmsC.x - 2.4285922050 * lmsC.y + 0.4505937099 * lmsC.z;
    float b = 0.0259040371 * lmsC.x + 0.7827717662 * lmsC.y - 0.8086757660 * lmsC.z;
    return vec3(L, a, b);
}

vec3 oklabToLinearSrgb(vec3 lab) {
    float lC = lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z;
    float mC = lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z;
    float sC = lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z;
    float l = lC * lC * lC;
    float m = mC * mC * mC;
    float s = sC * sC * sC;
    return vec3(
         4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    );
}

float angleDiffDeg(float a, float b) {
    float d = abs(mod(a - b, 360.0));
    return d > 180.0 ? 360.0 - d : d;
}

float evalToneCurve(float lIn) {
    float l = clamp(lIn, 0.0, 1.0);
    float k1 = $UNIFORM_TONE_KNOTS_K.x;
    float k2 = $UNIFORM_TONE_KNOTS_K.y;
    float k3 = $UNIFORM_TONE_KNOTS_K.z;
    float k4 = $UNIFORM_TONE_KNOTS_K.w;

    float d;
    float yA;
    float sA;
    float sB;
    float h;

    if (l < k1) {
        d = l;
        yA = $UNIFORM_TONE_Y03.x;
        sA = $UNIFORM_TONE_S03.x;
        sB = $UNIFORM_TONE_S03.y;
        h = k1;
    } else if (l < k2) {
        d = l - k1;
        yA = $UNIFORM_TONE_Y03.y;
        sA = $UNIFORM_TONE_S03.y;
        sB = $UNIFORM_TONE_S03.z;
        h = k2 - k1;
    } else if (l < k3) {
        d = l - k2;
        yA = $UNIFORM_TONE_Y03.z;
        sA = $UNIFORM_TONE_S03.z;
        sB = $UNIFORM_TONE_S03.w;
        h = k3 - k2;
    } else if (l < k4) {
        d = l - k3;
        yA = $UNIFORM_TONE_Y03.w;
        sA = $UNIFORM_TONE_S03.w;
        sB = $UNIFORM_TONE_TAIL.y;
        h = k4 - k3;
    } else {
        d = l - k4;
        yA = $UNIFORM_TONE_TAIL.x;
        sA = $UNIFORM_TONE_TAIL.y;
        sB = $UNIFORM_TONE_TAIL.z;
        h = 1.0 - k4;
    }

    float slopeGrad = (sB - sA) / max(1e-5, h);
    float lSpl = clamp(yA + sA * d + 0.5 * slopeGrad * d * d, 0.014, 0.994);
    float br = $UNIFORM_TONE_TAIL.w;
    if (abs(br) <= 1e-4) {
        return lSpl;
    }
    float gammaVal = pow(2.0, -0.38 * br);
    return clamp(pow(lSpl, gammaVal), 0.014, 0.994);
}

float skinLikelihood(float l, float c, float hDeg) {
    float wH = 1.0 - smoothstep(10.0, 18.0, angleDiffDeg(hDeg, 39.0));
    if (wH <= 0.0) return 0.0;
    float wC = smoothstep(0.017, 0.032, c) * (1.0 - smoothstep(0.056, 0.072, c));
    float wL = smoothstep(0.24, 0.34, l) * (1.0 - smoothstep(0.78, 0.88, l));
    return wH * wC * wL;
}

vec3 gamutMapOklabToLinearSrgb(vec3 lab) {
    float l = clamp(lab.x, 0.0, 1.0);
    if (l <= 1e-4) return vec3(0.0);
    if (l >= 1.0 - 1e-4) return vec3(1.0);

    vec3 rgb = oklabToLinearSrgb(vec3(l, lab.y, lab.z));
    float minC = min(rgb.r, min(rgb.g, rgb.b));
    float maxC = max(rgb.r, max(rgb.g, rgb.b));
    if (minC >= -1e-5 && maxC <= 1.0 + 1e-5) {
        return clamp(rgb, 0.0, 1.0);
    }

    float lo = 0.0;
    float hi = 1.0;
    for (int i = 0; i < 6; i++) {
        float mid = 0.5 * (lo + hi);
        vec3 tRgb = oklabToLinearSrgb(vec3(l, lab.y * mid, lab.z * mid));
        float tMin = min(tRgb.r, min(tRgb.g, tRgb.b));
        float tMax = max(tRgb.r, max(tRgb.g, tRgb.b));
        if (tMin >= 0.0 && tMax <= 1.0) {
            lo = mid;
        } else {
            hi = mid;
        }
    }
    return clamp(oklabToLinearSrgb(vec3(l, lab.y * lo, lab.z * lo)), 0.0, 1.0);
}

void main() {
    vec3 srcSrgb = texture($UNIFORM_CAMERA_TEX, vTexCoord).rgb;
    vec3 linRgb = srgbToLinear(srcSrgb) * $UNIFORM_WB_GAIN;
    vec3 labIn = linearSrgbToOklab(linRgb);
    float lIn = labIn.x;
    float aIn = labIn.y;
    float bIn = labIn.z;
    float cIn = length(vec2(aIn, bIn));
    float hIn = cIn > 1e-6 ? mod(atan(bIn, aIn) * RAD_TO_DEG + 360.0, 360.0) : 0.0;

    float lTm = evalToneCurve(lIn);

    // Sample 48x48 R8 spatial portrait coherence field matching SceneAnalyzer.buildSpatialSkinField
    float spatialSkin = $UNIFORM_SKIN_PROTECTION > 0.5 ? texture($UNIFORM_SKIN_FIELD_TEX, vSkinUv).r : 0.0;
    float skinMaskApprox = $UNIFORM_SKIN_PROTECTION > 0.5 ? min(spatialSkin, skinLikelihood(lIn, cIn, hIn)) : 0.0;

    // Stage 4 (M5): Multi-scale (fine + coarse) edge-stopping bilateral clarity matching LocalClarity
    float lClar = lTm;
    if ($UNIFORM_CLARITY_STRENGTH > 0.005) {
        vec2 fineStep = max($UNIFORM_TEXEL_SIZE * 4.5, vec2(0.0045));
        vec2 coarseStep = max($UNIFORM_TEXEL_SIZE * 18.0, vec2(0.018));
        float invTwoSigmaSq = 1.0 / (2.0 * 0.085 * 0.085);

        float sumWF = 0.36;
        float sumVF = 0.36 * lTm;
        vec2 fineOffsets[4];
        fineOffsets[0] = vec2(-fineStep.x, 0.0);
        fineOffsets[1] = vec2( fineStep.x, 0.0);
        fineOffsets[2] = vec2(0.0, -fineStep.y);
        fineOffsets[3] = vec2(0.0,  fineStep.y);
        for (int k = 0; k < 4; k++) {
            vec3 nSrgb = texture($UNIFORM_CAMERA_TEX, clamp(vTexCoord + fineOffsets[k], vec2(0.001), vec2(0.999))).rgb;
            float nLBase = linearSrgbToOklab(srgbToLinear(nSrgb) * $UNIFORM_WB_GAIN).x;
            float diff = nLBase - lIn;
            float nTm = evalToneCurve(nLBase);
            float w = 0.16 * exp(-diff * diff * invTwoSigmaSq);
            sumWF += w;
            sumVF += w * nTm;
        }
        float dFine = lTm - (sumVF / max(1e-5, sumWF));

        float sumWC = 0.32;
        float sumVC = 0.32 * lTm;
        vec2 coarseOffsets[4];
        coarseOffsets[0] = vec2(-coarseStep.x, -coarseStep.y);
        coarseOffsets[1] = vec2( coarseStep.x, -coarseStep.y);
        coarseOffsets[2] = vec2(-coarseStep.x,  coarseStep.y);
        coarseOffsets[3] = vec2( coarseStep.x,  coarseStep.y);
        for (int k = 0; k < 4; k++) {
            vec3 nSrgb = texture($UNIFORM_CAMERA_TEX, clamp(vTexCoord + coarseOffsets[k], vec2(0.001), vec2(0.999))).rgb;
            float nLBase = linearSrgbToOklab(srgbToLinear(nSrgb) * $UNIFORM_WB_GAIN).x;
            float diff = nLBase - lIn;
            float nTm = evalToneCurve(nLBase);
            float w = 0.17 * exp(-diff * diff * invTwoSigmaSq);
            sumWC += w;
            sumVC += w * nTm;
        }
        float dCoarse = lTm - (sumVC / max(1e-5, sumWC));

        float deltaMulti = 0.72 * dCoarse + 0.28 * dFine;
        float wEdge = exp(-deltaMulti * deltaMulti * invTwoSigmaSq);
        float wRange = smoothstep(0.15, 0.30, lTm) * (1.0 - smoothstep(0.74, 0.88, lTm));
        float wSkinAtten = 1.0 - 0.62 * skinMaskApprox;
        lClar = clamp(lTm + $UNIFORM_CLARITY_STRENGTH * wSkinAtten * wRange * deltaMulti * wEdge, 0.032, 0.988);
    }

    // Stage 5 (M7): Elliptical Subject Separation
    vec2 diffSubj = vScreenUv - $UNIFORM_SUBJECT_CENTER;
    float d2 = diffSubj.x * diffSubj.x + (diffSubj.y / 0.88) * (diffSubj.y / 0.88);
    float wVig = smoothstep(0.105, 0.43, d2);
    float lMapped = clamp(lClar * (1.0 - $UNIFORM_VIGNETTE_STRENGTH * wVig), 0.014, 0.994);

    // Stage 6 (M1-C + M4): Perceptual Color & Edge-Aware Skin Protection
    if (cIn < 1e-6) {
        vec3 warmNeutral = gamutMapOklabToLinearSrgb(vec3(lMapped, 0.0, 0.0));
        fragColor = vec4(linearToSrgb(warmNeutral), 1.0);
        return;
    }

    float hDeg = hIn;
    float wDarkNeutral = smoothstep(0.54, 0.36, lIn);
    float baseLow = mix(0.006, 0.015, wDarkNeutral);
    float baseHigh = mix(0.020, 0.032, wDarkNeutral);

    float wCeruleanMid = (1.0 - smoothstep(16.0, 28.0, angleDiffDeg(hIn, 230.0))) *
        smoothstep(0.52, 0.62, lIn) * (1.0 - smoothstep(0.79, 0.86, lIn));

    float effLow = mix(baseLow, 0.004, wCeruleanMid);
    float effHigh = mix(baseHigh, 0.016, wCeruleanMid);
    float wChromaBase = smoothstep(effLow, effHigh, cIn);

    float isCoolBrightNeutral = ((lIn > 0.78 || (lIn > 0.66 && hIn > 258.0)) &&
        cIn < 0.038 && hIn >= 220.0 && hIn <= 335.0 && wCeruleanMid < 0.25) ? 1.0 : 0.0;
    float wWhiteGuard = isCoolBrightNeutral > 0.5
        ? 1.0 - 0.88 * smoothstep(0.66, 0.78, lIn) * (1.0 - smoothstep(0.018, 0.038, cIn))
        : 1.0;
    float wChroma = wChromaBase * wWhiteGuard;

    float hiVibranceTaper = mix(
        1.0 - 0.84 * smoothstep(0.76, 0.90, lMapped),
        1.0 - 0.55 * smoothstep(0.80, 0.92, lMapped),
        wCeruleanMid
    );

    float cDecayScale = mix(0.058, 0.042, $UNIFORM_NIGHT_WEIGHT);
    float cRatio = pow(cIn / cDecayScale, 1.60);
    // Anti-radioactive vividness cap: keep rich reds, greens, and skies natural (never neon/cyan)
    float vividTaper = 1.0 - 0.55 * smoothstep(0.09, 0.18, cIn);
    float vBoost = ($UNIFORM_VIBRANCE_STRENGTH * 1.62) * wChroma * hiVibranceTaper * vividTaper * exp(-cRatio);
    float sC = 1.0 + vBoost + 0.22 * wCeruleanMid * smoothstep(0.005, 0.014, cIn);

    float wDarkCoolCast = smoothstep(0.60, 0.42, lIn) *
        (1.0 - smoothstep(0.018, 0.029, cIn)) *
        (1.0 - smoothstep(35.0, 60.0, angleDiffDeg(hIn, 280.0)));
    sC = mix(sC, 0.50, wDarkCoolCast);

    float wBrightCoolCast = smoothstep(0.76, 0.84, lIn) *
        (1.0 - smoothstep(0.028, 0.044, cIn)) *
        (1.0 - smoothstep(24.0, 44.0, angleDiffDeg(hIn, 282.0)));
    sC = mix(sC, 0.56, wBrightCoolCast);

    float lRatio = clamp(lMapped / max(0.08, lIn), 0.45, 1.35);
    float hkBalance = clamp(pow(lRatio, 0.12), 0.90, 1.06);
    sC *= hkBalance;

    // Stage 6A (M4): Edge-aware skin protection + polar hue rotation gated by uSkinFieldTex
    float wSkin = 0.0;
    float lOut = lMapped;
    float aOut = aIn * sC;
    float bOut = bIn * sC;
    bool usedPolarSkin = false;

    float wSpatial = smoothstep(0.16, 0.54, spatialSkin);
    if ($UNIFORM_SKIN_PROTECTION > 0.5 && wSpatial > 1e-4) {
        float wHCore = 1.0 - smoothstep(13.0, 22.0, angleDiffDeg(hIn, 39.0));
        float wCCore = smoothstep(0.018, 0.030, cIn) * (1.0 - smoothstep(0.064, 0.088, cIn));
        float wLCore = smoothstep(0.32, 0.42, lIn) * (1.0 - smoothstep(0.78, 0.88, lIn));
        float wCore = wSpatial * wHCore * wCCore * wLCore;

        float wFaceInterior = smoothstep(0.20, 0.48, spatialSkin);
        float wCoolBacklit = wFaceInterior *
            smoothstep(0.004, 0.012, aIn) *
            smoothstep(0.007, 0.015, cIn) *
            (1.0 - smoothstep(0.042, 0.058, cIn)) *
            smoothstep(0.40, 0.52, lIn) *
            (1.0 - smoothstep(0.89, 0.96, lIn)) *
            (1.0 - smoothstep(40.0, 56.0, angleDiffDeg(hIn, 336.0)));

        wSkin = clamp(max(wCore, 0.96 * wCoolBacklit), 0.0, 1.0);
        if (wSkin > 1e-4) {
            float ashyFactor = (1.0 - smoothstep(0.028, 0.041, cIn)) *
                (1.0 - smoothstep(0.58, 0.68, lIn)) *
                smoothstep(0.26, 0.38, lMapped);
            float maxSkinScale = mix(1.12, 1.62, ashyFactor);
            float targetScale = min(sC, maxSkinScale);
            float finalScale = mix(sC, targetScale, wSkin);

            float targetHue = mix(36.5, 41.0, wCoolBacklit);
            float rawSignedDelta = targetHue - hIn;
            if (rawSignedDelta > 180.0) rawSignedDelta -= 360.0;
            if (rawSignedDelta < -180.0) rawSignedDelta += 360.0;

            float rotDeg = 0.0;
            if (rawSignedDelta > 0.0) {
                float coolExtra = 11.5 * smoothstep(35.0, 24.0, hIn);
                float glareRot = rawSignedDelta * 0.96 * wCoolBacklit;
                float coreMaxRot = (0.5 + coolExtra) * wCore;
                rotDeg = max(min(rawSignedDelta, coreMaxRot), glareRot);
            }

            float rotRad = rotDeg * DEG_TO_RAD;
            float cs = cos(rotRad);
            float sn = sin(rotRad);
            float aRot = aIn * cs - bIn * sn;
            float bRot = aIn * sn + bIn * cs;

            float melaninLift = 0.015 * wCore *
                smoothstep(0.32, 0.44, lMapped) *
                (1.0 - smoothstep(0.032, 0.041, cIn)) *
                (1.0 - smoothstep(0.56, 0.64, lIn));
            float darkShadowCap = mix(max(cIn * 1.12, 0.128 * lMapped), 0.16, smoothstep(0.26, 0.36, lMapped));
            float targetC = min(cIn * finalScale + melaninLift, darkShadowCap);
            float finalRatio = targetC / max(1e-5, cIn);

            lOut = max(0.01, lMapped - 0.022 * wFaceInterior * smoothstep(0.73, 0.89, lMapped));
            aOut = aRot * finalRatio;
            bOut = bRot * finalRatio;
            hDeg = mod(atan(bOut, aOut) * RAD_TO_DEG + 360.0, 360.0);
            sC = length(vec2(aOut, bOut)) / cIn;
            usedPolarSkin = true;
        }
    }

    // Single controlled twilight indigo sky density pull (<= 0.070)
    if ($UNIFORM_NIGHT_WEIGHT > 0.05 && wSkin < 0.2) {
        float wCoolHue = 1.0 - smoothstep(18.0, 38.0, angleDiffDeg(hIn, 256.0));
        if (wCoolHue > 0.0) {
            float wSkyBand = smoothstep(0.26, 0.42, lIn) * (1.0 - smoothstep(0.66, 0.80, lIn));
            lOut = max(0.036, lOut - 0.095 * $UNIFORM_NIGHT_WEIGHT * wCoolHue * wSkyBand);
        }
    }

    // Foliage emerald guard & Cerulean sky guard
    float wFol = 1.0 - smoothstep(15.0, 32.0, angleDiffDeg(hDeg, 125.0));
    if (wFol > 0.0 && wSkin < 0.3) {
        sC = mix(sC, min(sC, 1.46), 0.45 * wFol);
        if (hDeg >= 96.0 && hDeg <= 120.0 && wFol > 0.45) {
            hDeg = mod(hDeg + 2.5 * smoothstep(0.45, 0.95, wFol), 360.0);
        }
        usedPolarSkin = false;
    }

    float wBlue = 1.0 - smoothstep(22.0, 45.0, angleDiffDeg(hDeg, 255.0));
    if (wBlue > 0.0 && cIn < 0.095 && wSkin < 0.2) {
        float wSkyL = smoothstep(0.32, 0.55, lIn);
        sC = mix(sC, min(sC, 1.48), 0.35 * wBlue * wSkyL);
        float maxAllowedBlueHue = mix(258.0, 263.0, $UNIFORM_NIGHT_WEIGHT);
        if (hDeg > maxAllowedBlueHue && hDeg < 305.0) {
            float pullBack = smoothstep(maxAllowedBlueHue, 285.0, hDeg) * 0.78;
            hDeg = mix(hDeg, maxAllowedBlueHue - 3.0, pullBack);
        }
        usedPolarSkin = false;
    }

    float tShadowDay = 0.24 + 0.76 * smoothstep(0.11, 0.25, lOut);
    float tShadowNight = 0.38 + 0.62 * smoothstep(0.025, 0.12, lOut);
    float tShadow = mix(tShadowDay, tShadowNight, $UNIFORM_NIGHT_WEIGHT);
    float effectiveCap = min($UNIFORM_CHROMA_CAP, mix(0.26, 0.22, $UNIFORM_NIGHT_WEIGHT));
    float bgChromaFactor = 1.0 - (0.06 * clamp($UNIFORM_VIGNETTE_STRENGTH / 0.065, 0.0, 1.15)) * wVig;
    float taper = tShadow * bgChromaFactor;

    vec3 outLab;
    if (usedPolarSkin) {
        float rawC = length(vec2(aOut, bOut));
        float cappedC = min(effectiveCap, rawC * taper);
        float ratio = rawC > 1e-6 ? cappedC / rawC : 0.0;
        outLab = vec3(lOut, aOut * ratio, bOut * ratio);
    } else {
        float cOut = max(0.0, min(effectiveCap, cIn * sC * taper));
        float rad = hDeg * DEG_TO_RAD;
        outLab = vec3(lOut, cOut * cos(rad), cOut * sin(rad));
    }

    if ($UNIFORM_WARM_HIGHLIGHT > 1e-5) {
        float wNeutralWhite = smoothstep(0.70, 0.85, outLab.x) * (1.0 - smoothstep(0.015, 0.035, cIn));
        float wWarmPrint = smoothstep(0.26, 0.48, outLab.x) *
            (1.0 - smoothstep(0.76, 0.90, outLab.x)) *
            (1.0 - wNeutralWhite) *
            (1.0 - 0.65 * wSkin);
        outLab.y += $UNIFORM_WARM_HIGHLIGHT * 0.34 * wWarmPrint;
        outLab.z += $UNIFORM_WARM_HIGHLIGHT * 0.88 * wWarmPrint;
        if ($UNIFORM_WARM_HIGHLIGHT >= 0.008) {
            float wShadowSplit = (1.0 - smoothstep(0.10, 0.24, outLab.x)) * (1.0 - 0.80 * wSkin);
            outLab.z -= 0.0025 * wShadowSplit;
        }
    }
    float wSunNeutral = smoothstep(0.68, 0.78, lIn) *
        smoothstep(0.70, 0.76, lMapped) *
        (1.0 - smoothstep(0.019, 0.033, cIn)) *
        (1.0 - smoothstep(65.0, 92.0, angleDiffDeg(hIn, 240.0))) *
        (1.0 - smoothstep(0.15, 0.40, wCeruleanMid)) *
        (1.0 - wSkin);
    float neutralWarm = max(wBrightCoolCast * (1.0 - wSkin), 0.90 * wSunNeutral);
    if (neutralWarm > 0.0) {
        outLab.z += 0.0115 * neutralWarm * (1.0 - smoothstep(0.91, 0.98, outLab.x));
    }

    vec3 mappedLin = gamutMapOklabToLinearSrgb(outLab);
    fragColor = vec4(linearToSrgb(mappedLin), 1.0);
}
""".trimStart()
    }
}
