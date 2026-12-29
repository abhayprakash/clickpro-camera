import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { processRgba, applyControlDeltaRgba, LOOKS } from "../../docs/studio-ai/engine/clickpro-engine.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "../..");

function buildRichScene(w, h, mode) {
  const rgba = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      let r, g, b;
      if (mode === "portrait") {
        if (y < h / 3) {
          r = Math.min(255, 110 + Math.floor((x * 40) / w));
          g = Math.min(255, 155 + Math.floor((y * 30) / h));
          b = Math.min(255, 210 + Math.floor(((x + y) * 20) / (w + h)));
        } else if (x >= Math.floor(w / 3) && x <= Math.floor((2 * w) / 3) && y >= Math.floor(h / 3) && y <= Math.floor((2 * h) / 3)) {
          r = Math.min(255, 198 + ((x * 3 + y) % 12));
          g = Math.min(255, 152 + ((x + y * 2) % 10));
          b = Math.min(255, 126 + ((x + y) % 8));
        } else {
          const tex = (x * 11 + y * 17) % 28;
          r = 42 + tex;
          g = 58 + tex;
          b = 48 + tex;
        }
      } else if (mode === "tilted_horizon") {
        // 2.2-degree tilted bright sky over dark ocean
        const horizonY = h * 0.45 + (x - w * 0.5) * Math.tan((2.2 * Math.PI) / 180);
        if (y < horizonY) {
          r = 165;
          g = 195;
          b = 225;
        } else {
          r = 46;
          g = 72;
          b = 98;
        }
      } else {
        // Grey veiled low-contrast street scene
        const tex = (x * 7 + y * 13) % 18;
        r = 78 + Math.floor((x * 95) / w) + tex;
        g = 82 + Math.floor((y * 85) / h) + tex;
        b = 86 + Math.floor(((x + y) * 60) / (w + h));
      }
      const o = (y * w + x) << 2;
      rgba[o] = Math.min(255, r);
      rgba[o + 1] = Math.min(255, g);
      rgba[o + 2] = Math.min(255, b);
      rgba[o + 3] = 255;
    }
  }
  return rgba;
}

function comparePixels(label, jsOut, ktRawPath) {
  const ktBuf = fs.readFileSync(ktRawPath);
  const ktW = ktBuf.readInt32BE(0);
  const ktH = ktBuf.readInt32BE(4);
  if (ktW !== jsOut.width || ktH !== jsOut.height) {
    throw new Error(`[${label}] Dimension mismatch: JS=${jsOut.width}x${jsOut.height}, KT=${ktW}x${ktH}`);
  }
  const n = ktW * ktH;
  let sumAbsDiff = 0;
  let maxDiff = 0;
  let diffOver1 = 0;
  for (let i = 0; i < n; i++) {
    const o = i << 2;
    const ko = 8 + o;
    const dr = Math.abs(jsOut.data[o] - ktBuf[ko]);
    const dg = Math.abs(jsOut.data[o + 1] - ktBuf[ko + 1]);
    const db = Math.abs(jsOut.data[o + 2] - ktBuf[ko + 2]);
    const m = Math.max(dr, dg, db);
    sumAbsDiff += (dr + dg + db) / 3.0;
    if (m > maxDiff) maxDiff = m;
    if (m > 1) diffOver1++;
  }
  const meanDiff = sumAbsDiff / n;
  const pctOver1 = (diffOver1 / n) * 100.0;
  console.log(
    `[PARITY] ${label.padEnd(28)} ${ktW}x${ktH}  meanRGBDiff=${meanDiff.toFixed(4)}/255  maxDiff=${maxDiff}  >1LSB=${pctOver1.toFixed(3)}%`
  );
  if (meanDiff > 0.25 || pctOver1 > 1.0) {
    throw new Error(`[${label}] Parity failed: meanRGBDiff=${meanDiff}, >1LSB=${pctOver1}%`);
  }
}

// Run Kotlin reference generator if color-engine.jar exists
const jarPath = path.join(repoRoot, "color-engine/build/libs/color-engine.jar");
const tmpDir = path.join("/tmp", "clickpro-parity");
fs.mkdirSync(tmpDir, { recursive: true });

const w = 160;
const h = 120;

// Write 3 input raw RGBA buffers for Kotlin to process identically
for (const scene of ["portrait", "tilted_horizon", "grey_street"]) {
  const rgba = buildRichScene(w, h, scene);
  const hdr = Buffer.alloc(8 + rgba.length);
  hdr.writeInt32BE(w, 0);
  hdr.writeInt32BE(h, 4);
  Buffer.from(rgba.buffer, rgba.byteOffset, rgba.byteLength).copy(hdr, 8);
  fs.writeFileSync(path.join(tmpDir, `in_${scene}.rgba`), hdr);
}

