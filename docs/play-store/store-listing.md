# ClickPro — Google Play Store Launch & Submission Kit (v1.0.0)

## 1. Store Listing Metadata (Ready to Paste into Google Play Console)

- **App Name (27 / 30 chars):** `ClickPro: True Color Camera`
- **Package ID (`applicationId`):** `com.abhayprakash.clickpro`
- **Version:** `1.0.0` (`versionCode = 1`)
- **Category:** Photography
- **Short Description (78 / 80 chars):**
  > `Shoot bright, true-to-life photos with zero editing — saved to Google Photos.`
- **Privacy Policy URL (once GitHub Pages is enabled on `main` → `/docs`):**
  > `https://abhayprakash.github.io/clickpro-camera/privacy-policy.html`

### Full Description (Ready to Paste)
> Tired of smartphone cameras that wash out your memories under a dull, grey HDR veil—forcing you to edit every single photo later?
>
> **ClickPro** captures life the way your eyes actually saw it: bright, natural, true color with real depth, straight from the shutter. Click once, put your phone away, and enjoy the moment.
>
> **Why ClickPro feels different**
> • **No Grey Veil, No Fake Filters:** Built on perceptual linear-light color science that keeps blacks rich, whites clean, and colors bright and natural—never muddy grey, never cartoonish neon.
> • **Photography Rules Applied Automatically:**
>   – Automatically straightens slightly tilted horizons with clean edge-to-edge framing
>   – Protects every skin tone naturally (never ashy, never orange, never waxy)
>   – Keeps golden-hour warmth and deep blue-hour twilight skies intact
>   – Restores crisp, halo-free detail on faces, landscapes, street scenes, and food
> • **Whisper-Quiet Live Guidance:** A magnetic horizon level that glows warm gold when flat, smart Rule-of-Thirds & Looking Room framing hints, tap-to-focus, pinch-to-zoom, and flash control—with zero screen clutter.
> • **Three Natural Looks:** Choose *True Bright* (default), *Golden*, or *Crisp*—with live viewfinder-to-photo parity so what you see is exactly what saves.
> • **Seamless Google Photos Companion:**
>   – Saves directly into your device's camera roll (`DCIM/Camera`) so every shot appears immediately in Google Photos
>   – Drag the instant Before/After wipe to compare *Original* vs. *ClickPro* and inspect which photography rules fired
>   – Fine-tune with familiar Lighting, Color, and Detail controls pre-filled with ClickPro's automatic adjustments, or tap **Edit in Photos** to jump straight into Google Photos' native editor—plus an optional automatic handoff mode
> • **100% Private & On-Device:** Zero accounts, zero ads, zero analytics, zero cloud uploads. Your camera and your memories stay strictly on your phone.

### Release Notes (`v1.0.0`)
> Initial release of ClickPro:
> • Automatic anti-grey true-color camera with real-time viewfinder parity
> • Built-in horizon auto-leveling, skin-tone protection, Looking Room & composition guidance
> • Tap-to-focus, pinch-to-zoom, flash control, and 3 natural looks (True Bright, Golden, Crisp)
> • Direct Google Photos camera-roll saving, interactive Before/After wipe, Lighting/Color Adjust controls, and 1-tap Edit in Photos handoff

---

## 2. Graphic Assets Ready for Upload (`docs/play-store/assets/`)

| Play Console Slot | File | Exact Dimensions |
|---|---|---|
| **App Icon** | `docs/play-store/assets/icon_512x512.png` | `512 × 512` PNG |
| **Feature Graphic** | `docs/play-store/assets/feature_graphic_1024x500.png` | `1024 × 500` PNG |
| **Phone Screenshot 1 (Viewfinder)** | `docs/play-store/assets/screenshot_1_viewfinder.png` | `1080 × 2340` PNG |
| **Phone Screenshot 2 (Before/After Wipe)** | `docs/play-store/assets/screenshot_2_review_wipe.png` | `1080 × 2340` PNG |
| **Phone Screenshot 3 (Adjust Controls)** | `docs/play-store/assets/screenshot_3_adjust_controls.png` | `1080 × 2340` PNG |
| **Phone Screenshot 4 (Real Photo Comparisons)** | `docs/play-store/assets/screenshot_4_before_after_showcase.png` | `1080 × 1920` PNG |

---

## 3. Google Play Data Safety & Content Rating Exact Answers

### Data Safety Form
- **Does your app collect or share any of the required user data types?** → **No**
- **Is all of the user data collected by your app encrypted in transit?** → *(N/A — zero data collected)*
- **Do you provide a way for users to request that their data is deleted?** → *(N/A — zero off-device data)*
- **Privacy Policy URL:** `https://abhayprakash.github.io/clickpro-camera/privacy-policy.html`

### App Content Declarations
- **Ads:** No, my app does not contain ads.
- **App Access:** All functionality is available without special access / sign-in.
- **Content Rating (IARC):** Utility / Photography — **Everyone / PEGI 3** (no violence, no user-generated social feed, no location sharing).
- **Target Audience:** Ages 13+ / General audience (not specifically directed to children).
- **Financial / Health / News / Government:** None.

---

## 4. Step-by-Step Publishing Checklist in Google Play Console

1. **Enable GitHub Pages (1 minute):**
   - Open `https://github.com/abhayprakash/clickpro-camera/settings/pages`
   - Under **Build and deployment → Source**, choose **Deploy from a branch** → branch **`main`**, folder **`/docs`** → click **Save**.
   - Verify `https://abhayprakash.github.io/clickpro-camera/privacy-policy.html` loads cleanly.
2. **Smoke-Test on a Physical Android Phone (strongly recommended before inviting testers):**
   - Install `app/build/outputs/apk/debug/app-debug.apk` via `adb install -r app-debug.apk` on a real phone (Android 8–16) and verify live preview, tap-to-focus, pinch-to-zoom, flash, capture save to `DCIM/Camera`, Review wipe, Adjust drawer, and *Edit in Photos*.
3. **Back Up Your Upload Keystore Safely:**
   - Save `upload-keystore.jks` and `keystore.properties` (kept local outside Git) into your password manager / encrypted backup—Google Play App Signing uses it to verify all future updates!
4. **Create App & Upload `.aab` in Google Play Console:**
   - Go to [play.google.com/console](https://play.google.com/console) → **Create app** → Name: `ClickPro: True Color Camera`, Default language: English (US), Free.
   - Complete **App Content** (Privacy Policy URL, Ads: No, Data Safety: No data collected, IARC rating).
   - Complete **Main store listing** using Section 1 copy and Section 2 PNG assets.
   - Go to **Testing → Internal testing** (or **Closed testing**) → **Create new release** → opt into **Play App Signing** → upload **`app/build/outputs/bundle/release/app-release.aab`**.
   - *(Note for personal developer accounts created after Nov 2023: Google requires 12+ opted-in closed testers for 14 continuous days before unlocking Production rollout.)*
