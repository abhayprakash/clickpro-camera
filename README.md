# ClickPro — True Color Android Camera + Google Photos Hybrid (`v1.0.1`)

> *Open ClickPro. Click. Keep living.*
> *Every photo looks the way the moment felt — bright, true, never grey — saved straight into your Google Photos library with zero editing steps.*

**ClickPro** (`com.abhayprakash.clickpro`, Play Store title **ClickPro: True Color Camera**) is a native Android camera application engineered to eliminate the washed-out, milky-grey HDR veil common on modern smartphone cameras—combining pure-glass, real-time linear-light color science with seamless **Google Photos** library & editor integration.

---

## Hybrid Camera + Google Photos Workflow

1. **Direct Save into Google Photos (`DCIM/Camera`)**: Every shot is written via scoped `MediaStore` (`IS_PENDING` on API 29+) directly into `DCIM/Camera` (default, with `DCIM/ClickPro` option) so Google Photos automatically indexes and backs up every frame immediately—with full camera EXIF preserved (`Software = ClickPro`, upright orientation).
2. **Two Click-to-Photos Capture Modes** *(calm top-right `Auto` / `Photos` pill)*:
   - **`Auto` (Default)**: Tap Shutter → ClickPro applies all 7 automatic photography rules + its Google Photos-equivalent Lighting/Color control model on-device → saves straight to `DCIM/Camera` with zero interruption.
   - **`Photos` (Auto-Handoff)**: Tap Shutter → ClickPro captures and saves straight to `DCIM/Camera` → automatically launches Google Photos' native Editor (`Intent.ACTION_EDIT` targeting `com.google.android.apps.photos`, with graceful fallback chooser if Photos isn't installed) so you can tap AI Enhance / Magic Eraser / Save and return directly to ClickPro.
3. **In-App Review with Google Photos Controls & 1-Tap Handoff (`ReviewScreen` + `GooglePhotosAdjustSheet`)**:
   - **60 fps Before/After Interactive Wipe**: Drag the vertical divider (`Original` vs `ClickPro`) or press-and-hold anywhere to peek the original capture.
   - **Collapsed `"Rules applied"` Pill**: Plain human-English summary of rules that fired (*True color*, *Deep blacks*, *Horizon leveled*, *Skin protected*, *Crisp detail*, etc.)—strictly in Review, never cluttering the live viewfinder.
   - **`Adjust` Drawer (Google Photos-Style Controls)**: Exposes **Lighting** (`Brightness`, `Contrast`, `Black point`, `White point`, `Highlights`, `Shadows`, `Vignette`), **Color** (`Saturation`, `Warmth`, `Tint`, `Skin tone`, `Blue tone`), and **Detail** (`Pop`, `Straighten`) **pre-populated with ClickPro's automatically computed values**, with live `< 90 ms` preview (`DaylightEngine.applyControlDelta`), one-tap `Reset` to ClickPro's auto recipe, and full-res `Save` straight to `DCIM/Camera`.
   - **`Edit in Photos` & `Open in Photos`**: Instant native handoff via `GooglePhotosBridge` (`ACTION_EDIT` with read/write URI grants and `ACTION_VIEW`, plus Android 11+ `<queries>` manifest declarations).

---

## Day-1 Camera Essentials & Whisper-Quiet Guidance

- **Tap-to-Focus & Meter**: Tap anywhere on the live viewfinder for CameraX AF/AE metering with a warm-gold reticle ring that locks with a subtle haptic tick and dissolves after `900 ms`.
- **Pinch-to-Zoom**: Smooth two-finger pinch clamped safely to hardware bounds with a tiny smoked-glass `1.0×` / `2.0×` pill that appears only while zooming and fades after `1.5 s`.
- **Flash Toggle**: Minimal top-left bolt glyph cycling `Off` / `Auto` / `On` (hidden on lenses without flash).
- **Whisper-Quiet Guidance (`GuidanceEngine`, `HorizonSensorTracker`, `GuidanceOverlay`)**:
  - **Magnetic Horizon Hairline**: Turns warm gold on `0.0°` dwell (`250 ms` → `400 ms` fade → `3 s` cooldown; hidden `> 35°` pitch).
  - **Looking Room & Power-Point Ring**: Single translucent Rule-of-Thirds / Phi target preferring the trailing third behind a subject's gaze (`PreviewAnalysis.gazeBiasX`), plus calm 2-word `"Room ahead"` cue when a portrait is crammed against the gaze edge—strictly obeying `<= 2` words, `1.8 s` display, `>= 4 s` spacing, `<= 3×`/session anti-nag rules.
- **3 Natural Looks (`True Bright`, `Golden`, `Crisp`) + Silent Brilliance Hairline**: Horizontal swipe or tap to switch Looks (persisted across launches); drag edge sun-glyph for unitless brilliance bias (haptic neutral detent, double-tap reset, `1.5 s` idle fade).

---

## Architecture