const javaSrc = `
import com.daylight.colorengine.*;
import java.io.*;
import java.nio.*;

public class KotlinParityRef {
    static RgbImage readRgba(File f) throws Exception {
        byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
        ByteBuffer bb = ByteBuffer.wrap(b);
        int w = bb.getInt();
        int h = bb.getInt();
        int[] argb = new int[w * h];
        for (int i = 0; i < w * h; i++) {
            int o = 8 + i * 4;
            int r = b[o] & 0xFF, g = b[o+1] & 0xFF, bl = b[o+2] & 0xFF, a = b[o+3] & 0xFF;
            argb[i] = (a << 24) | (r << 16) | (g << 8) | bl;
        }
        return new RgbImage(w, h, argb);
    }
    static void writeRgba(File f, RgbImage img) throws Exception {
        int w = img.getWidth(), h = img.getHeight();
        int[] argb = img.getArgb();
        byte[] out = new byte[8 + w * h * 4];
        ByteBuffer.wrap(out).putInt(w).putInt(h);
        for (int i = 0; i < w * h; i++) {
            int p = argb[i], o = 8 + i * 4;
            out[o]   = (byte)((p >>> 16) & 0xFF);
            out[o+1] = (byte)((p >>> 8) & 0xFF);
            out[o+2] = (byte)(p & 0xFF);
            out[o+3] = (byte)((p >>> 24) & 0xFF);
        }
        java.nio.file.Files.write(f.toPath(), out);
    }
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        RgbImage portrait = readRgba(new File(dir, "in_portrait.rgba"));
        RgbImage horizon  = readRgba(new File(dir, "in_tilted_horizon.rgba"));
        RgbImage street   = readRgba(new File(dir, "in_grey_street.rgba"));

        for (Look look : Look.values()) {
            DaylightResult r = DaylightEngine.INSTANCE.process(portrait, new DaylightConfig(look, 0.15f, false));
            writeRgba(new File(dir, "out_portrait_" + look.name() + ".rgba"), r.getImage());
        }
        DaylightResult rh = DaylightEngine.INSTANCE.process(horizon, new DaylightConfig(Look.TRUE_BRIGHT, 0f, true));
        writeRgba(new File(dir, "out_horizon.rgba"), rh.getImage());

        GooglePhotosControls delta = new GooglePhotosControls(18, 12, 5, 8, -5, 14, 15, 20, 14, -6, 12, 16, 42, 1.2f);
        DaylightResult rs = DaylightEngine.INSTANCE.processWithAdjustments(street, new DaylightConfig(Look.GOLDEN, 0f, false), delta);
        writeRgba(new File(dir, "out_street_adjusted.rgba"), rs.getImage());
    }
}
`;

fs.writeFileSync(path.join(tmpDir, "KotlinParityRef.java"), javaSrc);
const kotlinStdlib = execFileSync("bash", [
  "-lc",
  "find /home/antigravity/.gradle/caches -name 'kotlin-stdlib-2.0.21.jar' | head -n 1",
])
  .toString()
  .trim();
const cp = `${jarPath}:${kotlinStdlib}`;
execFileSync("javac", ["-cp", cp, "-d", tmpDir, path.join(tmpDir, "KotlinParityRef.java")]);
execFileSync("java", ["-cp", `${tmpDir}:${cp}`, "KotlinParityRef", tmpDir]);

// Compare JS against Kotlin across all 5 scenarios!
const portrait = buildRichScene(w, h, "portrait");
for (const look of Object.keys(LOOKS)) {
  const jsOut = processRgba(portrait, w, h, { look, brilliance: 0.15, autoLevelHorizon: false });
  comparePixels(`portrait_${look}`, jsOut, path.join(tmpDir, `out_portrait_${look}.rgba`));
}

const horizon = buildRichScene(w, h, "tilted_horizon");
const jsHorizon = processRgba(horizon, w, h, { look: "TRUE_BRIGHT", brilliance: 0, autoLevelHorizon: true });
comparePixels("tilted_horizon_autoLevel", jsHorizon, path.join(tmpDir, "out_horizon.rgba"));

const street = buildRichScene(w, h, "grey_street");
const delta = {
  brightness: 18,
  contrast: 12,
  blackPoint: 5,
  whitePoint: 8,
  highlights: -5,
  shadows: 14,
  vignette: 15,
  saturation: 20,
  warmth: 14,
  tint: -6,
  skinTone: 12,
  blueTone: 16,
  pop: 42,
  straightenDeg: 1.2,
};
const jsAdjusted = processRgba(street, w, h, { look: "GOLDEN", brilliance: 0, autoLevelHorizon: false, delta });
comparePixels("street_GOLDEN_14controls", jsAdjusted, path.join(tmpDir, "out_street_adjusted.rgba"));

// Also verify zero-delta identity and rule toggles
const zeroDelta = applyControlDeltaRgba(portrait, w, h, {});
if (Buffer.compare(Buffer.from(zeroDelta.data), Buffer.from(portrait)) !== 0) {
  throw new Error("Zero-delta applyControlDeltaRgba did not preserve pixels identically!");
}

console.log("\nALL 5 JS-vs-KOTLIN PARITY CHECKS PASSED!");
