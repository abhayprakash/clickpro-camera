# ClickPro — Chrome Extension Photo Tester (`v1.0.1`)

A **Manifest V3** Chrome extension that runs ClickPro's **exact linear-light OKLab/OKLCh 7-rule photography engine** 100% locally in your browser (verified against Android's Kotlin `:color-engine` at `meanRGBDiff ≤ 0.0001 / 255`) — zero AI/cloud calls, zero external network dependencies.

## Install in Chrome (30 seconds)

1. Download and unzip **`ClickPro-Chrome-Extension-v1.0.1.zip`** (or point directly to the `chrome-extension/` folder in this repo).
2. Open Chrome and navigate to `chrome://extensions/`.
3. Turn on **Developer mode** (top-right toggle).
4. Click **Load unpacked** and select the unzipped `chrome-extension` folder.
5. Pin **ClickPro Tester** in your toolbar!

## How to Test Photos

- **Right-click any photo on the web** (including Google Photos web, Unsplash, Reddit, or news sites) → **Test with ClickPro**.
- **Click the ClickPro toolbar icon** to grab any image from the currently open tab, pick a local photo, or launch **ClickPro Studio**.
- **Drag & drop multiple local photos** (e.g., Pixel camera JPEGs) directly into Studio, or click the **3 built-in test samples** in the bottom Test Reel.
- **Test Live Webcam:** Click **Webcam** in Studio to preview ClickPro's Look live on your laptop camera and click **Snap & Inspect**.
- **A/B Test Every Rule:** Drag the 60 fps **Before/After Wipe** (or hold **Spacebar** to peek Original), toggle each of the **7 rules (`M1`–`M7`)** individually, adjust all **14 Google Photos sliders**, inspect the **Original vs ClickPro Histogram** & scene telemetry, and export full-resolution JPEGs or side-by-side comparison PNGs.

## Verify Engine Parity Against Android (`:color-engine`)

```bash
node chrome-extension/tests/verify-parity.mjs
```
