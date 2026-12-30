# ClickPro — Google Play Store Launch & Submission Kit (v1.5.0)

## 1. Store Listing Metadata (Ready to Paste into Google Play Console)

- **App Name (27 / 30 chars):** `ClickPro: True Color Camera`
- **Package ID (`applicationId`):** `com.abhayprakash.clickpro`
- **Version:** `1.5.0` (`versionCode = 7`)
- **Category:** Photography
- **Short Description (78 / 80 chars):**
  > `100% real light, zero AI slop. Pure non-AI true-color camera + optional AI.`
- **Privacy Policy URL (live on GitHub Pages `main` → `/docs`):**
  > `https://abhayprakash.github.io/clickpro-camera/privacy-policy.html`

### Full Description (Ready to Paste)
> Tired of smartphone cameras that wash out your memories under a dull, grey HDR veil—or smother them in fake generative AI filters?
>
> **ClickPro** captures life the way your eyes actually saw it: **100% real light, zero AI slop.** Bright, natural, true color straight from the shutter, powered by a pure non-AI optical color engine—plus an optional post-shot **✦ AI Second Opinion** when you want a master darkroom retoucher's eye.
>
> **Why ClickPro feels different**
> • **100% Real Light · Zero AI Slop:** Built on perceptual linear-light OKLab color science that lifts the grey smartphone HDR veil while keeping blacks rich, whites clean, and every single pixel 100% genuine optical capture.
> • **Pure Non-AI Camera by Default:** Every shutter press shoots instant, 100% on-device **True Color**—zero cloud uploads, zero accounts, zero API keys required.
> • **Automatic Photography Craft:**
>   – Quietly straightens tilted horizons with clean edge-to-edge framing
>   – Protects every skin tone naturally across Fitzpatrick I–VI (never ashy, never orange, never plastic)
>   – Preserves golden-hour warmth and deep indigo night skies (never lifting night into muddy grey)
>   – Whisper-quiet live viewfinder horizon level, tap-to-focus, pinch-to-zoom, and 3 natural Looks (*True Bright*, *Golden*, *Crisp*)
> • **Edit Any Photo & Instant Before/After:**
>   – Import any photo via Android Photo Picker, **Share → ClickPro**, or **Edit in ClickPro**
>   – Compare *Original* vs. *ClickPro* with a 60 fps Before/After wipe, refine Lighting, Color, Geometry, and Detail sliders, and save cleanly into `DCIM/Camera` with zero duplicate clutter
>   – Keep recent shots in an encrypted-safe, app-private Before/After vault (`min(100 shots, 400 MB)`, excluded from cloud backup) and export unmodified originals on demand to `Pictures/ClickPro Originals`
> • **Optional ✦ AI Second Opinion (Bring Your Own Gemini Key):**
>   – Completely optional and never triggered on capture—your camera stays 100% offline unless you explicitly ask for a second opinion in Review
>   – Bring your own free Google AI Studio Gemini API key (encrypted on-device with Android Keystore, excluded from cloud backup)
>   – Sends only a compressed ~45 KB EXIF-stripped preview JPEG + compact scene metrics directly to Google's Gemini API (`generativelanguage.googleapis.com`) and applies the returned non-generative darkroom recipe locally to your real optical pixels
> • **Private by Design:** Zero accounts, zero ads, zero analytics SDKs, zero developer servers. Local gallery saves preserve your original EXIF metadata strictly on your device.

### Release Notes (`v1.5.0`)
> • Pure, uncluttered True Color camera viewfinder—every shutter press shoots instant 100% on-device True Color with zero cloud stalls
> • Redesigned OLED darkroom Review, unified bottom sheets, and smoother Before/After wipe ergonomics with accessibility improvements
> • Optional post-shot ✦ AI Second Opinion with Android Keystore encrypted API key storage and `allowBackup=false` privacy hardening
> • Preserved EXIF on local saves, EXIF-stripped ~45 KB previews for optional AI requests, and full incoming `Share → ClickPro` / Photo Picker support
> • Try the exact v1.5.0 algorithms in your browser (both Pure Offline Zero-AI and Optional AI modes) at `abhayprakash.github.io/clickpro-camera`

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

