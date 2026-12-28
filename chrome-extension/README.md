# ClickPro — Chrome Extension Photo Tester (`v1.1.1`)

A **Manifest V3** Chrome extension combining a **non-generative Gemini Helium (`gemini-helium`) AI Photo Director** with ClickPro's **exact linear-light OKLab/OKLCh 7-rule photography engine** (verified against Android's Kotlin `:color-engine` at `meanRGBDiff ≤ 0.0001 / 255`).

**Zero pixels are AI-generated.** When you click **AI Direct**, **Gemini Helium** (Free & Paid tiers; optional `gemini-3.5-flash-lite`, `gemini-4-neon`, `gemini-4-carbon`) inspects a compact preview (`≤ 768 px`) and returns only a **structured JSON editing recipe** (semantic crop, horizon straighten, Look, brilliance, skin-safe hue shift, and 14 linear-light lighting/color controls). ClickPro then executes those exact mathematical transformations locally on your full-resolution original photo.

## Install in Chrome (30 seconds)

1. Download and unzip **`ClickPro-Chrome-Extension-AI-v1.1.0.zip`** (`manifest.json` is directly at the root of the extracted folder).
2. Open Chrome and navigate to `chrome://extensions/`.
3. Turn on **Developer mode** (top-right toggle).
4. Click **Load unpacked** and select the unzipped folder.
5. Pin **ClickPro Tester** in your toolbar!

## How to Use Non-Generative AI Photo Processing

1. Open **ClickPro Studio** (or right-click any web photo, including Google Photos web → **Test with ClickPro**).
2. In the **✨ AI** tab, paste your free Gemini API key from [aistudio.google.com/apikey](https://aistudio.google.com/apikey) (stored locally in `chrome.storage.local` and sent only directly from Chrome to `generativelanguage.googleapis.com` via the `x-goog-api-key` header; newly created AI Studio auth keys can take up to 1 minute to activate).
3. Click **✦ Analyze & Process with Gemini AI** (defaults to **Gemini Helium**, available on the Free Tier — or click **Preview Sample AI Recipe** to test immediately without a key!).
4. Inspect the AI's **semantic Rule-of-Thirds / Looking Room crop box** (in Side-by-Side view), read every rule & reason, tweak any slider (`Lighting`, `Color & Hue`, `Hue shift (°)`, `Straighten`), inspect the **Raw AI Recipe JSON**, or click **Revert AI Recipe** anytime.
5. Export **Save Full-Res JPG** (`q = 0.95` applied directly to full native pixels) or **Save Compare** side-by-side PNG.

## Automated Tests

```bash
node chrome-extension/tests/verify-ai-director.mjs
node chrome-extension/tests/verify-parity.mjs
```