Two clean Gradle modules keep Android capture, the live OpenGL ES 3.0 viewfinder, and headless JVM benchmarks running the **exact same linear-light OKLab/OKLCh color science**:

- **`:color-engine`** *(pure Kotlin / JVM, zero `android.*` dependencies)*:
  - Exact IEC 61966-2-1 sRGB ↔ Linear RGB EOTF/OETF and Björn Ottosson Linear RGB ↔ OKLab / OKLCh transforms.
  - **7 Always-On Automatic Photography Rules (`M1`–`M7`)**: Anti-grey True-Bright vibrance (`M1`), $C^1$ slope-bounded true-black anchor (`M2`, `0.35 <= dL'/dL <= 1.65`), Planckian CIE 1960 UCS atmospheric white balance (`M3`), edge-aware Fitzpatrick I–VI skin protection (`M4`), 2-scale halo-free bilateral clarity (`M5`), gradient-voted Hough micro-horizon auto-level + inscribed crop (`M6`), and subtle optical subject separation (`M7`).
  - **6-Step Hue-Preserving OKLCh Bisection Gamut Mapping** (`< 0.1°` hue drift) + **Looking Room Gaze Estimator** (`gazeBiasX` in `< 2 ms`).
  - **`GooglePhotosControls` & `DaylightEngine.processWithAdjustments` / `applyControlDelta`**: Auto-computes the 14-control Google Photos recipe on every capture with bit-exact zero-delta parity.
  - **Shared OpenGL ES 3.0 Shader Contract (`DaylightShaderSpec`)**: `#version 300 es` external OES + `48×48` `R8` `uSkinFieldTex` shaders verified across all 6 benchmark photos × 3 Looks (18/18 pairs) by `ShaderParityTest` (`maxMean ΔE00 <= 1.0`, `maxP99 ΔE00 <= 2.5`, `maxMean ΔE_OK <= 0.006`).
- **`:app`** *(Android `minSdk 26`, `compileSdk/targetSdk 36`, `applicationId = "com.abhayprakash.clickpro"`, `v1.0.1`, Jetpack Compose, CameraX 1.4, Camera2 Interop, OpenGL ES 3.0, ExifInterface, `largeHeap`, R8 minification & resource shrinking, bespoke Optical Prism Iris adaptive launcher icon)*.

---

## Build, Test & Play Store Release Commands

Requires JDK 21 (targeting JVM 17 bytecode) and Android SDK 36 (`local.properties` pointing to `sdk.dir`).

```bash
# Run all pure-JVM color engine tests (colorimetry, parity, Google Photos controls, Looking Room)
./gradlew :color-engine:test

# Run all Android app unit tests (Google Photos bridge/workflow, Focus/Zoom/Flash, Looking Room,
# shader uniform binding, jargon/chrome guards, sidecars, Play Store screenshots)
./gradlew :app:testDebugUnitTest

# Build debug APK, R8-shrunk Play Store release AAB, and run full release lint
./gradlew :app:assembleDebug :app:bundleRelease :app:lintRelease
```

### Release Signing (Google Play Upload Key)

Provide signing credentials via either a gitignored root `keystore.properties` file:

```properties
storeFile=clickpro-upload.jks
storePassword=...
keyAlias=clickpro
keyPassword=...
```

or environment variables (`CLICKPRO_KEYSTORE_PATH`, `CLICKPRO_KEYSTORE_PASSWORD`, `CLICKPRO_KEY_ALIAS`, `CLICKPRO_KEY_PASSWORD`). When absent, `:app:bundleRelease` cleanly builds an unsigned release AAB for verification.

Outputs:
- Play Store Bundle (R8 minified): `app/build/outputs/bundle/release/app-release.aab`
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Play Store Assets: `docs/play-store/assets/screenshot_{1,2,3}_*.png`

---

## Verification Scope & Honest Limitations

All builds, R8 shrinking, Android Lint checks, color science benchmarks, shader parity checks, and automated tests were executed on a headless Linux VM without a physical Android camera or hardware GPU attached:
- **Verified automatically**: Clean `targetSdk = 36` debug APK & R8-shrunk release `.aab` assembly (`0` compiler warnings, `:app:lintRelease` clean), full `:color-engine` JUnit 5 suite (including 18-pair `ShaderParityTest`, 14-control `GooglePhotosControlsTest`, and `LookingRoomAnalyzerTest`), full `:app` JUnit 4 suite (Google Photos intents & `<queries>`, `DCIM/Camera` workflow, Focus/Zoom/Flash, Looking Room guidance, 1:1 GL uniform binding, OOM 48MP+ safety, zero-jargon/zero-M3-chrome guards, Optical Prism Iris icon, and Play Store layout renders).
- **Not verified on physical hardware in this VM**: Real-time CameraX sensor throughput, physical GPU OpenGL ES 3.0 frame pacing, hardware AF/AE metering & zoom feel, `TYPE_ROTATION_VECTOR` calibration, and live Google Photos `ACTION_EDIT` launch on retail Android handsets.
