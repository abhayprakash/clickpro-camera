/**
 * ClickPro Live Photography Rule Guides Overlay (Canvas 2D)
 *
 * Visually proves non-color photography rules directly on Before/After previews:
 *  - Golden Composition Crop frame & dimmed outer trim
 *  - Rule-of-Thirds lines & 4 power points
 *  - Subject focal target & elliptical Spotlight / Shallow Depth-of-Field ring
 *  - Looking Room / Lead Room directional gaze arrow
 *  - Detected Horizon guide line
 *
 * Never baked into full-res JPEG exports.
 */

function drawPill(ctx, x, y, text, bg, fg, fontSize) {
  ctx.save();
  ctx.font = `600 ${fontSize}px -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif`;
  const padX = Math.round(fontSize * 0.65);
  const padY = Math.round(fontSize * 0.35);
  const tw = ctx.measureText(text).width;
  const bw = tw + padX * 2;
  const bh = fontSize + padY * 2;
  const bx = Math.max(6, Math.min(ctx.canvas.width - bw - 6, x));
  const by = Math.max(6, Math.min(ctx.canvas.height - bh - 6, y));
  const r = Math.round(bh / 2);

  ctx.fillStyle = bg;
  ctx.beginPath();
  ctx.roundRect(bx, by, bw, bh, r);
  ctx.fill();

  ctx.fillStyle = fg;
  ctx.textBaseline = "middle";
  ctx.fillText(text, bx + padX, by + bh * 0.52);
  ctx.restore();
}

function drawThirdsGrid(ctx, rx, ry, rw, rh, strokeColor, dotColor, lineW) {
  ctx.save();
  ctx.strokeStyle = strokeColor;
  ctx.lineWidth = lineW;
  for (let i = 1; i <= 2; i++) {
    const gx = rx + (rw * i) / 3;
    const gy = ry + (rh * i) / 3;
    ctx.beginPath();
    ctx.moveTo(gx, ry);
    ctx.lineTo(gx, ry + rh);
    ctx.moveTo(rx, gy);
    ctx.lineTo(rx + rw, gy);
    ctx.stroke();
  }
  // Four golden power-point intersections
  const dotR = Math.max(2.5, lineW * 2.2);
  ctx.fillStyle = dotColor;
  for (let ix = 1; ix <= 2; ix++) {
    for (let iy = 1; iy <= 2; iy++) {
      ctx.beginPath();
      ctx.arc(rx + (rw * ix) / 3, ry + (rh * iy) / 3, dotR, 0, Math.PI * 2);
      ctx.fill();
    }
  }
  ctx.restore();
}

/**
 * Draws active non-color photography guides onto the Original (Before) canvas.
 */
