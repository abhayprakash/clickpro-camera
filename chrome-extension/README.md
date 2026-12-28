# ClickPro — Human Darkroom AI Photo Tester (`v1.3.0`)

A **Manifest V3** Chrome extension combining a **non-generative Gemini Helium (`gemini-helium`) Human Darkroom AI Editor** with ClickPro's **exact linear-light OKLab/OKLCh 10-rule photography engine** (base M1–M7 verified against Android's Kotlin `:color-engine` at `meanRGBDiff ≤ 0.0001 / 255`).

**Zero pixels are AI-generated.** When you click **✦ Edit Like a Master Human (Gemini AI)**, **Gemini Helium** (Free & Paid tiers; optional `gemini-3.5-flash-lite`, `gemini-4-neon`, `gemini-4-carbon`) inspects a compact preview (`≤ 768 px`) and returns a **structured Human Darkroom JSON recipe**: feathered **Linear Graduated ND Masks** (sky recovery & foreground anchor), **Multi-Zone Radial Dodge & Burn Brushes** (face bounce light & distraction burn), **8-Channel Skin-Safe HSL Color Sculpting**, subtle **3-Way OKLab Film Split-Tone Grading**, plus **Composition Crop** (Rule of Thirds / Looking Room), **Geometry** (Horizon & Vertical Perspective), and **Optical Depth Focus**. ClickPro executes those exact smooth optical transformations locally on your full-resolution original pixels — with an **Edit Strength (0–100%)** taste slider and live **Darkroom Mask Map**.

## Install in Chrome (30 seconds)

1. Download and unzip **`ClickPro-Chrome-Extension-AI-v1.1.0.zip`** (`manifest.json` is directly at the root of the extracted folder).
2. Open Chrome and navigate to `chrome://extensions/`.
3. Turn on **Developer mode** (top-right toggle).
4. Click **Load unpacked** and select the unzipped folder.
5. Pin **ClickPro Tester** in your toolbar!

## How to Use Non-Generative Human Darkroom Editing

1. Open **ClickPro Studio** (or right-click any web photo, including Google Photos web → **Test with ClickPro**).
2. In the **✨ AI** tab, paste your free Gemini API key from [aistudio.google.com/apikey](https://aistudio.google.com/apikey) (stored locally in `chrome.storage.local` and sent only directly from Chrome to `generativelanguage.googleapis.com` via the `x-goog-api-key` header; newly created AI Studio auth keys can take up to 1 minute to activate).
3. Click **✦ Edit Like a Master Human (Gemini AI)** (defaults to **Gemini Helium**, available on the Free Tier — or click **Preview Human Darkroom Edit (No Key Needed)** to test immediately without a key!).
4. Inspect the live **Darkroom Mask Map & Rule Guides** overlaid on the Original photo, dial **Edit Strength (Taste)** from `0%` to `100%`, toggle individual pillars (`Local Light Masks`, `HSL & Split-Tone`, `Crop`, `Perspective`, `Depth`), inspect the **Raw AI Recipe JSON**, or click **Revert AI Recipe** anytime.
5. Export **Save Full-Res JPG** (`q = 0.95` applied directly to full native pixels) or **Save Compare** side-by-side PNG.

## Automated Tests

```bash
node chrome-extension/tests/verify-ai-director.mjs
node chrome-extension/tests/verify-parity.mjs
```