## 3. Google Play Data Safety & Content Rating Exact Answers (Honest v1.5.0 Disclosure)

### Data Safety Form
ClickPro's developer operates **zero servers** and collects zero analytics, account info, or location data. However, because v1.5.0 includes the optional user-triggered **✦ AI Second Opinion** (which sends a compressed ~45 KB EXIF-stripped preview JPEG directly from the user's device to `generativelanguage.googleapis.com` using the user's own Gemini API key), complete the Play Console Data Safety questionnaire honestly as follows:

- **Does your app collect or share any of the required user data types?** → **Yes** *(optional, user-initiated feature only)*
  - **Photos and videos → Photos:**
    - **Collected:** Yes *(processed ephemerally on user-initiated AI request only; not stored by developer)* / **Shared:** No *(sent directly under user's own Google AI Studio API key to Google Gemini API, not sold or shared with advertisers/brokers)*
    - **Is this data processed ephemerally?** → **Yes**
    - **Is this data required for your app, or can users choose whether it's collected?** → **Users can choose whether this data is collected** *(100% optional; core camera and True Color engine work completely offline without ever sending photos)*
    - **Why is this user data collected?** → **App functionality** *(non-generative photo darkroom recipe analysis when user taps ✦ AI Second Opinion)*
- **Is all of the user data collected by your app encrypted in transit?** → **Yes** *(HTTPS/TLS directly to `generativelanguage.googleapis.com`, EXIF/GPS stripped before upload)*
- **Do you provide a way for users to request that their data is deleted?** → **No developer-stored data exists** *(all photos stay on-device; optional AI preview is ephemeral; encrypted API key and app-private vault `min(100 shots, 400 MB)` are deleted immediately on Clear Key / Uninstall and excluded via `allowBackup="false"`)*
- **Location / EXIF note:** ClickPro never collects or transmits GPS/location data. Local saves to `DCIM/Camera` and `Pictures/ClickPro Originals` preserve existing photo EXIF strictly on-device, and optional AI previews are freshly re-encoded from pixels with all EXIF/GPS stripped.
- **Privacy Policy URL:** `https://abhayprakash.github.io/clickpro-camera/privacy-policy.html`

### App Content Declarations
- **Ads:** No, my app does not contain ads.
- **App Access:** All core camera and editing functionality is available without sign-in or special access. Optional ✦ AI Second Opinion accepts a user-supplied Google AI Studio API key.
- **Content Rating (IARC):** Utility / Photography — **Everyone / PEGI 3** (no violence, no social feed, no location sharing, no generative image synthesis).
- **Target Audience:** Ages 13+ / General audience (not specifically directed to children).
- **Financial / Health / News / Government:** None.

---

## 4. Step-by-Step Publishing Checklist in Google Play Console

1. **Verify GitHub Pages (`main` → `/docs`):**
   - Confirm `https://abhayprakash.github.io/clickpro-camera/` and `https://abhayprakash.github.io/clickpro-camera/privacy-policy.html` load cleanly over HTTPS.
2. **Smoke-Test on a Physical Android Phone:**
   - Install the signed release APK on a real phone (Android 8–16) and verify live preview, tap-to-focus, pinch-to-zoom, flash, instant True Color capture to `DCIM/Camera`, Review Before/After wipe, Adjust drawer, incoming `Share → ClickPro` / Photo Picker import, `Save original` to `Pictures/ClickPro Originals`, and optional `✦ AI Second Opinion`.
3. **Back Up Your Upload Keystore Safely:**
   - Keep `upload-keystore.jks` and `keystore.properties` (outside Git) backed up safely for Google Play App Signing.
4. **Upload `.aab` & Sync Data Safety in Google Play Console:**
   - Update **App Content → Data Safety** using Section 3 above so it matches `docs/privacy-policy.html` (v1.5.0).
   - Update **Main store listing** with Section 1 copy and Section 2 PNG assets.
   - Upload **`docs/downloads/ClickPro-v1.5.0-release-signed.aab`** to your Google Play Console testing/production track.