export function drawOriginalGuides(ctx, w, h, guides, showGuides = true) {
  if (!showGuides || !guides || w < 32 || h < 32) return;
  const lineW = Math.max(1.2, w / 620);
  const fontSize = Math.max(11, Math.min(15, Math.round(w / 56)));

  const crop = guides.cropRect && guides.cropRect.enabled ? guides.cropRect : null;
  const rx = crop ? Math.round(crop.x * w) : 0;
  const ry = crop ? Math.round(crop.y * h) : 0;
  const rw = crop ? Math.round(crop.width * w) : w;
  const rh = crop ? Math.round(crop.height * h) : h;

  ctx.save();

  // 1. Dim trimmed outer border & draw golden Composition Crop Frame
  if (crop) {
    ctx.fillStyle = "rgba(8, 10, 15, 0.54)";
    ctx.fillRect(0, 0, w, ry);
    ctx.fillRect(0, ry + rh, w, h - (ry + rh));
    ctx.fillRect(0, ry, rx, rh);
    ctx.fillRect(rx + rw, ry, w - (rx + rw), rh);

    drawThirdsGrid(ctx, rx, ry, rw, rh, "rgba(242, 208, 128, 0.42)", "rgba(242, 208, 128, 0.85)", lineW);

    // Crisp warm-gold crop frame + corner brackets
    ctx.strokeStyle = "#f2d080";
    ctx.lineWidth = Math.max(2, w / 340);
    ctx.strokeRect(rx + 1, ry + 1, rw - 2, rh - 2);
  } else {
    drawThirdsGrid(ctx, 0, 0, w, h, "rgba(255, 255, 255, 0.22)", "rgba(242, 208, 128, 0.55)", lineW);
  }

  // 2. Detected horizon line (if confident)
  if (typeof guides.horizonNormY === "number" && guides.horizonNormY >= 0.08 && guides.horizonNormY <= 0.92) {
    const hy = guides.horizonNormY * h;
    ctx.save();
    ctx.strokeStyle = "rgba(110, 212, 255, 0.70)";
    ctx.setLineDash([6, 5]);
    ctx.lineWidth = Math.max(1.4, lineW * 1.1);
    ctx.beginPath();
    ctx.moveTo(0, hy);
    ctx.lineTo(w, hy);
    ctx.stroke();
    ctx.restore();
  }

  // 3. Elliptical Subject Spotlight / Depth-of-Field focal zone
  const zone = guides.dof || guides.spotlight;
  if (zone) {
    const zx = (zone.focusX ?? zone.x ?? guides.subjectX ?? 0.5) * w;
    const zy = (zone.focusY ?? zone.y ?? guides.subjectY ?? 0.45) * h;
    const zrx = (zone.radiusX ?? 0.26) * w;
    const zry = (zone.radiusY ?? 0.34) * h;
    ctx.save();
    ctx.strokeStyle = guides.dof ? "rgba(110, 231, 183, 0.82)" : "rgba(242, 208, 128, 0.72)";
    ctx.setLineDash([7, 5]);
    ctx.lineWidth = Math.max(1.5, lineW * 1.25);
    ctx.beginPath();
    ctx.ellipse(zx, zy, zrx, zry, 0, 0, Math.PI * 2);
    ctx.stroke();
    ctx.restore();
  }

  // 4. Subject focal reticle & Looking Room gaze arrow
  const sx = (guides.subjectX ?? 0.5) * w;
  const sy = (guides.subjectY ?? 0.45) * h;
  const hasSubject = (guides.subjectConfidence ?? 0) >= 0.34 || Boolean(guides.spotlight || guides.dof);
  if (hasSubject) {
    const rad = Math.max(8, Math.min(18, w * 0.018));
    ctx.save();
    ctx.strokeStyle = "#f2d080";
    ctx.lineWidth = Math.max(1.6, lineW * 1.3);
    ctx.beginPath();
    ctx.arc(sx, sy, rad, 0, Math.PI * 2);
    ctx.stroke();
    ctx.fillStyle = "#f2d080";
    ctx.beginPath();
    ctx.arc(sx, sy, Math.max(2.5, rad * 0.22), 0, Math.PI * 2);
    ctx.fill();

    // Looking Room arrow (either AI gazeDirection or deterministic gazeBiasX)
    const dir =
      guides.gazeDirection === "right"
        ? 1
        : guides.gazeDirection === "left"
          ? -1
          : Math.abs(guides.gazeBiasX || 0) >= 0.16
            ? guides.gazeBiasX > 0
              ? 1
              : -1
            : 0;
    if (dir !== 0) {
      const arrowLen = Math.max(36, Math.min(120, w * 0.14));
      const x1 = sx + dir * (rad + 6);
      const x2 = Math.max(12, Math.min(w - 12, x1 + dir * arrowLen));
      ctx.strokeStyle = "#7dd3fc";
      ctx.fillStyle = "#7dd3fc";
      ctx.lineWidth = Math.max(2, lineW * 1.5);
      ctx.beginPath();
      ctx.moveTo(x1, sy);
      ctx.lineTo(x2, sy);
      ctx.stroke();
      const head = Math.max(7, lineW * 5);
      ctx.beginPath();
      ctx.moveTo(x2, sy);
      ctx.lineTo(x2 - dir * head, sy - head * 0.65);
      ctx.lineTo(x2 - dir * head, sy + head * 0.65);
      ctx.closePath();
      ctx.fill();
      drawPill(
        ctx,
        dir > 0 ? x1 + 4 : x2,
        sy - fontSize * 1.9,
        "Looking Room",
        "rgba(11, 16, 26, 0.86)",
        "#7dd3fc",
        Math.max(10, fontSize - 1)
      );
    }
    ctx.restore();
  }

  // 5. Crop frame pill label
  if (crop) {
    const pctW = Math.round(crop.width * 100);
    const pctH = Math.round(crop.height * 100);
    drawPill(
      ctx,
      rx + 8,
      ry + rh - fontSize * 2.1,
      `${crop.ruleApplied || "Composition Crop"} · ${pctW}%×${pctH}%`,
      "rgba(12, 14, 20, 0.88)",
      "#f2d080",
      fontSize
    );
  }

  ctx.restore();
}

/**
 * Draws Rule-of-Thirds verification lines onto the Processed (After) preview canvas
 * so the viewer can directly verify power-point alignment & active non-color rules.
 */
export function drawProcessedGuides(ctx, w, h, guides, showGuides = true) {
  if (!showGuides || !guides || w < 32 || h < 32) return;
  const lineW = Math.max(1.0, w / 680);
  drawThirdsGrid(ctx, 0, 0, w, h, "rgba(242, 208, 128, 0.28)", "rgba(242, 208, 128, 0.72)", lineW);
}
